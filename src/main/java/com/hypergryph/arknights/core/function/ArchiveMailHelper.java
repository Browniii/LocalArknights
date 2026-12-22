package com.hypergryph.arknights.core.function;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.dao.mailInstanceDao;
import com.hypergryph.arknights.core.dao.userDao;
import com.hypergryph.arknights.core.file.IOTools;
import com.hypergryph.arknights.core.pojo.Account;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Recovers all non-server operator-written and special gift mails from
 * {@code data/excel/display_meta_table.json -> mailArchiveData.mailArchiveInfoDict}.
 *
 * <ul>
 *   <li>Mails linked to a playable operator are delivered <b>once</b> when the account owns
 *       (or newly obtains) that operator.</li>
 *   <li>Mails not linked to a playable operator are delivered <b>once</b> on startup/login.</li>
 *   <li>Delivery history is anchored on {@code mail_instance.def_id} (including claimed and
 *       soft-deleted rows), so no recovered mail is ever sent twice.</li>
 * </ul>
 */
public final class ArchiveMailHelper {

    public static final class ArchiveMailEntry {
        public final String defId;
        public final int sortId;
        public final String senderId;
        public final String linkedCharId; // null => non-playable / startup mail
        public final String title;
        public final String content;
        public final JSONArray rewardList;

        ArchiveMailEntry(String defId, int sortId, String senderId, String linkedCharId,
                         String title, String content, JSONArray rewardList) {
            this.defId = defId;
            this.sortId = sortId;
            this.senderId = senderId;
            this.linkedCharId = linkedCharId;
            this.title = title;
            this.content = content;
            this.rewardList = rewardList;
        }
    }

    private static final Pattern FROM_TITLE_PATTERN = Pattern.compile("来自([^的]+)的");
    private static final String CLOSURE_CHAR_ID = "char_4228_closur";

    private static volatile List<ArchiveMailEntry> cachedEntries;
    private static volatile long cachedReloadTs = Long.MIN_VALUE;

    private ArchiveMailHelper() {
    }

    public static synchronized List<ArchiveMailEntry> loadCatalog() {
        List<ArchiveMailEntry> cur = cachedEntries;
        if (cur != null && cachedReloadTs == ArknightsApplication.lastReloadTs) {
            return cur;
        }
        List<ArchiveMailEntry> entries = buildCatalogFromFiles();
        cachedEntries = entries;
        cachedReloadTs = ArknightsApplication.lastReloadTs;
        return entries;
    }

    private static List<ArchiveMailEntry> buildCatalogFromFiles() {
        List<ArchiveMailEntry> out = new ArrayList<>();
        try {
            JSONObject meta = readExcel("display_meta_table");
            if (meta == null) {
                return out;
            }
            JSONObject archiveData = meta.getJSONObject("mailArchiveData");
            JSONObject dict = archiveData == null ? null : archiveData.getJSONObject("mailArchiveInfoDict");
            if (dict == null || dict.isEmpty()) {
                return out;
            }

            JSONObject charTable = ArknightsApplication.characterJson;
            if (charTable == null || charTable.isEmpty()) {
                charTable = readExcel("character_table");
            }

            // Build lookup maps for playable operators only
            Set<String> playableIds = new HashSet<>();
            Map<String, String> nameToCharId = new HashMap<>();
            Map<String, String> suffixToCharId = new HashMap<>();
            if (charTable != null) {
                for (String cid : charTable.keySet()) {
                    if (cid == null || !cid.startsWith("char_")) {
                        continue;
                    }
                    JSONObject c = charTable.getJSONObject(cid);
                    if (c == null) {
                        continue;
                    }
                    String prof = c.getString("profession");
                    if ("TOKEN".equals(prof) || "TRAP".equals(prof) || c.getBooleanValue("isNotObtainable")) {
                        continue;
                    }
                    playableIds.add(cid);
                    String name = c.getString("name");
                    if (name != null && !name.isEmpty()) {
                        nameToCharId.putIfAbsent(name, cid);
                    }
                    String[] parts = cid.split("_");
                    if (parts.length >= 3) {
                        suffixToCharId.putIfAbsent(parts[2], cid);
                    }
                }
            }

            for (String defId : dict.keySet()) {
                JSONObject m = dict.getJSONObject(defId);
                if (m == null) {
                    continue;
                }
                String senderId = m.getString("senderId");
                String title = m.getString("title");
                String content = m.getString("content");
                int sortId = m.getIntValue("sortId");
                JSONArray rewards = m.getJSONArray("rewardList");
                JSONArray rewardCopy = new JSONArray();
                if (rewards != null) {
                    for (int i = 0; i < rewards.size(); i++) {
                        JSONObject rw = rewards.getJSONObject(i);
                        if (rw == null || rw.getString("id") == null || rw.getString("type") == null) {
                            continue;
                        }
                        JSONObject item = new JSONObject(true);
                        item.put("id", rw.getString("id"));
                        item.put("type", rw.getString("type"));
                        item.put("count", rw.getIntValue("count") <= 0 ? 1 : rw.getIntValue("count"));
                        item.put("ts", 0);
                        rewardCopy.add(item);
                    }
                }
                String linkedCharId = resolveLinkedCharId(defId, senderId, title, playableIds, nameToCharId, suffixToCharId);
                out.add(new ArchiveMailEntry(
                        defId,
                        sortId,
                        senderId == null || senderId.isEmpty() ? "penguin_logistics" : senderId,
                        linkedCharId,
                        title == null ? "" : title,
                        content == null ? "" : content,
                        rewardCopy
                ));
            }
            out.sort(Comparator.comparingInt(e -> e.sortId));
        } catch (Exception e) {
            ArknightsApplication.LOGGER.warn("[ArchiveMail] 加载 mailArchiveData 失败: {}", e.toString());
        }
        return out;
    }

    private static String resolveLinkedCharId(String defId, String senderId, String title,
                                              Set<String> playableIds,
                                              Map<String, String> nameToCharId,
                                              Map<String, String> suffixToCharId) {
        if (senderId != null && playableIds.contains(senderId)) {
            return senderId;
        }
        if (senderId != null && senderId.startsWith("amiya_") && playableIds.contains("char_002_amiya")) {
            return "char_002_amiya";
        }
        if ("npc_007_closure".equals(senderId) && playableIds.contains(CLOSURE_CHAR_ID)) {
            return CLOSURE_CHAR_ID;
        }
        if (title != null) {
            Matcher m = FROM_TITLE_PATTERN.matcher(title);
            if (m.find()) {
                String who = m.group(1).trim();
                String byName = nameToCharId.get(who);
                if (byName != null) {
                    return byName;
                }
            }
        }
        if (defId != null && defId.startsWith("mail_ap_2019_")) {
            String suffix = defId.substring("mail_ap_2019_".length());
            if ("closure".equals(suffix) && playableIds.contains(CLOSURE_CHAR_ID)) {
                return CLOSURE_CHAR_ID;
            }
            String bySuffix = suffixToCharId.get(suffix);
            if (bySuffix != null) {
                return bySuffix;
            }
        }
        return null;
    }

    /** Extracts the set of playable operator charIds currently owned by {@code userData}. */
    public static Set<String> ownedCharIds(JSONObject userData) {
        Set<String> owned = new HashSet<>();
        if (userData == null) {
            return owned;
        }
        JSONObject troop = userData.getJSONObject("troop");
        JSONObject chars = troop == null ? null : troop.getJSONObject("chars");
        if (chars == null) {
            return owned;
        }
        for (String key : chars.keySet()) {
            JSONObject ch = chars.getJSONObject(key);
            if (ch != null) {
                String cid = ch.getString("charId");
                if (cid != null && !cid.isEmpty()) {
                    owned.add(cid);
                }
            }
        }
        return owned;
    }

    /** Checks whether all attachments on a mail exist in the Global/EN catalog. */
    public static boolean isRewardListSafeForGlobal(JSONArray items) {
        if (items == null || items.isEmpty() || !EnCatalog.available()) {
            return true;
        }
        for (int i = 0; i < items.size(); i++) {
            JSONObject it = items.getJSONObject(i);
            if (it == null) {
                continue;
            }
            String id = it.getString("id");
            String type = it.getString("type");
            if (id == null || type == null) {
                continue;
            }
            if ("CHAR_SKIN".equalsIgnoreCase(type)) {
                if (!EnCatalog.allowSkin(id) && !enHasSkinDirect(id)) {
                    return false;
                }
            } else if ("CHAR".equalsIgnoreCase(type)) {
                if (!EnCatalog.enHasChar(id)) {
                    return false;
                }
            } else {
                if (!EnCatalog.enHasItem(id)) {
                    return false;
                }
            }
        }
        return true;
    }

    public static boolean isMailSafeForGlobal(JSONObject mail) {
        if (mail == null) {
            return true;
        }
        return isRewardListSafeForGlobal(mail.getJSONArray("items"));
    }

    private static Set<String> enSkinIdsCache;

    private static synchronized boolean enHasSkinDirect(String skinId) {
        if (enSkinIdsCache == null) {
            enSkinIdsCache = new HashSet<>();
            try {
                Path p = Path.of(System.getProperty("user.dir"), "data", "excel_en", "skin_table.json");
                if (Files.isRegularFile(p)) {
                    JSONObject j = IOTools.ReadJsonFile(p.toString());
                    JSONObject skins = j == null ? null : j.getJSONObject("charSkins");
                    if (skins != null) {
                        enSkinIdsCache.addAll(skins.keySet());
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return enSkinIdsCache.isEmpty() || enSkinIdsCache.contains(skinId);
    }

    /**
     * Pure deterministic planner: returns all archive mails that should now be delivered
     * to {@code userData} given the set of {@code alreadySentDefIds}.
     */
    public static List<ArchiveMailEntry> collectPendingMails(JSONObject userData,
                                                             Set<String> alreadySentDefIds,
                                                             boolean isGlobal) {
        List<ArchiveMailEntry> pending = new ArrayList<>();
        List<ArchiveMailEntry> catalog = loadCatalog();
        if (catalog.isEmpty()) {
            return pending;
        }
        Set<String> owned = ownedCharIds(userData);
        Set<String> sent = alreadySentDefIds == null ? java.util.Collections.emptySet() : alreadySentDefIds;

        for (ArchiveMailEntry entry : catalog) {
            if (sent.contains(entry.defId)) {
                continue;
            }
            if (isGlobal && !isRewardListSafeForGlobal(entry.rewardList)) {
                continue;
            }
            String reqChar = entry.linkedCharId;
            // On Global where Closure is not yet a playable operator, treat her 2019/500w mails as startup NPC mails.
            if (isGlobal && CLOSURE_CHAR_ID.equals(reqChar) && !EnCatalog.enHasChar(CLOSURE_CHAR_ID)) {
                reqChar = null;
            }
            if (reqChar == null || owned.contains(reqChar)) {
                pending.add(entry);
            }
        }
        return pending;
    }

    /**
     * Synchronizes all eligible un-sent archive mails for {@code uid} into {@code mail_instance}.
     * Thread-safe per account via {@link ArknightsApplication#userLock(Long)}.
     *
     * @return number of newly delivered archive mails
     */
    public static int syncForUser(long uid, JSONObject userData, boolean isGlobal) {
        if (uid <= 0 || userData == null) {
            return 0;
        }
        synchronized (ArknightsApplication.userLock(uid)) {
            Set<String> alreadySent = mailInstanceDao.sentDefIds(uid);
            List<ArchiveMailEntry> pending = collectPendingMails(userData, alreadySent, isGlobal);
            if (pending.isEmpty()) {
                return 0;
            }
            long now = System.currentTimeMillis() / 1000L;
            int nextId = mailInstanceDao.nextMailId(uid);
            int inserted = 0;
            int total = Math.max(pending.size(), 100);
            for (ArchiveMailEntry entry : pending) {
                JSONObject m = buildArchiveMailJson(entry, nextId++, uid, now - Math.max(0, total - entry.sortId));
                try {
                    mailInstanceDao.insert(uid, m);
                    inserted++;
                } catch (Exception e) {
                    ArknightsApplication.LOGGER.warn("[ArchiveMail] 补发邮件 {} 给 uid={} 失败: {}",
                            entry.defId, uid, e.toString());
                }
            }
            if (inserted > 0) {
                JSONObject flags = userData.getJSONObject("pushFlags");
                if (flags == null) {
                    flags = new JSONObject(true);
                    userData.put("pushFlags", flags);
                }
                flags.put("hasGifts", 1);
                ArknightsApplication.LOGGER.info("[ArchiveMail] 已为 uid={} 补发 {} 封干员/纪念邮件 (isGlobal={})",
                        uid, inserted, isGlobal);
            }
            return inserted;
        }
    }

    public static JSONObject buildArchiveMailJson(ArchiveMailEntry entry, int mailId, long uid, long createAt) {
        JSONObject m = new JSONObject(true);
        m.put("mailId", mailId);
        m.put("defId", entry.defId);
        m.put("from", entry.senderId);
        m.put("subject", entry.title);
        m.put("content", entry.content);
        m.put("createAt", createAt);
        m.put("expireAt", -1L);
        JSONArray items = JSON.parseArray(entry.rewardList.toJSONString());
        m.put("items", items);
        m.put("hasItem", items.isEmpty() ? 0 : 1);
        m.put("platform", -1);
        JSONObject style = new JSONObject(true);
        style.put("route", 0);
        style.put("banner", "");
        m.put("style", style);
        m.put("state", 0);
        m.put("uid", String.valueOf(uid));
        m.put("collectionId", null);
        m.put("type", 1);
        return m;
    }

    public static boolean isGlobalRequest(javax.servlet.http.HttpServletRequest request) {
        if (EnCatalog.enMode()) {
            return true;
        }
        if (request == null) {
            return false;
        }
        String host = request.getHeader("X-Lark-Host");
        if (host == null || host.isEmpty()) {
            host = request.getHeader("X-Forwarded-Host");
        }
        if (host == null || host.isEmpty()) {
            host = request.getHeader("Host");
        }
        return host != null && host.toLowerCase(java.util.Locale.ROOT).contains("global");
    }

    /** Startup backfill across all existing accounts in MySQL. */
    public static void syncAllAccountsOnStartup() {
        if (ArknightsApplication.jdbcTemplate == null) {
            return;
        }
        try {
            List<Long> uids = ArknightsApplication.jdbcTemplate.queryForList(
                    "SELECT uid FROM account", Long.class);
            if (uids == null || uids.isEmpty()) {
                return;
            }
            boolean isGlobal = EnCatalog.enMode();
            int totalMails = 0;
            int updatedAccounts = 0;
            for (Long uid : uids) {
                if (uid == null) {
                    continue;
                }
                synchronized (ArknightsApplication.userLock(uid)) {
                    String raw = userDao.queryUserJsonByUid(uid);
                    if (raw == null || raw.isBlank() || "{}".equals(raw.trim())) {
                        continue;
                    }
                    try {
                        JSONObject userData = JSON.parseObject(raw);
                        int n = syncForUser(uid, userData, isGlobal);
                        if (n > 0) {
                            userDao.setUserData(uid, userData);
                            totalMails += n;
                            updatedAccounts++;
                        }
                    } catch (Exception e) {
                        ArknightsApplication.LOGGER.warn("[ArchiveMail] 启动同步 uid={} 失败: {}",
                                uid, e.toString());
                    }
                }
            }
            if (totalMails > 0) {
                ArknightsApplication.LOGGER.info("[ArchiveMail] 启动回溯完成: 为 {} 个账号补发了共 {} 封干员/纪念邮件",
                        updatedAccounts, totalMails);
            }
        } catch (Exception e) {
            ArknightsApplication.LOGGER.warn("[ArchiveMail] 启动回溯失败: {}", e.toString());
        }
    }

    private static JSONObject readExcel(String tableName) {
        try {
            Path p = Path.of(System.getProperty("user.dir"), "data", "excel", tableName + ".json");
            if (!Files.isRegularFile(p)) {
                return null;
            }
            String text = Files.readString(p, StandardCharsets.UTF_8);
            return JSON.parseObject(text);
        } catch (Exception e) {
            return null;
        }
    }
}
