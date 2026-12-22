package com.hypergryph.arknights.game;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.function.GameTable;
import com.hypergryph.arknights.core.function.Newspapers;
import com.hypergryph.arknights.core.function.SaveCall;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.hypergryph.arknights.core.function.CollabActivityHelper.ensureNode;
import static com.hypergryph.arknights.core.function.SaveCall.refuseIf;

/** Requests that several events share, and the newspaper game of act55side. */
@RestController
@RequestMapping("/activity")
public class activityExtras {
    private static final String JSON = "application/json;charset=UTF-8";

    // ---------------------------------------------------------------- point rewards

    @PostMapping(value = "/rewardMilestone", produces = JSON)
    public JSONObject milestone(@RequestHeader(value = "secret", required = false) String secret,
                                @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            JSONObject saved = milestoneOf(p);
            JSONObject row = null;
            String id = p.need("milestoneId");
            JSONArray rows = milestoneRows(p.need("activityId"));
            for (int i = 0; i < rows.size(); i++) {
                if (id.equals(idOf(rows.getJSONObject(i)))) {
                    row = rows.getJSONObject(i);
                }
            }
            refuseIf(row == null, "unknown reward");
            refuseIf(got(saved).contains(id), "taken already");
            refuseIf(!earned(saved, row), "not enough points");
            got(saved).add(id);
            JSONArray items = new JSONArray();
            items.add(itemOf(row));
            p.reply.put("items", p.give(items));
        });
    }

    @PostMapping(value = "/rewardAllMilestone", produces = JSON)
    public JSONObject allMilestones(@RequestHeader(value = "secret", required = false) String secret,
                                    @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            JSONObject saved = milestoneOf(p);
            JSONArray rows = milestoneRows(p.need("activityId"));
            JSONArray ids = new JSONArray();
            JSONArray items = new JSONArray();
            for (int i = 0; i < rows.size(); i++) {
                JSONObject row = rows.getJSONObject(i);
                if (earned(saved, row) && !got(saved).contains(idOf(row))) {
                    got(saved).add(idOf(row));
                    ids.add(idOf(row));
                    items.add(itemOf(row));
                }
            }
            p.reply.put("milestoneList", ids);
            p.reply.put("items", p.give(items));
        });
    }

    private static String typeOf(String actId) {
        String type = GameTable.part("activity_table", "basicInfo", actId).getString("type");
        refuseIf(type == null, "unknown event");
        return type;
    }

    /** This event's part of the save. */
    private static JSONObject savedAct(SaveCall.Player p) {
        String actId = p.need("activityId");
        JSONObject type = ensureNode(p.user, "activity").getJSONObject(typeOf(actId));
        JSONObject act = type == null ? null : type.getJSONObject(actId);
        refuseIf(act == null, "event not entered");
        return act;
    }

    /** Events keep their points as {"point": n, "got": [ids]}; those that keep them in another way have own requests. */
    private static JSONObject milestoneOf(SaveCall.Player p) {
        Object saved = savedAct(p).get("milestone");
        refuseIf(!(saved instanceof JSONObject) || !(((JSONObject) saved).get("got") instanceof JSONArray),
                "event has no such rewards");
        return (JSONObject) saved;
    }

    private static JSONArray got(JSONObject saved) {
        return saved.getJSONArray("got");
    }

    private static JSONArray milestoneRows(String actId) {
        JSONObject detail = GameTable.part("activity_table", "activity", typeOf(actId), actId);
        for (String name : new String[]{"milestoneList", "mileStoneList", "mileStoneInfoList"}) {
            if (detail.get(name) instanceof JSONArray) {
                return detail.getJSONArray(name);
            }
        }
        return new JSONArray();
    }

    private static boolean earned(JSONObject saved, JSONObject row) {
        String need = row.containsKey("needPointCnt") ? "needPointCnt" : "tokenNum";
        return row.containsKey(need) && itemOf(row) != null
                && saved.getIntValue("point") >= row.getIntValue(need)
                && row.getLongValue("availTime") <= ArknightsApplication.getTimestamp();
    }

    private static String idOf(JSONObject row) {
        for (String name : new String[]{"milestoneId", "mileStoneId", "id"}) {
            if (row.getString(name) != null) {
                return row.getString(name);
            }
        }
        return "";
    }

    private static JSONObject itemOf(JSONObject row) {
        for (String name : new String[]{"rewardItem", "reward", "item"}) {
            if (row.get(name) instanceof JSONObject) {
                return row.getJSONObject(name);
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- collection events

    @PostMapping(value = "/getActivityCollectionReward", produces = JSON)
    public JSONObject collectionReward(@RequestHeader(value = "secret", required = false) String secret,
                                       @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            String actId = p.need("activityId");
            String index = p.need("index");
            JSONArray rows = GameTable.part("activity_table", "activity", "COLLECTION", actId).getJSONArray("collections");
            JSONObject row = null;
            for (int i = 0; rows != null && i < rows.size(); i++) {
                if (index.equals(rows.getJSONObject(i).getString("id"))) {
                    row = rows.getJSONObject(i);
                }
            }
            refuseIf(row == null, "unknown reward");
            JSONObject act = savedAct(p);
            JSONObject history = ensureNode(act, "history");
            refuseIf(history.containsKey(index), "taken already");
            refuseIf(ensureNode(act, "point").getIntValue(row.getString("pointId")) < row.getIntValue("pointCnt"),
                    "not enough points");
            ensureNode(history, index).put("ts", ArknightsApplication.getTimestamp());
            JSONObject item = new JSONObject(true);
            item.put("id", row.getString("itemId"));
            item.put("type", row.getString("itemType"));
            item.put("count", row.getIntValue("itemCnt"));
            JSONArray items = new JSONArray();
            items.add(item);
            p.reply.put("items", p.give(items));
        });
    }

    // ---------------------------------------------------------------- news of TYPE_ACT9D0 events

    @PostMapping(value = "/typeAct9d0/readNews", produces = JSON)
    public JSONObject readNews(@RequestHeader(value = "secret", required = false) String secret,
                               @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            JSONArray ids = p.body.getJSONArray("newsIds");
            JSONObject known = GameTable.part("activity_table", "activity", "TYPE_ACT9D0", p.need("activityId"),
                    "newsInfoList");
            JSONObject news = ensureNode(savedAct(p), "news");
            refuseIf(ids == null, "missing newsIds");
            for (int i = 0; i < ids.size(); i++) {
                refuseIf(!known.containsKey(String.valueOf(ids.getString(i))), "unknown news");
                news.put(ids.getString(i), 1);
            }
        });
    }

    // ---------------------------------------------------------------- act55side: newspaper

    @PostMapping(value = "/act55side/settleGame", produces = JSON)
    public JSONObject printNewspaper(@RequestHeader(value = "secret", required = false) String secret,
                                     @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            refuseIf(!Newspapers.ACT.equals(p.need("activityId")), "unknown event");
            JSONObject paper = Newspapers.table("newspaperDataMap").getJSONObject(p.need("newspaperId"));
            JSONArray cards = p.body.getJSONArray("cardList");
            refuseIf(paper == null || cards == null || cards.size() != paper.getIntValue("initEmptySlot"),
                    "not a finished newspaper");
            for (int i = 0; i < cards.size(); i++) {
                refuseIf(!paper.getJSONArray("initCardIdList").contains(cards.getString(i))
                        || cards.indexOf(cards.get(i)) != i, "report not available");
            }
            Newspapers.advance(p.user);
            JSONObject act = Newspapers.saved(p.user);
            JSONObject papers = act == null ? null : ensureNode(act, "newspaperMap");
            JSONObject st = papers == null ? null : papers.getJSONObject(p.need("newspaperId"));
            refuseIf(st == null || st.getIntValue("state") < Newspapers.OPEN, "not open yet");

            int before = st.getIntValue("state");
            int best = st.getIntValue("highScore");
            int score = Newspapers.score(paper, cards);
            int now = score >= paper.getIntValue("advancedTargetParam") ? Newspapers.SOLD_WELL : Newspapers.PRINTED;
            JSONArray items = new JSONArray();
            if (before < Newspapers.PRINTED) {
                items.addAll(paper.getJSONArray("baseRewardList"));
            }
            if (before < Newspapers.SOLD_WELL && now == Newspapers.SOLD_WELL) {
                items.addAll(paper.getJSONArray("advancedRewardList"));
            }
            st.put("state", Math.max(before, now));
            if (score > best) {
                st.put("highScore", score);
                st.put("cardList", cards);
            }
            int total = 0;
            for (String id : papers.keySet()) {
                total += papers.getJSONObject(id).getIntValue("highScore");
            }
            act.put("totalHighScore", total);
            p.reply.put("rewards", p.give(items));
            p.reply.put("score", score);
            p.reply.put("prevState", before);
            p.reply.put("prevScore", best);
        });
    }
}
