package com.hypergryph.arknights;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.auth.AccountLogin;
import com.hypergryph.arknights.auth.Invites;
import com.hypergryph.arknights.core.region.RegionContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import java.security.SecureRandom;
import java.util.Map;

/**
 * The invite link: what the join website (/join/&lt;code&gt;, see InviteFilter) asks the server, and what the GM
 * panel's Friends tab does (host PC only, AdminGuardFilter).
 */
@RestController("joinController")   // upstream has a game controller of the same name
public class InviteController {
    private static final SecureRandom RANDOM = new SecureRandom();
    /** e-mail addresses made for players; ".example" can never receive real mail */
    static final String MAIL_DOMAIN = "@lark.example";

    private static final long MINUTE = 60_000L, DAY = 24 * 60 * MINUTE;
    /** wrong codes */
    static final Invites.Limit WRONG = new Invites.Limit(10, 200, 10 * MINUTE);
    /** all questions from the join page */
    static final Invites.Limit ASKS = new Invites.Limit(30, 600, 10 * MINUTE);
    /** new accounts */
    static final Invites.Limit MADE = new Invites.Limit(5, 20, DAY);

    private static JSONObject answer(int code, String msg) {
        JSONObject o = new JSONObject(true);
        o.put("code", code);
        o.put("msg", msg);
        return o;
    }

    /** The page has its own words for {@code error} in both languages. */
    private static JSONObject no(int code, String error) {
        JSONObject o = new JSONObject(true);
        o.put("code", code);
        o.put("error", error);
        return o;
    }

    // ───────────── join website ─────────────

    /** null when this request may go on, otherwise what to answer. */
    private static JSONObject gate(JSONObject body, HttpServletRequest request) {
        String from = Invites.address(request);
        long now = System.currentTimeMillis();
        if (!ASKS.take(from, now) || WRONG.full(from, now)) {
            return no(429, "slow_down");
        }
        // "inviteToken", so that the log's filter hides it
        switch (Invites.current().check(body == null ? null : body.getString("inviteToken"))) {
            case WRONG:
                WRONG.take(from, now);
                ArknightsApplication.LOGGER.warn("[invite] a wrong invite code from {}", from);
                return no(403, "wrong_link");
            case OFF:
                return no(403, "off");
            default:
                return AccountLogin.registrationOpen() ? null : no(403, "closed");
        }
    }

    @PostMapping(value = "/join/api/check", produces = "application/json;charset=UTF-8")
    public JSONObject check(@RequestBody JSONObject body, HttpServletRequest request) {
        JSONObject refused = gate(body, request);
        if (refused != null) {
            return refused;
        }
        JSONObject out = answer(200, "ok");
        // how much the game may download on top, for old events; the owner fills it in, empty hides the line
        JSONObject server = ArknightsApplication.serverConfig.getJSONObject("server");
        out.put("extra", server.getString("extraDownload"));
        return out;
    }

    @PostMapping(value = "/join/api/create", produces = "application/json;charset=UTF-8")
    public JSONObject create(@RequestBody JSONObject body, HttpServletRequest request) {
        JSONObject refused = gate(body, request);
        if (refused != null) {
            return refused;
        }
        String name = AccountLogin.clean(body.getString("name"));
        String pin = body.getString("pin");
        if (!name.matches("[a-z0-9][a-z0-9._-]{2,19}") || name.contains("..") || name.endsWith(".")) {
            return no(400, "bad_name");
        }
        if (!AccountLogin.validPin(pin)) {
            return no(400, "bad_pin");
        }
        String email = name + MAIL_DOMAIN;
        String from = Invites.address(request);
        synchronized (AccountLogin.class) {
            if (AccountLogin.find(email) != null) {
                return no(409, "taken");
            }
            if (!MADE.take(from, System.currentTimeMillis())) {
                return no(429, "limit");
            }
            try {
                AccountLogin.Name made = AccountLogin.create(email, RegionContext.EN, pin);
                String number = null;
                for (int i = 0; i < 20 && number == null; i++) {
                    String candidate = newNumber();
                    if (AccountLogin.link(made.uid, candidate) == null) {
                        number = candidate;
                    }
                }
                JSONObject out = answer(200, "ok");
                out.put("email", email);
                out.put("number", number);
                return out;
            } catch (RuntimeException e) {
                MADE.giveBack(from);
                ArknightsApplication.LOGGER.warn("[invite] could not make an account: {}", e.toString());
                return no(500, "failed");
            }
        }
    }

    /** 11 digits that look like a Chinese phone number, because the CN game's field expects one. */
    static String newNumber() {
        StringBuilder s = new StringBuilder("1").append(3 + RANDOM.nextInt(7));
        for (int i = 0; i < 9; i++) {
            s.append(RANDOM.nextInt(10));
        }
        return s.toString();
    }

    // ───────────── GM panel ─────────────

    @GetMapping(value = "/admin/invite", produces = "application/json;charset=UTF-8")
    public JSONObject invite(@RequestHeader(value = "GMKey", required = false) String key) {
        JSONObject refused = OperatorAdminController.refuse(key);
        return refused != null ? refused : state("ok");
    }

    @PostMapping(value = "/admin/invite/on", produces = "application/json;charset=UTF-8")
    public JSONObject on(@RequestHeader(value = "GMKey", required = false) String key) {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) {
            return refused;
        }
        Invites.turn(true);
        return state(AccountLogin.registrationOpen() ? "The invite link works now."
                : "The link is on, but new accounts are switched off in Settings.");
    }

    @PostMapping(value = "/admin/invite/off", produces = "application/json;charset=UTF-8")
    public JSONObject off(@RequestHeader(value = "GMKey", required = false) String key) {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) {
            return refused;
        }
        Invites.turn(false);
        return state("Nobody new can join now. Players you have keep playing.");
    }

    @PostMapping(value = "/admin/invite/new", produces = "application/json;charset=UTF-8")
    public JSONObject replace(@RequestHeader(value = "GMKey", required = false) String key) {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) {
            return refused;
        }
        Invites.replace();
        return state("This is the new link. The old one no longer works.");
    }

    /** Body: {uid} takes a player out; {uid, undo:true} brings them back. */
    @PostMapping(value = "/admin/invite/remove-player", produces = "application/json;charset=UTF-8")
    public JSONObject removePlayer(@RequestHeader(value = "GMKey", required = false) String key, @RequestBody JSONObject body) {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) {
            return refused;
        }
        long uid = body.getLongValue("uid");
        if (body.getBooleanValue("undo")) {
            return Invites.bringBack(uid) ? state("This player can play again.") : answer(400, "This player was not removed.");
        }
        return Invites.remove(uid)
                ? state("The player is signed out and blocked. Their save is kept. If they still have your link, make a new one.")
                : answer(404, "There is no such player.");
    }

    private static JSONObject state(String msg) {
        Invites.Invite invite = Invites.current();
        String base = ArknightsApplication.serverConfig.getJSONObject("server").getString("url");
        base = base == null ? "" : base.replaceAll("/+$", "");
        Map<Long, long[]> access = Invites.access();
        long now = System.currentTimeMillis() / 1000;

        JSONArray players = new JSONArray();
        ArknightsApplication.jdbcTemplate.query("SELECT uid, user ->> '$.status.nickName' FROM account"
                        + " WHERE uid IN (SELECT uid FROM account_login) ORDER BY uid",
                (org.springframework.jdbc.core.RowCallbackHandler) r -> {
                    long uid = r.getLong(1);
                    String nick = r.getString(2);
                    long[] a = access.getOrDefault(uid, new long[2]);
                    JSONObject p = new JSONObject(true);
                    p.put("uid", uid);
                    // a new account has no name in the game yet: show what it signs in with
                    p.put("nick", nick == null || nick.isEmpty() ? signInName(uid) : nick);
                    p.put("online", a[0] == 0 && a[1] > 0 && now - a[1] < Invites.ONLINE_S);
                    p.put("lastSeen", a[1]);
                    p.put("removed", a[0] == 1);
                    players.add(p);
                });

        JSONObject out = answer(200, msg);
        out.put("on", invite.on);
        out.put("link", base + "/join/" + invite.code);
        out.put("public", !base.isEmpty() && !base.matches("(?i)https?://(127\\.0\\.0\\.1|localhost|\\[::1\\])(:\\d+)?"));
        out.put("players", players);
        return out;
    }

    private static String signInName(long uid) {
        return AccountLogin.namesOf(uid).stream().findFirst().map(n -> n.name.replace(MAIL_DOMAIN, "")).orElse("");
    }
}
