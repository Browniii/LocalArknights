package com.hypergryph.arknights;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.function.SaveCall;
import com.hypergryph.arknights.core.function.SeaMap;
import com.hypergryph.arknights.core.function.SiracusaTasks;
import com.hypergryph.arknights.core.function.StageExtras;
import com.hypergryph.arknights.game.*;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Requests that used to get the empty default answer: what they change, and that a reward comes only once. */
class MissingAnswersTest {

    private static MockMvc http;
    private static JSONObject save;

    @BeforeAll
    static void load() throws Exception {
        Path root = Path.of(System.getProperty("user.dir"), "LocalArknights_rootlocation");
        System.setProperty("user.dir", root.toAbsolutePath().toString());
        ArknightsApplication.serverConfig = read(root.resolve("config.json"));
        ArknightsApplication.characterJson = read(root.resolve("data/excel/character_table.json"));
        ArknightsApplication.stageTable = read(root.resolve("data/excel/stage_table.json")).getJSONObject("stages");
        ArknightsApplication.DefaultSyncData = read(root.resolve("data/defaultSyncData.json"));
        ArknightsApplication.lastReloadTs = System.currentTimeMillis();
        http = MockMvcBuilders.standaloneSetup(new permanentExtras(), new stageExtrasApi(), new activityExtras(),
                new deepSea(), new siracusaMap(), new car()).setControllerAdvice(new GlobalExceptionHandler()).build();
        SaveCall.testSaves = secret -> "me".equals(secret) ? save : null;
    }

    @AfterAll
    static void unhook() {
        SaveCall.testSaves = null;
    }

    private static JSONObject read(Path p) throws Exception {
        return JSON.parseObject(Files.readString(p));
    }

    @BeforeEach
    void freshSave() {
        save = JSON.parseObject(ArknightsApplication.DefaultSyncData.toJSONString());
        save.getJSONObject("dungeon").put("stages", new JSONObject(true));
    }

    private static void clear(String... stages) {
        for (String id : stages) {
            save.getJSONObject("dungeon").getJSONObject("stages").put(id, JSON.parseObject(
                    "{\"stageId\":\"" + id + "\",\"state\":3,\"completeTimes\":1,\"startTimes\":1,\"practiceTimes\":0}"));
        }
    }

    private static JSONObject ask(String path, String body) {
        try {
            var r = http.perform(post(path).header("secret", "me").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andReturn().getResponse();
            assertEquals(200, r.getStatus(), path + " " + body);
            return JSON.parseObject(r.getContentAsString(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new AssertionError(path + " " + body, e);
        }
    }

    private static JSONObject ok(String path, String body) {
        JSONObject r = ask(path, body);
        assertEquals(0, r.getIntValue("result"), path + " " + body + " -> " + r);
        assertNotNull(r.getJSONObject("playerDataDelta").getJSONObject("modified"));
        return r;
    }

    private static void refused(String path, String body) {
        String before = save.toJSONString();
        JSONObject r = ask(path, body);
        assertNotEquals(0, r.getIntValue("result"), path + " " + body + " -> " + r);
        assertNotNull(r.getString("error"));
        assertEquals(before, save.toJSONString(), path + " changed the save");
    }

    private static int have(String item) {
        return save.getJSONObject("inventory").getIntValue(item);
    }

    private static JSONObject won(String enemies) {
        return JSON.parseObject("{\"battleData\":{\"stats\":{\"enemyStats\":" + enemies + "}}}");
    }

    private static String enemy(String id, String what, int n) {
        return "{\"Key\":{\"enemyId\":\"" + id + "\",\"counterType\":\"" + what + "\"},\"Value\":" + n + "}";
    }

    @Test
    void emptyAndOddBodiesAreRefused() {
        for (String path : List.of("/setting/perf/setLowPower", "/setting/friendPrivate", "/npcAudio/changeLan",
                "/charm/setSquad", "/templateTrap/setTrapSquad", "/firework/changeAnimal", "/firework/savePlateSlots",
                "/share/confirmShareMission", "/user/recvLongTermCheckInReward", "/depot/useFullPotentialItem",
                "/trainingGround/battleStart", "/trainingGround/battleFinish", "/quest/editStageSixStarTag",
                "/quest/confirmSixStarReward", "/quest/unlockHideStage", "/quest/getCowLevelReward",
                "/mainlineClue/unlockClue", "/mainlineClue/getRewards", "/explore/confirmMission",
                "/explore/confirmMissionList", "/activity/rewardMilestone", "/activity/rewardAllMilestone",
                "/activity/getActivityCollectionReward", "/activity/typeAct9d0/readNews", "/activity/act55side/settleGame",
                "/deepSea/place", "/deepSea/node", "/deepSea/story", "/deepSea/event", "/deepSea/choice",
                "/deepSea/treasure", "/deepSea/techTreeUnlock", "/deepSea/techTreeActive", "/deepSea/branch",
                "/siracusaMap/cardSelect", "/siracusaMap/avgOptionSelect", "/siracusaMap/avgTaskFinish",
                "/siracusaMap/avgItemCardGain", "/siracusaMap/taskRingGainReward", "/siracusaMap/operaCommentLike",
                "/car/confirmBattleCar")) {
            refused(path, "{}");
            for (String value : List.of("[]", "[[]]", "{}", "\"x\"", "-1", "null", "[null]", "[{}]", "99999999999999")) {
                StringBuilder all = new StringBuilder();
                for (String key : List.of("newValue", "id", "voiceLan", "squad", "trapDomainId", "trapSquad", "animal",
                        "slots", "shareMissionId", "groupId", "itemId", "stageId", "data", "tags", "selected", "clueId",
                        "idList", "activityId", "milestoneId", "index", "newsIds", "newspaperId", "cardList", "placeId",
                        "nodeId", "storyKey", "eventId", "choiceIdx", "treasureId", "techTreeId", "branches", "cardId",
                        "taskId", "optionId", "itemCardId", "taskRingId", "operaId", "commentId", "car")) {
                    all.append(all.length() == 0 ? "{" : ",").append('"').append(key).append("\":").append(value);
                }
                ask(path, all + "}");
            }
            refused(path, "");
        }
    }

    @Test
    void settings() {
        JSONObject r = ok("/setting/perf/setLowPower", "{\"newValue\":1}");
        assertTrue(save.getJSONObject("setting").getJSONObject("perf").getBooleanValue("lowPower"));
        assertTrue(r.getJSONObject("playerDataDelta").getJSONObject("modified").getJSONObject("setting")
                .getJSONObject("perf").getBooleanValue("lowPower"));
        ok("/setting/friendPrivate", "{\"newValue\":0}");
        assertFalse(save.getJSONObject("setting").getBooleanValue("friendPrivate"));
    }

    @Test
    void longTermCheckInOnce() {
        JSONArray groups = com.hypergryph.arknights.core.function.GameTable
                .part("open_server_table", "longTermCheckInData").getJSONArray("groupList");
        JSONObject g = groups.getJSONObject(0);
        String body = "{\"groupId\":\"" + g.getString("groupId") + "\"}";
        save.getJSONObject("status").put("level", g.getIntValue("level"));
        save.getJSONObject("checkIn").put("showCount", g.getIntValue("days") - 1);
        refused("/user/recvLongTermCheckInReward", body);
        save.getJSONObject("checkIn").put("showCount", g.getIntValue("days"));
        assertFalse(ok("/user/recvLongTermCheckInReward", body).getJSONArray("rewards").isEmpty());
        refused("/user/recvLongTermCheckInReward", body);
    }

    @Test
    void privateLetterGivesFullPotentialAndUsesTheTokens() {
        JSONObject letters = com.hypergryph.arknights.core.function.GameTable.part("item_table", "fullPotentialCharacters");
        String charId = letters.containsKey("char_4042_lumen") ? "char_4042_lumen" : letters.keySet().iterator().next();
        String item = letters.getJSONObject(charId).getString("itemId");
        String token = ArknightsApplication.characterJson.getJSONObject(charId).getString("potentialItemId");
        JSONObject chars = save.getJSONObject("troop").getJSONObject("chars");
        String body = "{\"itemId\":\"" + item + "\"}";
        save.getJSONObject("inventory").put(item, 1);
        refused("/depot/useFullPotentialItem", body);
        chars.put("900", JSON.parseObject("{\"instId\":900,\"charId\":\"" + charId + "\",\"potentialRank\":1}"));
        save.getJSONObject("inventory").put(token, 2);
        ok("/depot/useFullPotentialItem", body);
        assertEquals(5, save.getJSONObject("troop").getJSONObject("chars").getJSONObject("900").getIntValue("potentialRank"));
        assertEquals(0, have(item));
        assertEquals(0, have(token));
        save.getJSONObject("inventory").put(item, 1);
        refused("/depot/useFullPotentialItem", body);
    }

    @Test
    void seaMapCanBeWalkedToTheEndAndEveryChestOpensOnce() {
        refused("/deepSea/place", "{\"placeId\":\"p1_2\"}");
        refused("/deepSea/treasure", "{\"placeId\":\"p1_6\",\"nodeId\":\"node_treasure1_1\",\"treasureId\":\"treasure1_1\"}");
        JSONObject nodeDefs = SeaMap.table("nodeInfoDataMap");
        int gold = save.getJSONObject("status").getIntValue("gold");
        boolean moved = true;
        while (moved) {
            moved = false;
            for (Map.Entry<String, Object> e : JSON.parseObject(save.getJSONObject("deepSea").getJSONObject("places")
                    .toJSONString()).entrySet()) {
                if ((Integer) e.getValue() == 1) {
                    ok("/deepSea/place", "{\"placeId\":\"" + e.getKey() + "\"}");
                    moved = true;
                }
            }
            for (String id : nodeDefs.keySet()) {
                JSONObject def = nodeDefs.getJSONObject(id);
                String at = "{\"placeId\":\"" + def.getString("placeId") + "\",\"nodeId\":\"" + id + "\"";
                if (save.getJSONObject("deepSea").getJSONObject("nodes").getIntValue(id) != 1
                        || !SeaMap.reachable(save.getJSONObject("deepSea"), def.getString("placeId"), id)) {
                    continue;
                }
                moved = true;
                switch (def.getString("nodeType")) {
                    case "BATTLE" -> {
                        clear(SeaMap.table("battleNodeDataMap").getJSONObject(id).getString("stageId"));
                        StageExtras.sync(save);
                    }
                    case "STORY" -> ok("/deepSea/story", at + ",\"storyKey\":\""
                            + SeaMap.table("storyNodeDataMap").getJSONObject(id).getString("storyKey") + "\"}");
                    case "CHOICE" -> {
                        JSONArray o = save.getJSONObject("deepSea").getJSONObject("choices").getJSONArray(id);
                        ok("/deepSea/choice", at + ",\"choiceIdx\":" + o.indexOf(1) + "}");
                    }
                    case "TREASURE" -> {
                        String t = at + ",\"treasureId\":\""
                                + SeaMap.table("treasureNodeDataMap").getJSONObject(id).getString("treasureId") + "\"}";
                        assertFalse(ok("/deepSea/treasure", t).getJSONArray("items").isEmpty(), id);
                        refused("/deepSea/treasure", t);
                    }
                    case "TECH" -> ok("/deepSea/techTreeUnlock", at + ",\"techTreeId\":\""
                            + SeaMap.table("techNodeDataMap").getJSONObject(id).getString("techTreeId") + "\"}");
                    default -> ok("/deepSea/node", at + "}");
                }
            }
        }
        for (String id : nodeDefs.keySet()) {
            assertEquals(2, save.getJSONObject("deepSea").getJSONObject("nodes").getIntValue(id), id + " never reached");
        }
        assertEquals(gold + 140000, save.getJSONObject("status").getIntValue("gold"));
        ok("/deepSea/techTreeActive", "{\"techTreeId\":\"tech_1\"}");
        ok("/deepSea/branch", "{\"branches\":[{\"techTreeId\":\"tech_1\",\"branchId\":\"tree_branch_1_2\"}]}");
        refused("/deepSea/branch", "{\"branches\":[{\"techTreeId\":\"tech_1\",\"branchId\":\"tree_branch_2_1\"}]}");
        assertEquals("tree_branch_1_2", save.getJSONObject("deepSea").getJSONObject("techTrees").getJSONObject("tech_1")
                .getString("branch"));
    }

    @Test
    void siracusaStoriesCanAllBeFinished() {
        refused("/siracusaMap/cardSelect", "{\"cardId\":\"char_card_Texas\"}");
        for (String s : ArknightsApplication.stageTable.keySet()) {
            if (s.matches("act21side_(\\d+|st\\d+|s02)")) {
                clear(s);
            }
        }
        ok("/siracusaMap/cardSelect", "{\"cardId\":\"char_card_Texas\"}");
        // a won battle without the asked for rescue is not enough
        ok("/siracusaMap/avgTaskFinish", "{\"taskId\":\"task_Texas_1_1\"}");
        refused("/siracusaMap/taskRingGainReward", "{\"taskRingId\":\"taskRing_Texas_1\"}");
        String people = enemy("enemy_3004_speople", "ENCOUNTER", 2) + ",";
        StageExtras.onBattleWon(save, won("[" + people + enemy("enemy_3004_speople", "HP_ZERO", 2) + "]"),
                "act21side_01_t", 3, new JSONObject(), new JSONObject());
        assertEquals(1, SiracusaTasks.task(save, "task_Texas_1_2").getIntValue("state"));
        int rings = 0;
        String all = "[" + people.replace(":2}", ":9}") + enemy("enemy_1055_ganman", "HP_ZERO", 9) + ","
                + enemy("enemy_1281_sgcar", "HP_ZERO", 9) + "," + enemy("enemy_1278_sgbow_2", "HP_ZERO", 9) + ","
                + enemy("enemy_1283_sgkill", "HP_ZERO", 9) + "," + enemy("enemy_1280_sgmag", "HP_ZERO", 9) + ","
                + enemy("enemy_1285_sgwlf", "HP_ZERO", 1) + "]";
        boolean moved = true;
        while (moved) {
            moved = false;
            for (String id : SiracusaTasks.table("taskInfoMap").keySet()) {
                JSONObject task = SiracusaTasks.task(save, id);
                if (task == null || task.getIntValue("state") != SiracusaTasks.DOING) {
                    continue;
                }
                JSONObject battle = SiracusaTasks.table("battleTaskMap").getJSONObject(id);
                if (battle == null) {
                    ok("/siracusaMap/avgTaskFinish", "{\"taskId\":\"" + id + "\"}");
                } else {
                    StageExtras.onBattleWon(save, won(all), battle.getString("stageId"), 3, new JSONObject(), new JSONObject());
                }
                moved = true;
            }
            for (String id : SiracusaTasks.table("taskRingMap").keySet()) {
                JSONObject ring = SiracusaTasks.ring(save, id);
                if (ring != null && ring.getIntValue("state") == SiracusaTasks.RING_REWARD) {
                    assertEquals(1, ok("/siracusaMap/taskRingGainReward", "{\"taskRingId\":\"" + id + "\"}")
                            .getJSONArray("items").size());
                    refused("/siracusaMap/taskRingGainReward", "{\"taskRingId\":\"" + id + "\"}");
                    rings++;
                    moved = true;
                }
            }
        }
        assertEquals(SiracusaTasks.table("taskRingMap").size(), rings);
    }

    @Test
    void newspaper() {
        JSONObject act = JSON.parseObject("{\"TYPE_ACT55SIDE\":{\"act55side\":{\"coin\":0}}}");
        save.put("activity", act);
        String head = "{\"activityId\":\"act55side\",\"newspaperId\":\"newspaper_edit_01\",\"cardList\":";
        refused("/activity/act55side/settleGame", head + "[\"1\",\"2\",\"5\"]}");
        clear("act55side_st01");
        refused("/activity/act55side/settleGame", head + "[\"1\",\"2\"]}");
        refused("/activity/act55side/settleGame", head + "[\"1\",\"1\",\"1\"]}");
        refused("/activity/act55side/settleGame", head + "[\"1\",\"2\",\"10\"]}");
        JSONObject r = ok("/activity/act55side/settleGame", head + "[\"6\",\"8\",\"4\"]}");
        assertEquals(1800, r.getIntValue("score"));
        assertEquals(2, r.getJSONArray("rewards").size());
        r = ok("/activity/act55side/settleGame", head + "[\"1\",\"2\",\"5\"]}");
        assertEquals(5000, r.getIntValue("score"));
        assertEquals(1800, r.getIntValue("prevScore"));
        assertEquals(2, r.getJSONArray("rewards").size());
        assertEquals(0, ok("/activity/act55side/settleGame", head + "[\"1\",\"2\",\"5\"]}").getJSONArray("rewards").size());
    }

    @Test
    void eventPointsPayOnce() {
        save.put("activity", JSON.parseObject("{\"BOSS_RUSH\":{\"act1bossrush\":{\"milestone\":{\"point\":60,\"got\":[]}}}}"));
        String one = "{\"activityId\":\"act1bossrush\",\"milestoneId\":\"mileStone_1\"}";
        refused("/activity/rewardMilestone", one.replace("_1\"}", "_45\"}"));
        assertEquals(1, ok("/activity/rewardMilestone", one).getJSONArray("items").size());
        refused("/activity/rewardMilestone", one);
        save.getJSONObject("activity").getJSONObject("BOSS_RUSH").getJSONObject("act1bossrush").getJSONObject("milestone")
                .put("point", 99999);
        assertEquals(44, ok("/activity/rewardAllMilestone", one).getJSONArray("milestoneList").size());
        assertEquals(0, ok("/activity/rewardAllMilestone", one).getJSONArray("items").size());
    }

    @Test
    void sixStarStages() {
        String six = null;
        for (String id : ArknightsApplication.stageTable.keySet()) {
            JSONObject s = ArknightsApplication.stageTable.getJSONObject(id);
            if ("SIX_STAR".equals(s.getString("difficulty")) && !s.getJSONArray("advancedRuneIdList1").isEmpty()
                    && !s.getJSONArray("advancedRuneIdList2").isEmpty()) {
                six = id;
                break;
            }
        }
        assertNotNull(six);
        JSONObject def = ArknightsApplication.stageTable.getJSONObject(six);
        String second = def.getJSONArray("advancedRuneIdList2").getString(0);
        assertFalse(StageExtras.pickTags(save, six, JSON.parseArray("[\"" + second + "\"]")), "stage not open");
        clear(six);
        assertFalse(StageExtras.pickTags(save, six, JSON.parseArray("[\"" + second + "\"]")), "second level first");
        assertTrue(StageExtras.pickTags(save, six, JSON.parseArray("[\""
                + def.getJSONArray("advancedRuneIdList1").getString(0) + "\"]")));
        JSONObject modified = new JSONObject(true);
        JSONObject result = new JSONObject(true);
        StageExtras.onBattleWon(save, won("[]"), six, 3, modified, result);
        assertTrue(result.getJSONObject("extra").getJSONObject("sixStar").getIntValue("after")
                > result.getJSONObject("extra").getJSONObject("sixStar").getIntValue("before"), result.toString());
        assertNotNull(modified.getJSONObject("dungeon").getJSONObject("sixStar"));
        int before = result.getJSONObject("extra").getJSONObject("sixStar").getIntValue("after");
        result.clear();
        StageExtras.onBattleWon(save, won("[]"), six, 3, modified, result);
        assertTrue(result.getJSONObject("extra") == null || result.getJSONObject("extra").getJSONObject("sixStar")
                .getIntValue("after") == before, "the same win counts once");
    }

    @Test
    void sixStarPointsPayOnce() {
        String body = "{\"groupId\":\"main_17\",\"rewardIds\":[\"main_17_1\"]}";
        for (String id : List.of("main_17-01#s", "main_17-02#s")) {
            refused("/quest/confirmSixStarReward", body);
            clear(id);
            String tag = ArknightsApplication.stageTable.getJSONObject(id).getJSONArray("advancedRuneIdList1").getString(0);
            ok("/quest/editStageSixStarTag", "{\"stageId\":\"" + id + "\",\"selected\":[\"" + tag + "\"]}");
            StageExtras.onBattleWon(save, won("[]"), id, 3, new JSONObject(true), new JSONObject(true));
        }
        assertEquals("4002", ok("/quest/confirmSixStarReward", body).getJSONArray("items").getJSONObject(0).getString("id"));
        refused("/quest/confirmSixStarReward", body);
    }

    @Test
    void cluesOpenOnceAndPayOnce() {
        JSONArray rewards = com.hypergryph.arknights.core.function.GameTable.part("activity_table", "anniv7thData")
                .getJSONArray("clueRewardData");
        JSONObject first = rewards.getJSONObject(0);
        String body = "{\"ids\":[\"" + first.getString("clueRecordId") + "\"]}";
        for (String id : ArknightsApplication.stageTable.keySet()) {
            if (id.startsWith("main_17-")) {
                clear(id);
            }
        }
        StageExtras.sync(save);
        refused("/mainlineClue/getRewards", body);
        JSONObject state = save.getJSONObject("mainline").getJSONObject("clue").getJSONObject("state");
        assertTrue(state.size() >= first.getIntValue("clueRecord"), state + " for " + first);
        for (String id : List.copyOf(state.keySet())) {
            ok("/mainlineClue/unlockClue", "{\"id\":\"" + id + "\"}");
            refused("/mainlineClue/unlockClue", "{\"id\":\"" + id + "\"}");
        }
        assertFalse(ok("/mainlineClue/getRewards", body).getJSONArray("items").isEmpty());
        refused("/mainlineClue/getRewards", body);
    }

    @Test
    void exploreMissionsPayOnlyWhenDone() {
        String body = "{\"id\":\"mission_1\"}";
        save.put("mainline", JSON.parseObject("{\"explore\":{\"outer\":{\"mission\":{\"mission_1\":"
                + "{\"state\":2,\"progress\":[0,1]}}}}}"));
        refused("/explore/confirmMission", body);
        save.getJSONObject("mainline").getJSONObject("explore").getJSONObject("outer").getJSONObject("mission")
                .getJSONObject("mission_1").put("progress", JSON.parseArray("[1,1]"));
        assertFalse(ok("/explore/confirmMission", body).getJSONArray("reward").isEmpty());
        refused("/explore/confirmMission", body);
    }

    @Test
    void carAndCharms() {
        save.put("car", JSON.parseObject("{\"battleCar\":{},\"accessories\":{\"durcar_gear_c_1_1\":"
                + "{\"id\":\"durcar_gear_c_1_1\",\"num\":1}}}"));
        ok("/car/confirmBattleCar", "{\"car\":{\"TRUNK_01\":\"durcar_gear_c_1_1\"}}");
        refused("/car/confirmBattleCar", "{\"car\":{\"TRUNK_01\":\"durcar_gear_c_1_1\",\"TRUNK_02\":\"durcar_gear_c_1_1\"}}");
        refused("/car/confirmBattleCar", "{\"car\":{\"ROOF\":\"durcar_gear_c_1_1\"}}");
        save.put("charm", JSON.parseObject("{\"charms\":{\"level_cost_1\":1},\"squad\":[]}"));
        ok("/charm/setSquad", "{\"squad\":[\"level_cost_1\"]}");
        refused("/charm/setSquad", "{\"squad\":[\"level_cost_1\",\"level_cost_1\"]}");
        ok("/charm/setSquad", "{\"squad\":[]}");
    }
}
