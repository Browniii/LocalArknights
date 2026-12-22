package com.hypergryph.arknights;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.auth.AccountLogin;
import com.hypergryph.arknights.auth.AccountMerge;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** GM panel: the names an account signs in with, its PIN, and combining two accounts. Host PC only (AdminGuardFilter). */
@RestController
public class AccountAdminController {

    private static JSONObject answer(int code, String msg) {
        JSONObject o = new JSONObject(true);
        o.put("code", code);
        o.put("msg", msg);
        return o;
    }

    static JSONArray names(long uid) {
        JSONArray l = new JSONArray();
        for (AccountLogin.Name n : AccountLogin.namesOf(uid)) {
            JSONObject o = new JSONObject(true);
            o.put("name", n.name);
            o.put("region", n.region);
            l.add(o);
        }
        return l;
    }

    @GetMapping(value = "/admin/account/names", produces = "application/json;charset=UTF-8")
    public JSONObject names(@RequestHeader(value = "GMKey", required = false) String key, @RequestParam long uid) {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) {
            return refused;
        }
        JSONObject out = answer(200, "ok");
        out.put("names", names(uid));
        out.put("hasPin", AccountLogin.hasPin(uid));
        out.put("combined", AccountMerge.history());
        return out;
    }

    /** Body: {uid, pin} · {uid, name} · {keep, other} · {id}, depending on what is asked. */
    @PostMapping(value = "/admin/account/{what}", produces = "application/json;charset=UTF-8")
    public JSONObject change(@RequestHeader(value = "GMKey", required = false) String key, @PathVariable String what, @RequestBody JSONObject body) {
        JSONObject refused = OperatorAdminController.refuse(key);
        if (refused != null) {
            return refused;
        }
        long uid = body.getLongValue("uid");
        try {
            switch (what) {
                case "pin":
                    AccountLogin.setPin(uid, body.getString("pin"));
                    return answer(200, "The new PIN works in both games.");
                case "link": {
                    String no = AccountLogin.link(uid, body.getString("name"));
                    return no == null ? answer(200, "linked") : answer(400, "taken".equals(no) ? "Another account uses this name. Combine the two accounts instead." : no);
                }
                case "unlink": {
                    String no = AccountLogin.unlink(uid, body.getString("name"));
                    return no == null ? answer(200, "removed") : answer(400, no);
                }
                case "combine-preview": {
                    JSONObject out = answer(200, "ok");
                    out.put("preview", AccountMerge.preview(body.getLongValue("keep"), body.getLongValue("other")));
                    return out;
                }
                case "combine": {
                    JSONObject out = answer(200, "The accounts are one now. Sign in again in both games.");
                    out.put("id", AccountMerge.merge(body.getLongValue("keep"), body.getLongValue("other")));
                    return out;
                }
                case "combine-undo":
                    AccountMerge.undo(body.getLongValue("id"));
                    return answer(200, "The accounts are apart again.");
                default:
                    return answer(404, "unknown action");
            }
        } catch (IllegalArgumentException e) {
            return answer(400, e.getMessage());
        }
    }
}
