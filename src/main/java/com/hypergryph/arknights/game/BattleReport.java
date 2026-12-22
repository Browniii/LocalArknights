package com.hypergryph.arknights.game;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.decrypt.Utils;
import com.hypergryph.arknights.core.function.SaveCall;

/** Reads the encrypted result the game sends after a battle, and the fields every answer to it needs. */
final class BattleReport {

    private BattleReport() {
    }

    static JSONObject read(SaveCall.Player p) {
        String data = p.need("data");
        JSONObject flags = p.user.getJSONObject("pushFlags");
        JSONObject battle = null;
        try {
            battle = Utils.BattleData_decrypt(data, flags == null ? null : flags.getString("status"));
        } catch (Exception e) {
            // not readable: refused below
        }
        SaveCall.refuseIf(battle == null, "battle result not readable");
        return battle;
    }

    static void fill(JSONObject reply) {
        reply.put("apFailReturn", 0);
        reply.put("goldScale", 1);
        reply.put("expScale", 1);
        for (String list : new String[]{"rewards", "firstRewards", "unlockStages", "unusualRewards",
                "additionalRewards", "furnitureRewards", "overrideRewards", "alert", "pryResult"}) {
            reply.putIfAbsent(list, new JSONArray());
        }
        reply.put("suggestFriend", false);
    }
}
