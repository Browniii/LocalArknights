package com.hypergryph.arknights;

import com.alibaba.fastjson.JSONObject;
import java.util.Iterator;
import java.util.Map;
import javax.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class network {
    public network() {
    }

    /** 国际服 gs.arknights.global:8443/checkHealth 健康检查，官方返回 200 即可。 */
    @RequestMapping({"/checkHealth"})
    public JSONObject checkHealth() {
        JSONObject ok = new JSONObject(true);
        ok.put("status", 0);
        return ok;
    }

    @RequestMapping({"/"})
    public JSONObject network_config(HttpServletRequest request) {
        String clientIp = ArknightsApplication.getIpAddr(request);
        // 国际服新 SDK (en-sdk-api.yostarplat.com/) 只做连通性检查，官方回 Hello world。
        String fwdHost = request.getHeader("X-Lark-Host");
        if (fwdHost == null) {
            fwdHost = request.getHeader("X-Forwarded-Host");
        }
        if (fwdHost != null && fwdHost.toLowerCase().contains("yostarplat")) {
            JSONObject hello = new JSONObject(true);
            hello.put("Code", 200);
            hello.put("Msg", "OK");
            hello.put("Data", "Hello world");
            return hello;
        }
        ArknightsApplication.LOGGER.info("[/" + clientIp + "] /config/prod/official/network_config");
        JSONObject server_network = ArknightsApplication.serverConfig.getJSONObject("network");
        JSONObject network = new JSONObject(true);
        network.put("sign", server_network.getString("sign"));
        JSONObject content = new JSONObject(true);
        JSONObject configs = server_network.getJSONObject("configs");
        content.put("configVer", server_network.getString("configVer"));
        content.put("funcVer", server_network.getString("funcVer"));
        Iterator var7 = configs.entrySet().iterator();

        while(var7.hasNext()) {
            Map.Entry entry = (Map.Entry)var7.next();
            JSONObject funcNetwork = configs.getJSONObject(entry.getKey().toString()).getJSONObject("network");
            com.hypergryph.arknights.core.function.resolveConfig.expandNetwork(funcNetwork);
        }

        content.put("configs", configs);
        network.put("content", content.toJSONString());
        return network;
    }
}
