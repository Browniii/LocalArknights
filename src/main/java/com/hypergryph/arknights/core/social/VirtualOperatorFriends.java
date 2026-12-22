package com.hypergryph.arknights.core.social;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.function.EnCatalog;

import javax.servlet.http.HttpServletRequest;
import java.util.*;

/**
 * Automatically generates virtual operator friends for every obtainable operator,
 * merging operators and their alters (from char_meta_table.json -> spCharGroups)
 * under a single base-operator profile:
 *  - Deterministic UID >= VIRTUAL_UID_BASE (900_000_000L)
 *  - Profile picture (avatar type=ASSISTANT, avatar_ass_01) and assistant art always use
 *    the BASE operator's max (E2) picture (or E0 if base is 1-3* without E2)
 *  - assistCharList contains maxed-out versions (max E2/level, Pot 6, 200% trust, Skill 7,
 *    all skills M3, all modules Stage 3) of the base operator AND all of their alters (up to 3 slots)
 *  - Standardized profile fields with deterministically randomized namecard skin from a safe CN+EN set
 *  - On Global (EN) requests, filters to EN-available operators and uses English names.
 */
public final class VirtualOperatorFriends {

    public static final long VIRTUAL_UID_BASE = 900_000_000L;
    private static final int FAVOR_MAX = 25570;

    /** Curated set of namecard skins present on both CN and Global (EN). */
    private static final String[] SAFE_NAMECARD_SKINS = {
            "nc_rhodes_default",
            "nc_rhodes_light",
            "nc_sports_1",
            "nc_sandbox_1",
            "nc_landscape_1",
            "nc_moon_1",
            "nc_undertides_1",
            "nc_5d5_1",
            "nc_movie_1",
            "nc_sweetness_1",
            "nc_as2024_dreamer",
            "nc_as2024_pilgrim",
            "nc_as2024_throne",
            "nc_as2024_novafive"
    };

    private static volatile JSONObject cachedSource;
    private static volatile List<BotProfile> allProfiles = Collections.emptyList();
    private static volatile Map<Long, BotProfile> byUid = Collections.emptyMap();
    private static volatile Map<String, List<BotProfile>> byProfession = Collections.emptyMap();

    private VirtualOperatorFriends() {
    }

    public static final class BotMember {
        public final String charId;
        public final String cnName;
        public final String profession;
        public final int rarity;
        public final int maxPhase;
        public final String e2SkinId;
        public final JSONObject assistChar;
        public final double powerScore;

        BotMember(String charId, String cnName, String profession, int rarity,
                  int maxPhase, String e2SkinId, JSONObject assistChar, double powerScore) {
            this.charId = charId;
            this.cnName = cnName;
            this.profession = profession;
            this.rarity = rarity;
            this.maxPhase = maxPhase;
            this.e2SkinId = e2SkinId;
            this.assistChar = assistChar;
            this.powerScore = powerScore;
        }
    }

    public static final class BotProfile {
        public final long uid;
        public final BotMember base;
        public final List<BotMember> members; // base + alters (1..3)
        public final String nameCardSkinId;

        BotProfile(long uid, BotMember base, List<BotMember> members, String nameCardSkinId) {
            this.uid = uid;
            this.base = base;
            this.members = members;
            this.nameCardSkinId = nameCardSkinId;
        }

        public String displayName(boolean isGlobal) {
            if (isGlobal) {
                String en = EnCatalog.charName(base.charId);
                if (en != null && !en.isEmpty()) {
                    return en;
                }
            }
            return base.cnName;
        }

        public List<BotMember> visibleMembers(boolean isGlobal) {
            if (!isGlobal || !EnCatalog.available()) {
                return members;
            }
            List<BotMember> out = new ArrayList<>(members.size());
            for (BotMember m : members) {
                if (EnCatalog.enHasChar(m.charId)) {
                    out.add(m);
                }
            }
            return out;
        }
    }

    public static boolean isVirtualUid(long uid) {
        return uid >= VIRTUAL_UID_BASE;
    }

    public static boolean isGlobalRequest(HttpServletRequest request) {
        if (request == null) {
            return EnCatalog.enMode();
        }
        String host = request.getHeader("X-Lark-Host");
        if (host == null || host.isEmpty()) {
            host = request.getHeader("X-Forwarded-Host");
        }
        if (host == null || host.isEmpty()) {
            host = request.getHeader("Host");
        }
        if (host != null && host.toLowerCase(Locale.ROOT).contains("global")) {
            return true;
        }
        return EnCatalog.enMode();
    }

    private static void ensureLoaded() {
        JSONObject src = ArknightsApplication.characterJson;
        if (src == null) {
            return;
        }
        if (src == cachedSource && !allProfiles.isEmpty()) {
            return;
        }
        synchronized (VirtualOperatorFriends.class) {
            if (src == cachedSource && !allProfiles.isEmpty()) {
                return;
            }
            // Index modules per charId from uniequipTable
            Map<String, List<String>> equipsByChar = new HashMap<>();
            JSONObject eqTable = ArknightsApplication.uniequipTable;
            if (eqTable != null) {
                for (String eqId : eqTable.keySet()) {
                    JSONObject eq = eqTable.getJSONObject(eqId);
                    if (eq == null) continue;
                    String cid = eq.getString("charId");
                    if (cid == null || cid.isEmpty()) continue;
                    equipsByChar.computeIfAbsent(cid, k -> new ArrayList<>()).add(eqId);
                }
            }

            // Build BotMember for every obtainable operator
            Map<String, BotMember> memberMap = new LinkedHashMap<>();
            for (String cid : src.keySet()) {
                if (cid == null || !cid.startsWith("char_")) continue;
                JSONObject def = src.getJSONObject(cid);
                if (def == null || def.getBooleanValue("isNotObtainable")) continue;
                String prof = def.getString("profession");
                if (prof == null || "TOKEN".equals(prof) || "TRAP".equals(prof)) continue;
                memberMap.put(cid, buildMember(cid, def, equipsByChar.get(cid), eqTable));
            }

            // Group operators with their alters using char_meta_table.json -> spCharGroups
            List<List<BotMember>> rawGroups = new ArrayList<>();
            Set<String> assigned = new HashSet<>();
            JSONObject meta = ArknightsApplication.charMetaTable;
            JSONObject spGroups = meta == null ? null : meta.getJSONObject("spCharGroups");
            if (spGroups != null) {
                for (String baseKey : spGroups.keySet()) {
                    JSONArray arr = spGroups.getJSONArray(baseKey);
                    if (arr == null || arr.isEmpty()) continue;
                    List<BotMember> grp = new ArrayList<>();
                    // Ensure base operator is first in the group
                    BotMember baseMem = memberMap.get(baseKey);
                    if (baseMem != null && assigned.add(baseKey)) {
                        grp.add(baseMem);
                    }
                    for (int i = 0; i < arr.size() && grp.size() < 3; i++) {
                        String cid = arr.getString(i);
                        if (cid == null || cid.equals(baseKey)) continue;
                        BotMember m = memberMap.get(cid);
                        if (m != null && assigned.add(cid)) {
                            grp.add(m);
                        }
                    }
                    if (!grp.isEmpty()) {
                        rawGroups.add(grp);
                    }
                }
            }
            // Any obtainable operator not present in spCharGroups becomes its own singleton profile
            for (Map.Entry<String, BotMember> e : memberMap.entrySet()) {
                if (assigned.add(e.getKey())) {
                    rawGroups.add(Collections.singletonList(e.getValue()));
                }
            }

            // Sort groups by highest rarity in group desc, then base charId asc for stable UIDs
            rawGroups.sort((a, b) -> {
                int ra = a.stream().mapToInt(m -> m.rarity).max().orElse(0);
                int rb = b.stream().mapToInt(m -> m.rarity).max().orElse(0);
                if (rb != ra) return Integer.compare(rb, ra);
                return a.get(0).charId.compareTo(b.get(0).charId);
            });

            List<BotProfile> profiles = new ArrayList<>(rawGroups.size());
            Map<Long, BotProfile> uidMap = new LinkedHashMap<>(rawGroups.size() * 2);
            Map<String, List<BotProfile>> profMap = new HashMap<>();

            long nextUid = VIRTUAL_UID_BASE + 1;
            for (List<BotMember> grp : rawGroups) {
                BotMember base = grp.get(0);
                int skinIdx = Math.floorMod(base.charId.hashCode(), SAFE_NAMECARD_SKINS.length);
                String ncSkin = SAFE_NAMECARD_SKINS[skinIdx];

                BotProfile profile = new BotProfile(nextUid, base, grp, ncSkin);
                profiles.add(profile);
                uidMap.put(nextUid, profile);

                Set<String> seenProf = new HashSet<>();
                for (BotMember m : grp) {
                    if (seenProf.add(m.profession)) {
                        profMap.computeIfAbsent(m.profession, k -> new ArrayList<>()).add(profile);
                    }
                }
                nextUid++;
            }

            allProfiles = profiles;
            byUid = uidMap;
            byProfession = profMap;
            cachedSource = src;
            ArknightsApplication.LOGGER.info("[VirtualOperatorFriends] Initialized {} grouped virtual operator profiles ({} total operators)",
                    profiles.size(), memberMap.size());
        }
    }

    private static BotMember buildMember(String cid, JSONObject def, List<String> charEquips, JSONObject eqTable) {
        String name = def.getString("name");
        if (name == null || name.isEmpty()) name = cid;
        String prof = def.getString("profession");
        int rarity = rarityOf(def);

        JSONArray phases = def.getJSONArray("phases");
        int maxPhase = (phases == null || phases.isEmpty()) ? 0 : phases.size() - 1;
        int maxLevel = 1;
        if (phases != null && !phases.isEmpty()) {
            JSONObject lastPhase = phases.getJSONObject(maxPhase);
            if (lastPhase != null) {
                maxLevel = Math.max(1, lastPhase.getIntValue("maxLevel"));
            }
        }
        int maxSkillLvl = maxPhase >= 1 ? 7 : 1;
        int maxPot = 5;
        JSONArray potRanks = def.getJSONArray("potentialRanks");
        if (potRanks != null) {
            maxPot = potRanks.size();
        }

        String skinId = resolveE2Skin(cid, maxPhase);

        JSONArray skillsArr = new JSONArray();
        JSONArray defSkills = def.getJSONArray("skills");
        int skillCount = defSkills == null ? 0 : defSkills.size();
        for (int i = 0; i < skillCount; i++) {
            JSONObject skDef = defSkills.getJSONObject(i);
            String skId = skDef == null ? null : skDef.getString("skillId");
            if (skId == null || skId.isEmpty()) continue;
            JSONObject sk = new JSONObject(true);
            sk.put("skillId", skId);
            sk.put("unlock", 1);
            sk.put("state", 0);
            sk.put("specializeLevel", maxPhase >= 2 ? 3 : 0);
            sk.put("completeUpgradeTime", -1);
            skillsArr.add(sk);
        }
        int defaultSkillIndex = skillsArr.isEmpty() ? 0 : skillsArr.size() - 1;

        JSONObject equipMap = new JSONObject(true);
        String currentEquip = null;
        if (maxPhase >= 2 && charEquips != null && !charEquips.isEmpty() && eqTable != null) {
            List<String> sortedEq = new ArrayList<>(charEquips);
            Collections.sort(sortedEq);
            for (String eqId : sortedEq) {
                JSONObject eqDef = eqTable.getJSONObject(eqId);
                String typeName = eqDef == null ? "" : String.valueOf(eqDef.getString("type"));
                boolean isInitial = "INITIAL".equalsIgnoreCase(typeName) || eqId.startsWith("uniequip_001_");
                JSONObject eqNode = new JSONObject(true);
                eqNode.put("hide", 0);
                eqNode.put("locked", 0);
                eqNode.put("level", isInitial ? 1 : 3);
                equipMap.put(eqId, eqNode);
                if (!isInitial && currentEquip == null) {
                    currentEquip = eqId;
                }
            }
            if (currentEquip == null) {
                currentEquip = sortedEq.get(0);
            }
        }

        JSONObject assistChar = new JSONObject(true);
        assistChar.put("charId", cid);
        assistChar.put("skinId", skinId);
        assistChar.put("skills", skillsArr);
        assistChar.put("mainSkillLvl", maxSkillLvl);
        assistChar.put("skillIndex", defaultSkillIndex);
        assistChar.put("evolvePhase", maxPhase);
        assistChar.put("favorPoint", FAVOR_MAX);
        assistChar.put("potentialRank", maxPot);
        assistChar.put("level", maxLevel);
        assistChar.put("crisisRecord", new JSONObject(true));
        assistChar.put("crisisV2Record", new JSONObject(true));
        assistChar.put("currentEquip", currentEquip);
        assistChar.put("equip", equipMap);

        double score = 150.0 + (maxPhase * 60.0) + maxLevel + (skillsArr.size() * 15.0) + (currentEquip != null ? 30.0 : 0.0);
        return new BotMember(cid, name, prof, rarity, maxPhase, skinId, assistChar, score);
    }

    private static int rarityOf(JSONObject def) {
        if (def == null) return 0;
        Object r = def.get("rarity");
        if (r instanceof Number) return ((Number) r).intValue();
        String s = String.valueOf(r);
        if (s.startsWith("TIER_")) {
            try {
                return Integer.parseInt(s.substring(5));
            } catch (NumberFormatException ignored) {
            }
        }
        return 0;
    }

    private static String resolveE2Skin(String charId, int maxPhase) {
        try {
            JSONObject full = ArknightsApplication.skinTableFull;
            JSONObject evolveMap = full == null ? null : full.getJSONObject("buildinEvolveMap");
            JSONObject charMap = evolveMap == null ? null : evolveMap.getJSONObject(charId);
            if (charMap != null) {
                if (maxPhase >= 2 && charMap.getString("2") != null) {
                    return charMap.getString("2");
                }
                if (charMap.getString("0") != null) {
                    return charMap.getString("0");
                }
            }
        } catch (Exception ignored) {
        }
        return charId + (maxPhase >= 2 ? "#2" : "#1");
    }

    private static JSONObject buildAssistantAvatar() {
        JSONObject avatar = new JSONObject(true);
        avatar.put("type", "ASSISTANT");
        avatar.put("id", "avatar_ass_01");
        return avatar;
    }

    private static JSONObject buildSkinNode(String skinId) {
        JSONObject skin = new JSONObject(true);
        JSONObject tmpl = new JSONObject(true);
        tmpl.put("nc_rhodes_default", 0);
        tmpl.put(skinId, 0);
        skin.put("selected", skinId);
        skin.put("state", new JSONObject(true));
        skin.put("tmpl", tmpl);
        return skin;
    }

    public static List<BotProfile> listAll(boolean isGlobal) {
        ensureLoaded();
        if (!isGlobal || !EnCatalog.available()) {
            return allProfiles;
        }
        List<BotProfile> out = new ArrayList<>(allProfiles.size());
        for (BotProfile p : allProfiles) {
            if (EnCatalog.enHasChar(p.base.charId) && !p.visibleMembers(true).isEmpty()) {
                out.add(p);
            }
        }
        return out;
    }

    public static BotProfile getByUid(long uid) {
        ensureLoaded();
        return byUid.get(uid);
    }

    /** ViewModel returned inside /social/getSortListInfo (type=1) */
    public static JSONObject buildViewModel(BotProfile profile) {
        long now = ArknightsApplication.getTimestamp();
        JSONObject vm = new JSONObject(true);
        vm.put("uid", String.valueOf(profile.uid));
        vm.put("level", 120);
        vm.put("infoShare", 0);
        vm.put("infoShareVisited", 0);
        vm.put("recentVisited", false);
        vm.put("lastOnlineTime", now);
        vm.put("activity", new JSONObject(true));
        return vm;
    }

    /** Full Friend Detail returned inside /social/getFriendList, /social/searchPlayer, and /social/getNameCardWithStatus */
    public static JSONObject buildFriendDetail(long uid, boolean isGlobal) {
        BotProfile profile = getByUid(uid);
        if (profile == null) {
            return null;
        }
        List<BotMember> visible = profile.visibleMembers(isGlobal);
        if (visible.isEmpty()) {
            visible = Collections.singletonList(profile.base);
        }

        long now = ArknightsApplication.getTimestamp();
        JSONObject skin = buildSkinNode(profile.nameCardSkinId);

        JSONObject medalBoard = new JSONObject(true);
        medalBoard.put("type", "EMPTY");
        medalBoard.put("custom", null);
        medalBoard.put("template", null);

        JSONObject birthday = new JSONObject(true);
        birthday.put("month", 1);
        birthday.put("day", 1);

        int totalEquips = 0;
        JSONArray assistList = new JSONArray();
        for (BotMember m : visible) {
            assistList.add(m.assistChar);
            JSONObject eq = m.assistChar.getJSONObject("equip");
            if (eq != null) {
                totalEquips += eq.size();
            }
        }

        JSONObject equipStatus = new JSONObject(true);
        equipStatus.put("unlockCnt", totalEquips);
        equipStatus.put("limitedEquipCnt", 0);
        equipStatus.put("level3EquipCnt", totalEquips);
        equipStatus.put("equipCharCnt", visible.size());
        equipStatus.put("limitedCharCnt", 0);

        JSONArray board = new JSONArray();
        board.add("RHODES");
        board.add("GLASGOW");
        board.add("URSUS");
        board.add("RHINE");
        board.add("PENGUIN");
        board.add("KJERAG");

        JSONArray compOrder = new JSONArray();
        compOrder.add("module_sign");
        compOrder.add("module_assist");
        compOrder.add("module_medal");

        JSONObject misc = new JSONObject(true);
        misc.put("showDetail", true);
        misc.put("showBirthday", false);

        JSONObject styleOut = new JSONObject(true);
        styleOut.put("componentOrder", compOrder);
        styleOut.put("skin", skin);
        styleOut.put("misc", misc);

        JSONObject player = new JSONObject(true);
        player.put("nickName", profile.displayName(isGlobal));
        player.put("nickNumber", "0001");
        player.put("uid", String.valueOf(profile.uid));
        player.put("registerTs", 1556668800L);
        player.put("mainStageProgress", "main_14-21");
        player.put("charCnt", visible.size());
        player.put("furnCnt", 0);
        player.put("skinCnt", visible.size());
        player.put("secretary", profile.base.charId);
        player.put("secretarySkinId", profile.base.e2SkinId);
        player.put("secretarySkinSp", false);
        player.put("resume", "Rhodes Island Support");
        player.put("teamV2", new JSONObject(true));
        player.put("friendNumLimit", 500);
        player.put("serverName", isGlobal ? "Global" : "Rhodes Island");
        player.put("level", 120);
        player.put("avatarId", "avatar_ass_01");
        player.put("avatar", buildAssistantAvatar());
        player.put("assistCharList", assistList);
        player.put("lastOnlineTime", now);
        player.put("board", board);
        player.put("infoShare", 0);
        player.put("medalBoard", medalBoard);
        player.put("birthday", birthday);
        player.put("equipStatus", equipStatus);
        player.put("nameCardStyle", styleOut);
        player.put("activity", new JSONObject(true));
        player.put("magazineBoard", new JSONArray());
        player.put("friendPrivate", 0);
        player.put("recentVisited", 0);
        player.put("clueSendToMe", 0);
        player.put("clueReceiveFromMe", new JSONArray());
        player.put("skin", skin);
        return player;
    }

    /** Entry returned inside /quest/getAssistList for a matching profession slot */
    public static JSONObject buildAssistEntry(BotProfile profile, String profession, boolean isGlobal, Set<String> usedCharIds) {
        List<BotMember> visible = profile.visibleMembers(isGlobal);
        if (visible.isEmpty()) {
            return null;
        }
        int slotIndex = -1;
        BotMember matched = null;
        JSONArray assistList = new JSONArray();
        for (int i = 0; i < visible.size(); i++) {
            BotMember m = visible.get(i);
            assistList.add(m.assistChar);
            if (slotIndex < 0 && profession != null && profession.equals(m.profession)) {
                if (usedCharIds == null || usedCharIds.add(m.charId)) {
                    slotIndex = i;
                    matched = m;
                }
            }
        }
        if (slotIndex < 0 || matched == null) {
            return null;
        }

        long now = ArknightsApplication.getTimestamp();
        JSONObject entry = new JSONObject(true);
        entry.put("uid", String.valueOf(profile.uid));
        entry.put("aliasName", "");
        entry.put("nickName", profile.displayName(isGlobal));
        entry.put("nickNumber", "0001");
        entry.put("level", 120);
        entry.put("avatarId", "avatar_ass_01");
        entry.put("avatar", buildAssistantAvatar());
        entry.put("lastOnlineTime", now);
        entry.put("assistCharList", assistList);
        entry.put("assistSlotIndex", slotIndex);
        entry.put("powerScore", matched.powerScore);
        entry.put("isFriend", true);
        entry.put("canRequestFriend", false);
        entry.put("secretary", profile.base.charId);
        entry.put("secretarySkinId", profile.base.e2SkinId);
        entry.put("secretarySkinSp", false);
        return entry;
    }

    /** Returns virtual operator profiles that have at least one member matching the requested profession */
    public static List<BotProfile> listByProfession(String profession, boolean isGlobal) {
        ensureLoaded();
        List<BotProfile> raw = profession == null ? Collections.emptyList() : byProfession.getOrDefault(profession, Collections.emptyList());
        List<BotProfile> out = new ArrayList<>(raw.size());
        for (BotProfile p : raw) {
            if (!isGlobal || !EnCatalog.available() || (EnCatalog.enHasChar(p.base.charId) && !p.visibleMembers(true).isEmpty())) {
                out.add(p);
            }
        }
        return out;
    }
}
