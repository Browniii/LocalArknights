package com.hypergryph.arknights.core.shop;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.alibaba.fastjson.parser.Feature;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.function.EventState;

import java.util.ArrayList;
import java.util.List;

/**
 * The running event's gift packs (data/shop/EventPacks.json) and the pack shop's tabs for the server's date.
 * The user's own shop lists are never reordered or refilled; this only adjusts what is sent.
 */
public final class EventShop {
    private EventShop() {
    }

    private static JSONObject readJson(String... path) {
        try {
            return JSON.parseObject(new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(
                    System.getProperty("user.dir"), path)), java.nio.charset.StandardCharsets.UTF_8),
                    Feature.OrderedField);
        } catch (java.io.IOException e) {
            ArknightsApplication.LOGGER.warn("[event] cannot read {}: {}", path[path.length - 1], e.toString());
            return new JSONObject(true);
        }
    }

    private static volatile JSONObject tabData;

    /** The running event's packs as shop goods. Empty on live time. */
    public static List<JSONObject> packs(boolean english) {
        List<JSONObject> out = new ArrayList<>();
        JSONObject event = EventState.running();
        if (event == null) {
            return out;
        }
        JSONObject en = event.getJSONObject("en");
        if (english && en != null && "not on EN yet".equals(en.getString("note"))) {
            return out;
        }
        JSONObject file = readJson("data", "shop", "EventPacks.json");
        JSONArray ids = file.getJSONObject("events") == null ? null
                : file.getJSONObject("events").getJSONArray(event.getString("id"));
        if (ids == null) {
            return out;
        }
        for (int i = 0; i < ids.size(); i++) {
            String goodId = ids.getString(i);
            JSONObject pack = file.getJSONObject("packs").getJSONObject(goodId);
            JSONObject good = new JSONObject(true);
            good.put("goodId", goodId);
            good.put("giftPackageId", goodId.substring(3));
            good.put("priority", 200 - i);
            good.put("displayName", pack.getString(english ? "nameEn" : "name"));
            good.put("currencyUnit", "CASH");
            good.put("currencyAvailableList", new JSONArray(java.util.Collections.singletonList("CASH")));
            good.put("price", pack.getIntValue("price"));
            good.put("originPrice", pack.getIntValue("price"));
            good.put("discount", 0);
            good.put("availCount", pack.getIntValue("limit"));
            good.put("startDateTime", -1);
            good.put("endDateTime", -1);
            good.put("items", pack.getJSONArray("items"));
            good.put("specialItemInfos", new JSONObject(true));
            good.put("gpTicketIdList", new JSONArray());
            good.put("tab", new JSONArray());
            good.put("eventPack", true);
            out.add(good);
        }
        return out;
    }

    /** After a config load: makes the running event's packs buyable (the purchase code looks them up here). */
    public static void addPacks() {
        JSONObject gp = ArknightsApplication.GPGoodList;
        if (gp == null) {
            return;
        }
        JSONArray oneTime = gp.getJSONArray("oneTimeGP");
        if (oneTime == null) {
            oneTime = new JSONArray();
            gp.put("oneTimeGP", oneTime);
        }
        List<JSONObject> packs = packs(false);
        oneTime.addAll(packs);
        addProducts(packs);
    }

    /** The payment step needs a product for every pack; the game's product list misses a few old ones. */
    private static void addProducts(List<JSONObject> packs) {
        JSONObject all = ArknightsApplication.AllProductList;
        JSONArray products = all == null ? null : all.getJSONArray("productList");
        if (products == null || products.isEmpty()) {
            return;
        }
        java.util.Set<String> known = new java.util.HashSet<>();
        for (int i = 0; i < products.size(); i++) {
            known.add(products.getJSONObject(i).getString("product_id"));
        }
        for (JSONObject good : packs) {
            String goodId = good.getString("goodId");
            if (known.contains(goodId)) {
                continue;
            }
            JSONObject product = new JSONObject(true);
            product.putAll(products.getJSONObject(0));
            product.put("store_id", 900000 + Integer.parseInt(goodId.replaceAll("\\D", "")));
            product.put("product_id", goodId);
            product.put("name", good.getString("displayName"));
            product.put("price", good.getIntValue("price") * 100);
            product.put("appstore_id", goodId);
            product.put("channel_product_id", goodId);
            products.add(product);
        }
    }

    /** Tabs of the client's own shop table that are open at this time: {id, type, name}. */
    static List<JSONObject> openTabs(long now) {
        JSONObject data = tabData;
        if (data == null) {
            data = readJson("data", "excel", "shop_client_table.json").getJSONObject("tabDisplayData");
            tabData = data;
        }
        List<JSONObject> out = new ArrayList<>();
        for (String key : data.keySet()) {
            JSONObject tab = data.getJSONObject(key);
            long end = tab.getLongValue("tabEndTime");
            if (tab.getLongValue("tabStartTime") <= now && (end <= 0 || end > now)) {
                out.add(tab);
            }
        }
        return out;
    }

    private static String newest(List<JSONObject> tabs, String type) {
        JSONObject best = null;
        for (JSONObject tab : tabs) {
            if (type.equals(tab.getString("tabType"))
                    && (best == null || tab.getLongValue("tabStartTime") > best.getLongValue("tabStartTime"))) {
                best = tab;
            }
        }
        return best == null ? null : best.getString("tabId");
    }

    /**
     * Fits a pack list to the server's date: the permanent packs move to the tab version that exists then (their
     * tab numbers belong to one month), and every limited tab open then gets packs, so none shows as sold out.
     */
    public static void present(JSONObject gp, boolean english) {
        if (gp == null) {
            return;
        }
        long now = ArknightsApplication.getTimestamp();
        List<JSONObject> tabs = openTabs(now);
        String perm = newest(tabs, "PERM");
        String card = newest(tabs, "MONTH_CARD");

        JSONArray oneTime = gp.getJSONArray("oneTimeGP");
        if (oneTime == null) {
            oneTime = new JSONArray();
            gp.put("oneTimeGP", oneTime);
        }
        oneTime.removeIf(o -> ((JSONObject) o).getBooleanValue("eventPack"));

        List<JSONObject> permanent = new ArrayList<>();
        for (String key : new String[]{"oneTimeGP", "levelGP", "monthlySub"}) {
            JSONArray list = gp.getJSONArray(key);
            for (int i = 0; list != null && i < list.size(); i++) {
                retag(list.getJSONObject(i), perm, card);
                permanent.add(list.getJSONObject(i));
            }
        }
        for (String key : new String[]{"weeklyGroup", "monthlyGroup"}) {
            JSONObject group = gp.getJSONObject(key);
            if (group == null || !(group.get("packages") instanceof JSONObject)) {
                continue;
            }
            JSONObject packages = group.getJSONObject("packages");
            for (String id : packages.keySet()) {
                retag(packages.getJSONObject(id), perm, card);
            }
            // the client hides a group whose window does not hold the current date
            group.put("startDateTime", now - 86400);
            group.put("endDateTime", now + 30L * 86400);
        }

        List<JSONObject> packs = packs(english);
        for (JSONObject tab : tabs) {
            if (!"TIMELY".equals(tab.getString("tabType"))) {
                continue;
            }
            List<JSONObject> pool = packs.isEmpty() ? permanent : packs;
            List<JSONObject> fitting = new ArrayList<>();
            for (JSONObject good : pool) {
                if (kind(good).equals(kindOfTab(tab.getString("tabName")))) {
                    fitting.add(good);
                }
            }
            for (JSONObject good : fitting.isEmpty() ? pool : fitting) {
                if (good.getJSONArray("tab") == null) {
                    good.put("tab", new JSONArray());
                }
                good.getJSONArray("tab").add(tab.getString("tabId"));
            }
        }
        oneTime.addAll(packs);
    }

    private static void retag(JSONObject good, String perm, String card) {
        JSONArray tabs = good.getJSONArray("tab");
        for (int i = 0; tabs != null && i < tabs.size(); i++) {
            String tab = tabs.getString(i);
            if (perm != null && tab.startsWith("Tab_permPackage_")) {
                tabs.set(i, perm);
            } else if (card != null && tab.startsWith("Tab_mCard_")) {
                tabs.set(i, card);
            }
        }
    }

    private static String kindOfTab(String name) {
        return "干员培训".equals(name) ? "train" : "寻访补给".equals(name) ? "pull" : "look";
    }

    private static String kind(JSONObject good) {
        JSONArray items = good.getJSONArray("items");
        boolean train = false;
        for (int i = 0; items != null && i < items.size(); i++) {
            String type = items.getJSONObject(i).getString("type");
            if (type.startsWith("HOME_") || type.equals("PLAYER_AVATAR") || type.equals("NAME_CARD_SKIN")
                    || type.equals("FURN") || type.equals("UNI_COLLECTION")) {
                return "look";
            }
            String id = items.getJSONObject(i).getString("id");
            train |= id.startsWith("voucher_") || id.startsWith("32") || id.startsWith("mod_");
        }
        return train ? "train" : "pull";
    }
}
