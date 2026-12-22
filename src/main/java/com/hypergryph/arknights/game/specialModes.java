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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Special limited-time combat modes controller:
 *  - Trials for Navigator (/activity/bossRush/*)
 *  - Vector Breakthrough v2 (/activity/vecBreakV2/*)
 *  - Design of Strife (/activity/act42d0/*)
 *  - Interlocking Competition (/activity/interlock/*)
 */
@RestController
@RequestMapping("/activity")
public class specialModes {

    private static final Logger LOGGER = LogManager.getLogger();

    private static JSONObject emptyDelta() {
        JSONObject d = new JSONObject(true);
        d.put("modified", new JSONObject(true));
        d.put("deleted", new JSONObject(true));
        return d;
    }

    private static JSONObject battleStartBase() {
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

    private static JSONObject battleFinishBase() {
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
        out.put("playerDataDelta", emptyDelta());
        return out;
    }

    private static JSONObject ensureModeNode(JSONObject user, String type, String actId) {
        JSONObject activity = user.getJSONObject("activity");
        if (activity == null) {
            activity = new JSONObject(true);
            user.put("activity", activity);
        }
        JSONObject bucket = activity.getJSONObject(type);
        if (bucket == null) {
            bucket = new JSONObject(true);
            activity.put(type, bucket);
        }
        JSONObject node = bucket.getJSONObject(actId);
        if (node == null) {
            node = new JSONObject(true);
            bucket.put(actId, node);
        }
        return node;
    }

    private static JSONObject modActivityDelta(String type, String actId, JSONObject node) {
        JSONObject delta = emptyDelta();
        JSONObject actMod = new JSONObject(true);
        JSONObject typeMod = new JSONObject(true);
        typeMod.put(actId, node);
        actMod.put(type, typeMod);
        delta.getJSONObject("modified").put("activity", actMod);
        return delta;
    }

    // ───────────────────────── Trials for Navigator (BOSS_RUSH) ─────────────────────────

    @PostMapping(value = "/bossRush/battleStart", produces = "application/json;charset=UTF-8")
    public JSONObject bossRushStart(@RequestBody(required = false) JSONObject body, HttpServletRequest req) {
        LOGGER.info("[/{}] /activity/bossRush/battleStart {}", ArknightsApplication.getIpAddr(req), body == null ? "" : body.getString("stageId"));
        return battleStartBase();
    }

    @PostMapping(value = "/bossRush/battleFinish", produces = "application/json;charset=UTF-8")
    public JSONObject bossRushFinish(@RequestHeader(value = "secret", required = false) String secret,
                                     @RequestBody(required = false) JSONObject body,
                                     HttpServletRequest req) {
        LOGGER.info("[/{}] /activity/bossRush/battleFinish", ArknightsApplication.getIpAddr(req));
        JSONObject out = battleFinishBase();
        List<Account> accs = secret == null ? null : userDao.queryAccountBySecret(secret);
        if (accs != null && accs.size() == 1 && body != null) {
            String actId = body.getString("activityId");
            String stageId = body.getString("stageId");
            if (actId != null && !actId.isEmpty()) {
                Long uid = accs.get(0).getUid();
                synchronized (ArknightsApplication.userLock(uid)) {
                    List<Account> fresh = userDao.queryAccountByUid(uid);
                    JSONObject user = JSONObject.parseObject((fresh != null && !fresh.isEmpty() ? fresh.get(0) : accs.get(0)).getUser());
                    JSONObject node = ensureModeNode(user, "BOSS_RUSH", actId);
                    JSONObject stageMap = node.getJSONObject("stage");
                    if (stageMap == null) {
                        stageMap = new JSONObject(true);
                        node.put("stage", stageMap);
                    }
                    if (stageId != null && !stageId.isEmpty()) {
                        JSONObject st = stageMap.getJSONObject(stageId);
                        if (st == null) {
                            st = new JSONObject(true);
                            stageMap.put(stageId, st);
                        }
                        st.put("state", 3);
                        st.put("clearTimes", st.getIntValue("clearTimes") + 1);
                    }
                    quest.applyActivityUnlocks(user);
                    userDao.setUserData(uid, user);
                    out.put("playerDataDelta", modActivityDelta("BOSS_RUSH", actId, node));
                }
            }
        }
        return out;
    }

    @PostMapping(value = {"/bossRush/relicSelect", "/bossRush/relicUpgrade"}, produces = "application/json;charset=UTF-8")
    public JSONObject bossRushRelic(@RequestHeader(value = "secret", required = false) String secret,
                                    @RequestBody(required = false) JSONObject body,
                                    HttpServletRequest req) {
        LOGGER.info("[/{}] {}", ArknightsApplication.getIpAddr(req), req.getRequestURI());
        JSONObject out = new JSONObject(true);
        out.put("result", 0);
        out.put("playerDataDelta", emptyDelta());
        List<Account> accs = secret == null ? null : userDao.queryAccountBySecret(secret);
        if (accs != null && accs.size() == 1 && body != null) {
            String actId = body.getString("activityId");
            if (actId != null && !actId.isEmpty()) {
                Long uid = accs.get(0).getUid();
                synchronized (ArknightsApplication.userLock(uid)) {
                    List<Account> fresh = userDao.queryAccountByUid(uid);
                    JSONObject user = JSONObject.parseObject((fresh != null && !fresh.isEmpty() ? fresh.get(0) : accs.get(0)).getUser());
                    JSONObject node = ensureModeNode(user, "BOSS_RUSH", actId);
                    JSONObject relic = node.getJSONObject("relic");
                    if (relic == null) {
                        relic = new JSONObject(true);
                        node.put("relic", relic);
                    }
                    if (body.containsKey("relicId")) {
                        relic.put("select", body.getString("relicId"));
                    }
                    userDao.setUserData(uid, user);
                    out.put("playerDataDelta", modActivityDelta("BOSS_RUSH", actId, node));
                }
            }
        }
        return out;
    }

    // ───────────────────────── Vector Breakthrough v2 (VEC_BREAK_V2) ─────────────────────────

    @PostMapping(value = {"/vecBreakV2/battleStart", "/vecBreakV2/defendBattleStart"}, produces = "application/json;charset=UTF-8")
    public JSONObject vecBreakStart(@RequestBody(required = false) JSONObject body, HttpServletRequest req) {
        LOGGER.info("[/{}] {}", ArknightsApplication.getIpAddr(req), req.getRequestURI());
        return battleStartBase();
    }

    @PostMapping(value = {"/vecBreakV2/battleFinish", "/vecBreakV2/defendBattleFinish"}, produces = "application/json;charset=UTF-8")
    public JSONObject vecBreakFinish(@RequestHeader(value = "secret", required = false) String secret,
                                     @RequestBody(required = false) JSONObject body,
                                     HttpServletRequest req) {
        LOGGER.info("[/{}] {}", ArknightsApplication.getIpAddr(req), req.getRequestURI());
        JSONObject out = battleFinishBase();
        List<Account> accs = secret == null ? null : userDao.queryAccountBySecret(secret);
        if (accs != null && accs.size() == 1 && body != null) {
            String actId = body.getString("activityId");
            if (actId != null && !actId.isEmpty()) {
                Long uid = accs.get(0).getUid();
                synchronized (ArknightsApplication.userLock(uid)) {
                    List<Account> fresh = userDao.queryAccountByUid(uid);
                    JSONObject user = JSONObject.parseObject((fresh != null && !fresh.isEmpty() ? fresh.get(0) : accs.get(0)).getUser());
                    JSONObject node = ensureModeNode(user, "VEC_BREAK_V2", actId);
                    String stageId = body.getString("stageId");
                    if (stageId != null && !stageId.isEmpty()) {
                        JSONObject stages = node.getJSONObject("stages");
                        if (stages == null) {
                            stages = new JSONObject(true);
                            node.put("stages", stages);
                        }
                        JSONObject st = new JSONObject(true);
                        st.put("state", 3);
                        stages.put(stageId, st);
                    }
                    quest.applyActivityUnlocks(user);
                    userDao.setUserData(uid, user);
                    out.put("playerDataDelta", modActivityDelta("VEC_BREAK_V2", actId, node));
                }
            }
        }
        return out;
    }

    @PostMapping(value = {"/vecBreakV2/changeBuffList", "/vecBreakV2/setDefend"}, produces = "application/json;charset=UTF-8")
    public JSONObject vecBreakConfig(@RequestHeader(value = "secret", required = false) String secret,
                                     @RequestBody(required = false) JSONObject body,
                                     HttpServletRequest req) {
        LOGGER.info("[/{}] {}", ArknightsApplication.getIpAddr(req), req.getRequestURI());
        JSONObject out = new JSONObject(true);
        out.put("result", 0);
        out.put("playerDataDelta", emptyDelta());
        List<Account> accs = secret == null ? null : userDao.queryAccountBySecret(secret);
        if (accs != null && accs.size() == 1 && body != null && body.getString("activityId") != null) {
            String actId = body.getString("activityId");
            Long uid = accs.get(0).getUid();
            synchronized (ArknightsApplication.userLock(uid)) {
                List<Account> fresh = userDao.queryAccountByUid(uid);
                JSONObject user = JSONObject.parseObject((fresh != null && !fresh.isEmpty() ? fresh.get(0) : accs.get(0)).getUser());
                JSONObject node = ensureModeNode(user, "VEC_BREAK_V2", actId);
                if (body.containsKey("buffList")) {
                    node.put("buffs", body.getJSONArray("buffList"));
                }
                if (body.containsKey("defend")) {
                    node.put("defend", body.get("defend"));
                }
                userDao.setUserData(uid, user);
                out.put("playerDataDelta", modActivityDelta("VEC_BREAK_V2", actId, node));
            }
        }
        return out;
    }

    // ───────────────────────── Design of Strife (act42d0) ─────────────────────────

    @PostMapping(value = {"/act42d0/battleStart", "/act42d0/challengeStart"}, produces = "application/json;charset=UTF-8")
    public JSONObject act42d0Start(HttpServletRequest req) {
        LOGGER.info("[/{}] {}", ArknightsApplication.getIpAddr(req), req.getRequestURI());
        return battleStartBase();
    }

    @PostMapping(value = {"/act42d0/battleFinish", "/act42d0/challengeFinish"}, produces = "application/json;charset=UTF-8")
    public JSONObject act42d0Finish(@RequestHeader(value = "secret", required = false) String secret,
                                    @RequestBody(required = false) JSONObject body,
                                    HttpServletRequest req) {
        LOGGER.info("[/{}] {}", ArknightsApplication.getIpAddr(req), req.getRequestURI());
        JSONObject out = battleFinishBase();
        List<Account> accs = secret == null ? null : userDao.queryAccountBySecret(secret);
        if (accs != null && accs.size() == 1 && body != null) {
            Long uid = accs.get(0).getUid();
            synchronized (ArknightsApplication.userLock(uid)) {
                List<Account> fresh = userDao.queryAccountByUid(uid);
                JSONObject user = JSONObject.parseObject((fresh != null && !fresh.isEmpty() ? fresh.get(0) : accs.get(0)).getUser());
                JSONObject node = ensureModeNode(user, "TYPE_ACT42D0", "act42d0");
                String stageId = body.getString("stageId");
                if (stageId != null && !stageId.isEmpty()) {
                    JSONObject stages = node.getJSONObject("stages");
                    if (stages == null) {
                        stages = new JSONObject(true);
                        node.put("stages", stages);
                    }
                    JSONObject st = new JSONObject(true);
                    st.put("state", 3);
                    stages.put(stageId, st);
                }
                userDao.setUserData(uid, user);
                out.put("playerDataDelta", modActivityDelta("TYPE_ACT42D0", "act42d0", node));
            }
        }
        return out;
    }

    @PostMapping(value = "/act42d0/recvMilestone", produces = "application/json;charset=UTF-8")
    public JSONObject act42d0Milestone(HttpServletRequest req) {
        LOGGER.info("[/{}] /activity/act42d0/recvMilestone", ArknightsApplication.getIpAddr(req));
        JSONObject out = new JSONObject(true);
        out.put("result", 0);
        out.put("items", new JSONArray());
        out.put("playerDataDelta", emptyDelta());
        return out;
    }

    // ───────────────────────── Interlocking Competition (act1lock) ─────────────────────────

    @PostMapping(value = {"/interlock/battleStart", "/interlock/finalBattleStart"}, produces = "application/json;charset=UTF-8")
    public JSONObject interlockStart(HttpServletRequest req) {
        LOGGER.info("[/{}] {}", ArknightsApplication.getIpAddr(req), req.getRequestURI());
        return battleStartBase();
    }

    @PostMapping(value = {"/interlock/battleFinish", "/interlock/finalBattleFinish"}, produces = "application/json;charset=UTF-8")
    public JSONObject interlockFinish(@RequestHeader(value = "secret", required = false) String secret,
                                      @RequestBody(required = false) JSONObject body,
                                      HttpServletRequest req) {
        LOGGER.info("[/{}] {}", ArknightsApplication.getIpAddr(req), req.getRequestURI());
        JSONObject out = battleFinishBase();
        List<Account> accs = secret == null ? null : userDao.queryAccountBySecret(secret);
        if (accs != null && accs.size() == 1 && body != null) {
            String actId = body.containsKey("activityId") ? body.getString("activityId") : "act1lock";
            Long uid = accs.get(0).getUid();
            synchronized (ArknightsApplication.userLock(uid)) {
                List<Account> fresh = userDao.queryAccountByUid(uid);
                JSONObject user = JSONObject.parseObject((fresh != null && !fresh.isEmpty() ? fresh.get(0) : accs.get(0)).getUser());
                JSONObject node = ensureModeNode(user, "INTERLOCK", actId);
                String stageId = body.getString("stageId");
                if (stageId != null && !stageId.isEmpty()) {
                    JSONObject stages = node.getJSONObject("stages");
                    if (stages == null) {
                        stages = new JSONObject(true);
                        node.put("stages", stages);
                    }
                    JSONObject st = new JSONObject(true);
                    st.put("state", 3);
                    stages.put(stageId, st);
                }
                quest.applyActivityUnlocks(user);
                userDao.setUserData(uid, user);
                out.put("playerDataDelta", modActivityDelta("INTERLOCK", actId, node));
            }
        }
        return out;
    }

    @PostMapping(value = {"/interlock/setSquad", "/interlock/setDefend", "/interlock/refreshSquad",
            "/interlock/milestone", "/interlock/milestoneBatch"}, produces = "application/json;charset=UTF-8")
    public JSONObject interlockMisc(HttpServletRequest req) {
        LOGGER.info("[/{}] {}", ArknightsApplication.getIpAddr(req), req.getRequestURI());
        JSONObject out = new JSONObject(true);
        out.put("result", 0);
        out.put("items", new JSONArray());
        out.put("playerDataDelta", emptyDelta());
        return out;
    }

    // ───────────────────────── Visual Museum / Arcade, Football, HalfIdle, ArkHub, Act1DP ─────────────────────────

    @PostMapping(value = {
            "/arcade/battleStart", "/football/battleStart", "/act1dp/battleStart",
            "/act1vhalfidle/battleStart", "/enemyDuel/singleBattleStart", "/enemyDuel/multiBattleStart",
            "/multiplayerV3/battleStart", "/multiplayerV3/guideBattleStart"
    }, produces = "application/json;charset=UTF-8")
    public JSONObject genericSpecialBattleStart(HttpServletRequest req) {
        LOGGER.info("[/{}] {}", ArknightsApplication.getIpAddr(req), req.getRequestURI());
        return battleStartBase();
    }

    @PostMapping(value = {
            "/arcade/battleFinish", "/football/battleFinish", "/act1dp/battleFinish",
            "/act1vhalfidle/battleFinish", "/enemyDuel/singleBattleFinish", "/enemyDuel/multiBattleFinish",
            "/multiplayerV3/battleFinish", "/multiplayerV3/guideBattleFinish"
    }, produces = "application/json;charset=UTF-8")
    public JSONObject genericSpecialBattleFinish(@RequestHeader(value = "secret", required = false) String secret,
                                                 @RequestBody(required = false) JSONObject body,
                                                 HttpServletRequest req) {
        LOGGER.info("[/{}] {}", ArknightsApplication.getIpAddr(req), req.getRequestURI());
        JSONObject out = battleFinishBase();
        List<Account> accs = secret == null ? null : userDao.queryAccountBySecret(secret);
        if (accs != null && accs.size() == 1) {
            Long uid = accs.get(0).getUid();
            synchronized (ArknightsApplication.userLock(uid)) {
                List<Account> fresh = userDao.queryAccountByUid(uid);
                JSONObject user = JSONObject.parseObject((fresh != null && !fresh.isEmpty() ? fresh.get(0) : accs.get(0)).getUser());
                quest.applyActivityUnlocks(user);
                userDao.setUserData(uid, user);
            }
        }
        return out;
    }

    @PostMapping(value = {
            "/act1vhalfidle/evolveChar", "/act1vhalfidle/harvest", "/act1vhalfidle/recruitDirect",
            "/act1vhalfidle/recruitNormal", "/act1vhalfidle/refreshProduct", "/act1vhalfidle/replaceRate",
            "/act1vhalfidle/setAssistChar", "/act1vhalfidle/unlockTech", "/act1vhalfidle/upgradeChar",
            "/act1vhalfidle/upgradeSkill",
            "/arkhub/enterHall", "/arkhub/syncInfo", "/arkhub/setSquad", "/arkhub/setSecretary",
            "/arkhub/getFriendUidList", "/arkhub/getPixelArt", "/arkhub/savePixelArt", "/arkhub/report",
            "/enemyDuel/createTeam", "/enemyDuel/joinTeam", "/enemyDuel/startMatch", "/enemyDuel/queryMatch",
            "/multiplayerV3/getInfo", "/multiplayerV3/createTeam", "/multiplayerV3/joinTeam",
            "/multiplayerV3/startMatch", "/multiplayerV3/queryMatch", "/multiplayerV3/setSquads",
            "/multiplayerV3/setBuff", "/multiplayerV3/unlockBuff", "/multiplayerV3/changePhoto",
            "/multiplayerV3/changeTitle", "/multiplayerV3/commitAlbum", "/multiplayerV3/settleLike",
            "/multiplayerV3/report"
    }, produces = "application/json;charset=UTF-8")
    public JSONObject genericSpecialMisc(HttpServletRequest req) {
        LOGGER.info("[/{}] {}", ArknightsApplication.getIpAddr(req), req.getRequestURI());
        JSONObject out = new JSONObject(true);
        out.put("result", 0);
        out.put("items", new JSONArray());
        out.put("friendUidList", new JSONArray());
        out.put("playerDataDelta", emptyDelta());
        return out;
    }
}
