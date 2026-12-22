package com.hypergryph.arknights.core.region;

import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.dao.userDao;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Every answer to a logged-in EN game passes here and loses what EN does not have. */
@RestControllerAdvice
public class RegionAdvice implements ResponseBodyAdvice<Object> {
    /** uid → numbers of the operators EN lacks, renewed with every save */
    private static final Map<Long, Set<Integer>> HIDDEN = new ConcurrentHashMap<>();

    public static void saved(long uid, JSONObject user) {
        HIDDEN.put(uid, RegionView.hiddenOperators(user));
    }

    public static void forget(long uid) {
        HIDDEN.remove(uid);
    }

    private static Set<Integer> hiddenOperators(long uid) {
        return HIDDEN.computeIfAbsent(uid, u -> RegionView.hiddenOperators(JSONObject.parseObject(userDao.queryUserJsonByUid(u))));
    }

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType type,
                                  Class<? extends HttpMessageConverter<?>> converter, ServerHttpRequest request, ServerHttpResponse response) {
        if (!(body instanceof Map) || !(request instanceof ServletServerHttpRequest)) {
            return body;
        }
        RegionContext.Session s = RegionContext.session();
        if (s == null || !RegionContext.isGlobal(((ServletServerHttpRequest) request).getServletRequest())) {
            return body;
        }
        try {
            return forEn(new JSONObject((Map<String, Object>) cast(body)), s.uid);
        } catch (Exception e) {
            ArknightsApplication.LOGGER.error("[region] could not make the EN version of an answer", e);
            return body;
        }
    }

    static JSONObject forEn(JSONObject body, long uid) {
        JSONObject out = new JSONObject(true);
        long now = ArknightsApplication.getTimestamp();
        for (Map.Entry<String, Object> e : body.entrySet()) {
            Object v = e.getValue();
            if ("user".equals(e.getKey()) && v instanceof JSONObject) {
                JSONObject user = (JSONObject) v;
                out.put("user", RegionView.hide(user, RegionView.hiddenOperators(user), ArknightsApplication.DefaultSyncData, now));
            } else if ("playerDataDelta".equals(e.getKey()) && v instanceof Map) {
                JSONObject delta = new JSONObject(true);
                delta.putAll((Map<String, Object>) cast(v));
                if (delta.get("modified") instanceof JSONObject) {
                    JSONObject modified = delta.getJSONObject("modified");
                    delta.put("modified", RegionView.hide(modified, hiddenOperators(uid), ArknightsApplication.DefaultSyncData, now));
                }
                out.put("playerDataDelta", delta);
            } else {
                out.put(e.getKey(), RegionView.hideAny(v));
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Object o) {
        return (Map<String, Object>) o;
    }
}
