package com.hypergryph.arknights.game;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.dao.userDao;
import com.hypergryph.arknights.core.decrypt.Utils;
import com.hypergryph.arknights.core.function.StoryAtlasHelper;
import com.hypergryph.arknights.core.pojo.Account;
import java.util.Collections;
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

    /** Stage and result of a finished battle. The game sends them encrypted, like a normal battleFinish. */
    private static JSONObject readFinish(JSONObject body, JSONObject user) {
        JSONObject out = new JSONObject(true);
        if (body == null) {
            return out;
        }
        String data = body.getString("data");
        if (data == null) {
            out.put("stageId", body.getString("stageId"));
            out.put("completeState", body.get("completeState"));
            return out;
        }
        try {
            JSONObject battle = Utils.BattleData_decrypt(data, user.getJSONObject("pushFlags").getString("status"));
            out.put("stageId", battle.getString("battleId"));
            out.put("completeState", battle.get("completeState"));
        } catch (Exception e) {
            LOGGER.warn("[aprilFool] cannot read battle data: {}", e.toString());
        }
        return out;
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
        // battleFinish only gets the battleId back (inside the encrypted data), so it carries the stage
        out.put("battleId", stageId.isEmpty() ? UUID.randomUUID().toString() : stageId);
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
            JSONObject finish = readFinish(body, user);
            String stageId = finish.getString("stageId");
            boolean won = stageId != null && !stageId.isEmpty() && finish.getIntValue("completeState") >= 2;
            if (won) {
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
            boolean isGlobalReq = StoryAtlasHelper.isGlobalRequest(request);
            List<String> afGot = won
                    ? StoryAtlasHelper.onStageCleared(user, uid, stageId, atlasDrops, isGlobalReq)
                    : Collections.emptyList();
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
            StoryAtlasHelper.putDelta(user, delta.getJSONObject("modified"), afGot);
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
