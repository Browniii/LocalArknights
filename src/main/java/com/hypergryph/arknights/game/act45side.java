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
 * BanG Dream! Ave Mujica (act45side) — TYPE_ACT45SIDE.
 * Exact endpoints and DTOs extracted from CN Windows 2.8.01 client metadata:
 * - POST /activity/act45side/confirmChar -> { playerDataDelta }
 * - POST /activity/act45side/confirmMail -> { rewards: [...], playerDataDelta }
 */
@RestController
@RequestMapping("/activity/act45side")
public class act45side {

    @PostMapping(value = {"/confirmChar"}, produces = {"application/json;charset=UTF-8"})
    public JSONObject confirmChar(@RequestHeader(value = "secret", required = false) String secret,
                                  @RequestBody(required = false) JSONObject body,
                                  HttpServletRequest request) {
        String actId = body == null ? null : body.getString("activityId");
        if (actId == null || actId.isEmpty()) {
            actId = "act45side";
        }
        ArknightsApplication.LOGGER.info("[/" + ArknightsApplication.getIpAddr(request)
                + "] /activity/act45side/confirmChar actId=" + actId);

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
            JSONObject st = CollabActivityHelper.getOrInitAct45Side(userData, actId, ArknightsApplication.getTimestamp());
            JSONObject charState = CollabActivityHelper.ensureNode(st, "charState");
            for (String cid : charState.keySet()) {
                if (charState.getIntValue(cid) == 1) {
                    charState.put(cid, 2); // State.ACCEPTED
                }
            }

            userDao.setUserData(uid, userData);
            JSONObject modified = new JSONObject(true);
            CollabActivityHelper.putActivityDelta(modified, "TYPE_ACT45SIDE", actId, st);
            JSONObject resp = new JSONObject(true);
            resp.put("playerDataDelta", CollabActivityHelper.wrapDelta(modified));
            return resp;
        }
    }

    @PostMapping(value = {"/confirmMail"}, produces = {"application/json;charset=UTF-8"})
    public JSONObject confirmMail(@RequestHeader(value = "secret", required = false) String secret,
                                  @RequestBody(required = false) JSONObject body,
                                  HttpServletRequest request) {
        String actId = body == null ? null : body.getString("activityId");
        if (actId == null || actId.isEmpty()) {
            actId = "act45side";
        }
        ArknightsApplication.LOGGER.info("[/" + ArknightsApplication.getIpAddr(request)
                + "] /activity/act45side/confirmMail actId=" + actId);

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
            JSONObject st = CollabActivityHelper.getOrInitAct45Side(userData, actId, ArknightsApplication.getTimestamp());
            JSONObject mailState = CollabActivityHelper.ensureNode(st, "mailState");
            JSONObject cfg = CollabActivityHelper.actConfig("TYPE_ACT45SIDE", actId);
            JSONObject mailDefs = cfg == null ? null : cfg.getJSONObject("mailData");

            JSONObject modified = new JSONObject(true);
            JSONArray rewards = new JSONArray();
            for (String mid : mailState.keySet()) {
                if (mailState.getIntValue(mid) == 1) {
                    mailState.put(mid, 2); // State.ACCEPTED
                    JSONObject mdef = mailDefs == null ? null : mailDefs.getJSONObject(mid);
                    JSONArray mRewards = mdef == null ? null : mdef.getJSONArray("rewards");
                    if (mRewards != null) {
                        for (int i = 0; i < mRewards.size(); i++) {
                            JSONObject r = mRewards.getJSONObject(i);
                            if (r == null) continue;
                            String rid = r.getString("id");
                            String rtype = r.getString("type");
                            int rcnt = Math.max(1, r.getIntValue("count"));
                            CollabActivityHelper.grantItem(userData, modified, rtype, rid, rcnt);
                            rewards.add(CollabActivityHelper.itemBundle(rid, rcnt, rtype));
                        }
                    }
                }
            }

            userDao.setUserData(uid, userData);
            CollabActivityHelper.putActivityDelta(modified, "TYPE_ACT45SIDE", actId, st);
            JSONObject resp = new JSONObject(true);
            resp.put("rewards", rewards);
            resp.put("playerDataDelta", CollabActivityHelper.wrapDelta(modified));
            return resp;
        }
    }
}
