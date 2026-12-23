package com.hypergryph.arknights.core.work;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Newly-acquired operators should speak the server's chosen default language (EN by default),
 * falling back to the operator's own game default when it has no voice in that language.
 */
class ProcessArrayVoiceTest {

    @BeforeAll
    static void load() throws Exception {
        Path wd = Path.of(System.getProperty("user.dir"));
        Path root = Files.isDirectory(wd.resolve("LocalArknights_rootlocation"))
                ? wd.resolve("LocalArknights_rootlocation") : wd;
        ArknightsApplication.charwordTable = JSON.parseObject(
                Files.readString(root.resolve("data/excel/charword_table.json")));
    }

    @AfterEach
    void reset() {
        ArknightsApplication.serverConfig = null;
    }

    private static boolean hasVoice(String charId, String lang) {
        JSONObject vld = ArknightsApplication.charwordTable.getJSONObject("voiceLangDict");
        JSONObject entry = vld == null ? null : vld.getJSONObject(charId);
        JSONObject dict = entry == null ? null : entry.getJSONObject("dict");
        return dict != null && dict.containsKey(lang);
    }

    @Test
    void defaultsToEnglishWhenTheOperatorHasIt() {
        assertTrue(hasVoice("char_002_amiya", "EN"), "test assumes Amiya has an EN voice");
        ArknightsApplication.serverConfig = null;                 // no config at all
        assertEquals("EN", processArray.defaultVoiceLan("char_002_amiya"));
        ArknightsApplication.serverConfig = JSON.parseObject("{\"operators\":{\"defaultVoiceLan\":\"EN\"}}");
        assertEquals("EN", processArray.defaultVoiceLan("char_002_amiya"));
    }

    @Test
    void fallsBackToTheOperatorsOwnDefaultWhenTheLanguageIsMissing() {
        String own = ArknightsApplication.charwordTable.getJSONObject("charDefaultTypeDict").getString("char_002_amiya");
        ArknightsApplication.serverConfig = JSON.parseObject("{\"operators\":{\"defaultVoiceLan\":\"ZZ_NOT_A_LANG\"}}");
        assertEquals(own, processArray.defaultVoiceLan("char_002_amiya"),
                "an operator with no voice in the wanted language keeps its own default");
    }

    @Test
    void honoursAConfiguredNonEnglishDefault() {
        assertTrue(hasVoice("char_002_amiya", "JP"), "test assumes Amiya has a JP voice");
        ArknightsApplication.serverConfig = JSON.parseObject("{\"operators\":{\"defaultVoiceLan\":\"JP\"}}");
        assertEquals("JP", processArray.defaultVoiceLan("char_002_amiya"));
    }
}
