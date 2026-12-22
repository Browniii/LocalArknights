package com.hypergryph.arknights.general;

import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;

@RestController
@RequestMapping("/general/v1")
public class v1 {

    @GetMapping("/server_time")
    public JSONObject serverTime(HttpServletRequest request) {
        String clientIp = ArknightsApplication.getIpAddr(request);
        ArknightsApplication.LOGGER.info("[/" + clientIp + "] 请求服务器时间 /general/v1/server_time");
        long UnixTime = ArknightsApplication.getTimestamp();
        boolean isHoliday = true;

        JSONObject data  = new JSONObject();
        data.put("isHoliday", isHoliday);
        data.put("serverTime", UnixTime);

        JSONObject result = new JSONObject();
        result.put("data", data);
        result.put("msg", "OK");
        result.put("status", 0);

        return result;
    }

    /** No text message is ever sent: the code the player types is the PIN of the account. */
    @RequestMapping({"/send_phone_code"})
    public JSONObject sendSmsCode(HttpServletRequest request) {
        ArknightsApplication.LOGGER.info("[/" + ArknightsApplication.getIpAddr(request) + "] /general/v1/send_phone_code");
        JSONObject result = new JSONObject(true);
        result.put("status", 0);
        result.put("msg", "OK");
        result.put("type", "A");
        result.put("result", 0);
        return result;
    }
}
