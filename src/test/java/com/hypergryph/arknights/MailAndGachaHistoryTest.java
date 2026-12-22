package com.hypergryph.arknights;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.dao.gachaLogDao;
import com.hypergryph.arknights.game.gachaHistory;
import com.hypergryph.arknights.game.mail;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.*;

public class MailAndGachaHistoryTest {

    @Test
    void gachaCategoryClassificationCoversAllBannerTypes() {
        assertEquals(gachaLogDao.CAT_BOOT, gachaLogDao.resolveCategory("BOOT_0_1_3", "NORMAL"));
        assertEquals(gachaLogDao.CAT_NORM, gachaLogDao.resolveCategory("NORM_30_0_1", "NORMAL"));
        assertEquals(gachaLogDao.CAT_CLASSIC, gachaLogDao.resolveCategory("CLASSIC_0_1", "CLASSIC"));
        assertEquals(gachaLogDao.CAT_CLASSIC, gachaLogDao.resolveCategory("FESCLASSIC_0_1", "FESCLASSIC"));
        assertEquals(gachaLogDao.CAT_LIMITED, gachaLogDao.resolveCategory("LIMITED_10_0_1", "LIMITED"));
        assertEquals(gachaLogDao.CAT_LINKAGE, gachaLogDao.resolveCategory("LINKAGE_0_1", "LINKAGE"));
    }

    @Test
    void gachaPageReturnsNoCacheHtmlWithJsBridge() {
        gachaHistory controller = new gachaHistory();
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/gacha");
        req.setRemoteAddr("127.0.0.1");
        ResponseEntity<String> resp = controller.gachaPage(req);

        assertEquals(200, resp.getStatusCodeValue());
        assertNotNull(resp.getBody());
        assertTrue(resp.getBody().contains("__JSBridge__"));
        assertTrue(resp.getBody().contains("/api/gacha/cate"));
        assertTrue(resp.getBody().contains("/api/gacha/history"));
        String cc = resp.getHeaders().getCacheControl();
        assertNotNull(cc);
        assertTrue(cc.contains("no-store"));
    }

    @Test
    void mailUsesWallClockAndDoesNotExpireUnderCleanTimestampOffset() throws Exception {
        long wallNow = System.currentTimeMillis() / 1000L;
        JSONObject def = new JSONObject(true);
        def.put("subject", "Test Mail");
        def.put("content", "Hello Doctor");
        def.put("expireDays", 2);
        def.put("items", new JSONArray());

        JSONObject built = mail.buildMail(def, 751, "1", null);
        long createAt = built.getLongValue("createAt");
        long expireAt = built.getLongValue("expireAt");
        assertTrue(Math.abs(createAt - wallNow) < 10,
                "mail.buildMail createAt should use real wall-clock time, not offset game time");
        assertEquals(createAt + 2L * 86400L, expireAt);

        Method isExpired = mail.class.getDeclaredMethod("isExpired", JSONObject.class, long.class);
        isExpired.setAccessible(true);
        assertEquals(Boolean.FALSE, isExpired.invoke(null, built, wallNow),
                "A freshly created 2-day mail must not be expired at wall-clock time");
    }
}
