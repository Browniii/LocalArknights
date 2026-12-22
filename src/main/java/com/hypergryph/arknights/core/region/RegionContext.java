package com.hypergryph.arknights.core.region;

import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import javax.servlet.http.HttpServletRequest;
import java.util.Locale;

/** The one place that knows which game a request comes from: the CN game or the EN (Global) game. */
public final class RegionContext {
    public static final String CN = "CN";
    public static final String EN = "EN";
    /** set by SessionFilter for requests that carry a valid login */
    static final String SESSION = RegionContext.class.getName() + ".session";

    private RegionContext() {
    }

    /** The login a request belongs to. */
    public static final class Session {
        public final long uid;
        public final String secret;
        public final String region;

        public Session(long uid, String secret, String region) {
            this.uid = uid;
            this.secret = secret;
            this.region = region;
        }
    }

    public static HttpServletRequest currentRequest() {
        RequestAttributes at = RequestContextHolder.getRequestAttributes();
        return at instanceof ServletRequestAttributes ? ((ServletRequestAttributes) at).getRequest() : null;
    }

    /** The login behind the request being answered now; null for the panel, start-up work and calls without a login. */
    public static Session session() {
        HttpServletRequest r = currentRequest();
        return r == null ? null : (Session) r.getAttribute(SESSION);
    }

    /** The host the game wanted to talk to. Our proxy keeps it in X-Lark-Host, which also survives Cloudflare. */
    public static String gameHost(HttpServletRequest request) {
        for (String name : new String[]{"X-Lark-Host", "X-Forwarded-Host", "Host"}) {
            String host = request.getHeader(name);
            if (host != null && !host.isEmpty()) {
                return host.toLowerCase(Locale.ROOT);
            }
        }
        return "";
    }

    /** True for the EN game. A phone that reaches the server without our proxy is known by its login. */
    public static boolean isGlobal(HttpServletRequest request) {
        if (request == null) {
            return false;
        }
        String host = gameHost(request);
        if (host.contains("arknights.global") || host.contains("yo-star") || host.contains("yostar")) {
            return true;
        }
        if (host.contains("hypergryph") || host.contains("hycdn")) {
            return false;
        }
        Object s = request.getAttribute(SESSION);
        return s != null ? EN.equals(((Session) s).region) : host.contains("global");
    }

    public static boolean isGlobal() {
        return isGlobal(currentRequest());
    }
}
