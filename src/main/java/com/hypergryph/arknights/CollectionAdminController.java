package com.hypergryph.arknights;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.dao.userDao;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Everything to own that isn't an operator (outfits, profile pictures, home themes, furniture sets...):
 * what exists, what this account has, and unlocking what's missing.
 *
 * <p>Unlocking uses the game's own reward code, so things end up where the game looks for them.
 */
@RestController
public class CollectionAdminController {

    /** key, reward type, label */
    private static final String[][] KINDS = {
            {"skin", "CHAR_SKIN", "Outfits"},
            {"avatar", "PLAYER_AVATAR", "Profile pictures"},
            {"theme", "HOME_THEME", "Home themes"},
            {"background", "HOME_BACKGROUND", "Home backgrounds"},
            {"namecard", "NAME_CARD_SKIN", "Name cards"},
            {"furniture", "FURN", "Furniture sets"},
            {"emote", "EMOTICON_SET", "Emote sets"},
            {"sticker", "STICKER", "Album stickers"},
            {"leaf", "MAGAZINE_LEAF", "Album pages"},
            {"stronghold", "AUTOCHESS_SKIN", "Stronghold themes"},
            {"medal", "MEDAL", "Medals"},
    };

    private static volatile long loadedFor = -1;
    private static volatile Map<String, JSONArray> catalog;

    @GetMapping(value = "/admin/ops/collection", produces = "application/json;charset=UTF-8")
    public JSONObject collection(@RequestHeader(value = "GMKey", required = false) String key,
                                 @RequestParam Long uid) throws IOException {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) {
            return refused;
        }
        JSONObject user = OperatorAdminController.loadUser(uid);
        if (OperatorAdminController.charsOf(user) == null) {
            return OperatorAdminController.fail(409, "This account has no save yet. Log in to the game once first.");
        }
        JSONObject out = new JSONObject(true);
        out.put("code", 200);
        JSONArray kinds = new JSONArray();
        for (String[] k : KINDS) {
            JSONObject kind = new JSONObject(true);
            kind.put("key", k[0]);
            kind.put("label", k[2]);
            kind.put("items", catalog().get(k[0]));
            kind.put("owned", ownedIds(user, k[0]));
            kinds.add(kind);
        }
        out.put("kinds", kinds);
        return out;
    }

    /** Body: {uid, kind, ids: [...]}. Only adds what is missing. */
    @PostMapping(value = "/admin/ops/unlock", produces = "application/json;charset=UTF-8")
    public JSONObject unlock(@RequestHeader(value = "GMKey", required = false) String key,
                             @RequestBody JSONObject body) throws IOException {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) {
            return refused;
        }
        Long uid = body.getLong("uid");
        JSONArray ids = body.getJSONArray("ids");
        String type = null;
        for (String[] k : KINDS) {
            type = k[0].equals(body.getString("kind")) ? k[1] : type;
        }
        if (uid == null || ids == null || ids.isEmpty() || type == null) {
            return OperatorAdminController.fail(400, "Pick at least one thing to unlock");
        }
        String kind = body.getString("kind");
        Map<String, JSONObject> known = new LinkedHashMap<>();
        for (Object o : catalog().get(kind)) {
            known.put(((JSONObject) o).getString("id"), (JSONObject) o);
        }
        for (Object id : ids) {
            if (!known.containsKey(String.valueOf(id))) {
                return OperatorAdminController.fail(400, "Unknown: " + id);
            }
        }
        synchronized (ArknightsApplication.userLock(uid)) {
            JSONObject user = OperatorAdminController.loadUser(uid);
            if (OperatorAdminController.charsOf(user) == null) {
                return OperatorAdminController.fail(409, "This account has no save yet. Log in to the game once first.");
            }
            String before = OperatorAdminController.toJson(user);
            JSONArray owned = ownedIds(user, kind);
            int changed = 0;
            for (Object raw : new java.util.LinkedHashSet<>(ids)) {
                String id = String.valueOf(raw);
                if (owned.contains(id)) {
                    continue;
                }
                JSONArray rewards = new JSONArray();
                if ("furniture".equals(kind)) {
                    JSONObject have = furnitureOf(user);
                    JSONObject parts = known.get(id).getJSONObject("parts");
                    for (String part : parts.keySet()) {
                        int missing = parts.getIntValue(part) - countOf(have, part);
                        if (missing > 0) {
                            rewards.add(reward(type, part, missing));
                        }
                    }
                } else {
                    rewards.add(reward(type, id, 1));
                }
                ArknightsApplication.grantRewardList(user, uid, rewards);
                changed++;
            }
            JSONArray now = ownedIds(user, kind);
            int failed = 0;
            for (Object id : new java.util.LinkedHashSet<>(ids)) {
                failed += now.contains(String.valueOf(id)) ? 0 : 1;
            }
            if (failed > 0) {
                // nothing is saved: better no change than "done" for something the game can't see
                return OperatorAdminController.fail(500, failed + " of " + ids.size() + " could not be unlocked, nothing was changed");
            }
            if (changed > 0) {
                OperatorAdminController.backup(uid, before, "unlock", changed);
                userDao.setUserData(uid, user);
                ArknightsApplication.LOGGER.info("[collection] uid {} unlocked {} x {}", uid, changed, kind);
            }
            JSONObject out = new JSONObject(true);
            out.put("code", 200);
            out.put("changed", changed);
            out.put("owned", now);
            out.put("live", com.hypergryph.arknights.core.function.LivePush.online(uid));
            out.put("backups", OperatorAdminController.listBackups(uid));
            return out;
        }
    }

    private static JSONObject reward(String type, String id, int count) {
        JSONObject r = new JSONObject(true);
        r.put("type", type);
        r.put("id", id);
        r.put("count", count);
        return r;
    }

    /**
     * Auto-unlock all Album Stickers (STICKER), Album Pages (MAGAZINE_LEAF),
     * and Stronghold Themes (AUTOCHESS_SKIN) for an account.
     */
    public static boolean unlockAllAlbumAndStronghold(JSONObject user, Long uid) {
        if (user == null) {
            return false;
        }
        String[][] autoKinds = {
                {"sticker", "STICKER"},
                {"leaf", "MAGAZINE_LEAF"},
                {"stronghold", "AUTOCHESS_SKIN"},
        };
        boolean changed = false;
        try {
            Map<String, JSONArray> cat = catalog();
            for (String[] k : autoKinds) {
                JSONArray items = cat.get(k[0]);
                if (items == null || items.isEmpty()) {
                    continue;
                }
                JSONArray owned = ownedIds(user, k[0]);
                java.util.Set<String> have = new java.util.HashSet<>();
                for (int i = 0; i < owned.size(); i++) {
                    have.add(owned.getString(i));
                }
                JSONArray missing = new JSONArray();
                for (int i = 0; i < items.size(); i++) {
                    JSONObject it = items.getJSONObject(i);
                    String id = it == null ? null : it.getString("id");
                    if (id != null && !have.contains(id)) {
                        missing.add(reward(k[1], id, 1));
                    }
                }
                if (!missing.isEmpty()) {
                    ArknightsApplication.grantRewardList(user, uid == null ? 0L : uid, missing);
                    changed = true;
                }
            }
        } catch (Exception e) {
            ArknightsApplication.LOGGER.warn("[collection] auto-unlock album/stronghold failed: {}", e.toString());
        }
        return changed;
    }

    // ───────────────────────── what an account has ─────────────────────────

    private static JSONArray ownedIds(JSONObject user, String kind) throws IOException {
        JSONArray out = new JSONArray();
        if ("furniture".equals(kind)) {
            JSONObject have = furnitureOf(user);
            for (Object o : catalog().get(kind)) {
                JSONObject parts = ((JSONObject) o).getJSONObject("parts");
                boolean all = true;
                for (String part : parts.keySet()) {
                    all &= countOf(have, part) >= parts.getIntValue(part);
                }
                if (all) {
                    out.add(((JSONObject) o).getString("id"));
                }
            }
            return out;
        }
        if ("emote".equals(kind)) {
            JSONArray list = at(user, "emoticon").getJSONArray("unlockTheme");
            return list == null ? out : list;
        }
        JSONObject node = switch (kind) {
            case "skin" -> at(user, "skin", "characterSkins");
            case "avatar" -> at(user, "avatar", "avatar_icon");
            case "theme" -> at(user, "homeTheme", "themes");
            case "background" -> at(user, "background", "bgs");
            case "namecard" -> at(user, "nameCardStyle", "skin", "state");
            case "sticker" -> at(user, "gallery", "stickerMap");
            case "leaf" -> at(user, "gallery", "leafMap");
            case "stronghold" -> at(user, "autochessPerm", "skins");
            case "medal" -> at(user, "medal", "medals");
            default -> new JSONObject();
        };
        for (String id : node.keySet()) {
            Object v = node.get(id);
            boolean has = switch (kind) {
                // these list locked ones too, with their progress
                case "theme", "background" -> v instanceof JSONObject && ((JSONObject) v).getLongValue("unlock") > 0;
                case "namecard" -> v instanceof JSONObject && ((JSONObject) v).getBooleanValue("unlock");
                case "medal" -> v instanceof JSONObject && ((JSONObject) v).getLongValue("fts") > 0;
                case "skin" -> node.getIntValue(id) > 0;
                default -> true;
            };
            if (has) {
                out.add(id);
            }
        }
        return out;
    }

    private static JSONObject at(JSONObject node, String... path) {
        for (String p : path) {
            node = node == null ? null : node.getJSONObject(p);
        }
        return node == null ? new JSONObject() : node;
    }

    private static JSONObject furnitureOf(JSONObject user) {
        return at(user, "building", "furniture");
    }

    private static int countOf(JSONObject furniture, String id) {
        Object v = furniture.get(id);
        return v instanceof JSONObject ? ((JSONObject) v).getIntValue("count") : v instanceof Number ? ((Number) v).intValue() : 0;
    }

    // ───────────────────────── what exists ─────────────────────────

    static java.util.Set<String> pictures() throws IOException {
        java.util.Set<String> names = new java.util.LinkedHashSet<>();
        for (JSONArray items : catalog().values()) {
            for (Object o : items) {
                String pic = ((JSONObject) o).getString("pic");
                if (pic != null) {
                    names.add("avatar/" + pic);
                }
            }
        }
        return names;
    }

    private static synchronized Map<String, JSONArray> catalog() throws IOException {
        if (catalog != null && loadedFor == ArknightsApplication.lastReloadTs) {
            return catalog;
        }
        Map<String, JSONArray> all = new LinkedHashMap<>();
        JSONObject meta = table("display_meta_table");
        JSONObject home = meta.getJSONObject("homeBackgroundData");

        JSONArray skins = new JSONArray();
        for (String id : ArknightsApplication.skinTable.keySet()) {
            JSONObject s = ArknightsApplication.skinTable.getJSONObject(id);
            if (!id.contains("@") || s == null
                    || !com.hypergryph.arknights.core.function.EnCatalog.allowSkin(id)
                    || !com.hypergryph.arknights.core.function.EnCatalog.allowChar(s.getString("charId"))) {
                continue;
            }
            JSONObject show = s.getJSONObject("displaySkin");
            JSONObject who = ArknightsApplication.characterJson.getJSONObject(s.getString("charId"));
            JSONObject e = entry(id, show.getString("skinName"), show.getString("obtainApproach"), show.getLongValue("getTime"), false);
            e.put("pic", s.getString("avatarId"));
            e.put("who", who == null ? "" : who.getString("appellation"));
            e.put("whoCn", who == null ? "" : who.getString("name"));
            e.put("series", show.getString("skinGroupName"));
            skins.add(e);
        }
        all.put("skin", skins);

        JSONArray avatars = new JSONArray();
        for (JSONObject a : each(meta.getJSONObject("playerAvatarData").get("avatarList"))) {
            if (!"ASSISTANT".equals(a.getString("avatarType"))) {
                JSONObject e = entry(a.getString("avatarId"), a.getString("avatarItemName"), a.getString("avatarDesc"),
                        a.getLongValue("avatarStartTs"), a.getBooleanValue("avatarLimit"));
                e.put("pic", a.getString("avatarId"));
                avatars.add(e);
            }
        }
        all.put("avatar", avatars);

        JSONArray themes = new JSONArray();
        for (JSONObject t : each(home.get("themeList"))) {
            themes.add(entry(t.getString("id"), t.getString("tmName"), approach(t), t.getLongValue("startTime"),
                    has(home, "themeLimitData", t.getString("id"))));
        }
        all.put("theme", themes);

        JSONArray backgrounds = new JSONArray();
        for (JSONObject b : each(home.get("homeBgDataList"))) {
            backgrounds.add(entry(b.getString("bgId"), b.getString("bgName"), approach(b), b.getLongValue("bgStartTime"),
                    has(home, "backgroundLimitData", b.getString("bgId"))));
        }
        all.put("background", backgrounds);

        JSONArray cards = new JSONArray();
        for (JSONObject c : each(meta.getJSONObject("nameCardV2Data").get("skinData"))) {
            cards.add(entry(c.getString("id"), c.getString("name"), c.getString("skinApproach"),
                    c.getLongValue("skinStartTime"), c.getBooleanValue("isTimeLimit")));
        }
        all.put("namecard", cards);

        JSONObject custom = table("building_data").getJSONObject("customData");
        JSONObject furnitures = custom.getJSONObject("furnitures");
        Map<String, JSONObject> parts = new LinkedHashMap<>();
        for (String id : furnitures.keySet()) {
            JSONObject f = furnitures.getJSONObject(id);
            parts.computeIfAbsent(String.valueOf(f.getString("themeId")), k -> new JSONObject(true))
                    .put(id, Math.max(1, f.getIntValue("quantity")));
        }
        JSONArray sets = new JSONArray();
        for (JSONObject t : each(custom.get("themes"))) {
            JSONObject need = parts.get(t.getString("id"));
            if (need != null) {
                JSONObject e = entry(t.getString("id"), t.getString("name"), t.getString("desc"), t.getLongValue("sortId"), false);
                e.put("parts", need);
                e.put("pic", need.keySet().iterator().next());
                sets.add(e);
            }
        }
        all.put("furniture", sets);

        JSONArray emotes = new JSONArray();
        for (JSONObject x : each(meta.getJSONObject("emoticonData").get("emoticonThemeTypeDict"))) {
            String id = x.getString("itemId");
            JSONObject item = ArknightsApplication.itemTable == null ? null : ArknightsApplication.itemTable.getJSONObject(id);
            emotes.add(entry(id, item == null ? id : item.getString("name"), item == null ? "" : item.getString("obtainApproach"),
                    x.getLongValue("sortId"), false));
        }
        all.put("emote", emotes);

        JSONArray stickers = new JSONArray();
        for (JSONObject s : each(meta.getJSONObject("stickerData").get("stickerMap"))) {
            stickers.add(entry(s.getString("id"), s.getString("name"), s.getString("approach"), s.getLongValue("sortId"), false));
        }
        all.put("sticker", stickers);

        JSONArray leaves = new JSONArray();
        for (JSONObject l : each(meta.getJSONObject("magazineLeafData").get("leafMap"))) {
            leaves.add(entry(l.getString("leafId"), l.getString("name"), l.getString("approach"), l.getLongValue("startTime"), false));
        }
        all.put("leaf", leaves);

        JSONArray strongholds = new JSONArray();
        JSONObject chess = table("activity_table").getJSONObject("autoChessData");
        for (JSONObject s : each(chess == null ? null : chess.get("skinDataDict"))) {
            strongholds.add(entry(s.getString("id"), s.getString("name"), s.getString("skinApproach"),
                    s.getLongValue("skinStartTime"), s.getBooleanValue("isTimeLimit")));
        }
        all.put("stronghold", strongholds);

        JSONArray medals = new JSONArray();
        for (JSONObject m : each(table("medal_table").get("medalList"))) {
            JSONObject e = entry(m.getString("medalId"), m.getString("medalName"), m.getString("getMethod"),
                    m.getLongValue("displayTime"), false);
            e.put("series", m.getString("medalType"));
            medals.add(e);
        }
        all.put("medal", medals);

        catalog = all;
        loadedFor = ArknightsApplication.lastReloadTs;
        return all;
    }

    private static JSONObject entry(String id, String name, String how, long time, boolean limited) {
        JSONObject e = new JSONObject(true);
        e.put("id", id);
        e.put("name", name);
        e.put("how", how == null ? "" : how);
        e.put("time", Math.max(0, time));
        if (limited) {
            e.put("limited", true);
        }
        return e;
    }

    private static String approach(JSONObject o) {
        JSONArray steps = o.getJSONArray("unlockDesList");
        return steps == null || steps.isEmpty() ? o.getString("obtainApproach") : String.join(" / ", steps.toJavaList(String.class));
    }

    private static boolean has(JSONObject parent, String key, String id) {
        JSONObject o = parent.getJSONObject(key);
        return o != null && o.containsKey(id);
    }

    /** the tables store lists either as an array or as {id: entry} */
    private static Collection<JSONObject> each(Object raw) {
        java.util.List<JSONObject> out = new java.util.ArrayList<>();
        Collection<?> values = raw instanceof JSONArray ? (JSONArray) raw
                : raw instanceof JSONObject ? ((JSONObject) raw).values() : java.util.List.of();
        for (Object o : values) {
            if (o instanceof JSONObject) {
                out.add((JSONObject) o);
            }
        }
        return out;
    }

    private static JSONObject table(String name) throws IOException {
        return JSON.parseObject(Files.readString(
                Path.of(System.getProperty("user.dir"), "data", "excel", name + ".json"), StandardCharsets.UTF_8));
    }
}
