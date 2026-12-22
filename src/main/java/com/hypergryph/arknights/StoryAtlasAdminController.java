package com.hypergryph.arknights;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.dao.userDao;
import com.hypergryph.arknights.core.function.EnCatalog;
import com.hypergryph.arknights.core.function.LivePush;
import com.hypergryph.arknights.core.function.StoryAtlasHelper;
import java.util.*;
import org.springframework.web.bind.annotation.*;

/**
 * GM Panel endpoints for the integrated Story Atlas tab:
 *  - GET  /admin/atlas/data?uid=...  -> full atlas + live owned/claimed status for account
 *  - POST /admin/atlas/sync          -> one-click catch-up sync for already-cleared stages & Archive reads
 *  - POST /admin/atlas/grant         -> manually grant a Story Atlas operator (+ linked companions)
 */
@RestController
public class StoryAtlasAdminController {

    private static Set<String> ownedCharIds(JSONObject user) {
        Set<String> out = new LinkedHashSet<>();
        JSONObject chars = OperatorAdminController.charsOf(user);
        if (chars == null) return out;
        for (String inst : chars.keySet()) {
            JSONObject c = chars.getJSONObject(inst);
            if (c == null) continue;
            String cid = c.getString("charId");
            if (cid != null) {
                out.add(cid);
                if ("char_002_amiya".equals(cid)) {
                    JSONObject tmpl = c.getJSONObject("tmpl");
                    if (tmpl != null) {
                        out.addAll(tmpl.keySet());
                    }
                }
            }
        }
        return out;
    }

    @GetMapping(value = "/admin/atlas/data", produces = "application/json;charset=UTF-8")
    public JSONObject data(@RequestHeader(value = "GMKey", required = false) String key,
                           @RequestParam(required = false) Long uid) {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) return refused;

        JSONObject catalog = StoryAtlasHelper.getCatalog();
        JSONObject user = uid == null ? null : OperatorAdminController.loadUser(uid);
        Set<String> owned = ownedCharIds(user);
        Set<String> claimed = new LinkedHashSet<>();
        Set<String> pending = new LinkedHashSet<>();
        if (user != null) {
            JSONObject cl = user.getJSONObject(StoryAtlasHelper.CLAIMED_KEY);
            if (cl != null) {
                for (String id : cl.keySet()) {
                    if (id.startsWith("char_")) claimed.add(id); // old saves also hold a counter here
                }
            }
            JSONObject pd = user.getJSONObject(StoryAtlasHelper.PENDING_KEY);
            if (pd != null) pending.addAll(pd.keySet());
        }

        JSONObject out = new JSONObject(true);
        out.put("code", 200);
        out.put("enabled", StoryAtlasHelper.isEnabled());
        out.put("uid", uid);
        out.put("enMode", EnCatalog.enMode());
        out.put("owned", new JSONArray(new ArrayList<>(owned)));
        out.put("claimed", new JSONArray(new ArrayList<>(claimed)));
        out.put("pending", new JSONArray(new ArrayList<>(pending)));
        out.put("stories", catalog.getJSONArray("stories"));
        out.put("operators", catalog.getJSONArray("operators"));
        out.put("ignored", catalog.getJSONArray("ignored"));
        out.put("records", catalog.getJSONArray("records"));
        return out;
    }

    @PostMapping(value = "/admin/atlas/sync", produces = "application/json;charset=UTF-8")
    public JSONObject sync(@RequestHeader(value = "GMKey", required = false) String key,
                           @RequestBody JSONObject body) {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) return refused;
        Long uid = body == null ? null : body.getLong("uid");
        if (uid == null) return OperatorAdminController.fail(400, "uid required");

        synchronized (ArknightsApplication.userLock(uid)) {
            JSONObject user = OperatorAdminController.loadUser(uid);
            if (OperatorAdminController.charsOf(user) == null) {
                return OperatorAdminController.fail(409, "This account has no save yet. Log in to the game once first.");
            }
            String before = OperatorAdminController.toJson(user);
            // operators waiting in the save mean this player is on EN: the button must not hand them out early
            JSONObject waiting = user.getJSONObject(StoryAtlasHelper.PENDING_KEY);
            boolean isEn = EnCatalog.enMode() || (waiting != null && !waiting.isEmpty());
            List<String> granted = StoryAtlasHelper.syncClearedStages(user, uid, isEn);
            if (!granted.isEmpty()) {
                OperatorAdminController.backup(uid, before, "atlas", granted.size());
                userDao.setUserData(uid, user);
            }
            JSONObject out = new JSONObject(true);
            out.put("code", 200);
            out.put("changed", granted.size());
            out.put("granted", new JSONArray(new ArrayList<>(granted)));
            out.put("owned", new JSONArray(new ArrayList<>(ownedCharIds(user))));
            out.put("backups", OperatorAdminController.listBackups(uid));
            out.put("live", LivePush.online(uid));
            return out;
        }
    }

    @PostMapping(value = "/admin/atlas/grant", produces = "application/json;charset=UTF-8")
    public JSONObject grant(@RequestHeader(value = "GMKey", required = false) String key,
                            @RequestBody JSONObject body) {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) return refused;
        Long uid = body == null ? null : body.getLong("uid");
        String charId = body == null ? null : body.getString("charId");
        if (uid == null || charId == null || charId.isEmpty()) {
            return OperatorAdminController.fail(400, "uid and charId required");
        }
        synchronized (ArknightsApplication.userLock(uid)) {
            JSONObject user = OperatorAdminController.loadUser(uid);
            if (OperatorAdminController.charsOf(user) == null) {
                return OperatorAdminController.fail(409, "This account has no save yet. Log in to the game once first.");
            }
            String before = OperatorAdminController.toJson(user);
            boolean isEn = EnCatalog.enMode();
            List<String> granted = StoryAtlasHelper.grantSingle(user, uid, charId, isEn);
            if (!granted.isEmpty()) {
                OperatorAdminController.backup(uid, before, "atlas", granted.size());
                userDao.setUserData(uid, user);
            }
            JSONObject out = new JSONObject(true);
            out.put("code", 200);
            out.put("changed", granted.size());
            out.put("granted", new JSONArray(new ArrayList<>(granted)));
            out.put("owned", new JSONArray(new ArrayList<>(ownedCharIds(user))));
            out.put("backups", OperatorAdminController.listBackups(uid));
            out.put("live", LivePush.online(uid));
            return out;
        }
    }

    @PostMapping(value = "/admin/atlas/grantBatch", produces = "application/json;charset=UTF-8")
    public JSONObject grantBatch(@RequestHeader(value = "GMKey", required = false) String key,
                                 @RequestBody JSONObject body) {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) return refused;
        Long uid = body == null ? null : body.getLong("uid");
        JSONArray charIds = body == null ? null : body.getJSONArray("charIds");
        if (uid == null || charIds == null || charIds.isEmpty()) {
            return OperatorAdminController.fail(400, "uid and charIds required");
        }
        synchronized (ArknightsApplication.userLock(uid)) {
            JSONObject user = OperatorAdminController.loadUser(uid);
            if (OperatorAdminController.charsOf(user) == null) {
                return OperatorAdminController.fail(409, "This account has no save yet. Log in to the game once first.");
            }
            String before = OperatorAdminController.toJson(user);
            boolean isEn = EnCatalog.enMode();
            List<String> granted = new ArrayList<>();
            for (int i = 0; i < charIds.size(); i++) {
                String cid = charIds.getString(i);
                if (cid != null && !cid.isEmpty()) {
                    granted.addAll(StoryAtlasHelper.grantSingle(user, uid, cid, isEn));
                }
            }
            if (!granted.isEmpty()) {
                OperatorAdminController.backup(uid, before, "atlas", granted.size());
                userDao.setUserData(uid, user);
            }
            JSONObject out = new JSONObject(true);
            out.put("code", 200);
            out.put("changed", granted.size());
            out.put("granted", new JSONArray(new ArrayList<>(granted)));
            out.put("owned", new JSONArray(new ArrayList<>(ownedCharIds(user))));
            out.put("backups", OperatorAdminController.listBackups(uid));
            out.put("live", LivePush.online(uid));
            return out;
        }
    }
}
