package com.hypergryph.arknights.core.function;

import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** The game's own tables (data/excel), each read from disk once. */
public final class GameTable {

    private static final Map<String, JSONObject> READ = new ConcurrentHashMap<>();

    private GameTable() {
    }

    public static JSONObject get(String name) {
        return READ.computeIfAbsent(name, n -> {
            JSONObject t = ArknightsApplication.readJsonLenient(
                    System.getProperty("user.dir") + "/data/excel/" + n + ".json");
            return t == null ? new JSONObject() : t;
        });
    }

    /** Follows the keys down from the top of a table; never null. */
    public static JSONObject part(String name, String... keys) {
        JSONObject at = get(name);
        for (String key : keys) {
            at = at.getJSONObject(key);
            if (at == null) {
                return new JSONObject();
            }
        }
        return at;
    }
}
