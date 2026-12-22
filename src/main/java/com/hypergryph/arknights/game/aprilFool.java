package com.hypergryph.arknights.game;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.dao.userDao;
import com.hypergryph.arknights.core.pojo.Account;
import java.util.List;
import java.util.UUID;
import javax.servlet.http.HttpServletRequest;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * April Fools events controller for 2022-2026 (act3fun, act4fun, act5fun, act6fun, act7fun).
 * Handles /aprilFool/{actId}/battleStart, /aprilFool/{actId}/battleFinish, and /aprilFool/act6fun/recvReward.
 */
@RestController
@RequestMapping("/aprilFool")
public class aprilFool {

    private static final Logger LOGGER = LogManager.getLogger();

    private static JSONObject emptyDelta() {
        JSONObject delta = new JSONObject(true);
        delta.put("modified", new JSONObject(true));
        delta.put("deleted", new JSONObject(true));
        return delta;
    }

    private static JSONObject ensureNode(JSONObject user, String actId) {
        JSONObject activity = user.getJSONObject("activity");
        if (activity == null) {
            activity = new JSONObject(true);
            user.put("activity", activity);
        }
        JSONObject bucket = activity.getJSONObject("APRIL_FOOL");
        if (bucket == null) {
            bucket = new JSONObject(true);
            activity.put("APRIL_FOOL", bucket);
        }
        JSONObject node = bucket.getJSONObject(actId);
        if (node == null) {
            node = new JSONObject(true);
            node.put("stages", new JSONObject(true));
            node.put("rewards", new JSONArray());
            bucket.put(actId, node);
        }
        if (node.getJSONObject("stages") == null) {
            node.put("stages", new JSONObject(true));
        }
        if (node.getJSONArray("rewards") == null) {
            node.put("rewards", new JSONArray());
        }
        return node;
    }

    @PostMapping(value = "/{actId}/battleStart", produces = "application/json;charset=UTF-8")
    public JSONObject battleStart(@PathVariable String actId,
                                  @RequestHeader(value = "secret", required = false) String secret,
                                  @RequestBody(required = false) JSONObject body,
                                  HttpServletRequest request) {
        String stageId = body == null ? "" : String.valueOf(body.getOrDefault("stageId", ""));
        LOGGER.info("[/{}] /aprilFool/{}/battleStart stageId={}", ArknightsApplication.getIpAddr(request), actId, stageId);
        JSONObject out = new JSONObject(true);
        out.put("result", 0);
        out.put("battleId", UUID.randomUUID().toString());
        out.put("apFailReturn", 0);
        out.put("isApProtect", 0);
        out.put("inApProtectPeriod", false);
        out.put("notifyPowerScoreNotEnoughIfFailed", false);
        out.put("playerDataDelta", emptyDelta());
        return out;
    }

    @PostMapping(value = "/{actId}/battleFinish", produces = "application/json;charset=UTF-8")
    public JSONObject battleFinish(@PathVariable String actId,
                                   @RequestHeader(value = "secret", required = false) String secret,
                                   @RequestBody(required = false) JSONObject body,
                                   HttpServletRequest request) {
        LOGGER.info("[/{}] /aprilFool/{}/battleFinish", ArknightsApplication.getIpAddr(request), actId);
        JSONObject out = new JSONObject(true);
        out.put("result", 0);
        out.put("apFailReturn", 0);
        out.put("rewards", new JSONArray());
        out.put("firstRewards", new JSONArray());
        out.put("unlockStages", new JSONArray());
        out.put("unusualRewards", new JSONArray());
        out.put("additionalRewards", new JSONArray());
        out.put("furnitureRewards", new JSONArray());
        out.put("alert", new JSONArray());
        out.put("score", body != null && body.containsKey("score") ? body.getIntValue("score") : 100);
        out.put("isHighScore", true);

        List<Account> accs = secret == null ? null : userDao.queryAccountBySecret(secret);
        if (accs == null || accs.size() != 1) {
            out.put("playerDataDelta", emptyDelta());
            return out;
        }
        Long uid = accs.get(0).getUid();
        synchronized (ArknightsApplication.userLock(uid)) {
            List<Account> fresh = userDao.queryAccountByUid(uid);
            JSONObject user = JSONObject.parseObject((fresh != null && !fresh.isEmpty() ? fresh.get(0) : accs.get(0)).getUser());
            JSONObject node = ensureNode(user, actId);
            String stageId = body == null ? null : body.getString("stageId");
            if (stageId != null && !stageId.isEmpty()) {
                JSONObject stages = node.getJSONObject("stages");
                JSONObject st = stages.getJSONObject(stageId);
                if (st == null) {
                    st = new JSONObject(true);
                    stages.put(stageId, st);
                }
                st.put("state", 3);
                st.put("completeTimes", st.getIntValue("completeTimes") + 1);
                if (body.containsKey("score")) {
                    st.put("score", Math.max(st.getIntValue("score"), body.getIntValue("score")));
                }
            }
            JSONArray atlasDrops = new JSONArray();
            boolean isGlobalReq = com.hypergryph.arknights.core.function.StoryAtlasHelper.isGlobalRequest(request);
            List<String> afGot = com.hypergryph.arknights.core.function.StoryAtlasHelper.onStageCleared(
                    user, uid, stageId != null && !stageId.isEmpty() ? stageId : (actId + "_01"), atlasDrops, isGlobalReq);
            if (!atlasDrops.isEmpty()) {
                out.getJSONArray("firstRewards").addAll(atlasDrops);
            }
            userDao.setUserData(uid, user);

            JSONObject delta = emptyDelta();
            JSONObject actMod = new JSONObject(true);
            JSONObject afMod = new JSONObject(true);
            afMod.put(actId, node);
            actMod.put("APRIL_FOOL", afMod);
            delta.getJSONObject("modified").put("activity", actMod);
            if (!afGot.isEmpty()) {
                delta.getJSONObject("modified").put("troop", user.getJSONObject("troop"));
                delta.getJSONObject("modified").put("dexNav", user.getJSONObject("dexNav"));
                delta.getJSONObject("modified").put("inventory", user.getJSONObject("inventory"));
            }
            out.put("playerDataDelta", delta);
        }
        return out;
    }

    @PostMapping(value = "/act6fun/recvReward", produces = "application/json;charset=UTF-8")
    public JSONObject recvReward(@RequestHeader(value = "secret", required = false) String secret,
                                 @RequestBody(required = false) JSONObject body,
                                 HttpServletRequest request) {
        LOGGER.info("[/{}] /aprilFool/act6fun/recvReward", ArknightsApplication.getIpAddr(request));
        JSONObject out = new JSONObject(true);
        out.put("result", 0);
        out.put("items", new JSONArray());
        List<Account> accs = secret == null ? null : userDao.queryAccountBySecret(secret);
        if (accs != null && accs.size() == 1) {
            Long uid = accs.get(0).getUid();
            synchronized (ArknightsApplication.userLock(uid)) {
                List<Account> fresh = userDao.queryAccountByUid(uid);
                JSONObject user = JSONObject.parseObject((fresh != null && !fresh.isEmpty() ? fresh.get(0) : accs.get(0)).getUser());
                JSONObject node = ensureNode(user, "act6fun");
                if (body != null && body.containsKey("rewardId")) {
                    JSONArray got = node.getJSONArray("rewards");
                    Object rid = body.get("rewardId");
                    if (!got.contains(rid)) {
                        got.add(rid);
                    }
                }
                userDao.setUserData(uid, user);
                JSONObject delta = emptyDelta();
                JSONObject actMod = new JSONObject(true);
                JSONObject afMod = new JSONObject(true);
                afMod.put("act6fun", node);
                actMod.put("APRIL_FOOL", afMod);
                delta.getJSONObject("modified").put("activity", actMod);
                out.put("playerDataDelta", delta);
                return out;
            }
        }
        out.put("playerDataDelta", emptyDelta());
        return out;
    }
}
