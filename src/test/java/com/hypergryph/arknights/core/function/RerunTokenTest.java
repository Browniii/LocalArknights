package com.hypergryph.arknights.core.function;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A rerun's mission tokens must land in the rerun, or its shop always shows none. */
class RerunTokenTest {
    private static final String HOME = System.getProperty("user.dir");

    @BeforeAll
    static void serverFolder() {
        System.setProperty("user.dir", HOME + "/LocalArknights_rootlocation");
    }

    @AfterAll
    static void restore() {
        System.setProperty("user.dir", HOME);
    }

    @Test
    void tokensGoToTheEventTheyBelongTo() {
        JSONObject user = JSON.parseObject("{\"activity\":{\"TYPE_ACT9D0\":{\"act47side\":{\"coin\":0},\"act47sre\":{\"coin\":0}}}}");
        assertTrue(MissionHelper.grantActivityCoin(user, "act47side_token_bottle_rep_1", 30));
        assertTrue(MissionHelper.grantActivityCoin(user, "act47side_token_bottle", 7));
        JSONObject acts = user.getJSONObject("activity").getJSONObject("TYPE_ACT9D0");
        assertEquals(30, acts.getJSONObject("act47sre").getIntValue("coin"));
        assertEquals(7, acts.getJSONObject("act47side").getIntValue("coin"));
    }
}
