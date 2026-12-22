package com.hypergryph.arknights.auth;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.alibaba.fastjson.serializer.SerializerFeature;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.dao.userDao;
import com.hypergryph.arknights.core.pojo.Account;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Combines two accounts of one player into one.
 *
 * <p>The best of both is kept: every operator gets the better of each value, items get the higher amount (never the
 * sum), and stages, stories, medals, skins and furniture come from both. Things that can't be mixed (the base, squads,
 * running missions and shops) come from the account that stays. Everything is backed up first and can be undone.
 */
public final class AccountMerge {
    /** both sides count: numbers become the higher one, missing entries are added */
    private static final String[] BEST_OF_BOTH = {"inventory", "skin", "dungeon", "storyreview", "medal", "dexNav", "avatar",
            "background", "homeTheme", "gallery", "collectionReward", "charm", "car", "npcAudio", "deepSea", "siracusaMap",
            "performanceStory", "arkodc", "mainline", "equipment", "trainingGround", "aprilFool", "retro", "emoticon",
            "gacha", "exgachadata",
            "_storyAtlasClaimed", "_medalMeta"};
    /** only added when the staying account has nothing under that name */
    private static final String[] ONLY_MISSING = {"activity", "templateTrap", "_crisisV2Snapshots"};
    private static final String[] BEST_STATUS = {"gold", "diamondShard", "androidDiamond", "iosDiamond", "lggShard", "hggShard", "classicShard",
            "practiceTicket", "recruitLicense", "instantFinishTicket", "gachaTicket", "tenGachaTicket", "classicGachaTicket",
            "classicTenGachaTicket", "socialPoint", "friendNumLimit", "progress", "monthlySubscriptionEndTime", "tipMonthlyCardExpireTs"};

    private AccountMerge() {
    }

    // ───────────── the rules, without any database ─────────────

    /** The save of the combined account. Neither input is changed. */
    public static JSONObject combine(JSONObject keep, JSONObject other) {
        JSONObject out = parse(keep.toJSONString());
        JSONObject add = parse(other.toJSONString());
        for (String part : BEST_OF_BOTH) {
            if (add.get(part) != null) {
                out.put(part, out.get(part) == null ? add.get(part) : best(part, out.get(part), add.get(part)));
            }
        }
        for (String part : ONLY_MISSING) {
            addMissing(out, add, part);
        }
        for (String part : new String[]{"rlv2.outer", "campaignsV2.instances", "building.furniture", "building.music.state",
                "nameCardStyle.skin.state", "troop.charGroup", "troop.addon", "troop.charMission", "troop.spOperator"}) {
            int dot = part.lastIndexOf('.');
            JSONObject a = at(out, part.substring(0, dot));
            JSONObject b = at(add, part.substring(0, dot));
            String leaf = part.substring(dot + 1);
            if (a != null && b != null && b.get(leaf) != null) {
                a.put(leaf, a.get(leaf) == null ? b.get(leaf) : best(leaf, a.get(leaf), b.get(leaf)));
            }
        }
        for (String part : new String[]{"shop", "tshop"}) {
            if (out.get(part) != null && add.get(part) != null) {
                purchases(out.getJSONObject(part), add.getJSONObject(part));
            }
        }
        consumables(out, add);
        status(out.getJSONObject("status"), add.getJSONObject("status"));
        operators(out, add);
        return out;
    }

    /** What either account has bought counts as bought. A shop that has moved on to another week or month keeps its own list. */
    private static void purchases(JSONObject a, JSONObject b) {
        for (String period : new String[]{"curShopId", "curGroupId"}) {
            if (a.get(period) != null && b.get(period) != null && !a.get(period).equals(b.get(period))) {
                return;
            }
        }
        for (String k : b.keySet()) {
            Object x = a.get(k);
            Object y = b.get(k);
            if (x == null) {
                a.put(k, y);
            } else if (x instanceof JSONObject && y instanceof JSONObject) {
                purchases((JSONObject) x, (JSONObject) y);
            } else {
                a.put(k, best(k, x, y));
            }
        }
    }

    /** Items with an expiry date come in batches: for each kind the account with more of them counts. */
    private static void consumables(JSONObject out, JSONObject add) {
        JSONObject a = out.getJSONObject("consumable");
        JSONObject b = add.getJSONObject("consumable");
        for (String k : a == null || b == null ? new HashSet<String>() : b.keySet()) {
            if (pieces(b.getJSONObject(k)) > pieces(a.getJSONObject(k))) {
                a.put(k, b.get(k));
            }
        }
    }

    private static long pieces(JSONObject batches) {
        return batches == null ? 0 : batches.values().stream().filter(v -> v instanceof JSONObject).mapToLong(v -> ((JSONObject) v).getLongValue("count")).sum();
    }

    private static void status(JSONObject a, JSONObject b) {
        if (a == null || b == null) {
            return;
        }
        int la = a.getIntValue("level");
        int lb = b.getIntValue("level");
        if (lb > la || (lb == la && b.getIntValue("exp") > a.getIntValue("exp"))) {
            for (String k : new String[]{"level", "exp", "maxAp"}) {
                a.put(k, b.get(k));
            }
        }
        for (String k : BEST_STATUS) {
            if (b.get(k) instanceof Number) {
                a.put(k, a.get(k) == null ? b.get(k) : best(k, a.get(k), b.get(k)));
            }
        }
        if (b.get("flags") != null) {
            a.put("flags", a.get("flags") == null ? b.get("flags") : best("flags", a.get("flags"), b.get("flags")));
        }
        String sa = a.getString("mainStageProgress");
        String sb = b.getString("mainStageProgress");
        // null means the main story is finished as far as it goes, so it only comes from a save that has one
        if (sa != null && sb != null && sb.compareTo(sa) > 0) {
            a.put("mainStageProgress", sb);
        }
        if (b.getLongValue("registerTs") > 0 && b.getLongValue("registerTs") < a.getLongValue("registerTs")) {
            a.put("registerTs", b.get("registerTs"));
        }
    }

    private static void operators(JSONObject out, JSONObject add) {
        JSONObject troop = out.getJSONObject("troop");
        JSONObject from = add.getJSONObject("troop");
        if (troop == null || from == null || from.getJSONObject("chars") == null) {
            return;
        }
        JSONObject chars = troop.getJSONObject("chars");
        Map<String, JSONObject> mine = new LinkedHashMap<>();
        int next = troop.getIntValue("curCharInstId");
        for (String k : chars.keySet()) {
            mine.put(chars.getJSONObject(k).getString("charId"), chars.getJSONObject(k));
            next = Math.max(next, Integer.parseInt(k) + 1);
        }
        JSONObject base = at(out, "building.chars");
        JSONObject otherBase = at(add, "building.chars");
        for (String k : from.getJSONObject("chars").keySet()) {
            JSONObject theirs = from.getJSONObject("chars").getJSONObject(k);
            JSONObject have = mine.get(theirs.getString("charId"));
            if (have != null) {
                bestOperator(have, theirs);
                continue;
            }
            String id = String.valueOf(next++);
            theirs.put("instId", Integer.parseInt(id));
            chars.put(id, theirs);
            JSONObject room = otherBase == null ? null : otherBase.getJSONObject(k);
            if (base != null && room != null) {
                room.put("roomSlotId", "");
                room.put("index", -1);
                room.put("privateRooms", new JSONArray());
                base.put(id, room);
            }
        }
        troop.put("curCharInstId", next);
    }

    private static void bestOperator(JSONObject a, JSONObject b) {
        long ra = rank(a);
        long rb = rank(b);
        if (rb > ra) {
            for (String k : new String[]{"evolvePhase", "level", "exp"}) {
                a.put(k, b.get(k));
            }
        }
        for (String k : new String[]{"mainSkillLvl", "potentialRank", "favorPoint", "starMark"}) {
            if (b.getIntValue(k) > a.getIntValue(k)) {
                a.put(k, b.get(k));
            }
        }
        if (b.getLongValue("gainTime") > 0 && b.getLongValue("gainTime") < a.getLongValue("gainTime")) {
            a.put("gainTime", b.get("gainTime"));
        }
        skills(a.getJSONArray("skills"), b.getJSONArray("skills"));
        modules(a, b);
        JSONObject ta = a.getJSONObject("tmpl");
        JSONObject tb = b.getJSONObject("tmpl");
        if (tb != null) {
            if (ta == null) {
                a.put("tmpl", tb);
                a.put("currentTmpl", b.get("currentTmpl"));
            } else {
                for (String k : tb.keySet()) {
                    if (ta.getJSONObject(k) == null) {
                        ta.put(k, tb.get(k));
                    } else {
                        skills(ta.getJSONObject(k).getJSONArray("skills"), tb.getJSONObject(k).getJSONArray("skills"));
                        modules(ta.getJSONObject(k), tb.getJSONObject(k));
                    }
                }
            }
        }
    }

    private static long rank(JSONObject ch) {
        return ch.getLongValue("evolvePhase") * 1_000_000_000_000L + ch.getLongValue("level") * 1_000_000_000L + ch.getLongValue("exp");
    }

    private static void skills(JSONArray a, JSONArray b) {
        for (int i = 0; a != null && b != null && i < a.size(); i++) {
            JSONObject x = a.getJSONObject(i);
            for (int j = 0; j < b.size(); j++) {
                JSONObject y = b.getJSONObject(j);
                if (x.getString("skillId").equals(y.getString("skillId"))) {
                    x.put("unlock", Math.max(x.getIntValue("unlock"), y.getIntValue("unlock")));
                    x.put("specializeLevel", Math.max(x.getIntValue("specializeLevel"), y.getIntValue("specializeLevel")));
                }
            }
        }
    }

    private static void modules(JSONObject a, JSONObject b) {
        if (b.getJSONObject("equip") != null) {
            a.put("equip", a.getJSONObject("equip") == null ? b.get("equip") : best("equip", a.get("equip"), b.get("equip")));
            if (a.get("currentEquip") == null) {
                a.put("currentEquip", b.get("currentEquip"));
            }
        }
    }

    /** The better of two values: higher numbers, every entry of both, and the staying account's text. */
    private static Object best(String name, Object a, Object b) {
        if (a == null) {
            return b;
        }
        if (a instanceof JSONObject && b instanceof JSONObject) {
            JSONObject x = (JSONObject) a;
            JSONObject y = (JSONObject) b;
            for (String k : y.keySet()) {
                x.put(k, x.containsKey(k) ? best(k, x.get(k), y.get(k)) : y.get(k));
            }
            return x;
        }
        if (a instanceof JSONArray && b instanceof JSONArray) {
            JSONArray x = (JSONArray) a;
            JSONArray y = (JSONArray) b;
            if (x.isEmpty()) {
                return y;
            }
            boolean texts = x.stream().allMatch(o -> o instanceof String) && y.stream().allMatch(o -> o instanceof String);
            if (named(x) && named(y)) {
                for (Object o : y) {
                    String id = ((JSONObject) o).getString("id");
                    Object mine = x.stream().filter(m -> id.equals(((JSONObject) m).getString("id"))).findFirst().orElse(null);
                    if (mine == null) {
                        x.add(o);
                    } else {
                        best(name, mine, o);
                    }
                }
            } else if (texts) {
                for (Object o : y) {
                    if (!x.contains(o)) {
                        x.add(o);
                    }
                }
            } else if (x.size() == y.size()) {
                for (int i = 0; i < x.size(); i++) {
                    x.set(i, best(name, x.get(i), y.get(i)));
                }
            }
            return x;
        }
        if (a instanceof Number && b instanceof Number) {
            boolean smaller = ((Number) b).doubleValue() < ((Number) a).doubleValue();
            return smaller == ("locked".equals(name) || "hide".equals(name) || "openFlag".equals(name)) && !a.equals(b) ? b : a;
        }
        if (a instanceof Boolean && b instanceof Boolean) {
            return (Boolean) a || (Boolean) b;
        }
        return a;
    }

    private static boolean named(JSONArray l) {
        return l.stream().allMatch(o -> o instanceof JSONObject && ((JSONObject) o).get("id") instanceof String);
    }

    private static void addMissing(JSONObject out, JSONObject add, String part) {
        JSONObject a = out.getJSONObject(part);
        JSONObject b = add.getJSONObject(part);
        if (b == null) {
            return;
        }
        if (a == null) {
            out.put(part, b);
            return;
        }
        for (String k : b.keySet()) {
            if (!a.containsKey(k)) {
                a.put(k, b.get(k));
            } else if ("activity".equals(part) && a.get(k) instanceof JSONObject && b.get(k) instanceof JSONObject) {
                for (String act : b.getJSONObject(k).keySet()) {
                    a.getJSONObject(k).putIfAbsent(act, b.getJSONObject(k).get(act));
                }
            }
        }
    }

    private static JSONObject at(JSONObject o, String path) {
        for (String p : path.split("\\.")) {
            o = o == null ? null : o.getJSONObject(p);
        }
        return o;
    }

    private static JSONObject parse(String json) {
        return JSONObject.parseObject(json);
    }

    // ───────────── what the player gets to see first ─────────────

    private static JSONObject numbers(JSONObject user) {
        JSONObject n = new JSONObject(true);
        JSONObject status = user.getJSONObject("status");
        n.put("name", status == null ? "" : status.getString("nickName"));
        n.put("level", status == null ? 0 : status.getIntValue("level"));
        n.put("operators", at(user, "troop.chars") == null ? 0 : at(user, "troop.chars").size());
        n.put("skins", at(user, "skin.characterSkins") == null ? 0 : at(user, "skin.characterSkins").size());
        int cleared = 0;
        JSONObject stages = at(user, "dungeon.stages");
        for (String s : stages == null ? new HashSet<String>() : stages.keySet()) {
            cleared += stages.getJSONObject(s) != null && stages.getJSONObject(s).getIntValue("state") >= 2 ? 1 : 0;
        }
        n.put("stagesCleared", cleared);
        n.put("lmd", status == null ? 0 : status.getLongValue("gold"));
        n.put("orundum", status == null ? 0 : status.getLongValue("diamondShard"));
        n.put("originium", status == null ? 0 : status.getLongValue("androidDiamond"));
        JSONObject inv = user.getJSONObject("inventory");
        n.put("itemKinds", inv == null ? 0 : inv.values().stream().filter(v -> v instanceof Number && ((Number) v).longValue() > 0).count());
        return n;
    }

    public static JSONObject preview(long keep, long other) {
        JSONObject a = load(keep);
        JSONObject b = load(other);
        JSONObject out = new JSONObject(true);
        out.put("keep", numbers(a).fluentPut("uid", keep).fluentPut("names", names(keep)));
        out.put("other", numbers(b).fluentPut("uid", other).fluentPut("names", names(other)));
        JSONObject c = combine(a, b);
        out.put("combined", numbers(c));
        Set<String> had = new HashSet<>();
        at(a, "troop.chars").values().forEach(v -> had.add(((JSONObject) v).getString("charId")));
        JSONArray added = new JSONArray();
        at(b, "troop.chars").values().forEach(v -> {
            if (!had.contains(((JSONObject) v).getString("charId"))) {
                added.add(((JSONObject) v).getString("charId"));
            }
        });
        out.put("newOperators", added);
        return out;
    }

    private static JSONArray names(long uid) {
        JSONArray l = new JSONArray();
        AccountLogin.namesOf(uid).forEach(n -> l.add(n.name));
        return l;
    }

    private static JSONObject load(long uid) {
        JSONObject user = parse(userDao.queryUserJsonByUid(uid));
        if (user == null || at(user, "troop.chars") == null) {
            throw new IllegalArgumentException("account " + uid + " has no save yet: open the game with it once, or remove it");
        }
        return user;
    }

    // ───────────── doing it, and undoing it ─────────────

    private static void prepare() {
        ArknightsApplication.jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS account_merge ("
                + " id BIGINT NOT NULL AUTO_INCREMENT, keep_uid BIGINT NOT NULL, other_uid BIGINT NOT NULL,"
                + " made_at BIGINT NOT NULL, undone_at BIGINT NULL, backup JSON NOT NULL, replaced JSON NULL,"
                + " PRIMARY KEY (id)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
    }

    private static <T> T together(long a, long b, java.util.function.Supplier<T> work) {
        prepare();
        synchronized (ArknightsApplication.userLock(Math.min(a, b))) {
            synchronized (ArknightsApplication.userLock(Math.max(a, b))) {
                return new TransactionTemplate(new DataSourceTransactionManager(ArknightsApplication.jdbcTemplate.getDataSource()))
                        .execute(t -> work.get());
            }
        }
    }

    private static String json(Object o) {
        return JSON.toJSONString(o, SerializerFeature.WriteMapNullValue, SerializerFeature.DisableCircularReferenceDetect);
    }

    private static List<Long> ids(String sql, Object... args) {
        return ArknightsApplication.jdbcTemplate.queryForList(sql, Long.class, args);
    }

    /** Combines {@code other} into {@code keep}; returns the number to undo it with. */
    public static long merge(long keep, long other) {
        if (keep == other) {
            throw new IllegalArgumentException("these are the same account");
        }
        long id = together(keep, other, () -> {
            Account a = userDao.queryAccountByUid(keep).get(0);
            Account b = userDao.queryAccountByUid(other).get(0);
            JSONObject merged = combine(load(keep), load(other));

            JSONObject backup = new JSONObject(true);
            backup.put("user", parse(a.getUser()));
            backup.put("friend", JSON.parse(a.getFriend()));
            backup.put("otherNames", names(other));
            JSONObject friends = new JSONObject(true);
            for (Map<String, Object> row : ArknightsApplication.jdbcTemplate.queryForList(
                    "SELECT uid, friend FROM account WHERE uid NOT IN (?, ?) AND friend LIKE ?", keep, other, "%" + other + "%")) {
                friends.put(String.valueOf(row.get("uid")), JSON.parse(String.valueOf(row.get("friend"))));
            }
            backup.put("friends", friends);

            userDao.setUserData(keep, merged);
            userDao.setFriendData(keep, friendsOfBoth(a.getFriend(), b.getFriend(), keep, other));
            for (String uid : friends.keySet()) {
                userDao.setFriendData(Long.valueOf(uid), renamed(parse(friends.getJSONObject(uid).toJSONString()), other, keep));
            }
            // letters with gifts that were not taken yet, and the headhunting history
            Set<String> known = new HashSet<>(ArknightsApplication.jdbcTemplate.queryForList(
                    "SELECT def_id FROM mail_instance WHERE uid = ? AND def_id IS NOT NULL", String.class, keep));
            Long next = ArknightsApplication.jdbcTemplate.queryForObject("SELECT COALESCE(MAX(mail_id), 0) FROM mail_instance WHERE uid = ?", Long.class, keep);
            long before = max("mail_instance");
            for (Map<String, Object> m : ArknightsApplication.jdbcTemplate.queryForList(
                    "SELECT id, def_id FROM mail_instance WHERE uid = ? AND mail_id IS NOT NULL AND state = 0 AND removed = 0", other)) {
                if (m.get("def_id") == null || known.add(String.valueOf(m.get("def_id")))) {
                    ArknightsApplication.jdbcTemplate.update("INSERT INTO mail_instance (uid, mail_id, def_id, `from`, subject, content, create_at,"
                            + " expire_at, state, has_item, type, platform, style, items, removed) SELECT ?, ?, def_id, `from`, subject, content,"
                            + " create_at, expire_at, state, has_item, type, platform, style, items, removed FROM mail_instance WHERE id = ?",
                            keep, ++next, m.get("id"));
                }
            }
            backup.put("mails", ids("SELECT id FROM mail_instance WHERE uid = ? AND id > ?", keep, before));
            com.hypergryph.arknights.core.dao.gachaLogDao.ensureSchema();
            long logs = max("gacha_log");
            ArknightsApplication.jdbcTemplate.update("INSERT INTO gacha_log (uid, pool_id, pool_name, category, char_id, char_name, rarity, is_new, gacha_ts, pos)"
                    + " SELECT ?, pool_id, pool_name, category, char_id, char_name, rarity, is_new, gacha_ts, pos FROM gacha_log WHERE uid = ?", keep, other);
            backup.put("gacha", ids("SELECT id FROM gacha_log WHERE uid = ? AND id > ?", keep, logs));

            ArknightsApplication.jdbcTemplate.update("UPDATE account_login SET uid = ? WHERE uid = ?", keep, other);
            ArknightsApplication.jdbcTemplate.update("INSERT INTO account_merge (keep_uid, other_uid, made_at, backup) VALUES (?, ?, ?, ?)",
                    keep, other, System.currentTimeMillis() / 1000, json(backup));
            return max("account_merge");
        });
        AccountLogin.signOut(keep);
        AccountLogin.signOut(other);
        ArknightsApplication.LOGGER.info("[accounts] uid={} was combined into uid={} (undo number {})", other, keep, id);
        return id;
    }

    private static long max(String table) {
        return ArknightsApplication.jdbcTemplate.queryForObject("SELECT COALESCE(MAX(id), 0) FROM " + table, Long.class);
    }

    /** Puts both accounts back to how they were. What was played since is kept aside in the same row. */
    public static void undo(long id) {
        prepare();
        List<Map<String, Object>> rows = ArknightsApplication.jdbcTemplate.queryForList(
                "SELECT keep_uid, other_uid, undone_at, backup FROM account_merge WHERE id = ?", id);
        if (rows.isEmpty() || rows.get(0).get("undone_at") != null) {
            throw new IllegalArgumentException("nothing to undo");
        }
        long keep = ((Number) rows.get(0).get("keep_uid")).longValue();
        long other = ((Number) rows.get(0).get("other_uid")).longValue();
        if (!ids("SELECT id FROM account_merge WHERE id > ? AND undone_at IS NULL AND (keep_uid IN (?, ?) OR other_uid IN (?, ?))",
                id, keep, other, keep, other).isEmpty()) {
            throw new IllegalArgumentException("undo the newer combination of these accounts first");
        }
        JSONObject backup = parse(String.valueOf(rows.get(0).get("backup")));
        together(keep, other, () -> {
            ArknightsApplication.jdbcTemplate.update("UPDATE account_merge SET undone_at = ?, replaced = (SELECT user FROM account WHERE uid = ?) WHERE id = ?",
                    System.currentTimeMillis() / 1000, keep, id);
            userDao.setUserData(keep, backup.getJSONObject("user"));
            userDao.setFriendData(keep, backup.getJSONObject("friend"));
            for (String uid : backup.getJSONObject("friends").keySet()) {
                userDao.setFriendData(Long.valueOf(uid), backup.getJSONObject("friends").getJSONObject(uid));
            }
            for (String table : Arrays.asList("mails", "gacha")) {
                for (Object row : backup.getJSONArray(table)) {
                    ArknightsApplication.jdbcTemplate.update("DELETE FROM " + ("mails".equals(table) ? "mail_instance" : "gacha_log")
                            + " WHERE id = ? AND uid = ?", row, keep);
                }
            }
            for (Object name : backup.getJSONArray("otherNames")) {
                ArknightsApplication.jdbcTemplate.update("UPDATE account_login SET uid = ? WHERE name = ? AND uid = ?", other, name, keep);
            }
            return null;
        });
        AccountLogin.signOut(keep);
        AccountLogin.signOut(other);
        ArknightsApplication.LOGGER.info("[accounts] combination {} undone: uid={} and uid={} are apart again", id, keep, other);
    }

    /** Accounts that are part of another one now, so lists can leave them out. */
    public static Set<Long> combinedAway() {
        prepare();
        return new HashSet<>(ids("SELECT other_uid FROM account_merge WHERE undone_at IS NULL"));
    }

    public static List<Map<String, Object>> history() {
        prepare();
        return ArknightsApplication.jdbcTemplate.queryForList(
                "SELECT id, keep_uid AS keepUid, other_uid AS otherUid, made_at AS madeAt, undone_at AS undoneAt FROM account_merge ORDER BY id DESC LIMIT 50");
    }

    private static JSONObject friendsOfBoth(String a, String b, long keep, long other) {
        JSONObject x = parse(a);
        JSONObject y = parse(b);
        for (String k : y.keySet()) {
            if (x.get(k) instanceof JSONArray && y.get(k) instanceof JSONArray) {
                x.getJSONArray(k).addAll(y.getJSONArray(k));
            } else {
                x.putIfAbsent(k, y.get(k));
            }
        }
        x = renamed(x, other, keep);
        for (String k : x.keySet()) {
            if (x.get(k) instanceof JSONArray) {
                x.getJSONArray(k).removeIf(o -> uidOf(o) == keep);
            }
        }
        return x;
    }

    private static long uidOf(Object o) {
        Object u = o instanceof JSONObject ? ((JSONObject) o).get("uid") : o;
        try {
            return Long.parseLong(String.valueOf(u));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** The same friend lists with one uid replaced, and nobody twice. */
    private static JSONObject renamed(JSONObject friends, long from, long to) {
        for (String k : friends.keySet()) {
            if (!(friends.get(k) instanceof JSONArray)) {
                continue;
            }
            JSONArray out = new JSONArray();
            Set<Long> seen = new HashSet<>();
            for (Object o : friends.getJSONArray(k)) {
                if (uidOf(o) == from) {
                    if (o instanceof JSONObject) {
                        ((JSONObject) o).put("uid", ((JSONObject) o).get("uid") instanceof String ? String.valueOf(to) : (Object) to);
                    } else {
                        o = o instanceof String ? String.valueOf(to) : (Object) to;
                    }
                }
                if (uidOf(o) < 0 || seen.add(uidOf(o))) {
                    out.add(o);
                }
            }
            friends.put(k, out);
        }
        return friends;
    }
}
