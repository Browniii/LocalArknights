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

        mockMvc = MockMvcBuilders.standaloneSetup(new sandboxPerm(), new com.hypergryph.arknights.game.sandboxRest()).build();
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
        JSONObject obj = postAny(uri, secret, jsonBody);
        assertEquals(0, obj.getIntValue("result"), "Non-zero result from " + uri + ": " + obj);
        return obj;
    }

    /** The answer may refuse ("not enough food"), but must have the shape the game reads. */
    private JSONObject postAny(String uri, String secret, String jsonBody) throws Exception {
        MvcResult res = mockMvc.perform(post(uri)
                        .header("secret", secret)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonBody == null ? "{}" : jsonBody))
                .andExpect(status().isOk())
                .andReturn();
        String body = res.getResponse().getContentAsString(StandardCharsets.UTF_8);
        JSONObject obj = JSONObject.parseObject(body);
        assertNotNull(obj, "Null JSON from " + uri);
        assertNotNull(obj.getJSONObject("playerDataDelta"), "Missing playerDataDelta from " + uri);
        return obj;
    }

    @Test
    void every69ClientEndpointsAnswerAndNeverFail() throws Exception {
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
            JSONObject r = postAny(e.getKey(), "test-secret", e.getValue());
            assertFalse(String.valueOf(r.get("error")).contains("handler error"), e.getKey() + ": " + r);
            responses.put(e.getKey(), r);
        }

        // what isn't built yet still has the parts the game reads
        assertNotNull(responses.get("/sandboxPerm/sandboxV2/racing/battleFinish").getJSONObject("myRacer"));
        assertNotNull(responses.get("/sandboxPerm/sandboxV2/racing/register").getJSONObject("name"));
        assertEquals(2, responses.get("/sandboxPerm/sandboxV2/racing/saveMark").getIntValue("mark"));
        assertNotNull(responses.get("/sandboxPerm/sandboxV2/cook").getJSONObject("food"));
        assertNotNull(responses.get("/sandboxPerm/sandboxV2/alchemy").getJSONObject("item"));
        assertNotNull(responses.get("/sandboxPerm/sandboxV2/getChallengeReward").getJSONArray("items"));
        assertTrue(ownedChars(user).stream().allMatch("char_402_tuye"::equals), "only the entry operator: " + ownedChars(user));
    }

    @Test
    void sandboxV2EntryGivesOnlyTuyeAndPlayingDaysGivesNoEndingOperators() throws Exception {
        JSONObject user = newBlankUser();
        sandboxPerm.TEST_USER_PROVIDER = s -> user;

        // Step 1: Enter Tales Within the Sand (createGame) -> RA1-ENTRY -> Tuye
        JSONObject rCreate = postEndpoint("/sandboxPerm/sandboxV2/createGame", "s1", "{\"topicId\":\"sandbox_1\"}");
        JSONObject s1 = user.getJSONObject("sandboxPerm").getJSONObject("template").getJSONObject("SANDBOX_V2").getJSONObject("sandbox_1");
        assertEquals(1, s1.getJSONObject("status").getIntValue("state"), "V2 state should be ACTIVE (1)");
        assertEquals("sandbox_1_tutorial", s1.getJSONObject("main").getJSONObject("game").getString("mapId"));
        assertTrue(s1.getJSONObject("main").getJSONObject("map").getJSONObject("node").containsKey("n3839"));
        JSONObject modified = rCreate.getJSONObject("playerDataDelta").getJSONObject("modified");
        assertNotNull(modified.getJSONObject("troop"));
        assertNotNull(modified.getJSONObject("building").getJSONObject("chars"));
        assertEquals(Set.of("char_402_tuye"), ownedChars(user), "createGame must grant Tuye (RA1-ENTRY)");

        // Battles, days, base upgrades and settlements are not endings
        for (int i = 0; i < 5; i++) {
            postEndpoint("/sandboxPerm/sandboxV2/battleFinish", "s1", "{\"topicId\":\"sandbox_1\"}");
            postEndpoint("/sandboxPerm/sandboxV2/monthBattleFinish", "s1", "{\"topicId\":\"sandbox_1\"}");
            postEndpoint("/sandboxPerm/sandboxV2/baseUpgrade", "s1", "{\"topicId\":\"sandbox_1\"}");
            postEndpoint("/sandboxPerm/sandboxV2/nextDay", "s1", "{\"topicId\":\"sandbox_1\"}");
            postEndpoint("/sandboxPerm/sandboxV2/settleDay", "s1", "{\"topicId\":\"sandbox_1\"}");
        }
        JSONObject rSettle = postEndpoint("/sandboxPerm/sandboxV2/settleGame", "s1", "{\"topicId\":\"sandbox_1\"}");
        assertNull(rSettle.getJSONObject("playerDataDelta").getJSONObject("modified").getJSONObject("troop"));
        s1 = user.getJSONObject("sandboxPerm").getJSONObject("template").getJSONObject("SANDBOX_V2").getJSONObject("sandbox_1");
        assertEquals(0, s1.getJSONObject("status").getIntValue("state"), "settleGame ends the game");
        assertEquals(Set.of("char_402_tuye"), ownedChars(user));
    }

    @Test
    void sandboxV3StateTransitionsWorkAndGiveNoEndingOperators() throws Exception {
        JSONObject user = newBlankUser();
        sandboxPerm.TEST_USER_PROVIDER = s -> user;

        postEndpoint("/sandboxPerm/sandboxV3/createGame", "s2",
                "{\"topicId\":\"sandbox_2\",\"nodeId\":\"sandbox_2_node_01\",\"difficultyId\":\"difficulty_0\"}");
        JSONObject s2 = user.getJSONObject("sandboxPerm").getJSONObject("template").getJSONObject("SANDBOX_V3").getJSONObject("sandbox_2");
        assertNotNull(s2.getJSONObject("current"));
        for (String step : new String[]{"chooseBand", "initRecruit", "battleStart", "battleFinish", "nextDay"}) {
            JSONObject r = postAny("/sandboxPerm/sandboxV3/" + step, "s2",
                    "{\"topicId\":\"sandbox_2\",\"bandId\":\"band_farmer\",\"ownChars\":[],\"sandboxV3Data\":{}}");
            assertFalse(String.valueOf(r.get("error")).contains("handler error"), step + ": " + r);
        }

        postEndpoint("/sandboxPerm/sandboxV3/settleGame", "s2", "{\"topicId\":\"sandbox_2\"}");
        assertNull(s2.get("current"));
        assertTrue(ownedChars(user).isEmpty(), "no battle or settlement is an ending: " + ownedChars(user));
    }

    @Test
    void raEndingStoriesGrantTheirOperatorsOnceEach() throws Exception {
        JSONObject user = newBlankUser();
        sandboxPerm.TEST_USER_PROVIDER = s -> user;

        // Enter Tales Within the Sand first (RA1-ENTRY -> Tuye), exactly as a player would.
        postEndpoint("/sandboxPerm/sandboxV2/createGame", "s1", "{\"topicId\":\"sandbox_1\"}");
        assertEquals(Set.of("char_402_tuye"), ownedChars(user), "entry gives only Tuye");

        // Reaching an ending plays its story. /story/finishStory sends the ending's file path;
        // StoryAtlasHelper.onStoryRead maps it (RA_STORY_KEYS) to the game-mode reward. CN view (isGlobal=false).
        JSONArray drops = new JSONArray();
        List<String> end1 = StoryAtlasHelper.onStoryRead(
                user, 1L, "Obt/SandboxPerm/sandbox_1/sandbox_1_ending_1", drops, false);
        assertEquals(Set.of("char_215_mantic"), new HashSet<>(end1), "RA1 ending 1 -> Manticore");

        List<String> end3 = StoryAtlasHelper.onStoryRead(
                user, 1L, "Obt/SandboxPerm/sandbox_2/sandbox_2_ending_3", drops, false);
        assertEquals(Set.of("char_433_windft"), new HashSet<>(end3), "RA2 ending 3 -> Windflit");

        // RA2 ending 4 pays out two reward operators and their linked companions in one go.
        List<String> end4 = StoryAtlasHelper.onStoryRead(
                user, 1L, "Obt/SandboxPerm/sandbox_2/sandbox_2_ending_4", drops, false);
        assertEquals(
                Set.of("char_127_estell", "char_183_skgoat", "char_275_breeze", "char_446_aroma", "char_484_robrta"),
                new HashSet<>(end4), "RA2 ending 4 -> Estelle+Aroma and their companions");

        // Every reward operator is in the account now; charGet drops were handed back for the popup.
        assertEquals(Set.of("char_402_tuye", "char_215_mantic", "char_433_windft", "char_127_estell",
                        "char_183_skgoat", "char_275_breeze", "char_446_aroma", "char_484_robrta"),
                ownedChars(user), "all eight RA operators owned");
        assertEquals(7, drops.size(), "seven charGet drops (Tuye came from the entry call, not these)");

        // Replaying an ending grants nothing again (one gift per operator).
        assertTrue(StoryAtlasHelper.onStoryRead(
                        user, 1L, "Obt/SandboxPerm/sandbox_2/sandbox_2_ending_4", new JSONArray(), false).isEmpty(),
                "replaying an ending must not grant a second copy");
    }

    @Test
    void madeUpTalesAreReplacedAndRealProgressStays() {
        JSONObject user = newBlankUser();
        JSONObject v2 = sandboxPerm.ensureSandboxPerm(user).getJSONObject("template").getJSONObject("SANDBOX_V2");
        v2.put("sandbox_1", JSONObject.parseObject("{\"status\":{\"state\":1},\"main\":{\"game\":{\"day\":3}}}"));
        sandboxPerm.ensureSandboxPerm(user);
        assertNotNull(v2.getJSONObject("sandbox_1").getJSONObject("collect"), "the old made-up state had no such part");
        v2.getJSONObject("sandbox_1").getJSONObject("status").put("state", 1);
        String mine = v2.toJSONString();
        sandboxPerm.ensureSandboxPerm(user);
        assertEquals(mine, v2.toJSONString());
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
