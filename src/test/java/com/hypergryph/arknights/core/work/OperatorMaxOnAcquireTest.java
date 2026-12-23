package com.hypergryph.arknights.core.work;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.OperatorAdminController;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The optional "new operators arrive maxed" feature: when operators.maxOnAcquire is on,
 * a freshly-built 6-star should come out at E2 / max level / skill 7 / max potential / max trust.
 * Reuses the same trainOne path as the GM "recruit maxed" tool, so caps are respected.
 */
class OperatorMaxOnAcquireTest {

    private static final String SILVERASH = "char_172_svrash";   // 6-star, has E2 + modules

    @BeforeAll
    static void load() throws Exception {
        Path wd = Path.of(System.getProperty("user.dir"));
        Path root = Files.isDirectory(wd.resolve("LocalArknights_rootlocation"))
                ? wd.resolve("LocalArknights_rootlocation") : wd;
        Path ex = root.resolve("data/excel");
        ArknightsApplication.characterJson = JSON.parseObject(Files.readString(ex.resolve("character_table.json")));
        ArknightsApplication.favorTable = JSON.parseObject(Files.readString(ex.resolve("favor_table.json")));
        ArknightsApplication.uniequipTable = JSON.parseObject(Files.readString(ex.resolve("uniequip_table.json"))).getJSONObject("equipDict");
        ArknightsApplication.charwordTable = JSON.parseObject(Files.readString(ex.resolve("charword_table.json")));
        JSONObject skinAll = JSON.parseObject(Files.readString(ex.resolve("skin_table.json")));
        ArknightsApplication.skinTable = skinAll.getJSONObject("charSkins");
        ArknightsApplication.skinTableFull = skinAll;
    }

    @AfterEach
    void reset() {
        ArknightsApplication.serverConfig = null;
    }

    /** Minimal user holding one freshly-built operator, enough for maxOut (chars + charGroup). */
    private static JSONObject userWith(JSONObject charInstance, String charId) {
        JSONObject chars = new JSONObject(true);
        chars.put("1", charInstance);
        JSONObject charGroup = new JSONObject(true);
        charGroup.put(charId, new JSONObject(true) {{ put("favorPoint", 0); }});
        JSONObject troop = new JSONObject(true);
        troop.put("chars", chars);
        troop.put("charGroup", charGroup);
        JSONObject user = new JSONObject(true);
        user.put("troop", troop);
        return user;
    }

    @Test
    void offByDefault() {
        ArknightsApplication.serverConfig = null;
        assertFalse(OperatorAdminController.maxOnAcquireEnabled());
        ArknightsApplication.serverConfig = JSON.parseObject("{\"operators\":{\"maxOnAcquire\":false}}");
        assertFalse(OperatorAdminController.maxOnAcquireEnabled());
        ArknightsApplication.serverConfig = JSON.parseObject("{\"operators\":{\"maxOnAcquire\":true}}");
        assertTrue(OperatorAdminController.maxOnAcquireEnabled());
    }

    @Test
    void maxOutTakesASixStarToTheTop() {
        JSONObject def = ArknightsApplication.characterJson.getJSONObject(SILVERASH);
        int e2Cap = def.getJSONArray("phases").getJSONObject(2).getIntValue("maxLevel");
        int maxPot = def.getIntValue("maxPotentialLevel");
        int maxFavor = ArknightsApplication.favorTable.getIntValue("maxFavor");

        JSONObject c = processArray.createNewCharacter(SILVERASH, 1);
        assertEquals(0, c.getIntValue("evolvePhase"), "starts at E0");
        assertEquals(1, c.getIntValue("level"), "starts at level 1");

        OperatorAdminController.maxOut(userWith(c, SILVERASH), c);

        assertEquals(2, c.getIntValue("evolvePhase"), "promoted to E2");
        assertEquals(e2Cap, c.getIntValue("level"), "levelled to the E2 cap");
        assertEquals(7, c.getIntValue("mainSkillLvl"), "skill level 7");
        assertEquals(maxPot, c.getIntValue("potentialRank"), "max potential");
        assertEquals(maxFavor, c.getIntValue("favorPoint"), "max trust");
    }

    @Test
    void maxOutIsNullSafe() {
        assertDoesNotThrow(() -> OperatorAdminController.maxOut(null, null));
    }
}
