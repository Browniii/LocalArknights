package com.hypergryph.arknights.game;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.function.CollabActivityHelper;
import com.hypergryph.arknights.core.function.GameTable;
import com.hypergryph.arknights.core.function.SaveCall;
import com.hypergryph.arknights.core.function.StageExtras;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import static com.hypergryph.arknights.core.function.SaveCall.refuseIf;

/** Rewards and choices around the main story stages; how they are earned is in {@link StageExtras}. */
@RestController
public class stageExtrasApi {

    private static final String JSON = "application/json;charset=UTF-8";

    @PostMapping(value = "/quest/editStageSixStarTag", produces = JSON)
    public JSONObject editStageSixStarTag(@RequestHeader(value = "secret", required = false) String secret,
                                          @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            String stageId = p.need("stageId");
            JSONArray selected = p.body.getJSONArray("selected");
            refuseIf(!StageExtras.pickTags(p.user, stageId, selected == null ? new JSONArray() : selected),
                    "these conditions can't be picked");
        });
    }

    @PostMapping(value = "/quest/confirmSixStarReward", produces = JSON)
    public JSONObject confirmSixStarReward(@RequestHeader(value = "secret", required = false) String secret,
                                           @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            String groupId = p.need("groupId");
            JSONArray want = p.body.getJSONArray("rewardIds");
            JSONArray defs = GameTable.part("stage_table", "sixStarMilestoneInfo", groupId)
                    .getJSONArray("milestoneDataList");
            refuseIf(defs == null || want == null || want.isEmpty(), "unknown reward");
            JSONObject states = StageExtras.sixGroup(p.user, groupId).getJSONObject("rewards");
            JSONArray items = new JSONArray();
            int taken = 0;
            for (int i = 0; i < defs.size(); i++) {
                JSONObject def = defs.getJSONObject(i);
                if (!want.contains(def.getString("id"))) {
                    continue;
                }
                JSONObject state = states.getJSONObject(def.getString("id"));
                refuseIf(state.getIntValue("state") != StageExtras.EARNED, "not earned, or taken already");
                state.put("state", StageExtras.TAKEN);
                taken++;
                if ("UNLOCK_STAGE".equals(def.getString("rewardType"))) {
                    String stageId = def.getString("unlockStageId");
                    p.user.getJSONObject("dungeon").getJSONObject("stages")
                            .putIfAbsent(stageId, ArknightsApplication.newStageRecord(stageId));
                } else {
                    items.addAll(p.give(def.getJSONArray("rewardList")));
                }
            }
            refuseIf(taken != want.size(), "unknown reward");
            p.reply.put("items", items);
        });
    }

    @PostMapping(value = "/quest/unlockHideStage", produces = JSON)
    public JSONObject unlockHideStage(@RequestHeader(value = "secret", required = false) String secret,
                                      @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            String stageId = p.need("stageId");
            refuseIf(StageExtras.hiddenStage(stageId) == null, "unknown stage");
            StageExtras.sync(p.user);
            JSONObject hidden = p.user.getJSONObject("dungeon").getJSONObject("hideStages");
            JSONObject st = hidden == null ? null : hidden.getJSONObject(stageId);
            refuseIf(st == null, "not found yet");
            JSONArray missions = st.getJSONArray("missions");
            for (int i = 0; i < missions.size(); i++) {
                JSONObject m = missions.getJSONObject(i);
                refuseIf(m.getIntValue("value") < m.getIntValue("target"), "its tasks are not done");
            }
            st.put("unlock", 1);
            p.user.getJSONObject("dungeon").getJSONObject("stages")
                    .putIfAbsent(stageId, ArknightsApplication.newStageRecord(stageId));
        });
    }

    /** 1 Originite Prime for each special story stage, once it was read. */
    @PostMapping(value = "/quest/getCowLevelReward", produces = JSON)
    public JSONObject getCowLevelReward(@RequestHeader(value = "secret", required = false) String secret,
                                        @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            String stageId = p.need("stageId");
            JSONObject stage = ArknightsApplication.stageTable.getJSONObject(stageId);
            refuseIf(stage == null || !"SPECIAL_STORY".equals(stage.getString("stageType")), "unknown stage");
            refuseIf(!CollabActivityHelper.isStageCleared(p.user, stageId), "not read yet");
            StageExtras.sync(p.user);
            JSONObject st = p.user.getJSONObject("dungeon").getJSONObject("cowLevel").getJSONObject(stageId);
            refuseIf(st.getLongValue("rts") > 0, "taken already");
            st.put("rts", ArknightsApplication.getTimestamp());
            JSONArray rewards = new JSONArray();
            JSONArray info = stage.getJSONArray("extraInfo");
            for (int i = 0; info != null && i < info.size(); i++) {
                rewards.addAll(info.getJSONObject(i).getJSONArray("rewards"));
            }
            p.reply.put("rewards", p.give(rewards));
        });
    }

    /** Hands out what waits in mainline.cache and empties it. */
    @PostMapping(value = "/quest/getMainlineCache", produces = JSON)
    public JSONObject getMainlineCache(@RequestHeader(value = "secret", required = false) String secret,
                                       @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            JSONObject mainline = p.user.getJSONObject("mainline");
            JSONArray waiting = mainline == null ? null : mainline.getJSONArray("cache");
            if (waiting == null || waiting.isEmpty()) {
                p.reply.put("items", new JSONArray());
                return;
            }
            mainline.put("cache", new JSONArray());
            p.reply.put("items", p.give(waiting));
        });
    }

    /** Reward of the Covert Frontline missions of episode 14. */
    @PostMapping(value = "/explore/confirmMission", produces = JSON)
    public JSONObject confirmExploreMission(@RequestHeader(value = "secret", required = false) String secret,
                                            @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            JSONArray ids = new JSONArray();
            ids.add(p.need("id"));
            takeExploreRewards(p, ids);
        });
    }

    @PostMapping(value = "/explore/confirmMissionList", produces = JSON)
    public JSONObject confirmExploreMissions(@RequestHeader(value = "secret", required = false) String secret,
                                             @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> takeExploreRewards(p, p.body.getJSONArray("idList")));
    }

    private static void takeExploreRewards(SaveCall.Player p, JSONArray ids) {
        JSONObject at = p.user;
        for (String key : new String[]{"mainline", "explore", "outer", "mission"}) {
            at = at == null ? null : at.getJSONObject(key);
        }
        refuseIf(at == null || ids == null || ids.isEmpty(), "unknown mission");
        JSONArray items = new JSONArray();
        for (int i = 0; i < ids.size(); i++) {
            JSONObject def = GameTable.part("activity_table", "fifthAnnivExploreData", "missionData")
                    .getJSONObject(ids.getString(i));
            JSONObject st = at.getJSONObject(ids.getString(i));
            refuseIf(def == null || st == null, "unknown mission");
            JSONArray progress = st.getJSONArray("progress");
            refuseIf(st.getIntValue("state") != 2 || progress == null || progress.size() < 2
                    || progress.getIntValue(0) < progress.getIntValue(1), "not done, or taken already");
            st.put("state", 3);
            items.addAll(p.give(def.getJSONArray("rewards")));
        }
        p.reply.put("reward", items);
    }

    @PostMapping(value = "/mainlineClue/unlockClue", produces = JSON)
    public JSONObject unlockClue(@RequestHeader(value = "secret", required = false) String secret,
                                 @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            String id = p.need("id");
            StageExtras.sync(p.user);
            JSONObject clue = StageExtras.clueOf(p.user);
            JSONObject state = clue == null ? null : clue.getJSONObject("state");
            refuseIf(state == null || state.getIntValue(id) != StageExtras.CLUE_READY, "this clue can't be opened");
            state.put(id, StageExtras.CLUE_OPEN);
        });
    }

    @PostMapping(value = "/mainlineClue/getRewards", produces = JSON)
    public JSONObject getClueRewards(@RequestHeader(value = "secret", required = false) String secret,
                                     @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            JSONArray ids = p.body.getJSONArray("ids");
            JSONObject clue = StageExtras.clueOf(p.user);
            JSONArray defs = GameTable.part("activity_table", "anniv7thData").getJSONArray("clueRewardData");
            refuseIf(ids == null || ids.isEmpty() || clue == null || defs == null, "unknown reward");
            int open = 0;
            JSONObject state = CollabActivityHelper.ensureNode(clue, "state");
            for (String id : state.keySet()) {
                open += state.getIntValue(id) == StageExtras.CLUE_OPEN ? 1 : 0;
            }
            JSONObject taken = CollabActivityHelper.ensureNode(clue, "reward");
            JSONArray items = new JSONArray();
            int found = 0;
            for (int i = 0; i < defs.size(); i++) {
                JSONObject def = defs.getJSONObject(i);
                String id = def.getString("clueRecordId");
                if (!ids.contains(id)) {
                    continue;
                }
                refuseIf(open < def.getIntValue("clueRecord"), "not enough clues");
                refuseIf(taken.getIntValue(id) != 0, "taken already");
                taken.put(id, 1);
                found++;
                items.addAll(p.give(def.getJSONArray("rewards")));
            }
            refuseIf(found != ids.size(), "unknown reward");
            p.reply.put("items", items);
        });
    }
}
