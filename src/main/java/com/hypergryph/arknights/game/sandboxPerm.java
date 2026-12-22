package com.hypergryph.arknights.game;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.dao.userDao;
import com.hypergryph.arknights.core.function.StoryAtlasHelper;
import com.hypergryph.arknights.core.pojo.Account;
import java.util.ArrayList;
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
 * Full IL2CPP-verified Reclamation Algorithm (sandboxPerm) controller for:
 *  - sandbox_1 (SANDBOX_V2 — Tales Within the Sand / 沙洲遗闻)
 *  - sandbox_2 (SANDBOX_V3 — Relaunch Anchor / 重启锚点)
 *
 * Covers all 69 client endpoints extracted from CN & EN global-metadata.dat,
 * with exact Request/Response DTO fields, valid initial V2/V3 state transitions,
 * and all 5 Story Atlas RA progression triggers (RA1-ENTRY, RA1 Reward, RA1-END-1,
 * RA2-END-3, RA2-END-4) granting all 9 RA operators (+ linked companions).
 */
@RestController
@RequestMapping("/sandboxPerm")
public class sandboxPerm {

    private static final Logger LOGGER = LogManager.getLogger();

    private static JSONObject emptyDelta() {
        JSONObject d = new JSONObject(true);
        d.put("modified", new JSONObject(true));
        d.put("deleted", new JSONObject(true));
        return d;
    }

    private static JSONObject defaultSandboxPerm() {
        if (ArknightsApplication.DefaultSyncData != null) {
            JSONObject def = ArknightsApplication.DefaultSyncData.getJSONObject("sandboxPerm");
            if (def != null) {
                return JSONObject.parseObject(def.toJSONString());
            }
        }
        return new JSONObject(true);
    }

    public static JSONObject ensureSandboxPerm(JSONObject user) {
        JSONObject def = defaultSandboxPerm();
        JSONObject sp = user.getJSONObject("sandboxPerm");
        if (sp == null) {
            sp = def;
            user.put("sandboxPerm", sp);
        }
        if (!sp.containsKey("topic")) sp.put("topic", "sandbox_1");
        if (!sp.containsKey("loadTs")) sp.put("loadTs", ArknightsApplication.getTimestamp());
        if (!sp.containsKey("pin")) sp.put("pin", "");
        if (!sp.containsKey("isClose")) sp.put("isClose", false);
        if (sp.getJSONObject("summary") == null) sp.put("summary", new JSONObject(true));
        if (sp.getJSONObject("template") == null) sp.put("template", new JSONObject(true));

        // Backfill SANDBOX_V2 & SANDBOX_V3 templates and summaries from DefaultSyncData if missing
        JSONObject defSum = def.getJSONObject("summary");
        JSONObject sum = sp.getJSONObject("summary");
        if (defSum != null) {
            for (String k : defSum.keySet()) {
                if (!sum.containsKey(k)) {
                    sum.put(k, JSONObject.parseObject(defSum.getJSONObject(k).toJSONString()));
                }
            }
        }
        JSONObject defTpl = def.getJSONObject("template");
        JSONObject tpl = sp.getJSONObject("template");
        if (defTpl != null) {
            for (String k : defTpl.keySet()) {
                if (!tpl.containsKey(k)) {
                    tpl.put(k, JSONObject.parseObject(defTpl.getJSONObject(k).toJSONString()));
                }
            }
        }
        ensureV2Summary(sp);
        ensureV2Template(sp);
        ensureV3Summary(sp);
        ensureV3Template(sp);
        return sp;
    }

    private static JSONObject ensureV2Summary(JSONObject sp) {
        JSONObject summary = sp.getJSONObject("summary");
        JSONObject v2 = summary.getJSONObject("SANDBOX_V2");
        if (v2 == null) {
            v2 = new JSONObject(true);
            summary.put("SANDBOX_V2", v2);
        }
        JSONObject s1 = v2.getJSONObject("sandbox_1");
        if (s1 == null) {
            s1 = new JSONObject(true);
            s1.put("day", 0);
            s1.put("inChallenge", false);
            s1.put("seasonType", 0);
            v2.put("sandbox_1", s1);
        }
        return s1;
    }

    private static JSONObject ensureV2Template(JSONObject sp) {
        JSONObject tpl = sp.getJSONObject("template");
        JSONObject v2 = tpl.getJSONObject("SANDBOX_V2");
        if (v2 == null) {
            v2 = new JSONObject(true);
            tpl.put("SANDBOX_V2", v2);
        }
        JSONObject s1 = v2.getJSONObject("sandbox_1");
        if (s1 == null) {
            s1 = new JSONObject(true);
            v2.put("sandbox_1", s1);
        }
        if (s1.getJSONObject("status") == null) {
            JSONObject st = new JSONObject(true);
            st.put("ver", 3);
            st.put("state", 0);
            st.put("ts", 0);
            st.put("isRift", false);
            st.put("isGuide", false);
            st.put("isChallenge", false);
            st.put("mode", 0);
            s1.put("status", st);
        }
        if (s1.getJSONObject("base") == null) {
            JSONObject base = new JSONObject(true);
            base.put("baseLv", 1);
            base.put("upgradeProgress", new JSONArray());
            base.put("trapLimit", new JSONObject(true));
            base.put("portableUnlock", false);
            base.put("outpostUnlock", false);
            base.put("repairDiscount", 0);
            base.put("bossKill", new JSONArray());
            s1.put("base", base);
        }
        if (s1.getJSONObject("main") == null) {
            JSONObject main = new JSONObject(true);
            JSONObject game = new JSONObject(true);
            game.put("mapId", "");
            game.put("day", 0);
            game.put("maxDay", 3);
            game.put("ap", 2);
            game.put("maxAp", 2);
            main.put("game", game);
            JSONObject map = new JSONObject(true);
            JSONObject season = new JSONObject(true);
            season.put("type", 0);
            season.put("remain", 18);
            season.put("total", 18);
            map.put("season", season);
            map.put("zone", new JSONObject(true));
            map.put("node", new JSONObject(true));
            main.put("map", map);
            JSONObject stage = new JSONObject(true);
            stage.put("node", new JSONObject(true));
            main.put("stage", stage);
            JSONObject enemy = new JSONObject(true);
            enemy.put("enemyRush", new JSONObject(true));
            enemy.put("rareAnimal", new JSONObject(true));
            main.put("enemy", enemy);
            JSONObject npc = new JSONObject(true);
            npc.put("node", new JSONObject(true));
            npc.put("favor", new JSONObject(true));
            main.put("npc", npc);
            JSONObject report = new JSONObject(true);
            report.put("settle", null);
            report.put("daily", null);
            main.put("report", report);
            JSONObject ev = new JSONObject(true);
            ev.put("node", new JSONObject(true));
            ev.put("effect", new JSONArray());
            main.put("event", ev);
            s1.put("main", main);
        }
        if (s1.getJSONObject("troop") == null) {
            JSONObject tr = new JSONObject(true);
            tr.put("food", new JSONObject(true));
            tr.put("squad", new JSONArray());
            tr.put("usedChar", new JSONArray());
            s1.put("troop", tr);
        }
        if (s1.getJSONObject("cook") == null) {
            JSONObject ck = new JSONObject(true);
            ck.put("drink", 20);
            ck.put("extraDrink", 0);
            ck.put("book", new JSONObject(true));
            ck.put("food", new JSONObject(true));
            s1.put("cook", ck);
        }
        if (s1.getJSONObject("bag") == null) {
            JSONObject bag = new JSONObject(true);
            bag.put("material", new JSONObject(true));
            bag.put("craft", new JSONArray());
            s1.put("bag", bag);
        }
        if (s1.getJSONObject("build") == null) {
            JSONObject bld = new JSONObject(true);
            bld.put("book", new JSONObject(true));
            bld.put("building", new JSONObject(true));
            bld.put("tactical", new JSONObject(true));
            bld.put("animal", new JSONObject(true));
            s1.put("build", bld);
        }
        if (s1.getJSONObject("tech") == null) {
            JSONObject tech = new JSONObject(true);
            tech.put("token", 0);
            tech.put("cent", 0);
            tech.put("unlock", new JSONArray());
            s1.put("tech", tech);
        }
        if (s1.getJSONObject("supply") == null) {
            JSONObject sup = new JSONObject(true);
            sup.put("unlock", false);
            sup.put("enable", false);
            sup.put("slotCnt", 0);
            sup.put("char", new JSONArray());
            s1.put("supply", sup);
        }
        if (s1.getJSONObject("archive") == null) {
            JSONObject arc = new JSONObject(true);
            arc.put("save", new JSONArray());
            arc.put("nextLoadTs", 0);
            arc.put("loadTimes", 0);
            arc.put("loadTs", 0);
            s1.put("archive", arc);
        }
        if (s1.getJSONObject("riftInfo") == null) {
            JSONObject ri = new JSONObject(true);
            ri.put("isUnlocked", true);
            ri.put("reserveTimes", new JSONObject(true));
            ri.put("difficultyLvMax", new JSONObject(true));
            ri.put("teamLv", 0);
            ri.put("fixFinish", new JSONArray());
            ri.put("reservation", null);
            ri.put("gameInfo", null);
            ri.put("settleInfo", null);
            s1.put("riftInfo", ri);
        }
        if (s1.getJSONObject("challenge") == null) {
            JSONObject ch = new JSONObject(true);
            ch.put("status", 0);
            ch.put("unlock", new JSONObject(true));
            ch.put("hasSettleDayDoc", false);
            ch.put("cur", null);
            ch.put("best", null);
            ch.put("last", null);
            ch.put("reward", new JSONObject(true));
            ch.put("hasEnteredOnce", false);
            s1.put("challenge", ch);
        }
        return s1;
    }

    private static JSONObject ensureV3Summary(JSONObject sp) {
        JSONObject summary = sp.getJSONObject("summary");
        JSONObject v3 = summary.getJSONObject("SANDBOX_V3");
        if (v3 == null) {
            v3 = new JSONObject(true);
            summary.put("SANDBOX_V3", v3);
        }
        JSONObject s2 = v3.getJSONObject("sandbox_2");
        if (s2 == null) {
            s2 = new JSONObject(true);
            s2.put("baseLv", 1);
            s2.put("inCurrent", false);
            v3.put("sandbox_2", s2);
        }
        return s2;
    }

    private static JSONObject ensureV3Template(JSONObject sp) {
        JSONObject tpl = sp.getJSONObject("template");
        JSONObject v3 = tpl.getJSONObject("SANDBOX_V3");
        if (v3 == null) {
            v3 = new JSONObject(true);
            tpl.put("SANDBOX_V3", v3);
        }
        JSONObject s2 = v3.getJSONObject("sandbox_2");
        if (s2 == null) {
            s2 = new JSONObject(true);
            JSONObject game = new JSONObject(true);
            game.put("modeId", "sandbox_2_mode_normal");
            s2.put("game", game);
            JSONObject map = new JSONObject(true);
            JSONObject zones = new JSONObject(true);
            for (String zid : new String[]{"z_2_0", "z_2_1", "z_2_5"}) {
                JSONObject def = new JSONObject(true);
                def.put("main", -1);
                def.put("sub", new JSONArray());
                JSONObject z = new JSONObject(true);
                z.put("defend", def);
                zones.put(zid, z);
            }
            map.put("zone", zones);
            JSONObject nodes = new JSONObject(true);
            for (String nid : new String[]{"sandbox_2_node_home", "sandbox_2_node_01"}) {
                JSONObject n = new JSONObject(true);
                n.put("state", 0);
                nodes.put(nid, n);
            }
            map.put("node", nodes);
            s2.put("map", map);
            JSONObject base = new JSONObject(true);
            base.put("level", 1);
            base.put("cond", new JSONArray());
            base.put("wonder", new JSONArray());
            JSONObject bshop = new JSONObject(true);
            bshop.put("good", new JSONObject(true));
            base.put("shop", bshop);
            base.put("building", new JSONObject(true));
            base.put("animal", new JSONArray());
            base.put("debris", new JSONArray());
            JSONObject prod = new JSONObject(true);
            prod.put("unlock", false);
            prod.put("rate", new JSONObject(true));
            prod.put("refreshTs", 0);
            prod.put("harvestTs", 0);
            base.put("production", prod);
            base.put("score", 0);
            s2.put("base", base);
            JSONObject tech = new JSONObject(true);
            tech.put("token", 0);
            tech.put("unlock", new JSONArray());
            s2.put("tech", tech);
            JSONObject inv = new JSONObject(true);
            inv.put("coin", new JSONObject(true));
            inv.put("trap", new JSONObject(true));
            JSONArray cb = new JSONArray();
            cb.add("sandbox_2_food_1");
            cb.add("sandbox_2_food_2");
            inv.put("cookbook", cb);
            s2.put("inventory", inv);
            v3.put("sandbox_2", s2);
        }
        return s2;
    }

    /**
     * Build a connected starter node graph on sandbox_1_main_0 so the client renders
     * the home base (nB32E) + playable adjacent resource/battle/encounter nodes cleanly.
     */
    private static void initV2StarterMap(JSONObject s1) {
        JSONObject main = s1.getJSONObject("main");
        JSONObject game = main.getJSONObject("game");
        game.put("mapId", "sandbox_1_main_0");
        game.put("day", 1);
        game.put("maxDay", 3);
        game.put("ap", 2);
        game.put("maxAp", 2);

        JSONObject map = main.getJSONObject("map");
        JSONObject season = new JSONObject(true);
        season.put("type", 0);
        season.put("remain", 18);
        season.put("total", 18);
        map.put("season", season);

        JSONObject zones = map.getJSONObject("zone");
        if (zones == null) {
            zones = new JSONObject(true);
            map.put("zone", zones);
        }
        for (int i = 0; i <= 5; i++) {
            JSONObject z = new JSONObject(true);
            z.put("unlocked", i <= 1);
            z.put("weather", 0);
            zones.put("z_1_" + i, z);
        }

        JSONObject nodes = map.getJSONObject("node");
        if (nodes == null || nodes.isEmpty()) {
            nodes = new JSONObject(true);
            map.put("node", nodes);
            // Center HOME node + 6 adjacent starter nodes from sandbox_1_main_0
            // SandboxV2NodeType: 1=HOME, 3=BATTLE, 5=COLLECT, 6=HUNT, 9=ENCOUNTER, 11=SHOP
            addV2Node(nodes, "nB32E", "z_1_0", 1, 1, "sandbox_1_01", 0, 0, 0,
                    new String[]{"n12B9", "n8340", "n88A8", "n35C1"});
            addV2Node(nodes, "n12B9", "z_1_0", 5, 1, "sandbox_1_01", 320, 0, 1,
                    new String[]{"nB32E", "n2259"});
            addV2Node(nodes, "n8340", "z_1_0", 6, 1, "sandbox_1_02", -320, 120, 1,
                    new String[]{"nB32E", "n20CB"});
            addV2Node(nodes, "n88A8", "z_1_0", 3, 1, "sandbox_1_03", 0, 340, 1,
                    new String[]{"nB32E", "n2259"});
            addV2Node(nodes, "n35C1", "z_1_0", 9, 1, "sandbox_1_04", 0, -320, 1,
                    new String[]{"nB32E", "n20CB"});
            addV2Node(nodes, "n2259", "z_1_1", 3, 1, "sandbox_1_05", 520, 260, 2,
                    new String[]{"n12B9", "n88A8"});
            addV2Node(nodes, "n20CB", "z_1_1", 11, 1, "sandbox_1_06", -520, -240, 2,
                    new String[]{"n8340", "n35C1"});
        }

        JSONObject stageObj = main.getJSONObject("stage");
        JSONObject stageNodes = stageObj.getJSONObject("node");
        if (stageNodes == null) {
            stageNodes = new JSONObject(true);
            stageObj.put("node", stageNodes);
        }
        for (String nid : nodes.keySet()) {
            if (!stageNodes.containsKey(nid)) {
                JSONObject nd = nodes.getJSONObject(nid);
                JSONObject sn = new JSONObject(true);
                sn.put("id", nd.getString("stageId"));
                sn.put("state", 0);
                sn.put("view", 0);
                sn.put("action", 0);
                sn.put("actionKill", 0);
                stageNodes.put(nid, sn);
            }
        }

        JSONObject troop = s1.getJSONObject("troop");
        JSONArray squads = troop.getJSONArray("squad");
        if (squads == null || squads.isEmpty()) {
            squads = new JSONArray();
            JSONObject sq = new JSONObject(true);
            sq.put("slots", new JSONArray());
            sq.put("tools", new JSONArray());
            squads.add(sq);
            troop.put("squad", squads);
        }

        JSONObject bag = s1.getJSONObject("bag");
        JSONObject mat = bag.getJSONObject("material");
        if (mat == null) {
            mat = new JSONObject(true);
            bag.put("material", mat);
        }
        mat.putIfAbsent("sandbox_1_wood", 50);
        mat.putIfAbsent("sandbox_1_stone", 50);
        mat.putIfAbsent("sandbox_1_iron", 20);
        mat.putIfAbsent("sandbox_1_gold", 200);
        mat.putIfAbsent("sandbox_1_water", 50);

        JSONObject cook = s1.getJSONObject("cook");
        if (cook.getIntValue("drink") < 20) {
            cook.put("drink", 20);
        }
    }

    private static void addV2Node(JSONObject nodes, String id, String zone, int type, int state,
                                  String stageId, int x, int y, int depth, String[] adj) {
        JSONObject n = new JSONObject(true);
        n.put("zone", zone);
        n.put("type", type);
        n.put("state", state);
        n.put("stageId", stageId);
        n.put("weatherLv", 0);
        JSONObject rel = new JSONObject(true);
        JSONObject pos = new JSONObject(true);
        pos.put("x", x);
        pos.put("y", y);
        rel.put("pos", pos);
        JSONArray adjArr = new JSONArray();
        for (String a : adj) adjArr.add(a);
        rel.put("adj", adjArr);
        rel.put("depth", depth);
        n.put("relate", rel);
        nodes.put(id, n);
    }

    /** Internal RA battle counter stored inside _storyAtlasClaimed (stripped on outbound syncData). */
    private static int incrementRaCounter(JSONObject user, String key) {
        JSONObject claimed = user.getJSONObject(StoryAtlasHelper.CLAIMED_KEY);
        if (claimed == null) {
            claimed = new JSONObject(true);
            user.put(StoryAtlasHelper.CLAIMED_KEY, claimed);
        }
        int next = claimed.getIntValue(key) + 1;
        claimed.put(key, next);
        return next;
    }

    private static void addMat(JSONObject bagMat, String itemId, int delta) {
        if (bagMat == null || itemId == null || itemId.isEmpty()) return;
        bagMat.put(itemId, Math.max(0, bagMat.getIntValue(itemId) + delta));
    }

    /** Optional in-memory user hook for unit tests (always null in production). */
    public static volatile java.util.function.Function<String, JSONObject> TEST_USER_PROVIDER = null;

    private static JSONObject withUser(String secret, HttpServletRequest req, UserWork work) {
        if (TEST_USER_PROVIDER != null && secret != null) {
            JSONObject user = TEST_USER_PROVIDER.apply(secret);
            if (user != null) {
                JSONObject sp = ensureSandboxPerm(user);
                return work.run(1L, user, sp, StoryAtlasHelper.isGlobalRequest(req));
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
            JSONObject sp = ensureSandboxPerm(user);
            JSONObject out = work.run(uid, user, sp, StoryAtlasHelper.isGlobalRequest(req));
            userDao.setUserData(uid, user);
            return out;
        }
    }

    @FunctionalInterface
    private interface UserWork {
        JSONObject run(Long uid, JSONObject user, JSONObject sp, boolean isGlobal);
    }

    private static JSONObject okDelta(JSONObject user, JSONObject sp, boolean includeTroop) {
        JSONObject out = new JSONObject(true);
        out.put("result", 0);
        JSONObject delta = emptyDelta();
        JSONObject mod = delta.getJSONObject("modified");
        mod.put("sandboxPerm", sp);
        if (includeTroop) {
            mod.put("troop", user.getJSONObject("troop"));
            mod.put("dexNav", user.getJSONObject("dexNav"));
            mod.put("inventory", user.getJSONObject("inventory"));
        }
        out.put("playerDataDelta", delta);
        return out;
    }

    // ───────────────────────── Topic Switch & Pin (2) ─────────────────────────

    @PostMapping(value = "/changeTopic", produces = "application/json;charset=UTF-8")
    public JSONObject changeTopic(@RequestHeader(value = "secret", required = false) String secret,
                                  @RequestBody(required = false) JSONObject body,
                                  HttpServletRequest req) {
        String topic = body == null ? "sandbox_1" : String.valueOf(body.getOrDefault("topicId", "sandbox_1"));
        LOGGER.info("[/{}] /sandboxPerm/changeTopic topic={}", ArknightsApplication.getIpAddr(req), topic);
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            sp.put("topic", topic);
            sp.put("loadTs", ArknightsApplication.getTimestamp());
            return okDelta(user, sp, false);
        });
    }

    @PostMapping(value = "/pinTopic", produces = "application/json;charset=UTF-8")
    public JSONObject pinTopic(@RequestHeader(value = "secret", required = false) String secret,
                               @RequestBody(required = false) JSONObject body,
                               HttpServletRequest req) {
        String pin = body == null ? "" : String.valueOf(body.getOrDefault("topicId", ""));
        LOGGER.info("[/{}] /sandboxPerm/pinTopic pin={}", ArknightsApplication.getIpAddr(req), pin);
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            sp.put("pin", pin);
            return okDelta(user, sp, false);
        });
    }

    // ───────────────────────── SANDBOX_V2 (Tales Within the Sand — 41 endpoints) ─────────────────────────

    @PostMapping(value = {"/sandboxV2/createGame", "/sandboxV2/load", "/sandboxV2/guideLoad"}, produces = "application/json;charset=UTF-8")
    public JSONObject v2StartOrLoad(@RequestHeader(value = "secret", required = false) String secret,
                                    @RequestBody(required = false) JSONObject body,
                                    HttpServletRequest req) {
        String uri = req.getRequestURI();
        LOGGER.info("[/{}] {}", ArknightsApplication.getIpAddr(req), uri);
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            sp.put("topic", "sandbox_1");
            long now = ArknightsApplication.getTimestamp();
            sp.put("loadTs", now);
            JSONObject s1 = ensureV2Template(sp);
            JSONObject sum = ensureV2Summary(sp);
            JSONObject status = s1.getJSONObject("status");
            status.put("state", 1); // ACTIVE
            status.put("ts", now);
            status.put("isGuide", false);
            initV2StarterMap(s1);
            if (uri.endsWith("/load") && body != null && body.containsKey("day")) {
                int loadDay = Math.max(1, body.getIntValue("day"));
                s1.getJSONObject("main").getJSONObject("game").put("day", loadDay);
                sum.put("day", loadDay);
            } else if (sum.getIntValue("day") <= 0) {
                sum.put("day", 1);
            }
            JSONArray drops = new JSONArray();
            List<String> got = StoryAtlasHelper.onGameModeTrigger(user, uid, "RA1-ENTRY", drops, isGlobal);
            return okDelta(user, sp, !got.isEmpty());
        });
    }

    @PostMapping(value = {"/sandboxV2/nextDay", "/sandboxV2/settleDay"}, produces = "application/json;charset=UTF-8")
    public JSONObject v2NextOrSettleDay(@RequestHeader(value = "secret", required = false) String secret,
                                        @RequestBody(required = false) JSONObject body,
                                        HttpServletRequest req) {
        boolean isSettle = req.getRequestURI().endsWith("/settleDay");
        LOGGER.info("[/{}] {}", ArknightsApplication.getIpAddr(req), req.getRequestURI());
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject s1 = ensureV2Template(sp);
            JSONObject sum = ensureV2Summary(sp);
            JSONObject main = s1.getJSONObject("main");
            JSONObject game = main.getJSONObject("game");
            int prevDay = Math.max(1, game.getIntValue("day"));
            int nextDay = prevDay + 1;
            game.put("day", nextDay);
            game.put("maxDay", Math.max(game.getIntValue("maxDay"), ((nextDay - 1) / 3 + 1) * 3));
            game.put("ap", Math.max(2, game.getIntValue("maxAp")));
            sum.put("day", nextDay);
            s1.getJSONObject("troop").put("usedChar", new JSONArray());

            JSONObject report = main.getJSONObject("report");
            JSONObject daily = new JSONObject(true);
            daily.put("isLoad", false);
            daily.put("fromDay", prevDay);
            daily.put("seasonChange", false);
            daily.put("mission", new JSONArray());
            daily.put("baseProduct", new JSONArray());
            report.put("daily", daily);

            if (isSettle) {
                JSONObject settle = new JSONObject(true);
                settle.put("scoreTotal", nextDay * 250);
                settle.put("scoreRatio", 100);
                settle.put("techToken", 2);
                settle.put("techCent", 0);
                settle.put("shopCoin", 100);
                settle.put("shopCoinMax", false);
                JSONObject detail = new JSONObject(true);
                detail.put("dayScore", nextDay * 100);
                detail.put("hasRift", false);
                detail.put("riftScore", 0);
                detail.put("apScore", 50);
                detail.put("exploreScore", 100);
                detail.put("enemyRushInfo", new JSONArray());
                detail.put("homeInfo", new JSONArray());
                JSONObject make = new JSONObject(true);
                make.put("tacticalScore", 0);
                make.put("foodScore", 0);
                detail.put("make", make);
                settle.put("detail", detail);
                report.put("settle", settle);
                JSONObject tech = s1.getJSONObject("tech");
                tech.put("token", tech.getIntValue("token") + 2);
            }

            // Story Atlas RA progression triggers by day / cycle settle
            JSONArray drops = new JSONArray();
            List<String> got = new ArrayList<>();
            got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA1-ENTRY", drops, isGlobal));
            if (isSettle || nextDay >= 3) {
                got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA1 Reward", drops, isGlobal));
            }
            if (isSettle || nextDay >= 4) {
                got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA1-END-1", drops, isGlobal));
            }
            if (nextDay >= 6) {
                got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA2-END-3", drops, isGlobal));
            }
            if (nextDay >= 9) {
                got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA2-END-4", drops, isGlobal));
            }
            return okDelta(user, sp, !got.isEmpty());
        });
    }

    @PostMapping(value = "/sandboxV2/settleGame", produces = "application/json;charset=UTF-8")
    public JSONObject v2SettleGame(@RequestHeader(value = "secret", required = false) String secret,
                                   @RequestBody(required = false) JSONObject body,
                                   HttpServletRequest req) {
        LOGGER.info("[/{}] /sandboxPerm/sandboxV2/settleGame", ArknightsApplication.getIpAddr(req));
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject s1 = ensureV2Template(sp);
            s1.getJSONObject("status").put("state", 0); // INACTIVE
            JSONArray drops = new JSONArray();
            List<String> got = new ArrayList<>();
            got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA1-ENTRY", drops, isGlobal));
            got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA1 Reward", drops, isGlobal));
            got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA1-END-1", drops, isGlobal));
            got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA2-END-3", drops, isGlobal));
            got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA2-END-4", drops, isGlobal));
            return okDelta(user, sp, !got.isEmpty());
        });
    }

    @PostMapping(value = "/sandboxV2/battleStart", produces = "application/json;charset=UTF-8")
    public JSONObject v2BattleStart(@RequestHeader(value = "secret", required = false) String secret,
                                    @RequestBody(required = false) JSONObject body,
                                    HttpServletRequest req) {
        LOGGER.info("[/{}] /sandboxPerm/sandboxV2/battleStart node={}", ArknightsApplication.getIpAddr(req),
                body == null ? "" : body.getString("nodeId"));
        JSONObject out = new JSONObject(true);
        out.put("result", 0);
        out.put("battleId", UUID.randomUUID().toString());
        out.put("isEnemyRush", false);
        out.put("extraRunes", new JSONArray());
        out.put("lureInsect", false);
        out.put("shinyAnimals", new JSONArray());
        out.put("shinyUniEnemy", new JSONArray());
        out.put("apFailReturn", 0);
        out.put("isApProtect", 0);
        out.put("inApProtectPeriod", false);
        out.put("notifyPowerScoreNotEnoughIfFailed", false);
        out.put("playerDataDelta", emptyDelta());
        return out;
    }

    @PostMapping(value = "/sandboxV2/battleFinish", produces = "application/json;charset=UTF-8")
    public JSONObject v2BattleFinish(@RequestHeader(value = "secret", required = false) String secret,
                                     @RequestBody(required = false) JSONObject body,
                                     HttpServletRequest req) {
        LOGGER.info("[/{}] /sandboxPerm/sandboxV2/battleFinish", ArknightsApplication.getIpAddr(req));
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject s1 = ensureV2Template(sp);
            JSONObject game = s1.getJSONObject("main").getJSONObject("game");
            game.put("ap", Math.max(0, game.getIntValue("ap") - 1));
            JSONObject mat = s1.getJSONObject("bag").getJSONObject("material");
            addMat(mat, "sandbox_1_wood", 15);
            addMat(mat, "sandbox_1_stone", 10);
            addMat(mat, "sandbox_1_gold", 30);

            int clears = incrementRaCounter(user, "_raV2Battles");
            JSONArray drops = new JSONArray();
            List<String> got = new ArrayList<>();
            got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA1-ENTRY", drops, isGlobal));
            got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA1 Reward", drops, isGlobal));
            if (clears >= 2) {
                got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA1-END-1", drops, isGlobal));
            }
            if (clears >= 3) {
                got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA2-END-3", drops, isGlobal));
            }
            if (clears >= 4) {
                got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA2-END-4", drops, isGlobal));
            }

            // SandboxV2BattleFinishResponse: rewards uses SandboxV2CommonRewardItem {id, count}
            JSONArray v2Rewards = new JSONArray();
            v2Rewards.add(new JSONObject(true).fluentPut("id", "sandbox_1_wood").fluentPut("count", 15));
            v2Rewards.add(new JSONObject(true).fluentPut("id", "sandbox_1_stone").fluentPut("count", 10));
            v2Rewards.add(new JSONObject(true).fluentPut("id", "sandbox_1_gold").fluentPut("count", 30));

            JSONObject out = okDelta(user, sp, !got.isEmpty());
            out.put("success", true);
            out.put("isEnemyRush", false);
            out.put("enemyRushCount", 0);
            out.put("rewards", v2Rewards);
            out.put("randomRewards", new JSONArray());
            return out;
        });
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
            JSONArray drops = new JSONArray();
            List<String> got = new ArrayList<>();
            got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA1 Reward", drops, isGlobal));
            got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA1-END-1", drops, isGlobal));
            JSONObject out = okDelta(user, sp, !got.isEmpty());
            out.put("success", true);
            out.put("enemyRushCount", 0);
            out.put("firstPass", true);
            return out;
        });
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
            JSONObject out = okDelta(user, sp, false);
            out.put("giveUp", false);
            out.put("myRacer", myRacer);
            out.put("myMedalId", "");
            out.put("rankList", new JSONArray());
            out.put("isNewBest", true);
            out.put("bestTime", 10000);
            out.put("rewards", new JSONArray());
            return out;
        });
    }

    @PostMapping(value = "/sandboxV2/racing/register", produces = "application/json;charset=UTF-8")
    public JSONObject v2RacingRegister(@RequestHeader(value = "secret", required = false) String secret,
                                       @RequestBody(required = false) JSONObject body,
                                       HttpServletRequest req) {
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject out = okDelta(user, sp, false);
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
            JSONObject out = okDelta(user, sp, false);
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
            JSONObject out = okDelta(user, sp, false);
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
            JSONObject s1 = ensureV2Template(sp);
            JSONArray squads = s1.getJSONObject("troop").getJSONArray("squad");
            int idx = body == null ? 0 : Math.max(0, body.getIntValue("index"));
            while (squads.size() <= idx) {
                squads.add(new JSONObject(true).fluentPut("slots", new JSONArray()).fluentPut("tools", new JSONArray()));
            }
            JSONObject sq = squads.getJSONObject(idx);
            if (body != null && body.getJSONArray("slots") != null) sq.put("slots", body.getJSONArray("slots"));
            if (body != null && body.getJSONArray("tools") != null) sq.put("tools", body.getJSONArray("tools"));
            return okDelta(user, sp, false);
        });
    }

    @PostMapping(value = "/sandboxV2/extract", produces = "application/json;charset=UTF-8")
    public JSONObject v2Extract(@RequestHeader(value = "secret", required = false) String secret,
                                @RequestBody(required = false) JSONObject body,
                                HttpServletRequest req) {
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject s1 = ensureV2Template(sp);
            JSONObject cook = s1.getJSONObject("cook");
            cook.put("drink", cook.getIntValue("drink") + 5);
            JSONObject out = okDelta(user, sp, false);
            out.put("item", new JSONObject(true).fluentPut("id", "sandbox_1_stamina").fluentPut("count", 5));
            return out;
        });
    }

    @PostMapping(value = "/sandboxV2/cook", produces = "application/json;charset=UTF-8")
    public JSONObject v2Cook(@RequestHeader(value = "secret", required = false) String secret,
                             @RequestBody(required = false) JSONObject body,
                             HttpServletRequest req) {
        int count = body == null ? 1 : Math.max(1, body.getIntValue("count"));
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject s1 = ensureV2Template(sp);
            JSONObject cook = s1.getJSONObject("cook");
            JSONObject foods = cook.getJSONObject("food");
            String instId = String.valueOf(foods.size() + 1);
            JSONObject food = new JSONObject(true);
            food.put("id", "sandbox_1_food_1");
            food.put("sub", new JSONArray());
            food.put("count", count);
            foods.put(instId, food);
            JSONObject out = okDelta(user, sp, false);
            out.put("instId", instId);
            out.put("food", food);
            out.put("newBook", true);
            return out;
        });
    }

    @PostMapping(value = "/sandboxV2/build", produces = "application/json;charset=UTF-8")
    public JSONObject v2Build(@RequestHeader(value = "secret", required = false) String secret,
                              @RequestBody(required = false) JSONObject body,
                              HttpServletRequest req) {
        String itemId = body == null ? "sandbox_1_building_1" : String.valueOf(body.getOrDefault("itemId", "sandbox_1_building_1"));
        int count = body == null ? 1 : Math.max(1, body.getIntValue("count"));
        boolean autoSquad = body != null && body.getBooleanValue("autoSquad");
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject s1 = ensureV2Template(sp);
            JSONObject bld = s1.getJSONObject("build").getJSONObject("building");
            bld.put(itemId, bld.getIntValue(itemId) + count);
            JSONObject out = okDelta(user, sp, false);
            out.put("item", new JSONObject(true).fluentPut("id", itemId).fluentPut("count", count));
            out.put("toSquad", autoSquad);
            return out;
        });
    }

    @PostMapping(value = "/sandboxV2/alchemy", produces = "application/json;charset=UTF-8")
    public JSONObject v2Alchemy(@RequestHeader(value = "secret", required = false) String secret,
                                @RequestBody(required = false) JSONObject body,
                                HttpServletRequest req) {
        String recipeId = body == null ? "sandbox_1_gold" : String.valueOf(body.getOrDefault("recipeId", "sandbox_1_gold"));
        int count = body == null ? 1 : Math.max(1, body.getIntValue("count"));
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject out = okDelta(user, sp, false);
            out.put("item", new JSONObject(true).fluentPut("id", recipeId).fluentPut("count", count));
            return out;
        });
    }

    @PostMapping(value = "/sandboxV2/shopBuy", produces = "application/json;charset=UTF-8")
    public JSONObject v2ShopBuy(@RequestHeader(value = "secret", required = false) String secret,
                                @RequestBody(required = false) JSONObject body,
                                HttpServletRequest req) {
        int count = body == null ? 1 : Math.max(1, body.getIntValue("count"));
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject out = okDelta(user, sp, false);
            out.put("item", new JSONObject(true).fluentPut("id", "sandbox_1_wood").fluentPut("count", count));
            return out;
        });
    }

    @PostMapping(value = "/sandboxV2/eventChoice", produces = "application/json;charset=UTF-8")
    public JSONObject v2EventChoice(@RequestHeader(value = "secret", required = false) String secret,
                                    @RequestBody(required = false) JSONObject body,
                                    HttpServletRequest req) {
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject out = okDelta(user, sp, false);
            out.put("success", true);
            out.put("items", new JSONArray());
            out.put("finish", true);
            return out;
        });
    }

    @PostMapping(value = "/sandboxV2/startMission", produces = "application/json;charset=UTF-8")
    public JSONObject v2StartMission(@RequestHeader(value = "secret", required = false) String secret,
                                     @RequestBody(required = false) JSONObject body,
                                     HttpServletRequest req) {
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject out = okDelta(user, sp, false);
            out.put("finish", true);
            return out;
        });
    }

    @PostMapping(value = "/sandboxV2/baseUpgrade", produces = "application/json;charset=UTF-8")
    public JSONObject v2BaseUpgrade(@RequestHeader(value = "secret", required = false) String secret,
                                    @RequestBody(required = false) JSONObject body,
                                    HttpServletRequest req) {
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject s1 = ensureV2Template(sp);
            JSONObject base = s1.getJSONObject("base");
            int nextLv = base.getIntValue("baseLv") + 1;
            base.put("baseLv", nextLv);
            if (nextLv >= 2) {
                base.put("portableUnlock", true);
                base.put("outpostUnlock", true);
            }
            JSONArray drops = new JSONArray();
            List<String> got = new ArrayList<>();
            got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA1 Reward", drops, isGlobal));
            if (nextLv >= 2) got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA1-END-1", drops, isGlobal));
            if (nextLv >= 3) got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA2-END-3", drops, isGlobal));
            if (nextLv >= 4) got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA2-END-4", drops, isGlobal));
            return okDelta(user, sp, !got.isEmpty());
        });
    }

    @PostMapping(value = "/sandboxV2/unlockTech", produces = "application/json;charset=UTF-8")
    public JSONObject v2UnlockTech(@RequestHeader(value = "secret", required = false) String secret,
                                   @RequestBody(required = false) JSONObject body,
                                   HttpServletRequest req) {
        String techId = body == null ? "" : String.valueOf(body.getOrDefault("techId", ""));
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject s1 = ensureV2Template(sp);
            JSONArray ul = s1.getJSONObject("tech").getJSONArray("unlock");
            if (!techId.isEmpty() && !ul.contains(techId)) ul.add(techId);
            return okDelta(user, sp, false);
        });
    }

    @PostMapping(value = "/sandboxV2/switchMode", produces = "application/json;charset=UTF-8")
    public JSONObject v2SwitchMode(@RequestHeader(value = "secret", required = false) String secret,
                                   @RequestBody(required = false) JSONObject body,
                                   HttpServletRequest req) {
        int mode = body == null ? 0 : body.getIntValue("mode");
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            ensureV2Template(sp).getJSONObject("status").put("mode", mode);
            return okDelta(user, sp, false);
        });
    }

    @PostMapping(value = "/sandboxV2/discardAp", produces = "application/json;charset=UTF-8")
    public JSONObject v2DiscardAp(@RequestHeader(value = "secret", required = false) String secret,
                                  HttpServletRequest req) {
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            ensureV2Template(sp).getJSONObject("main").getJSONObject("game").put("ap", 0);
            return okDelta(user, sp, false);
        });
    }

    @PostMapping(value = "/sandboxV2/setSupply", produces = "application/json;charset=UTF-8")
    public JSONObject v2SetSupply(@RequestHeader(value = "secret", required = false) String secret,
                                  @RequestBody(required = false) JSONObject body,
                                  HttpServletRequest req) {
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONArray chars = body == null ? null : body.getJSONArray("charList");
            if (chars != null) ensureV2Template(sp).getJSONObject("supply").put("char", chars);
            return okDelta(user, sp, false);
        });
    }

    @PostMapping(value = "/sandboxV2/removeSupply", produces = "application/json;charset=UTF-8")
    public JSONObject v2RemoveSupply(@RequestHeader(value = "secret", required = false) String secret,
                                     @RequestBody(required = false) JSONObject body,
                                     HttpServletRequest req) {
        int charInstId = body == null ? -1 : body.getIntValue("charInstId");
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONArray chars = ensureV2Template(sp).getJSONObject("supply").getJSONArray("char");
            if (chars != null) chars.removeIf(x -> String.valueOf(x).equals(String.valueOf(charInstId)));
            return okDelta(user, sp, false);
        });
    }

    @PostMapping(value = "/sandboxV2/getChallengeReward", produces = "application/json;charset=UTF-8")
    public JSONObject v2GetChallengeReward(@RequestHeader(value = "secret", required = false) String secret,
                                           @RequestBody(required = false) JSONObject body,
                                           HttpServletRequest req) {
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject out = okDelta(user, sp, false);
            out.put("items", new JSONArray());
            return out;
        });
    }

    @PostMapping(value = {
            "/sandboxV2/eatFood", "/sandboxV2/homeBuildSave",
            "/sandboxV2/enterChallenge", "/sandboxV2/exitChallenge", "/sandboxV2/settleChallenge",
            "/sandboxV2/riftClose", "/sandboxV2/riftCreate", "/sandboxV2/riftSetDifficulty",
            "/sandboxV2/riftSetTeam", "/sandboxV2/riftSettle",
            "/sandboxV2/racing/release"
    }, produces = "application/json;charset=UTF-8")
    public JSONObject v2EmptyAck(@RequestHeader(value = "secret", required = false) String secret,
                                 @RequestBody(required = false) JSONObject body,
                                 HttpServletRequest req) {
        LOGGER.info("[/{}] {}", ArknightsApplication.getIpAddr(req), req.getRequestURI());
        return withUser(secret, req, (uid, user, sp, isGlobal) -> okDelta(user, sp, false));
    }

    // ───────────────────────── SANDBOX_V3 (Relaunch Anchor — 26 endpoints) ─────────────────────────

    @PostMapping(value = "/sandboxV3/createGame", produces = "application/json;charset=UTF-8")
    public JSONObject v3CreateGame(@RequestHeader(value = "secret", required = false) String secret,
                                   @RequestBody(required = false) JSONObject body,
                                   HttpServletRequest req) {
        String nodeId = body == null ? "sandbox_2_node_01" : String.valueOf(body.getOrDefault("nodeId", "sandbox_2_node_01"));
        String difficultyId = body == null ? "difficulty_0" : String.valueOf(body.getOrDefault("difficultyId", "difficulty_0"));
        LOGGER.info("[/{}] /sandboxPerm/sandboxV3/createGame node={} diff={}", ArknightsApplication.getIpAddr(req), nodeId, difficultyId);
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            sp.put("topic", "sandbox_2");
            long now = ArknightsApplication.getTimestamp();
            sp.put("loadTs", now);
            JSONObject s2 = ensureV3Template(sp);
            ensureV3Summary(sp).put("inCurrent", true);

            // Build PlayerSandboxV3CurrentGame matching Torappu.PlayerSandboxV3CurrentGame
            JSONObject cur = new JSONObject(true);
            cur.put("nodeId", nodeId);
            cur.put("state", 1); // BAND_SELECT
            JSONObject game = new JSONObject(true);
            game.put("idx", 1);
            game.put("openTs", now);
            game.put("difficultyId", difficultyId);
            game.put("npcInstId", 0);
            game.put("day", 1);
            game.put("weather", "");
            game.put("windDir", 0);
            game.put("power", 0);
            game.put("pros", 0);
            game.put("aesth", 0);
            cur.put("game", game);
            JSONObject cmap = new JSONObject(true);
            cmap.put("subStage", new JSONArray());
            cmap.put("unlockIndex", 0);
            cmap.put("initIndex", 0);
            cur.put("map", cmap);
            cur.put("band", new JSONObject(true).fluentPut("id", "").fluentPut("level", 1));
            JSONObject troop = new JSONObject(true);
            troop.put("slots", new JSONArray());
            troop.put("chars", new JSONObject(true));
            troop.put("food", new JSONObject(true));
            troop.put("maxRecruit", 8);
            troop.put("canRecruit", 0);
            troop.put("currentRecruit", 0);
            troop.put("removeChar", new JSONArray());
            troop.put("defend", new JSONObject(true).fluentPut("mainIds", new JSONArray()).fluentPut("otherIds", new JSONArray()));
            troop.put("refreshPrice", 0);
            cur.put("troop", troop);
            JSONObject shop = new JSONObject(true);
            shop.put("shopId", "");
            shop.put("slots", new JSONArray());
            shop.put("recruit", new JSONObject(true).fluentPut("show", false).fluentPut("price", 0));
            shop.put("refreshPrice", 0);
            shop.put("sellPrice", new JSONObject(true));
            shop.put("showBattleShop", false);
            cur.put("shop", shop);
            cur.put("dailyReport", null);
            JSONObject bag = new JSONObject(true);
            bag.put("coin", new JSONObject(true).fluentPut("sandbox_2_gold", 100));
            bag.put("material", new JSONObject(true));
            bag.put("relic", new JSONArray());
            bag.put("recipe", new JSONArray());
            bag.put("trap", new JSONObject(true));
            cur.put("bag", bag);
            cur.put("eventInfo", null);
            cur.put("effect", new JSONArray());
            cur.put("save", null);
            s2.put("current", cur);
            return okDelta(user, sp, false);
        });
    }

    @PostMapping(value = "/sandboxV3/chooseBand", produces = "application/json;charset=UTF-8")
    public JSONObject v3ChooseBand(@RequestHeader(value = "secret", required = false) String secret,
                                   @RequestBody(required = false) JSONObject body,
                                   HttpServletRequest req) {
        String bandId = body == null ? "band_farmer" : String.valueOf(body.getOrDefault("bandId", "band_farmer"));
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject s2 = ensureV3Template(sp);
            JSONObject cur = s2.getJSONObject("current");
            if (cur != null) {
                cur.put("band", new JSONObject(true).fluentPut("id", bandId).fluentPut("level", 1));
                cur.put("state", 2); // INIT_GAP
            }
            return okDelta(user, sp, false);
        });
    }

    @PostMapping(value = "/sandboxV3/initRecruit", produces = "application/json;charset=UTF-8")
    public JSONObject v3InitRecruit(@RequestHeader(value = "secret", required = false) String secret,
                                    @RequestBody(required = false) JSONObject body,
                                    HttpServletRequest req) {
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject s2 = ensureV3Template(sp);
            JSONObject cur = s2.getJSONObject("current");
            if (cur != null) {
                JSONObject troop = cur.getJSONObject("troop");
                JSONArray ownChars = body == null ? null : body.getJSONArray("ownChars");
                if (ownChars != null && troop != null) {
                    troop.put("slots", ownChars);
                    JSONObject chars = new JSONObject(true);
                    for (int i = 0; i < ownChars.size(); i++) {
                        chars.put(String.valueOf(ownChars.get(i)), new JSONObject(true).fluentPut("charType", 0));
                    }
                    troop.put("chars", chars);
                }
                cur.put("state", 6); // NORM_GAP
            }
            return okDelta(user, sp, false);
        });
    }

    @PostMapping(value = "/sandboxV3/battleStart", produces = "application/json;charset=UTF-8")
    public JSONObject v3BattleStart(@RequestHeader(value = "secret", required = false) String secret,
                                    @RequestBody(required = false) JSONObject body,
                                    HttpServletRequest req) {
        LOGGER.info("[/{}] /sandboxPerm/sandboxV3/battleStart", ArknightsApplication.getIpAddr(req));
        JSONObject out = new JSONObject(true);
        out.put("result", 0);
        out.put("battleId", UUID.randomUUID().toString());
        out.put("battleShopId", "");
        out.put("apFailReturn", 0);
        out.put("isApProtect", 0);
        out.put("inApProtectPeriod", false);
        out.put("notifyPowerScoreNotEnoughIfFailed", false);
        out.put("playerDataDelta", emptyDelta());
        return out;
    }

    @PostMapping(value = "/sandboxV3/battleFinish", produces = "application/json;charset=UTF-8")
    public JSONObject v3BattleFinish(@RequestHeader(value = "secret", required = false) String secret,
                                     @RequestBody(required = false) JSONObject body,
                                     HttpServletRequest req) {
        LOGGER.info("[/{}] /sandboxPerm/sandboxV3/battleFinish", ArknightsApplication.getIpAddr(req));
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject s2 = ensureV3Template(sp);
            JSONObject cur = s2.getJSONObject("current");
            if (cur != null) {
                String nodeId = cur.getString("nodeId");
                JSONObject mapNodes = s2.getJSONObject("map").getJSONObject("node");
                if (nodeId != null && mapNodes != null) {
                    mapNodes.put(nodeId, new JSONObject(true).fluentPut("state", 2)); // PASSED
                }
                cur.put("state", 4); // GAP_REPORT
            }
            JSONArray drops = new JSONArray();
            List<String> got = new ArrayList<>();
            got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA2-END-3", drops, isGlobal));
            got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA2-END-4", drops, isGlobal));
            return okDelta(user, sp, !got.isEmpty());
        });
    }

    @PostMapping(value = "/sandboxV3/nextDay", produces = "application/json;charset=UTF-8")
    public JSONObject v3NextDay(@RequestHeader(value = "secret", required = false) String secret,
                                @RequestBody(required = false) JSONObject body,
                                HttpServletRequest req) {
        LOGGER.info("[/{}] /sandboxPerm/sandboxV3/nextDay", ArknightsApplication.getIpAddr(req));
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject s2 = ensureV3Template(sp);
            JSONObject cur = s2.getJSONObject("current");
            if (cur != null && cur.getJSONObject("game") != null) {
                JSONObject g = cur.getJSONObject("game");
                g.put("day", g.getIntValue("day") + 1);
                cur.put("state", 6); // NORM_GAP
            }
            JSONArray drops = new JSONArray();
            List<String> got = new ArrayList<>();
            got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA2-END-3", drops, isGlobal));
            got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA2-END-4", drops, isGlobal));
            return okDelta(user, sp, !got.isEmpty());
        });
    }

    @PostMapping(value = "/sandboxV3/settleGame", produces = "application/json;charset=UTF-8")
    public JSONObject v3SettleGame(@RequestHeader(value = "secret", required = false) String secret,
                                   @RequestBody(required = false) JSONObject body,
                                   HttpServletRequest req) {
        LOGGER.info("[/{}] /sandboxPerm/sandboxV3/settleGame", ArknightsApplication.getIpAddr(req));
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject s2 = ensureV3Template(sp);
            s2.put("current", null);
            ensureV3Summary(sp).put("inCurrent", false);
            JSONArray drops = new JSONArray();
            List<String> got = new ArrayList<>();
            got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA2-END-3", drops, isGlobal));
            got.addAll(StoryAtlasHelper.onGameModeTrigger(user, uid, "RA2-END-4", drops, isGlobal));

            // SandboxV3SettleGameResponse: {score, reward, detail}
            JSONObject score = new JSONObject(true);
            score.put("power", 100);
            score.put("powerScore", 500);
            score.put("quest", 200);
            score.put("enemy", 300);
            score.put("difficultyId", "difficulty_0");
            score.put("scoreFactor", 1.0);
            score.put("totalScore", 1000);
            JSONObject reward = new JSONObject(true);
            reward.put("first", new JSONArray());
            reward.put("score", new JSONArray());
            reward.put("extra", new JSONArray());
            reward.put("shopCoinMax", false);

            JSONObject out = okDelta(user, sp, !got.isEmpty());
            out.put("score", score);
            out.put("reward", reward);
            out.put("detail", new JSONObject(true));
            return out;
        });
    }

    @PostMapping(value = "/sandboxV3/giveUpGame", produces = "application/json;charset=UTF-8")
    public JSONObject v3GiveUpGame(@RequestHeader(value = "secret", required = false) String secret,
                                   HttpServletRequest req) {
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            ensureV3Template(sp).put("current", null);
            ensureV3Summary(sp).put("inCurrent", false);
            return okDelta(user, sp, false);
        });
    }

    @PostMapping(value = "/sandboxV3/getDailyRecruitList", produces = "application/json;charset=UTF-8")
    public JSONObject v3GetDailyRecruitList(@RequestHeader(value = "secret", required = false) String secret,
                                            @RequestBody(required = false) JSONObject body,
                                            HttpServletRequest req) {
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject out = okDelta(user, sp, false);
            out.put("subProfessionList", new JSONArray());
            out.put("tempCharList", new JSONArray());
            out.put("rookieCharList", new JSONArray());
            return out;
        });
    }

    @PostMapping(value = "/sandboxV3/eventChoice", produces = "application/json;charset=UTF-8")
    public JSONObject v3EventChoice(@RequestHeader(value = "secret", required = false) String secret,
                                    @RequestBody(required = false) JSONObject body,
                                    HttpServletRequest req) {
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject out = okDelta(user, sp, false);
            out.put("items", new JSONArray());
            out.put("finish", true);
            return out;
        });
    }

    @PostMapping(value = "/sandboxV3/homeUpgrade", produces = "application/json;charset=UTF-8")
    public JSONObject v3HomeUpgrade(@RequestHeader(value = "secret", required = false) String secret,
                                    HttpServletRequest req) {
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject base = ensureV3Template(sp).getJSONObject("base");
            int nextLv = base.getIntValue("level") + 1;
            base.put("level", nextLv);
            ensureV3Summary(sp).put("baseLv", nextLv);
            JSONObject out = okDelta(user, sp, false);
            out.put("items", new JSONArray());
            return out;
        });
    }

    @PostMapping(value = {
            "/sandboxV3/homeShopBuy", "/sandboxV3/homeShopSell",
            "/sandboxV3/shopBuy", "/sandboxV3/shopSell"
    }, produces = "application/json;charset=UTF-8")
    public JSONObject v3ShopItemsAck(@RequestHeader(value = "secret", required = false) String secret,
                                     @RequestBody(required = false) JSONObject body,
                                     HttpServletRequest req) {
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONObject out = okDelta(user, sp, false);
            out.put("items", new JSONArray());
            return out;
        });
    }

    @PostMapping(value = "/sandboxV3/switchMode", produces = "application/json;charset=UTF-8")
    public JSONObject v3SwitchMode(@RequestHeader(value = "secret", required = false) String secret,
                                   @RequestBody(required = false) JSONObject body,
                                   HttpServletRequest req) {
        String modeId = body == null ? "sandbox_2_mode_normal" : String.valueOf(body.getOrDefault("modeId", "sandbox_2_mode_normal"));
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            ensureV3Template(sp).getJSONObject("game").put("modeId", modeId);
            return okDelta(user, sp, false);
        });
    }

    @PostMapping(value = "/sandboxV3/unlockTech", produces = "application/json;charset=UTF-8")
    public JSONObject v3UnlockTech(@RequestHeader(value = "secret", required = false) String secret,
                                   @RequestBody(required = false) JSONObject body,
                                   HttpServletRequest req) {
        String techId = body == null ? "" : String.valueOf(body.getOrDefault("techId", ""));
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            JSONArray ul = ensureV3Template(sp).getJSONObject("tech").getJSONArray("unlock");
            if (!techId.isEmpty() && !ul.contains(techId)) ul.add(techId);
            return okDelta(user, sp, false);
        });
    }

    @PostMapping(value = {
            "/sandboxV3/homeEnter", "/sandboxV3/homeSave", "/sandboxV3/changeDefend",
            "/sandboxV3/dailyRecruit", "/sandboxV3/eatFood", "/sandboxV3/productionHarvest",
            "/sandboxV3/productionRefresh", "/sandboxV3/shopBuyRecruit", "/sandboxV3/shopRefresh"
    }, produces = "application/json;charset=UTF-8")
    public JSONObject v3EmptyAck(@RequestHeader(value = "secret", required = false) String secret,
                                 @RequestBody(required = false) JSONObject body,
                                 HttpServletRequest req) {
        LOGGER.info("[/{}] {}", ArknightsApplication.getIpAddr(req), req.getRequestURI());
        return withUser(secret, req, (uid, user, sp, isGlobal) -> {
            if (req.getRequestURI().endsWith("/homeEnter")) {
                sp.put("topic", "sandbox_2");
                sp.put("loadTs", ArknightsApplication.getTimestamp());
            }
            return okDelta(user, sp, false);
        });
    }
}
