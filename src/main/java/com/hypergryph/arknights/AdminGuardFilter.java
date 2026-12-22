package com.hypergryph.arknights;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * GM / admin endpoints only work from the host's own PC.
 *
 * <p>"Comes from 127.0.0.1" is not enough: the Cloudflare tunnel (cloudflared), the phone proxy
 * (mitmproxy :8080) and the VLESS bridge (sing-box) all forward outside traffic from 127.0.0.1.
 * Each of them leaves a mark, so a request is only trusted when it is loopback AND carries none
 * of those marks AND is not a cross-site browser request (any web page could otherwise read
 * /admin/local-key through the user's own browser).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AdminGuardFilter implements Filter {

    private static final String[] FORWARD_MARKS = {
            "Cf-Connecting-Ip", "Cf-Ray", "Cdn-Loop", "X-Forwarded-For", "X-Forwarded-Host",
            "X-Real-Ip", "Forwarded", "Via", "X-Lark-Host"
    };

    public static boolean isHostLocal(HttpServletRequest request) {
        String ip = request.getRemoteAddr();
        boolean loopback = "127.0.0.1".equals(ip) || "::1".equals(ip) || "0:0:0:0:0:0:0:1".equals(ip);
        if (!loopback) {
            return false;
        }
        for (String h : FORWARD_MARKS) {
            if (request.getHeader(h) != null) {
                return false;
            }
        }
        String site = request.getHeader("Sec-Fetch-Site");
        if (site != null && site.equalsIgnoreCase("cross-site")) {
            return false;
        }
        String origin = request.getHeader("Origin");
        if (origin != null && !origin.equals("null")
                && !origin.startsWith("http://127.0.0.1") && !origin.startsWith("http://localhost")) {
            return false;
        }
        return true;
    }

    private static boolean guarded(String uri) {
        return uri.startsWith("/admin") || uri.startsWith("/config/prod/office/")
                || uri.startsWith("/announce_admin") || uri.startsWith("/api/announce/");
    }

    @Override
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest request = (HttpServletRequest) req;
        String uri = request.getRequestURI();
        if (uri != null && guarded(uri) && !isHostLocal(request)) {
            HttpServletResponse response = (HttpServletResponse) res;
            ArknightsApplication.LOGGER.warn("[admin-guard] refused {} {} from {}", request.getMethod(), uri,
                    ArknightsApplication.getIpAddr(request));
            response.setStatus(403);
            response.setContentType("application/json;charset=UTF-8");
            response.getOutputStream().write(
                    "{\"code\":403,\"msg\":\"admin is only available on the host PC\"}".getBytes(StandardCharsets.UTF_8));
            return;
        }
        chain.doFilter(req, res);
    }
}
