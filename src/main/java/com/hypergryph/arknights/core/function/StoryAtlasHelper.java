package com.hypergryph.arknights.core.function;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.chartemplate.AmiyaTemplate;
import com.hypergryph.arknights.core.dao.mailInstanceDao;
import com.hypergryph.arknights.core.work.processArray;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import javax.servlet.http.HttpServletRequest;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Story Atlas Progression Unlock Engine.
 * Loads data/story_atlas_resolved.json and grants operators (+ companion-linked ops)
 * as genuine CHAR item drops when players clear stages, finish story-only nodes,
 * read Archive/Vignette stories, or reach Game Mode milestones.
 * The stage-to-operator matches in that list are fixed; this class only decides when a route counts.
 */
public final class StoryAtlasHelper {

    private static final Logger LOGGER = LogManager.getLogger();
    public static final String CLAIMED_KEY = "_storyAtlasClaimed";
    /** CN-only operators earned on EN, kept until the account may have them. Not claimed yet. */
    public static final String PENDING_KEY = "_storyAtlasPending";

    /** The stories Reclamation Algorithm plays at its entry and endings, and the list key each one stands for. */
    private static final Map<String, String> RA_STORY_KEYS = Map.of(
            "obt/sandboxperm/sandbox_1/sandbox_1_entry", "RA1-ENTRY",
            "obt/sandboxperm/sandbox_1/sandbox_1_ending_1", "RA1-END-1",
            "obt/sandboxperm/sandbox_2/sandbox_2_ending_3", "RA2-END-3",
            "obt/sandboxperm/sandbox_2/sandbox_2_ending_4", "RA2-END-4");

    private static volatile long loadedReloadTs = -1L;
    private static volatile JSONObject rawCatalog;
    private static volatile Map<String, List<JSONObject>> byStageId = Collections.emptyMap();
    private static volatile Map<String, List<JSONObject>> byStoryId = Collections.emptyMap();
    private static volatile Map<String, List<JSONObject>> byGameModeKey = Collections.emptyMap();
    private static volatile Map<String, JSONObject> byCharId = Collections.emptyMap();

    /** easy/tough stage id -> the normal stage it is a version of, and the reverse. Built from stage_table. */
    private static volatile JSONObject aliasSource;
    private static volatile Map<String, String> stageAlias = Collections.emptyMap();
    private static volatile Map<String, List<String>> stageVariants = Collections.emptyMap();

    /** story text path (what /story/finishStory sends) -> review stories that use it. */
    private static volatile JSONObject pathSource;
    private static volatile Map<String, List<JSONObject>> byStoryPath = Collections.emptyMap();

    private StoryAtlasHelper() {
    }

    public static boolean isEnabled() {
        try {
            JSONObject cfg = ArknightsApplication.serverConfig;
            JSONObject srv = cfg == null ? null : cfg.getJSONObject("server");
            if (srv != null && srv.containsKey("storyAtlasUnlock")) {
                return srv.getBooleanValue("storyAtlasUnlock");
            }
        } catch (Exception ignored) {
        }
        return true; // default ON
    }

    public static boolean isGlobalRequest(HttpServletRequest req) {
        if (req == null) {
            return false;
        }
        String h = req.getHeader("X-Lark-Host");
        if (h == null || h.isEmpty()) h = req.getHeader("X-Forwarded-Host");
        if (h == null || h.isEmpty()) h = req.getHeader("Host");
        return h != null && h.toLowerCase(Locale.ROOT).contains("global");
    }

    public static synchronized JSONObject getCatalog() {
        if (rawCatalog != null && loadedReloadTs == ArknightsApplication.lastReloadTs) {
            return rawCatalog;
        }
        Path p = Path.of(System.getProperty("user.dir"), "data", "story_atlas_resolved.json");
        if (!Files.isRegularFile(p)) {
            LOGGER.warn("[StoryAtlas] data/story_atlas_resolved.json not found at {}", p);
            rawCatalog = new JSONObject(true);
            byStageId = Collections.emptyMap();
            byStoryId = Collections.emptyMap();
            byGameModeKey = Collections.emptyMap();
            byCharId = Collections.emptyMap();
            pathSource = null;
            loadedReloadTs = ArknightsApplication.lastReloadTs;
            return rawCatalog;
        }
        try {
            JSONObject doc = JSONObject.parseObject(Files.readString(p, StandardCharsets.UTF_8));
            Map<String, List<JSONObject>> stgMap = new HashMap<>();
            Map<String, List<JSONObject>> strMap = new HashMap<>();
            Map<String, List<JSONObject>> gmMap = new HashMap<>();
            Map<String, JSONObject> chMap = new LinkedHashMap<>();
            JSONArray ops = doc.getJSONArray("operators");
            if (ops != null) {
                for (int i = 0; i < ops.size(); i++) {
                    JSONObject o = ops.getJSONObject(i);
                    if (o == null) continue;
                    String cid = o.getString("charId");
                    if (cid != null) {
                        chMap.put(cid, o);
                    }
                    if (o.getBooleanValue("isLinked")) {
                        continue; // linked companions trigger alongside their primary operator
                    }
                    index(stgMap, o.getJSONArray("stageIds"), o);
                    index(strMap, o.getJSONArray("storyIds"), o);
                    String gmKey = o.getString("gameModeKey");
                    if (gmKey != null && !gmKey.isEmpty()) {
                        gmMap.computeIfAbsent(gmKey, k -> new ArrayList<>()).add(o);
                    }
                }
            }
            rawCatalog = doc;
            byStageId = stgMap;
            byStoryId = strMap;
            byGameModeKey = gmMap;
            byCharId = chMap;
            pathSource = null;
            loadedReloadTs = ArknightsApplication.lastReloadTs;
            LOGGER.info("[StoryAtlas] Loaded {} operators ({} stage hooks, {} story hooks, {} game-mode hooks)",
                    chMap.size(), stgMap.size(), strMap.size(), gmMap.size());
        } catch (Exception e) {
            LOGGER.error("[StoryAtlas] Failed loading story_atlas_resolved.json: {}", e.toString());
        }
        return rawCatalog == null ? new JSONObject(true) : rawCatalog;
    }

    private static void index(Map<String, List<JSONObject>> map, JSONArray ids, JSONObject entry) {
        if (ids == null) return;
        for (int i = 0; i < ids.size(); i++) {
            String id = ids.getString(i);
            if (id != null && !id.isEmpty()) {
                map.computeIfAbsent(id, k -> new ArrayList<>()).add(entry);
            }
        }
    }

    // ───────────────────────── stage and story versions ─────────────────────────

    private static synchronized void buildStageAliases() {
        JSONObject table = ArknightsApplication.stageTable;
        if (table == null || table == aliasSource) return;
        // Story and hard versions of a main stage share its zone, code and type; only diffGroup differs.
        Map<String, String> normal = new HashMap<>();
        for (String id : table.keySet()) {
            JSONObject s = table.getJSONObject(id);
            if (isNormalDifficulty(s) && !isEasyOrTough(s)) {
                normal.put(versionKey(s), id);
            }
        }
        Map<String, String> alias = new HashMap<>();
        Map<String, List<String>> variants = new HashMap<>();
        for (String id : table.keySet()) {
            JSONObject s = table.getJSONObject(id);
            if (!isNormalDifficulty(s) || !isEasyOrTough(s)) continue;
            String base = normal.get(versionKey(s));
            if (base != null) {
                alias.put(id, base);
                variants.computeIfAbsent(base, k -> new ArrayList<>()).add(id);
            }
        }
        stageAlias = alias;
        stageVariants = variants;
        aliasSource = table;
    }

    private static boolean isNormalDifficulty(JSONObject stage) {
        return stage != null && "NORMAL".equals(stage.getString("difficulty")); // not challenge (#f#) stages
    }

    private static boolean isEasyOrTough(JSONObject stage) {
        String group = stage.getString("diffGroup");
        return "EASY".equals(group) || "TOUGH".equals(group);
    }

    private static String versionKey(JSONObject stage) {
        return stage.getString("zoneId") + "|" + stage.getString("code") + "|" + stage.getString("stageType")
                + "|" + stage.getBooleanValue("isStoryOnly");
    }

    /** The stage an id is a version of: challenge (#f#, #s), easy_ and tough_ all count as the normal one. */
    public static String normalStageId(String stageId) {
        if (stageId == null) return null;
        buildStageAliases();
        int hash = stageId.indexOf('#');
        String id = hash < 0 ? stageId : stageId.substring(0, hash);
        return stageAlias.getOrDefault(id, id);
    }

    private static List<JSONObject> stageEntries(String stageId) {
        List<JSONObject> out = new ArrayList<>(byStageId.getOrDefault(stageId, Collections.emptyList()));
        String normal = normalStageId(stageId);
        if (!normal.equals(stageId)) {
            out.addAll(byStageId.getOrDefault(normal, Collections.emptyList()));
        }
        return out;
    }

    private static synchronized void buildStoryPaths() {
        JSONObject table = ArknightsApplication.storyReviewTable;
        if (table == null || table == pathSource) return;
        Map<String, List<JSONObject>> paths = new HashMap<>();
        for (String gid : table.keySet()) {
            JSONObject group = table.getJSONObject(gid);
            JSONArray infos = group == null ? null : group.getJSONArray("infoUnlockDatas");
            if (infos == null) continue;
            for (int i = 0; i < infos.size(); i++) {
                JSONObject def = infos.getJSONObject(i);
                String txt = def == null ? null : def.getString("storyTxt");
                if (txt != null && byStoryId.containsKey(def.getString("storyId"))) {
                    paths.computeIfAbsent(txt.toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(def);
                }
            }
        }
        byStoryPath = paths;
        pathSource = table;
    }

    private static boolean cleared(JSONObject stages, String stageId) {
        JSONObject s = stages == null ? null : stages.getJSONObject(stageId);
        return s != null && s.getIntValue("state") >= 2;
    }

    private static boolean requiredStagesCleared(JSONObject userData, JSONObject storyDef) {
        JSONArray required = storyDef.getJSONArray("requiredStages");
        if (required == null || required.isEmpty()) return true;
        buildStageAliases();
        JSONObject dungeon = userData.getJSONObject("dungeon");
        JSONObject stages = dungeon == null ? null : dungeon.getJSONObject("stages");
        for (int i = 0; i < required.size(); i++) {
            String sid = required.getJSONObject(i).getString("stageId");
            if (cleared(stages, sid)) continue;
            boolean byVersion = false;
            for (String v : stageVariants.getOrDefault(sid, Collections.emptyList())) {
                byVersion |= cleared(stages, v);
            }
            if (!byVersion) return false;
        }
        return true;
    }

    /**
     * Entries a story id stands for. Archive sends review ids; /story/finishStory sends the story's file path.
     * A path only counts once every stage that story needs is cleared, so the story shown before a battle
     * never hands the operator out early.
     */
    private static List<JSONObject> storyEntries(JSONObject userData, String storyId) {
        if (storyId.indexOf('/') < 0) {
            return byStoryId.getOrDefault(storyId, Collections.emptyList());
        }
        String path = storyId.toLowerCase(Locale.ROOT);
        List<JSONObject> out = new ArrayList<>();
        String raKey = RA_STORY_KEYS.get(path);
        if (raKey != null) {
            out.addAll(byGameModeKey.getOrDefault(raKey, Collections.emptyList()));
        }
        buildStoryPaths();
        for (JSONObject def : byStoryPath.getOrDefault(path, Collections.emptyList())) {
            if (requiredStagesCleared(userData, def)) {
                out.addAll(byStoryId.getOrDefault(def.getString("storyId"), Collections.emptyList()));
            }
        }
        return out;
    }

    // ───────────────────────── granting ─────────────────────────

    private static JSONObject mapIn(JSONObject userData, String key) {
        JSONObject map = userData.getJSONObject(key);
        if (map == null) {
            map = new JSONObject(true);
            userData.put(key, map);
        }
        return map;
    }

    private static void clearPending(JSONObject userData, String charId) {
        JSONObject pending = userData.getJSONObject(PENDING_KEY);
        if (pending != null) {
            pending.remove(charId);
        }
    }

    private static boolean isAmiyaPatch(String charId) {
        return "char_1001_amiya2".equals(charId) || "char_1037_amiya3".equals(charId);
    }

    /** Charids the account owns, Amiya's unlocked forms included. */
    private static Set<String> ownedChars(JSONObject userData) {
        Set<String> out = new HashSet<>();
        JSONObject troop = userData.getJSONObject("troop");
        JSONObject chars = troop == null ? null : troop.getJSONObject("chars");
        if (chars == null) return out;
        for (String inst : chars.keySet()) {
            JSONObject c = chars.getJSONObject(inst);
            if (c == null) continue;
            out.add(c.getString("charId"));
            JSONObject tmpl = c.getJSONObject("tmpl");
            if (tmpl != null) out.addAll(tmpl.keySet());
        }
        return out;
    }

    /** Mark a charId as already claimed (e.g., when vanilla first-clear rewards just granted it). */
    public static void markClaimed(JSONObject userData, String charId) {
        if (userData == null || charId == null || charId.isEmpty()) return;
        mapIn(userData, CLAIMED_KEY).put(charId, 1);
        clearPending(userData, charId);
    }

    /**
     * The one place that hands an operator out.
     *
     * @param skipOwned null to give a copy the player already has (it becomes potential, once); otherwise the
     *                  owned set, so catch-up never turns old story progress into extra copies
     * @param manual    GM panel: give even if claimed before
     */
    private static void give(JSONObject userData, Long uid, String charId, boolean isGlobal, Set<String> skipOwned,
                             boolean manual, JSONArray drops, List<String> granted) {
        if (charId == null || charId.isEmpty()) return;
        if (!manual && mapIn(userData, CLAIMED_KEY).getIntValue(charId) > 0) {
            clearPending(userData, charId);
            return;
        }
        if (skipOwned != null && skipOwned.contains(charId)) {
            clearPending(userData, charId);
            return;
        }
        boolean amiya = isAmiyaPatch(charId);
        if (!amiya) {
            if (ArknightsApplication.characterJson == null || !ArknightsApplication.characterJson.containsKey(charId)) {
                return;
            }
            if (isGlobal && !EnCatalog.enHasChar(charId)) {
                mapIn(userData, PENDING_KEY).put(charId, 1);
                return;
            }
        }
        try {
            if (amiya) {
                String inst = AmiyaTemplate.findInstId(userData);
                JSONObject c = inst == null ? null
                        : userData.getJSONObject("troop").getJSONObject("chars").getJSONObject(inst);
                JSONObject tmpl = c == null ? null : c.getJSONObject("tmpl");
                if (tmpl != null && tmpl.containsKey(charId)) {
                    markClaimed(userData, charId); // the game's own stage reward already added it
                    return;
                }
                if (!AmiyaTemplate.unlock(userData, charId)) return;
            } else {
                JSONObject item = processArray.grantChar(userData, charId, 1).getJSONObject(0);
                if (drops != null) {
                    drops.add(item); // carries charGet, which is what the client's new-operator popup reads
                }
            }
            markClaimed(userData, charId);
            granted.add(charId);
            if (skipOwned != null) skipOwned.add(charId);
        } catch (Exception e) {
            LOGGER.warn("[StoryAtlas] Failed granting {} to uid={}: {}", charId, uid, e.toString());
        }
    }

    private static List<String> companionsOf(JSONObject entry) {
        List<String> out = new ArrayList<>();
        JSONArray comps = entry == null ? null : entry.getJSONArray("linkedCompanions");
        if (comps != null) {
            for (int i = 0; i < comps.size(); i++) {
                JSONObject cp = comps.getJSONObject(i);
                if (cp != null) out.add(cp.getString("charId"));
            }
        }
        return out;
    }

    private static void grantEntries(JSONObject userData, Long uid, List<JSONObject> entries, JSONArray drops,
                                     boolean isGlobal, Set<String> skipOwned, boolean manual, List<String> granted) {
        for (JSONObject entry : entries) {
            give(userData, uid, entry.getString("charId"), isGlobal, skipOwned, manual, drops, granted);
            for (String companion : companionsOf(entry)) {
                give(userData, uid, companion, isGlobal, skipOwned, manual, drops, granted);
            }
        }
    }

    private static List<String> grant(JSONObject userData, Long uid, List<JSONObject> entries, JSONArray drops,
                                      boolean isGlobal) {
        if (userData == null || entries.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> granted = new ArrayList<>();
        grantEntries(userData, uid, entries, drops, isGlobal, null, false, granted);
        log(uid, granted);
        return granted;
    }

    private static void log(Long uid, List<String> granted) {
        if (!granted.isEmpty()) {
            LOGGER.info("[StoryAtlas] uid={} unlocked {} operator(s): {}", uid, granted.size(), granted);
        }
    }

    // ───────────────────────── routes ─────────────────────────

    /** Triggered on non-practice battleFinish (2★/3★) and finishStoryStage. */
    public static List<String> onStageCleared(JSONObject userData, Long uid, String stageId,
                                              JSONArray dropRewards, boolean isGlobal) {
        if (!isEnabled() || stageId == null || stageId.isEmpty()) {
            return Collections.emptyList();
        }
        getCatalog();
        return grant(userData, uid, stageEntries(stageId), dropRewards, isGlobal);
    }

    /** Triggered on Archives story read (/storyreview/readStory) and /story/finishStory. */
    public static List<String> onStoryRead(JSONObject userData, Long uid, String storyId,
                                           JSONArray dropRewards, boolean isGlobal) {
        if (!isEnabled() || userData == null || storyId == null || storyId.isEmpty()) {
            return Collections.emptyList();
        }
        getCatalog();
        return grant(userData, uid, storyEntries(userData, storyId), dropRewards, isGlobal);
    }

    /** Triggered by Game Mode milestones (Reclamation Algorithm / IS). */
    public static List<String> onGameModeTrigger(JSONObject userData, Long uid, String gameModeKey,
                                                 JSONArray dropRewards, boolean isGlobal) {
        if (!isEnabled() || gameModeKey == null || gameModeKey.isEmpty()) {
            return Collections.emptyList();
        }
        getCatalog();
        return grant(userData, uid, byGameModeKey.getOrDefault(gameModeKey, Collections.emptyList()),
                dropRewards, isGlobal);
    }

    /** Grant any linked companions attached to a primary operator (e.g., Gold Cert Store Estelle -> Earthspirit/Breeze). */
    public static List<String> grantCompanionsFor(JSONObject userData, Long uid, String primaryCharId,
                                                  JSONArray dropRewards, boolean isGlobal) {
        if (userData == null || primaryCharId == null || primaryCharId.isEmpty()) {
            return Collections.emptyList();
        }
        getCatalog();
        List<String> granted = new ArrayList<>();
        for (String companion : companionsOf(byCharId.get(primaryCharId))) {
            give(userData, uid, companion, isGlobal, null, false, dropRewards, granted);
        }
        log(uid, granted);
        return granted;
    }

    /** Manual GM Panel grant for one operator (+ their linked companions if primary). */
    public static List<String> grantSingle(JSONObject userData, Long uid, String charId, boolean isGlobal) {
        if (userData == null || charId == null || charId.isEmpty()) {
            return Collections.emptyList();
        }
        getCatalog();
        JSONObject entry = byCharId.get(charId);
        List<String> granted = new ArrayList<>();
        give(userData, uid, charId, isGlobal, null, true, null, granted);
        for (String companion : companionsOf(entry)) {
            give(userData, uid, companion, isGlobal, null, true, null, granted);
        }
        log(uid, granted);
        return granted;
    }

    // ───────────────────────── catch-up ─────────────────────────

    /**
     * Run at every login: gives what the save shows was finished but never paid out, plus CN-only operators
     * that were waiting for an account that may have them. Changes {@code user}; the caller saves it.
     *
     * @return the granted ids
     */
    public static List<String> catchUpAtLogin(JSONObject user, long uid, boolean isGlobal) {
        if (!isEnabled()) {
            return Collections.emptyList();
        }
        List<String> granted = syncClearedStages(user, uid, isGlobal);
        sendNoticeMail(user, uid, granted, isGlobal);
        return granted;
    }

    /** The catch-up itself (also the GM panel's sync button). */
    public static List<String> syncClearedStages(JSONObject userData, Long uid, boolean isGlobal) {
        if (userData == null || userData.getJSONObject("troop") == null
                || userData.getJSONObject("troop").getJSONObject("chars") == null
                || userData.getJSONObject("building") == null || userData.getJSONObject("dexNav") == null) {
            return Collections.emptyList(); // a new account without a save yet
        }
        getCatalog();
        List<JSONObject> entries = new ArrayList<>();

        // Cleared stages (state >= 2)
        JSONObject dungeon = userData.getJSONObject("dungeon");
        JSONObject stages = dungeon == null ? null : dungeon.getJSONObject("stages");
        if (stages != null) {
            for (String sid : stages.keySet()) {
                if (cleared(stages, sid)) {
                    entries.addAll(stageEntries(sid));
                }
            }
        }
        // Archive stories actually read. rc counts reads; uts is only when the entry was unlocked.
        JSONObject sr = userData.getJSONObject("storyreview");
        JSONObject groups = sr == null ? null : sr.getJSONObject("groups");
        if (groups != null) {
            for (String gid : groups.keySet()) {
                JSONObject g = groups.getJSONObject(gid);
                JSONArray stories = g == null ? null : g.getJSONArray("stories");
                if (stories == null) continue;
                for (int i = 0; i < stories.size(); i++) {
                    JSONObject s = stories.getJSONObject(i);
                    if (s != null && s.getIntValue("rc") > 0) {
                        entries.addAll(byStoryId.getOrDefault(s.getString("id"), Collections.emptyList()));
                    }
                }
            }
        }
        // Stories played in events and game modes (/story/finishStory flags)
        JSONObject status = userData.getJSONObject("status");
        JSONObject flags = status == null ? null : status.getJSONObject("flags");
        if (flags != null) {
            for (String fid : flags.keySet()) {
                if (flags.getIntValue(fid) > 0) {
                    entries.addAll(storyEntries(userData, fid));
                }
            }
        }
        entries.addAll(claimedIsRewards(userData));

        List<String> granted = new ArrayList<>();
        Set<String> owned = ownedChars(userData);
        grantEntries(userData, uid, entries, null, isGlobal, owned, false, granted);

        JSONObject pending = userData.getJSONObject(PENDING_KEY);
        if (pending != null) {
            for (String charId : new ArrayList<>(pending.keySet())) {
                give(userData, uid, charId, isGlobal, owned, false, null, granted);
            }
        }
        log(uid, granted);
        return granted;
    }

    /** Integrated Strategies operators whose reward-track level (IS#n -> rogue_n-1) was already claimed. */
    private static List<JSONObject> claimedIsRewards(JSONObject userData) {
        JSONObject rlv2 = userData.getJSONObject("rlv2");
        JSONObject outer = rlv2 == null ? null : rlv2.getJSONObject("outer");
        JSONObject table = ArknightsApplication.roguelikeTopicTable;
        JSONObject details = table == null ? null : table.getJSONObject("details");
        List<JSONObject> out = new ArrayList<>();
        if (outer == null || details == null) return out;
        for (int n = 2; n <= 12; n++) {
            String theme = "rogue_" + (n - 1);
            JSONObject save = outer.getJSONObject(theme);
            JSONObject bp = save == null ? null : save.getJSONObject("bp");
            JSONObject taken = bp == null ? null : bp.getJSONObject("reward");
            JSONObject def = details.getJSONObject(theme);
            if (taken == null || taken.isEmpty() || def == null) continue;
            for (JSONObject entry : byGameModeKey.getOrDefault("IS#" + n + " Reward", Collections.emptyList())) {
                JSONArray milestones = def.getJSONArray("milestones");
                for (int i = 0; milestones != null && i < milestones.size(); i++) {
                    JSONObject m = milestones.getJSONObject(i);
                    if (entry.getString("charId").equals(m.getString("itemID")) && taken.containsKey(m.getString("id"))) {
                        out.add(entry);
                    }
                }
            }
        }
        return out;
    }

    // ───────────────────────── telling the client ─────────────────────────

    private static JSONObject copyInto(JSONObject target, String node, String key, Object value) {
        if (value != null) {
            mapIn(target, node).put(key, value);
        }
        return target;
    }

    /** Puts everything a new (or extra copy of an) operator changed into a playerDataDelta.modified. */
    public static void putDelta(JSONObject userData, JSONObject modified, List<String> granted) {
        if (granted == null || granted.isEmpty()) return;
        JSONObject troop = userData.getJSONObject("troop");
        JSONObject chars = troop.getJSONObject("chars");
        JSONObject building = userData.getJSONObject("building");
        JSONObject dexNav = userData.getJSONObject("dexNav");
        JSONObject dex = dexNav == null ? null : dexNav.getJSONObject("character");
        JSONObject inventory = userData.getJSONObject("inventory");
        JSONObject status = userData.getJSONObject("status");

        for (String granted1 : granted) {
            String charId = isAmiyaPatch(granted1) ? AmiyaTemplate.BASE_CHAR_ID : granted1;
            for (String inst : chars.keySet()) {
                if (!charId.equals(chars.getJSONObject(inst).getString("charId"))) continue;
                copyInto(mapIn(modified, "troop"), "chars", inst, chars.getJSONObject(inst));
                JSONObject rooms = building == null ? null : building.getJSONObject("chars");
                if (rooms != null) {
                    copyInto(mapIn(modified, "building"), "chars", inst, rooms.getJSONObject(inst));
                }
            }
            JSONObject groups = troop.getJSONObject("charGroup");
            if (groups != null) {
                copyInto(mapIn(modified, "troop"), "charGroup", charId, groups.getJSONObject(charId));
            }
            if (dex != null) {
                copyInto(mapIn(modified, "dexNav"), "character", charId, dex.getJSONObject(charId));
            }
            for (String token : new String[]{"p_" + charId, "class_p_" + charId}) {
                if (inventory != null && inventory.containsKey(token)) {
                    mapIn(modified, "inventory").put(token, inventory.get(token));
                }
            }
        }
        mapIn(modified, "troop").put("curCharInstId", troop.get("curCharInstId"));
        for (String coin : new String[]{"hggShard", "lggShard"}) {
            if (status != null && status.containsKey(coin)) {
                mapIn(modified, "status").put(coin, status.get(coin));
            }
        }
    }

    /**
     * Tells the player in the mail box, for routes where the game shows no new-operator popup.
     * The operator is already in the account; the mail carries no items.
     *
     * @return true when the mail was written and pushFlags.hasGifts set
     */
    public static boolean sendNoticeMail(JSONObject userData, Long uid, List<String> granted, boolean isGlobal) {
        if (uid == null || granted == null || granted.isEmpty() || ArknightsApplication.jdbcTemplate == null) {
            return false;
        }
        try {
            StringBuilder names = new StringBuilder();
            StringBuilder lines = new StringBuilder();
            for (String charId : granted) {
                JSONObject entry = byCharId.get(charId);
                JSONObject ch = ArknightsApplication.characterJson == null ? null
                        : ArknightsApplication.characterJson.getJSONObject(charId);
                String name = entry != null ? entry.getString(isGlobal ? "nameEn" : "nameCn")
                        : ch != null ? ch.getString(isGlobal ? "appellation" : "name") : charId;
                String story = entry == null ? null : entry.getString(isGlobal ? "storyEn" : "storyCn");
                if (names.length() > 0) names.append(isGlobal ? ", " : "、");
                names.append(name);
                lines.append("\n- ").append(name);
                if (story != null && !story.isEmpty()) {
                    lines.append(isGlobal ? " (" : "（").append(story).append(isGlobal ? ")" : "）");
                }
            }
            String subject = (isGlobal ? "New operator: " : "新干员：") + names;
            if (subject.length() > 200) {
                subject = isGlobal ? granted.size() + " new operators joined you" : "有 " + granted.size() + " 名新干员加入了你";
            }
            long now = ArknightsApplication.getTimestamp();
            JSONObject mail = new JSONObject(true);
            mail.put("mailId", mailInstanceDao.nextMailId(uid));
            mail.put("from", isGlobal ? "Rhodes Island" : "罗德岛");
            mail.put("subject", subject);
            mail.put("content", (isGlobal ? "These operators joined you from stories you finished:\n"
                    : "看完剧情后，这些干员加入了你：\n") + lines
                    + (isGlobal ? "\n\nThey are already in your operator list. You do not need to do anything."
                    : "\n\n他们已经在干员列表里，不用做任何操作。"));
            mail.put("createAt", now);
            mail.put("expireAt", now + 30L * 86400L);
            mail.put("state", 0);
            mail.put("hasItem", 0);
            mail.put("type", 1);
            mail.put("platform", -1);
            mail.put("items", new JSONArray());
            mailInstanceDao.insert(uid, mail);
            mapIn(userData, "pushFlags").put("hasGifts", 1);
            return true;
        } catch (Exception e) {
            LOGGER.warn("[StoryAtlas] Failed sending unlock mail to uid={}: {}", uid, e.toString());
            return false;
        }
    }
}
