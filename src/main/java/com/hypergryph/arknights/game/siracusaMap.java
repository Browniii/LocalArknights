package com.hypergryph.arknights.game;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.function.SaveCall;
import com.hypergryph.arknights.core.function.SiracusaTasks;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.hypergryph.arknights.core.function.CollabActivityHelper.ensureNode;
import static com.hypergryph.arknights.core.function.SaveCall.refuseIf;

/** The city map of Il Siracusano: personal stories of ten characters. */
@RestController
@RequestMapping("/siracusaMap")
public class siracusaMap {
    private static final String JSON = "application/json;charset=UTF-8";

    @PostMapping(value = "/cardSelect", produces = JSON)
    public JSONObject cardSelect(@RequestHeader(value = "secret", required = false) String secret,
                                 @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            String id = p.need("cardId");
            SiracusaTasks.advance(p.user);
            JSONObject map = ensureNode(p.user, "siracusaMap");
            JSONObject card = ensureNode(map, "card").getJSONObject(id);
            refuseIf(card == null, "not unlocked");
            map.put("select", id);
            if (card.getIntValue("state") == 1) {
                card.put("state", 2);
            }
        });
    }

    @PostMapping(value = "/avgOptionSelect", produces = JSON)
    public JSONObject optionSelect(@RequestHeader(value = "secret", required = false) String secret,
                                   @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            JSONObject task = running(p);
            String option = p.need("optionId");
            refuseIf(!SiracusaTasks.table("optionInfoMap").containsKey(option)
                    || !option.startsWith("option_" + p.need("taskId").substring("task_".length()) + "_"),
                    "unknown answer");
            JSONArray chosen = task.getJSONArray("option");
            if (chosen == null) {
                chosen = new JSONArray();
                task.put("option", chosen);
            }
            if (!chosen.contains(option)) {
                chosen.add(option);
            }
        });
    }

    @PostMapping(value = "/avgTaskFinish", produces = JSON)
    public JSONObject taskFinish(@RequestHeader(value = "secret", required = false) String secret,
                                 @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            running(p).put("state", SiracusaTasks.COMPLETED);
            SiracusaTasks.advance(p.user);
        });
    }

    @PostMapping(value = "/avgItemCardGain", produces = JSON)
    public JSONObject itemCardGain(@RequestHeader(value = "secret", required = false) String secret,
                                   @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            running(p);
            String task = p.need("taskId");
            String id = p.need("itemCardId");
            JSONObject def = SiracusaTasks.table("itemCardInfoMap").getJSONObject(id);
            refuseIf(def == null || !def.getString("optionScript").startsWith(
                    SiracusaTasks.table("avgTaskMap").getJSONObject(task).getString("taskAvg")), "unknown item");
            JSONObject card = SiracusaTasks.cardOf(p.user,
                    SiracusaTasks.table("taskInfoMap").getJSONObject(task).getString("taskRingId"));
            ensureNode(card, "item").putIfAbsent(id, 1);
        });
    }

    @PostMapping(value = "/taskRingGainReward", produces = JSON)
    public JSONObject ringReward(@RequestHeader(value = "secret", required = false) String secret,
                                 @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            String id = p.need("taskRingId");
            SiracusaTasks.advance(p.user);
            JSONObject ring = SiracusaTasks.ring(p.user, id);
            refuseIf(ring == null || ring.getIntValue("state") != SiracusaTasks.RING_REWARD,
                    "not finished, or taken already");
            ring.put("state", SiracusaTasks.RING_TAKEN);
            JSONArray items = new JSONArray();
            items.add(SiracusaTasks.table("taskRingMap").getJSONObject(id).getJSONObject("item"));
            p.reply.put("items", p.give(items));
            SiracusaTasks.advance(p.user);
        });
    }

    @PostMapping(value = "/operaCommentLike", produces = JSON)
    public JSONObject likeComment(@RequestHeader(value = "secret", required = false) String secret,
                                  @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            String opera = p.need("operaId");
            JSONObject comment = SiracusaTasks.table("operaCommentInfoMap").getJSONObject(p.need("commentId"));
            JSONObject node = ensureNode(ensureNode(p.user, "siracusaMap"), "opera");
            refuseIf(comment == null || !opera.equals(comment.getString("referenceOperaId")), "unknown comment");
            refuseIf(ensureNode(node, "release").getIntValue(opera) == 0, "not released yet");
            ensureNode(node, "like").put(comment.getString("commentCharId"), opera);
        });
    }

    /** The story task of the request; refused unless it is the player's turn to do it. */
    private static JSONObject running(SaveCall.Player p) {
        String id = p.need("taskId");
        SiracusaTasks.advance(p.user);
        JSONObject task = SiracusaTasks.task(p.user, id);
        refuseIf(task == null || task.getIntValue("state") != SiracusaTasks.DOING
                || !SiracusaTasks.table("avgTaskMap").containsKey(id), "task not running");
        JSONObject areas = ensureNode(ensureNode(p.user, "siracusaMap"), "area");
        refuseIf(areas.getIntValue(SiracusaTasks.areaOf(id)) == 0, "area not open yet");
        return task;
    }
}
