package com.hypergryph.arknights;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.auth.YostarPin;
import com.hypergryph.arknights.core.function.EnCatalog;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Player panel (/player): friends sign in with their game e-mail + PIN and manage their own
 * account only. Every action is done for the signed-in uid; the GM key never leaves the server.
 */
@RestController
public class PlayerPanelController {
    private static final long SESSION_MS = 12 * 60 * 60 * 1000L;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Map<String, Session> SESSIONS = new ConcurrentHashMap<>();
    private static final String COOKIE = "lark_player";

    private static final class Session {
        final long uid;
        final String email;
        final long until;

        Session(long uid, String email) {
            this.uid = uid;
            this.email = email;
            this.until = System.currentTimeMillis() + SESSION_MS;
        }
    }

    @Autowired
    private Admin admin;
    @Autowired
    private OperatorAdminController operators;

    private static String gmKey() {
        return ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey");
    }

    private static JSONObject msg(int code, String text) {
        JSONObject o = new JSONObject(true);
        o.put("code", code);
        o.put("msg", text);
        return o;
    }

    private static Session session(String token) {
        if (token == null) return null;
        Session s = SESSIONS.get(token);
        if (s == null) return null;
        if (s.until < System.currentTimeMillis()) {
            SESSIONS.remove(token);
            return null;
        }
        return s;
    }

    // ───────────── page ─────────────

    @GetMapping(value = {"/player", "/player/"}, produces = "text/html;charset=UTF-8")
    public String page() throws Exception {
        File f = new File(System.getProperty("user.dir"), "player.html");
        return f.isFile() ? Files.readString(f.toPath(), StandardCharsets.UTF_8) : "player.html is missing";
    }

    // ───────────── sign in ─────────────

    @PostMapping(value = "/player/api/login", produces = "application/json;charset=UTF-8")
    public JSONObject login(@RequestBody JSONObject body, HttpServletRequest request, HttpServletResponse response) {
        YostarPin.Result r = YostarPin.signIn(body.getString("email"), body.getString("pin"), true, false);
        if (r.error != null) {
            return msg(401, r.error);
        }
        byte[] b = new byte[24];
        RANDOM.nextBytes(b);
        StringBuilder token = new StringBuilder();
        for (byte x : b) token.append(String.format("%02x", x));
        SESSIONS.put(token.toString(), new Session(r.account.getUid(), r.account.getPhone()));
        boolean https = request.getHeader("Cf-Connecting-Ip") != null || request.isSecure();
        response.addHeader("Set-Cookie", COOKIE + "=" + token + "; Path=/player; HttpOnly; SameSite=Strict; Max-Age="
                + (SESSION_MS / 1000) + (https ? "; Secure" : ""));
        ArknightsApplication.LOGGER.info("[player] {} signed in to the player panel", r.account.getPhone());
        return msg(200, "ok");
    }

    @PostMapping(value = "/player/api/logout", produces = "application/json;charset=UTF-8")
    public JSONObject logout(@CookieValue(value = COOKIE, required = false) String token, HttpServletResponse response) {
        if (token != null) SESSIONS.remove(token);
        response.addHeader("Set-Cookie", COOKIE + "=; Path=/player; Max-Age=0");
        return msg(200, "ok");
    }

    @GetMapping(value = "/player/api/me", produces = "application/json;charset=UTF-8")
    public JSONObject me(@CookieValue(value = COOKIE, required = false) String token) {
        Session s = session(token);
        if (s == null) return msg(401, "sign in");
        JSONObject user = OperatorAdminController.loadUser(s.uid);
        JSONObject out = msg(200, "ok");
        out.put("uid", s.uid);
        out.put("email", s.email);
        JSONObject status = user == null ? null : user.getJSONObject("status");
        out.put("hasSave", status != null);
        if (status != null) {
            out.put("nickName", status.getString("nickName"));
            out.put("level", status.getIntValue("level"));
            JSONObject flags = status.getJSONObject("flags");
            out.put("tutorialDone", flags != null && flags.getIntValue("obt/guide/l0-0/0_home_ui") == 1);
        }
        return out;
    }

    // ───────────── what can be given ─────────────

    private static boolean isGlobal(Session s) {
        return s.email != null && s.email.contains("@");
    }

    @GetMapping(value = "/player/api/catalog", produces = "application/json;charset=UTF-8")
    public JSONObject catalog(@CookieValue(value = COOKIE, required = false) String token) {
        Session s = session(token);
        if (s == null) return msg(401, "sign in");
        boolean en = isGlobal(s);
        JSONArray ops = new JSONArray();
        JSONObject chars = ArknightsApplication.characterJson;
        if (chars != null) {
            for (String id : chars.keySet()) {
                JSONObject c = chars.getJSONObject(id);
                if (!id.startsWith("char_") || c == null || c.getBooleanValue("isNotObtainable")) continue;
                if (en && !EnCatalog.enHasChar(id)) continue;
                JSONObject o = new JSONObject(true);
                o.put("id", id);
                String enName = EnCatalog.charName(id);
                o.put("name", en && enName != null ? enName : c.getString("name"));
                o.put("alt", c.getString("appellation"));
                o.put("stars", c.getString("rarity").replace("TIER_", ""));
                o.put("prof", c.getString("profession"));
                ops.add(o);
            }
        }
        JSONArray items = new JSONArray();
        JSONObject table = ArknightsApplication.itemTable;
        if (table != null) {
            for (String id : table.keySet()) {
                JSONObject it = table.getJSONObject(id);
                if (it == null) continue;
                String type = it.getString("itemType");
                if (type == null || "NONE".equals(type)) continue;
                if (en && !EnCatalog.enHasItem(id)) continue;
                JSONObject o = new JSONObject(true);
                o.put("id", id);
                String enName = EnCatalog.itemName(id);
                o.put("name", en && enName != null ? enName : it.getString("name"));
                o.put("type", type);
                items.add(o);
            }
        }
        JSONObject out = msg(200, "ok");
        out.put("global", en);
        out.put("operators", ops);
        out.put("items", items);
        return out;
    }

    // ───────────── actions (own account only) ─────────────

    @PostMapping(value = "/player/api/action", produces = "application/json;charset=UTF-8")
    public JSONObject action(@CookieValue(value = COOKIE, required = false) String token, @RequestBody JSONObject body) {
        Session s = session(token);
        if (s == null) return msg(401, "sign in");
        String kind = body.getString("kind");
        String id = body.getString("id");
        long uid = s.uid; // never taken from the request
        boolean en = isGlobal(s);
        try {
            switch (kind == null ? "" : kind) {
                case "skipTutorial":
                    return admin.skipTutorial(gmKey(), uid);
                case "char":
                case "maxChar": {
                    if (id == null || (en && !EnCatalog.enHasChar(id))) return msg(400, "not available on this server");
                    JSONObject req = new JSONObject(true);
                    req.put("uid", uid);
                    JSONArray ids = new JSONArray();
                    ids.add(id);
                    req.put("charIds", ids);
                    JSONObject got = operators.recruit(gmKey(), req);
                    if ("maxChar".equals(kind) && got.getIntValue("code") == 200) {
                        JSONObject t = new JSONObject(true);
                        t.put("uid", uid);
                        t.put("charIds", ids);
                        t.put("set", maxSet());
                        got = operators.train(gmKey(), t);
                    }
                    return got;
                }
                case "maxAll": {
                    JSONObject t = new JSONObject(true);
                    t.put("uid", uid);
                    t.put("charIds", "owned");
                    t.put("set", maxSet());
                    return operators.train(gmKey(), t);
                }
                case "item": {
                    if (id == null || (en && !EnCatalog.enHasItem(id))) return msg(400, "not available on this server");
                    JSONObject def = ArknightsApplication.itemTable.getJSONObject(id);
                    if (def == null) return msg(400, "unknown item");
                    int count = Math.max(1, Math.min(body.getIntValue("count"), 999999));
                    return admin.item(gmKey(), uid, def.getString("itemType"), id, count);
                }
                case "pin": {
                    String pin = body.getString("pin");
                    if (!YostarPin.validPin(pin)) return msg(400, "PIN: 4 to 8 digits");
                    YostarPin.setPin(uid, s.email, pin);
                    return msg(200, "PIN changed: use it next time you log in, in the game too");
                }
                default:
                    return msg(400, "unknown action");
            }
        } catch (Exception e) {
            ArknightsApplication.LOGGER.warn("[player] {} action {} failed: {}", s.email, kind, e.toString());
            return msg(500, "failed: " + e.getMessage());
        }
    }

    private static JSONObject maxSet() {
        JSONObject set = new JSONObject(true);
        set.put("phase", 2);
        set.put("level", 90);
        set.put("skill", 7);
        JSONArray m = new JSONArray();
        m.add(3);
        m.add(3);
        m.add(3);
        set.put("mastery", m);
        set.put("potential", 5);
        set.put("trust", 200);
        set.put("module", 3);
        return set;
    }
}
