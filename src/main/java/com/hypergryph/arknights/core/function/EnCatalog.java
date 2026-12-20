package com.hypergryph.arknights.core.function;

import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.file.IOTools;

import java.io.File;

/**
 * What exists on the Global (EN) server. The server itself runs on CN tables, which are ahead of EN:
 * handing an EN client an operator, skin or item it does not have can break its screens.
 * Tables live in data/excel_en (downloaded from the public EN game-data mirror).
 *
 * <p>Mode comes from config.json server.catalogMode: "cn" (default) shows everything, "en" shows
 * only what EN has, with English names.
 */
public final class EnCatalog {
    private static JSONObject chars, items, skins;
    private static long loadedAt;

    private EnCatalog() {
    }

    public static boolean enMode() {
        try {
            return "en".equalsIgnoreCase(ArknightsApplication.serverConfig.getJSONObject("server").getString("catalogMode"));
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean available() {
        return new File(dir(), "character_table.json").isFile();
    }

    private static File dir() {
        return new File(System.getProperty("user.dir"), "data/excel_en");
    }

    private static synchronized void load() {
        File f = new File(dir(), "character_table.json");
        if (chars != null && f.lastModified() == loadedAt) {
            return;
        }
        chars = read("character_table.json");
        JSONObject it = read("item_table.json");
        items = it.getJSONObject("items") != null ? it.getJSONObject("items") : it;
        JSONObject sk = read("skin_table.json");
        skins = sk.getJSONObject("charSkins") != null ? sk.getJSONObject("charSkins") : sk;
        loadedAt = f.lastModified();
    }

    private static JSONObject read(String name) {
        File f = new File(dir(), name);
        if (!f.isFile()) {
            return new JSONObject();
        }
        JSONObject j = IOTools.ReadJsonFile(f.getPath());
        return j == null ? new JSONObject() : j;
    }

    /** true when EN mode is off, the EN tables are missing, or EN has this operator */
    public static boolean allowChar(String charId) {
        if (!enMode() || !available()) return true;
        load();
        return chars.containsKey(charId);
    }

    public static boolean allowItem(String itemId) {
        if (!enMode() || !available()) return true;
        load();
        return items.containsKey(itemId);
    }

    public static boolean allowSkin(String skinId) {
        if (!enMode() || !available()) return true;
        load();
        return skins.containsKey(skinId);
    }

    /** EN has this operator (ignores the mode; true if EN tables are missing) */
    public static boolean enHasChar(String charId) {
        if (!available()) return true;
        load();
        return chars.containsKey(charId);
    }

    public static boolean enHasItem(String itemId) {
        if (!available()) return true;
        load();
        return items.containsKey(itemId);
    }

    /** English operator name, or null */
    public static String charName(String charId) {
        if (!available()) return null;
        load();
        JSONObject c = chars.getJSONObject(charId);
        return c == null ? null : c.getString("name");
    }

    public static String itemName(String itemId) {
        if (!available()) return null;
        load();
        JSONObject i = items.getJSONObject(itemId);
        return i == null ? null : i.getString("name");
    }

    /** changes whenever the mode flips, so cached lists get rebuilt */
    public static String cacheKey() {
        return enMode() + ":" + loadedAt;
    }
}
