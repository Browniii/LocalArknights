package com.hypergryph.arknights.game;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.hypergryph.arknights.ArknightsApplication;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class RecruitRobotsTest {

    @Test
    void theRobotListHoldsOnlyOneStarRobots() throws Exception {
        Path wd = Path.of(System.getProperty("user.dir"));
        Path root = Files.isDirectory(wd.resolve("LocalArknights_rootlocation")) ? wd.resolve("LocalArknights_rootlocation") : wd;
        ArknightsApplication.characterJson = JSON.parseObject(Files.readString(root.resolve("data/excel/character_table.json")));
        ArknightsApplication.serverConfig = JSON.parseObject("{\"gacha\":{}}");
        assertTrue(gacha.robotsOnly(), "on unless turned off");
        JSONArray robots = gacha.robots(false);
        assertTrue(robots.contains("char_285_medic2") && robots.contains("char_376_therex") && robots.size() >= 8, robots.toString());
        for (Object id : robots) {
            assertEquals("TIER_1", ArknightsApplication.characterJson.getJSONObject((String) id).getString("rarity"));
        }
        assertFalse(robots.contains("char_4091_ulika"), "one star, but not a robot");
        ArknightsApplication.serverConfig = JSON.parseObject("{\"gacha\":{\"recruitRobotsOnly\":false}}");
        assertFalse(gacha.robotsOnly());
    }
}
