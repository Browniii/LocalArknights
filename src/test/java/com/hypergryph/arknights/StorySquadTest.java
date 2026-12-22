package com.hypergryph.arknights;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.function.StageLevelCap;
import com.hypergryph.arknights.core.function.StorySquad;
import com.hypergryph.arknights.core.work.processArray;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StorySquadTest {
    private static JSONObject stages;

    @BeforeAll
    static void load() throws Exception {
        Path root = Path.of(System.getProperty("user.dir"), "LocalArknights_rootlocation");
        System.setProperty("user.dir", root.toString());
        ArknightsApplication.characterJson = read(root, "character_table");
        ArknightsApplication.charPatchTable = read(root, "char_patch_table");
        ArknightsApplication.charMetaTable = read(root, "char_meta_table");
        ArknightsApplication.uniequipTable = read(root, "uniequip_table").getJSONObject("equipDict");
        stages = read(root, "stage_table").getJSONObject("stages");
        ArknightsApplication.stageTable = stages;
    }

    private static JSONObject read(Path root, String name) throws Exception {
        return JSON.parseObject(Files.readString(root.resolve("data/excel/" + name + ".json")));
    }

    @BeforeEach
    void config() {
        ArknightsApplication.serverConfig = JSON.parseObject("{\"battle\":{\"stageLevelCap\":false}}");
    }

    /** inst id = place in the list + 1; the first {@code inSquad} are in squad 0 */
    private static JSONObject account(int inSquad, String... charIds) {
        JSONObject chars = new JSONObject(true);
        JSONArray slots = new JSONArray();
        for (int i = 0; i < charIds.length; i++) {
            JSONArray phases = processArray.charDef(charIds[i]).getJSONArray("phases");
            chars.put(String.valueOf(i + 1), new JSONObject(true).fluentPut("charId", charIds[i]).fluentPut("instId", i + 1)
                    .fluentPut("evolvePhase", phases.size() - 1).fluentPut("level", 50).fluentPut("mainSkillLvl", 7)
                    .fluentPut("skills", new JSONArray()).fluentPut("defaultSkillIndex",
                            processArray.charDef(charIds[i]).getJSONArray("skills").size() - 1));
            if (i < inSquad) {
                slots.add(new JSONObject(true).fluentPut("charInstId", i + 1).fluentPut("skillIndex", 0));
            }
        }
        while (slots.size() < 12) {
            slots.add(null);
        }
        JSONObject squads = new JSONObject(true).fluentPut("0", new JSONObject(true).fluentPut("squadId", "0").fluentPut("slots", slots));
        return new JSONObject(true).fluentPut("troop", new JSONObject(true).fluentPut("chars", chars).fluentPut("squads", squads));
    }

    private static JSONObject request(JSONObject user) {
        return new JSONObject(true).fluentPut("squad", JSON.parse(user.getJSONObject("troop").getJSONObject("squads").getString("0")));
    }

    private static List<String> battleSquad(JSONObject user, JSONObject req, String stageId) {
        JSONObject troop = StageLevelCap.lowerForBattle(user, req, stages.getJSONObject(stageId), false);
        if (troop == null) {
            return null;
        }
        List<String> out = new ArrayList<>();
        for (Object o : troop.getJSONObject("squads").getJSONObject("0").getJSONArray("slots")) {
            if (o != null) {
                out.add(user.getJSONObject("troop").getJSONObject("chars").getJSONObject(((JSONObject) o).getString("charInstId")).getString("charId"));
            }
        }
        return out;
    }

    @Test
    void storyOperatorsUseFreePlacesAndTheSaveStays() {
        JSONObject user = account(1, "char_123_fang", "char_010_chen", "char_002_amiya", "char_103_angel");
        String before = user.toJSONString();
        List<String> squad = battleSquad(user, request(user), "main_03-01");
        assertEquals("char_123_fang", squad.get(0));
        assertTrue(squad.contains("char_010_chen") && squad.contains("char_002_amiya"), squad.toString());
        assertFalse(squad.contains("char_103_angel"), "Exusiai is not in 3-1");
        // the battle's end shows the player's own squad again
        JSONObject reply = JSON.parseObject("{\"playerDataDelta\":{\"modified\":{},\"deleted\":{}}}");
        StageLevelCap.sendReal(reply, user, StageLevelCap.takeSent(user));
        assertEquals(before, user.toJSONString());
        assertEquals(user.getJSONObject("troop").getJSONObject("squads"),
                reply.getJSONObject("playerDataDelta").getJSONObject("modified").getJSONObject("troop").getJSONObject("squads"));
    }

    @Test
    void aFullSquadLosesItsLastMembers() {
        JSONObject user = account(12, "char_123_fang", "char_240_wyvern", "char_192_falco", "char_208_melan", "char_281_popka",
                "char_209_ardign", "char_122_beagle", "char_284_spot", "char_124_kroos", "char_211_adnach", "char_507_rsnipe",
                "char_010_chen", "char_002_amiya");
        List<String> squad = battleSquad(user, request(user), "main_03-01");
        assertEquals(12, squad.size());
        assertTrue(squad.contains("char_010_chen"), "already there and in the story: stays");
        assertEquals("char_002_amiya", squad.get(10));
        assertFalse(squad.contains("char_507_rsnipe"));
    }

    @Test
    void onlyOwnedOperatorsAndOtherFormsOfThePersonCount() {
        JSONObject user = account(1, "char_123_fang");
        assertNull(battleSquad(user, request(user), "main_03-01"));
        user = account(1, "char_123_fang", "char_1013_chen2");
        assertTrue(battleSquad(user, request(user), "main_03-01").contains("char_1013_chen2"));
    }

    @Test
    void autoDeployFriendAndSwitchAreRespected() {
        JSONObject user = account(1, "char_123_fang", "char_010_chen");
        assertNull(battleSquad(user, request(user).fluentPut("isReplay", 1), "main_03-01"));
        JSONObject friend = JSON.parseObject("{\"assistChar\":{\"charId\":\"char_010_chen\"}}");
        assertNull(battleSquad(user, request(user).fluentPut("assistFriend", friend), "main_03-01"));
        ArknightsApplication.serverConfig.getJSONObject("battle").put("storySquad", false);
        assertNull(battleSquad(user, request(user), "main_03-01"));
    }

    @Test
    void worksTogetherWithTheLevelCap() {
        ArknightsApplication.serverConfig = JSON.parseObject("{\"battle\":{}}");
        JSONObject user = account(1, "char_123_fang", "char_002_amiya");
        JSONObject troop = StageLevelCap.lowerForBattle(user, request(user), stages.getJSONObject("main_03-01"), false);
        JSONObject amiya = troop.getJSONObject("chars").getJSONObject("2");
        assertEquals(0, amiya.getIntValue("evolvePhase"));
        assertEquals(40, amiya.getIntValue("level"));
        JSONObject slot = troop.getJSONObject("squads").getJSONObject("0").getJSONArray("slots").getJSONObject(1);
        assertEquals(0, slot.getIntValue("skillIndex"), "a skill she can use at this level");
    }

    @Test
    void theListOnlyNamesRealStagesAndOperators() throws Exception {
        JSONObject all = JSON.parseObject(Files.readString(Path.of(System.getProperty("user.dir"), "data/story_cast.json"))).getJSONObject("stages");
        assertTrue(all.size() > 600);
        for (String sid : all.keySet()) {
            assertNotNull(stages.getJSONObject(sid), sid);
            for (String c : all.getJSONArray(sid).toJavaList(String.class)) {
                assertNotNull(processArray.charDef(c), c);
            }
        }
        assertEquals(StorySquad.castOf("main_03-01"), StorySquad.castOf("main_03-01#f#"));
        assertTrue(StorySquad.castOf("no_such_stage").isEmpty());
    }
}
