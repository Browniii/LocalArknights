package com.hypergryph.arknights;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.auth.AccountLogin;
import com.hypergryph.arknights.auth.AccountMerge;
import com.hypergryph.arknights.auth.Invites;
import com.hypergryph.arknights.core.function.EnCatalog;
import com.hypergryph.arknights.core.region.RegionContext;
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
    private static final String REMOVED = "The host removed this account. Ask them to let you in again. / 服主已移除此账号，请联系服主恢复";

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
        if (s.until < System.currentTimeMillis() || Invites.removed(s.uid)) {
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
        AccountLogin.Result r = AccountLogin.prove(body.getString("email"), body.getString("pin"));
        if (r.error != null) {
            return msg(401, r.error);
        }
        if (Invites.removed(r.name.uid)) {
            return msg(403, REMOVED);
        }
        byte[] b = new byte[24];
        RANDOM.nextBytes(b);
        StringBuilder token = new StringBuilder();
        for (byte x : b) token.append(String.format("%02x", x));
        SESSIONS.put(token.toString(), new Session(r.name.uid, r.name.name));
        boolean https = request.getHeader("Cf-Connecting-Ip") != null || request.isSecure();
        response.addHeader("Set-Cookie", COOKIE + "=" + token + "; Path=/player; HttpOnly; SameSite=Strict; Max-Age="
                + (SESSION_MS / 1000) + (https ? "; Secure" : ""));
        ArknightsApplication.LOGGER.info("[player] uid={} signed in to the player panel", r.name.uid);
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
        out.put("names", AccountAdminController.names(s.uid));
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
        // an account that is also used in the CN game may have what only CN has
        return AccountLogin.namesOf(s.uid).stream().noneMatch(n -> RegionContext.CN.equals(n.region));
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
                // the other game: a free name is linked, a used one is combined after its PIN and a look at the result
                case "link": {
                    String name = AccountLogin.clean(body.getString("name"));
                    String region = AccountLogin.regionOf(name);
                    if (region == null) return why("bad_name", "Use an e-mail, or a number with 11 digits.");
                    String no = AccountLogin.link(uid, name);
                    if (no == null) return msg(200, "Linked. Sign in to the other game with this name and the same PIN.");
                    if ("taken".equals(no)) return why("taken", "This name already has its own save. You can combine the two.");
                    return why("has_one", "This account already has " + (RegionContext.EN.equals(region) ? "an e-mail." : "a number."));
                }
                case "combinePreview":
                case "combine": {
                    AccountLogin.Result other = AccountLogin.prove(body.getString("name"), body.getString("pin"));
                    // one answer for a wrong name and a wrong PIN, so nobody learns which names exist
                    if (other.error != null) return why("wrong_other", "That name and PIN do not fit together. After 5 wrong tries, wait 10 minutes.");
                    if (other.name.uid == uid) return why("yours", "This name is already yours.");
                    if (Invites.removed(other.name.uid)) return why("removed", REMOVED);
                    if (!hasSave(uid) || !hasSave(other.name.uid)) {
                        return why("no_save", "One of the two has never opened the game. Open the game with it once, then try again.");
                    }
                    if ("combinePreview".equals(kind)) {
                        JSONObject out = msg(200, "ok");
                        JSONObject preview = AccountMerge.preview(uid, other.name.uid);
                        preview.put("newOperatorNames", operatorNames(preview.getJSONArray("newOperators"), en));
                        out.put("preview", preview);
                        return out;
                    }
                    AccountMerge.merge(uid, other.name.uid);
                    return msg(200, "Both games open the same save now. Sign in again in each game.");
                }
                case "pin": {
                    String pin = body.getString("pin");
                    if (!AccountLogin.validPin(pin)) return msg(400, "The PIN has 6 digits");
                    AccountLogin.setPin(uid, pin);
                    return msg(200, "PIN changed: use it next time you sign in, in both games");
                }
                default:
                    return msg(400, "unknown action");
            }
        } catch (Exception e) {
            ArknightsApplication.LOGGER.warn("[player] uid={} action {} failed: {}", s.uid, kind, e.toString());
            return msg(500, "failed: " + e.getMessage());
        }
    }

    /** A refusal the page can say in its own words; {@code text} is what older copies of the page show. */
    private static JSONObject why(String error, String text) {
        JSONObject o = msg(400, text);
        o.put("error", error);
        return o;
    }

    private static boolean hasSave(long uid) {
        JSONObject user = OperatorAdminController.loadUser(uid);
        return user != null && user.getJSONObject("troop") != null && user.getJSONObject("troop").getJSONObject("chars") != null;
    }

    private static JSONArray operatorNames(JSONArray ids, boolean en) {
        JSONArray names = new JSONArray();
        JSONObject chars = ArknightsApplication.characterJson;
        for (int i = 0; ids != null && i < ids.size(); i++) {
            String id = ids.getString(i);
            String enName = EnCatalog.charName(id);
            JSONObject c = chars == null ? null : chars.getJSONObject(id);
            names.add(en && enName != null ? enName : c == null ? id : c.getString("name"));
        }
        return names;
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
