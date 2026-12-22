package com.hypergryph.arknights;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.auth.AccountMerge;
import com.hypergryph.arknights.core.dao.mailInstanceDao;
import com.hypergryph.arknights.core.dao.userDao;
import com.hypergryph.arknights.core.function.LivePush;
import com.hypergryph.arknights.game.mail;
import com.hypergryph.arknights.game.quest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.zip.GZIPInputStream;

/**
 * GM panel tools that act on a whole account: player list, save backups, mail, chapters, tasks, squads and base.
 * Every save change runs under the account lock, after a backup, so it can be undone from "Saves".
 */
@RestController
public class GmToolsAdminController {

    private static final String JSON = "application/json;charset=UTF-8";
    /** mail sent from the panel: the whole batch shares one name, so it can be taken back */
    private static final String MAIL = "gm:";

    // ───────────────────────── players ─────────────────────────

    /** Everyone, by nickname. Sign-in names (e-mail, number) are left out on purpose. */
    @GetMapping(value = "/admin/tools/players", produces = JSON)
    public JSONObject players(@RequestHeader(value = "GMKey", required = false) String key) {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) {
            return refused;
        }
        Set<Long> gone = AccountMerge.combinedAway();
        JSONArray list = new JSONArray();
        for (Map<String, Object> r : ArknightsApplication.jdbcTemplate.queryForList(
                "SELECT uid, JSON_UNQUOTE(JSON_EXTRACT(user,'$.status.nickName')) nick,"
                        + " JSON_EXTRACT(user,'$.status.level') lv, JSON_EXTRACT(user,'$.status.lastOnlineTs') ts,"
                        + " JSON_LENGTH(user,'$.troop.chars') ops FROM account ORDER BY uid LIMIT 200")) {
            long uid = ((Number) r.get("uid")).longValue();
            Object nick = r.get("nick");
            JSONObject p = new JSONObject(true);
            p.put("uid", uid);
            p.put("nick", nick == null || "null".equals(nick) ? "" : nick);
            p.put("level", number(r.get("lv")));
            p.put("lastOnline", number(r.get("ts")));
            p.put("operators", number(r.get("ops")));
            p.put("hasSave", r.get("ops") != null);
            p.put("combinedAway", gone.contains(uid));
            p.put("live", LivePush.online(uid));
            list.add(p);
        }
        return ok().fluentPut("players", list);
    }

    private static long number(Object o) {
        try {
            return o == null ? 0 : (long) Double.parseDouble(o.toString());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // ───────────────────────── save backups ─────────────────────────

    @GetMapping(value = "/admin/tools/saves", produces = JSON)
    public JSONObject saves(@RequestHeader(value = "GMKey", required = false) String key, @RequestParam long uid) {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) {
            return refused;
        }
        JSONObject user = OperatorAdminController.loadUser(uid);
        return ok().fluentPut("backups", OperatorAdminController.listBackups(uid))
                .fluentPut("now", user == null ? null : summary(user));
    }

    @PostMapping(value = "/admin/tools/backup", produces = JSON)
    public JSONObject backup(@RequestHeader(value = "GMKey", required = false) String key, @RequestBody JSONObject body) {
        return change(key, body, "manual", (user, uid) -> ok().fluentPut("changed", 1));
    }

    /** What a backup holds, next to what the account has now, so "go back" is not a blind jump. */
    @GetMapping(value = "/admin/tools/backup-look", produces = JSON)
    public JSONObject backupLook(@RequestHeader(value = "GMKey", required = false) String key,
                                 @RequestParam long uid, @RequestParam String id) throws IOException {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) {
            return refused;
        }
        if (!id.matches("\\d{13}_[a-z]+_\\d+")) {
            return OperatorAdminController.fail(400, "Unknown backup");
        }
        Path file = Path.of(System.getProperty("user.dir"), "backups", "operators", String.valueOf(uid), id + ".json.gz");
        JSONObject user = OperatorAdminController.loadUser(uid);
        if (user == null || !Files.isRegularFile(file)) {
            return OperatorAdminController.fail(404, "That backup is gone");
        }
        JSONObject old;
        try (InputStream in = new GZIPInputStream(Files.newInputStream(file))) {
            old = JSONObject.parseObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        return ok().fluentPut("now", summary(user)).fluentPut("then", summary(old));
    }

    /** A few numbers a person can compare. */
    static JSONObject summary(JSONObject user) {
        JSONObject status = part(user, "status");
        JSONObject stages = part(part(user, "dungeon"), "stages");
        long cleared = stages.values().stream()
                .filter(v -> v instanceof JSONObject && ((JSONObject) v).getIntValue("state") >= 2).count();
        JSONObject out = new JSONObject(true);
        out.put("name", status.getString("nickName") == null ? "" : status.getString("nickName"));
        out.put("level", status.getIntValue("level"));
        out.put("operators", part(part(user, "troop"), "chars").size());
        out.put("skins", part(part(user, "skin"), "characterSkins").size());
        out.put("stages", cleared);
        out.put("lmd", status.getLongValue("gold"));
        out.put("orundum", status.getLongValue("diamondShard"));
        out.put("originium", status.getLongValue("androidDiamond"));
        out.put("items", part(user, "inventory").values().stream()
                .filter(v -> v instanceof Number && ((Number) v).longValue() > 0).count());
        return out;
    }

    private static JSONObject part(JSONObject from, String name) {
        JSONObject o = from == null ? null : from.getJSONObject(name);
        return o == null ? new JSONObject() : o;
    }

    // ───────────────────────── mail ─────────────────────────

    /** Body: {uids: [..] or "all", subject, content, items: [{id, count}], days, dryRun}. */
    @PostMapping(value = "/admin/tools/mail", produces = JSON)
    public JSONObject sendMail(@RequestHeader(value = "GMKey", required = false) String key, @RequestBody JSONObject body) {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) {
            return refused;
        }
        String subject = text(body.getString("subject"), 80);
        String content = text(body.getString("content"), 2000);
        if (subject.isEmpty()) {
            return OperatorAdminController.fail(400, "The mail needs a title");
        }
        JSONArray items = new JSONArray();
        JSONArray wanted = body.getJSONArray("items");
        for (int i = 0; wanted != null && i < wanted.size(); i++) {
            JSONObject it = wanted.getJSONObject(i);
            JSONObject def = ArknightsApplication.itemTable.getJSONObject(it.getString("id"));
            int count = it.getIntValue("count");
            if (def == null || count < 1 || count > 99_999_999) {
                return OperatorAdminController.fail(400, "One of the items or amounts is not right");
            }
            items.add(new JSONObject(true).fluentPut("id", it.getString("id"))
                    .fluentPut("type", def.getString("itemType")).fluentPut("count", count));
        }
        if (items.size() > 10) {
            return OperatorAdminController.fail(400, "One mail can carry 10 items at most");
        }
        List<Long> to = recipients(body.get("uids"));
        if (to.isEmpty()) {
            return OperatorAdminController.fail(400, "Nobody to send it to");
        }
        JSONObject out = ok().fluentPut("count", to.size()).fluentPut("items", items);
        if (body.getBooleanValue("dryRun")) {
            return out;
        }
        String batch = MAIL + System.currentTimeMillis();
        JSONObject def = new JSONObject(true);
        def.put("defId", batch);
        def.put("subject", subject);
        def.put("content", content);
        def.put("items", items);
        int days = body.getIntValue("days");
        def.put("expireDays", days <= 0 ? 30 : Math.min(days, 365));
        for (Long uid : to) {
            synchronized (ArknightsApplication.userLock(uid)) {
                int mailId = mailInstanceDao.nextMailId(uid);
                mailInstanceDao.insert(uid, mail.buildMail(def, mailId, String.valueOf(uid), null));
            }
        }
        ArknightsApplication.LOGGER.info("[gm] mail sent to {} account(s)", to.size());
        return out.fluentPut("batch", batch);
    }

    private static List<Long> recipients(Object raw) {
        Set<Long> gone = AccountMerge.combinedAway();
        List<Long> all = ArknightsApplication.jdbcTemplate.queryForList(
                "SELECT uid FROM account WHERE JSON_LENGTH(user,'$.troop.chars') IS NOT NULL", Long.class);
        all.removeIf(gone::contains);
        if (!"all".equals(raw)) {
            Set<Long> asked = new LinkedHashSet<>();
            if (raw instanceof java.util.Collection) {
                ((java.util.Collection<?>) raw).forEach(o -> asked.add(Long.valueOf(String.valueOf(o))));
            }
            all.retainAll(asked);
        }
        return all;
    }

    private static String text(String s, int max) {
        String t = s == null ? "" : s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    @GetMapping(value = "/admin/tools/mail-sent", produces = JSON)
    public JSONObject mailSent(@RequestHeader(value = "GMKey", required = false) String key) {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) {
            return refused;
        }
        mailInstanceDao.nextMailId(0);          // makes the table on a fresh database
        JSONArray list = new JSONArray();
        for (Map<String, Object> r : ArknightsApplication.jdbcTemplate.queryForList(
                "SELECT def_id, MAX(subject) subject, MAX(create_at) sent, COUNT(*) total,"
                        + " SUM(state = 0 AND removed = 0) waiting, SUM(removed = 1) removed FROM mail_instance"
                        + " WHERE def_id LIKE 'gm:%' GROUP BY def_id ORDER BY MAX(create_at) DESC LIMIT 30")) {
            list.add(new JSONObject(true).fluentPut("batch", r.get("def_id")).fluentPut("subject", r.get("subject"))
                    .fluentPut("time", number(r.get("sent")) * 1000).fluentPut("total", number(r.get("total")))
                    .fluentPut("waiting", number(r.get("waiting"))).fluentPut("removed", number(r.get("removed"))));
        }
        return ok().fluentPut("sent", list);
    }

    /** Removes the letters of one batch that nobody has opened or taken yet. */
    @PostMapping(value = "/admin/tools/mail-takeback", produces = JSON)
    public JSONObject mailTakeBack(@RequestHeader(value = "GMKey", required = false) String key, @RequestBody JSONObject body) {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) {
            return refused;
        }
        String batch = body.getString("batch");
        if (batch == null || !batch.matches("gm:\\d+")) {
            return OperatorAdminController.fail(400, "Unknown mail");
        }
        int n = ArknightsApplication.jdbcTemplate.update(
                "UPDATE mail_instance SET removed = 1, state = 1 WHERE def_id = ? AND state = 0 AND removed = 0", batch);
        return ok().fluentPut("changed", n);
    }

    // ───────────────────────── story chapters and tasks ─────────────────────────

    @GetMapping(value = "/admin/tools/progress", produces = JSON)
    public JSONObject progress(@RequestHeader(value = "GMKey", required = false) String key, @RequestParam long uid) {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) {
            return refused;
        }
        JSONObject user = OperatorAdminController.loadUser(uid);
        if (OperatorAdminController.charsOf(user) == null) {
            return noSave();
        }
        JSONObject have = part(part(user, "dungeon"), "stages");
        JSONArray chapters = new JSONArray();
        for (Map.Entry<String, List<String>> zone : mainChapters().entrySet()) {
            long done = zone.getValue().stream().filter(id -> part(have, id).getIntValue("state") >= 3).count();
            chapters.add(new JSONObject(true).fluentPut("zone", zone.getKey())
                    .fluentPut("chapter", Integer.parseInt(zone.getKey().substring(5)))
                    .fluentPut("done", done).fluentPut("total", zone.getValue().size()));
        }
        JSONArray tasks = new JSONArray();
        JSONObject missions = part(part(user, "mission"), "missions");
        for (String type : missions.keySet()) {
            long open = part(missions, type).values().stream().filter(GmToolsAdminController::unfinished).count();
            tasks.add(new JSONObject(true).fluentPut("type", type).fluentPut("open", open)
                    .fluentPut("total", part(missions, type).size()));
        }
        return ok().fluentPut("chapters", chapters).fluentPut("tasks", tasks);
    }

    /** main_0, main_1 ... in story order, with their stage ids */
    static Map<String, List<String>> mainChapters() {
        Map<String, List<String>> zones = new java.util.TreeMap<>(Comparator.comparingInt(z -> Integer.parseInt(z.substring(5))));
        for (String id : ArknightsApplication.stageTable.keySet()) {
            JSONObject s = ArknightsApplication.stageTable.getJSONObject(id);
            String zone = s.getString("zoneId");
            // 有些活动（迷你故事集）关卡借用了主线 zoneId（如洪炉示岁 act6d5_* 挂在 main_2）。
            // 「通关整章」只能标记真正的主线关，否则清一章会连带把这些活动关标成通关，
            // 登录补发时就会白送活动限定干员（年等）到一个全新账号上。保留 MAIN/SUB/SPECIAL_STORY，排除 ACTIVITY。
            if (zone != null && zone.matches("main_\\d+") && !"ACTIVITY".equals(s.getString("stageType"))) {
                zones.computeIfAbsent(zone, z -> new ArrayList<>()).add(id);
            }
        }
        return new LinkedHashMap<>(zones);
    }

    /** Body: {uid, zones: ["main_3", ...], dryRun}. Marks every stage of those chapters as cleared with 3 stars. */
    @PostMapping(value = "/admin/tools/stages", produces = JSON)
    public JSONObject clearStages(@RequestHeader(value = "GMKey", required = false) String key, @RequestBody JSONObject body) {
        JSONArray zones = body.getJSONArray("zones");
        return change(key, body, "stages", (user, uid) -> {
            int n = markCleared(user, zones);
            return ok().fluentPut("changed", n);
        });
    }

    static int markCleared(JSONObject user, JSONArray zones) {
        Map<String, List<String>> chapters = mainChapters();
        JSONObject stages = user.getJSONObject("dungeon").getJSONObject("stages");
        int n = 0;
        for (int i = 0; zones != null && i < zones.size(); i++) {
            for (String id : chapters.getOrDefault(zones.getString(i), List.of())) {
                JSONObject entry = stages.getJSONObject(id);
                if (entry != null && entry.getIntValue("state") >= 3) {
                    continue;
                }
                if (entry == null) {
                    entry = new JSONObject(true).fluentPut("stageId", id).fluentPut("hasBattleReplay", 0)
                            .fluentPut("practiceTimes", 0).fluentPut("startTimes", 0).fluentPut("completeTimes", 0);
                    stages.put(id, entry);
                }
                entry.put("state", 3);
                entry.put("completeTimes", Math.max(1, entry.getIntValue("completeTimes")));
                entry.put("startTimes", Math.max(1, entry.getIntValue("startTimes")));
                n++;
            }
        }
        if (n > 0) {
            // opens whatever comes after these stages, the same way a login does
            quest.applyStageUnlocks(user);
            quest.repairStageProgress(user);
        }
        return n;
    }

    /** Body: {uid, types: ["DAILY", ...], dryRun}. Fills the bars; the rewards are still collected in the game. */
    @PostMapping(value = "/admin/tools/tasks", produces = JSON)
    public JSONObject fillTasks(@RequestHeader(value = "GMKey", required = false) String key, @RequestBody JSONObject body) {
        JSONArray types = body.getJSONArray("types");
        return change(key, body, "tasks", (user, uid) -> ok().fluentPut("changed", fill(user, types)));
    }

    private static boolean unfinished(Object node) {
        if (!(node instanceof JSONObject) || ((JSONObject) node).getIntValue("state") != 2) {
            return false;
        }
        JSONArray progress = ((JSONObject) node).getJSONArray("progress");
        for (int i = 0; progress != null && i < progress.size(); i++) {
            JSONObject p = progress.getJSONObject(i);
            if (p.getLongValue("value") < p.getLongValue("target")) {
                return true;
            }
        }
        return false;
    }

    static int fill(JSONObject user, JSONArray types) {
        JSONObject missions = part(part(user, "mission"), "missions");
        int n = 0;
        for (int i = 0; types != null && i < types.size(); i++) {
            for (Object node : part(missions, types.getString(i)).values()) {
                if (!unfinished(node)) {
                    continue;
                }
                JSONArray progress = ((JSONObject) node).getJSONArray("progress");
                for (int j = 0; j < progress.size(); j++) {
                    progress.getJSONObject(j).put("value", progress.getJSONObject(j).get("target"));
                }
                n++;
            }
        }
        return n;
    }

    // ───────────────────────── squads ─────────────────────────

    @GetMapping(value = "/admin/tools/squads", produces = JSON)
    public JSONObject squads(@RequestHeader(value = "GMKey", required = false) String key, @RequestParam long uid) {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) {
            return refused;
        }
        JSONObject user = OperatorAdminController.loadUser(uid);
        JSONObject chars = OperatorAdminController.charsOf(user);
        if (chars == null) {
            return noSave();
        }
        JSONArray list = new JSONArray();
        JSONObject squads = part(part(user, "troop"), "squads");
        squads.keySet().stream().sorted(Comparator.comparingInt(Integer::parseInt)).forEach(id -> {
            JSONArray slots = squads.getJSONObject(id).getJSONArray("slots");
            JSONArray who = new JSONArray();
            for (int i = 0; slots != null && i < slots.size(); i++) {
                JSONObject slot = slots.getJSONObject(i);
                JSONObject c = slot == null ? null : chars.getJSONObject(slot.getString("charInstId"));
                who.add(c == null ? null : c.getString("charId"));
            }
            list.add(new JSONObject(true).fluentPut("id", id).fluentPut("name", squads.getJSONObject(id).getString("name"))
                    .fluentPut("chars", who));
        });
        return ok().fluentPut("squads", list);
    }

    /** Body: {uid, squadId, action: "clear" | "best" | "rename", name, dryRun} */
    @PostMapping(value = "/admin/tools/squad", produces = JSON)
    public JSONObject squad(@RequestHeader(value = "GMKey", required = false) String key, @RequestBody JSONObject body) {
        return change(key, body, "squad", (user, uid) -> {
            JSONObject squads = part(part(user, "troop"), "squads");
            JSONObject squad = squads.getJSONObject(String.valueOf(body.getString("squadId")));
            if (squad == null) {
                return OperatorAdminController.fail(404, "There is no such squad");
            }
            String action = String.valueOf(body.getString("action"));
            if ("rename".equals(action)) {
                String name = text(body.getString("name"), 10);
                if (name.isEmpty()) {
                    return OperatorAdminController.fail(400, "The squad needs a name");
                }
                squad.put("name", name);
            } else if ("clear".equals(action) || "best".equals(action)) {
                JSONArray slots = "clear".equals(action) ? new JSONArray() : bestSlots(user);
                while (slots.size() < 12) {
                    slots.add(null);
                }
                squad.put("slots", slots);
            } else {
                return OperatorAdminController.fail(400, "Unknown action");
            }
            return ok().fluentPut("changed", 1);
        });
    }

    /** The twelve strongest operators: rarity, then promotion, level and trust. */
    static JSONArray bestSlots(JSONObject user) {
        List<JSONObject> all = new ArrayList<>();
        OperatorAdminController.charsOf(user).values().forEach(v -> all.add((JSONObject) v));
        all.removeIf(c -> ArknightsApplication.characterJson.getJSONObject(c.getString("charId")) == null);
        all.sort(Comparator.<JSONObject>comparingInt(c -> ArknightsApplication.getCharRarity(c.getString("charId")))
                .thenComparingInt(c -> c.getIntValue("evolvePhase"))
                .thenComparingInt(c -> c.getIntValue("level"))
                .thenComparingInt(c -> c.getIntValue("favorPoint")).reversed());
        JSONArray slots = new JSONArray();
        for (JSONObject c : all.subList(0, Math.min(12, all.size()))) {
            JSONObject active = com.hypergryph.arknights.core.work.processArray.activeCharData(c);
            JSONObject slot = new JSONObject(true);
            slot.put("charInstId", c.getIntValue("instId"));
            slot.put("skillIndex", active.getInteger("defaultSkillIndex") == null ? -1 : active.getIntValue("defaultSkillIndex"));
            slot.put("currentEquip", active.getString("currentEquip"));
            slots.add(slot);
        }
        return slots;
    }

    // ───────────────────────── base and weekly ─────────────────────────

    /** Body: {uid, action}. Each one is an older admin action, now behind the account lock and a backup. */
    @PostMapping(value = "/admin/tools/base", produces = JSON)
    public JSONObject base(@RequestHeader(value = "GMKey", required = false) String key, @RequestBody JSONObject body) {
        String action = String.valueOf(body.getString("action"));
        return change(key, body, "base", true, (user, uid) -> {
            Admin admin = new Admin();
            JSONObject r;
            switch (action) {
                case "morale": r = admin.resetBuildingAp(key, uid, null, 0); break;
                case "finishclues": r = admin.finishClueExchange(key, uid); break;
                case "newclues": r = admin.rerollClues(key, uid); break;
                case "dailyclue": r = admin.resetDailyClue(key, uid); break;
                case "board": r = admin.clearMessageBoard(key, uid); break;
                case "produce": r = admin.fastForward(key, uid, 20); break;
                case "annihilation": r = admin.resetCampaignWeek(key, uid); break;
                default: return OperatorAdminController.fail(400, "Unknown action");
            }
            return r.getIntValue("code") == 200 ? ok().fluentPut("changed", 1)
                    : OperatorAdminController.fail(409, "This account has nothing for that yet. Open the base in the game once.");
        });
    }

    // ───────────────────────── shared ─────────────────────────

    private static JSONObject ok() {
        return new JSONObject(true).fluentPut("code", 200);
    }

    private static JSONObject noSave() {
        return OperatorAdminController.fail(409, "This player has no save yet. They need to log in to the game once.");
    }

    private JSONObject change(String key, JSONObject body, String why, BiFunction<JSONObject, Long, JSONObject> work) {
        return change(key, body, why, false, work);
    }

    /**
     * Runs one change: lock, read, back up, save. With {@code savesItself} the work writes the save on its own.
     * A dry run changes nothing; so does a change that turns out to touch nothing.
     */
    private JSONObject change(String key, JSONObject body, String why, boolean savesItself,
                              BiFunction<JSONObject, Long, JSONObject> work) {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) {
            return refused;
        }
        Long uid = body.getLong("uid");
        if (uid == null) {
            return OperatorAdminController.fail(400, "Pick a player first");
        }
        synchronized (ArknightsApplication.userLock(uid)) {
            JSONObject user = OperatorAdminController.loadUser(uid);
            if (OperatorAdminController.charsOf(user) == null) {
                return noSave();
            }
            String before = OperatorAdminController.toJson(user);
            int count = OperatorAdminController.charsOf(user).size();
            if (savesItself) {
                OperatorAdminController.backup(uid, before, why, count);
                return work.apply(user, uid).fluentPut("live", LivePush.online(uid));
            }
            JSONObject out = work.apply(user, uid);
            if (out.getIntValue("code") != 200 || body.getBooleanValue("dryRun")) {
                return out;
            }
            if (out.getIntValue("changed") > 0) {
                OperatorAdminController.backup(uid, before, why, out.getIntValue("changed"));
                if (!"manual".equals(why)) {
                    userDao.setUserData(uid, user);
                }
                ArknightsApplication.LOGGER.info("[gm] uid={} {}: {} changed", uid, why, out.getIntValue("changed"));
            }
            return out.fluentPut("live", LivePush.online(uid))
                    .fluentPut("backups", OperatorAdminController.listBackups(uid));
        }
    }
}
