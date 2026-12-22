package com.hypergryph.arknights;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.work.checkCanCheckIn;
import com.hypergryph.arknights.game.gacha;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.*;

public class LiveDebugRegressionTest {

    @Test
    void tomorrow4AmUsesServerClockAndDoesNotLoopBuildingSync() {
        long serverNow = ArknightsApplication.getTimestamp();
        long tomorrow4Am = checkCanCheckIn.getTomorrow4Am();
        assertTrue(tomorrow4Am > serverNow,
                "getTomorrow4Am() must be strictly ahead of ArknightsApplication.getTimestamp() (was "
                        + tomorrow4Am + " vs serverNow=" + serverNow + ")");
        assertFalse(checkCanCheckIn.canCheckIn(tomorrow4Am, serverNow),
                "canCheckIn(getTomorrow4Am(), serverNow) must be false so /building/sync does not loop infinitely");
    }

    @Test
    void bootPoolIsAllowedAndBuildsValidStorylessPool() throws Exception {
        Method isAllowed = gacha.class.getDeclaredMethod("isAllowedPermanentPool", String.class);
        isAllowed.setAccessible(true);
        assertEquals(Boolean.TRUE, isAllowed.invoke(null, "BOOT_0_1_3"),
                "BOOT_0_1_3 must be allowed");
        assertEquals(Boolean.FALSE, isAllowed.invoke(null, "NORM_99_0_1"),
                "Non-BOOT banners stay closed");

        Method loadPool = gacha.class.getDeclaredMethod("loadPoolData", String.class, boolean.class);
        loadPool.setAccessible(true);
        JSONObject cnPool = (JSONObject) loadPool.invoke(null, "BOOT_0_1_3", false);
        assertNotNull(cnPool);
        JSONArray perAvail = cnPool.getJSONObject("detailInfo")
                .getJSONObject("availCharInfo")
                .getJSONArray("perAvailList");
        assertEquals(3, perAvail.size(), "Custom BOOT pool should have 5*, 4*, 3* tiers");
        assertEquals(4, perAvail.getJSONObject(0).getIntValue("rarityRank"));
        assertTrue(perAvail.getJSONObject(0).getJSONArray("charIdList").size() >= 8);
    }
}
