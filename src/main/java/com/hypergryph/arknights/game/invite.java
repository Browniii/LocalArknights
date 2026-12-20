package com.hypergryph.arknights.game;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.dao.userDao;
import com.hypergryph.arknights.core.pojo.Account;
import java.util.List;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Invitations from other players to a multiplayer room. Only reading is supported: nothing on this server sends one. */
@RestController
@RequestMapping("/invite")
public class invite {

    /** PlayerInviteType has this one value */
    private static final String TYPE = "ACTIVITY";

    /** Request: {"inviteId", "inviteType"}. The answer is the player's own node user.invite.ACTIVITY[inviteId]. */
    @PostMapping(value = {"/refreshInviteList"}, produces = {"application/json;charset=UTF-8"})
    public JSONObject refreshInviteList(@RequestHeader(value = "secret", required = false) String secret,
                                        @RequestBody JSONObject jsonBody) {
        JSONObject result = new JSONObject(true);
        List<Account> accounts = userDao.queryAccountBySecret(secret);
        if (accounts.size() != 1) {
            result.put("result", 2);
            result.put("error", "无法查询到此账户");
            return result;
        }
        JSONObject modified = new JSONObject(true);
        String inviteId = jsonBody.getString("inviteId");
        if (inviteId != null && !inviteId.isEmpty()) {
            JSONObject saved = JSONObject.parseObject(accounts.get(0).getUser()).getJSONObject("invite");
            JSONObject byId = saved == null ? null : saved.getJSONObject(TYPE);
            JSONObject data = byId == null ? null : byId.getJSONObject(inviteId);
            if (data == null) {
                data = new JSONObject(true);
                data.put("closeAccept", false);
                data.put("newInvite", false);
                data.put("inviteList", new JSONArray());
            }
            autoChessPerm.ensurePath(modified, "invite", TYPE).put(inviteId, data);
        }
        result.put("result", 0);
        JSONObject delta = new JSONObject(true);
        delta.put("modified", modified);
        delta.put("deleted", new JSONObject(true));
        result.put("playerDataDelta", delta);
        return result;
    }
}
