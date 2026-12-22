package com.hypergryph.arknights.core.function;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.work.processArray;
import com.hypergryph.arknights.game.activity;

import java.util.*;

/**
 * Shared state initializer, stage-clear progression hooks, and reward helpers
 * for custom-mechanic collab events:
 * - TYPE_ACT24SIDE (Monster Hunter 1: act24side / act24sre, Monster Hunter 2: act50side)
 * - TYPE_ACT36SIDE (Dungeon Meshi: act36side)
 * - TYPE_ACT45SIDE (BanG Dream! Ave Mujica: act45side)
 * - TYPE_ACT54SIDE (2026 Collab: act54side)
 */
public final class CollabActivityHelper {

    private static final Map<String, Map<String, String>> TOOL_UNLOCK_STAGE_MAP = new HashMap<>();

    static {
        Map<String, String> mh1 = new LinkedHashMap<>();
        mh1.put("act24side_02", "tool_trap");
        mh1.put("act24side_03", "tool_wirebug");
        mh1.put("act24side_05", "tool_flashbomb");
        mh1.put("act24side_07", "tool_bomb");
        TOOL_UNLOCK_STAGE_MAP.put("act24side", mh1);
        TOOL_UNLOCK_STAGE_MAP.put("act24sre", mh1);

        Map<String, String> mh2 = new LinkedHashMap<>();
        mh2.put("act50side_tr01", "skill_turn");
        mh2.put("act50side_03", "skill_gp");
        mh2.put("act50side_05", "skill_fly");
        mh2.put("act50side_06", "skill_stop");
        TOOL_UNLOCK_STAGE_MAP.put("act50side", mh2);
    }

    private CollabActivityHelper() {
    }

    public static JSONObject actTableRoot() {
        return activity.activityTable();
    }

    public static JSONObject actConfig(String type, String actId) {
        JSONObject root = actTableRoot();
        if (root == null) {
            return null;
        }
        JSONObject act = root.getJSONObject("activity");
        JSONObject group = act == null ? null : act.getJSONObject(type);
        return group == null ? null : group.getJSONObject(actId);
    }

    public static boolean isStageCleared(JSONObject userData, String stageId) {
        if (userData == null || stageId == null || stageId.isEmpty()) {
            return false;
        }
        JSONObject dungeon = userData.getJSONObject("dungeon");
        JSONObject stages = dungeon == null ? null : dungeon.getJSONObject("stages");
        JSONObject st = stages == null ? null : stages.getJSONObject(stageId);
        return st != null && st.getIntValue("state") >= 2;
    }

    public static JSONObject ensureNode(JSONObject parent, String key) {
        JSONObject child = parent.getJSONObject(key);
        if (child == null) {
            child = new JSONObject(true);
            parent.put(key, child);
        }
        return child;
    }

    public static void putActivityDelta(JSONObject modified, String type, String actId, JSONObject state) {
        if (modified == null || type == null || actId == null || state == null) {
            return;
        }
        JSONObject actMod = ensureNode(modified, "activity");
        JSONObject groupMod = ensureNode(actMod, type);
        groupMod.put(actId, JSONObject.parseObject(state.toJSONString()));
    }

    /**
     * Auto-initializes any active (or time-traveled) collab event nodes and template shops
     * during /account/syncData and /account/syncStatus.
     */
    public static boolean ensureCollabActivities(JSONObject userData, long nowSec) {
        if (userData == null) {
            return false;
        }
        JSONObject root = actTableRoot();
        JSONObject basic = root == null ? null : root.getJSONObject("basicInfo");
        if (basic == null || basic.isEmpty()) {
            return false;
        }
        JSONObject actRoot = ensureNode(userData, "activity");
        JSONObject tshop = ensureNode(userData, "tshop");
        boolean changed = StageExtras.sync(userData);
        // the event the GM panel switched on runs even when its date is the EN one, outside the CN table's window
        JSONObject event = EventState.running();
        String running = event == null ? "" : event.getString("id");

        for (String actId : basic.keySet()) {
            JSONObject info = basic.getJSONObject(actId);
            if (info == null) {
                continue;
            }
            String type = info.getString("type");
            if (type == null) {
                continue;
            }
            long startTs = info.getLongValue("startTime");
            long endTs = Math.max(info.getLongValue("endTime"), info.getLongValue("rewardEndTime"));
            boolean isActiveWindow = (startTs <= 0 || nowSec >= startTs - 86400) && (endTs <= 0 || nowSec <= endTs);
            if (!isActiveWindow && !actId.equals(running)) {
                continue;
            }

            if ("TYPE_ACT24SIDE".equals(type)) {
                if (ensureAct24Side(userData, actRoot, actId)) {
                    changed = true;
                }
            } else if ("TYPE_ACT36SIDE".equals(type)) {
                if (ensureAct36Side(userData, actRoot, actId)) {
                    changed = true;
                }
            } else if ("TYPE_ACT45SIDE".equals(type)) {
                if (ensureAct45Side(userData, actRoot, actId, nowSec)) {
                    changed = true;
                }
            } else if ("TYPE_ACT54SIDE".equals(type)) {
                if (ensureAct54Side(userData, actRoot, actId)) {
                    changed = true;
                }
            }

            // Ensure template shop exists for any active event that declares templateShopId
            String shopId = info.getString("templateShopId");
            if (shopId != null && !shopId.isEmpty() && tshop.getJSONObject(shopId) == null) {
                JSONObject shop = new JSONObject(true);
                shop.put("coin", 0);
                shop.put("info", new JSONArray());
                shop.put("progressInfo", new JSONObject(true));
                tshop.put(shopId, shop);
                changed = true;
                ArknightsApplication.LOGGER.info("[collab] 补齐联动模板商店 tshop.{}", shopId);
            }
        }
        if (basic.containsKey(running)) {
            changed |= ensureRunningEvent(userData, actRoot, running, nowSec);
        }
        return changed;
    }

    /** The parts of the running event that account.java only sets up inside the CN dates. */
    private static boolean ensureRunningEvent(JSONObject userData, JSONObject actRoot, String actId, long nowSec) {
        JSONObject basic = actTableRoot().getJSONObject("basicInfo");
        JSONObject info = basic.getJSONObject(actId);
        String type = info.getString("type");
        long start = info.getLongValue("startTime");
        long end = info.getLongValue("endTime");
        boolean changed = false;
        List<String> ids = new ArrayList<>(List.of(actId));
        // the event's own login gifts are separate small activities that start during it
        for (String other : basic.keySet()) {
            JSONObject o = basic.getJSONObject(other);
            long at = o.getLongValue("startTime");
            if ("LOGIN_ONLY".equals(o.getString("type")) && at >= start - 86400 && at < end) {
                ids.add(other);
                JSONObject bucket = ensureNode(actRoot, "LOGIN_ONLY");
                if (bucket.getJSONObject(other) == null) {
                    ensureNode(bucket, other).put("reward", 0);
                    changed = true;
                }
            }
        }
        if ("TYPE_ACT9D0".equals(type) || "MINISTORY".equals(type) || "TYPE_ACT4D0".equals(type)
                || "TYPE_ACT53SIDE".equals(type) || "TYPE_ACT55SIDE".equals(type)) {
            JSONObject bucket = ensureNode(actRoot, type);
            if (bucket.getJSONObject(actId) == null) {
                JSONObject st = ensureNode(bucket, actId);
                st.put("coin", 0);
                st.put("favorList", new JSONArray());
                st.put("news", new JSONObject(true));
                changed = true;
            }
        } else if ("ACT_FOOTBALL".equals(type)) {
            JSONObject bucket = ensureNode(actRoot, type);
            if (bucket.getJSONObject(actId) == null) {
                JSONObject st = ensureNode(bucket, actId);
                st.put("stages", new JSONObject(true));
                st.put("defend", new JSONObject(true));
                st.put("buffs", new JSONArray());
                JSONObject milestone = ensureNode(st, "milestone");
                milestone.put("point", 0);
                milestone.put("got", new JSONArray());
                changed = true;
            }
        } else if ("SWITCH_ONLY".equals(type)) {
            changed |= grantSwitchGifts(userData, actRoot, actId);
        }
        return seedMissions(userData, ids) | changed;
    }

    /**
     * Collabs without stages give their gifts when a view count is reached worldwide. Here they arrive when the
     * event is switched on, once per save.
     */
    private static boolean grantSwitchGifts(JSONObject userData, JSONObject actRoot, String actId) {
        JSONObject cfg = actConfig("SWITCH_ONLY", actId);
        JSONObject rewards = cfg == null ? null : cfg.getJSONObject("rewards");
        if (rewards == null) {
            return false;
        }
        JSONObject taken = ensureNode(ensureNode(ensureNode(actRoot, "SWITCH_ONLY"), actId), "rewards");
        boolean changed = false;
        for (String rewardId : rewards.keySet()) {
            if (taken.containsKey(rewardId)) {
                continue;
            }
            JSONArray items = rewards.getJSONArray(rewardId);
            for (int i = 0; i < items.size(); i++) {
                JSONObject item = items.getJSONObject(i);
                grantItem(userData, new JSONObject(true), item.getString("type"), item.getString("id"),
                        item.getIntValue("count"));
            }
            taken.put(rewardId, 1);
            changed = true;
        }
        return changed;
    }

    private static boolean seedMissions(JSONObject userData, List<String> actIds) {
        JSONArray all = actTableRoot().getJSONArray("missionData");
        JSONObject mission = userData.getJSONObject("mission");
        JSONObject missions = mission == null ? null : mission.getJSONObject("missions");
        JSONObject mine = missions == null ? null : missions.getJSONObject("ACTIVITY");
        if (all == null || mine == null) {
            return false;
        }
        boolean changed = false;
        for (int i = 0; i < all.size(); i++) {
            JSONObject m = all.getJSONObject(i);
            String id = m.getString("id");
            if (id == null || mine.containsKey(id) || !actIds.contains(m.getString("missionGroup"))) {
                continue;
            }
            JSONObject progress = new JSONObject(true);
            progress.put("target", 1);
            progress.put("value", 0);
            JSONObject entry = new JSONObject(true);
            entry.put("state", 1);
            entry.put("progress", new JSONArray(List.of(progress)));
            mine.put(id, entry);
            changed = true;
        }
        return changed;
    }

    public static JSONObject getOrInitAct24Side(JSONObject userData, String actId) {
        JSONObject actRoot = ensureNode(userData, "activity");
        ensureAct24Side(userData, actRoot, actId);
        return ensureNode(actRoot, "TYPE_ACT24SIDE").getJSONObject(actId);
    }

    private static boolean ensureAct24Side(JSONObject userData, JSONObject actRoot, String actId) {
        JSONObject group = ensureNode(actRoot, "TYPE_ACT24SIDE");
        JSONObject st = group.getJSONObject(actId);
        boolean changed = false;
        if (st == null) {
            st = new JSONObject(true);
            group.put(actId, st);
            changed = true;
            ArknightsApplication.LOGGER.info("[collab] 初始化 TYPE_ACT24SIDE.{}", actId);
        }
        JSONObject cfg = actConfig("TYPE_ACT24SIDE", actId);

        if (st.getJSONObject("meal") == null) {
            JSONObject meal = new JSONObject(true);
            meal.put("chance", 1);
            meal.put("id", "");
            meal.put("digested", false);
            st.put("meal", meal);
            changed = true;
        }
        if (st.getJSONObject("alchemy") == null) {
            JSONObject alchemy = new JSONObject(true);
            alchemy.put("price", 0);
            alchemy.put("item", new JSONObject(true));
            JSONObject gacha = new JSONObject(true);
            JSONObject boxes = cfg == null ? null : cfg.getJSONObject("meldingGachaBoxDataList");
            if (boxes != null) {
                for (String boxId : boxes.keySet()) {
                    gacha.put(boxId, new JSONObject(true));
                }
            }
            alchemy.put("gacha", gacha);
            st.put("alchemy", alchemy);
            changed = true;
        }
        JSONObject tool = st.getJSONObject("tool");
        if (tool == null) {
            tool = new JSONObject(true);
            st.put("tool", tool);
            changed = true;
        }
        if (cfg != null) {
            JSONObject toolDefs = cfg.getJSONObject("toolDataList");
            if (toolDefs != null) {
                for (String tid : toolDefs.keySet()) {
                    if (!tool.containsKey(tid)) {
                        tool.put(tid, 0); // LOCK
                        changed = true;
                    }
                }
            }
        }
        Map<String, String> unlockMap = TOOL_UNLOCK_STAGE_MAP.get(actId);
        if (unlockMap != null) {
            for (Map.Entry<String, String> e : unlockMap.entrySet()) {
                if (isStageCleared(userData, e.getKey()) && tool.getIntValue(e.getValue()) == 0) {
                    tool.put(e.getValue(), 1); // UNSELECT
                    changed = true;
                }
            }
        }
        if (st.getJSONArray("favorList") == null) {
            st.put("favorList", new JSONArray());
            changed = true;
        }
        JSONObject hunt = st.getJSONObject("hunt");
        if (hunt == null) {
            hunt = new JSONObject(true);
            hunt.put("infoBook", new JSONObject(true));
            hunt.put("enemyKillCntStats", new JSONObject(true));
            hunt.put("collectRewards", 0);
            st.put("hunt", hunt);
            changed = true;
        }
        if (cfg != null && cfg.getJSONObject("huntDatabaseDict") != null) {
            JSONObject infoBook = ensureNode(hunt, "infoBook");
            JSONObject killStats = ensureNode(hunt, "enemyKillCntStats");
            for (String enemyId : cfg.getJSONObject("huntDatabaseDict").keySet()) {
                if (!infoBook.containsKey(enemyId)) {
                    infoBook.put(enemyId, 0);
                    changed = true;
                }
                if (!killStats.containsKey(enemyId)) {
                    killStats.put(enemyId, 0);
                    changed = true;
                }
            }
        }
        if (st.getJSONObject("unlockItemMap") == null) {
            st.put("unlockItemMap", new JSONObject(true));
            changed = true;
        }
        if (!st.containsKey("globalBan")) {
            st.put("globalBan", false);
            changed = true;
        }
        return changed;
    }

    public static JSONObject getOrInitAct36Side(JSONObject userData, String actId) {
        JSONObject actRoot = ensureNode(userData, "activity");
        ensureAct36Side(userData, actRoot, actId);
        return ensureNode(actRoot, "TYPE_ACT36SIDE").getJSONObject(actId);
    }

    private static boolean ensureAct36Side(JSONObject userData, JSONObject actRoot, String actId) {
        JSONObject group = ensureNode(actRoot, "TYPE_ACT36SIDE");
        JSONObject st = group.getJSONObject(actId);
        boolean changed = false;
        if (st == null) {
            st = new JSONObject(true);
            group.put(actId, st);
            changed = true;
            ArknightsApplication.LOGGER.info("[collab] 初始化 TYPE_ACT36SIDE.{}", actId);
        }
        if (st.getJSONObject("foodHandbookInfo") == null) {
            JSONObject hb = new JSONObject(true);
            hb.put("enemySlot", new JSONObject(true));
            hb.put("food", new JSONObject(true));
            hb.put("rewardState", 0); // UNFINISH
            st.put("foodHandbookInfo", hb);
            changed = true;
        }
        if (!st.containsKey("coin")) {
            st.put("coin", 0);
            changed = true;
        }
        if (st.getJSONArray("favorList") == null) {
            st.put("favorList", new JSONArray());
            changed = true;
        }
        return changed;
    }

    public static JSONObject getOrInitAct45Side(JSONObject userData, String actId, long nowSec) {
        JSONObject actRoot = ensureNode(userData, "activity");
        ensureAct45Side(userData, actRoot, actId, nowSec);
        return ensureNode(actRoot, "TYPE_ACT45SIDE").getJSONObject(actId);
    }

    private static boolean ensureAct45Side(JSONObject userData, JSONObject actRoot, String actId, long nowSec) {
        JSONObject group = ensureNode(actRoot, "TYPE_ACT45SIDE");
        JSONObject st = group.getJSONObject(actId);
        boolean changed = false;
        if (st == null) {
            st = new JSONObject(true);
            group.put(actId, st);
            changed = true;
            ArknightsApplication.LOGGER.info("[collab] 初始化 TYPE_ACT45SIDE.{}", actId);
        }
        JSONObject cfg = actConfig("TYPE_ACT45SIDE", actId);

        if (!st.containsKey("coin")) {
            st.put("coin", 0);
            changed = true;
        }
        if (st.getJSONArray("favorList") == null) {
            st.put("favorList", new JSONArray());
            changed = true;
        }
        String entryStageId = cfg != null && cfg.getJSONObject("constData") != null
                ? cfg.getJSONObject("constData").getString("entryStageId") : "act45side_01";
        boolean entryCleared = isStageCleared(userData, entryStageId);
        if (!st.containsKey("platformUnlock")) {
            st.put("platformUnlock", entryCleared);
            changed = true;
        } else if (entryCleared && !st.getBooleanValue("platformUnlock")) {
            st.put("platformUnlock", true);
            changed = true;
        }

        JSONObject charState = ensureNode(st, "charState");
        if (cfg != null && cfg.getJSONObject("charData") != null) {
            JSONObject chars = cfg.getJSONObject("charData");
            for (String cid : chars.keySet()) {
                JSONObject cdef = chars.getJSONObject(cid);
                String reqStage = cdef == null ? null : cdef.getString("unlockStageId");
                int curState = charState.containsKey(cid) ? charState.getIntValue(cid) : -1;
                if (curState < 0) {
                    charState.put(cid, isStageCleared(userData, reqStage) ? 1 : 0);
                    changed = true;
                } else if (curState == 0 && isStageCleared(userData, reqStage)) {
                    charState.put(cid, 1); // UNLOCK
                    changed = true;
                }
            }
        }

        JSONObject mailState = ensureNode(st, "mailState");
        if (cfg != null && cfg.getJSONObject("mailData") != null) {
            JSONObject mails = cfg.getJSONObject("mailData");
            for (String mid : mails.keySet()) {
                JSONObject mdef = mails.getJSONObject(mid);
                long sendTime = mdef == null ? 0 : mdef.getLongValue("sendTime");
                boolean arrived = sendTime <= 0 || nowSec >= sendTime;
                int curState = mailState.containsKey(mid) ? mailState.getIntValue(mid) : -1;
                if (curState < 0) {
                    mailState.put(mid, arrived ? 1 : 0);
                    changed = true;
                } else if (curState == 0 && arrived) {
                    mailState.put(mid, 1); // UNLOCK
                    changed = true;
                }
            }
        }
        return changed;
    }

    public static JSONObject getOrInitAct54Side(JSONObject userData, String actId) {
        JSONObject actRoot = ensureNode(userData, "activity");
        ensureAct54Side(userData, actRoot, actId);
        return ensureNode(actRoot, "TYPE_ACT54SIDE").getJSONObject(actId);
    }

    private static boolean ensureAct54Side(JSONObject userData, JSONObject actRoot, String actId) {
        JSONObject group = ensureNode(actRoot, "TYPE_ACT54SIDE");
        JSONObject st = group.getJSONObject(actId);
        boolean changed = false;
        if (st == null) {
            st = new JSONObject(true);
            group.put(actId, st);
            changed = true;
            ArknightsApplication.LOGGER.info("[collab] 初始化 TYPE_ACT54SIDE.{}", actId);
        }
        JSONObject cfg = actConfig("TYPE_ACT54SIDE", actId);

        if (!st.containsKey("coin")) {
            st.put("coin", 0);
            changed = true;
        }
        if (st.getJSONArray("favorList") == null) {
            st.put("favorList", new JSONArray());
            changed = true;
        }
        String divStage = cfg != null && cfg.getJSONObject("constData") != null
                ? cfg.getJSONObject("constData").getString("divinationUnlockStageId") : "act54side_st01";
        boolean divUnlocked = isStageCleared(userData, divStage);
        if (!st.containsKey("outerOpen")) {
            st.put("outerOpen", divUnlocked);
            changed = true;
        } else if (divUnlocked && !st.getBooleanValue("outerOpen")) {
            st.put("outerOpen", true);
            changed = true;
        }
        if (!st.containsKey("rewardState")) {
            st.put("rewardState", 0);
            changed = true;
        }

        JSONObject cardMap = ensureNode(st, "cardMap");
        if (cfg != null && cfg.getJSONObject("cards") != null) {
            JSONObject cards = cfg.getJSONObject("cards");
            for (String cid : cards.keySet()) {
                JSONObject cdef = cards.getJSONObject(cid);
                String reqStage = cdef == null ? null : cdef.getString("unlockStageId");
                int curState = cardMap.containsKey(cid) ? cardMap.getIntValue(cid) : -1;
                if (curState < 0) {
                    cardMap.put(cid, isStageCleared(userData, reqStage) ? 2 : 0);
                    changed = true;
                } else if (curState == 0 && isStageCleared(userData, reqStage)) {
                    cardMap.put(cid, 2); // GAIN
                    changed = true;
                }
            }
        }

        JSONObject spreads = ensureNode(st, "spreads");
        if (cfg != null && cfg.getJSONObject("spreads") != null) {
            JSONObject spreadDefs = cfg.getJSONObject("spreads");
            for (String sid : spreadDefs.keySet()) {
                JSONObject sdef = spreadDefs.getJSONObject(sid);
                JSONObject sp = spreads.getJSONObject(sid);
                String reqStage = sdef == null ? null : sdef.getString("unlockStageId");
                String reqSpread = sdef == null ? null : sdef.getString("unlockSpreadId");
                boolean stageOk = (reqStage == null || reqStage.isEmpty()) || isStageCleared(userData, reqStage);
                boolean prevOk = (reqSpread == null || reqSpread.isEmpty())
                        || (spreads.getJSONObject(reqSpread) != null && spreads.getJSONObject(reqSpread).getIntValue("state") >= 3);
                if (sp == null) {
                    sp = new JSONObject(true);
                    sp.put("state", (stageOk && prevOk) ? 2 : 0); // 2=UNLOCK, 0=LOCK
                    sp.put("cards", new JSONArray());
                    spreads.put(sid, sp);
                    changed = true;
                } else if (sp.getIntValue("state") == 0 && stageOk && prevOk) {
                    sp.put("state", 2);
                    changed = true;
                }
            }
        }
        return changed;
    }

    /**
     * Progresses collab event unlocks when a player clears a collab stage (completeState >= 2).
     */
    public static void onStageCleared(JSONObject userData, String stageId, int completeState, JSONObject modifiedDelta) {
        if (userData == null || stageId == null || completeState < 2) {
            return;
        }
        long nowSec = ArknightsApplication.getTimestamp();

        // 1. Monster Hunter 1 & 2 (act24side / act24sre / act50side)
        if (stageId.startsWith("act24side_") || stageId.startsWith("act50side_")) {
            List<String> targetIds = stageId.startsWith("act50side_")
                    ? Collections.singletonList("act50side")
                    : Arrays.asList("act24side", "act24sre");
            JSONObject actRoot = ensureNode(userData, "activity");
            JSONObject grp = actRoot.getJSONObject("TYPE_ACT24SIDE");
            for (String aid : targetIds) {
                if (grp == null || grp.getJSONObject(aid) == null) {
                    if (!aid.equals("act24sre")) {
                        ensureAct24Side(userData, actRoot, aid);
                    } else {
                        continue;
                    }
                }
                JSONObject st = ensureNode(actRoot, "TYPE_ACT24SIDE").getJSONObject(aid);
                if (st == null) continue;
                boolean dirty = false;
                Map<String, String> uMap = TOOL_UNLOCK_STAGE_MAP.get(aid);
                if (uMap != null && uMap.containsKey(stageId)) {
                    String tid = uMap.get(stageId);
                    JSONObject tool = ensureNode(st, "tool");
                    if (tool.getIntValue(tid) == 0) {
                        tool.put(tid, 1); // UNSELECT
                        dirty = true;
                    }
                }
                JSONObject cfg = actConfig("TYPE_ACT24SIDE", aid);
                if (cfg != null && cfg.getJSONObject("huntDatabaseDict") != null) {
                    JSONObject hunt = ensureNode(st, "hunt");
                    JSONObject infoBook = ensureNode(hunt, "infoBook");
                    JSONObject killStats = ensureNode(hunt, "enemyKillCntStats");
                    // Progressively unlock hunt database entries on each act50side stage clear
                    int unlocked = 0;
                    for (String eid : cfg.getJSONObject("huntDatabaseDict").keySet()) {
                        if (infoBook.getIntValue(eid) == 0 && unlocked < 2) {
                            infoBook.put(eid, 1);
                            killStats.put(eid, killStats.getIntValue(eid) + 3);
                            unlocked++;
                            dirty = true;
                        } else if (infoBook.getIntValue(eid) >= 1) {
                            killStats.put(eid, killStats.getIntValue(eid) + 1);
                            dirty = true;
                        }
                    }
                    if ("act50side_08".equals(stageId)) {
                        JSONObject unlockItemMap = ensureNode(st, "unlockItemMap");
                        if (unlockItemMap.getIntValue("act50side_special_level_unlock") == 0) {
                            unlockItemMap.put("act50side_special_level_unlock", 1);
                            dirty = true;
                        }
                    }
                }
                if (dirty) {
                    putActivityDelta(modifiedDelta, "TYPE_ACT24SIDE", aid, st);
                }
            }
        }

        // 2. Dungeon Meshi (act36side)
        if (stageId.startsWith("act36side_")) {
            JSONObject st = getOrInitAct36Side(userData, "act36side");
            JSONObject cfg = actConfig("TYPE_ACT36SIDE", "act36side");
            if (st != null && cfg != null) {
                JSONObject hb = ensureNode(st, "foodHandbookInfo");
                JSONObject enemySlot = ensureNode(hb, "enemySlot");
                JSONObject food = ensureNode(hb, "food");
                JSONObject enemyDefs = cfg.getJSONObject("enemyHandbookData");
                JSONObject tokenDefs = cfg.getJSONObject("tokenHandbookData");
                // Unlock up to 4 monster entries + 1 ingredient entry per stage clear
                int addedE = 0;
                if (enemyDefs != null) {
                    for (String eid : enemyDefs.keySet()) {
                        if (enemySlot.getIntValue(eid) == 0 && addedE < 4) {
                            enemySlot.put(eid, 1);
                            addedE++;
                        }
                    }
                }
                int addedF = 0;
                if (tokenDefs != null) {
                    for (String fid : tokenDefs.keySet()) {
                        if (food.getIntValue(fid) == 0 && addedF < 1) {
                            food.put(fid, 1);
                            addedF++;
                        }
                    }
                }
                int totalUnlocked = enemySlot.size() + food.size();
                int req = cfg.getJSONObject("constData") != null
                        ? cfg.getJSONObject("constData").getIntValue("rewardReceiveNumber") : 27;
                if (req <= 0) req = 27;
                if (hb.getIntValue("rewardState") == 0 && totalUnlocked >= req) {
                    hb.put("rewardState", 1); // FINISHED
                }
                putActivityDelta(modifiedDelta, "TYPE_ACT36SIDE", "act36side", st);
            }
        }

        // 3. Ave Mujica (act45side)
        if (stageId.startsWith("act45side_")) {
            JSONObject st = getOrInitAct45Side(userData, "act45side", nowSec);
            if (st != null) {
                ensureAct45Side(userData, ensureNode(userData, "activity"), "act45side", nowSec);
                putActivityDelta(modifiedDelta, "TYPE_ACT45SIDE", "act45side", st);
            }
        }

        // 4. 2026 Collab (act54side)
        if (stageId.startsWith("act54side_")) {
            JSONObject st = getOrInitAct54Side(userData, "act54side");
            if (st != null) {
                ensureAct54Side(userData, ensureNode(userData, "activity"), "act54side");
                putActivityDelta(modifiedDelta, "TYPE_ACT54SIDE", "act54side", st);
            }
        }
    }

    /**
     * Grants a single ItemBundle {type, id, count} cleanly without double-granting,
     * mutating userData and recording the delta into modified.
     */
    public static void grantItem(JSONObject userData, JSONObject modified, String type, String id, int count) {
        if (userData == null || type == null || id == null || count <= 0) {
            return;
        }
        String t = type.trim().toUpperCase(Locale.ROOT);
        int T = ArknightsApplication.checkCheckInItemType(t);
        if (T >= 18) {
            ArknightsApplication.grantSpecialItem(userData, modified, t, id, count);
            return;
        }
        switch (t) {
            case "GOLD" -> {
                JSONObject status = ensureNode(userData, "status");
                int nv = status.getIntValue("gold") + count;
                status.put("gold", nv);
                ensureNode(modified, "status").put("gold", nv);
            }
            case "DIAMOND_SHD" -> {
                JSONObject status = ensureNode(userData, "status");
                int nv = status.getIntValue("diamondShard") + count;
                status.put("diamondShard", nv);
                ensureNode(modified, "status").put("diamondShard", nv);
            }
            case "DIAMOND" -> {
                JSONObject status = ensureNode(userData, "status");
                int ad = status.getIntValue("androidDiamond") + count;
                int idm = status.getIntValue("iosDiamond") + count;
                status.put("androidDiamond", ad);
                status.put("iosDiamond", idm);
                JSONObject sm = ensureNode(modified, "status");
                sm.put("androidDiamond", ad);
                sm.put("iosDiamond", idm);
            }
            case "LGG_SHD" -> {
                JSONObject status = ensureNode(userData, "status");
                int nv = status.getIntValue("lggShard") + count;
                status.put("lggShard", nv);
                ensureNode(modified, "status").put("lggShard", nv);
            }
            case "HGG_SHD" -> {
                JSONObject status = ensureNode(userData, "status");
                int nv = status.getIntValue("hggShard") + count;
                status.put("hggShard", nv);
                ensureNode(modified, "status").put("hggShard", nv);
            }
            case "FURN" -> {
                JSONObject b = ensureNode(userData, "building");
                JSONObject furn = ensureNode(b, "furniture");
                JSONObject entry = furn.getJSONObject(id);
                if (entry == null) {
                    entry = new JSONObject(true);
                    entry.put("count", count);
                    entry.put("inUse", 0);
                } else {
                    entry.put("count", entry.getIntValue("count") + count);
                }
                furn.put(id, entry);
                ensureNode(ensureNode(modified, "building"), "furniture").put(id, JSONObject.parseObject(entry.toJSONString()));
            }
            case "CHAR" -> {
                processArray.grantChar(userData, id, count);
                JSONObject troop = userData.getJSONObject("troop");
                if (troop != null && troop.getJSONObject("chars") != null) {
                    ensureNode(modified, "troop").put("chars", troop.getJSONObject("chars"));
                }
            }
            default -> {
                // MATERIAL, CARD_EXP, tickets, etc.
                String tktField = processArray.ticketStatusField(t);
                if (tktField != null) {
                    JSONObject status = ensureNode(userData, "status");
                    int nv = status.getIntValue(tktField) + count;
                    status.put(tktField, nv);
                    ensureNode(modified, "status").put(tktField, nv);
                } else {
                    JSONObject inv = ensureNode(userData, "inventory");
                    int nv = inv.getIntValue(id) + count;
                    inv.put(id, nv);
                    ensureNode(modified, "inventory").put(id, nv);
                }
            }
        }
    }

    public static JSONObject itemBundle(String id, int count, String type) {
        JSONObject o = new JSONObject(true);
        o.put("id", id);
        o.put("count", count);
        o.put("type", type);
        return o;
    }

    public static JSONObject wrapDelta(JSONObject modified) {
        JSONObject pdd = new JSONObject(true);
        pdd.put("deleted", new JSONObject(true));
        pdd.put("modified", modified != null ? modified : new JSONObject(true));
        return pdd;
    }
}
