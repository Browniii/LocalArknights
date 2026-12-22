package com.hypergryph.arknights;

import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.update.GameUpdate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** GM panel: game versions and automatic updates of the game data. Host PC only (AdminGuardFilter). */
@RestController
public class UpdateAdminController {

    @GetMapping(value = "/admin/update/status", produces = "application/json;charset=UTF-8")
    public JSONObject status(@RequestHeader(value = "GMKey", required = false) String key) {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) {
            return refused;
        }
        JSONObject out = new JSONObject(true);
        out.put("code", 200);
        out.putAll(GameUpdate.status());
        return out;
    }

    @PostMapping(value = "/admin/update/{what}", produces = "application/json;charset=UTF-8")
    public JSONObject change(@RequestHeader(value = "GMKey", required = false) String key, @PathVariable String what) throws Exception {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) {
            return refused;
        }
        JSONObject out = new JSONObject(true);
        out.put("code", 200);
        if ("check".equals(what)) {
            GameUpdate.checkNow();
            out.put("msg", "Checking now. This can take a few minutes.");
        } else if ("go-back".equals(what)) {
            try {
                GameUpdate.goBack();
                out.put("msg", "The older game data comes back the next time the server starts.");
            } catch (IllegalArgumentException e) {
                out.put("code", 400);
                out.put("msg", e.getMessage());
            }
        } else {
            out.put("code", 404);
            out.put("msg", "unknown action");
        }
        return out;
    }
}
