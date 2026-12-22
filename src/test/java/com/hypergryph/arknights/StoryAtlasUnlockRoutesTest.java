package com.hypergryph.arknights;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.function.EnCatalog;
import com.hypergryph.arknights.core.function.StoryAtlasHelper;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Walks every operator in data/story_atlas_resolved.json through each way its story can be finished:
 * each must unlock exactly once, and nothing may unlock before the story is really finished.
 */
class StoryAtlasUnlockRoutesTest {

    private static String savedUser;
    private static final List<JSONObject> primaries = new ArrayList<>();
    private static final Map<String, JSONObject> storyDefs = new HashMap<>();

    @BeforeAll
    static void setup() throws Exception {
        Path wd = Path.of(System.getProperty("user.dir"));
        Path root = Files.isDirectory(wd.resolve("LocalArknights_rootlocation"))
                ? wd.resolve("LocalArknights_rootlocation") : wd;
        System.setProperty("user.dir", root.toAbsolutePath().toString());

        ArknightsApplication.serverConfig = json(root, "config.json");
        ArknightsApplication.characterJson = json(root, "data/excel/character_table.json");
        ArknightsApplication.charPatchTable = json(root, "data/excel/char_patch_table.json");
        ArknightsApplication.stageTable = json(root, "data/excel/stage_table.json").getJSONObject("stages");
        ArknightsApplication.storyReviewTable = json(root, "data/excel/story_review_table.json");
        ArknightsApplication.roguelikeTopicTable =
                ArknightsApplication.readJsonLenient(root.resolve("data/excel/roguelike_topic_table.json").toString());
        ArknightsApplication.DefaultSyncData = json(root, "data/defaultSyncData.json");
        ArknightsApplication.lastReloadTs = System.currentTimeMillis();

        // A new account: every story already "unlocked" (uts set) but none read, no stage cleared. Keep Amiya.
        JSONObject user = JSONObject.parseObject(ArknightsApplication.DefaultSyncData.toJSONString());
        JSONObject chars = user.getJSONObject("troop").getJSONObject("chars");
        for (String inst : new ArrayList<>(chars.keySet())) {
            JSONObject c = chars.getJSONObject(inst);
            if ("char_002_amiya".equals(c.getString("charId"))) {
                c.put("evolvePhase", 2);
            } else {
                chars.remove(inst);
            }
        }
        user.getJSONObject("inventory").clear();
        savedUser = user.toJSONString();

        JSONArray ops = StoryAtlasHelper.getCatalog().getJSONArray("operators");
        for (int i = 0; i < ops.size(); i++) {
            if (!ops.getJSONObject(i).getBooleanValue("isLinked")) {
                primaries.add(ops.getJSONObject(i));
            }
        }
        for (String gid : ArknightsApplication.storyReviewTable.keySet()) {
            JSONArray infos = ArknightsApplication.storyReviewTable.getJSONObject(gid).getJSONArray("infoUnlockDatas");
            for (int i = 0; infos != null && i < infos.size(); i++) {
                storyDefs.put(infos.getJSONObject(i).getString("storyId"), infos.getJSONObject(i));
            }
        }
    }

    private static JSONObject json(Path root, String file) throws Exception {
        return JSONObject.parseObject(Files.readString(root.resolve(file), StandardCharsets.UTF_8));
    }

    private static JSONObject user() {
        return JSONObject.parseObject(savedUser);
    }

    // ── what each entry hands out ──

    private static Set<String> idsOf(JSONObject entry) {
        Set<String> out = new HashSet<>();
        out.add(entry.getString("charId"));
        JSONArray comps = entry.getJSONArray("linkedCompanions");
        for (int i = 0; comps != null && i < comps.size(); i++) {
            out.add(comps.getJSONObject(i).getString("charId"));
        }
        return out;
    }

    /** Operators of every entry that lists this id under the given key (several can share a stage or story). */
    private static Set<String> expected(String key, String id) {
        Set<String> out = new HashSet<>();
        for (JSONObject e : primaries) {
            Object v = e.get(key);
            if (v instanceof JSONArray ? ((JSONArray) v).contains(id) : id.equals(v)) {
                out.addAll(idsOf(e));
            }
        }
        return out;
    }

    private static Set<String> set(List<String> granted) {
        Set<String> out = new HashSet<>(granted);
        assertEquals(out.size(), granted.size(), "no operator may be granted twice: " + granted);
        return out;
    }

    private static List<String> ids(JSONObject entry, String key) {
        List<String> out = new ArrayList<>();
        JSONArray a = entry.getJSONArray(key);
        for (int i = 0; a != null && i < a.size(); i++) {
            out.add(a.getString(i));
        }
        return out;
    }

    // ── save helpers ──

    private static void setStage(JSONObject user, String stageId, int state) {
        user.getJSONObject("dungeon").getJSONObject("stages")
                .put(stageId, new JSONObject(true).fluentPut("stageId", stageId).fluentPut("state", state));
    }

    private static void setRead(JSONObject user, String storyId, int rc) {
        JSONObject groups = user.getJSONObject("storyreview").getJSONObject("groups");
        for (String gid : groups.keySet()) {
            JSONArray stories = groups.getJSONObject(gid).getJSONArray("stories");
            for (int i = 0; stories != null && i < stories.size(); i++) {
                if (storyId.equals(stories.getJSONObject(i).getString("id"))) {
                    stories.getJSONObject(i).put("rc", rc);
                    return;
                }
            }
        }
        JSONArray stories = new JSONArray();
        stories.add(new JSONObject(true).fluentPut("id", storyId).fluentPut("uts", 1).fluentPut("rc", rc));
        groups.put("test_" + storyId, new JSONObject(true).fluentPut("stories", stories));
    }

    private static List<String> requiredStages(String storyId) {
        JSONArray req = storyDefs.get(storyId).getJSONArray("requiredStages");
        List<String> out = new ArrayList<>();
        for (int i = 0; req != null && i < req.size(); i++) {
            out.add(req.getJSONObject(i).getString("stageId"));
        }
        return out;
    }

    private static String pathOf(String storyId) {
        return storyDefs.get(storyId).getString("storyTxt");
    }

    /** Entries reached by a story path once the given stages are cleared: all review stories using that file. */
    private static Set<String> expectedForPath(String path, Collection<String> clearedStages) {
        Set<String> out = new HashSet<>();
        for (Map.Entry<String, JSONObject> def : storyDefs.entrySet()) {
            if (path.equalsIgnoreCase(def.getValue().getString("storyTxt"))
                    && clearedStages.containsAll(requiredStages(def.getKey()))) {
                out.addAll(expected("storyIds", def.getKey()));
            }
        }
        return out;
    }

    private static int copies(JSONObject user, String charId) {
        int n = 0;
        JSONObject chars = user.getJSONObject("troop").getJSONObject("chars");
        for (String inst : chars.keySet()) {
            if (charId.equals(chars.getJSONObject(inst).getString("charId"))) n++;
        }
        return n;
    }

    // ── routes ──

    @Test
    void easyAndToughStagesCountAsTheNormalStageAndNothingElseDoes() {
        int easy = 0, tough = 0;
        for (String id : ArknightsApplication.stageTable.keySet()) {
            String normal = StoryAtlasHelper.normalStageId(id);
            if (id.startsWith("easy_") || id.startsWith("tough_")) {
                String rest = id.substring(id.indexOf('_') + 1);
                assertEquals(rest.startsWith("sub_") ? rest : "main_" + rest, normal, id);
                if (id.startsWith("easy_")) easy++;
                else tough++;
            } else {
                int hash = id.indexOf('#');
                assertEquals(hash < 0 ? id : id.substring(0, hash), normal, id);
            }
        }
        assertTrue(easy > 50 && tough > 30, "stage_table lost its story/hard versions: " + easy + "/" + tough);
    }

    @Test
    void everyStageRouteUnlocksExactlyOnce() {
        Map<String, List<String>> variants = new HashMap<>();
        for (String id : ArknightsApplication.stageTable.keySet()) {
            variants.computeIfAbsent(StoryAtlasHelper.normalStageId(id), k -> new ArrayList<>()).add(id);
        }
        Set<String> stageIds = new TreeSet<>();
        primaries.forEach(e -> stageIds.addAll(ids(e, "stageIds")));
        int routes = 0;
        for (String sid : stageIds) {
            // challenge ids in the list (#f#) are listed next to their base stage
            Set<String> want = expected("stageIds", StoryAtlasHelper.normalStageId(sid));
            want.addAll(expected("stageIds", sid));
            List<String> versions = new ArrayList<>(variants.getOrDefault(sid, List.of(sid)));
            for (String first : versions) {
                JSONObject user = user();
                assertEquals(want, set(StoryAtlasHelper.onStageCleared(user, 1L, first, new JSONArray(), false)), first);
                for (String again : versions) {
                    assertTrue(StoryAtlasHelper.onStageCleared(user, 1L, again, new JSONArray(), false).isEmpty(), again);
                }
                routes++;
            }
        }
        assertTrue(routes >= stageIds.size());
    }

    @Test
    void everyArchiveStoryUnlocksExactlyOnce() {
        for (JSONObject entry : primaries) {
            for (String storyId : ids(entry, "storyIds")) {
                JSONObject user = user();
                assertEquals(expected("storyIds", storyId),
                        set(StoryAtlasHelper.onStoryRead(user, 1L, storyId, new JSONArray(), false)), storyId);
                assertTrue(StoryAtlasHelper.onStoryRead(user, 1L, storyId, new JSONArray(), false).isEmpty(), storyId);
            }
        }
    }

    @Test
    void everyPlayedStoryUnlocksOnlyOnceItsStagesAreCleared() {
        int gated = 0;
        for (JSONObject entry : primaries) {
            for (String storyId : ids(entry, "storyIds")) {
                String path = pathOf(storyId);
                List<String> need = requiredStages(storyId);
                JSONObject user = user();
                if (!need.isEmpty()) {
                    // the story shown before a battle, or before the stage is cleared, gives nothing
                    need.forEach(s -> setStage(user, s, 1));
                    Set<String> early = expectedForPath(path, List.of());
                    assertEquals(early, set(StoryAtlasHelper.onStoryRead(user, 1L, path, new JSONArray(), false)), path);
                    assertFalse(early.contains(entry.getString("charId")), "early: " + path);
                    need.forEach(s -> setStage(user, s, 2));
                    gated++;
                }
                Set<String> want = expectedForPath(path, need);
                if (!need.isEmpty()) want.removeAll(expectedForPath(path, List.of()));
                assertEquals(want, set(StoryAtlasHelper.onStoryRead(user, 1L, path, new JSONArray(), false)), path);
                assertTrue(want.containsAll(idsOf(entry)), path);
                assertTrue(StoryAtlasHelper.onStoryRead(user, 1L, path, new JSONArray(), false).isEmpty(), path);
            }
        }
        assertTrue(gated > 50, "expected many stage-gated stories, got " + gated);
    }

    @Test
    void reclamationAlgorithmStoriesGiveOnlyTheirOwnOperators() {
        Map<String, String> stories = Map.of(
                "Obt/SandboxPerm/sandbox_1/sandbox_1_entry", "RA1-ENTRY",
                "Obt/SandboxPerm/sandbox_1/sandbox_1_ending_1", "RA1-END-1",
                "Obt/SandboxPerm/sandbox_2/sandbox_2_ending_3", "RA2-END-3",
                "Obt/SandboxPerm/sandbox_2/sandbox_2_ending_4", "RA2-END-4");
        Set<String> keys = new HashSet<>();
        primaries.forEach(e -> {
            if (e.getString("gameModeKey") != null) keys.add(e.getString("gameModeKey"));
        });
        for (String key : keys) {
            // every Reclamation key has a story, except the Procurement Point shop item (Kestrel)
            if (key.startsWith("RA") && !key.equals("RA1 Reward")) assertTrue(stories.containsValue(key), key);
        }
        stories.forEach((path, key) -> {
            JSONObject user = user();
            assertFalse(expected("gameModeKey", key).isEmpty(), key);
            assertEquals(expected("gameModeKey", key),
                    set(StoryAtlasHelper.onStoryRead(user, 1L, path, new JSONArray(), false)), path);
            assertTrue(StoryAtlasHelper.onStoryRead(user, 1L, path, new JSONArray(), false).isEmpty(), path);
            assertTrue(StoryAtlasHelper.onGameModeTrigger(user, 1L, key, new JSONArray(), false).isEmpty(), key);

            JSONObject replay = user();
            replay.getJSONObject("status").getJSONObject("flags").put(path, 1);
            assertEquals(expected("gameModeKey", key), set(StoryAtlasHelper.catchUpAtLogin(replay, 1L, false)), path);
        });
    }

    @Test
    void integratedStrategiesOperatorsMatchTheirRewardTrack() {
        int seen = 0;
        for (JSONObject entry : primaries) {
            String key = entry.getString("gameModeKey");
            if (key == null || !key.startsWith("IS#")) continue;
            seen++;
            String theme = "rogue_" + (Integer.parseInt(key.substring(3, key.indexOf(' '))) - 1);
            JSONArray milestones = ArknightsApplication.roguelikeTopicTable.getJSONObject("details")
                    .getJSONObject(theme).getJSONArray("milestones");
            String milestone = null;
            for (int i = 0; i < milestones.size(); i++) {
                if (entry.getString("charId").equals(milestones.getJSONObject(i).getString("itemID"))) {
                    milestone = milestones.getJSONObject(i).getString("id");
                }
            }
            assertNotNull(milestone, "no reward level for " + entry.getString("charId") + " in " + theme);

            JSONObject user = user();
            assertTrue(StoryAtlasHelper.catchUpAtLogin(user, 1L, false).isEmpty(), "unclaimed level gives nothing");
            JSONObject bp = user.getJSONObject("rlv2").getJSONObject("outer").getJSONObject(theme).getJSONObject("bp");
            bp.getJSONObject("reward").put(milestone, 1);
            assertEquals(idsOf(entry), set(StoryAtlasHelper.catchUpAtLogin(user, 1L, false)), theme);
            assertTrue(StoryAtlasHelper.catchUpAtLogin(user, 1L, false).isEmpty());
        }
        assertEquals(6, seen);
    }

    @Test
    void catchUpNeverGivesWhatWasNotFinished() {
        JSONObject user = user(); // every archive entry unlocked (uts) but unread
        for (JSONObject entry : primaries) {
            ids(entry, "stageIds").forEach(s -> setStage(user, s, 1)); // failed
        }
        for (JSONObject entry : primaries) {
            for (String storyId : ids(entry, "storyIds")) {
                // flag only stories whose stages stay uncleared here (hard_/spst_ are cleared below)
                if (!requiredStages(storyId).isEmpty() && requiredStages(storyId).stream()
                        .noneMatch(s -> s.startsWith("hard_") || s.startsWith("spst_"))) {
                    user.getJSONObject("status").getJSONObject("flags").put(pathOf(storyId), 1);
                }
            }
        }
        // hard (H) and special-story versions are different stages
        for (String id : ArknightsApplication.stageTable.keySet()) {
            if (id.startsWith("hard_") || id.startsWith("spst_")) setStage(user, id, 3);
        }
        List<String> got = StoryAtlasHelper.catchUpAtLogin(user, 1L, false);
        Set<String> fromOwnStages = new HashSet<>();
        for (String id : ArknightsApplication.stageTable.keySet()) {
            if (id.startsWith("hard_") || id.startsWith("spst_")) fromOwnStages.addAll(expected("stageIds", id));
        }
        assertEquals(fromOwnStages, new HashSet<>(got));
    }

    @Test
    void catchUpGivesEachFinishedRouteOnce() {
        for (JSONObject entry : primaries) {
            for (String key : new String[]{"stageIds", "storyIds"}) {
                List<String> route = ids(entry, key);
                if (route.isEmpty()) continue;
                JSONObject user = user();
                if (key.equals("stageIds")) setStage(user, route.get(0), 2);
                else setRead(user, route.get(0), 1);
                Set<String> want = idsOf(entry);
                want.remove("char_002_amiya"); // every account has her: catch-up adds no extra copy
                assertTrue(set(StoryAtlasHelper.catchUpAtLogin(user, 1L, false)).containsAll(want),
                        entry.getString("charId") + " via " + key);
                assertTrue(StoryAtlasHelper.catchUpAtLogin(user, 1L, false).isEmpty());
            }
        }
    }

    @Test
    void oneGiftHoweverManyWaysTheStoryIsFinished() {
        for (JSONObject entry : primaries) {
            JSONObject user = user();
            List<String> all = new ArrayList<>();
            for (String sid : ids(entry, "stageIds")) {
                all.addAll(StoryAtlasHelper.onStageCleared(user, 1L, sid, new JSONArray(), false));
                setStage(user, sid, 3);
            }
            for (String storyId : ids(entry, "storyIds")) {
                requiredStages(storyId).forEach(s -> setStage(user, s, 3));
                all.addAll(StoryAtlasHelper.onStoryRead(user, 1L, storyId, new JSONArray(), false));
                all.addAll(StoryAtlasHelper.onStoryRead(user, 1L, pathOf(storyId), new JSONArray(), false));
                user.getJSONObject("status").getJSONObject("flags").put(pathOf(storyId), 1);
                setRead(user, storyId, 2);
            }
            String key = entry.getString("gameModeKey");
            if (key != null) {
                all.addAll(StoryAtlasHelper.onGameModeTrigger(user, 1L, key, new JSONArray(), false));
            }
            all.addAll(StoryAtlasHelper.catchUpAtLogin(user, 1L, false));
            for (String charId : idsOf(entry)) {
                assertEquals(1, Collections.frequency(all, charId), charId);
                if (charId.equals("char_002_amiya")) { // already owned: her story gift is one potential
                    assertEquals(1, user.getJSONObject("inventory").getIntValue("p_" + charId));
                    continue;
                }
                if (!charId.startsWith("char_1001_") && !charId.startsWith("char_1037_")) {
                    assertEquals(1, copies(user, charId), charId);
                    assertEquals(0, user.getJSONObject("inventory").getIntValue("p_" + charId), charId);
                }
            }
        }
    }

    @Test
    void catchUpNeverTurnsAnOwnedOperatorIntoPotential() {
        JSONObject user = user();
        StoryAtlasHelper.onStageCleared(user, 1L, "main_00-11", new JSONArray(), false);
        user.remove(StoryAtlasHelper.CLAIMED_KEY); // got the operator from gacha, say
        setStage(user, "main_00-11", 3);
        String before = user.getJSONObject("troop").toJSONString();
        assertTrue(StoryAtlasHelper.catchUpAtLogin(user, 1L, false).isEmpty());
        assertEquals(before, user.getJSONObject("troop").toJSONString());
        assertEquals(0, user.getJSONObject("inventory").getIntValue("p_char_208_melan"));
    }

    @Test
    void cnOnlyOperatorsWaitOnEnAndArriveLater() {
        int tested = 0;
        for (JSONObject entry : primaries) {
            String charId = entry.getString("charId");
            List<String> stageIds = ids(entry, "stageIds");
            if (stageIds.isEmpty() || EnCatalog.enHasChar(charId)
                    || !ArknightsApplication.characterJson.containsKey(charId)) continue;
            JSONObject user = user();
            setStage(user, stageIds.get(0), 2);
            List<String> got = StoryAtlasHelper.onStageCleared(user, 1L, stageIds.get(0), new JSONArray(), true);
            assertFalse(got.contains(charId), charId);
            assertTrue(user.getJSONObject(StoryAtlasHelper.PENDING_KEY).containsKey(charId), "not remembered: " + charId);
            JSONObject claimed = user.getJSONObject(StoryAtlasHelper.CLAIMED_KEY);
            assertFalse(claimed != null && claimed.containsKey(charId), "pending is not claimed: " + charId);
            assertFalse(StoryAtlasHelper.catchUpAtLogin(user, 1L, true).contains(charId));

            user.getJSONObject("dungeon").getJSONObject("stages").remove(stageIds.get(0)); // only pending left
            assertTrue(StoryAtlasHelper.catchUpAtLogin(user, 1L, false).contains(charId), charId);
            assertFalse(user.getJSONObject(StoryAtlasHelper.PENDING_KEY).containsKey(charId));
            assertEquals(1, copies(user, charId));
            tested++;
        }
        assertTrue(EnCatalog.available(), "excel_en missing");
        assertTrue(tested > 0, "no CN-only operator to test with");
    }

    @Test
    void deltaCarriesEverythingTheClientNeeds() {
        JSONObject user = user();
        JSONArray drops = new JSONArray();
        List<String> got = StoryAtlasHelper.onStageCleared(user, 1L, "main_00-11", drops, false);
        JSONObject modified = new JSONObject(true);
        StoryAtlasHelper.putDelta(user, modified, got);
        assertEquals(got.size(), drops.size());
        for (int i = 0; i < drops.size(); i++) {
            JSONObject get = drops.getJSONObject(i).getJSONObject("charGet");
            String inst = String.valueOf(get.getIntValue("charInstId"));
            assertNotNull(modified.getJSONObject("troop").getJSONObject("chars").getJSONObject(inst));
            assertNotNull(modified.getJSONObject("building").getJSONObject("chars").getJSONObject(inst));
            assertTrue(modified.getJSONObject("dexNav").getJSONObject("character").containsKey(get.getString("charId")));
            assertTrue(modified.getJSONObject("troop").getJSONObject("charGroup").containsKey(get.getString("charId")));
        }
        assertEquals(got.size(), modified.getJSONObject("troop").getJSONObject("chars").size(), "only the new ones");
    }

    @Test
    void catchUpIsFastOnAFullSave() {
        JSONObject user = user();
        for (String id : ArknightsApplication.stageTable.keySet()) {
            setStage(user, id, 3);
        }
        JSONObject groups = user.getJSONObject("storyreview").getJSONObject("groups");
        for (String gid : groups.keySet()) {
            JSONArray stories = groups.getJSONObject(gid).getJSONArray("stories");
            for (int i = 0; stories != null && i < stories.size(); i++) {
                stories.getJSONObject(i).put("rc", 1);
            }
        }
        storyDefs.values().forEach(d -> user.getJSONObject("status").getJSONObject("flags").put(d.getString("storyTxt"), 1));

        long first = System.nanoTime();
        int granted = StoryAtlasHelper.catchUpAtLogin(user, 1L, false).size();
        first = (System.nanoTime() - first) / 1_000_000;
        assertTrue(granted > 350, "full save should unlock nearly everyone, got " + granted);

        long[] times = new long[15];
        for (int i = 0; i < times.length; i++) {
            long t = System.nanoTime();
            assertTrue(StoryAtlasHelper.catchUpAtLogin(user, 1L, false).isEmpty());
            times[i] = (System.nanoTime() - t) / 1_000_000;
        }
        Arrays.sort(times);
        System.out.println("[catch-up] first run " + first + " ms (" + granted + " operators), every login after: median "
                + times[7] + " ms");
        assertTrue(times[7] < 50, "catch-up takes " + times[7] + " ms at every login");
    }
}
