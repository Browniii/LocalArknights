package com.hypergryph.arknights.core.function;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.dao.userDao;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Grants every player all profile pictures, name cards, emote sets, home themes,
 * home backgrounds, individual furnitures, and complete furniture sets directly
 * from the live Excel tables ({@code display_meta_table.json} and {@code building_data.json}).
 *
 * <p>Idempotent: only grants items that are missing (or below the required set quantity
 * for furniture), so running on every server launch and every {@code /account/syncData}
 * automatically picks up newly added content without duplicating existing items.
 */
public final class CosmeticUnlockHelper {

    private static final class Catalog {
        final long reloadTs;
        final List<String> avatars = new ArrayList<>();
        final List<String> nameCards = new ArrayList<>();
        final List<String> emotes = new ArrayList<>();
        final List<String> homeThemes = new ArrayList<>();
        final List<String> homeBackgrounds = new ArrayList<>();
        final Map<String, Integer> furnitures = new LinkedHashMap<>();

        Catalog(long reloadTs) {
            this.reloadTs = reloadTs;
        }
    }

    private static volatile Catalog cachedCatalog;

    private CosmeticUnlockHelper() {
    }

    private static synchronized Catalog loadCatalog() {
        Catalog cur = cachedCatalog;
        if (cur != null && cur.reloadTs == ArknightsApplication.lastReloadTs) {
            return cur;
        }
        Catalog next = new Catalog(ArknightsApplication.lastReloadTs);
        try {
            JSONObject meta = readExcel("display_meta_table");
            if (meta != null) {
                JSONObject avatarData = meta.getJSONObject("playerAvatarData");
                if (avatarData != null) {
                    for (JSONObject a : each(avatarData.get("avatarList"))) {
                        String id = a.getString("avatarId");
                        if (id != null && !id.isEmpty() && !"ASSISTANT".equals(a.getString("avatarType"))) {
                            next.avatars.add(id);
                        }
                    }
                }

                JSONObject home = meta.getJSONObject("homeBackgroundData");
                if (home != null) {
                    for (JSONObject t : each(home.get("themeList"))) {
                        String id = t.getString("id");
                        if (id != null && !id.isEmpty()) {
                            next.homeThemes.add(id);
                        }
                    }
                    for (JSONObject b : each(home.get("homeBgDataList"))) {
                        String id = b.getString("bgId");
                        if (id != null && !id.isEmpty()) {
                            next.homeBackgrounds.add(id);
                        }
                    }
                }

                JSONObject nameCard = meta.getJSONObject("nameCardV2Data");
                if (nameCard != null) {
                    for (JSONObject c : each(nameCard.get("skinData"))) {
                        String id = c.getString("id");
                        if (id != null && !id.isEmpty()) {
                            next.nameCards.add(id);
                        }
                    }
                }

                JSONObject emoticon = meta.getJSONObject("emoticonData");
                if (emoticon != null) {
                    for (JSONObject x : each(emoticon.get("emoticonThemeTypeDict"))) {
                        String id = x.getString("itemId");
                        if (id != null && !id.isEmpty()) {
                            next.emotes.add(id);
                        }
                    }
                }
            }

            JSONObject building = readExcel("building_data");
            if (building != null) {
                JSONObject custom = building.getJSONObject("customData");
                JSONObject furns = custom == null ? null : custom.getJSONObject("furnitures");
                if (furns != null) {
                    for (String id : furns.keySet()) {
                        JSONObject f = furns.getJSONObject(id);
                        if (f == null || id == null || id.isEmpty()) {
                            continue;
                        }
                        int need = Math.max(1, f.getIntValue("quantity"));
                        next.furnitures.put(id, need);
                    }
                }
            }
        } catch (Exception e) {
            ArknightsApplication.LOGGER.warn("[CosmeticUnlock] Failed to load cosmetic/furniture tables: {}", e.toString());
        }
        cachedCatalog = next;
        return next;
    }

    /**
     * Ensures the given {@code user} save owns every avatar, name card, emote set,
     * home theme, home background, furniture, and furniture set.
     *
     * @return number of newly granted entries (0 if already up to date).
     */
    public static int syncUser(JSONObject user, long uid) {
        if (user == null) {
            return 0;
        }
        JSONObject troop = user.getJSONObject("troop");
        if (troop == null || troop.getJSONObject("chars") == null) {
            return 0;
        }

        Catalog cat = loadCatalog();
        JSONArray rewards = new JSONArray();

        // 1. Profile pictures (PLAYER_AVATAR)
        ensureNestedObject(user, "avatar", "avatar_icon");
        JSONObject ownedAvatars = user.getJSONObject("avatar").getJSONObject("avatar_icon");
        for (String id : cat.avatars) {
            if (!ownedAvatars.containsKey(id)) {
                rewards.add(reward("PLAYER_AVATAR", id, 1));
            }
        }

        // 2. Home themes (HOME_THEME)
        ensureNestedObject(user, "homeTheme", "themes");
        JSONObject ownedThemes = user.getJSONObject("homeTheme").getJSONObject("themes");
        for (String id : cat.homeThemes) {
            Object v = ownedThemes.get(id);
            boolean has = v instanceof JSONObject && ((JSONObject) v).getLongValue("unlock") > 0;
            if (!has) {
                rewards.add(reward("HOME_THEME", id, 1));
            }
        }

        // 3. Home backgrounds (HOME_BACKGROUND)
        ensureNestedObject(user, "background", "bgs");
        JSONObject ownedBgs = user.getJSONObject("background").getJSONObject("bgs");
        for (String id : cat.homeBackgrounds) {
            Object v = ownedBgs.get(id);
            boolean has = v instanceof JSONObject && ((JSONObject) v).getLongValue("unlock") > 0;
            if (!has) {
                rewards.add(reward("HOME_BACKGROUND", id, 1));
            }
        }

        // 4. Name cards (NAME_CARD_SKIN)
        JSONObject ncState = ensureNestedObject(user, "nameCardStyle", "skin", "state");
        for (String id : cat.nameCards) {
            Object v = ncState.get(id);
            boolean has = v instanceof JSONObject && ((JSONObject) v).getBooleanValue("unlock");
            if (!has) {
                rewards.add(reward("NAME_CARD_SKIN", id, 1));
            }
        }

        // 5. Emote sets (EMOTICON_SET)
        JSONObject emoticonNode = user.getJSONObject("emoticon");
        if (emoticonNode == null) {
            emoticonNode = new JSONObject(true);
            user.put("emoticon", emoticonNode);
        }
        JSONArray unlockTheme = emoticonNode.getJSONArray("unlockTheme");
        Set<String> ownedEmotes = new LinkedHashSet<>();
        if (unlockTheme != null) {
            for (Object o : unlockTheme) {
                if (o != null) {
                    ownedEmotes.add(String.valueOf(o));
                }
            }
        }
        for (String id : cat.emotes) {
            if (!ownedEmotes.contains(id)) {
                rewards.add(reward("EMOTICON_SET", id, 1));
            }
        }

        // 6. All furnitures & furniture sets (FURN)
        JSONObject ownedFurns = ensureNestedObject(user, "building", "furniture");
        for (Map.Entry<String, Integer> entry : cat.furnitures.entrySet()) {
            String furnId = entry.getKey();
            int need = entry.getValue();
            int have = countOf(ownedFurns, furnId);
            if (have < need) {
                rewards.add(reward("FURN", furnId, need - have));
            }
        }

        if (rewards.isEmpty()) {
            return 0;
        }
        ArknightsApplication.grantRewardList(user, uid, rewards);
        return rewards.size();
    }

    /**
     * Runs on every server launch (and after config/data reload): updates all existing
     * accounts in the database that have a save, granting any newly added cosmetics or furniture.
     */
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
            Catalog cat = loadCatalog();
            int updatedAccounts = 0;
            int totalGranted = 0;
            for (Long uid : uids) {
                if (uid == null) {
                    continue;
                }
                synchronized (ArknightsApplication.userLock(uid)) {
                    String raw = userDao.queryUserJsonByUid(uid);
                    if (raw == null || raw.isEmpty() || "{}".equals(raw.trim())) {
                        continue;
                    }
                    JSONObject user = JSONObject.parseObject(raw);
                    int granted = syncUser(user, uid);
                    boolean albumChanged = com.hypergryph.arknights.CollectionAdminController.unlockAllAlbumAndStronghold(user, uid);
                    if (granted > 0 || albumChanged) {
                        userDao.setUserData(uid, user);
                        updatedAccounts++;
                        totalGranted += granted;
                    }
                }
            }
            ArknightsApplication.LOGGER.info(
                    "[CosmeticUnlock] Startup sync complete: catalog(avatars={}, nameCards={}, emotes={}, themes={}, bgs={}, furnitures={}), updated {}/{} accounts ({} grants)",
                    cat.avatars.size(), cat.nameCards.size(), cat.emotes.size(),
                    cat.homeThemes.size(), cat.homeBackgrounds.size(), cat.furnitures.size(),
                    updatedAccounts, uids.size(), totalGranted);
        } catch (Exception e) {
            ArknightsApplication.LOGGER.warn("[CosmeticUnlock] Startup sync failed: {}", e.toString());
        }
    }

    private static JSONObject reward(String type, String id, int count) {
        JSONObject r = new JSONObject(true);
        r.put("type", type);
        r.put("id", id);
        r.put("count", count);
        return r;
    }

    private static JSONObject ensureNestedObject(JSONObject root, String... keys) {
        JSONObject cur = root;
        for (String k : keys) {
            JSONObject child = cur.getJSONObject(k);
            if (child == null) {
                child = new JSONObject(true);
                cur.put(k, child);
            }
            cur = child;
        }
        return cur;
    }

    private static int countOf(JSONObject furniture, String id) {
        Object v = furniture.get(id);
        return v instanceof JSONObject ? ((JSONObject) v).getIntValue("count")
                : v instanceof Number ? ((Number) v).intValue() : 0;
    }

    private static JSONObject readExcel(String name) throws Exception {
        Path p = Path.of(System.getProperty("user.dir"), "data", "excel", name + ".json");
        if (!Files.exists(p)) {
            return null;
        }
        return JSON.parseObject(Files.readString(p, StandardCharsets.UTF_8));
    }

    private static Collection<JSONObject> each(Object raw) {
        List<JSONObject> out = new ArrayList<>();
        Collection<?> values = raw instanceof JSONArray ? (JSONArray) raw
                : raw instanceof JSONObject ? ((JSONObject) raw).values() : List.of();
        for (Object o : values) {
            if (o instanceof JSONObject) {
                out.add((JSONObject) o);
            }
        }
        return out;
    }
}
