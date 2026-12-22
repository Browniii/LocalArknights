package com.hypergryph.arknights.core.region;

import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.auth.AccountLogin;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Checks the login of every game request once. When the same account has signed in somewhere else since, the older
 * game gets a 401 and asks its player to sign in again; nothing it still sends can reach the save.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class SessionFilter extends OncePerRequestFilter {
    /** signing in itself, and pages that have no game login */
    private static final String[] OPEN = {"/account/login", "/u8/", "/yostar/", "/user/auth", "/user/info", "/user/oauth2", "/user/login",
            "/user/register", "/user/quick-login", "/user/detail", "/user/online", "/user/agreement", "/user/set", "/user/forget_password",
            "/config/", "/assetbundle/", "/general/", "/admin", "/player", "/error"};

    /** A game that has been signed out tried to save. */
    public static class SignedOut extends RuntimeException {
        public SignedOut(long uid) {
            super("uid=" + uid + " has signed in somewhere else");
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String secret = request.getHeader("secret");
        if (secret != null && !secret.isEmpty() && !open(request.getRequestURI()) && ArknightsApplication.enableServer) {
            RegionContext.Session s = AccountLogin.session(secret);
            if (s == null) {
                ArknightsApplication.LOGGER.info("[login] {} refused: this account has signed in somewhere else", request.getRequestURI());
                refuse(response);
                return;
            }
            request.setAttribute(RegionContext.SESSION, s);
        }
        chain.doFilter(request, response);
    }

    private static boolean open(String uri) {
        for (String p : OPEN) {
            if (uri.startsWith(p)) {
                return true;
            }
        }
        return false;
    }

    public static void refuse(HttpServletResponse response) throws IOException {
        response.setStatus(401);
        response.setContentType("application/json;charset=UTF-8");
        response.getOutputStream().write(("{\"statusCode\":401,\"error\":\"Unauthorized\",\"message\":\"signed in on another device\","
                + "\"result\":2}").getBytes(StandardCharsets.UTF_8));
    }
}
