package com.hypergryph.arknights;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.dao.userDao;
import com.hypergryph.arknights.core.function.LivePush;
import com.hypergryph.arknights.core.work.processArray;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.Set;

/** The item list of the operator manager page: every item with its picture, how many an account has, and adding more. */
@RestController
public class ItemAdminController {

    private static final int MOST_AT_ONCE = 99_999_999;
    private static final long MOST_OWNED = 2_000_000_000L;      // the game counts in 32-bit numbers

    /** Already in the collection lists, or only counters of events and returning players that do nothing when given. */
    private static final Set<String> HIDDEN = Set.of("MEDAL", "EMOTICON_SET", "UNI_COLLECTION", "RETURN_CREDIT",
            "RETURN_PROGRESS", "NEW_PROGRESS", "PLOT_ITEM", "ET_STAGE", "AP_BASE", "SO_CHAR_EXP", "EXP_PLAYER");

    private static final Map<String, String> IN_STATUS = Map.ofEntries(
            Map.entry("GOLD", "gold"), Map.entry("DIAMOND", "androidDiamond"), Map.entry("DIAMOND_SHD", "diamondShard"),
            Map.entry("LGG_SHD", "lggShard"), Map.entry("HGG_SHD", "hggShard"), Map.entry("CLASSIC_SHD", "classicShard"),
            Map.entry("SOCIAL_PT", "socialPoint"), Map.entry("AP_GAMEPLAY", "ap"));

    @GetMapping(value = "/admin/ops/items", produces = "application/json;charset=UTF-8")
    public JSONObject items(@RequestHeader(value = "GMKey", required = false) String key, @RequestParam Long uid) {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) {
            return refused;
        }
        JSONObject user = OperatorAdminController.loadUser(uid);
        JSONObject table = ArknightsApplication.itemTable;
        JSONArray list = new JSONArray();
        for (String id : table.keySet()) {
            JSONObject def = shown(id);
            if (def == null || !com.hypergryph.arknights.core.function.EnCatalog.allowItem(id)) {
                continue;
            }
            JSONObject o = new JSONObject(true);
            o.put("id", id);
            String enName = com.hypergryph.arknights.core.function.EnCatalog.enMode()
                    ? com.hypergryph.arknights.core.function.EnCatalog.itemName(id) : null;
            o.put("name", enName != null ? enName : def.getString("name"));
            o.put("type", def.getString("itemType"));
            o.put("classify", def.getString("classifyType"));
            o.put("stars", Integer.parseInt(def.getString("rarity").replace("TIER_", "")));
            o.put("icon", def.getString("iconId"));
            o.put("usage", def.getString("usage"));
            o.put("order", def.getIntValue("sortId"));
            o.put("have", user == null ? Long.valueOf(0) : amount(user, def.getString("itemType"), id));
            list.add(o);
        }
        JSONObject out = new JSONObject(true);
        out.put("code", 200);
        out.put("items", list);
        return out;
    }

    /** Body: {uid, ids: [...], count}. Every item gets the same count; nothing is saved if one of them can't be added. */
    @PostMapping(value = "/admin/ops/give", produces = "application/json;charset=UTF-8")
    public JSONObject give(@RequestHeader(value = "GMKey", required = false) String key, @RequestBody JSONObject body) {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) {
            return refused;
        }
        Long uid = body.getLong("uid");
        JSONArray ids = body.getJSONArray("ids");
        int count = body.getIntValue("count");
        if (uid == null || ids == null || ids.isEmpty()) {
            return OperatorAdminController.fail(400, "Pick at least one item");
        }
        if (count < 1 || count > MOST_AT_ONCE) {
            return OperatorAdminController.fail(400, "The amount must be between 1 and " + MOST_AT_ONCE);
        }
        synchronized (ArknightsApplication.userLock(uid)) {
            JSONObject user = OperatorAdminController.loadUser(uid);
            if (OperatorAdminController.charsOf(user) == null) {
                return OperatorAdminController.fail(409, "This account has no save yet. Log in to the game once first.");
            }
            String before = OperatorAdminController.toJson(user);
            JSONObject have = new JSONObject(true);
            int changed = 0;
            for (Object raw : new java.util.LinkedHashSet<>(ids)) {
                String id = String.valueOf(raw);
                JSONObject def = shown(id);
                if (def == null) {
                    return OperatorAdminController.fail(400, "Unknown item: " + id);
                }
                String type = def.getString("itemType");
                Long had = amount(user, type, id);
                if (had != null && had + count > MOST_OWNED) {
                    return OperatorAdminController.fail(400, def.getString("name") + ": that would be more than the game can count");
                }
                String was = OperatorAdminController.toJson(user);
                String problem = Admin.GM_GiveItem(user, id, type, count, new JSONArray());
                if (problem != null) {
                    return OperatorAdminController.fail(400, problem);
                }
                have.put(id, amount(user, type, id));
                changed += was.equals(OperatorAdminController.toJson(user)) ? 0 : 1;
            }
            if (changed > 0) {
                OperatorAdminController.backup(uid, before, "give", changed);
                userDao.setUserData(uid, user);
                ArknightsApplication.LOGGER.info("[items] uid {} got {} x {}", uid, count, ids);
            }
            JSONObject out = new JSONObject(true);
            out.put("code", 200);
            out.put("changed", changed);
            out.put("unchanged", have.size() - changed);
            out.put("have", have);
            out.put("live", LivePush.online(uid));
            out.put("backups", OperatorAdminController.listBackups(uid));
            return out;
        }
    }

    static Set<String> pictures() {
        Set<String> names = new java.util.LinkedHashSet<>();
        for (String id : ArknightsApplication.itemTable.keySet()) {
            JSONObject def = shown(id);
            if (def != null && def.getString("iconId") != null) {
                names.add("item/" + def.getString("iconId"));
            }
        }
        return names;
    }

    private static JSONObject shown(String id) {
        JSONObject def = ArknightsApplication.itemTable.getJSONObject(id);
        String type = def == null ? null : def.getString("itemType");
        return type == null || HIDDEN.contains(type) || ArknightsApplication.checkCheckInItemType(type) < 0 ? null : def;
    }

    /** How many the account has, or null for the few kinds that are kept in places of their own. */
    private static Long amount(JSONObject user, String type, String id) {
        JSONObject status = node(user, "status");
        String field = IN_STATUS.get(type);
        field = field == null ? processArray.ticketStatusField(type) : field;
        if (field != null) {
            return status.getLongValue(field);
        }
        JSONObject slots = node(node(user, "consumable"), id);
        long n = 0;
        for (String slot : slots.keySet()) {
            n += node(slots, slot).getLongValue("count");
        }
        JSONObject inventory = node(user, "inventory");
        if (!slots.isEmpty() || inventory.containsKey(id)) {
            return n + inventory.getLongValue(id);
        }
        return switch (type) {
            case "ACTIVITY_ITEM", "ACTIVITY_COIN", "RETRO_COIN", "CRS_SHOP_COIN", "CRS_SHOP_COIN_V2", "LIMITED_BUFF",
                 "FAVOR_ADD_ITEM", "AP_ITEM", "OPEN_SERVER_CREDIT", "AUTOCHESS_MISSION_POINT", "MCARD_VOUCHER",
                 "LINKAGE_TKT_GACHA", "LINKAGE_TKT_GACHA_10", "ACTIVITY_POTENTIAL" -> null;
            default -> 0L;
        };
    }

    private static JSONObject node(JSONObject parent, String key) {
        Object v = parent == null ? null : parent.get(key);
        return v instanceof JSONObject ? (JSONObject) v : new JSONObject();
    }
}
