package com.hypergryph.arknights.announce;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 游戏内公告弹窗（安卓端 MiniWebview）。
 *
 * <p>问题：客户端在安卓端进入主界面后会用内嵌 WebView 打开 {@code {prean}/gameBulletin}，
 * 并等待网页通过 {@code window.__JSBridge__.postMessage({type:"ready"})} 通知就绪；
 * 之前服务端只把 {@code /gameBulletin} 放进 {@code GlobalExceptionHandler.TELEMETRY_PATHS}
 * 返回空 JSON {@code {}}，不是 HTML，页面脚本与 JSBridge 都不会加载，
 * 客户端等约 10 秒后弹「页面加载失败」。
 *
 * <p>这里返回一个自带离线兜底的 HTML 外壳：不依赖任何外部 CDN，
 * 加载后立即（并最多重试到 4.5 秒）向 JSBridge 发送 ready，并渲染可关闭的「暂时没有公告」面板。
 */
@RestController
public class GameBulletinController {

    /** The page the game opens (CN network config points it here): the server's notices plus the ready signal. */
    @GetMapping(value = {"/gameBulletin", "/gameBulletin/"}, produces = "text/html;charset=UTF-8")
    public ResponseEntity<String> gameBulletin(HttpServletRequest request) {
        return ResponseEntity.ok()
                .contentType(MediaType.valueOf("text/html;charset=UTF-8"))
                .body(buildHtml(english(request)));
    }

    /** Same shape as the official list. The proxy adds these to the official one for clients that use it. */
    @GetMapping({"/api/game/bulletinList", "/api/game/bulletinList/"})
    public JSONObject bulletinList(HttpServletRequest request) {
        JSONArray list = new JSONArray();
        JSONArray popupList = new JSONArray();
        for (JSONObject notice : Notices.all(english(request))) {
            JSONObject item = new JSONObject(true);
            for (String key : new String[]{"cid", "title", "category", "displayTime", "updatedAt"}) {
                item.put(key, notice.get(key));
            }
            item.put("sticky", false);
            list.add(item);
            popupList.add(notice.getString("cid"));
        }
        JSONObject popup = new JSONObject(true);
        popup.put("popupList", popupList);
        popup.put("defaultPopup", null);
        JSONObject data = new JSONObject(true);
        data.put("list", list);
        data.put("popup", popup);
        return reply(0, "", data);
    }

    @GetMapping({"/api/game/bulletin/{cid}", "/api/game/bulletin/{cid}/"})
    public JSONObject bulletinDetail(@PathVariable("cid") String cid, HttpServletRequest request) {
        for (JSONObject notice : Notices.all(english(request))) {
            if (cid.equals(notice.getString("cid"))) {
                return reply(0, "", notice);
            }
        }
        return reply(1, "not found", null);
    }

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

    private static JSONObject reply(int code, String msg, JSONObject data) {
        JSONObject out = new JSONObject(true);
        out.put("status", 0);
        out.put("code", code);
        out.put("msg", msg);
        out.put("data", data);
        return out;
    }

    /** 埋点上报：直接吞掉 */
    @RequestMapping(value = {"/analytics/collect", "/analytics/collect/"}, method = {
            org.springframework.web.bind.annotation.RequestMethod.POST,
            org.springframework.web.bind.annotation.RequestMethod.GET})
    public JSONObject analyticsCollect() {
        JSONObject out = new JSONObject(true);
        out.put("code", 0);
        out.put("status", 0);
        out.put("msg", "");
        return out;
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
}
