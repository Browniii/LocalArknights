package com.hypergryph.arknights;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.function.StoryAtlasHelper;
import com.hypergryph.arknights.game.sandboxPerm;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SandboxPermAndAtlasTest {

    private static MockMvc mockMvc;
    private static Path rootDir;

    @BeforeAll
    static void setup() throws Exception {
        rootDir = Path.of(System.getProperty("user.dir"), "LocalArknights_rootlocation");
        assertTrue(Files.isDirectory(rootDir), "Expected LocalArknights_rootlocation at " + rootDir);
        System.setProperty("user.dir", rootDir.toAbsolutePath().toString());

        ArknightsApplication.serverConfig = JSONObject.parseObject(
                Files.readString(rootDir.resolve("config.json"), StandardCharsets.UTF_8));
        ArknightsApplication.characterJson = JSONObject.parseObject(
                Files.readString(rootDir.resolve("data/excel/character_table.json"), StandardCharsets.UTF_8));
        ArknightsApplication.DefaultSyncData = JSONObject.parseObject(
                Files.readString(rootDir.resolve("data/defaultSyncData.json"), StandardCharsets.UTF_8));
        ArknightsApplication.lastReloadTs = System.currentTimeMillis();

        mockMvc = MockMvcBuilders.standaloneSetup(new sandboxPerm()).build();
    }

    @AfterEach
    void cleanupHook() {
        sandboxPerm.TEST_USER_PROVIDER = null;
    }

    private JSONObject newBlankUser() {
        JSONObject user = JSONObject.parseObject(ArknightsApplication.DefaultSyncData.toJSONString());
        user.getJSONObject("troop").put("chars", new JSONObject(true));
        user.getJSONObject("troop").put("curCharInstId", 1);
        user.remove(StoryAtlasHelper.CLAIMED_KEY);
        return user;
    }

    private Set<String> ownedChars(JSONObject user) {
        Set<String> out = new HashSet<>();
        JSONObject chars = user.getJSONObject("troop").getJSONObject("chars");
        for (String inst : chars.keySet()) {
            out.add(chars.getJSONObject(inst).getString("charId"));
        }
        return out;
    }

    private JSONObject postEndpoint(String uri, String secret, String jsonBody) throws Exception {
        MvcResult res = mockMvc.perform(post(uri)
                        .header("secret", secret)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonBody == null ? "{}" : jsonBody))
                .andExpect(status().isOk())
                .andReturn();
        String body = res.getResponse().getContentAsString(StandardCharsets.UTF_8);
        JSONObject obj = JSONObject.parseObject(body);
        assertNotNull(obj, "Null JSON from " + uri);
        assertEquals(0, obj.getIntValue("result"), "Non-zero result from " + uri + ": " + body);
        assertNotNull(obj.getJSONObject("playerDataDelta"), "Missing playerDataDelta from " + uri);
        return obj;
    }

    @Test
    void all69ClientEndpointsExecuteWithRealUserAndMatchIl2CppDtos() throws Exception {
        JSONObject user = newBlankUser();
        sandboxPerm.TEST_USER_PROVIDER = s -> user;

        // Every single URL literal extracted from CN & EN global-metadata.dat (69 total)
        Map<String, String> payloads = new LinkedHashMap<>();
        payloads.put("/sandboxPerm/changeTopic", "{\"topicId\":\"sandbox_1\"}");
        payloads.put("/sandboxPerm/pinTopic", "{\"topicId\":\"sandbox_1\"}");
        // V2 (41 endpoints)
        payloads.put("/sandboxPerm/sandboxV2/createGame", "{\"topicId\":\"sandbox_1\"}");
        payloads.put("/sandboxPerm/sandboxV2/setSquad", "{\"topicId\":\"sandbox_1\",\"index\":0,\"slots\":[1],\"tools\":[]}");
        payloads.put("/sandboxPerm/sandboxV2/battleStart", "{\"topicId\":\"sandbox_1\",\"nodeId\":\"n12B9\",\"squadIdx\":0}");
        payloads.put("/sandboxPerm/sandboxV2/battleFinish", "{\"topicId\":\"sandbox_1\",\"sandboxV2Data\":{}}");
        payloads.put("/sandboxPerm/sandboxV2/monthBattleStart", "{\"topicId\":\"sandbox_1\",\"squadIdx\":0,\"monthRushId\":\"m1\"}");
        payloads.put("/sandboxPerm/sandboxV2/monthBattleFinish", "{\"topicId\":\"sandbox_1\"}");
        payloads.put("/sandboxPerm/sandboxV2/racing/battleStart", "{\"topicId\":\"sandbox_1\",\"nodeId\":\"n12B9\",\"instId\":1}");
        payloads.put("/sandboxPerm/sandboxV2/racing/battleFinish", "{\"topicId\":\"sandbox_1\",\"racingData\":{}}");
        payloads.put("/sandboxPerm/sandboxV2/racing/register", "{\"topicId\":\"sandbox_1\",\"instId\":1}");
        payloads.put("/sandboxPerm/sandboxV2/racing/learnTalent", "{\"topicId\":\"sandbox_1\",\"instId\":1}");
        payloads.put("/sandboxPerm/sandboxV2/racing/saveMark", "{\"topicId\":\"sandbox_1\",\"instId\":1,\"mark\":2}");
        payloads.put("/sandboxPerm/sandboxV2/racing/release", "{\"topicId\":\"sandbox_1\",\"instIds\":[1],\"tmp\":false}");
        payloads.put("/sandboxPerm/sandboxV2/extract", "{\"topicId\":\"sandbox_1\",\"material\":{},\"food\":{}}");
        payloads.put("/sandboxPerm/sandboxV2/cook", "{\"topicId\":\"sandbox_1\",\"main\":\"sandbox_1_crab\",\"sub\":[],\"count\":1}");
        payloads.put("/sandboxPerm/sandboxV2/eatFood", "{\"topicId\":\"sandbox_1\",\"charInstId\":1,\"foodInstId\":\"1\"}");
        payloads.put("/sandboxPerm/sandboxV2/build", "{\"topicId\":\"sandbox_1\",\"itemId\":\"sandbox_1_building_1\",\"count\":1,\"autoSquad\":false}");
        payloads.put("/sandboxPerm/sandboxV2/alchemy", "{\"topicId\":\"sandbox_1\",\"recipeId\":\"sandbox_1_gold\",\"count\":1}");
        payloads.put("/sandboxPerm/sandboxV2/shopBuy", "{\"topicId\":\"sandbox_1\",\"index\":0,\"count\":1}");
        payloads.put("/sandboxPerm/sandboxV2/eventChoice", "{\"topicId\":\"sandbox_1\",\"nodeId\":\"n35C1\",\"eventId\":\"e1\",\"choiceId\":\"c1\"}");
        payloads.put("/sandboxPerm/sandboxV2/startMission", "{\"topicId\":\"sandbox_1\",\"nodeId\":\"n35C1\",\"eventId\":\"e1\",\"choiceId\":\"c1\",\"charList\":[1]}");
        payloads.put("/sandboxPerm/sandboxV2/homeBuildSave", "{\"topicId\":\"sandbox_1\",\"nodeId\":\"nB32E\",\"operation\":[],\"catchedAnimals\":[]}");
        payloads.put("/sandboxPerm/sandboxV2/baseUpgrade", "{\"topicId\":\"sandbox_1\"}");
        payloads.put("/sandboxPerm/sandboxV2/unlockTech", "{\"topicId\":\"sandbox_1\",\"techId\":\"sandbox_1_tech_1\"}");
        payloads.put("/sandboxPerm/sandboxV2/switchMode", "{\"topicId\":\"sandbox_1\",\"mode\":1}");
        payloads.put("/sandboxPerm/sandboxV2/setSupply", "{\"topicId\":\"sandbox_1\",\"charList\":[1]}");
        payloads.put("/sandboxPerm/sandboxV2/removeSupply", "{\"topicId\":\"sandbox_1\",\"charInstId\":1}");
        payloads.put("/sandboxPerm/sandboxV2/discardAp", "{\"topicId\":\"sandbox_1\"}");
        payloads.put("/sandboxPerm/sandboxV2/nextDay", "{\"topicId\":\"sandbox_1\"}");
        payloads.put("/sandboxPerm/sandboxV2/settleDay", "{\"topicId\":\"sandbox_1\"}");
        payloads.put("/sandboxPerm/sandboxV2/load", "{\"topicId\":\"sandbox_1\",\"day\":1}");
        payloads.put("/sandboxPerm/sandboxV2/guideLoad", "{\"topicId\":\"sandbox_1\"}");
        payloads.put("/sandboxPerm/sandboxV2/riftSetDifficulty", "{\"topicId\":\"sandbox_1\",\"difficulty\":1}");
        payloads.put("/sandboxPerm/sandboxV2/riftSetTeam", "{\"topicId\":\"sandbox_1\",\"team\":1}");
        payloads.put("/sandboxPerm/sandboxV2/riftCreate", "{\"topicId\":\"sandbox_1\"}");
        payloads.put("/sandboxPerm/sandboxV2/riftSettle", "{\"topicId\":\"sandbox_1\"}");
        payloads.put("/sandboxPerm/sandboxV2/riftClose", "{\"topicId\":\"sandbox_1\"}");
        payloads.put("/sandboxPerm/sandboxV2/enterChallenge", "{\"topicId\":\"sandbox_1\"}");
        payloads.put("/sandboxPerm/sandboxV2/getChallengeReward", "{\"topicId\":\"sandbox_1\",\"rewardIds\":[\"r1\"]}");
        payloads.put("/sandboxPerm/sandboxV2/settleChallenge", "{\"topicId\":\"sandbox_1\"}");
        payloads.put("/sandboxPerm/sandboxV2/exitChallenge", "{\"topicId\":\"sandbox_1\"}");
        payloads.put("/sandboxPerm/sandboxV2/settleGame", "{\"topicId\":\"sandbox_1\"}");
        // V3 (26 endpoints)
        payloads.put("/sandboxPerm/sandboxV3/createGame", "{\"topicId\":\"sandbox_2\",\"nodeId\":\"sandbox_2_node_01\",\"difficultyId\":\"difficulty_0\"}");
        payloads.put("/sandboxPerm/sandboxV3/chooseBand", "{\"topicId\":\"sandbox_2\",\"bandId\":\"band_farmer\"}");
        payloads.put("/sandboxPerm/sandboxV3/initRecruit", "{\"topicId\":\"sandbox_2\",\"ownChars\":[1],\"assistFriend\":null}");
        payloads.put("/sandboxPerm/sandboxV3/battleStart", "{\"topicId\":\"sandbox_2\"}");
        payloads.put("/sandboxPerm/sandboxV3/battleFinish", "{\"topicId\":\"sandbox_2\",\"sandboxV3Data\":{}}");
        payloads.put("/sandboxPerm/sandboxV3/nextDay", "{\"topicId\":\"sandbox_2\"}");
        payloads.put("/sandboxPerm/sandboxV3/getDailyRecruitList", "{\"topicId\":\"sandbox_2\",\"refresh\":false}");
        payloads.put("/sandboxPerm/sandboxV3/dailyRecruit", "{\"topicId\":\"sandbox_2\",\"ownChar\":1,\"thirdChar\":null}");
        payloads.put("/sandboxPerm/sandboxV3/eatFood", "{\"topicId\":\"sandbox_2\",\"charInstId\":1,\"cookbook\":\"sandbox_2_food_1\",\"sub\":[]}");
        payloads.put("/sandboxPerm/sandboxV3/eventChoice", "{\"topicId\":\"sandbox_2\",\"choiceId\":\"c1\",\"charList\":[]}");
        payloads.put("/sandboxPerm/sandboxV3/shopBuy", "{\"topicId\":\"sandbox_2\",\"index\":0,\"count\":1}");
        payloads.put("/sandboxPerm/sandboxV3/shopSell", "{\"topicId\":\"sandbox_2\",\"itemId\":\"sandbox_2_wood\",\"count\":1}");
        payloads.put("/sandboxPerm/sandboxV3/shopRefresh", "{\"topicId\":\"sandbox_2\"}");
        payloads.put("/sandboxPerm/sandboxV3/shopBuyRecruit", "{\"topicId\":\"sandbox_2\"}");
        payloads.put("/sandboxPerm/sandboxV3/homeEnter", "{\"topicId\":\"sandbox_2\"}");
        payloads.put("/sandboxPerm/sandboxV3/homeSave", "{\"topicId\":\"sandbox_2\"}");
        payloads.put("/sandboxPerm/sandboxV3/homeUpgrade", "{\"topicId\":\"sandbox_2\"}");
        payloads.put("/sandboxPerm/sandboxV3/homeShopBuy", "{\"topicId\":\"sandbox_2\",\"goodId\":\"g1\",\"count\":1}");
        payloads.put("/sandboxPerm/sandboxV3/homeShopSell", "{\"topicId\":\"sandbox_2\",\"itemId\":\"sandbox_2_wood\",\"count\":1}");
        payloads.put("/sandboxPerm/sandboxV3/changeDefend", "{\"topicId\":\"sandbox_2\",\"zoneId\":\"z_2_1\",\"operate\":0,\"chars\":[]}");
        payloads.put("/sandboxPerm/sandboxV3/switchMode", "{\"topicId\":\"sandbox_2\",\"modeId\":\"sandbox_2_mode_safe\"}");
        payloads.put("/sandboxPerm/sandboxV3/unlockTech", "{\"topicId\":\"sandbox_2\",\"techId\":\"t1\"}");
        payloads.put("/sandboxPerm/sandboxV3/productionRefresh", "{\"topicId\":\"sandbox_2\"}");
        payloads.put("/sandboxPerm/sandboxV3/productionHarvest", "{\"topicId\":\"sandbox_2\"}");
        payloads.put("/sandboxPerm/sandboxV3/settleGame", "{\"topicId\":\"sandbox_2\"}");
        payloads.put("/sandboxPerm/sandboxV3/giveUpGame", "{\"topicId\":\"sandbox_2\"}");

        assertEquals(69, payloads.size(), "Must cover all 69 client endpoints");

        Map<String, JSONObject> responses = new HashMap<>();
        for (Map.Entry<String, String> e : payloads.entrySet()) {
            responses.put(e.getKey(), postEndpoint(e.getKey(), "test-secret", e.getValue()));
        }

        // Exact IL2CPP DTO response field assertions
        JSONObject v2Bs = responses.get("/sandboxPerm/sandboxV2/battleStart");
        assertNotNull(v2Bs.getString("battleId"));
        assertTrue(v2Bs.containsKey("isEnemyRush") && v2Bs.containsKey("extraRunes") && v2Bs.containsKey("lureInsect")
                && v2Bs.containsKey("shinyAnimals") && v2Bs.containsKey("shinyUniEnemy"));

        JSONObject v2Bf = responses.get("/sandboxPerm/sandboxV2/battleFinish");
        assertTrue(v2Bf.getBooleanValue("success"));
        assertTrue(v2Bf.containsKey("isEnemyRush") && v2Bf.containsKey("enemyRushCount"));
        JSONArray v2Rew = v2Bf.getJSONArray("rewards");
        assertNotNull(v2Rew);
        assertFalse(v2Rew.isEmpty());
        // Verify V2 battle rewards ONLY contain valid SandboxV2CommonRewardItem {id, count}, never CHAR
        for (int i = 0; i < v2Rew.size(); i++) {
            JSONObject r = v2Rew.getJSONObject(i);
            assertTrue(r.getString("id").startsWith("sandbox_1_"), "Unexpected V2 reward id: " + r);
            assertFalse(r.containsKey("type"), "SandboxV2CommonRewardItem must not contain CHAR type");
        }
        assertNotNull(v2Bf.getJSONArray("randomRewards"));

        assertTrue(responses.get("/sandboxPerm/sandboxV2/monthBattleFinish").getBooleanValue("firstPass"));
        assertNotNull(responses.get("/sandboxPerm/sandboxV2/racing/battleFinish").getJSONObject("myRacer"));
        assertNotNull(responses.get("/sandboxPerm/sandboxV2/racing/register").getJSONObject("name"));
        assertTrue(responses.get("/sandboxPerm/sandboxV2/racing/learnTalent").containsKey("talent"));
        assertEquals(2, responses.get("/sandboxPerm/sandboxV2/racing/saveMark").getIntValue("mark"));
        assertNotNull(responses.get("/sandboxPerm/sandboxV2/extract").getJSONObject("item"));
        assertNotNull(responses.get("/sandboxPerm/sandboxV2/cook").getJSONObject("food"));
        assertNotNull(responses.get("/sandboxPerm/sandboxV2/build").getJSONObject("item"));
        assertNotNull(responses.get("/sandboxPerm/sandboxV2/alchemy").getJSONObject("item"));
        assertNotNull(responses.get("/sandboxPerm/sandboxV2/shopBuy").getJSONObject("item"));
        assertTrue(responses.get("/sandboxPerm/sandboxV2/eventChoice").getBooleanValue("finish"));
        assertTrue(responses.get("/sandboxPerm/sandboxV2/startMission").getBooleanValue("finish"));
        assertNotNull(responses.get("/sandboxPerm/sandboxV2/getChallengeReward").getJSONArray("items"));

        // V3 DTO checks
        assertTrue(responses.get("/sandboxPerm/sandboxV3/battleStart").containsKey("battleShopId"));
        JSONObject v3Recruit = responses.get("/sandboxPerm/sandboxV3/getDailyRecruitList");
        assertNotNull(v3Recruit.getJSONArray("subProfessionList"));
        assertNotNull(v3Recruit.getJSONArray("tempCharList"));
        assertNotNull(v3Recruit.getJSONArray("rookieCharList"));
        JSONObject v3Settle = responses.get("/sandboxPerm/sandboxV3/settleGame");
        assertNotNull(v3Settle.getJSONObject("score").getInteger("totalScore"));
        assertNotNull(v3Settle.getJSONObject("reward").getJSONArray("first"));
        assertNotNull(v3Settle.getJSONObject("detail"));
        assertTrue(responses.get("/sandboxPerm/sandboxV3/eventChoice").getBooleanValue("finish"));
        assertNotNull(responses.get("/sandboxPerm/sandboxV3/homeUpgrade").getJSONArray("items"));
        assertNotNull(responses.get("/sandboxPerm/sandboxV3/shopBuy").getJSONArray("items"));
    }

    @Test
    void sandboxV2LiveControllerFlowTriggersAll9ReclamationAlgorithmOperators() throws Exception {
        JSONObject user = newBlankUser();
        sandboxPerm.TEST_USER_PROVIDER = s -> user;

        // Step 1: Enter Tales Within the Sand (createGame) -> RA1-ENTRY -> Tuye
        JSONObject rCreate = postEndpoint("/sandboxPerm/sandboxV2/createGame", "s1", "{\"topicId\":\"sandbox_1\"}");
        JSONObject s1 = user.getJSONObject("sandboxPerm").getJSONObject("template").getJSONObject("SANDBOX_V2").getJSONObject("sandbox_1");
        assertEquals(1, s1.getJSONObject("status").getIntValue("state"), "V2 state should be ACTIVE (1)");
        assertEquals("sandbox_1_main_0", s1.getJSONObject("main").getJSONObject("game").getString("mapId"));
        assertTrue(s1.getJSONObject("main").getJSONObject("map").getJSONObject("node").containsKey("nB32E"));
        assertNotNull(rCreate.getJSONObject("playerDataDelta").getJSONObject("modified").getJSONObject("troop"));
        assertEquals(Set.of("char_402_tuye"), ownedChars(user), "createGame must grant Tuye (RA1-ENTRY)");

        // Step 2: 1st battleFinish -> RA1 Reward -> Kestrel
        postEndpoint("/sandboxPerm/sandboxV2/battleFinish", "s1", "{\"topicId\":\"sandbox_1\"}");
        assertTrue(ownedChars(user).contains("char_4023_rfalcn"), "1st battleFinish must grant Kestrel");

        // Step 3: 2nd battleFinish -> RA1-END-1 -> Manticore
        postEndpoint("/sandboxPerm/sandboxV2/battleFinish", "s1", "{\"topicId\":\"sandbox_1\"}");
        assertTrue(ownedChars(user).contains("char_215_mantic"), "2nd battleFinish must grant Manticore");

        // Step 4: 3rd battleFinish -> RA2-END-3 -> Windflit
        postEndpoint("/sandboxPerm/sandboxV2/battleFinish", "s1", "{\"topicId\":\"sandbox_1\"}");
        assertTrue(ownedChars(user).contains("char_433_windft"), "3rd battleFinish must grant Windflit");

        // Step 5: 4th battleFinish -> RA2-END-4 -> Estelle (+Earthspirit, Breeze) & Aroma (+Roberta)
        postEndpoint("/sandboxPerm/sandboxV2/battleFinish", "s1", "{\"topicId\":\"sandbox_1\"}");
        Set<String> all9 = Set.of(
                "char_402_tuye", "char_4023_rfalcn", "char_215_mantic", "char_433_windft",
                "char_127_estell", "char_183_skgoat", "char_275_breeze",
                "char_446_aroma", "char_484_robrta"
        );
        assertEquals(all9, ownedChars(user), "All 9 RA operators must be granted by V2 progression");

        // Verify idempotency on subsequent settleGame
        JSONObject rSettle = postEndpoint("/sandboxPerm/sandboxV2/settleGame", "s1", "{\"topicId\":\"sandbox_1\"}");
        assertNull(rSettle.getJSONObject("playerDataDelta").getJSONObject("modified").getJSONObject("troop"),
                "No duplicate troop grants on second trigger");
        assertEquals(0, s1.getJSONObject("status").getIntValue("state"), "settleGame resets state to INACTIVE (0)");
    }

    @Test
    void sandboxV3StateTransitionsAndRa2TriggersWorkEndToEnd() throws Exception {
        JSONObject user = newBlankUser();
        sandboxPerm.TEST_USER_PROVIDER = s -> user;

        postEndpoint("/sandboxPerm/sandboxV3/createGame", "s2",
                "{\"topicId\":\"sandbox_2\",\"nodeId\":\"sandbox_2_node_01\",\"difficultyId\":\"difficulty_0\"}");
        JSONObject s2 = user.getJSONObject("sandboxPerm").getJSONObject("template").getJSONObject("SANDBOX_V3").getJSONObject("sandbox_2");
        assertEquals(1, s2.getJSONObject("current").getIntValue("state"), "BAND_SELECT = 1");

        postEndpoint("/sandboxPerm/sandboxV3/chooseBand", "s2", "{\"topicId\":\"sandbox_2\",\"bandId\":\"band_farmer\"}");
        assertEquals(2, s2.getJSONObject("current").getIntValue("state"), "INIT_GAP = 2");

        postEndpoint("/sandboxPerm/sandboxV3/initRecruit", "s2", "{\"topicId\":\"sandbox_2\",\"ownChars\":[1]}");
        assertEquals(6, s2.getJSONObject("current").getIntValue("state"), "NORM_GAP = 6");

        postEndpoint("/sandboxPerm/sandboxV3/battleFinish", "s2", "{\"topicId\":\"sandbox_2\"}");
        assertEquals(4, s2.getJSONObject("current").getIntValue("state"), "GAP_REPORT = 4");
        assertEquals(2, s2.getJSONObject("map").getJSONObject("node").getJSONObject("sandbox_2_node_01").getIntValue("state"), "node PASSED = 2");
        assertTrue(ownedChars(user).containsAll(Set.of(
                "char_433_windft", "char_127_estell", "char_183_skgoat", "char_275_breeze", "char_446_aroma", "char_484_robrta"
        )), "V3 battleFinish must grant RA2-END-3 & RA2-END-4 ops (+ companions)");

        postEndpoint("/sandboxPerm/sandboxV3/nextDay", "s2", "{\"topicId\":\"sandbox_2\"}");
        assertEquals(2, s2.getJSONObject("current").getJSONObject("game").getIntValue("day"));

        postEndpoint("/sandboxPerm/sandboxV3/settleGame", "s2", "{\"topicId\":\"sandbox_2\"}");
        assertNull(s2.get("current"));
    }

    @Test
    void goldCertStoreCompanionAutoGrantAndLegacyBackfillWork() {
        JSONObject user = newBlankUser();
        List<String> estelleComp = StoryAtlasHelper.grantCompanionsFor(user, 1L, "char_127_estell", new JSONArray(), false);
        assertEquals(Set.of("char_183_skgoat", "char_275_breeze"), new HashSet<>(estelleComp));
        List<String> aromaComp = StoryAtlasHelper.grantCompanionsFor(user, 1L, "char_446_aroma", new JSONArray(), false);
        assertEquals(Set.of("char_484_robrta"), new HashSet<>(aromaComp));

        JSONObject legacyUser = new JSONObject(true);
        JSONObject sp = sandboxPerm.ensureSandboxPerm(legacyUser);
        assertNotNull(sp.getJSONObject("summary").getJSONObject("SANDBOX_V2").getJSONObject("sandbox_1"));
        assertNotNull(sp.getJSONObject("summary").getJSONObject("SANDBOX_V3").getJSONObject("sandbox_2"));
        assertNotNull(sp.getJSONObject("template").getJSONObject("SANDBOX_V2").getJSONObject("sandbox_1"));
        assertNotNull(sp.getJSONObject("template").getJSONObject("SANDBOX_V3").getJSONObject("sandbox_2"));
    }
}
