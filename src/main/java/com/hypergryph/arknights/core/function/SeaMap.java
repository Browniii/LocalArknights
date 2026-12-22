package com.hypergryph.arknights.core.function;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.hypergryph.arknights.core.function.CollabActivityHelper.ensureNode;

/**
 * The map of Stultifera Navis in the archive (save node deepSea).
 *
 * The main path is in the game's table (mainlineDataMap). Side places are not in it: they open together with the
 * finished place before them on the map, which is how the places are numbered.
 */
public final class SeaMap {
    public static final int UNKNOWN = 1;
    public static final int DISCOVERED = 2;
    public static final int OPEN = 1;
    public static final int DONE = 2;

    private static final String GROUP = "permanent_sub_4_Stultifera_Navis";
    private static final String TYPE = "TYPE_ACT17SIDE";

    private static volatile Layout layout;

    /** The map's order, worked out from the table once. */
    private static final class Layout {
        /** place -> its nodes in order */
        final Map<String, List<String>> nodesOf = new LinkedHashMap<>();
        /** place -> the place before it in the same zone */
        final Map<String, String> before = new HashMap<>();
        /** node -> the nodes of the main path that lead to it */
        final Map<String, List<String>> leads = new HashMap<>();
    }

    private SeaMap() {
    }

    public static JSONObject table(String name) {
        return GameTable.part("retro_table", "customData", TYPE, GROUP, name);
    }

    public static JSONObject node(String nodeId) {
        return nodeId == null ? null : table("nodeInfoDataMap").getJSONObject(nodeId);
    }

    /** True when the player stands in front of this node: its place is found and the node is open. */
    public static boolean reachable(JSONObject sea, String placeId, String nodeId) {
        JSONObject def = node(nodeId);
        return def != null && def.getString("placeId").equals(placeId)
                && ensureNode(sea, "places").getIntValue(placeId) == DISCOVERED
                && ensureNode(sea, "nodes").getIntValue(nodeId) >= OPEN;
    }

    /** Opens everything that follows from what is done already. */
    public static void advance(JSONObject user) {
        JSONObject sea = user.get("deepSea") instanceof JSONObject ? user.getJSONObject("deepSea") : null;
        Layout map = layout();
        if (sea == null || map.nodesOf.isEmpty()) {
            return;
        }
        JSONObject places = ensureNode(sea, "places");
        JSONObject nodes = ensureNode(sea, "nodes");
        JSONObject choices = ensureNode(sea, "choices");
        boolean changed = true;
        while (changed) {
            changed = false;
            for (String place : map.nodesOf.keySet()) {
                if (places.getIntValue(place) == 0 && placeOpen(map, nodes, place)) {
                    places.put(place, UNKNOWN);
                    changed = true;
                }
                if (places.getIntValue(place) != DISCOVERED) {
                    continue;
                }
                String previous = null;
                for (String id : map.nodesOf.get(place)) {
                    if (nodes.getIntValue(id) == 0 && nodeOpen(map, nodes, id, previous)) {
                        nodes.put(id, OPEN);
                        changed = true;
                    }
                    if (nodes.getIntValue(id) == OPEN && battleWon(user, id)) {
                        nodes.put(id, DONE);
                        changed = true;
                    }
                    if (table("choiceNodeDataMap").containsKey(id)) {
                        changed |= openOptions(map, nodes, choices, id);
                    }
                    previous = id;
                }
            }
        }
    }

    private static boolean placeOpen(Layout map, JSONObject nodes, String place) {
        boolean onPath = false;
        for (String id : map.nodesOf.get(place)) {
            for (String lead : map.leads.getOrDefault(id, List.of())) {
                onPath = true;
                if (nodes.getIntValue(lead) == DONE) {
                    return true;
                }
            }
        }
        String before = map.before.get(place);
        if (onPath) {
            return false;
        }
        if (before == null) {
            return true;
        }
        for (String id : map.nodesOf.get(before)) {
            if (nodes.getIntValue(id) == DONE) {
                return true;
            }
        }
        return false;
    }

    private static boolean nodeOpen(Layout map, JSONObject nodes, String id, String previous) {
        List<String> leads = map.leads.getOrDefault(id, List.of());
        if (leads.isEmpty()) {
            return previous == null || nodes.getIntValue(previous) == DONE;
        }
        for (String lead : leads) {
            if (nodes.getIntValue(lead) == DONE) {
                return true;
            }
        }
        return false;
    }

    /** A second answer that starts locked opens when the path leads back here, or when the first one was heard. */
    private static boolean openOptions(Layout map, JSONObject nodes, JSONObject choices, String id) {
        JSONArray states = choices.getJSONArray(id);
        int size = table("choiceNodeDataMap").getJSONObject(id).getJSONArray("optionList").size();
        boolean changed = false;
        if (states == null || states.size() != size) {
            states = new JSONArray();
            for (int i = 0; i < size; i++) {
                states.add(OPEN);
            }
            choices.put(id, states);
            changed = true;
        }
        boolean heard = false;
        boolean led = false;
        for (String lead : map.leads.getOrDefault(id, List.of())) {
            led |= nodes.getIntValue(lead) == DONE;
        }
        for (int i = 0; i < size; i++) {
            if (states.getIntValue(i) == 0 && (led || heard)) {
                states.set(i, OPEN);
                changed = true;
            }
            heard |= states.getIntValue(i) == DONE;
        }
        if (heard && !states.contains(0) && nodes.getIntValue(id) == OPEN) {
            nodes.put(id, DONE);
            changed = true;
        }
        return changed;
    }

    private static boolean battleWon(JSONObject user, String nodeId) {
        JSONObject battle = table("battleNodeDataMap").getJSONObject(nodeId);
        return battle != null && CollabActivityHelper.isStageCleared(user, battle.getString("stageId"));
    }

    private static Layout layout() {
        Layout l = layout;
        if (l != null) {
            return l;
        }
        l = new Layout();
        JSONObject placeDefs = table("placeDataMap");
        JSONObject nodeDefs = table("nodeInfoDataMap");
        List<String> places = new ArrayList<>(placeDefs.keySet());
        places.sort(Comparator.comparingInt(SeaMap::order));
        for (String place : places) {
            l.nodesOf.put(place, new ArrayList<>());
        }
        List<String> nodes = new ArrayList<>(nodeDefs.keySet());
        nodes.sort(Comparator.comparingInt((String n) -> nodeDefs.getJSONObject(n).getIntValue("sortId"))
                .thenComparing(n -> n));
        for (String id : nodes) {
            l.nodesOf.computeIfAbsent(nodeDefs.getJSONObject(id).getString("placeId"), k -> new ArrayList<>()).add(id);
        }
        String last = null;
        for (String place : places) {
            if (last != null && order(last) / 10000 == order(place) / 10000) {
                l.before.put(place, last);
            }
            // a place beside the path does not hold up the places after it
            if (!place.contains("_s_")) {
                last = place;
            }
        }
        // the extra chests of the last region each lie behind the battle with their number
        for (String place : places) {
            String[] p = place.split("_s_");
            JSONObject battle = p.length == 2 ? nodeDefs.getJSONObject("node_battle_ex0" + p[1]) : null;
            if (battle != null) {
                l.before.put(place, battle.getString("placeId"));
            }
        }
        Set<String> seen = new HashSet<>();
        JSONObject path = table("mainlineDataMap");
        for (String id : path.keySet()) {
            JSONObject step = path.getJSONObject(id);
            String from = step.getString("nodeId");
            String to = step.getString("focusNodeId");
            if (from != null && to != null && seen.add(from + ">" + to)) {
                l.leads.computeIfAbsent(to, k -> new ArrayList<>()).add(from);
            }
        }
        layout = l;
        return l;
    }

    /** p4_12 -> zone 4, place 12; the extra places p4_s_3 come last in their zone. */
    private static int order(String place) {
        String[] p = place.substring(1).split("_");
        return Integer.parseInt(p[0]) * 10000 + (p.length > 2 ? 5000 : 0) + Integer.parseInt(p[p.length - 1]);
    }
}
