package com.hypergryph.arknights;

import com.hypergryph.arknights.auth.Invites;
import com.hypergryph.arknights.core.region.RegionContext;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Two small jobs, after the login check (SessionFilter):
 * the join website is answered right here, so the invite code in its address never reaches the request log;
 * and every request of a signed-in game is noted, so the host sees who is online.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class InviteFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String uri = request.getRequestURI();
        // the two weights of the pages' font (SIL OFL, see data/web)
        if (uri.equals("/join/font/400.woff") || uri.equals("/join/font/600.woff")) {
            Path font = Path.of(System.getProperty("user.dir"), "data", "web",
                    uri.contains("600") ? "FiraSans-SemiBold.woff" : "FiraSans-Regular.woff");
            if (Files.isRegularFile(font)) {
                response.setContentType("font/woff");
                response.setHeader("Cache-Control", "max-age=604800");
                response.getOutputStream().write(Files.readAllBytes(font));
            } else {
                response.setStatus(404);
            }
            return;
        }
        // register.html leads here: the host's own browser goes on to the invite page, everyone else to "ask for a link".
        // The Host name is checked so that no website can point its own name at this PC and read the code.
        if (uri.equals("/join/host")) {
            String host = String.valueOf(request.getHeader("Host"));
            boolean mine = AdminGuardFilter.isHostLocal(request) && host.matches("(127\\.0\\.0\\.1|localhost)(:\\d+)?");
            response.setHeader("Referrer-Policy", "no-referrer");
            response.setHeader("Cache-Control", "no-store");
            response.sendRedirect(mine ? "/join/" + Invites.current().code : "/join");
            return;
        }
        if ("GET".equals(request.getMethod()) && (uri.equals("/join") || uri.startsWith("/join/") && !uri.startsWith("/join/api/"))) {
            Path page = Path.of(System.getProperty("user.dir"), "join.html");
            response.setContentType("text/html;charset=UTF-8");
            response.setHeader("Referrer-Policy", "no-referrer");
            response.setHeader("Cache-Control", "no-store");
            response.setHeader("X-Frame-Options", "DENY");
            if (Files.isRegularFile(page)) {
                response.getOutputStream().write(Files.readAllBytes(page));
            } else {
                response.setStatus(404);
            }
            return;
        }
        // the name SessionFilter keeps the login under (RegionContext keeps it to its own package)
        Object session = request.getAttribute(RegionContext.class.getName() + ".session");
        if (session instanceof RegionContext.Session) {
            Invites.seen(((RegionContext.Session) session).uid);
        }
        chain.doFilter(request, response);
    }
}
