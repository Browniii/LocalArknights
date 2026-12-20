package com.hypergryph.arknights.game;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.dao.userDao;
import com.hypergryph.arknights.core.function.CollabActivityHelper;
import com.hypergryph.arknights.core.pojo.Account;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.util.*;

/**
 * Monster Hunter 1 (act24side / act24sre) & Monster Hunter 2 (act50side) — TYPE_ACT24SIDE.
 * Exact endpoints and DTOs extracted from CN Windows 2.8.01 client metadata:
 * - /activity/act24side/setTool
 * - /activity/act24side/eat
 * - /activity/act24side/alchemy
 * - /activity/act24side/getHuntCollectRewards
 * - /activity/act24side/battleStart
 * - /activity/act24side/battleFinish
 */
@RestController
@RequestMapping("/activity/act24side")
public class act24side {

    private static final Random RNG = new Random();

    @Autowired
    private quest questController;

    private static JSONObject bad(String msg, int code) {
        JSONObject out = new JSONObject(true);
        out.put("result", code);
        out.put("error", msg);
        out.put("playerDataDelta", CollabActivityHelper.wrapDelta(new JSONObject(true)));
        return out;
    }

    @PostMapping(value = {"/setTool"}, produces = {"application/json;charset=UTF-8"})
    public JSONObject setTool(@RequestHeader(value = "secret", required = false) String secret,
                              @RequestBody(required = false) JSONObject body,
                              HttpServletRequest request) {
        String actId = body == null ? null : body.getString("activityId");
        JSONArray tools = body == null ? null : body.getJSONArray("tools");
        ArknightsApplication.LOGGER.info("[/" + ArknightsApplication.getIpAddr(request)
                + "] /activity/act24side/setTool actId=" + actId + " tools=" + tools);

        List<Account> accounts = userDao.queryAccountBySecret(secret);
        if (accounts.size() != 1) {
            return bad("无法查询到此账户", 2);
        }
        Long uid = accounts.get(0).getUid();
        synchronized (ArknightsApplication.userLock(uid)) {
            List<Account> fresh = userDao.queryAccountBySecret(secret);
            if (fresh == null || fresh.size() != 1) {
                return bad("无法查询到此账户", 2);
            }
            JSONObject userData = JSONObject.parseObject(fresh.get(0).getUser());
            if (actId == null || actId.isEmpty()) {
                actId = "act24side";
            }
            JSONObject st = CollabActivityHelper.getOrInitAct24Side(userData, actId);
            JSONObject toolMap = CollabActivityHelper.ensureNode(st, "tool");
            JSONObject cfg = CollabActivityHelper.actConfig("TYPE_ACT24SIDE", actId);
            int maxTools = cfg != null && cfg.getJSONObject("constData") != null
                    ? cfg.getJSONObject("constData").getIntValue("toolMaximum") : 2;
            if (maxTools <= 0) {
                maxTools = 2;
            }

            Set<String> want = new LinkedHashSet<>();
            if (tools != null) {
                for (int i = 0; i < tools.size() && want.size() < maxTools; i++) {
                    String tid = tools.getString(i);
                    if (tid != null && !tid.isEmpty()) {
                        want.add(tid);
                    }
                }
            }
            for (String tid : toolMap.keySet()) {
                int cur = toolMap.getIntValue(tid);
                if (cur > 0) {
                    toolMap.put(tid, want.contains(tid) ? 2 : 1); // 2=SELECT, 1=UNSELECT
                }
            }

            userDao.setUserData(uid, userData);
            JSONObject modified = new JSONObject(true);
            CollabActivityHelper.putActivityDelta(modified, "TYPE_ACT24SIDE", actId, st);
            JSONObject resp = new JSONObject(true);
            resp.put("playerDataDelta", CollabActivityHelper.wrapDelta(modified));
            return resp;
        }
    }

    @PostMapping(value = {"/eat"}, produces = {"application/json;charset=UTF-8"})
    public JSONObject eat(@RequestHeader(value = "secret", required = false) String secret,
                          @RequestBody(required = false) JSONObject body,
                          HttpServletRequest request) {
        String actId = body == null ? null : body.getString("activityId");
        String mealId = body == null ? null : body.getString("meal");
        ArknightsApplication.LOGGER.info("[/" + ArknightsApplication.getIpAddr(request)
                + "] /activity/act24side/eat actId=" + actId + " meal=" + mealId);

        List<Account> accounts = userDao.queryAccountBySecret(secret);
        if (accounts.size() != 1) {
            return bad("无法查询到此账户", 2);
        }
        Long uid = accounts.get(0).getUid();
        synchronized (ArknightsApplication.userLock(uid)) {
            List<Account> fresh = userDao.queryAccountBySecret(secret);
            if (fresh == null || fresh.size() != 1) {
                return bad("无法查询到此账户", 2);
            }
            JSONObject userData = JSONObject.parseObject(fresh.get(0).getUser());
            if (actId == null || actId.isEmpty()) {
                actId = "act24side";
            }
            JSONObject st = CollabActivityHelper.getOrInitAct24Side(userData, actId);
            JSONObject cfg = CollabActivityHelper.actConfig("TYPE_ACT24SIDE", actId);
            JSONObject meals = cfg == null ? null : cfg.getJSONObject("mealDataList");
            JSONObject mealDef = (meals == null || mealId == null) ? null : meals.getJSONObject(mealId);
            JSONObject modified = new JSONObject(true);
            JSONObject resp = new JSONObject(true);

            if (mealDef == null) {
                resp.put("status", 1); // LACK_COST / invalid
                resp.put("playerDataDelta", CollabActivityHelper.wrapDelta(modified));
                return resp;
            }

            JSONObject status = CollabActivityHelper.ensureNode(userData, "status");
            int cost = mealDef.getIntValue("mealCost");
            int gold = status.getIntValue("gold");
            if (gold < cost) {
                resp.put("status", 1); // EndingAction.LACK_COST
                resp.put("playerDataDelta", CollabActivityHelper.wrapDelta(modified));
                return resp;
            }

            int rewardAp = mealDef.getIntValue("mealRewardAP");
            int curAp = status.getIntValue("ap");
            if (curAp >= 999 && rewardAp > 0) {
                resp.put("status", 2); // EndingAction.AP_FULL
                resp.put("playerDataDelta", CollabActivityHelper.wrapDelta(modified));
                return resp;
            }

            status.put("gold", gold - cost);
            status.put("ap", curAp + rewardAp);
            JSONObject sm = CollabActivityHelper.ensureNode(modified, "status");
            sm.put("gold", status.getIntValue("gold"));
            sm.put("ap", status.getIntValue("ap"));

            JSONObject meal = CollabActivityHelper.ensureNode(st, "meal");
            meal.put("id", mealId);
            meal.put("digested", false);
            meal.put("chance", Math.max(0, meal.getIntValue("chance") - 1));

            userDao.setUserData(uid, userData);
            CollabActivityHelper.putActivityDelta(modified, "TYPE_ACT24SIDE", actId, st);
            resp.put("status", 0); // EndingAction.SUCCESS
            resp.put("playerDataDelta", CollabActivityHelper.wrapDelta(modified));
            return resp;
        }
    }

    @PostMapping(value = {"/alchemy"}, produces = {"application/json;charset=UTF-8"})
    public JSONObject alchemy(@RequestHeader(value = "secret", required = false) String secret,
                              @RequestBody(required = false) JSONObject body,
                              HttpServletRequest request) {
        String actId = body == null ? null : body.getString("activityId");
        String gachaBox = body == null ? null : body.getString("gachaBox");
        JSONObject items = body == null ? null : body.getJSONObject("items");
        ArknightsApplication.LOGGER.info("[/" + ArknightsApplication.getIpAddr(request)
                + "] /activity/act24side/alchemy actId=" + actId + " box=" + gachaBox);

        List<Account> accounts = userDao.queryAccountBySecret(secret);
        if (accounts.size() != 1) {
            return bad("无法查询到此账户", 2);
        }
        Long uid = accounts.get(0).getUid();
        synchronized (ArknightsApplication.userLock(uid)) {
            List<Account> fresh = userDao.queryAccountBySecret(secret);
            if (fresh == null || fresh.size() != 1) {
                return bad("无法查询到此账户", 2);
            }
            JSONObject userData = JSONObject.parseObject(fresh.get(0).getUser());
            if (actId == null || actId.isEmpty()) {
                actId = "act24side";
            }
            JSONObject st = CollabActivityHelper.getOrInitAct24Side(userData, actId);
            JSONObject cfg = CollabActivityHelper.actConfig("TYPE_ACT24SIDE", actId);
            JSONObject modified = new JSONObject(true);
            JSONArray rewards = new JSONArray();

            if (cfg != null && gachaBox != null) {
                JSONObject alchemy = CollabActivityHelper.ensureNode(st, "alchemy");
                JSONObject itemStock = CollabActivityHelper.ensureNode(alchemy, "item");
                JSONObject gachaState = CollabActivityHelper.ensureNode(alchemy, "gacha");
                JSONObject boxBought = CollabActivityHelper.ensureNode(gachaState, gachaBox);

                JSONObject meldingDict = cfg.getJSONObject("meldingDict");
                JSONObject boxDefs = cfg.getJSONObject("meldingGachaBoxDataList");
                JSONObject boxDef = boxDefs == null ? null : boxDefs.getJSONObject(gachaBox);
                JSONObject goodMap = cfg.getJSONObject("meldingGachaBoxGoodDataMap");
                JSONArray goodList = goodMap == null ? null : goodMap.getJSONArray(gachaBox);

                int gachaCost = boxDef == null ? 100 : Math.max(1, boxDef.getIntValue("gachaCost"));
                int timesLimit = boxDef == null ? 10 : Math.max(1, boxDef.getIntValue("gachaTimesLimit"));

                int totalPoints = alchemy.getIntValue("price");
                if (items != null && meldingDict != null) {
                    for (String mid : items.keySet()) {
                        int useCnt = items.getIntValue(mid);
                        if (useCnt <= 0) continue;
                        int have = itemStock.getIntValue(mid);
                        int actualUse = Math.min(have, useCnt);
                        if (actualUse <= 0) continue;
                        JSONObject mdef = meldingDict.getJSONObject(mid);
                        int unitPrice = mdef == null ? 1 : Math.max(1, mdef.getIntValue("meldingPrice"));
                        itemStock.put(mid, have - actualUse);
                        totalPoints += actualUse * unitPrice;
                    }
                }

                int draws = Math.min(timesLimit, totalPoints / gachaCost);
                int spentPoints = 0;

                if (draws > 0 && goodList != null && !goodList.isEmpty()) {
                    for (int d = 0; d < draws; d++) {
                        List<JSONObject> pool = new ArrayList<>();
                        for (int i = 0; i < goodList.size(); i++) {
                            JSONObject g = goodList.getJSONObject(i);
                            if (g == null) continue;
                            String gid = g.getString("goodId");
                            String gtype = g.getString("gachaType");
                            int totalCnt = g.getIntValue("totalCount");
                            int bought = boxBought.getIntValue(gid);
                            if ("UNLIMITED".equalsIgnoreCase(gtype) || totalCnt <= 0 || bought < totalCnt) {
                                pool.add(g);
                            }
                        }
                        if (pool.isEmpty()) {
                            break;
                        }
                        JSONObject picked = pool.get(RNG.nextInt(pool.size()));
                        String gid = picked.getString("goodId");
                        boxBought.put(gid, boxBought.getIntValue(gid) + 1);
                        String itemId = picked.getString("itemId");
                        String itemType = picked.getString("itemType");
                        int perCount = Math.max(1, picked.getIntValue("perCount"));
                        CollabActivityHelper.grantItem(userData, modified, itemType, itemId, perCount);
                        rewards.add(CollabActivityHelper.itemBundle(itemId, perCount, itemType));
                        spentPoints += gachaCost;
                    }
                }
                alchemy.put("price", Math.max(0, totalPoints - spentPoints));
            }

            userDao.setUserData(uid, userData);
            CollabActivityHelper.putActivityDelta(modified, "TYPE_ACT24SIDE", actId, st);
            JSONObject resp = new JSONObject(true);
            resp.put("rewards", rewards);
            resp.put("playerDataDelta", CollabActivityHelper.wrapDelta(modified));
            return resp;
        }
    }

    @PostMapping(value = {"/getHuntCollectRewards"}, produces = {"application/json;charset=UTF-8"})
    public JSONObject getHuntCollectRewards(@RequestHeader(value = "secret", required = false) String secret,
                                            @RequestBody(required = false) JSONObject body,
                                            HttpServletRequest request) {
        String actId = body == null ? null : body.getString("activityId");
        ArknightsApplication.LOGGER.info("[/" + ArknightsApplication.getIpAddr(request)
                + "] /activity/act24side/getHuntCollectRewards actId=" + actId);

        List<Account> accounts = userDao.queryAccountBySecret(secret);
        if (accounts.size() != 1) {
            return bad("无法查询到此账户", 2);
        }
        Long uid = accounts.get(0).getUid();
        synchronized (ArknightsApplication.userLock(uid)) {
            List<Account> fresh = userDao.queryAccountBySecret(secret);
            if (fresh == null || fresh.size() != 1) {
                return bad("无法查询到此账户", 2);
            }
            JSONObject userData = JSONObject.parseObject(fresh.get(0).getUser());
            if (actId == null || actId.isEmpty()) {
                actId = "act50side";
            }
            JSONObject st = CollabActivityHelper.getOrInitAct24Side(userData, actId);
            JSONObject hunt = CollabActivityHelper.ensureNode(st, "hunt");
            JSONObject modified = new JSONObject(true);
            JSONArray rewards = new JSONArray();

            if (hunt.getIntValue("collectRewards") == 0) {
                JSONObject cfg = CollabActivityHelper.actConfig("TYPE_ACT24SIDE", actId);
                JSONObject cd = cfg == null ? null : cfg.getJSONObject("constData");
                if (cd != null) {
                    String rid = cd.getString("hunterGuideRewardItemId");
                    String rtype = cd.getString("hunterGuideRewardItemType");
                    int rcnt = cd.getIntValue("hunterGuideRewardItemCount");
                    if (rid != null && !rid.isEmpty() && rcnt > 0 && rtype != null && !"NONE".equalsIgnoreCase(rtype)) {
                        CollabActivityHelper.grantItem(userData, modified, rtype, rid, rcnt);
                        rewards.add(CollabActivityHelper.itemBundle(rid, rcnt, rtype));
                    }
                }
                hunt.put("collectRewards", 1);
            }

            userDao.setUserData(uid, userData);
            CollabActivityHelper.putActivityDelta(modified, "TYPE_ACT24SIDE", actId, st);
            JSONObject resp = new JSONObject(true);
            resp.put("rewards", rewards);
            resp.put("playerDataDelta", CollabActivityHelper.wrapDelta(modified));
            return resp;
        }
    }

    @PostMapping(value = {"/battleStart"}, produces = {"application/json;charset=UTF-8"})
    public JSONObject battleStart(@RequestHeader(value = "secret", required = false) String secret,
                                  @RequestBody JSONObject body,
                                  HttpServletResponse response, HttpServletRequest request) {
        ArknightsApplication.LOGGER.info("[/" + ArknightsApplication.getIpAddr(request)
                + "] /activity/act24side/battleStart actId=" + (body == null ? null : body.getString("activityId")));
        return questController.BattleStart(secret, body, response, request);
    }

    @PostMapping(value = {"/battleFinish"}, produces = {"application/json;charset=UTF-8"})
    public JSONObject battleFinish(@RequestHeader(value = "secret", required = false) String secret,
                                   @RequestBody JSONObject body,
                                   HttpServletResponse response, HttpServletRequest request) {
        String actId = body == null ? null : body.getString("activityId");
        ArknightsApplication.LOGGER.info("[/" + ArknightsApplication.getIpAddr(request)
                + "] /activity/act24side/battleFinish actId=" + actId);

        JSONObject result = questController.BattleFinish(secret, body, response, request);
        JSONArray meldingRewards = new JSONArray();
        JSONArray firstMeldingRewards = new JSONArray();
        JSONArray mealMeldingRewards = new JSONArray();

        if (result != null && result.getIntValue("result") == 0) {
            List<Account> accounts = userDao.queryAccountBySecret(secret);
            if (accounts.size() == 1) {
                Long uid = accounts.get(0).getUid();
                synchronized (ArknightsApplication.userLock(uid)) {
                    List<Account> fresh = userDao.queryAccountBySecret(secret);
                    if (fresh != null && fresh.size() == 1) {
                        JSONObject userData = JSONObject.parseObject(fresh.get(0).getUser());
                        if (actId == null || actId.isEmpty()) {
                            actId = "act24side";
                        }
                        JSONObject st = CollabActivityHelper.getOrInitAct24Side(userData, actId);
                        JSONObject alchemy = CollabActivityHelper.ensureNode(st, "alchemy");
                        JSONObject itemStock = CollabActivityHelper.ensureNode(alchemy, "item");
                        JSONObject cfg = CollabActivityHelper.actConfig("TYPE_ACT24SIDE", actId);

                        // Determine stageId from playerDataDelta.modified.dungeon.stages
                        String stageId = null;
                        JSONObject pdd = result.getJSONObject("playerDataDelta");
                        JSONObject mod = pdd == null ? null : pdd.getJSONObject("modified");
                        if (mod != null && mod.getJSONObject("dungeon") != null
                                && mod.getJSONObject("dungeon").getJSONObject("stages") != null) {
                            for (String sid : mod.getJSONObject("dungeon").getJSONObject("stages").keySet()) {
                                if (sid.startsWith("act24side_") || sid.startsWith("act50side_")) {
                                    stageId = sid;
                                    break;
                                }
                            }
                        }

                        // Grant melding drops from meldingDropDict[stageId].displayRewards
                        if (cfg != null && stageId != null && cfg.getJSONObject("meldingDropDict") != null) {
                            JSONObject dropEntry = cfg.getJSONObject("meldingDropDict").getJSONObject(stageId);
                            JSONArray disp = dropEntry == null ? null : dropEntry.getJSONArray("displayRewards");
                            if (disp != null) {
                                Set<String> grantedNormal = new HashSet<>();
                                for (int i = 0; i < disp.size(); i++) {
                                    JSONObject d = disp.getJSONObject(i);
                                    if (d == null) continue;
                                    String mid = d.getString("id");
                                    String dt = d.getString("dropType");
                                    if (mid == null || mid.isEmpty()) continue;
                                    if ("COMPLETE".equalsIgnoreCase(dt) || "ONCE".equalsIgnoreCase(dt)) {
                                        if (result.getJSONArray("firstRewards") != null && !result.getJSONArray("firstRewards").isEmpty()) {
                                            itemStock.put(mid, itemStock.getIntValue(mid) + 10);
                                            firstMeldingRewards.add(CollabActivityHelper.itemBundle(mid, 10, "ACTIVITY_ITEM"));
                                        }
                                    } else if (grantedNormal.add(mid)) {
                                        int cnt = 5 + RNG.nextInt(6);
                                        itemStock.put(mid, itemStock.getIntValue(mid) + cnt);
                                        meldingRewards.add(CollabActivityHelper.itemBundle(mid, cnt, "ACTIVITY_ITEM"));
                                    }
                                }
                            }
                        }

                        // Consume active meal bonus drop if undigested
                        JSONObject meal = st.getJSONObject("meal");
                        if (meal != null && !meal.getBooleanValue("digested")) {
                            String mid = meal.getString("id");
                            if (mid != null && !mid.isEmpty() && cfg != null && cfg.getJSONObject("mealDataList") != null) {
                                JSONObject mdef = cfg.getJSONObject("mealDataList").getJSONObject(mid);
                                JSONObject rinfo = mdef == null ? null : mdef.getJSONObject("mealRewardItemInfo");
                                if (rinfo != null && rinfo.getString("id") != null) {
                                    String rid = rinfo.getString("id");
                                    int rcnt = Math.max(1, rinfo.getIntValue("count"));
                                    String rtype = rinfo.getString("type") == null ? "ACTIVITY_ITEM" : rinfo.getString("type");
                                    itemStock.put(rid, itemStock.getIntValue(rid) + rcnt);
                                    mealMeldingRewards.add(CollabActivityHelper.itemBundle(rid, rcnt, rtype));
                                }
                                meal.put("digested", true);
                            }
                        }

                        userDao.setUserData(uid, userData);
                        if (mod == null) {
                            mod = new JSONObject(true);
                            if (pdd == null) {
                                pdd = CollabActivityHelper.wrapDelta(mod);
                                result.put("playerDataDelta", pdd);
                            } else {
                                pdd.put("modified", mod);
                            }
                        }
                        CollabActivityHelper.putActivityDelta(mod, "TYPE_ACT24SIDE", actId, st);
                    }
                }
            }
        }

        if (result != null) {
            result.put("meldingRewards", meldingRewards);
            result.put("firstMeldingRewards", firstMeldingRewards);
            result.put("mealMeldingRewards", mealMeldingRewards);
        }
        return result;
    }
}
