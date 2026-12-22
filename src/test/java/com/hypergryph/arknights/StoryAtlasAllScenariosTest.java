package com.hypergryph.arknights;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.chartemplate.AmiyaTemplate;
import com.hypergryph.arknights.core.function.EnCatalog;
import com.hypergryph.arknights.core.function.StoryAtlasHelper;
import com.hypergryph.arknights.core.work.processArray;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StoryAtlasAllScenariosTest {

    private static Path rootDir;

    @BeforeAll
    static void setup() throws Exception {
        Path wd = Path.of(System.getProperty("user.dir"));
        rootDir = Files.isDirectory(wd.resolve("LocalArknights_rootlocation"))
                ? wd.resolve("LocalArknights_rootlocation") : wd;
        assertTrue(Files.isDirectory(rootDir.resolve("data")), "Expected data/ under " + rootDir);
        System.setProperty("user.dir", rootDir.toAbsolutePath().toString());

        ArknightsApplication.serverConfig = JSONObject.parseObject(
                Files.readString(rootDir.resolve("config.json"), StandardCharsets.UTF_8));
        ArknightsApplication.characterJson = JSONObject.parseObject(
                Files.readString(rootDir.resolve("data/excel/character_table.json"), StandardCharsets.UTF_8));
        ArknightsApplication.charPatchTable = JSONObject.parseObject(
                Files.readString(rootDir.resolve("data/excel/char_patch_table.json"), StandardCharsets.UTF_8));
        ArknightsApplication.DefaultSyncData = JSONObject.parseObject(
                Files.readString(rootDir.resolve("data/defaultSyncData.json"), StandardCharsets.UTF_8));
        ArknightsApplication.lastReloadTs = System.currentTimeMillis();
    }

    @AfterEach
    void restoreEnabled() {
        ArknightsApplication.serverConfig.getJSONObject("server").put("storyAtlasUnlock", true);
        ArknightsApplication.serverConfig.getJSONObject("server").put("catalogMode", "cn");
    }

    private JSONObject newBlankUser(boolean keepAmiya) {
        JSONObject user = JSONObject.parseObject(ArknightsApplication.DefaultSyncData.toJSONString());
        JSONObject origChars = user.getJSONObject("troop").getJSONObject("chars");
        JSONObject kept = new JSONObject(true);
        int maxInst = 1;
        if (keepAmiya && origChars != null) {
            for (String k : origChars.keySet()) {
                JSONObject c = origChars.getJSONObject(k);
                if (c != null && "char_002_amiya".equals(c.getString("charId"))) {
                    // E2 Amiya so Guard/Medic patch skills unlock cleanly
                    c.put("evolvePhase", 2);
                    c.put("level", 1);
                    kept.put(k, c);
                    maxInst = Math.max(maxInst, Integer.parseInt(k));
                }
            }
        }
        user.getJSONObject("troop").put("chars", kept);
        user.getJSONObject("troop").put("curCharInstId", maxInst);
        user.getJSONObject("inventory").clear();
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

    @Test
    void scenario1_2_3_stageClearCompanionLinkIdempotencyAndChallengeModeSuffix() {
        JSONObject user = newBlankUser(false);
        JSONArray drops = new JSONArray();

        // main_00-11 grants Melantha (char_208_melan) + linked companion Cardigan (char_209_ardign)
        List<String> got = StoryAtlasHelper.onStageCleared(user, 1L, "main_00-11", drops, false);
        assertTrue(got.contains("char_208_melan"), "Melantha must drop on main_00-11");
        assertTrue(got.contains("char_209_ardign"), "Linked companion Cardigan must drop alongside Melantha");
        assertEquals(got.size(), drops.size(), "Every granted operator must emit a CHAR drop item");
        for (int i = 0; i < drops.size(); i++) {
            assertEquals("CHAR", drops.getJSONObject(i).getString("type"));
            assertEquals(1, drops.getJSONObject(i).getIntValue("count"));
        }
        // Verify E0 Lv.1 Pot 1 in troop.chars AND building.chars AND dexNav
        JSONObject chars = user.getJSONObject("troop").getJSONObject("chars");
        boolean foundMelan = false;
        for (String inst : chars.keySet()) {
            JSONObject c = chars.getJSONObject(inst);
            if ("char_208_melan".equals(c.getString("charId"))) {
                foundMelan = true;
                assertEquals(0, c.getIntValue("evolvePhase"));
                assertEquals(1, c.getIntValue("level"));
                assertEquals(0, c.getIntValue("potentialRank"));
                assertTrue(user.getJSONObject("building").getJSONObject("chars").containsKey(inst), "Must add to building.chars");
            }
        }
        assertTrue(foundMelan);
        assertTrue(user.getJSONObject("dexNav").getJSONObject("character").containsKey("char_208_melan"));

        // Re-clearing normal OR Challenge Mode (#f#) must be 100% idempotent
        assertTrue(StoryAtlasHelper.onStageCleared(user, 1L, "main_00-11", new JSONArray(), false).isEmpty());
        assertTrue(StoryAtlasHelper.onStageCleared(user, 1L, "main_00-11#f#", new JSONArray(), false).isEmpty());

        // Clearing a Challenge Mode (#f#) stage FIRST on a fresh user still matches base stageId
        JSONObject cmUser = newBlankUser(false);
        List<String> cmGot = StoryAtlasHelper.onStageCleared(cmUser, 1L, "main_00-11#f#", new JSONArray(), false);
        assertTrue(cmGot.contains("char_208_melan") && cmGot.contains("char_209_ardign"));
    }

    @Test
    void scenario4_alreadyOwnedOperatorGrantsPotentialTokenAndNoDuplicateInstance() {
        JSONObject user = newBlankUser(false);
        // Simulate player already owning Melantha from Gacha
        processArray.grantChar(user, "char_208_melan", 1);
        int instCountBefore = user.getJSONObject("troop").getJSONObject("chars").size();
        int potBefore = user.getJSONObject("inventory").getIntValue("p_char_208_melan");

        List<String> got = StoryAtlasHelper.onStageCleared(user, 1L, "main_00-11", new JSONArray(), false);
        assertTrue(got.contains("char_208_melan"), "First-time story node still triggers for already-owned op");
        assertTrue(got.contains("char_209_ardign"), "Unowned linked companion Cardigan is still granted");

        // Melantha should NOT have a 2nd troop instance; she must receive +1 Potential token!
        long melanInstances = user.getJSONObject("troop").getJSONObject("chars").values().stream()
                .filter(v -> "char_208_melan".equals(((JSONObject) v).getString("charId"))).count();
        assertEquals(1, melanInstances, "Must never duplicate existing char instance");
        assertEquals(potBefore + 1, user.getJSONObject("inventory").getIntValue("p_char_208_melan"),
                "Already-owned operator must receive +1 potential token");
        assertTrue(user.getJSONObject("troop").getJSONObject("chars").size() > instCountBefore, "Companion Cardigan added");

        // Re-clearing must NOT farm additional tokens
        assertTrue(StoryAtlasHelper.onStageCleared(user, 1L, "main_00-11", new JSONArray(), false).isEmpty());
        assertEquals(potBefore + 1, user.getJSONObject("inventory").getIntValue("p_char_208_melan"));
    }

    @Test
    void scenario5_crossTriggerDeduplicationBetweenStageClearAndArchiveStoryRead() {
        // Case A: Read Vignette Archive story FIRST, then clear its stage -> no double grant
        JSONObject u1 = newBlankUser(false);
        List<String> fromStory = StoryAtlasHelper.onStoryRead(u1, 1L, "act17mini_level_act17mini_st02", new JSONArray(), false);
        assertTrue(fromStory.contains("char_4147_mitm"), "Reading act17mini_st02 grants Mitm");
        List<String> thenStage = StoryAtlasHelper.onStageCleared(u1, 1L, "act17mini_02", new JSONArray(), false);
        assertFalse(thenStage.contains("char_4147_mitm"), "Clearing act17mini_02 after reading Archive must NOT double-grant Mitm");

        // Case B: Clear stage FIRST, then read Archive story -> no double grant
        JSONObject u2 = newBlankUser(false);
        List<String> fromStage = StoryAtlasHelper.onStageCleared(u2, 1L, "act17mini_02", new JSONArray(), false);
        assertTrue(fromStage.contains("char_4147_mitm"), "Clearing act17mini_02 grants Mitm");
        List<String> thenStory = StoryAtlasHelper.onStoryRead(u2, 1L, "act17mini_level_act17mini_st02", new JSONArray(), false);
        assertFalse(thenStory.contains("char_4147_mitm"), "Reading Archive after clearing stage must NOT double-grant Mitm");
    }

    @Test
    void scenario6_vanillaFirstClearMarkClaimedPreventsDoubleGrant() {
        JSONObject user = newBlankUser(false);
        // Simulate vanilla handleFirstClearRewards already granting Melantha on this battle clear
        processArray.grantChar(user, "char_208_melan", 1);
        StoryAtlasHelper.markClaimed(user, "char_208_melan");

        List<String> got = StoryAtlasHelper.onStageCleared(user, 1L, "main_00-11", new JSONArray(), false);
        assertFalse(got.contains("char_208_melan"), "Must NOT double-grant vanilla first-clear op");
        assertEquals(0, user.getJSONObject("inventory").getIntValue("p_char_208_melan"), "Zero duplicate potential tokens");
        assertTrue(got.contains("char_209_ardign"), "Linked companion Cardigan still granted");
    }

    @Test
    void scenario7_amiyaGuardAndMedicPatchUnlocksHaveRealSkillsViaAmiyaTemplate() {
        JSONObject user = newBlankUser(true);
        String amiyaInst = AmiyaTemplate.findInstId(user);
        assertNotNull(amiyaInst, "Amiya must exist in starter roster");

        // JT8-2 (main_08-16) -> Amiya (Guard) char_1001_amiya2
        List<String> gGuard = StoryAtlasHelper.onStageCleared(user, 1L, "main_08-16", new JSONArray(), false);
        assertTrue(gGuard.contains("char_1001_amiya2"), "JT8-2 must unlock Amiya (Guard)");
        JSONObject amiya = user.getJSONObject("troop").getJSONObject("chars").getJSONObject(amiyaInst);
        JSONObject tmpl = amiya.getJSONObject("tmpl");
        assertNotNull(tmpl);
        assertTrue(tmpl.containsKey("char_002_amiya"), "Base Caster Amiya must be preserved in tmpl");
        assertTrue(tmpl.containsKey("char_1001_amiya2"), "Guard Amiya must be in tmpl");
        assertFalse(tmpl.getJSONObject("char_1001_amiya2").getJSONArray("skills").isEmpty(),
                "Guard Amiya must have real skills (skchr_amiya2_1/2), not empty []");

        // 14-22 (main_14-20) -> Amiya (Medic) char_1037_amiya3
        List<String> gMedic = StoryAtlasHelper.onStageCleared(user, 1L, "main_14-20", new JSONArray(), false);
        assertTrue(gMedic.contains("char_1037_amiya3"), "14-22 must unlock Amiya (Medic)");
        assertTrue(tmpl.containsKey("char_1037_amiya3"), "Medic Amiya must be in tmpl");
        assertFalse(tmpl.getJSONObject("char_1037_amiya3").getJSONArray("skills").isEmpty(),
                "Medic Amiya must have real skills (skchr_amiya3_1/2), not empty []");
    }

    @Test
    void scenario8_aprilFoolsStageClearsGrantConvictionAndUOfficial() {
        JSONObject user = newBlankUser(false);
        List<String> g1 = StoryAtlasHelper.onStageCleared(user, 1L, "act17d7_01", new JSONArray(), false);
        assertEquals(List.of("char_159_peacok"), g1, "Barrage Fortress (act17d7_01) must grant Conviction");

        List<String> g2 = StoryAtlasHelper.onStageCleared(user, 1L, "act4fun_01", new JSONArray(), false);
        assertEquals(List.of("char_4091_ulika"), g2, "Streamer U (act4fun_01) must grant U-Official");
    }

    @Test
    void scenario9_toggleOffDisablesAllAutomaticUnlocks() {
        ArknightsApplication.serverConfig.getJSONObject("server").put("storyAtlasUnlock", false);
        JSONObject user = newBlankUser(false);

        assertTrue(StoryAtlasHelper.onStageCleared(user, 1L, "main_00-11", new JSONArray(), false).isEmpty());
        assertTrue(StoryAtlasHelper.onStoryRead(user, 1L, "act17mini_level_act17mini_st02", new JSONArray(), false).isEmpty());
        assertTrue(StoryAtlasHelper.onGameModeTrigger(user, 1L, "RA1-ENTRY", new JSONArray(), false).isEmpty());
        assertTrue(ownedChars(user).isEmpty(), "Zero operators granted when storyAtlasUnlock=false");
    }

    @Test
    void scenario10_globalClientSafetySkipsCnOnlyOperatorsEvenInDefaultCnMode() {
        // Server is in default catalogMode="cn", hosting BOTH CN and EN clients!
        ArknightsApplication.serverConfig.getJSONObject("server").put("catalogMode", "cn");
        assertTrue(EnCatalog.available(), "excel_en must be present");

        // Find a CN-only active Story Atlas operator with a stageId
        JSONObject catalog = StoryAtlasHelper.getCatalog();
        JSONArray ops = catalog.getJSONArray("operators");
        String cnOnlyChar = null;
        String cnOnlyStage = null;
        for (int i = 0; i < ops.size(); i++) {
            JSONObject o = ops.getJSONObject(i);
            String cid = o.getString("charId");
            if (!o.getBooleanValue("isLinked") && !o.getBooleanValue("isPatchForm")
                    && !EnCatalog.enHasChar(cid) && o.getJSONArray("stageIds") != null && !o.getJSONArray("stageIds").isEmpty()) {
                cnOnlyChar = cid;
                cnOnlyStage = o.getJSONArray("stageIds").getString(0);
                break;
            }
        }
        assertNotNull(cnOnlyChar, "Expected at least one CN-only operator in Story Atlas");

        // Global/EN request MUST skip the CN-only operator
        JSONObject enUser = newBlankUser(false);
        List<String> enGot = StoryAtlasHelper.onStageCleared(enUser, 1L, cnOnlyStage, new JSONArray(), true);
        assertFalse(enGot.contains(cnOnlyChar), "Global client must NEVER receive CN-only operator " + cnOnlyChar);

        // CN request MUST still receive the CN-only operator
        JSONObject cnUser = newBlankUser(false);
        List<String> cnGot = StoryAtlasHelper.onStageCleared(cnUser, 1L, cnOnlyStage, new JSONArray(), false);
        assertTrue(cnGot.contains(cnOnlyChar), "CN client must receive " + cnOnlyChar);
    }

    @Test
    void scenario11_syncClearedStagesCatchesUpDungeonAndArchiveAndStoryFlags() {
        JSONObject user = newBlankUser(true);
        // Simulate cleared stage main_00-11 (state=3), failed stage main_01-07 (state=1 -> must NOT trigger!),
        // read Archive story act17mini_level_act17mini_st02 (rc=1), and finished story flag
        JSONObject stages = user.getJSONObject("dungeon").getJSONObject("stages");
        stages.clear();
        stages.put("main_00-11", new JSONObject(true).fluentPut("state", 3));
        stages.put("main_01-07", new JSONObject(true).fluentPut("state", 1)); // failed/retreated!

        JSONObject srGroups = new JSONObject(true);
        JSONArray srStories = new JSONArray();
        srStories.add(new JSONObject(true).fluentPut("id", "act17mini_level_act17mini_st02").fluentPut("rc", 1));
        srGroups.put("act17mini", new JSONObject(true).fluentPut("stories", srStories));
        user.getJSONObject("storyreview").put("groups", srGroups);
        user.getJSONObject("status").put("flags", new JSONObject(true));

        List<String> synced = StoryAtlasHelper.syncClearedStages(user, 1L, false);
        assertTrue(synced.contains("char_208_melan"), "Synced cleared main_00-11 -> Melantha");
        assertTrue(synced.contains("char_209_ardign"), "Synced linked companion Cardigan");
        assertTrue(synced.contains("char_4147_mitm"), "Synced read Archive -> Mitm");

        // Second sync must be idempotent
        assertTrue(StoryAtlasHelper.syncClearedStages(user, 1L, false).isEmpty());
    }

    @Test
    void scenario12_exhaustiveSweepEverySingleOneOf421ActiveOpsIsReachableAnd22IgnoredNeverTrigger() {
        JSONObject catalog = StoryAtlasHelper.getCatalog();
        JSONArray ops = catalog.getJSONArray("operators");
        JSONArray ignored = catalog.getJSONArray("ignored");
        assertEquals(421, ops.size());
        assertEquals(22, ignored.size());

        JSONObject user = newBlankUser(true);
        Set<String> triggered = new HashSet<>();

        // Fire EVERY stageId, storyId, and gameModeKey across the entire catalog on CN
        for (int i = 0; i < ops.size(); i++) {
            JSONObject o = ops.getJSONObject(i);
            if (o.getBooleanValue("isLinked")) continue;
            JSONArray sids = o.getJSONArray("stageIds");
            if (sids != null && !sids.isEmpty()) {
                triggered.addAll(StoryAtlasHelper.onStageCleared(user, 1L, sids.getString(0), new JSONArray(), false));
            }
            JSONArray rids = o.getJSONArray("storyIds");
            if (rids != null && !rids.isEmpty()) {
                triggered.addAll(StoryAtlasHelper.onStoryRead(user, 1L, rids.getString(0), new JSONArray(), false));
            }
            String gm = o.getString("gameModeKey");
            if (gm != null && !gm.isEmpty()) {
                triggered.addAll(StoryAtlasHelper.onGameModeTrigger(user, 1L, gm, new JSONArray(), false));
            }
        }

        // Every single one of the 421 active operators (including all 25 linked companions + Amiya Guard/Medic!) MUST be unlocked!
        List<String> missed = new ArrayList<>();
        for (int i = 0; i < ops.size(); i++) {
            String cid = ops.getJSONObject(i).getString("charId");
            if (!triggered.contains(cid)) {
                missed.add(cid);
            }
        }
        assertTrue(missed.isEmpty(), "Some active Story Atlas operators were NOT reachable by any trigger: " + missed);
        assertEquals(421, triggered.size(), "All 421/421 active operators must unlock");

        // Verify ZERO of the 22 No-AVG ignored operators were auto-triggered!
        Set<String> ignoredIds = new HashSet<>();
        for (int i = 0; i < ignored.size(); i++) {
            ignoredIds.add(ignored.getJSONObject(i).getString("charId"));
        }
        for (String ig : ignoredIds) {
            assertFalse(triggered.contains(ig), "Ignored No-AVG op must NEVER auto-trigger: " + ig);
        }
    }
}
