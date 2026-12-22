package com.hypergryph.arknights.core.function;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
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
 */
public final class StoryAtlasHelper {

    private static final Logger LOGGER = LogManager.getLogger();
    public static final String CLAIMED_KEY = "_storyAtlasClaimed";

    private static volatile long loadedReloadTs = -1L;
    private static volatile JSONObject rawCatalog;
    private static volatile Map<String, List<JSONObject>> byStageId = Collections.emptyMap();
    private static volatile Map<String, List<JSONObject>> byStoryId = Collections.emptyMap();
    private static volatile Map<String, List<JSONObject>> byGameModeKey = Collections.emptyMap();
    private static volatile Map<String, JSONObject> byCharId = Collections.emptyMap();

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
                    JSONArray sids = o.getJSONArray("stageIds");
                    if (sids != null) {
                        for (int j = 0; j < sids.size(); j++) {
                            String sid = sids.getString(j);
                            if (sid != null && !sid.isEmpty()) {
                                stgMap.computeIfAbsent(sid, k -> new ArrayList<>()).add(o);
                            }
                        }
                    }
                    JSONArray rids = o.getJSONArray("storyIds");
                    if (rids != null) {
                        for (int j = 0; j < rids.size(); j++) {
                            String rid = rids.getString(j);
                            if (rid != null && !rid.isEmpty()) {
                                strMap.computeIfAbsent(rid, k -> new ArrayList<>()).add(o);
                            }
                        }
                    }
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
            loadedReloadTs = ArknightsApplication.lastReloadTs;
            LOGGER.info("[StoryAtlas] Loaded {} operators ({} stage hooks, {} story hooks, {} game-mode hooks)",
                    chMap.size(), stgMap.size(), strMap.size(), gmMap.size());
        } catch (Exception e) {
            LOGGER.error("[StoryAtlas] Failed loading story_atlas_resolved.json: {}", e.toString());
        }
        return rawCatalog == null ? new JSONObject(true) : rawCatalog;
    }

    private static JSONObject claimedMap(JSONObject userData) {
        JSONObject claimed = userData.getJSONObject(CLAIMED_KEY);
        if (claimed == null) {
            claimed = new JSONObject(true);
            userData.put(CLAIMED_KEY, claimed);
        }
        return claimed;
    }

    private static boolean allowForClient(String charId, boolean isGlobal) {
        if (charId == null || charId.isEmpty()) return false;
        if ("char_1001_amiya2".equals(charId) || "char_1037_amiya3".equals(charId)) {
            return true;
        }
        if (isGlobal && EnCatalog.available() && !EnCatalog.enHasChar(charId)) {
            return false;
        }
        return ArknightsApplication.characterJson != null && ArknightsApplication.characterJson.containsKey(charId);
    }

    private static boolean unlockAmiyaPatch(JSONObject userData, String patchCharId) {
        boolean unlocked = com.hypergryph.arknights.core.chartemplate.AmiyaTemplate.unlock(userData, patchCharId);
        if (!unlocked) {
            // Check if already unlocked on Amiya
            String instId = com.hypergryph.arknights.core.chartemplate.AmiyaTemplate.findInstId(userData);
            if (instId != null) {
                JSONObject c = userData.getJSONObject("troop").getJSONObject("chars").getJSONObject(instId);
                JSONObject tmpl = c == null ? null : c.getJSONObject("tmpl");
                if (tmpl != null && tmpl.containsKey(patchCharId)) {
                    return true;
                }
            }
        }
        return unlocked;
    }

    /** Mark a charId as already claimed (e.g., when vanilla first-clear rewards just granted it). */
    public static void markClaimed(JSONObject userData, String charId) {
        if (userData == null || charId == null || charId.isEmpty()) return;
        claimedMap(userData).put(charId, 1);
    }

    private static List<String> grantEntries(JSONObject userData, Long uid, List<JSONObject> entries,
                                             JSONArray dropRewards, boolean isGlobal, boolean respectClaimed) {
        if (userData == null || entries == null || entries.isEmpty()) {
            return Collections.emptyList();
        }
        JSONObject claimed = claimedMap(userData);
        List<String> granted = new ArrayList<>();

        for (JSONObject entry : entries) {
            List<String> toGrant = new ArrayList<>();
            String primId = entry.getString("charId");
            if (primId != null && !primId.isEmpty()) {
                toGrant.add(primId);
            }
            JSONArray comps = entry.getJSONArray("linkedCompanions");
            if (comps != null) {
                for (int i = 0; i < comps.size(); i++) {
                    JSONObject cp = comps.getJSONObject(i);
                    String cpid = cp == null ? null : cp.getString("charId");
                    if (cpid != null && !cpid.isEmpty()) {
                        toGrant.add(cpid);
                    }
                }
            }
            for (String charId : toGrant) {
                if (respectClaimed && claimed.getIntValue(charId) > 0) {
                    continue;
                }
                if (!allowForClient(charId, isGlobal)) {
                    continue;
                }
                if ("char_1001_amiya2".equals(charId) || "char_1037_amiya3".equals(charId)) {
                    if (unlockAmiyaPatch(userData, charId)) {
                        claimed.put(charId, 1);
                        granted.add(charId);
                    }
                    continue;
                }
                try {
                    processArray.grantChar(userData, charId, 1);
                    claimed.put(charId, 1);
                    granted.add(charId);
                    if (dropRewards != null) {
                        JSONObject item = new JSONObject(true);
                        item.put("id", charId);
                        item.put("count", 1);
                        item.put("type", "CHAR");
                        dropRewards.add(item);
                    }
                } catch (Exception e) {
                    LOGGER.warn("[StoryAtlas] Failed granting {} to uid={}: {}", charId, uid, e.toString());
                }
            }
        }
        if (!granted.isEmpty()) {
            LOGGER.info("[StoryAtlas] uid={} unlocked {} operator(s): {}", uid, granted.size(), granted);
        }
        return granted;
    }

    /** Triggered on non-practice battleFinish (2★/3★) and finishStoryStage. */
    public static List<String> onStageCleared(JSONObject userData, Long uid, String stageId,
                                              JSONArray dropRewards, boolean isGlobal) {
        if (!isEnabled() || stageId == null || stageId.isEmpty()) {
            return Collections.emptyList();
        }
        getCatalog();
        List<JSONObject> list = byStageId.get(stageId);
        if ((list == null || list.isEmpty()) && stageId.contains("#")) {
            list = byStageId.get(stageId.substring(0, stageId.indexOf('#')));
        }
        return grantEntries(userData, uid, list, dropRewards, isGlobal, true);
    }

    /** Triggered on Archives story read (/storyreview/readStory) and /story/finishStory. */
    public static List<String> onStoryRead(JSONObject userData, Long uid, String storyId,
                                           JSONArray dropRewards, boolean isGlobal) {
        if (!isEnabled() || storyId == null || storyId.isEmpty()) {
            return Collections.emptyList();
        }
        getCatalog();
        List<JSONObject> list = byStoryId.get(storyId);
        return grantEntries(userData, uid, list, dropRewards, isGlobal, true);
    }

    /** Triggered by Game Mode milestones (Reclamation Algorithm / IS). */
    public static List<String> onGameModeTrigger(JSONObject userData, Long uid, String gameModeKey,
                                                 JSONArray dropRewards, boolean isGlobal) {
        if (!isEnabled() || gameModeKey == null || gameModeKey.isEmpty()) {
            return Collections.emptyList();
        }
        getCatalog();
        List<JSONObject> list = byGameModeKey.get(gameModeKey);
        return grantEntries(userData, uid, list, dropRewards, isGlobal, true);
    }

    /** Grant any linked companions attached to a primary operator (e.g., Gold Cert Store Estelle -> Earthspirit/Breeze). */
    public static List<String> grantCompanionsFor(JSONObject userData, Long uid, String primaryCharId,
                                                  JSONArray dropRewards, boolean isGlobal) {
        if (userData == null || primaryCharId == null || primaryCharId.isEmpty()) {
            return Collections.emptyList();
        }
        getCatalog();
        JSONObject entry = byCharId.get(primaryCharId);
        if (entry == null) {
            return Collections.emptyList();
        }
        JSONArray comps = entry.getJSONArray("linkedCompanions");
        if (comps == null || comps.isEmpty()) {
            return Collections.emptyList();
        }
        JSONObject claimed = claimedMap(userData);
        List<String> granted = new ArrayList<>();
        for (int i = 0; i < comps.size(); i++) {
            JSONObject cp = comps.getJSONObject(i);
            String cpid = cp == null ? null : cp.getString("charId");
            if (cpid == null || cpid.isEmpty() || claimed.getIntValue(cpid) > 0 || !allowForClient(cpid, isGlobal)) {
                continue;
            }
            try {
                processArray.grantChar(userData, cpid, 1);
                claimed.put(cpid, 1);
                granted.add(cpid);
                if (dropRewards != null) {
                    JSONObject item = new JSONObject(true);
                    item.put("id", cpid);
                    item.put("count", 1);
                    item.put("type", "CHAR");
                    dropRewards.add(item);
                }
            } catch (Exception e) {
                LOGGER.warn("[StoryAtlas] Failed granting companion {} for {}: {}", cpid, primaryCharId, e.toString());
            }
        }
        if (!granted.isEmpty()) {
            LOGGER.info("[StoryAtlas] uid={} granted linked companion(s) for {}: {}", uid, primaryCharId, granted);
        }
        return granted;
    }

    /** Manual GM Panel grant for one operator (+ their linked companions if primary). */
    public static List<String> grantSingle(JSONObject userData, Long uid, String charId, boolean isGlobal) {
        if (userData == null || charId == null || charId.isEmpty()) {
            return Collections.emptyList();
        }
        getCatalog();
        JSONObject entry = byCharId.get(charId);
        if (entry != null) {
            return grantEntries(userData, uid, Collections.singletonList(entry), null, isGlobal, false);
        }
        if (!allowForClient(charId, isGlobal)) {
            return Collections.emptyList();
        }
        processArray.grantChar(userData, charId, 1);
        claimedMap(userData).put(charId, 1);
        return Collections.singletonList(charId);
    }

    /** One-click catch-up sync for an existing account's already-cleared stages & read stories. */
    public static List<String> syncClearedStages(JSONObject userData, Long uid, boolean isGlobal) {
        if (userData == null) {
            return Collections.emptyList();
        }
        getCatalog();
        List<String> allGranted = new ArrayList<>();
        // 1. Cleared dungeon stages (state >= 2)
        JSONObject dungeon = userData.getJSONObject("dungeon");
        JSONObject stages = dungeon == null ? null : dungeon.getJSONObject("stages");
        if (stages != null) {
            for (String sid : new ArrayList<>(stages.keySet())) {
                JSONObject st = stages.getJSONObject(sid);
                if (st != null && st.getIntValue("state") >= 2) {
                    List<JSONObject> list = byStageId.get(sid);
                    if ((list == null || list.isEmpty()) && sid.contains("#")) {
                        list = byStageId.get(sid.substring(0, sid.indexOf('#')));
                    }
                    allGranted.addAll(grantEntries(userData, uid, list, null, isGlobal, true));
                }
            }
        }
        // 2. Read Archive stories (storyreview.groups[*].stories)
        JSONObject sr = userData.getJSONObject("storyreview");
        JSONObject groups = sr == null ? null : sr.getJSONObject("groups");
        if (groups != null) {
            for (String gid : groups.keySet()) {
                JSONObject g = groups.getJSONObject(gid);
                JSONArray stories = g == null ? null : g.getJSONArray("stories");
                if (stories == null) continue;
                for (int i = 0; i < stories.size(); i++) {
                    JSONObject s = stories.getJSONObject(i);
                    if (s != null && (s.getIntValue("rc") > 0 || s.getLongValue("uts") > 0)) {
                        String storyId = s.getString("id");
                        allGranted.addAll(grantEntries(userData, uid, byStoryId.get(storyId), null, isGlobal, true));
                    }
                }
            }
        }
        // 3. Finished story flags
        JSONObject status = userData.getJSONObject("status");
        JSONObject flags = status == null ? null : status.getJSONObject("flags");
        if (flags != null) {
            for (String fid : flags.keySet()) {
                if (flags.getIntValue(fid) > 0) {
                    allGranted.addAll(grantEntries(userData, uid, byStoryId.get(fid), null, isGlobal, true));
                }
            }
        }
        return allGranted;
    }
}
