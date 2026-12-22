package com.hypergryph.arknights.core.function;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;

import java.util.Set;

import static com.hypergryph.arknights.core.function.CollabActivityHelper.ensureNode;

/**
 * What a won battle adds next to its normal rewards:
 * <ul>
 *   <li>six-star stages of episodes 15 to 17: the chosen conditions and the points for them</li>
 *   <li>the two hidden stages of Dorothy's Vision, opened by two tasks each</li>
 *   <li>the special story stages (EG-...), which pay 1 Originite Prime once read</li>
 *   <li>the clue board of episode 17</li>
 *   <li>the firework parts of I Portatori dei Velluti</li>
 *   <li>the maps of Stultifera Navis and Il Siracusano, the newspapers of act55side</li>
 * </ul>
 */
public final class StageExtras {

    /** six-star milestone states */
    public static final int WAITING = 0;
    public static final int EARNED = 1;
    public static final int TAKEN = 2;

    /** clue states; a clue the player can't open yet is not in the save */
    public static final int CLUE_READY = 1;
    public static final int CLUE_OPEN = 2;

    private static final String LEAK_SOURCE = "enemy_10211_murad";
    private static final String[][] STAGE_CLUES = {
            {"clue_1_1", "main_17-04"}, {"clue_1_2", "main_17-12"}, {"clue_1_3", "main_17-07"},
            {"clue_1_4", "main_17-15"}, {"clue_1_5", "main_17-18"},
            {"clue_4_1", "hard_17-01"}, {"clue_4_2", "hard_17-02"}, {"clue_4_3", "hard_17-03"},
            {"clue_4_4", "hard_17-04"}};
    private static final Object[][] LEAK_CLUES = {
            {"clue_2_5", 1}, {"clue_2_1", 3}, {"clue_2_4", 5}, {"clue_2_3", 7}, {"clue_2_2", 10}};

    private static final Set<String> POWER_ARMOUR = Set.of("enemy_1254_lypa", "enemy_1254_lypa_2",
            "enemy_1255_lybgpa", "enemy_1255_lybgpa_2", "enemy_1256_lyacpa", "enemy_1256_lyacpa_2");

    private StageExtras() {
    }

    // ---------------------------------------------------------------- hooks

    /** The conditions the player picked for a six-star stage come with the battle start. */
    public static void onBattleStart(JSONObject user, JSONObject body, String stageId) {
        JSONObject extra = objectOf(body, "extra");
        JSONObject six = objectOf(extra, "sixStar");
        if (six != null && six.get("tags") instanceof JSONArray) {
            if (!pickTags(user, stageId, six.getJSONArray("tags")) && isSixStar(stageDef(stageId))) {
                sixStage(user, stageId).put("tagSelected", new JSONArray());
            }
        }
    }

    /** Call for a normal battle that was won; adds what changed to modified and result. */
    public static void onBattleWon(JSONObject user, JSONObject battle, String stageId, int stars,
                                   JSONObject modified, JSONObject result) {
        if (stars < 2) {
            return;
        }
        JSONObject before = JSONObject.parseObject(view(user).toJSONString());
        if (stars >= 3) {
            JSONObject points = addSixStarPoints(user, stageId);
            if (points != null) {
                JSONObject extra = new JSONObject(true);
                extra.put("sixStar", points);
                result.put("extra", extra);
            }
        }
        sync(user);
        JSONArray enemies = enemyStats(battle);
        countHiddenTasks(user, stageId, stars, enemies);
        int leaks = count(enemies, LEAK_SOURCE, "HP_ZERO");
        JSONObject clue = clueOf(user);
        if (leaks > 0 && clue != null && clue.getBooleanValue("unlock")) {
            clue.put("leaks", clue.getIntValue("leaks") + leaks);
        }
        SiracusaTasks.onBattleWon(user, stageId, stars, enemies);
        sync(user);
        JSONObject changed = new JSONObject(true);
        SaveCall.diff(before, view(user), changed, new JSONObject(true));
        merge(modified, changed);
    }

    /** Sets everything that follows from the cleared stages alone. Safe to call again and again. */
    public static boolean sync(JSONObject user) {
        JSONObject dungeon = user == null ? null : user.getJSONObject("dungeon");
        JSONObject stages = dungeon == null ? null : dungeon.getJSONObject("stages");
        if (stages == null) {
            return false;
        }
        String before = view(user).toJSONString();
        syncStories(dungeon, stages);
        syncHidden(dungeon, stages);
        syncClues(user, stages);
        syncFireworks(user, stages);
        SeaMap.advance(user);
        SiracusaTasks.advance(user);
        Newspapers.advance(user);
        return !before.equals(view(user).toJSONString());
    }

    // ---------------------------------------------------------------- six-star stages

    /** At most one condition per level; the second level needs the first one cleared before. False when not allowed. */
    public static boolean pickTags(JSONObject user, String stageId, JSONArray tags) {
        JSONObject stage = stageDef(stageId);
        if (!isSixStar(stage)
                || stagesOf(user) == null || !stagesOf(user).containsKey(stageId)) {
            return false;
        }
        JSONObject st = sixStage(user, stageId);
        int first = 0;
        int second = 0;
        JSONArray picked = new JSONArray();
        for (int i = 0; i < tags.size(); i++) {
            String tag = tags.getString(i);
            if (picked.contains(tag)) {
                return false;
            } else if (has(stage, "advancedRuneIdList1", tag)) {
                first++;
            } else if (has(stage, "advancedRuneIdList2", tag)) {
                second++;
            } else {
                return false;
            }
            picked.add(tag);
        }
        if (first > 1 || second > 1 || (second > 0 && st.getIntValue("tagFinish") < 1)) {
            return false;
        }
        st.put("tagSelected", picked);
        return true;
    }

    private static boolean isSixStar(JSONObject stage) {
        return stage != null && "SIX_STAR".equals(stage.getString("difficulty"));
    }

    private static JSONObject addSixStarPoints(JSONObject user, String stageId) {
        JSONObject stage = stageDef(stageId);
        if (!isSixStar(stage)) {
            return null;
        }
        JSONObject groups = GameTable.part("stage_table", "sixStarMilestoneInfo");
        for (String groupId : groups.keySet()) {
            JSONObject def = groups.getJSONObject(groupId);
            if (!def.getJSONArray("stageIdList").contains(stageId)) {
                continue;
            }
            JSONObject st = sixStage(user, stageId);
            int level = 0;
            JSONArray picked = st.getJSONArray("tagSelected");
            for (int i = 0; i < picked.size(); i++) {
                level = Math.max(level, has(stage, "advancedRuneIdList2", picked.getString(i)) ? 2 : 1);
            }
            int old = st.getIntValue("tagFinish");
            JSONObject group = sixGroup(user, groupId);
            int before = group.getIntValue("point");
            int after = before + Math.max(0, level - old);
            st.put("tagFinish", Math.max(level, old));
            group.put("point", after);
            JSONObject rewards = group.getJSONObject("rewards");
            JSONArray list = def.getJSONArray("milestoneDataList");
            for (int i = 0; i < list.size(); i++) {
                JSONObject m = list.getJSONObject(i);
                JSONObject state = ensureNode(rewards, m.getString("id"));
                if (state.getIntValue("state") == WAITING && after >= m.getIntValue("nodePoint")) {
                    state.put("state", EARNED);
                }
            }
            JSONObject out = new JSONObject(true);
            out.put("groupId", groupId);
            out.put("before", before);
            out.put("after", after);
            return out;
        }
        return null;
    }

    private static JSONObject sixStage(JSONObject user, String stageId) {
        JSONObject st = ensureNode(ensureNode(ensureNode(user.getJSONObject("dungeon"), "sixStar"), "stages"), stageId);
        st.putIfAbsent("tagFinish", 0);
        if (!(st.get("tagSelected") instanceof JSONArray)) {
            st.put("tagSelected", new JSONArray());
        }
        return st;
    }

    /** The points and milestones of one group, filled in from the table when the save has none yet. */
    public static JSONObject sixGroup(JSONObject user, String groupId) {
        JSONObject group = ensureNode(ensureNode(ensureNode(user.getJSONObject("dungeon"), "sixStar"), "groups"), groupId);
        group.putIfAbsent("point", 0);
        JSONObject rewards = ensureNode(group, "rewards");
        JSONArray list = GameTable.part("stage_table", "sixStarMilestoneInfo", groupId).getJSONArray("milestoneDataList");
        for (int i = 0; list != null && i < list.size(); i++) {
            ensureNode(rewards, list.getJSONObject(i).getString("id")).putIfAbsent("state", WAITING);
        }
        return group;
    }

    // ---------------------------------------------------------------- special stories

    private static void syncStories(JSONObject dungeon, JSONObject stages) {
        for (String id : stages.keySet()) {
            if (!id.startsWith("spst_") || stageDef(id) == null
                    || !"SPECIAL_STORY".equals(stageDef(id).getString("stageType"))) {
                continue;
            }
            JSONObject st = ensureNode(ensureNode(dungeon, "cowLevel"), id);
            st.putIfAbsent("id", id);
            if (st.getLongValue("fts") <= 0) {
                st.put("fts", ArknightsApplication.getTimestamp());
            }
            st.putIfAbsent("rts", -1);
        }
    }

    // ---------------------------------------------------------------- hidden stages

    public static JSONObject hiddenStage(String stageId) {
        JSONArray all = GameTable.get("activity_table").getJSONArray("hiddenStageData");
        for (int i = 0; all != null && i < all.size(); i++) {
            if (all.getJSONObject(i).getString("stageId").equals(stageId)) {
                return all.getJSONObject(i);
            }
        }
        return null;
    }

    private static void syncHidden(JSONObject dungeon, JSONObject stages) {
        JSONArray all = GameTable.get("activity_table").getJSONArray("hiddenStageData");
        for (int i = 0; all != null && i < all.size(); i++) {
            JSONObject def = all.getJSONObject(i);
            JSONArray defs = def.getJSONArray("missions");
            String id = def.getString("stageId");
            if (!stages.containsKey(defs.getJSONObject(0).getString("unlockStageId"))) {
                continue;
            }
            JSONObject st = ensureNode(ensureNode(dungeon, "hideStages"), id);
            // a hidden stage already played before this existed stays open
            boolean played = state(stages, id) >= 2;
            JSONArray missions = st.getJSONArray("missions");
            if (missions == null || missions.size() != defs.size()) {
                missions = new JSONArray();
                for (int k = 0; k < defs.size(); k++) {
                    JSONObject one = new JSONObject(true);
                    one.put("value", 0);
                    one.put("target", 1);
                    missions.add(one);
                }
                st.put("missions", missions);
            }
            st.putIfAbsent("unlock", 0);
            if (played && st.getIntValue("unlock") == 0) {
                for (int k = 0; k < missions.size(); k++) {
                    missions.getJSONObject(k).put("value", missions.getJSONObject(k).getIntValue("target"));
                }
                st.put("unlock", 1);
            }
        }
    }

    private static void countHiddenTasks(JSONObject user, String stageId, int stars, JSONArray enemies) {
        boolean done;
        String hidden;
        int task;
        switch (stageId) {
            case "act19side_03" -> {
                hidden = "act19side_s01";
                task = 0;
                done = count(enemies, "enemy_1255_lybgpa", "HP_ZERO")
                        + count(enemies, "enemy_1255_lybgpa_2", "HP_ZERO") >= 1;
            }
            case "act19side_05" -> {
                hidden = "act19side_s01";
                task = 1;
                done = enemies != null && count(enemies, "enemy_1257_lydrty", "HP_ZERO") == 0;
            }
            case "act19side_06" -> {
                hidden = "act19side_s02";
                task = 0;
                done = count(enemies, "enemy_1256_lyacpa", "HP_ZERO")
                        + count(enemies, "enemy_1256_lyacpa_2", "HP_ZERO") >= 1;
            }
            case "act19side_07" -> {
                hidden = "act19side_s02";
                task = 1;
                int met = 0;
                int beaten = 0;
                for (String id : POWER_ARMOUR) {
                    met += count(enemies, id, "ENCOUNTER");
                    beaten += count(enemies, id, "HP_ZERO");
                }
                done = beaten > 0 && beaten >= met;
            }
            default -> {
                return;
            }
        }
        JSONObject st = objectOf(objectOf(user.getJSONObject("dungeon"), "hideStages"), hidden);
        if (done && stars >= 3 && st != null) {
            JSONObject mission = st.getJSONArray("missions").getJSONObject(task);
            mission.put("value", mission.getIntValue("target"));
        }
    }

    // ---------------------------------------------------------------- clue board

    public static JSONObject clueOf(JSONObject user) {
        return objectOf(user.getJSONObject("mainline"), "clue");
    }

    private static void syncClues(JSONObject user, JSONObject stages) {
        if (user.getJSONObject("mainline") == null) {
            return;
        }
        JSONObject clue = ensureNode(user.getJSONObject("mainline"), "clue");
        JSONObject open = ensureNode(clue, "state");
        ensureNode(clue, "reward");
        if (state(stages, "main_17-03") < 2) {
            clue.putIfAbsent("unlock", false);
            return;
        }
        clue.put("unlock", true);
        for (String[] c : STAGE_CLUES) {
            if (state(stages, c[1]) >= 3) {
                open.putIfAbsent(c[0], CLUE_READY);
            }
        }
        for (Object[] c : LEAK_CLUES) {
            if (clue.getIntValue("leaks") >= (Integer) c[1]) {
                open.putIfAbsent((String) c[0], CLUE_READY);
            }
        }
    }

    // ---------------------------------------------------------------- fireworks

    private static void syncFireworks(JSONObject user, JSONObject stages) {
        if (state(stages, "act38side_tr01") < 2) {
            return;
        }
        JSONObject firework = ensureNode(user, "firework");
        JSONObject plates = ensureNode(firework, "plate");
        JSONObject animals = ensureNode(firework, "animal");
        firework.put("unlock", true);
        if (!(plates.get("slots") instanceof JSONArray)) {
            plates.put("slots", new JSONArray());
        }
        unlockParts(ensureNode(plates, "unlock"), "plateData", stages);
        unlockParts(ensureNode(animals, "unlock"), "animalData", stages);
        if (animals.getString("select") == null) {
            animals.put("select", "");
        }
    }

    /** A part is the player's once its stage is cleared; parts without a stage are there from the start. */
    private static void unlockParts(JSONObject unlocked, String table, JSONObject stages) {
        JSONObject defs = GameTable.part("activity_table", "fireworkData", table);
        for (String id : defs.keySet()) {
            JSONObject def = defs.getJSONObject(id);
            String stage = def.getString("unlockLevel");
            boolean given = stage == null ? !Boolean.FALSE.equals(def.getBoolean("isCraft")) : state(stages, stage) >= 2;
            if (given) {
                unlocked.putIfAbsent(id, 1);
            }
        }
    }

    // ---------------------------------------------------------------- small helpers

    static JSONObject stageDef(String stageId) {
        return ArknightsApplication.stageTable == null || stageId == null ? null
                : ArknightsApplication.stageTable.getJSONObject(stageId);
    }

    static JSONObject stagesOf(JSONObject user) {
        return objectOf(user.getJSONObject("dungeon"), "stages");
    }

    private static int state(JSONObject stages, String id) {
        JSONObject st = stages.getJSONObject(id);
        return st == null ? 0 : st.getIntValue("state");
    }

    private static JSONObject objectOf(JSONObject from, String key) {
        return from != null && from.get(key) instanceof JSONObject ? from.getJSONObject(key) : null;
    }

    private static boolean has(JSONObject def, String list, String value) {
        JSONArray a = def.getJSONArray(list);
        return a != null && value != null && a.contains(value);
    }

    private static JSONArray enemyStats(JSONObject battle) {
        JSONObject stats = objectOf(objectOf(battle, "battleData"), "stats");
        return stats != null && stats.get("enemyStats") instanceof JSONArray ? stats.getJSONArray("enemyStats") : null;
    }

    static int count(JSONArray enemies, String enemyId, String what) {
        int n = 0;
        for (int i = 0; enemies != null && i < enemies.size(); i++) {
            JSONObject one = enemies.getJSONObject(i);
            JSONObject key = one == null ? null : one.getJSONObject("Key");
            if (key != null && enemyId.equals(key.getString("enemyId")) && what.equals(key.getString("counterType"))) {
                n += one.getIntValue("Value");
            }
        }
        return n;
    }

    /** The parts of a save this class writes. */
    private static JSONObject view(JSONObject user) {
        JSONObject dungeon = new JSONObject(true);
        JSONObject mainline = new JSONObject(true);
        for (String key : new String[]{"sixStar", "hideStages", "cowLevel"}) {
            if (objectOf(user.getJSONObject("dungeon"), key) != null) {
                dungeon.put(key, user.getJSONObject("dungeon").get(key));
            }
        }
        if (clueOf(user) != null) {
            mainline.put("clue", clueOf(user));
        }
        JSONObject out = new JSONObject(true);
        out.put("dungeon", dungeon);
        out.put("mainline", mainline);
        for (String key : new String[]{"firework", "deepSea", "siracusaMap"}) {
            if (objectOf(user, key) != null) {
                out.put(key, user.get(key));
            }
        }
        if (objectOf(user, "activity") != null && Newspapers.saved(user) != null) {
            JSONObject type = new JSONObject(true);
            type.put(Newspapers.ACT, Newspapers.saved(user));
            JSONObject activity = new JSONObject(true);
            activity.put(Newspapers.TYPE, type);
            out.put("activity", activity);
        }
        return out;
    }

    private static void merge(JSONObject into, JSONObject from) {
        for (String key : from.keySet()) {
            Object v = from.get(key);
            if (v instanceof JSONObject && into.get(key) instanceof JSONObject) {
                merge(into.getJSONObject(key), (JSONObject) v);
            } else {
                into.put(key, v);
            }
        }
    }
}
