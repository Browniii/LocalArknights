package com.hypergryph.arknights.core.function;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;

import static com.hypergryph.arknights.core.function.CollabActivityHelper.ensureNode;
import static com.hypergryph.arknights.core.function.CollabActivityHelper.isStageCleared;

/** The newspaper editing game of the event act55side. */
public final class Newspapers {
    public static final String ACT = "act55side";
    public static final String TYPE = "TYPE_ACT55SIDE";
    public static final int OPEN = 1;
    public static final int PRINTED = 2;
    public static final int SOLD_WELL = 3;

    private Newspapers() {
    }

    public static JSONObject table(String name) {
        return GameTable.part("activity_table", "activity", TYPE, ACT, name);
    }

    /** The event's part of the save, or null when the player has not been in the event. */
    public static JSONObject saved(JSONObject user) {
        JSONObject activity = user.getJSONObject("activity");
        JSONObject type = activity == null ? null : activity.getJSONObject(TYPE);
        return type == null ? null : type.getJSONObject(ACT);
    }

    /** Opens the papers whose stage is cleared. */
    public static void advance(JSONObject user) {
        JSONObject act = saved(user);
        if (act == null || !isStageCleared(user, table("constData").getString("entryRequirement"))) {
            return;
        }
        act.put("outerOpen", true);
        JSONObject papers = ensureNode(act, "newspaperMap");
        for (String id : table("newspaperDataMap").keySet()) {
            JSONObject st = ensureNode(papers, id);
            st.putIfAbsent("highScore", 0);
            st.putIfAbsent("cardList", new JSONArray());
            if (st.getIntValue("state") == 0) {
                st.put("state", isStageCleared(user, table("newspaperDataMap").getJSONObject(id)
                        .getString("unlockStageId")) ? OPEN : 0);
            }
        }
        act.putIfAbsent("totalHighScore", 0);
    }

    /** Copies sold: every report counts, more when its topics fit the printed reports, less when they clash. */
    public static int score(JSONObject paper, JSONArray cards) {
        JSONObject rules = table("constData");
        int score = 0;
        for (int i = 0; i < cards.size(); i++) {
            JSONObject card = table("handReportDataMap").getJSONObject(cards.getString(i));
            score += rules.getIntValue("handBasicScore")
                    + matches(paper, card.getJSONArray("handReportPositiveTagList")) * rules.getIntValue("handPositiveScore")
                    - matches(paper, card.getJSONArray("handReportNegativeTagList")) * rules.getIntValue("handNegativeScore");
        }
        return Math.max(0, Math.min(score, paper.getIntValue("maxScore")));
    }

    private static int matches(JSONObject paper, JSONArray tags) {
        int n = 0;
        JSONArray printed = paper.getJSONArray("fixedReportIdList");
        for (int i = 0; i < printed.size(); i++) {
            if (tags.contains(table("fixedReportDataMap").getJSONObject(printed.getString(i)).getString("fixedReportTag"))) {
                n++;
            }
        }
        return n;
    }
}
