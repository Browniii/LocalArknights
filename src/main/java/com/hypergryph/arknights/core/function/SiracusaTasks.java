package com.hypergryph.arknights.core.function;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;

import java.util.LinkedHashMap;
import java.util.Map;

import static com.hypergryph.arknights.core.function.CollabActivityHelper.ensureNode;
import static com.hypergryph.arknights.core.function.CollabActivityHelper.isStageCleared;

/** The personal stories on the map of Il Siracusano (save node siracusaMap): cards, their task groups, tasks. */
public final class SiracusaTasks {
    public static final int DOING = 1;
    public static final int COMPLETED = 2;
    public static final int RING_REWARD = 2;
    public static final int RING_TAKEN = 3;
    private static final int CARD_NEW = 1;
    private static final int CARD_COMPLETED = 3;

    /** card -> stage to clear, or the card in whose story it appears; from the cards' own texts (gainDesc) */
    private static final Map<String, String> CARD_FROM = new LinkedHashMap<>();
    /** battle task -> stars, "kill" or "save", enemy, amount; from the tasks' own texts (battleTaskDesc) */
    private static final Map<String, Object[]> GOALS = new LinkedHashMap<>();

    static {
        CARD_FROM.put("char_card_Texas", "act21side_01");
        CARD_FROM.put("char_card_Lavinia", "act21side_03");
        CARD_FROM.put("char_card_Leontuzzo", "act21side_04");
        CARD_FROM.put("char_card_Lappland", "act21side_st02");
        CARD_FROM.put("char_card_Giovanna", "act21side_08");
        CARD_FROM.put("char_card_Agenir", "act21side_09");
        CARD_FROM.put("char_card_Sora", "char_card_Texas");
        CARD_FROM.put("char_card_Demetri", "char_card_Leontuzzo");
        CARD_FROM.put("char_card_Danbrown", "char_card_Lappland");
        CARD_FROM.put("char_card_Ben", "char_card_Agenir");
        String civilian = "enemy_3004_speople";
        String wolf = "enemy_1285_sgwlf";
        GOALS.put("task_Texas_1_2", new Object[]{3, "save", civilian, 1});
        GOALS.put("task_Texas_3_3", new Object[]{2, "kill", "enemy_1055_ganman", 5});
        GOALS.put("task_Texas_4_1", new Object[]{2, "kill", "enemy_1281_sgcar", 2});
        GOALS.put("task_Texas_5_3", new Object[]{2, "kill", "enemy_1278_sgbow", 5});
        GOALS.put("task_Texas_7_2", new Object[]{2, "save", civilian, 5});
        GOALS.put("task_Lavinia_1_2", new Object[]{3, "save", civilian, 3});
        GOALS.put("task_Lappland_1_2", new Object[]{3, "kill", "enemy_1283_sgkill", 1});
        GOALS.put("task_Lappland_2_2", new Object[]{3, "kill", wolf, 1});
        GOALS.put("task_Lappland_4_2", new Object[]{3, "kill", wolf, 1});
        GOALS.put("task_Demetri_3_2", new Object[]{3, "kill", "enemy_1280_sgmag", 2});
        GOALS.put("task_Danbrown_5_2", new Object[]{2, "kill", wolf, 1});
        // these three also ask for at most one "settlement"; the battle report does not say how many there were
        GOALS.put("task_Lappland_2_1", new Object[]{2, "", "", 0});
        GOALS.put("task_Giovanna_2_2", new Object[]{2, "", "", 0});
        GOALS.put("task_Danbrown_1_2", new Object[]{2, "", "", 0});
    }

    private SiracusaTasks() {
    }

    public static JSONObject table(String name) {
        return GameTable.part("activity_table", "siracusaData", name);
    }

    /** Opens areas, cards, groups and tasks that follow from what is done already. */
    public static void advance(JSONObject user) {
        if (!(user.get("siracusaMap") instanceof JSONObject) || !isStageCleared(user, "act21side_01")) {
            return;
        }
        JSONObject map = user.getJSONObject("siracusaMap");
        JSONObject cards = ensureNode(map, "card");
        for (String id : CARD_FROM.keySet()) {
            String from = CARD_FROM.get(id);
            JSONObject def = table("charCardMap").getJSONObject(id);
            if (def == null) {
                continue;
            }
            boolean open = cards.containsKey(id)
                    || (from.startsWith("char_card_") ? firstRingDone(cards, from) : isStageCleared(user, from));
            if (open) {
                advanceCard(ensureNode(cards, id), def);
            }
        }
        JSONObject areas = ensureNode(map, "area");
        for (String id : table("areaDataMap").keySet()) {
            JSONObject def = table("areaDataMap").getJSONObject(id);
            String stage = def.getString("unlockStage");
            if (areas.getIntValue(id) == 0 && (stage == null || isStageCleared(user, stage)
                    || ("TASK_UNLOCK".equals(def.getString("unlockType")) && taskWaitsIn(cards, id)))) {
                areas.put(id, 1);
            }
        }
    }

    private static boolean firstRingDone(JSONObject cards, String cardId) {
        JSONObject card = cards.getJSONObject(cardId);
        String first = table("charCardMap").getJSONObject(cardId).getJSONArray("taskRingList").getString(0);
        JSONObject ring = card == null ? null : ensureNode(card, "taskRing").getJSONObject(first);
        return ring != null && ring.getIntValue("state") >= RING_REWARD;
    }

    private static void advanceCard(JSONObject card, JSONObject def) {
        card.putIfAbsent("state", CARD_NEW);
        ensureNode(card, "item");
        JSONObject rings = ensureNode(card, "taskRing");
        JSONArray order = def.getJSONArray("taskRingList");
        boolean allTaken = true;
        for (int i = 0; i < order.size(); i++) {
            JSONObject ringDef = table("taskRingMap").getJSONObject(order.getString(i));
            JSONObject ring = ensureNode(rings, order.getString(i));
            if (ring.getIntValue("state") < RING_REWARD) {
                advanceRing(ring, ringDef);
            }
            allTaken &= ring.getIntValue("state") == RING_TAKEN;
            if (ring.getIntValue("state") < RING_REWARD) {
                // the next group opens when this one is finished
                break;
            }
        }
        if (allTaken) {
            card.put("state", CARD_COMPLETED);
        }
    }

    private static void advanceRing(JSONObject ring, JSONObject def) {
        ring.put("state", 1);
        JSONObject tasks = ensureNode(ring, "task");
        JSONArray order = def.getJSONArray("taskIdList");
        String logic = def.getString("logicType");
        int done = 0;
        for (int i = 0; i < order.size(); i++) {
            String id = order.getString(i);
            JSONObject task = ensureNode(tasks, id);
            if (task.getIntValue("state") == 0) {
                task.put("state", DOING);
                task.put("option", new JSONArray());
                if (table("battleTaskMap").containsKey(id)) {
                    JSONObject progress = ensureNode(task, "progress");
                    progress.put("value", 0);
                    progress.put("target", 1);
                }
            }
            if (task.getIntValue("state") == COMPLETED) {
                done++;
            } else if ("LINEAR".equals(logic)) {
                break;
            }
        }
        if (done == order.size() || ("OR".equals(logic) && done > 0)) {
            ring.put("state", RING_REWARD);
        }
    }

    private static boolean taskWaitsIn(JSONObject cards, String areaId) {
        for (String cardId : cards.keySet()) {
            JSONObject rings = ensureNode(cards.getJSONObject(cardId), "taskRing");
            for (String ringId : rings.keySet()) {
                JSONObject tasks = ensureNode(rings.getJSONObject(ringId), "task");
                for (String id : tasks.keySet()) {
                    if (tasks.getJSONObject(id).getIntValue("state") == DOING && areaId.equals(areaOf(id))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    public static String areaOf(String taskId) {
        JSONObject def = table("taskInfoMap").getJSONObject(taskId);
        JSONObject point = def == null ? null : table("pointDataMap").getJSONObject(def.getString("placeId"));
        return point == null ? null : point.getString("areaId");
    }

    /** The saved state of a task, or null while it has not begun. */
    public static JSONObject task(JSONObject user, String taskId) {
        JSONObject def = taskId == null ? null : table("taskInfoMap").getJSONObject(taskId);
        JSONObject ring = def == null ? null : ring(user, def.getString("taskRingId"));
        return ring == null ? null : ensureNode(ring, "task").getJSONObject(taskId);
    }

    public static JSONObject ring(JSONObject user, String ringId) {
        JSONObject card = cardOf(user, ringId);
        return card == null ? null : ensureNode(card, "taskRing").getJSONObject(ringId);
    }

    public static JSONObject cardOf(JSONObject user, String ringId) {
        JSONObject def = ringId == null ? null : table("taskRingMap").getJSONObject(ringId);
        return def == null ? null : ensureNode(ensureNode(user, "siracusaMap"), "card")
                .getJSONObject(def.getString("charCardId"));
    }

    static void onBattleWon(JSONObject user, String stageId, int stars, JSONArray enemies) {
        if (stageId == null || !stageId.startsWith("act21side_")) {
            return;
        }
        for (String id : GOALS.keySet()) {
            JSONObject def = table("battleTaskMap").getJSONObject(id);
            JSONObject task = def == null || !stageId.equals(def.getString("stageId")) ? null : task(user, id);
            if (task == null || task.getIntValue("state") != DOING || !reached(GOALS.get(id), stars, enemies)) {
                continue;
            }
            task.put("state", COMPLETED);
            ensureNode(task, "progress").put("value", 1);
        }
        advance(user);
    }

    private static boolean reached(Object[] goal, int stars, JSONArray enemies) {
        String enemy = (String) goal[2];
        int need = (Integer) goal[3];
        if (stars < (Integer) goal[0]) {
            return false;
        }
        if ("kill".equals(goal[1])) {
            return StageExtras.count(enemies, enemy, "HP_ZERO")
                    + StageExtras.count(enemies, enemy + "_2", "HP_ZERO") >= need;
        }
        if ("save".equals(goal[1])) {
            int alive = StageExtras.count(enemies, enemy, "ENCOUNTER") - StageExtras.count(enemies, enemy, "HP_ZERO");
            return Math.max(alive, StageExtras.count(enemies, enemy, "REACH_EXIT")) >= need;
        }
        return true;
    }
}
