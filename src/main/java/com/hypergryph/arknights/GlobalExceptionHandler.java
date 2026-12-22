package com.hypergryph.arknights;

import com.alibaba.fastjson.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.NoHandlerFoundException;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

//全局异常兜底：未实现的游戏业务接口(404)返回"空增量成功响应"，避免客户端因默认404页面卡死；非游戏路径404返回结构化JSON；捕获未处理异常，避免堆栈泄露。
@RestControllerAdvice
public class GlobalExceptionHandler {

    /**
     * 客户端主动断连（拉图/切后台）会抛 ClientAbortException / Broken pipe / Connection reset，
     * 这类异常不能再去写响应体，否则刷出 HttpMessageNotWritableException。
     */
    private static boolean isClientAbort(Throwable t) {
        for (Throwable cur = t; cur != null; cur = cur.getCause()) {
            String name = cur.getClass().getName();
            if (name.contains("ClientAbortException")
                    || name.contains("AsyncRequestNotUsableException")
                    || name.contains("EofException")) {
                return true;
            }
            String msg = cur.getMessage();
            if (msg != null) {
                String low = msg.toLowerCase();
                if (low.contains("broken pipe") || low.contains("connection reset")
                        || low.contains("connection was aborted") || low.contains("response is committed")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private static final Set<String> GAME_API_PREFIXES = new HashSet<>(Arrays.asList(
            "/account", "/quest", "/charBuild", "/char", "/shop", "/gacha",
            "/crisis", "/crisisV2", "/story", "/storyreview", "/social", "/mail",
            "/building", "/activity", "/act", "/rlv2", "/sandboxPerm", "/siracusaMap",
            "/deepSea", "/retro", "/tower", "/dungeon", "/mission", "/medal",
            "/skin", "/emoticon", "/consumable", "/checkIn", "/ticket", "/carousel",
            "/charm", "/car", "/background", "/homeTheme", "/avatar", "/recruit",
            "/inventory", "/troop", "/status", "/equipment", "/gallery", "/dexNav",
            "/nameCardStyle", "/tshop", "/invite", "/backflow", "/mainline",
            "/openServer", "/trainingGround", "/recalRune", "/performanceStory",
            "/aprilFool", "/collectionReward", "/firework", "/charRotation",
            "/limitedBuff", "/templateTrap", "/campaignV2", "/campaignsV2", "/rune", "/share",
            "/setting", "/pay", "/survey",
            "/cg", "/explore", "/mainlineClue", "/npcAudio", "/arkodc", "/autoChessPerm",
            "/vecBreakV2", "/openServerV3", "/mailCollection", "/depot", "/businessCard",
            "/charPatch", "/buildingRoom", "/sanatorium", "/runeStage", "/limitedRetro",
            "/templateShop", "/replicate", "/actReplicate"
    ));

    /**
     * 游戏业务侧的 {@code /user/*} 精确路由白名单。
     *
     * <p><b>只能用精确路径，绝不能放开 {@code /user} 宽前缀</b>：同一前缀下还挂着 SDK 路由
     * {@code /user/auth*}、{@code /user/login*}、{@code /user/pay*}、{@code /user/register*}、
     * {@code /user/info*}、{@code /user/oauth2*}、{@code /user/v1/*}，那些必须继续走 404 语义，
     * 否则 SDK 会把「假成功」当成真登录/真支付。
     *
     * <p>这 13 条是客户端会打、但服务端可能还没实现的游戏业务接口：命中时返回空增量
     * （{@code result:0 + playerDataDelta}），客户端不再因为 404 被强退登录页。
     */
    private static final Set<String> GAME_USER_PATHS = new HashSet<>(Arrays.asList(
            "/user/bindNickName",
            "/user/bindBirthday",
            "/user/buyAp",
            "/user/changeAvatar",
            "/user/changeSecretary",
            "/user/checkIn",
            "/user/exchangeDiamondShard",
            "/user/receiveTeamCollectionReward",
            "/user/recvLongTermCheckInReward",
            "/user/useItem",
            "/user/useItems",
            "/user/useRenameCard",
            "/user/changeResume"
    ));

    private static final Set<String> TELEMETRY_PATHS = new HashSet<>(Arrays.asList(
            "/batch_event", "/event_report", "/api/h", "/beat", "/event",
            "/error", "/syncPushMessage", "/pb/async",
            // 埋点上报：公告页会 POST /analytics/collect（真正实现见 GameBulletinController，这里兜底）
            "/analytics/collect",
            // WebView 前端 Sentry 错误上报（sentry.hypergryph.com/api/2/envelope/）
            "/api/2/envelope"
    ));

    @ExceptionHandler(com.hypergryph.arknights.core.region.SessionFilter.SignedOut.class)
    public void signedOut(com.hypergryph.arknights.core.region.SessionFilter.SignedOut e, HttpServletResponse response) throws java.io.IOException {
        LOGGER.info("[login] late save refused: {}", e.getMessage());
        com.hypergryph.arknights.core.region.SessionFilter.refuse(response);
    }

    @ExceptionHandler(NoHandlerFoundException.class)
    public Object handleNotFound(HttpServletRequest request, HttpServletResponse response, NoHandlerFoundException ex) {
        String uri = request.getRequestURI();
        String clientIp = ArknightsApplication.getIpAddr(request);
        if (GAME_USER_PATHS.contains(uri) || isGameApi(uri)) {
            com.hypergryph.arknights.core.update.GameUpdate.noAnswer(uri);
        }
        if (TELEMETRY_PATHS.stream().anyMatch(uri::startsWith)) {
            response.setStatus(HttpStatus.OK.value());
            return new JSONObject(true);
        }
        // 游戏业务 /user/* 精确白名单：只认 13 条精确路径，SDK 的 /user/auth* 等继续走 404
        if (GAME_USER_PATHS.contains(uri)) {
            LOGGER.warn("[/" + clientIp + "] 未实现的游戏业务接口(返回空增量): " + request.getMethod() + " " + uri);
            response.setStatus(HttpStatus.OK.value());
            return emptyGameDelta();
        }
        if (isGameApi(uri)) {
            LOGGER.warn("[/" + clientIp + "] 未实现的游戏接口(返回空增量): " + request.getMethod() + " " + uri);
            response.setStatus(HttpStatus.OK.value());
            return emptyGameDelta();
        }
        LOGGER.warn("[/" + clientIp + "] 404 未匹配路由: " + request.getMethod() + " " + uri);
        response.setStatus(HttpStatus.NOT_FOUND.value());
        JSONObject result = new JSONObject(true);
        result.put("statusCode", 404);
        result.put("error", "Not Found");
        result.put("message", "no handler for " + uri);
        return result;
    }

    /** 未实现接口的标准「空增量」响应体：客户端拿到后静默忽略，不会卡死/强退。 */
    private static JSONObject emptyGameDelta() {
        JSONObject result = new JSONObject(true);
        result.put("result", 0);
        JSONObject delta = new JSONObject(true);
        delta.put("modified", new JSONObject(true));
        delta.put("deleted", new JSONObject(true));
        result.put("playerDataDelta", delta);
        return result;
    }

    /** A game request without a body, or with one that is not JSON. */
    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    public JSONObject unreadableBody(HttpServletRequest request, HttpServletResponse response,
                                     org.springframework.http.converter.HttpMessageNotReadableException ex) {
        String uri = request.getRequestURI();
        if (isClientAbort(ex) || !(GAME_USER_PATHS.contains(uri) || isGameApi(uri))) {
            return handleAny(request, response, ex);
        }
        LOGGER.warn("[/{}] {}: body not readable", ArknightsApplication.getIpAddr(request), uri);
        response.setStatus(HttpStatus.OK.value());
        return com.hypergryph.arknights.core.function.SaveCall.error(1, "bad request");
    }

    @ExceptionHandler(Exception.class)
    public JSONObject handleAny(HttpServletRequest request, HttpServletResponse response, Exception ex) {
        // 客户端断连 / 响应已提交 / 非 JSON 响应：直接放弃写 body
        if (ex != null && isClientAbort(ex)) {
            LOGGER.debug("客户端已断开，忽略异常: {}", ex.toString());
            return null;
        }

        String clientIp = ArknightsApplication.getIpAddr(request);
        StringBuilder sb = new StringBuilder();
        sb.append("[/").append(clientIp).append("] 处理 ").append(request.getRequestURI())
                .append(" 时异常: ").append(ex == null ? "null" : ex.toString());
        if (ex != null) {
            StackTraceElement[] st = ex.getStackTrace();
            int n = Math.min(st.length, 10);
            for (int i = 0; i < n; i++) {
                sb.append("\n    at ").append(st[i].toString());
            }
            if (ex.getCause() != null) {
                sb.append("\n  Caused by: ").append(ex.getCause().toString());
            }
        }
        LOGGER.error(sb.toString());
        response.setStatus(HttpStatus.INTERNAL_SERVER_ERROR.value());
        JSONObject result = new JSONObject(true);
        result.put("statusCode", 500);
        result.put("error", "Internal Server Error");
        result.put("message", ex.getMessage() == null ? "unknown" : ex.getMessage());
        return result;
    }

    /** 活动接口形如 /act29side/…、/act36side/…，无法穷举，用正则动态识别 */
    private static final java.util.regex.Pattern ACT_DYNAMIC =
            java.util.regex.Pattern.compile("^/act[0-9][0-9A-Za-z_]*/.*");

    private boolean isGameApi(String uri) {
        if (uri == null) return false;
        for (String p : GAME_API_PREFIXES) {
            if (uri.startsWith(p + "/") || uri.equals(p)) return true;
        }
        if (ACT_DYNAMIC.matcher(uri).matches()) return true;
        return false;
    }
}
