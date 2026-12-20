package com.hypergryph.arknights.game;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.dao.userDao;
import com.hypergryph.arknights.core.function.CollabActivityHelper;
import com.hypergryph.arknights.core.pojo.Account;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.util.*;

/**
 * 2026 Collab (月行水上 — act54side) — TYPE_ACT54SIDE.
 * Exact endpoints and DTOs extracted from CN Windows 2.8.01 client metadata:
 * - POST /activity/act54side/reading       -> { rewards: [...], playerDataDelta }
 * - POST /activity/act54side/getFinalReward -> { rewards: [...], playerDataDelta }
 */
@RestController
@RequestMapping("/activity/act54side")
public class act54side {

    private static final Random RNG = new Random();

    @PostMapping(value = {"/reading"}, produces = {"application/json;charset=UTF-8"})
    public JSONObject reading(@RequestHeader(value = "secret", required = false) String secret,
                              @RequestBody(required = false) JSONObject body,
                              HttpServletRequest request) {
        String actId = body == null ? null : body.getString("activityId");
        String spreadId = body == null ? null : body.getString("spreadId");
        if (actId == null || actId.isEmpty()) {
            actId = "act54side";
        }
        ArknightsApplication.LOGGER.info("[/" + ArknightsApplication.getIpAddr(request)
                + "] /activity/act54side/reading actId=" + actId + " spreadId=" + spreadId);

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
            JSONObject st = CollabActivityHelper.getOrInitAct54Side(userData, actId);
            JSONObject cfg = CollabActivityHelper.actConfig("TYPE_ACT54SIDE", actId);
            JSONObject modified = new JSONObject(true);
            JSONArray rewards = new JSONArray();

            if (cfg != null && spreadId != null && !spreadId.isEmpty()) {
                JSONObject spreadDefs = cfg.getJSONObject("spreads");
                JSONObject sdef = spreadDefs == null ? null : spreadDefs.getJSONObject(spreadId);
                JSONObject spreads = CollabActivityHelper.ensureNode(st, "spreads");
                JSONObject sp = spreads.getJSONObject(spreadId);
                if (sp == null) {
                    sp = new JSONObject(true);
                    sp.put("state", 2);
                    sp.put("cards", new JSONArray());
                    spreads.put(spreadId, sp);
                }

                boolean firstComplete = sp.getIntValue("state") < 3;
                int slots = 3;
                if (sdef != null && sdef.getJSONArray("spreadInfoList") != null && !sdef.getJSONArray("spreadInfoList").isEmpty()) {
                    slots = sdef.getJSONArray("spreadInfoList").size();
                }

                List<String> cardPool = new ArrayList<>();
                JSONObject cardDefs = cfg.getJSONObject("cards");
                if (cardDefs != null) {
                    cardPool.addAll(cardDefs.keySet());
                }
                Collections.shuffle(cardPool, RNG);
                JSONArray drawn = new JSONArray();
                for (int i = 0; i < slots && !cardPool.isEmpty(); i++) {
                    String cid = cardPool.get(i % cardPool.size());
                    JSONObject cardEntry = new JSONObject(true);
                    cardEntry.put("id", cid);
                    cardEntry.put("isUpright", RNG.nextBoolean());
                    drawn.add(cardEntry);
                }
                sp.put("cards", drawn);
                sp.put("state", 3); // SpreadState.COMPLETE

                // Grant spread rewards on first completion
                if (firstComplete && sdef != null && sdef.getJSONArray("rewards") != null) {
                    JSONArray sRewards = sdef.getJSONArray("rewards");
                    for (int i = 0; i < sRewards.size(); i++) {
                        JSONObject r = sRewards.getJSONObject(i);
                        if (r == null) continue;
                        String rid = r.getString("id");
                        String rtype = r.getString("type");
                        int rcnt = Math.max(1, r.getIntValue("count"));
                        CollabActivityHelper.grantItem(userData, modified, rtype, rid, rcnt);
                        rewards.add(CollabActivityHelper.itemBundle(rid, rcnt, rtype));
                    }
                }

                // Unlock chained spreads
                if (sdef != null && sdef.getJSONArray("spreadsToUnlock") != null) {
                    JSONArray toUnlock = sdef.getJSONArray("spreadsToUnlock");
                    for (int i = 0; i < toUnlock.size(); i++) {
                        String nextId = toUnlock.getString(i);
                        if (nextId == null) continue;
                        JSONObject nextDef = spreadDefs == null ? null : spreadDefs.getJSONObject(nextId);
                        String reqStage = nextDef == null ? null : nextDef.getString("unlockStageId");
                        boolean stageOk = (reqStage == null || reqStage.isEmpty())
                                || CollabActivityHelper.isStageCleared(userData, reqStage);
                        JSONObject nextSp = spreads.getJSONObject(nextId);
                        if (nextSp != null && nextSp.getIntValue("state") == 0 && stageOk) {
                            nextSp.put("state", 2); // UNLOCK
                        }
                    }
                }

                // Check if all spreads are completed -> enable final reward
                boolean allDone = !spreads.isEmpty();
                for (String sid : spreads.keySet()) {
                    JSONObject item = spreads.getJSONObject(sid);
                    if (item == null || item.getIntValue("state") < 3) {
                        allDone = false;
                        break;
                    }
                }
                if (allDone && st.getIntValue("rewardState") == 0) {
                    st.put("rewardState", 1);
                }
            }

            userDao.setUserData(uid, userData);
            CollabActivityHelper.putActivityDelta(modified, "TYPE_ACT54SIDE", actId, st);
            JSONObject resp = new JSONObject(true);
            resp.put("rewards", rewards);
            resp.put("playerDataDelta", CollabActivityHelper.wrapDelta(modified));
            return resp;
        }
    }

    @PostMapping(value = {"/getFinalReward"}, produces = {"application/json;charset=UTF-8"})
    public JSONObject getFinalReward(@RequestHeader(value = "secret", required = false) String secret,
                                     @RequestBody(required = false) JSONObject body,
                                     HttpServletRequest request) {
        String actId = body == null ? null : body.getString("activityId");
        if (actId == null || actId.isEmpty()) {
            actId = "act54side";
        }
        ArknightsApplication.LOGGER.info("[/" + ArknightsApplication.getIpAddr(request)
                + "] /activity/act54side/getFinalReward actId=" + actId);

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
            JSONObject st = CollabActivityHelper.getOrInitAct54Side(userData, actId);
            JSONObject modified = new JSONObject(true);
            JSONArray rewards = new JSONArray();

            if (st.getIntValue("rewardState") != 2) {
                JSONObject cfg = CollabActivityHelper.actConfig("TYPE_ACT54SIDE", actId);
                JSONObject cd = cfg == null ? null : cfg.getJSONObject("constData");
                JSONObject fr = cd == null ? null : cd.getJSONObject("finalReward");
                if (fr != null && fr.getString("id") != null) {
                    String rid = fr.getString("id");
                    String rtype = fr.getString("type");
                    int rcnt = Math.max(1, fr.getIntValue("count"));
                    CollabActivityHelper.grantItem(userData, modified, rtype, rid, rcnt);
                    rewards.add(CollabActivityHelper.itemBundle(rid, rcnt, rtype));
                }
                st.put("rewardState", 2);
            }

            userDao.setUserData(uid, userData);
            CollabActivityHelper.putActivityDelta(modified, "TYPE_ACT54SIDE", actId, st);
            JSONObject resp = new JSONObject(true);
            resp.put("rewards", rewards);
            resp.put("playerDataDelta", CollabActivityHelper.wrapDelta(modified));
            return resp;
        }
    }
}
