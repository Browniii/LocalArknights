package com.hypergryph.arknights.core.function;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.alibaba.fastjson.parser.Feature;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.dao.userDao;
import com.hypergryph.arknights.core.file.IOTools;
import com.hypergryph.arknights.core.work.checkNeedChangeGroup;

import java.util.List;

/**
 * The event the GM panel switched on (config.json timer.event_id + timer.region), and what has to happen
 * to saves when that moves the server clock.
 */
public final class EventState {
    /** Saves store "when did this last happen" times; all of these move together with the clock. */
    private static final String[] TIMERS = {
            "status.lastApAddTime",
            "status.monthlySubscriptionStartTime", "status.monthlySubscriptionEndTime", "status.tipMonthlyCardExpireTs",
            "consumable.*.*.ts", "reslock.consumable.*.*.ts",
            "recruit.normal.slots.*.startTs", "recruit.normal.slots.*.maxFinishTs", "recruit.normal.slots.*.realFinishTs",
            "troop.chars.*.skills.*.completeUpgradeTime", "event.building",
            "building.status.labor.lastUpdateTime", "building.localBuildingFavor.ts",
            "building.chars.*.lastApAddTime", "building.chars.*.bubble.*.ts", "building.roomSlots.*.completeConstructTime",
            "building.rooms.*.*.lastUpdateTime", "building.rooms.*.*.completeWorkTime", "building.rooms.*.*.saveTime",
            "building.rooms.*.*.tailTime", "building.rooms.*.*.clueProduceTs", "building.rooms.*.*.dailyReward.ts",
            "building.rooms.*.*.infoShare.ts", "building.rooms.*.*.messageLeave.lastShowTs",
            "building.rooms.*.*.messageLeave.lastUpdateSpTs", "building.rooms.*.*.messageLeave.lastVisitTs"};

    /** "Already done today / this week" marks: these move by whole game days and weeks, so done stays done. */
    private static final String[] DAY_MARKS = {
            "status.lastRefreshTs", "status.lastOnlineTs", "status.lastCheckInTs", "mission.lastDailyReset",
            "activity.*.*.lastTs", "localMonthlySub.lastGrantTs"};
    private static final String[] WEEK_MARKS = {
            "mission.lastWeeklyReset", "campaignsV2.lastRefreshTs", "retro.lst", "retro.nst"};

    private static volatile JSONArray catalog;

    private EventState() {
    }

    public static JSONArray catalog() {
        JSONArray c = catalog;
        if (c == null) {
            try {
                c = JSON.parseArray(new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(
                        System.getProperty("user.dir"), "data", "event_catalog.json")),
                        java.nio.charset.StandardCharsets.UTF_8));
            } catch (java.io.IOException e) {
                ArknightsApplication.LOGGER.warn("[event] cannot read event_catalog.json: {}", e.toString());
                c = new JSONArray();
            }
            catalog = c;
        }
        return c;
    }

    private static JSONObject timer() {
        JSONObject config = ArknightsApplication.serverConfig;
        return config == null ? null : config.getJSONObject("timer");
    }

    /** "cn" or "en": whose dates the running event uses. */
    public static String region() {
        JSONObject timer = timer();
        return timer != null && "en".equals(timer.getString("region")) ? "en" : "cn";
    }

    /** Catalog entry of the running event, or null (live time, or a date picked by hand). */
    public static JSONObject running() {
        JSONObject timer = timer();
        String id = timer == null ? null : timer.getString("event_id");
        if (id == null) {
            return null;
        }
        String selected = timer.getString("set_server_time");
        for (Object o : catalog()) {
            JSONObject e = (JSONObject) o;
            if (id.equals(e.getString("id"))) {
                JSONObject dated = e.getJSONObject(region());
                String ts = dated == null ? e.getString("ts") : dated.getString("ts");
                // a date changed by hand since then means this event is no longer the one running
                return ts != null && ts.equals(selected) ? e : null;
            }
        }
        return null;
    }

    public static boolean isRunning(String actId) {
        JSONObject e = running();
        return e != null && e.getString("id").equals(actId);
    }

    /**
     * Called after every config load. When the clock jumped (event switched on or off), moves the timers in every
     * save by the same amount, so sanity, base, recruitment, daily resets and limited items carry on as before.
     */
    public static synchronized void alignSaves() {
        catalog = null;
        JSONObject config = ArknightsApplication.serverConfig;
        JSONObject timer = timer();
        if (timer == null || ArknightsApplication.jdbcTemplate == null) {
            return;
        }
        JSONObject now = new JSONObject(true);
        for (String key : new String[]{"set_server_time", "started", "stop_at"}) {
            if (timer.get(key) != null) {
                now.put(key, timer.get(key));
            }
        }
        JSONObject applied = timer.getJSONObject("applied");
        if (now.equals(applied)) {
            return;
        }
        if (applied != null) {
            try {
                List<Long> uids = ArknightsApplication.jdbcTemplate.queryForList("SELECT uid FROM account", Long.class);
                for (Long uid : uids) {
                    alignSave(uid, applied, now);
                }
            } catch (Exception e) {
                ArknightsApplication.LOGGER.error("[event] could not move the timers in the saves", e);
                return;
            }
        }
        timer.put("applied", now);
        IOTools.SaveJsonFile(System.getProperty("user.dir") + "/config.json", config);
    }

    private static void alignSave(Long uid, JSONObject applied, JSONObject now) {
        synchronized (ArknightsApplication.userLock(uid)) {
            String json = userDao.queryUserJsonByUid(uid);
            if (json == null || json.length() < 3) {
                return;
            }
            JSONObject user = JSON.parseObject(json, Feature.OrderedField);
            // the save remembers its own clock, so an interrupted switch cannot move it twice
            JSONObject from = user.getJSONObject("localClock") != null ? user.getJSONObject("localClock") : applied;
            long real = System.currentTimeMillis() / 1000L;
            long target = ArknightsApplication.clockAt(now, real);
            long before = ArknightsApplication.clockAt(from, real);
            if (Math.abs(target - before) < 3600) {
                return;
            }
            shiftTimers(user, before, target);
            keepSignIn(user, checkNeedChangeGroup.resolveActiveGroup(target));
            user.put("localClock", now);
            userDao.setUserData(uid, user);
            ArknightsApplication.LOGGER.info("[event] uid {}: timers moved by {} s", uid, target - before);
        }
    }

    /** Moves a save from the clock reading {@code before} to the reading {@code after}. */
    public static void shiftTimers(JSONObject user, long before, long after) {
        for (String path : TIMERS) {
            shift(user, path.split("\\."), 0, after - before);
        }
        for (String path : DAY_MARKS) {
            shift(user, path.split("\\."), 0, dayStart(after) - dayStart(before));
        }
        for (String path : WEEK_MARKS) {
            shift(user, path.split("\\."), 0, weekStart(after) - weekStart(before));
        }
        JSONObject card = user.getJSONObject("localMonthlySub");
        if (card != null && card.getLongValue("lastGrantTs") > 0 && card.getIntValue("lastGrantDay") > 0) {
            java.time.LocalDate day = java.time.Instant.ofEpochSecond(dayStart(card.getLongValue("lastGrantTs")))
                    .atZone(java.time.ZoneOffset.ofHours(8)).toLocalDate();
            card.put("lastGrantDay", day.getYear() * 10000 + day.getMonthValue() * 100 + day.getDayOfMonth());
        }
    }

    /** The game day starts at 04:00 China time (20:00 UTC), the week on Monday at that hour. */
    static long dayStart(long ts) {
        return Math.floorDiv(ts - 72000, 86400) * 86400 + 72000;
    }

    static long weekStart(long ts) {
        return Math.floorDiv(ts - 331200, 604800) * 604800 + 331200;
    }

    private static void shift(Object node, String[] path, int at, long delta) {
        boolean last = at == path.length - 1;
        if (node instanceof JSONArray) {
            if (path[at].equals("*") && !last) {
                for (Object child : (JSONArray) node) {
                    shift(child, path, at + 1, delta);
                }
            }
            return;
        }
        if (!(node instanceof JSONObject)) {
            return;
        }
        JSONObject object = (JSONObject) node;
        for (String key : path[at].equals("*") ? new java.util.ArrayList<>(object.keySet())
                : java.util.Collections.singletonList(path[at])) {
            Object child = object.get(key);
            if (!last) {
                shift(child, path, at + 1, delta);
            } else if (child instanceof Number && ((Number) child).longValue() > 100_000_000L) {
                // smaller values are "not running" (-1, 0) or a duration, not a moment
                object.put(key, ((Number) child).longValue() + delta);
            }
        }
    }

    /** The monthly sign-in restarts when the month changes; keep each month's own count for the way back. */
    public static void keepSignIn(JSONObject user, String newGroup) {
        JSONObject checkIn = user.getJSONObject("checkIn");
        if (checkIn == null || newGroup == null || newGroup.equals(checkIn.getString("checkInGroupId"))) {
            return;
        }
        JSONObject kept = user.getJSONObject("localSignIn");
        if (kept == null) {
            kept = new JSONObject(true);
            user.put("localSignIn", kept);
        }
        String[] keys = {"checkInGroupId", "checkInRewardIndex", "checkInHistory", "canCheckIn"};
        JSONObject month = new JSONObject(true);
        for (String key : keys) {
            month.put(key, checkIn.get(key));
        }
        if (checkIn.getString("checkInGroupId") != null) {
            kept.put(checkIn.getString("checkInGroupId"), month);
        }
        JSONObject old = kept.getJSONObject(newGroup);
        if (old != null) {
            for (String key : keys) {
                checkIn.put(key, old.get(key));
            }
        }
    }
}
