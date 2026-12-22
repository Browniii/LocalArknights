package com.hypergryph.arknights.game;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.function.SaveCall;
import com.hypergryph.arknights.core.function.SeaMap;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.hypergryph.arknights.core.function.CollabActivityHelper.ensureNode;
import static com.hypergryph.arknights.core.function.SaveCall.refuseIf;

/** The explorable map of Stultifera Navis in the archive. */
@RestController
@RequestMapping("/deepSea")
public class deepSea {
    private static final String JSON = "application/json;charset=UTF-8";

    @PostMapping(value = "/place", produces = JSON)
    public JSONObject place(@RequestHeader(value = "secret", required = false) String secret,
                            @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            String place = p.need("placeId");
            SeaMap.advance(p.user);
            JSONObject places = ensureNode(ensureNode(p.user, "deepSea"), "places");
            refuseIf(places.getIntValue(place) < SeaMap.UNKNOWN, "place not reachable yet");
            places.put(place, SeaMap.DISCOVERED);
            SeaMap.advance(p.user);
        });
    }

    /** Landmarks, events and endings are done once looked at. The other kinds have their own request. */
    @PostMapping(value = "/node", produces = JSON)
    public JSONObject node(@RequestHeader(value = "secret", required = false) String secret,
                           @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            String id = here(p);
            String kind = SeaMap.node(id).getString("nodeType");
            if ("LANDMARK".equals(kind) || "EVENT".equals(kind) || "ENDING".equals(kind)) {
                finish(p, id);
            }
        });
    }

    @PostMapping(value = "/story", produces = JSON)
    public JSONObject story(@RequestHeader(value = "secret", required = false) String secret,
                            @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            String id = here(p);
            JSONObject def = SeaMap.table("storyNodeDataMap").getJSONObject(id);
            refuseIf(def == null || !p.need("storyKey").equals(def.getString("storyKey")), "unknown story");
            ensureNode(sea(p), "stories").put(def.getString("storyKey"), 1);
            finish(p, id);
        });
    }

    @PostMapping(value = "/event", produces = JSON)
    public JSONObject event(@RequestHeader(value = "secret", required = false) String secret,
                            @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            String event = p.need("eventId");
            refuseIf(!SeaMap.table("eventDataMap").containsKey(event), "unknown event");
            ensureNode(sea(p), "events").put(event, 1);
            JSONObject def = SeaMap.table("eventNodeDataMap").getJSONObject(String.valueOf(p.body.getString("nodeId")));
            if (def != null && event.equals(def.getString("eventId"))) {
                finish(p, here(p));
            }
        });
    }

    @PostMapping(value = "/choice", produces = JSON)
    public JSONObject choice(@RequestHeader(value = "secret", required = false) String secret,
                             @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            String id = here(p);
            p.need("choiceIdx");
            int idx = p.body.getIntValue("choiceIdx");
            JSONArray options = ensureNode(sea(p), "choices").getJSONArray(id);
            refuseIf(options == null || idx < 0 || idx >= options.size() || options.getIntValue(idx) == 0,
                    "not a possible answer");
            options.set(idx, SeaMap.DONE);
            SeaMap.advance(p.user);
        });
    }

    @PostMapping(value = "/treasure", produces = JSON)
    public JSONObject treasure(@RequestHeader(value = "secret", required = false) String secret,
                               @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            String id = here(p);
            JSONObject def = SeaMap.table("treasureNodeDataMap").getJSONObject(id);
            refuseIf(def == null || !p.need("treasureId").equals(def.getString("treasureId")), "unknown chest");
            JSONObject taken = ensureNode(sea(p), "treasures");
            refuseIf(taken.getIntValue(def.getString("treasureId")) != 0
                    || ensureNode(sea(p), "nodes").getIntValue(id) == SeaMap.DONE, "opened already");
            JSONArray items = new JSONArray();
            for (int i = 0; i < def.getJSONArray("rewardList").size(); i++) {
                JSONObject item = def.getJSONArray("rewardList").getJSONObject(i);
                // the event's own coin has no shop in the archive
                if (!"ACTIVITY_ITEM".equals(item.getString("type"))) {
                    items.add(item);
                }
            }
            taken.put(def.getString("treasureId"), 1);
            finish(p, id);
            p.reply.put("items", p.give(items));
        });
    }

    @PostMapping(value = "/techTreeUnlock", produces = JSON)
    public JSONObject unlockTech(@RequestHeader(value = "secret", required = false) String secret,
                                 @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            String id = here(p);
            JSONObject def = SeaMap.table("techNodeDataMap").getJSONObject(id);
            refuseIf(def == null || !p.need("techTreeId").equals(def.getString("techTreeId")), "unknown module");
            String tech = def.getString("techTreeId");
            JSONObject techs = ensureNode(sea(p), "techTrees");
            if (!techs.containsKey(tech)) {
                JSONObject st = ensureNode(techs, tech);
                st.put("state", 1);
                st.put("branch", SeaMap.table("techTreeDataMap").getJSONObject(tech).getString("defaultBranchId"));
            }
            finish(p, id);
        });
    }

    @PostMapping(value = "/techTreeActive", produces = JSON)
    public JSONObject activateTech(@RequestHeader(value = "secret", required = false) String secret,
                                   @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> owned(p, p.need("techTreeId")).put("state", 2));
    }

    @PostMapping(value = "/branch", produces = JSON)
    public JSONObject branch(@RequestHeader(value = "secret", required = false) String secret,
                             @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            JSONArray branches = p.body.getJSONArray("branches");
            refuseIf(branches == null, "missing branches");
            for (int i = 0; i < branches.size(); i++) {
                JSONObject one = branches.getJSONObject(i);
                String branch = one == null ? null : one.getString("branchId");
                JSONObject def = branch == null ? null : SeaMap.table("techTreeBranchDataMap").getJSONObject(branch);
                refuseIf(def == null || !def.getString("techTreeId").equals(one.getString("techTreeId")),
                        "unknown branch");
                owned(p, def.getString("techTreeId")).put("branch", branch);
            }
        });
    }

    private static JSONObject sea(SaveCall.Player p) {
        return ensureNode(p.user, "deepSea");
    }

    private static JSONObject owned(SaveCall.Player p, String tech) {
        JSONObject st = ensureNode(sea(p), "techTrees").getJSONObject(tech);
        refuseIf(st == null || st.getIntValue("state") == 0, "module not found yet");
        return st;
    }

    /** The node of the request; refused unless the player can reach it. */
    private static String here(SaveCall.Player p) {
        String id = p.need("nodeId");
        SeaMap.advance(p.user);
        refuseIf(!SeaMap.reachable(sea(p), p.need("placeId"), id), "not reachable yet");
        return id;
    }

    private static void finish(SaveCall.Player p, String nodeId) {
        ensureNode(sea(p), "nodes").put(nodeId, SeaMap.DONE);
        SeaMap.advance(p.user);
    }
}
