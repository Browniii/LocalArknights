package com.hypergryph.arknights;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The save changes behind the GM panel's chapter, task and squad buttons. */
class GmToolsTest {

    @BeforeAll
    static void load() throws Exception {
        Path wd = Path.of(System.getProperty("user.dir"));
        Path data = (Files.isDirectory(wd.resolve("LocalArknights_rootlocation"))
                ? wd.resolve("LocalArknights_rootlocation") : wd).resolve("data");
        ArknightsApplication.serverConfig = JSON.parseObject("{\"battle\":{}}");
        ArknightsApplication.characterJson = read(data.resolve("excel/character_table.json"));
        ArknightsApplication.stageTable = read(data.resolve("excel/stage_table.json")).getJSONObject("stages");
        ArknightsApplication.mainStage = read(data.resolve("battle/stage.json")).getJSONObject("MainStage");
    }

    private static JSONObject read(Path p) throws Exception {
        return JSON.parseObject(Files.readString(p));
    }

    private static JSONObject emptyUser() {
        return JSON.parseObject("{\"dungeon\":{\"stages\":{}},\"status\":{},\"troop\":{\"chars\":{}},\"retro\":{},\"activity\":{}}");
    }

    private static JSONArray list(String... values) {
        return new JSONArray(new java.util.ArrayList<>(List.of((Object[]) values)));
    }

    @Test
    void chaptersAreInStoryOrder() {
        List<String> zones = List.copyOf(GmToolsAdminController.mainChapters().keySet());
        assertEquals("main_0", zones.get(0));
        assertEquals("main_2", zones.get(2));
        assertEquals("main_10", zones.get(10));
    }

    @Test
    void chaptersNeverIncludeEventActivityStages() {
        // Regression: Ancient Forge (act6d5_*), act7d5_* and Code of Brawl (act4d0_*) are ACTIVITY stages that
        // carry a main_N zoneId. They must NOT be in any chapter, or clearing a chapter would mark them cleared
        // and hand their limited operators (e.g. Nian char_2014_nian) to a brand-new account on next login.
        for (java.util.Map.Entry<String, List<String>> ch : GmToolsAdminController.mainChapters().entrySet()) {
            for (String id : ch.getValue()) {
                String type = ArknightsApplication.stageTable.getJSONObject(id).getString("stageType");
                assertNotEquals("ACTIVITY", type, ch.getKey() + " wrongly contains event stage " + id);
            }
        }
        List<String> main2 = GmToolsAdminController.mainChapters().get("main_2");
        assertFalse(main2.contains("act6d5_01"), "main_2 must not contain Nian's event stage");
        assertFalse(main2.contains("act7d5_01"));
        assertFalse(main2.contains("act4d0_02"));

        // And clearing main_2 must not leave an event stage marked cleared in the save.
        JSONObject user = emptyUser();
        GmToolsAdminController.markCleared(user, list("main_2"));
        JSONObject stages = user.getJSONObject("dungeon").getJSONObject("stages");
        JSONObject nianStage = stages.getJSONObject("act6d5_01");
        assertTrue(nianStage == null || nianStage.getIntValue("state") < 2,
                "clearing main_2 must not mark Nian's event stage as cleared");
    }

    @Test
    void clearingAChapterMarksEveryStageAndIsSafeToRepeat() {
        JSONObject user = emptyUser();
        int total = GmToolsAdminController.mainChapters().get("main_1").size();
        assertEquals(total, GmToolsAdminController.markCleared(user, list("main_1")));
        JSONObject stages = user.getJSONObject("dungeon").getJSONObject("stages");
        for (String id : GmToolsAdminController.mainChapters().get("main_1")) {
            assertEquals(3, stages.getJSONObject(id).getIntValue("state"), id);
            assertTrue(stages.getJSONObject(id).getIntValue("completeTimes") >= 1, id);
        }
        assertEquals(0, GmToolsAdminController.markCleared(user, list("main_1")));
        assertEquals(0, GmToolsAdminController.markCleared(user, list("act_nothing")));
    }

    @Test
    void fillingTasksOnlyTouchesTheChosenOpenOnes() {
        JSONObject user = JSON.parseObject("{\"mission\":{\"missions\":{"
                + "\"DAILY\":{\"a\":{\"state\":2,\"progress\":[{\"value\":0,\"target\":3}]},"
                + "\"claimed\":{\"state\":3,\"progress\":[{\"value\":0,\"target\":3}]},"
                + "\"locked\":{\"state\":1,\"progress\":[{\"value\":0,\"target\":3}]}},"
                + "\"MAIN\":{\"m\":{\"state\":2,\"progress\":[{\"value\":0,\"target\":1}]}}}}}");
        assertEquals(1, GmToolsAdminController.fill(user, list("DAILY")));
        JSONObject missions = user.getJSONObject("mission").getJSONObject("missions");
        assertEquals(3, progress(missions, "DAILY", "a"));
        assertEquals(0, progress(missions, "DAILY", "claimed"));
        assertEquals(0, progress(missions, "DAILY", "locked"));
        assertEquals(0, progress(missions, "MAIN", "m"));
        assertEquals(0, GmToolsAdminController.fill(user, list("DAILY")));
    }

    private static int progress(JSONObject missions, String type, String id) {
        return missions.getJSONObject(type).getJSONObject(id).getJSONArray("progress").getJSONObject(0).getIntValue("value");
    }

    @Test
    void bestSquadTakesTheTwelveStrongest() {
        JSONObject user = emptyUser();
        JSONObject chars = user.getJSONObject("troop").getJSONObject("chars");
        int n = 0;
        for (String id : ArknightsApplication.characterJson.keySet()) {
            if (!id.startsWith("char_") || n == 30) {
                continue;
            }
            n++;
            chars.put(String.valueOf(n), new JSONObject(true).fluentPut("instId", n).fluentPut("charId", id)
                    .fluentPut("evolvePhase", 0).fluentPut("level", n).fluentPut("defaultSkillIndex", 0));
        }
        JSONArray slots = GmToolsAdminController.bestSlots(user);
        assertEquals(12, slots.size());
        int worstIn = Integer.MAX_VALUE;
        for (int i = 0; i < slots.size(); i++) {
            JSONObject c = chars.getJSONObject(slots.getJSONObject(i).getString("charInstId"));
            worstIn = Math.min(worstIn, ArknightsApplication.getCharRarity(c.getString("charId")));
        }
        for (Object o : chars.values()) {
            JSONObject c = (JSONObject) o;
            boolean picked = slots.stream().anyMatch(s -> ((JSONObject) s).getIntValue("charInstId") == c.getIntValue("instId"));
            assertTrue(picked || ArknightsApplication.getCharRarity(c.getString("charId")) <= worstIn);
        }
    }

    @Test
    void summaryCountsWhatAPersonCanCompare() {
        JSONObject s = GmToolsAdminController.summary(JSON.parseObject("{\"status\":{\"nickName\":\"A\",\"level\":5,\"gold\":10},"
                + "\"dungeon\":{\"stages\":{\"x\":{\"state\":3},\"y\":{\"state\":0}}},\"inventory\":{\"1\":2,\"2\":0}}"));
        assertEquals("A", s.getString("name"));
        assertEquals(1, s.getIntValue("stages"));
        assertEquals(1, s.getIntValue("items"));
        assertEquals(0, s.getIntValue("operators"));
    }
}
