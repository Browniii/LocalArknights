package com.hypergryph.arknights.game;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.dao.userDao;
import com.hypergryph.arknights.core.function.StoryAtlasHelper;
import com.hypergryph.arknights.core.pojo.Account;
import com.hypergryph.arknights.game.sandbox.SandboxV2Engine;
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
 * Reclamation Algorithm requests of Tales Within the Sand (sandbox_1) that {@link sandboxPerm} and its engine
 * don't know. The engine plays the practice game; these only save simple choices or answer without giving anything,
 * so the game goes on instead of showing an error.
 */
@RestController
@RequestMapping("/sandboxPerm")
public class sandboxRest {

    private static final Logger LOGGER = LogManager.getLogger();

    private static JSONObject emptyDelta() {
        JSONObject d = new JSONObject(true);
        d.put("modified", new JSONObject(true));
        d.put("deleted", new JSONObject(true));
        return d;
    }

    private static JSONObject withUser(String secret, HttpServletRequest req, UserWork work) {
        if (sandboxPerm.TEST_USER_PROVIDER != null && secret != null) {
            JSONObject user = sandboxPerm.TEST_USER_PROVIDER.apply(secret);
            if (user != null) {
                return work.run(1L, user, sandboxPerm.ensureSandboxPerm(user), StoryAtlasHelper.isGlobalRequest(req));
            }
        }
        List<Account> accs = secret == null ? null : userDao.queryAccountBySecret(secret);
        if (accs == null || accs.size() != 1) {
            JSONObject out = new JSONObject(true);
            out.put("result", 0);
            out.put("playerDataDelta", emptyDelta());
            return out;
        }
        Long uid = accs.get(0).getUid();
        synchronized (ArknightsApplication.userLock(uid)) {
            List<Account> fresh = userDao.queryAccountByUid(uid);
            JSONObject user = JSONObject.parseObject((fresh != null && !fresh.isEmpty() ? fresh.get(0) : accs.get(0)).getUser());
            JSONObject out = work.run(uid, user, sandboxPerm.ensureSandboxPerm(user), StoryAtlasHelper.isGlobalRequest(req));
            userDao.setUserData(uid, user);
            return out;
        }
    }

    @FunctionalInterface
    private interface UserWork {
        JSONObject run(Long uid, JSONObject user, JSONObject sp, boolean isGlobal);
    }

    private static JSONObject okDelta(JSONObject user, JSONObject sp) {
        JSONObject state = new JSONObject(true);
        state.put("sandbox_1", SandboxV2Engine.stateOf(sp));
        JSONObject tpl = new JSONObject(true);
        tpl.put(SandboxV2Engine.TEMPLATE, state);
        JSONObject perm = new JSONObject(true);
        perm.put("template", tpl);
        JSONObject delta = emptyDelta();
        delta.getJSONObject("modified").put("sandboxPerm", perm);
        JSONObject out = new JSONObject(true);
        out.put("result", 0);
        out.put("playerDataDelta", delta);
        return out;
    }

    @PostMapping(value = "/sandboxV2/monthBattleStart", produces = "application/json;charset=UTF-8")
    public JSONObject v2MonthBattleStart(HttpServletRequest req) {
        LOGGER.info("[/{}] /sandboxPerm/sandboxV2/monthBattleStart", ArknightsApplication.getIpAddr(req));
        JSONObject out = new JSONObject(true);
        out.put("result", 0);
        out.put("battleId", UUID.randomUUID().toString());
        out.put("extraRunes", new JSONArray());
        out.put("playerDataDelta", emptyDelta());
        return out;
    }

    @PostMapping(value = "/sandboxV2/monthBattleFinish", produces = "application/json;charset=UTF-8")
    public JSONObject v2MonthBattleFinish(@RequestHeader(value = "secret", required = false) String secret,
                                          @RequestBody(required = false) JSONObject body,
                                          HttpServletRequest req) {
        LOGGER.info("[/{}] /sandboxPerm/sandboxV2/monthBattleFinish", ArknightsApplication.getIpAddr(req));
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject out = okDelta(user, sp);
            out.put("success", true);
            out.put("enemyRushCount", 0);
            out.put("firstPass", false);
            return out;
        });
    }

    @PostMapping(value = "/sandboxV2/racing/register", produces = "application/json;charset=UTF-8")
    public JSONObject v2RacingRegister(@RequestHeader(value = "secret", required = false) String secret,
                                       @RequestBody(required = false) JSONObject body,
                                       HttpServletRequest req) {
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject out = okDelta(user, sp);
            out.put("name", new JSONObject(true).fluentPut("prefix", "").fluentPut("suffix", ""));
            return out;
        });
    }

    @PostMapping(value = "/sandboxV2/racing/learnTalent", produces = "application/json;charset=UTF-8")
    public JSONObject v2RacingLearnTalent(@RequestHeader(value = "secret", required = false) String secret,
                                          @RequestBody(required = false) JSONObject body,
                                          HttpServletRequest req) {
        int instId = body == null ? 0 : body.getIntValue("instId");
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject out = okDelta(user, sp);
            out.put("instId", instId);
            out.put("talent", "");
            return out;
        });
    }

    @PostMapping(value = "/sandboxV2/racing/saveMark", produces = "application/json;charset=UTF-8")
    public JSONObject v2RacingSaveMark(@RequestHeader(value = "secret", required = false) String secret,
                                       @RequestBody(required = false) JSONObject body,
                                       HttpServletRequest req) {
        int instId = body == null ? 0 : body.getIntValue("instId");
        int mark = body == null ? 0 : body.getIntValue("mark");
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject out = okDelta(user, sp);
            out.put("instId", instId);
            out.put("mark", mark);
            return out;
        });
    }

    @PostMapping(value = "/sandboxV2/setSquad", produces = "application/json;charset=UTF-8")
    public JSONObject v2SetSquad(@RequestHeader(value = "secret", required = false) String secret,
                                 @RequestBody(required = false) JSONObject body,
                                 HttpServletRequest req) {
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject s1 = SandboxV2Engine.stateOf(sp);
            JSONArray squads = s1.getJSONObject("troop").getJSONArray("squad");
            int idx = body == null ? 0 : Math.max(0, body.getIntValue("index"));
            while (squads.size() <= idx) {
                squads.add(new JSONObject(true).fluentPut("slots", new JSONArray()).fluentPut("tools", new JSONArray()));
            }
            JSONObject sq = squads.getJSONObject(idx);
            if (body != null && body.getJSONArray("slots") != null) sq.put("slots", body.getJSONArray("slots"));
            if (body != null && body.getJSONArray("tools") != null) sq.put("tools", body.getJSONArray("tools"));
            return okDelta(user, sp);
        });
    }

    @PostMapping(value = "/sandboxV2/startMission", produces = "application/json;charset=UTF-8")
    public JSONObject v2StartMission(@RequestHeader(value = "secret", required = false) String secret,
                                     @RequestBody(required = false) JSONObject body,
                                     HttpServletRequest req) {
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject out = okDelta(user, sp);
            out.put("finish", true);
            return out;
        });
    }

    @PostMapping(value = "/sandboxV2/baseUpgrade", produces = "application/json;charset=UTF-8")
    public JSONObject v2BaseUpgrade(@RequestHeader(value = "secret", required = false) String secret,
                                    @RequestBody(required = false) JSONObject body,
                                    HttpServletRequest req) {
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject s1 = SandboxV2Engine.stateOf(sp);
            JSONObject base = s1.getJSONObject("base");
            int nextLv = base.getIntValue("baseLv") + 1;
            base.put("baseLv", nextLv);
            if (nextLv >= 2) {
                base.put("portableUnlock", true);
                base.put("outpostUnlock", true);
            }
            return okDelta(user, sp);
        });
    }

    @PostMapping(value = "/sandboxV2/unlockTech", produces = "application/json;charset=UTF-8")
    public JSONObject v2UnlockTech(@RequestHeader(value = "secret", required = false) String secret,
                                   @RequestBody(required = false) JSONObject body,
                                   HttpServletRequest req) {
        String techId = body == null ? "" : String.valueOf(body.getOrDefault("techId", ""));
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject s1 = SandboxV2Engine.stateOf(sp);
            JSONArray ul = s1.getJSONObject("tech").getJSONArray("unlock");
            if (!techId.isEmpty() && !ul.contains(techId)) ul.add(techId);
            return okDelta(user, sp);
        });
    }

    @PostMapping(value = "/sandboxV2/switchMode", produces = "application/json;charset=UTF-8")
    public JSONObject v2SwitchMode(@RequestHeader(value = "secret", required = false) String secret,
                                   @RequestBody(required = false) JSONObject body,
                                   HttpServletRequest req) {
        int mode = body == null ? 0 : body.getIntValue("mode");
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            SandboxV2Engine.stateOf(sp).getJSONObject("status").put("mode", mode);
            return okDelta(user, sp);
        });
    }

    @PostMapping(value = "/sandboxV2/discardAp", produces = "application/json;charset=UTF-8")
    public JSONObject v2DiscardAp(@RequestHeader(value = "secret", required = false) String secret,
                                  HttpServletRequest req) {
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            SandboxV2Engine.stateOf(sp).getJSONObject("main").getJSONObject("game").put("ap", 0);
            return okDelta(user, sp);
        });
    }

    @PostMapping(value = "/sandboxV2/setSupply", produces = "application/json;charset=UTF-8")
    public JSONObject v2SetSupply(@RequestHeader(value = "secret", required = false) String secret,
                                  @RequestBody(required = false) JSONObject body,
                                  HttpServletRequest req) {
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONArray chars = body == null ? null : body.getJSONArray("charList");
            if (chars != null) SandboxV2Engine.stateOf(sp).getJSONObject("supply").put("char", chars);
            return okDelta(user, sp);
        });
    }

    @PostMapping(value = "/sandboxV2/removeSupply", produces = "application/json;charset=UTF-8")
    public JSONObject v2RemoveSupply(@RequestHeader(value = "secret", required = false) String secret,
                                     @RequestBody(required = false) JSONObject body,
                                     HttpServletRequest req) {
        int charInstId = body == null ? -1 : body.getIntValue("charInstId");
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONArray chars = SandboxV2Engine.stateOf(sp).getJSONObject("supply").getJSONArray("char");
            if (chars != null) chars.removeIf(x -> String.valueOf(x).equals(String.valueOf(charInstId)));
            return okDelta(user, sp);
        });
    }

    @PostMapping(value = "/sandboxV2/getChallengeReward", produces = "application/json;charset=UTF-8")
    public JSONObject v2GetChallengeReward(@RequestHeader(value = "secret", required = false) String secret,
                                           @RequestBody(required = false) JSONObject body,
                                           HttpServletRequest req) {
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject out = okDelta(user, sp);
            out.put("items", new JSONArray());
            return out;
        });
    }

    @PostMapping(value = {
            "/sandboxV2/load", "/sandboxV2/settleDay", "/sandboxV2/eatFood",
            "/sandboxV2/enterChallenge", "/sandboxV2/exitChallenge", "/sandboxV2/settleChallenge",
            "/sandboxV2/riftClose", "/sandboxV2/riftCreate", "/sandboxV2/riftSetDifficulty",
            "/sandboxV2/riftSetTeam", "/sandboxV2/riftSettle",
            "/sandboxV2/racing/release"
    }, produces = "application/json;charset=UTF-8")
    public JSONObject v2EmptyAck(@RequestHeader(value = "secret", required = false) String secret,
                                 @RequestBody(required = false) JSONObject body,
                                 HttpServletRequest req) {
        LOGGER.info("[/{}] {}", ArknightsApplication.getIpAddr(req), req.getRequestURI());
        return withUser(secret, req, (uid, user, sp, isGlobal) -> okDelta(user, sp));
    }

    @PostMapping(value = "/sandboxV2/racing/battleStart", produces = "application/json;charset=UTF-8")
    public JSONObject v2RacingBattleStart(@RequestBody(required = false) JSONObject body, HttpServletRequest req) {
        int instId = body == null ? 1 : body.getIntValue("instId");
        LOGGER.info("[/{}] /sandboxPerm/sandboxV2/racing/battleStart instId={}", ArknightsApplication.getIpAddr(req), instId);
        JSONObject myRacer = new JSONObject(true);
        myRacer.put("inst", instId);
        myRacer.put("id", "");
        myRacer.put("attrib", new JSONArray());
        JSONObject skill = new JSONObject(true);
        skill.put("born", new JSONArray());
        skill.put("learned", new JSONArray());
        myRacer.put("skill", skill);
        JSONObject out = new JSONObject(true);
        out.put("result", 0);
        out.put("battleId", UUID.randomUUID().toString());
        out.put("myRacer", myRacer);
        out.put("racers", new JSONArray());
        out.put("extraRunes", new JSONArray());
        out.put("playerDataDelta", emptyDelta());
        return out;
    }

    @PostMapping(value = "/sandboxV2/racing/battleFinish", produces = "application/json;charset=UTF-8")
    public JSONObject v2RacingBattleFinish(@RequestHeader(value = "secret", required = false) String secret,
                                           @RequestBody(required = false) JSONObject body,
                                           HttpServletRequest req) {
        LOGGER.info("[/{}] /sandboxPerm/sandboxV2/racing/battleFinish", ArknightsApplication.getIpAddr(req));
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject myRacer = new JSONObject(true);
            myRacer.put("inst", 1);
            myRacer.put("id", "");
            myRacer.put("name", new JSONObject(true).fluentPut("prefix", "").fluentPut("suffix", ""));
            myRacer.put("time", 10000);
            JSONObject out = okDelta(user, sp);
            out.put("giveUp", false);
            out.put("myRacer", myRacer);
            out.put("myMedalId", "");
            out.put("rankList", new JSONArray());
            out.put("isNewBest", false);
            out.put("bestTime", 10000);
            out.put("rewards", new JSONArray());
            return out;
        });
    }

    /** Not built yet: these answer in the shape the game expects, but take and give nothing. */
    @PostMapping(value = {"/sandboxV2/alchemy", "/sandboxV2/shopBuy", "/sandboxV2/cook"}, produces = "application/json;charset=UTF-8")
    public JSONObject v2NothingMade(@RequestHeader(value = "secret", required = false) String secret,
                                    @RequestBody(required = false) JSONObject body,
                                    HttpServletRequest req) {
        LOGGER.info("[/{}] {} (not built)", ArknightsApplication.getIpAddr(req), req.getRequestURI());
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject out = okDelta(user, sp);
            if (req.getRequestURI().endsWith("/cook")) {
                out.put("instId", "");
                out.put("food", new JSONObject(true).fluentPut("id", "sandbox_1_food_0")
                        .fluentPut("sub", new JSONArray()).fluentPut("count", 0));
                out.put("newBook", false);
            } else {
                out.put("item", new JSONObject(true).fluentPut("id", "sandbox_1_gold").fluentPut("count", 0));
            }
            return out;
        });
    }
}
