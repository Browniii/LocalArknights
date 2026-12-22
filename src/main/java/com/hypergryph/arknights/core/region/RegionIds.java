package com.hypergryph.arknights.core.region;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.file.IOTools;

import java.io.File;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** What the CN game has and the EN game does not have yet. Made by tools/build_region_ids.py from both sets of tables. */
public final class RegionIds {
    private static volatile Set<String> cnOnly = Collections.emptySet();
    private static volatile JSONArray towerSeasons = new JSONArray();
    private static volatile long loadedAt = -1;
    private static volatile long checkAgain;

    private RegionIds() {
    }

    private static void load() {
        long now = System.currentTimeMillis();
        if (now < checkAgain) {
            return;
        }
        File f = new File(System.getProperty("user.dir"), "data/excel_en/cn_only.json");
        long stamp = f.lastModified();
        if (stamp == loadedAt) {
            checkAgain = now + 5000;
            return;
        }
        synchronized (RegionIds.class) {
            if (stamp == loadedAt) {
                return;
            }
            JSONObject j = f.isFile() ? IOTools.ReadJsonFile(f.getPath()) : null;
            Set<String> ids = new HashSet<>();
            if (j != null) {
                for (Object id : j.getJSONArray("ids")) {
                    ids.add((String) id);
                }
                towerSeasons = j.getJSONObject("seasons").getJSONArray("tower");
            }
            cnOnly = ids;
            loadedAt = stamp;
            checkAgain = now + 5000;
        }
    }

    /** true when this operator, item, stage, skin ... exists on CN but not on EN */
    public static boolean hidden(String id) {
        if (id == null || id.length() < 4) {
            return false;
        }
        load();
        return cnOnly.contains(id);
    }

    public static int count() {
        load();
        return cnOnly.size();
    }

    /** The Stationary Security Service season EN is in at this time. */
    static String towerSeason(long now) {
        load();
        String season = null;
        for (int i = 0; i < towerSeasons.size(); i++) {
            JSONArray s = towerSeasons.getJSONArray(i);
            if (season == null || s.getLongValue(1) <= now) {
                season = s.getString(0);
            }
        }
        return season;
    }
}
