package com.hypergryph.arknights.announce;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 游戏内公告：接入官服动态接口（bulletinList / bulletin/{cid} / gameBulletin 外壳）。
 *
 * <p>链路：
 * <ul>
 *   <li>{@code GET /gameBulletin}：官方公告中心 SPA 外壳（ak-webview.hypergryph.com），URL 改写后返回；
 *       失败回退 {@code data/cdn/announce/fallback/gameBulletin.html}；</li>
 *   <li>{@code GET /api/game/bulletinList}：官方列表（19 项 + popup），失败回退 {@code bulletinList.json}；</li>
 *   <li>{@code GET /api/game/bulletin/{cid}}：官方详情，失败回退 {@code bulletins/{cid}.json}，再失败回 legacy not-found；</li>
 *   <li>{@code GET/POST /analytics/collect}：继续吞掉埋点。</li>
 * </ul>
 *
 * <p>所有文本里的内部 CDN host（web.hycdn.cn / ak.hycdn.cn / web-static.hg-cdn.com）统一改写为
 * **{@code /loongling/localark/}**——静态资源由 {@code asset/communityCDN} 从 {@code data/cdn/} 提供
 * （缺失时 cache-through 回源），本控制器不再做逐请求在线代理。
 *
 * <p>缓存/回源/fallback 统一由 {@link OfficialFetch} 负责；{@code -Dannounce.disableUpstream=true}
 * 或 config {@code announce.disableUpstream} 开启后强制走 fallback 快照（不访问上游、不读缓存）。
 */
@RestController
public class GameBulletinController {

    private static final MediaType TEXT_HTML = MediaType.valueOf("text/html;charset=UTF-8");
    private static final MediaType APPLICATION_JSON = MediaType.valueOf("application/json;charset=UTF-8");

    /** 旧版空列表结构（上游与 fallback 都不可用时的兜底） */
    private static final String EMPTY_LIST_JSON =
            "{\"status\":0,\"code\":0,\"msg\":\"\",\"data\":{\"list\":[],\"popup\":{\"popupList\":[],\"defaultPopup\":null}}}";
    /** 旧版 not-found 结构（未知 cid 且 fallback 无快照时的兜底） */
    private static final String NOT_FOUND_JSON =
            "{\"status\":0,\"code\":1,\"msg\":\"not found\",\"data\":null}";

    private static void log(String fmt, Object... args) {
        try {
            ArknightsApplication.LOGGER.info(fmt, args);
        } catch (Exception ignore) {
        }
    }

    private static void logWarn(String fmt, Object... args) {
        try {
            ArknightsApplication.LOGGER.warn(fmt, args);
        } catch (Exception ignore) {
        }
    }

    // ------------------------------------------------------------------
    // /gameBulletin
    // ------------------------------------------------------------------

    /**
     * 公告中心 SPA 外壳。透传 target/platform/channel/subChannel/lang 等 query（丢弃 u8_token 等敏感参数）。
     * 返回改写后的官方 HTML；失败回退 fallback 快照（同一改写函数）。
     */
    @GetMapping(value = {"/gameBulletin", "/gameBulletin/"}, produces = "text/html;charset=UTF-8")
    public ResponseEntity<String> gameBulletin(HttpServletRequest request) {
        if (english(request)) {
            return ResponseEntity.ok().contentType(TEXT_HTML).body(buildHtml(true));
        }
        String q = sanitizeQuery(request == null ? null : request.getQueryString());
        String fetchPath = q.isEmpty() ? "/gameBulletin" : "/gameBulletin?" + q;
        boolean localMode = LocalAnnounce.enabled();
        boolean offline = OfficialFetch.disableUpstream();
        // 合并模式：/gameBulletin SPA 壳仍照常取官方（本地公告通过 /api/game/bulletinList 融合进列表）；
        // 只有 disableUpstream=true 才强制走本地 fallback 壳
        boolean skipUpstream = offline;
        byte[] body = null;
        String src = null;
        if (!skipUpstream) {
            OfficialFetch.FetchResult r = OfficialFetch.get(OfficialFetch.HOST_AK_WEBVIEW, fetchPath, "/gameBulletin", "html");
            if (r != null && r.status == 200 && r.body != null) {
                body = r.body;
                src = r.source == null ? "upstream" : r.source;
            } else {
                body = OfficialFetch.readFallback("gameBulletin.html");
                if (body != null) {
                    src = "fallback";
                } else {
                    OfficialFetch.FetchResult st = OfficialFetch.getStale(OfficialFetch.HOST_AK_WEBVIEW, "/gameBulletin");
                    if (st != null && st.body != null) {
                        body = st.body;
                        src = st.source;
                    }
                }
            }
        } else {
            // 本地公告/离线：不访问官方上游；SPA 壳用本地镜像的 fallback（其 JS 会请求本站 /api/game/bulletinList）
            body = OfficialFetch.readFallback("gameBulletin.html");
            if (body != null) {
                src = localMode ? "local-fallback" : "fallback";
            }
        }
        if (body == null) {
            log("[announce] gameBulletin source=own page (official one not reachable)");
            return ResponseEntity.ok().contentType(TEXT_HTML).body(buildHtml(false));
        }
        String text = OfficialFetch.rewriteText(new String(body, StandardCharsets.UTF_8));
        log("[announce] gameBulletin source={} bytes={} target={} offline={} localEnabled={}",
                src, text.getBytes(StandardCharsets.UTF_8).length, queryParam(q, "target"), offline, localMode);
        return ResponseEntity.ok().contentType(TEXT_HTML).body(text);
    }

    // ------------------------------------------------------------------
    // /api/game/bulletinList
    // ------------------------------------------------------------------

    @GetMapping({"/api/game/bulletinList", "/api/game/bulletinList/"})
    public ResponseEntity<byte[]> bulletinList(HttpServletRequest request) {
        if (english(request)) {
            return jsonBytes(withNotices(EMPTY_LIST_JSON, true));
        }
        String q = sanitizeQuery(request == null ? null : request.getQueryString());
        String fetchPath = "/api/game/bulletinList" + (q.isEmpty() ? "" : "?" + q);
        OfficialFetch.FetchResult r = OfficialFetch.get(OfficialFetch.HOST_AK_WEBVIEW, fetchPath, "list");
        byte[] body = null;
        String src = null;
        if (r != null && r.status == 200 && r.body != null) {
            body = r.body;
            src = r.source == null ? "upstream" : r.source;
        } else {
            body = OfficialFetch.readFallback("bulletinList.json");
            if (body != null) {
                src = "fallback";
            } else {
                OfficialFetch.FetchResult st = OfficialFetch.getStale(OfficialFetch.HOST_AK_WEBVIEW, fetchPath);
                if (st != null && st.body != null) {
                    body = st.body;
                    src = st.source;
                }
            }
        }
        String baseJson = body == null ? null : new String(body, StandardCharsets.UTF_8);
        // 2026-12-21 合并模式：官方列表（上游/缓存/fallback）+ 本地公告融合（本地在前、同 cid 覆盖、绝不删本地）
        if (LocalAnnounce.enabled()) {
            String merged = LocalAnnounce.mergeBulletinListJson(baseJson);
            log("[announce] bulletinList source={}+local bytes={} target={} offline={} localFile={}",
                    src == null ? "none" : src, merged.getBytes(StandardCharsets.UTF_8).length,
                    queryParam(q, "target"), OfficialFetch.disableUpstream(), LocalAnnounce.localFilePath());
            return jsonBytes(withNotices(merged, false));
        }
        if (body == null) {
            logWarn("[announce] bulletinList source=none -> empty list (upstream failed & fallback missing)");
            return jsonBytes(withNotices(EMPTY_LIST_JSON, false));
        }
        String out = OfficialFetch.rewriteText(baseJson);
        log("[announce] bulletinList source={} bytes={} target={} offline={}",
                src, out.getBytes(StandardCharsets.UTF_8).length, queryParam(q, "target"), OfficialFetch.disableUpstream());
        return jsonBytes(withNotices(out, false));
    }

    /** Puts this server's own notices (running event, what's new) in front of the list. */
    static String withNotices(String listJson, boolean english) {
        JSONObject root = JSONObject.parseObject(listJson, com.alibaba.fastjson.parser.Feature.OrderedField);
        JSONObject data = root == null ? null : root.getJSONObject("data");
        if (data == null) {
            return listJson;
        }
        JSONArray list = data.getJSONArray("list") == null ? new JSONArray() : data.getJSONArray("list");
        JSONObject popup = data.getJSONObject("popup") == null ? new JSONObject(true) : data.getJSONObject("popup");
        JSONArray popupList = popup.getJSONArray("popupList") == null ? new JSONArray() : popup.getJSONArray("popupList");
        int at = 0;
        for (JSONObject notice : Notices.all(english)) {
            JSONObject item = new JSONObject(true);
            for (String key : new String[]{"cid", "title", "category", "displayTime", "updatedAt"}) {
                item.put(key, notice.get(key));
            }
            item.put("sticky", false);
            list.add(at, item);
            popupList.add(at++, notice.getString("cid"));
        }
        data.put("list", list);
        popup.put("popupList", popupList);
        popup.putIfAbsent("defaultPopup", null);
        data.put("popup", popup);
        return JSONObject.toJSONString(root, com.alibaba.fastjson.serializer.SerializerFeature.WriteMapNullValue);
    }

    // ------------------------------------------------------------------
    // /api/game/bulletin/{cid}
    // ------------------------------------------------------------------

    @GetMapping({"/api/game/bulletin/{cid}", "/api/game/bulletin/{cid}/"})
    public ResponseEntity<byte[]> bulletinDetail(@PathVariable("cid") String cid, HttpServletRequest request) {
        if (!OfficialFetch.isSafeCid(cid)) {
            log("[announce] bulletinDetail cid=<invalid> source=notfound");
            return jsonBytes(NOT_FOUND_JSON);
        }
        for (JSONObject notice : Notices.all(english(request))) {
            if (cid.equals(notice.getString("cid"))) {
                return jsonBytes(new JSONObject(true).fluentPut("status", 0).fluentPut("code", 0).fluentPut("msg", "")
                        .fluentPut("data", notice).toJSONString());
            }
        }
        if (english(request)) {
            return jsonBytes(NOT_FOUND_JSON);
        }
        // 2026-12-21 合并模式：本地存在的 cid 优先本地（同 cid 覆盖官方）；否则照常走官方/缓存/fallback
        if (LocalAnnounce.enabled()) {
            String localOut = LocalAnnounce.buildDetailJson(cid);
            if (localOut != null) {
                log("[announce] bulletinDetail cid={} source=local bytes={} localFile={}",
                        cid, localOut.getBytes(StandardCharsets.UTF_8).length, LocalAnnounce.localFilePath());
                return jsonBytes(localOut);
            }
        }
        String fetchPath = "/api/game/bulletin/" + cid;
        OfficialFetch.FetchResult r = OfficialFetch.get(OfficialFetch.HOST_AK_WEBVIEW, fetchPath, "detail");
        byte[] body = null;
        String src = null;
        if (r != null && r.status == 200 && r.body != null) {
            body = r.body;
            src = r.source == null ? "upstream" : r.source;
        } else {
            body = OfficialFetch.readFallback("bulletins/" + cid + ".json");
            if (body != null) {
                src = "fallback";
            } else {
                OfficialFetch.FetchResult st = OfficialFetch.getStale(OfficialFetch.HOST_AK_WEBVIEW, fetchPath);
                if (st != null && st.body != null) {
                    body = st.body;
                    src = st.source;
                }
            }
        }
        if (body == null) {
            log("[announce] bulletinDetail cid={} source=notfound", cid);
            return jsonBytes(NOT_FOUND_JSON);
        }
        String out = OfficialFetch.rewriteText(new String(body, StandardCharsets.UTF_8));
        if ("fallback".equals(src)) {
            out = normalizeDetailCid(out, cid);
        }
        log("[announce] bulletinDetail cid={} source={} bytes={} offline={} localEnabled={}",
                cid, src, out.getBytes(StandardCharsets.UTF_8).length, OfficialFetch.disableUpstream(),
                LocalAnnounce.enabled());
        return jsonBytes(out);
    }

    // ------------------------------------------------------------------
    // 本地公告 HTML 页（announce_meta 的 webUrl 指向；由 data/announce_local 热生成）
    // ------------------------------------------------------------------

    @GetMapping(value = {"/loongling/localark/announce/local/{cid}.html"},
            produces = "text/html;charset=UTF-8")
    public ResponseEntity<String> localAnnouncePage(@PathVariable("cid") String cid) {
        if (!OfficialFetch.isSafeCid(cid)) {
            return ResponseEntity.notFound().build();
        }
        String html = LocalAnnounce.renderPage(cid);
        if (html == null) {
            log("[announce] localPage cid={} source=notfound", cid);
            return ResponseEntity.notFound().build();
        }
        log("[announce] localPage cid={} source=local bytes={}", cid, html.getBytes(StandardCharsets.UTF_8).length);
        return ResponseEntity.ok().contentType(TEXT_HTML).body(html);
    }

    /** fallback 详情里 data.cid 写错时按请求 cid 归一（避免串公告/客户端不显示）。 */
    private static String normalizeDetailCid(String json, String cid) {
        try {
            JSONObject root = JSONObject.parseObject(json);
            JSONObject data = root == null ? null : root.getJSONObject("data");
            if (data != null && !cid.equals(data.getString("cid"))) {
                data.put("cid", cid);
                return root.toJSONString();
            }
        } catch (Exception ignore) {
        }
        return json;
    }

    // ------------------------------------------------------------------
    // /analytics/collect（原样保留：吞掉埋点）
    // ------------------------------------------------------------------

    /** 埋点上报：直接吞掉 */
    @RequestMapping(value = {"/analytics/collect", "/analytics/collect/"}, method = {
            RequestMethod.POST,
            RequestMethod.GET})
    public JSONObject analyticsCollect() {
        JSONObject out = new JSONObject(true);
        out.put("code", 0);
        out.put("status", 0);
        out.put("msg", "");
        return out;
    }

    // ------------------------------------------------------------------
    // this server's own notices
    // ------------------------------------------------------------------

    /** Event picture for a notice (only a file the GM panel already has). */
    @GetMapping("/lark/banner/{actId}")
    public ResponseEntity<byte[]> banner(@PathVariable("actId") String actId) throws IOException {
        Path file = Notices.bannerFile(actId);
        if (file == null) {
            return ResponseEntity.notFound().build();
        }
        String name = file.getFileName().toString();
        String type = name.endsWith(".png") ? "image/png" : name.endsWith(".jpg") ? "image/jpeg" : "image/webp";
        return ResponseEntity.ok().contentType(MediaType.valueOf(type)).body(Files.readAllBytes(file));
    }

    private static boolean english(HttpServletRequest request) {
        return com.hypergryph.arknights.core.social.VirtualOperatorFriends.isGlobalRequest(request);
    }

    private static String buildHtml(boolean english) {
        StringBuilder sb = new StringBuilder(2048);
        sb.append("<!DOCTYPE html><html lang=\"" + (english ? "en" : "zh-CN") + "\"><head><meta charset=\"utf-8\">");
        sb.append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1,user-scalable=no\">");
        sb.append("<title>" + (english ? "News" : "公告") + "</title><style>");
        sb.append("html,body{margin:0;padding:0;background:#111;color:#ddd;");
        sb.append("font-family:-apple-system,'PingFang SC','Microsoft YaHei',sans-serif;}");
        sb.append("#wrap{position:fixed;inset:0;display:flex;align-items:center;justify-content:center;}");
        sb.append("#panel{width:86%;max-width:560px;background:#1c1c1e;border-radius:10px;padding:22px 18px;");
        sb.append("box-shadow:0 8px 28px rgba(0,0,0,.5);max-height:88vh;overflow-y:auto;}");
        sb.append("#title{font-size:16px;font-weight:600;margin:0 0 10px;}");
        sb.append("#desc{font-size:13px;line-height:1.7;color:#9a9a9e;margin:0 0 16px;}");
        sb.append("#close{display:block;width:100%;padding:11px 0;border:0;border-radius:8px;");
        sb.append("background:#2c2c2e;color:#e6e6e6;font-size:14px;}");
        sb.append("p{margin:4px 0;font-size:13px;line-height:1.6;}img{max-width:100%;border-radius:6px;}");
        sb.append("</style></head><body><div id=\"wrap\"><div id=\"panel\">");
        List<JSONObject> notices = Notices.all(english);
        if (notices.isEmpty()) {
            sb.append("<p id=\"title\">").append(english ? "News" : "公告").append("</p><p id=\"desc\">")
                    .append(english ? "No announcements right now." : "暂时没有公告").append("</p>");
        }
        for (JSONObject notice : notices) {
            sb.append("<p id=\"title\">").append(Notices.esc(notice.getString("header"))).append("</p>");
            if (!notice.getString("bannerImageUrl").isEmpty()) {
                sb.append("<img src=\"").append(notice.getString("bannerImageUrl")).append("\" alt=\"\">");
            }
            sb.append(notice.getString("content"));
        }
        sb.append("<button id=\"close\">").append(english ? "Close" : "关闭").append("</button></div></div>");
        // 核心：不依赖任何外部资源，加载后立即 ready，并重试到 4.5 秒
        sb.append("<script>(function(){var sent=false;");
        sb.append("function post(p){try{var b=window.__JSBridge__||window.HgGameJsBridge||window.HgGameJsBridgeAndroid;");
        sb.append("if(b&&b.postMessage){try{b.postMessage(JSON.stringify(p));}catch(e1){}");
        sb.append("try{b.postMessage(p);}catch(e2){}}}catch(e){}}");
        sb.append("function ready(){if(sent)return;sent=true;");
        sb.append("post({type:'ready',data:{}});post({type:'ready'});}");
        sb.append("window.addEventListener('load',ready);ready();");
        sb.append("var tries=0,t=setInterval(function(){ready();if(++tries>30){clearInterval(t);}},150);");
        sb.append("setTimeout(function(){clearInterval(t);ready();},4500);");
        sb.append("var btn=document.getElementById('close');if(btn){btn.onclick=function(){");
        sb.append("post({type:'close'});try{window.close();}catch(e){}};}");
        sb.append("})();</script></body></html>");
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    /** 过滤 query：丢弃 u8_token 等敏感参数，其余原样透传（保持顺序）。 */
    static String sanitizeQuery(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String seg : raw.split("&")) {
            if (seg.isEmpty()) {
                continue;
            }
            int eq = seg.indexOf('=');
            String key = eq >= 0 ? seg.substring(0, eq) : seg;
            String k = key.toLowerCase(Locale.ROOT);
            if (k.contains("token") || k.contains("secret") || k.contains("password") || k.contains("auth")) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(seg);
        }
        return sb.toString();
    }

    private static String queryParam(String query, String name) {
        if (query == null || query.isEmpty() || name == null) {
            return "";
        }
        for (String seg : query.split("&")) {
            int eq = seg.indexOf('=');
            String key = eq >= 0 ? seg.substring(0, eq) : seg;
            if (name.equals(key)) {
                return eq >= 0 ? seg.substring(eq + 1) : "";
            }
        }
        return "";
    }

    private static ResponseEntity<byte[]> jsonBytes(String json) {
        return ResponseEntity.ok()
                .contentType(APPLICATION_JSON)
                .body(json.getBytes(StandardCharsets.UTF_8));
    }
}
