package com.hypergryph.arknights.game;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.dao.userDao;
import com.hypergryph.arknights.core.function.CollabActivityHelper;
import com.hypergryph.arknights.core.pojo.Account;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.util.List;

/**
 * Dungeon Meshi (Delicious on Terra — act36side) — TYPE_ACT36SIDE.
 * Exact endpoint and DTOs extracted from CN Windows 2.8.01 client metadata:
 * - POST /act36side/confirmDexNavReward
 *   Request:  { "actId": "act36side" }
 *   Response: { "reward": [ ItemBundle... ], "playerDataDelta": ... }
 */
@RestController
@RequestMapping("/act36side")
public class act36side {

    @PostMapping(value = {"/confirmDexNavReward"}, produces = {"application/json;charset=UTF-8"})
    public JSONObject confirmDexNavReward(@RequestHeader(value = "secret", required = false) String secret,
                                          @RequestBody(required = false) JSONObject body,
                                          HttpServletRequest request) {
        String actId = body == null ? null : body.getString("actId");
        if (actId == null || actId.isEmpty()) {
            actId = body == null ? "act36side" : body.getString("activityId");
        }
        if (actId == null || actId.isEmpty()) {
            actId = "act36side";
        }
        ArknightsApplication.LOGGER.info("[/" + ArknightsApplication.getIpAddr(request)
                + "] /act36side/confirmDexNavReward actId=" + actId);

        List<Account> accounts = userDao.queryAccountBySecret(secret);
        if (accounts.size() != 1) {
            JSONObject bad = new JSONObject(true);
            bad.put("result", 2);
            bad.put("error", "无法查询到此账户");
            bad.put("playerDataDelta", CollabActivityHelper.wrapDelta(new JSONObject(true)));
            return bad;
        }
        Long uid = accounts.get(0).getUid();
        synchronized (ArknightsApplication.userLock(uid)) {
            List<Account> fresh = userDao.queryAccountBySecret(secret);
            if (fresh == null || fresh.size() != 1) {
                JSONObject bad = new JSONObject(true);
                bad.put("result", 2);
                bad.put("error", "无法查询到此账户");
                bad.put("playerDataDelta", CollabActivityHelper.wrapDelta(new JSONObject(true)));
                return bad;
            }
            JSONObject userData = JSONObject.parseObject(fresh.get(0).getUser());
            JSONObject st = CollabActivityHelper.getOrInitAct36Side(userData, actId);
            JSONObject hb = CollabActivityHelper.ensureNode(st, "foodHandbookInfo");
            JSONObject modified = new JSONObject(true);
            JSONArray reward = new JSONArray();

            if (hb.getIntValue("rewardState") != 2) {
                CollabActivityHelper.grantItem(userData, modified, "FURN", "furni_act36d0_grill_01", 1);
                reward.add(CollabActivityHelper.itemBundle("furni_act36d0_grill_01", 1, "FURN"));
                hb.put("rewardState", 2); // RewardState.CLAIMED
            }

            userDao.setUserData(uid, userData);
            CollabActivityHelper.putActivityDelta(modified, "TYPE_ACT36SIDE", actId, st);
            JSONObject resp = new JSONObject(true);
            resp.put("reward", reward);
            resp.put("playerDataDelta", CollabActivityHelper.wrapDelta(modified));
            return resp;
        }
    }
}
