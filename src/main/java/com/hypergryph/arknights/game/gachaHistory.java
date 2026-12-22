package com.hypergryph.arknights.game;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.dao.gachaLogDao;
import com.hypergryph.arknights.core.dao.userDao;
import com.hypergryph.arknights.core.pojo.Account;
import com.hypergryph.arknights.core.social.VirtualOperatorFriends;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.servlet.http.HttpServletRequest;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 寻访记录 WebView 页面与 API（兼容官服 {@code ak-webview.hypergryph.com/gacha} 与国际服）。
 *
 * <p>端点：
 * <ul>
 *   <li>{@code GET /gacha} — 自包含离线寻访记录页面（支持 CN/EN、JSBridge ready/close、分类切换、分页）。</li>
 *   <li>{@code GET /api/gacha/cate?code=&poolId=} — 返回寻访分类列表，供官服前端与内置页面调用。</li>
 *   <li>{@code GET /api/gacha/history?code=&category=&gachaTs=&pos=} — 按游标分页返回本地 {@code gacha_log} 记录。</li>
 * </ul>
 */
@RestController
public class gachaHistory {

    private static final Logger LOGGER = LogManager.getLogger();
    private static final int PAGE_SIZE = 10;

    private static final String[][] CATEGORIES = {
            {gachaLogDao.CAT_ALL, "全部寻访", "All\nHeadhunting"},
            {gachaLogDao.CAT_NORM, "常驻标准寻访", "Standard\nHeadhunting"},
            {gachaLogDao.CAT_CLASSIC, "中坚寻访", "Kernel\nHeadhunting"},
            {gachaLogDao.CAT_LIMITED, "限定寻访", "Limited\nHeadhunting"},
            {gachaLogDao.CAT_LINKAGE, "联动寻访", "Collab\nHeadhunting"},
            {gachaLogDao.CAT_BOOT, "新人特惠寻访", "Newbie\nHeadhunting"},
    };

    private static final String GACHA_HTML = buildHtml();

    @GetMapping(value = {"/gacha", "/gacha/"}, produces = "text/html;charset=UTF-8")
    public ResponseEntity<String> gachaPage(HttpServletRequest request) {
        LOGGER.info("[/" + ArknightsApplication.getIpAddr(request) + "] GET /gacha");
        return ResponseEntity.ok()
                .headers(noCacheHeaders())
                .contentType(MediaType.valueOf("text/html;charset=UTF-8"))
                .body(GACHA_HTML);
    }

    @GetMapping(value = {"/api/gacha/cate", "/api/gacha/cate/"}, produces = "application/json;charset=UTF-8")
    public ResponseEntity<JSONObject> gachaCategories(
            @RequestParam(value = "code", required = false) String code,
            @RequestParam(value = "u8_token", required = false) String u8Token,
            @RequestParam(value = "token", required = false) String token,
            @RequestParam(value = "poolId", required = false) String poolId,
            @RequestParam(value = "pool_id", required = false) String poolIdAlt,
            @RequestParam(value = "lang", required = false) String lang,
            HttpServletRequest request) {
        String secret = firstNonBlank(code, u8Token, token);
        String effectivePoolId = firstNonBlank(poolId, poolIdAlt);
        boolean en = isEnglishRequest(request, lang);
        LOGGER.info("[/" + ArknightsApplication.getIpAddr(request) + "] GET /api/gacha/cate poolId=" + effectivePoolId);

        Account account = resolveAccount(secret);
        if (account == null) {
            return jsonNoCache(apiError(1001, en ? "Invalid player session" : "无法验证账户信息"));
        }

        String activeCat = effectivePoolId != null
                ? gachaLogDao.resolveCategory(effectivePoolId, gacha.poolRuleType(effectivePoolId))
                : gachaLogDao.CAT_ALL;
        Set<String> present = gachaLogDao.distinctCategories(account.getUid());

        // Always show ALL + the requested pool's category + any category with existing pulls
        // (and norm/classic/limited/boot so players can switch tabs smoothly).
        JSONArray data = new JSONArray();
        for (String[] def : CATEGORIES) {
            String id = def[0];
            boolean keep = gachaLogDao.CAT_ALL.equals(id)
                    || id.equals(activeCat)
                    || present.contains(id)
                    || gachaLogDao.CAT_NORM.equals(id)
                    || gachaLogDao.CAT_CLASSIC.equals(id)
                    || gachaLogDao.CAT_LIMITED.equals(id)
                    || gachaLogDao.CAT_BOOT.equals(id);
            if (!keep) {
                continue;
            }
            JSONObject cat = new JSONObject(true);
            cat.put("id", id);
            cat.put("name", en ? def[2] : def[1]);
            cat.put("active", id.equals(activeCat));
            data.add(cat);
        }

        JSONObject out = new JSONObject(true);
        out.put("code", 0);
        out.put("msg", "ok");
        out.put("data", data);
        return jsonNoCache(out);
    }

    @GetMapping(value = {"/api/gacha/history", "/api/gacha/history/"}, produces = "application/json;charset=UTF-8")
    public ResponseEntity<JSONObject> gachaHistoryList(
            @RequestParam(value = "code", required = false) String code,
            @RequestParam(value = "u8_token", required = false) String u8Token,
            @RequestParam(value = "token", required = false) String token,
            @RequestParam(value = "category", required = false) String category,
            @RequestParam(value = "gachaTs", required = false) String gachaTsStr,
            @RequestParam(value = "pos", required = false) String posStr,
            @RequestParam(value = "lang", required = false) String lang,
            HttpServletRequest request) {
        String secret = firstNonBlank(code, u8Token, token);
        boolean en = isEnglishRequest(request, lang);
        LOGGER.info("[/" + ArknightsApplication.getIpAddr(request) + "] GET /api/gacha/history category=" + category);

        Account account = resolveAccount(secret);
        if (account == null) {
            return jsonNoCache(apiError(1001, en ? "Invalid player session" : "无法验证账户信息"));
        }

        Long cursorTs = parseLongOrNull(gachaTsStr);
        Integer cursorPos = parseIntOrNull(posStr);
        List<Map<String, Object>> rows = gachaLogDao.queryPage(
                account.getUid(), category, cursorTs, cursorPos, PAGE_SIZE);

        boolean hasMore = rows.size() > PAGE_SIZE;
        int count = Math.min(rows.size(), PAGE_SIZE);
        JSONArray list = new JSONArray();
        for (int i = 0; i < count; i++) {
            Map<String, Object> row = rows.get(i);
            String poolId = str(row.get("pool_id"));
            String storedPoolName = str(row.get("pool_name"));
            String charId = str(row.get("char_id"));
            String storedCharName = str(row.get("char_name"));
            int rarity = num(row.get("rarity"));
            boolean isNew = num(row.get("is_new")) != 0;
            long gachaTs = lng(row.get("gacha_ts"));
            int pos = num(row.get("pos"));

            String charName = gachaLogDao.resolveCharName(charId, en);
            if (charName == null || charName.isBlank() || charName.equals(charId)) {
                charName = (storedCharName != null && !storedCharName.isBlank()) ? storedCharName : charId;
            }
            String poolName = resolveDisplayPoolName(poolId, storedPoolName, en);

            JSONObject rec = new JSONObject(true);
            rec.put("poolId", poolId);
            rec.put("poolName", poolName);
            rec.put("charId", charId);
            rec.put("charName", charName);
            rec.put("rarity", rarity);
            rec.put("isNew", isNew);
            rec.put("gachaTs", String.valueOf(gachaTs));
            rec.put("pos", pos);
            list.add(rec);
        }

        JSONObject data = new JSONObject(true);
        data.put("list", list);
        data.put("hasMore", hasMore);

        JSONObject out = new JSONObject(true);
        out.put("code", 0);
        out.put("msg", "ok");
        out.put("data", data);
        return jsonNoCache(out);
    }

    static String resolveDisplayPoolName(String poolId, String storedPoolName, boolean en) {
        if (poolId != null && poolId.toUpperCase(Locale.ROOT).startsWith("BOOT")) {
            return en ? "Newbie Headhunting" : "新人特惠寻访";
        }
        String raw = storedPoolName;
        if (raw == null || raw.isBlank()) {
            JSONObject row = gacha.findPoolClient(poolId);
            raw = row == null ? null : row.getString("gachaPoolName");
        }
        if (raw == null || raw.isBlank()) {
            return poolId == null ? "" : poolId;
        }
        // Strip Arknights rich-text tags like <@ga.title>...</>
        String cleaned = raw.replaceAll("<[^>]+>", "").trim();
        return cleaned.isEmpty() ? (poolId == null ? "" : poolId) : cleaned;
    }

    private static Account resolveAccount(String secret) {
        if (secret == null || secret.isBlank()) {
            return null;
        }
        List<Account> accounts = userDao.queryAccountBySecret(secret.trim());
        if (accounts != null && accounts.size() == 1) {
            return accounts.get(0);
        }
        return null;
    }

    private static boolean isEnglishRequest(HttpServletRequest request, String lang) {
        if (lang != null && !lang.isBlank()) {
            String l = lang.trim().toLowerCase(Locale.ROOT);
            if (l.startsWith("en")) {
                return true;
            }
            if (l.startsWith("zh")) {
                return false;
            }
        }
        return VirtualOperatorFriends.isGlobalRequest(request);
    }

    private static HttpHeaders noCacheHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setCacheControl(CacheControl.noStore().mustRevalidate());
        headers.setPragma("no-cache");
        headers.setExpires(0L);
        headers.set("Access-Control-Allow-Origin", "*");
        return headers;
    }

    private static ResponseEntity<JSONObject> jsonNoCache(JSONObject body) {
        return ResponseEntity.ok()
                .headers(noCacheHeaders())
                .contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }

    private static JSONObject apiError(int code, String msg) {
        JSONObject out = new JSONObject(true);
        out.put("code", code);
        out.put("msg", msg);
        out.put("data", null);
        return out;
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return null;
    }

    private static Long parseLongOrNull(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static Integer parseIntOrNull(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    private static int num(Object v) {
        return v == null ? 0 : ((Number) v).intValue();
    }

    private static long lng(Object v) {
        return v == null ? 0L : ((Number) v).longValue();
    }

    /** 自包含离线寻访记录页面（供安卓内嵌 WebView 与国际服直接加载，无外部依赖）。 */
    private static String buildHtml() {
        return "<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no,viewport-fit=cover\">"
                + "<title>Headhunting History / 寻访记录</title><style>"
                + "*{box-sizing:border-box;margin:0;padding:0;}"
                + "html,body{width:100%;height:100%;background:rgba(12,14,18,.94);color:#e6e8ec;"
                + "font-family:-apple-system,'Segoe UI','PingFang SC','Microsoft YaHei',sans-serif;overflow:hidden;}"
                + ".shell{position:fixed;inset:14px;display:flex;flex-direction:column;background:#16191f;"
                + "border:1px solid #2b313c;border-radius:6px;box-shadow:0 12px 40px rgba(0,0,0,.65);overflow:hidden;}"
                + ".top{display:flex;align-items:center;justify-content:space-between;padding:12px 18px;"
                + "background:#1d222b;border-bottom:2px solid #0098dc;}"
                + ".top h1{font-size:17px;font-weight:700;letter-spacing:.5px;}"
                + ".top .sub{font-size:12px;color:#8e98a8;margin-left:10px;}"
                + ".close-btn{background:#2d3440;color:#fff;border:1px solid #444e5e;border-radius:4px;"
                + "padding:6px 14px;font-size:13px;cursor:pointer;}"
                + ".close-btn:hover{background:#0098dc;border-color:#0098dc;}"
                + ".body{flex:1;display:flex;min-height:0;}"
                + ".tabs{width:170px;background:#12151a;border-right:1px solid #272d38;overflow-y:auto;padding:8px;}"
                + ".tab{padding:11px 12px;margin-bottom:6px;border-radius:4px;font-size:13px;color:#aeb6c4;"
                + "cursor:pointer;white-space:pre-line;line-height:1.35;border-left:3px solid transparent;}"
                + ".tab:hover{background:#1c212a;color:#fff;}"
                + ".tab.active{background:#1d2b38;color:#fff;font-weight:600;border-left-color:#00a8ff;}"
                + ".main{flex:1;display:flex;flex-direction:column;min-width:0;padding:12px 16px;}"
                + ".hdr,.row{display:grid;grid-template-columns:1.4fr 1.2fr 1fr;gap:10px;align-items:center;padding:9px 12px;}"
                + ".hdr{font-size:12px;color:#8e98a8;text-transform:uppercase;border-bottom:1px solid #2b313c;font-weight:600;}"
                + ".list{flex:1;overflow-y:auto;}"
                + ".row{font-size:13px;border-bottom:1px solid #222731;}"
                + ".row:nth-child(even){background:rgba(255,255,255,.02);}"
                + ".r5{color:#ff9d2e;font-weight:700;}"
                + ".r4{color:#f5d061;font-weight:600;}"
                + ".r3{color:#b78bfa;}"
                + ".r2{color:#6cc8f5;}"
                + ".new-tag{display:inline-block;margin-left:6px;padding:1px 5px;font-size:10px;border-radius:3px;"
                + "background:#0098dc;color:#fff;vertical-align:middle;}"
                + ".time{color:#9aa3b2;font-size:12px;font-variant-numeric:tabular-nums;}"
                + ".empty{padding:48px 16px;text-align:center;color:#7f8897;font-size:14px;}"
                + ".pager{display:flex;align-items:center;justify-content:center;gap:16px;padding:10px 0 2px;}"
                + ".pager button{background:#232934;color:#e6e8ec;border:1px solid #394252;border-radius:4px;"
                + "padding:6px 14px;font-size:13px;cursor:pointer;}"
                + ".pager button:disabled{opacity:.38;cursor:not-allowed;}"
                + ".pager span{font-size:13px;color:#aeb6c4;min-width:48px;text-align:center;}"
                + "</style></head><body><div class=\"shell\">"
                + "<div class=\"top\"><div><span id=\"title\"></span><span class=\"sub\" id=\"sub\"></span></div>"
                + "<button class=\"close-btn\" id=\"closeBtn\">Close</button></div>"
                + "<div class=\"body\"><div class=\"tabs\" id=\"tabs\"></div>"
                + "<div class=\"main\"><div class=\"hdr\"><div id=\"hPool\"></div><div id=\"hOp\"></div><div id=\"hTime\"></div></div>"
                + "<div class=\"list\" id=\"list\"></div>"
                + "<div class=\"pager\"><button id=\"prevBtn\">&lt;</button><span id=\"pageNum\">1</span><button id=\"nextBtn\">&gt;</button></div>"
                + "</div></div></div><script>(function(){"
                + "var sent=false;function post(p){try{var b=window.__JSBridge__||window.HgGameJsBridge||window.HgGameJsBridgeAndroid;"
                + "if(b&&b.postMessage){try{b.postMessage(JSON.stringify(p));}catch(e1){}try{b.postMessage(p);}catch(e2){}}}catch(e){}}"
                + "function ready(){if(sent)return;sent=true;post({type:'ready',data:{}});post({type:'ready'});}"
                + "window.addEventListener('load',ready);ready();"
                + "var tries=0,rt=setInterval(function(){ready();if(++tries>20)clearInterval(rt);},150);"
                + "var qs=new URLSearchParams(window.location.search);"
                + "var token=qs.get('u8_token')||qs.get('code')||qs.get('token')||'';"
                + "var poolId=qs.get('pool_id')||qs.get('poolId')||'';"
                + "var lang=(qs.get('lang')||'').toLowerCase();"
                + "var en=lang.indexOf('en')===0||(location.hostname.indexOf('global')>=0);"
                + "document.getElementById('title').textContent=en?'Headhunting History':'寻访记录';"
                + "document.getElementById('sub').textContent=en?'Local Server Records':'本地服务器实时记录';"
                + "document.getElementById('closeBtn').textContent=en?'Close':'关闭';"
                + "document.getElementById('hPool').textContent=en?'Banner':'寻访卡池';"
                + "document.getElementById('hOp').textContent=en?'Operator':'获得干员';"
                + "document.getElementById('hTime').textContent=en?'Time':'获得时间';"
                + "document.getElementById('closeBtn').onclick=function(){post({type:'close'});try{window.close();}catch(e){}};"
                + "var state={cats:[],cat:null,page:1,cache:{},hasMore:false};"
                + "function fmt(ms){var d=new Date(parseInt(ms,10));if(isNaN(d.getTime()))return '';"
                + "function p(n){return n<10?'0'+n:''+n;}"
                + "return d.getFullYear()+'-'+p(d.getMonth()+1)+'-'+p(d.getDate())+' '+p(d.getHours())+':'+p(d.getMinutes())+':'+p(d.getSeconds());}"
                + "function esc(s){return String(s==null?'':s).replace(/[&<>\"']/g,function(c){return{'&':'&amp;','<':'&lt;','>':'&gt;','\"':'&quot;',\"'\":'&#39;'}[c];});}"
                + "function renderTabs(){var el=document.getElementById('tabs');el.innerHTML='';"
                + "state.cats.forEach(function(c){var d=document.createElement('div');d.className='tab'+(state.cat&&state.cat.id===c.id?' active':'');"
                + "d.textContent=c.name;d.onclick=function(){selectCat(c);};el.appendChild(d);});}"
                + "function renderList(list){var el=document.getElementById('list');"
                + "if(!list||!list.length){el.innerHTML='<div class=\"empty\">'+(en?'No headhunting records yet.':'暂无寻访记录')+'</div>';}"
                + "else{el.innerHTML=list.map(function(r){var star=r.rarity===5?' (6★)':(r.rarity===4?' (5★)':'');"
                + "var nt=r.isNew?'<span class=\"new-tag\">NEW</span>':'';"
                + "return '<div class=\"row\"><div>'+esc(r.poolName)+'</div><div class=\"r'+r.rarity+'\">'+esc(r.charName)+star+nt+'</div><div class=\"time\">'+fmt(r.gachaTs)+'</div></div>';}).join('');}"
                + "document.getElementById('pageNum').textContent=String(state.page);"
                + "document.getElementById('prevBtn').disabled=state.page<=1;"
                + "document.getElementById('nextBtn').disabled=!state.hasMore;}"
                + "function loadPage(cat,page){var cc=state.cache[cat.id]=state.cache[cat.id]||{};"
                + "if(cc[page]){state.cat=cat;state.page=page;state.hasMore=cc[page].hasMore;renderTabs();renderList(cc[page].list);return;}"
                + "var url='/api/gacha/history?code='+encodeURIComponent(token)+'&category='+encodeURIComponent(cat.id)+(en?'&lang=en':'');"
                + "if(page>1&&cc[page-1]&&cc[page-1].list.length){var last=cc[page-1].list[cc[page-1].list.length-1];"
                + "url+='&gachaTs='+encodeURIComponent(last.gachaTs)+'&pos='+encodeURIComponent(last.pos);}"
                + "fetch(url,{cache:'no-store'}).then(function(r){return r.json();}).then(function(res){"
                + "if(res.code!==0||!res.data){document.getElementById('list').innerHTML='<div class=\"empty\">'+esc(res.msg||'Error')+'</div>';return;}"
                + "cc[page]=res.data;state.cat=cat;state.page=page;state.hasMore=!!res.data.hasMore;renderTabs();renderList(res.data.list);"
                + "}).catch(function(){document.getElementById('list').innerHTML='<div class=\"empty\">'+(en?'Connection Error':'网络异常')+'</div>';});}"
                + "function selectCat(cat){loadPage(cat,1);}"
                + "document.getElementById('prevBtn').onclick=function(){if(state.cat&&state.page>1)loadPage(state.cat,state.page-1);};"
                + "document.getElementById('nextBtn').onclick=function(){if(state.cat&&state.hasMore)loadPage(state.cat,state.page+1);};"
                + "var cu='/api/gacha/cate?code='+encodeURIComponent(token)+(poolId?'&poolId='+encodeURIComponent(poolId):'')+(en?'&lang=en':'');"
                + "fetch(cu,{cache:'no-store'}).then(function(r){return r.json();}).then(function(res){"
                + "if(res.code!==0||!res.data||!res.data.length){document.getElementById('list').innerHTML='<div class=\"empty\">'+esc(res.msg||(en?'No Data':'暂无记录'))+'</div>';return;}"
                + "state.cats=res.data;var act=res.data.find(function(c){return c.active;})||res.data[0];selectCat(act);"
                + "}).catch(function(){document.getElementById('list').innerHTML='<div class=\"empty\">'+(en?'Connection Error':'网络异常')+'</div>';});"
                + "})();</script></body></html>";
    }
}
