package com.hypergryph.arknights.auth;

import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping({"/user"})
public class user {
    public user() {
    }

    @RequestMapping({"/info/v1/need_cloud_auth"})
    public com.alibaba.fastjson.JSONObject need_cloud_auth() {
        com.alibaba.fastjson.JSONObject result = new JSONObject(true);
        result.put("status", 0);
        result.put("msg", "faq");
        return result;
    }


    @RequestMapping({"/v1/guestLogin"})
    public JSONObject GuestLogin() {
        JSONObject result = new JSONObject(true);
        result.put("result", 6);
        result.put("message", "单机版禁止游客登录");
        return result;
    }

    @RequestMapping({"/authenticateUserIdentity"})
    public JSONObject AuthenticateUserIdentity() {
        JSONObject result = new JSONObject(true);
        result.put("result", 0);
        result.put("message", "OK");
        result.put("isMinor", false);
        return result;
    }

    @RequestMapping({"/updateAgreement"})
    public JSONObject updateAgreement() {
        JSONObject result = new JSONObject(true);
        result.put("result", 0);
        result.put("message", "OK");
        result.put("isMinor", false);
        return result;
    }

    @RequestMapping({"/checkIdCard"})
    public JSONObject checkIdCard() {
        JSONObject result = new JSONObject(true);
        result.put("result", 0);
        result.put("message", "OK");
        result.put("isMinor", false);
        return result;
    }

    /** The number a player picked, with the PIN as password or as code. The first PIN of a new number makes the account. */
    private static JSONObject signIn(JSONObject body, String pin, HttpServletRequest request) {
        String number = body.getString("phone") == null ? body.getString("account") : body.getString("phone");
        AccountLogin.Result r = ArknightsApplication.enableServer
                ? AccountLogin.signIn(number, pin == null ? "" : pin, AccountLogin.onHostPc(request), true) : null;
        JSONObject result = new JSONObject(true);
        if (r == null || r.error != null) {
            // 不能用 1：客户端会把 1 当作“需要安全验证”并打开验证码窗口（本地没有验证码，只会显示加载失败）
            String why = r == null ? "server is closed / 服务器维护中" : r.error;
            result.put("status", 100);
            result.put("msg", why);
            result.put("result", 5);
            result.put("errMsg", why);
            return result;
        }
        JSONObject data = new JSONObject(true);
        data.put("token", r.name.token);
        result.put("status", 0);
        result.put("msg", "OK");
        result.put("type", "A");
        result.put("data", data);
        result.put("result", 0);
        result.put("uid", 0);
        result.put("token", r.name.token);
        result.put("isAuthenticate", true);
        result.put("isMinor", false);
        result.put("needAuthenticate", false);
        result.put("isLatestUserAgreement", true);
        return result;
    }

    @PostMapping(value = {"/register", "/auth/v1/token_by_phone_password"}, produces = {"application/json;charset=UTF-8"})
    public JSONObject byPassword(@RequestBody JSONObject body, HttpServletRequest request) {
        ArknightsApplication.LOGGER.info("[/" + ArknightsApplication.getIpAddr(request) + "] " + request.getRequestURI());
        return signIn(body, body.getString("password"), request);
    }

    @PostMapping(value = {"/auth/v2/token_by_phone_code"}, produces = {"application/json;charset=UTF-8"})
    public JSONObject byCode(@RequestBody JSONObject body, HttpServletRequest request) {
        ArknightsApplication.LOGGER.info("[/" + ArknightsApplication.getIpAddr(request) + "] " + request.getRequestURI());
        return signIn(body, body.getString("code"), request);
    }

    @GetMapping("/info/v1/basic")
    public Map<String, Object> getUserInfo(@RequestParam("token") String token, HttpServletRequest request) {
        ArknightsApplication.LOGGER.info("请求用户信息: /user/info/v1/basic");

        AccountLogin.Name name = AccountLogin.enter(token, request);
        if (name == null) {
            ArknightsApplication.LOGGER.warn("无效的 token");
            JSONObject result = new JSONObject(true);
            result.put("status", 1);
            result.put("msg", "Invalid Token");
            return result;
        }

        String email = name.name;
        String phone = name.name;
        String identityNum = String.valueOf(name.uid);
        String identityName = name.name;  // 用邮箱代替身份名称
        String hgId = "1"; // 服务器 ID，通常固定

        // 构造返回数据
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("hgId", hgId);
        data.put("phone", phone);
        data.put("email", email);
        data.put("identityNum", identityNum);
        data.put("identityName", identityName);
        data.put("isMinor", false);
        data.put("isLatestUserAgreement", true);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("status", 0);
        response.put("msg", "OK");
        response.put("data", data);

        return response;
    }

    @PostMapping(
            value = {"/oauth2/v2/grant"},
            produces = {"application/json;charset=UTF-8"}
    )
    public Map<String, Object> grantOAuth(@RequestBody JSONObject JsonBody, HttpServletRequest request) {
        ArknightsApplication.LOGGER.info("请求 OAuth 授权: /oauth2/v2/grant");

        // 从 JSON 请求体中获取 token
        String token = JsonBody.getString("token");
        if (token == null || token.isEmpty()) {
            ArknightsApplication.LOGGER.warn("请求体中缺少 token");
            return Map.of("status", 1, "msg", "Missing Token");
        }

        AccountLogin.Name name = AccountLogin.enter(token, request);
        if (name == null) {
            ArknightsApplication.LOGGER.warn("无效的 token");
            return Map.of("status", 1, "msg", "Invalid Token");
        }
        String uid = String.valueOf(name.uid);

        // 构造返回数据
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("code", AccountLogin.carry(name));
        data.put("uid", uid);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("status", 0);
        response.put("msg", "OK");
        response.put("data", data);
        response.put("type","A");

        return response;
    }

    @PostMapping(
            value = {"/online/v1/loginout"},
            produces = {"application/json;charset=UTF-8"}
    )
    public JSONObject LoginOut(@RequestBody JSONObject JsonBody, HttpServletResponse response, HttpServletRequest request) {
        String clientIp = ArknightsApplication.getIpAddr(request);
        ArknightsApplication.LOGGER.info("[/" + clientIp + "] /user/online/v1/loginout");
        JSONObject jsonObject = new JSONObject(true);
        jsonObject.put("status", 0);
        jsonObject.put("msg", "OK");
        jsonObject.put("type", "A");
        return jsonObject;
    }

    /** A forgotten PIN can only be replaced by the host, in the GM panel. */
    @PostMapping(value = {"/forget_password"}, produces = {"application/json;charset=UTF-8"})
    public JSONObject forgetPassword() {
        JSONObject result = new JSONObject(true);
        result.put("result", 1);
        result.put("status", 100);
        result.put("msg", "ask the host to set a new PIN / 请联系服主重置PIN");
        return result;
    }
}
