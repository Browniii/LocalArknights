package com.hypergryph.arknights;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.dao.userDao;
import com.hypergryph.arknights.core.pojo.Account;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;

@RestController
public class AdminWebController {

    private static boolean isLoopback(HttpServletRequest request) {
        if (request == null) {
            return false;
        }
        String ip = request.getRemoteAddr();
        return "127.0.0.1".equals(ip) || "::1".equals(ip) || "0:0:0:0:0:0:0:1".equals(ip);
    }

    private static boolean checkKey(String gmKey, HttpServletRequest request) {
        if (isLoopback(request)) {
            return true;
        }
        String expect = ArknightsApplication.serverConfig == null ? null
                : ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey");
        return expect != null && expect.equals(gmKey);
    }

    @GetMapping(value = {"/admin/local-key"}, produces = "application/json;charset=UTF-8")
    public JSONObject localKey(HttpServletRequest request) {
        JSONObject out = new JSONObject(true);
        if (!isLoopback(request)) {
            out.put("code", 403);
            out.put("msg", "Loopback only");
            return out;
        }
        String key = ArknightsApplication.serverConfig == null ? ""
                : ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey");
        out.put("code", 200);
        out.put("gmKey", key == null ? "" : key);
        return out;
    }

    @GetMapping(value = {"/admin/panel", "/admin.html"}, produces = "text/html;charset=UTF-8")
    public ResponseEntity<String> adminPanel() {
        try {
            File f = new File(System.getProperty("user.dir"), "admin.html");
            if (!f.exists() || !f.isFile()) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .contentType(MediaType.valueOf("text/plain;charset=UTF-8"))
                        .body("admin.html not found in " + System.getProperty("user.dir"));
            }
            String html = Files.readString(f.toPath(), StandardCharsets.UTF_8);
            return ResponseEntity.ok()
                    .contentType(MediaType.valueOf("text/html;charset=UTF-8"))
                    .body(html);
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .contentType(MediaType.valueOf("text/plain;charset=UTF-8"))
                    .body("Failed to read admin.html: " + e.getMessage());
        }
    }

    @GetMapping(value = {"/admin/catalog"}, produces = "application/json;charset=UTF-8")
    public JSONObject adminCatalog(@RequestHeader(value = "GMKey", required = false) String gmKey,
                                   HttpServletRequest request) {
        JSONObject out = new JSONObject(true);
        if (!checkKey(gmKey, request)) {
            out.put("code", 401);
            out.put("msg", "Unauthorized");
            return out;
        }

        // 1. Accounts from MySQL
        JSONArray accounts = new JSONArray();
        try {
            if (ArknightsApplication.jdbcTemplate != null) {
                List<Map<String, Object>> rows = ArknightsApplication.jdbcTemplate.queryForList(
                        "SELECT uid, phone FROM account ORDER BY uid ASC LIMIT 100");
                for (Map<String, Object> r : rows) {
                    JSONObject a = new JSONObject(true);
                    a.put("uid", r.get("uid"));
                    a.put("phone", r.get("phone"));
                    accounts.add(a);
                }
            }
        } catch (Exception ignore) {
        }

        // 2. Obtainable operators
        JSONArray chars = new JSONArray();
        if (ArknightsApplication.characterJson != null) {
            for (String charId : ArknightsApplication.characterJson.keySet()) {
                if (charId == null || !charId.startsWith("char_")) {
                    continue;
                }
                JSONObject c = ArknightsApplication.characterJson.getJSONObject(charId);
                if (c == null || c.getBooleanValue("isNotObtainable")
                        || !com.hypergryph.arknights.core.function.EnCatalog.allowChar(charId)) {
                    continue;
                }
                JSONObject row = new JSONObject(true);
                row.put("id", charId);
                row.put("name", c.getString("name"));
                String enName = com.hypergryph.arknights.core.function.EnCatalog.charName(charId);
                row.put("en", enName != null ? enName : c.getString("appellation"));
                row.put("rarity", c.getString("rarity"));
                row.put("prof", c.getString("profession"));
                row.put("subProf", c.getString("subProfessionId"));
                chars.add(row);
            }
        }

        // 3. Items (with iconId)
        JSONArray items = new JSONArray();
        if (ArknightsApplication.itemTable != null) {
            for (String itemId : ArknightsApplication.itemTable.keySet()) {
                JSONObject it = ArknightsApplication.itemTable.getJSONObject(itemId);
                if (it == null || !com.hypergryph.arknights.core.function.EnCatalog.allowItem(itemId)) {
                    continue;
                }
                JSONObject row = new JSONObject(true);
                row.put("id", itemId);
                row.put("name", it.getString("name"));
                row.put("type", it.getString("itemType"));
                row.put("rarity", it.getString("rarity"));
                row.put("iconId", it.getString("iconId"));
                items.add(row);
            }
        }

        // 4. Character skins (with avatarId for visual gallery)
        JSONArray skins = new JSONArray();
        if (ArknightsApplication.skinTable != null) {
            for (String skinId : ArknightsApplication.skinTable.keySet()) {
                JSONObject sk = ArknightsApplication.skinTable.getJSONObject(skinId);
                if (sk == null || !com.hypergryph.arknights.core.function.EnCatalog.allowSkin(skinId)) {
                    continue;
                }
                JSONObject ds = sk.getJSONObject("displaySkin");
                String skinName = ds == null ? null : ds.getString("skinName");
                String groupName = ds == null ? null : ds.getString("skinGroupName");
                if (skinName == null || skinName.isEmpty()) {
                    continue;
                }
                JSONObject row = new JSONObject(true);
                row.put("id", skinId);
                row.put("charId", sk.getString("charId"));
                row.put("avatarId", sk.getString("avatarId"));
                row.put("name", skinName);
                row.put("group", groupName);
                skins.add(row);
            }
        }

        out.put("code", 200);
        out.put("accounts", accounts);
        out.put("characters", chars);
        out.put("items", items);
        out.put("skins", skins);
        return out;
    }

    @GetMapping(value = {"/admin/player/summary"}, produces = "application/json;charset=UTF-8")
    public JSONObject playerSummary(@RequestHeader(value = "GMKey", required = false) String gmKey,
                                    @RequestParam Long uid,
                                    HttpServletRequest request) {
        JSONObject out = new JSONObject(true);
        if (!checkKey(gmKey, request)) {
            out.put("code", 401);
            out.put("msg", "Unauthorized");
            return out;
        }
        List<Account> users = userDao.queryAccountByUid(uid);
        if (users == null || users.size() != 1) {
            out.put("code", 404);
            out.put("msg", "Account not found");
            return out;
        }
        JSONObject userData = JSONObject.parseObject(users.get(0).getUser());
        JSONObject status = userData.getJSONObject("status");
        JSONObject statusSummary = new JSONObject(true);
        if (status != null) {
            statusSummary.put("nickName", status.getString("nickName"));
            statusSummary.put("level", status.getIntValue("level"));
            statusSummary.put("diamond", status.getIntValue("androidDiamond"));
            statusSummary.put("orundum", status.getIntValue("diamondShard"));
            statusSummary.put("gold", status.getIntValue("gold"));
            statusSummary.put("ap", status.getIntValue("ap"));
            statusSummary.put("gachaTicket", status.getIntValue("gachaTicket"));
            statusSummary.put("tenGachaTicket", status.getIntValue("tenGachaTicket"));
            statusSummary.put("recruitLicense", status.getIntValue("recruitLicense"));
        }

        JSONObject ownedChars = new JSONObject(true);
        JSONObject troop = userData.getJSONObject("troop");
        JSONObject chars = troop == null ? null : troop.getJSONObject("chars");
        if (chars != null) {
            for (String instKey : chars.keySet()) {
                JSONObject c = chars.getJSONObject(instKey);
                if (c == null) {
                    continue;
                }
                String cid = c.getString("charId");
                if (cid == null || cid.isEmpty()) {
                    continue;
                }
                JSONObject row = new JSONObject(true);
                row.put("instId", c.getIntValue("instId"));
                row.put("level", c.getIntValue("level"));
                row.put("evolvePhase", c.getIntValue("evolvePhase"));
                row.put("potentialRank", c.getIntValue("potentialRank"));
                row.put("mainSkillLvl", c.getIntValue("mainSkillLvl"));
                row.put("favorPoint", c.getIntValue("favorPoint"));
                row.put("skin", c.getString("skin"));
                ownedChars.put(cid, row);
            }
        }

        JSONArray ownedSkins = new JSONArray();
        JSONObject skinObj = userData.getJSONObject("skin");
        JSONObject charSkins = skinObj == null ? null : skinObj.getJSONObject("characterSkins");
        if (charSkins != null) {
            for (String sid : charSkins.keySet()) {
                if (charSkins.getIntValue(sid) > 0) {
                    ownedSkins.add(sid);
                }
            }
        }

        out.put("code", 200);
        out.put("uid", uid);
        out.put("status", statusSummary);
        out.put("ownedChars", ownedChars);
        out.put("ownedSkins", ownedSkins);
        return out;
    }
}
