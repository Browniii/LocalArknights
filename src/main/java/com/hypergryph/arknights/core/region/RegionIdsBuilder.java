package com.hypergryph.arknights.core.region;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Works out what the CN game has and the EN game does not have yet, from both sets of tables. */
public final class RegionIdsBuilder {
    /** the EN tables that are read; also the ones an update downloads */
    public static final List<String> EN_TABLES = Collections.unmodifiableList(Arrays.asList("activity_table", "audio_data", "building_data",
            "campaign_table", "char_meta_table", "char_patch_table", "character_table", "charm_table", "charword_table", "checkin_table",
            "climb_tower_table", "crisis_table", "crisis_v2_table", "display_meta_table", "enemy_handbook_table", "gacha_table",
            "gamedata_const", "handbook_info_table", "handbook_team_table", "hotupdate_meta_table", "item_table", "medal_table",
            "meta_ui_table", "mission_table", "open_server_table", "replicate_table", "retro_table", "roguelike_table",
            "roguelike_topic_table", "sandbox_perm_table", "sandbox_table", "shop_client_table", "skill_table", "skin_table",
            "special_operator_table", "stage_table", "story_review_meta_table", "story_review_table", "story_table", "tip_table",
            "uniequip_table", "zone_table"));
    /** the EN tables the server itself reads (names, and what exists) */
    public static final List<String> EN_KEPT = Collections.unmodifiableList(Arrays.asList("character_table", "item_table", "skin_table", "uniequip_table"));
    /** where being mentioned somewhere is not enough: the entry itself must exist */
    private static final Map<String, String> EXACT = new LinkedHashMap<>();

    static {
        EXACT.put("character_table", "");
        EXACT.put("item_table", "items");
        EXACT.put("skin_table", "charSkins");
        EXACT.put("uniequip_table", "equipDict");
        EXACT.put("stage_table", "stages");
        EXACT.put("roguelike_topic_table", "topics");
        EXACT.put("activity_table", "basicInfo");
        EXACT.put("building_data", "customData.furnitures");
        EXACT.put("story_review_table", "");
        EXACT.put("climb_tower_table", "towers");
    }

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_@#+\\[\\]\\-./]{4,90}");
    private static final Pattern NUMBER = Pattern.compile("[\\d.\\-+/]+");

    private RegionIdsBuilder() {
    }

    /** Plain words such as "state" are field names in a save as well, and packs explain themselves, so neither counts. */
    private static boolean isId(String s) {
        return s.length() >= 4 && s.length() <= 90 && !s.startsWith("GP_") && ID.matcher(s).matches()
                && (s.indexOf('_') >= 0 || s.indexOf('#') >= 0 || s.chars().anyMatch(c -> c >= '0' && c <= '9'))
                && !NUMBER.matcher(s).matches();
    }

    private static void collect(Object node, Set<String> out) {
        if (node instanceof JSONObject) {
            ((JSONObject) node).forEach((k, v) -> {
                if (isId(k)) {
                    out.add(k);
                }
                collect(v, out);
            });
        } else if (node instanceof JSONArray) {
            ((JSONArray) node).forEach(v -> collect(v, out));
        } else if (node instanceof String && isId((String) node)) {
            out.add((String) node);
        }
    }

    private static Set<String> keys(Object table, String path) {
        for (String p : path.isEmpty() ? new String[0] : path.split("\\.")) {
            table = table instanceof JSONObject ? ((JSONObject) table).get(p) : null;
        }
        return table instanceof JSONObject ? new HashSet<>(((JSONObject) table).keySet()) : new HashSet<>();
    }

    static Object read(Path p) throws IOException {
        return JSON.parse(new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
    }

    /** One table at a time, because all of them together would need several gigabytes. */
    private static void readAll(List<String> names, Function<String, Path> where, Set<String> ids, Map<String, Set<String>> exact,
                                JSONObject keep) throws IOException {
        for (String name : names) {
            Object table = read(where.apply(name));
            collect(table, ids);
            if (EXACT.containsKey(name)) {
                exact.put(name, keys(table, EXACT.get(name)));
            }
            if (keep != null && "climb_tower_table".equals(name)) {
                keep.putAll(((JSONObject) table).getJSONObject("seasonInfos"));
            }
        }
    }

    /** The content of cn_only.json. */
    public static JSONObject build(List<String> cnTables, Function<String, Path> cn, Function<String, Path> en) throws IOException {
        Set<String> cnIds = new TreeSet<>();
        Set<String> enIds = new HashSet<>();
        Map<String, Set<String>> cnExact = new LinkedHashMap<>();
        Map<String, Set<String>> enExact = new LinkedHashMap<>();
        JSONObject seasons = new JSONObject(true);
        readAll(cnTables, cn, cnIds, cnExact, null);
        readAll(EN_TABLES, en, enIds, enExact, seasons);
        cnIds.removeAll(enIds);
        for (String name : EXACT.keySet()) {
            if (enExact.get(name).isEmpty() || cnExact.get(name) == null) {
                throw new IOException(name + " has a new format");
            }
            Set<String> gone = cnExact.get(name);
            gone.removeAll(enExact.get(name));
            gone.stream().filter(RegionIdsBuilder::isId).forEach(cnIds::add);
        }
        List<JSONArray> tower = new ArrayList<>();
        for (String k : seasons.keySet()) {
            JSONObject s = seasons.getJSONObject(k);
            tower.add(new JSONArray(Arrays.asList(s.getString("id"), s.getLongValue("startTs"))));
        }
        tower.sort((a, b) -> Long.compare(a.getLongValue(1), b.getLongValue(1)));
        JSONObject out = new JSONObject(true);
        JSONObject s = new JSONObject(true);
        s.put("tower", tower);
        out.put("seasons", s);
        out.put("ids", new ArrayList<>(cnIds));
        return out;
    }
}
