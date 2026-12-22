package com.hypergryph.arknights;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.auth.AccountMerge;
import com.hypergryph.arknights.core.region.RegionIds;
import com.hypergryph.arknights.core.region.RegionView;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** One save for two games: EN never sees what it lacks, and never loses it. */
class RegionViewTest {
    private static final String CN_ONLY = "char_4230_mcnist";
    private static final long NOW = 1797800000L;
    private static JSONObject defaults;

    @BeforeAll
    static void load() throws Exception {
        Path wd = Path.of(System.getProperty("user.dir"));
        Path root = Files.isDirectory(wd.resolve("LocalArknights_rootlocation")) ? wd.resolve("LocalArknights_rootlocation") : wd;
        System.setProperty("user.dir", root.toString());
        try {
            assertTrue(RegionIds.count() > 1000);
        } finally {
            System.setProperty("user.dir", wd.toString());
        }
        JSONObject d = JSON.parseObject(Files.readString(root.resolve("data/defaultSyncData.json")));
        defaults = d.containsKey("user") ? d.getJSONObject("user") : d;
    }

    private static JSONObject save() {
        return JSON.parseObject(("{'status':{'secretary':'CN','secretarySkinId':'CN#1','gold':100,'nickName':'a'},"
                + "'troop':{'curCharInstId':4,'chars':{'1':{'instId':1,'charId':'char_002_amiya','level':10,'evolvePhase':1,'skills':[]},"
                + "'2':{'instId':2,'charId':'CN','level':90,'evolvePhase':2,'skills':[]},"
                + "'3':{'instId':3,'charId':'char_103_angel','level':1,'evolvePhase':0,'skills':[]}},"
                + "'squads':{'0':{'squadId':'0','slots':[{'charInstId':2,'skillIndex':1},{'charInstId':1,'skillIndex':0},null]}},"
                + "'charGroup':{'CN':{'favorPoint':5},'char_002_amiya':{'favorPoint':1}}},"
                + "'building':{'chars':{'1':{'charId':'char_002_amiya','roomSlotId':'','index':-1},'2':{'charId':'CN','roomSlotId':'slot_1','index':0}},"
                + "'roomSlots':{'slot_1':{'charInstIds':[2,1]}}},"
                + "'inventory':{'4001':5,'p_CN':3},"
                + "'shop':{'GP':{'oneTime':{'info':[{'id':'GP_Once_1','count':1}]}}}}").replace("CN", CN_ONLY).replace('\'', '"'));
    }

    private static JSONObject en(JSONObject s) {
        return RegionView.hide(s, RegionView.hiddenOperators(s), defaults, NOW);
    }

    private static JSONObject copy(JSONObject o) {
        return JSON.parseObject(JSON.toJSONString(o, com.alibaba.fastjson.serializer.SerializerFeature.WriteMapNullValue));
    }

    @Test
    void enSeesNothingItLacksAndTheSaveIsUntouched() {
        JSONObject s = save();
        String before = s.toJSONString();
        JSONObject v = en(s);
        assertEquals(before, s.toJSONString());
        assertFalse(v.toJSONString().contains(CN_ONLY), v.toJSONString());
        assertEquals(2, v.getJSONObject("troop").getJSONObject("chars").size());
        assertNull(v.getJSONObject("troop").getJSONObject("squads").getJSONObject("0").getJSONArray("slots").get(0));
        assertEquals(-1, v.getJSONObject("building").getJSONObject("roomSlots").getJSONObject("slot_1").getJSONArray("charInstIds").get(0));
        assertEquals("char_002_amiya", v.getJSONObject("status").getString("secretary"));
        assertTrue(v.toJSONString().contains("GP_Once_1"), "bought packs show in both games");
    }

    @Test
    void sendingBackWhatWasShownChangesNothing() {
        JSONObject s = save();
        JSONObject echoed = copy(en(s));
        assertEquals(copy(s), copy(RegionView.protect(s, echoed, defaults, NOW)));
    }

    @Test
    void enChangesCountAndHiddenThingsStay() {
        JSONObject s = save();
        JSONObject after = copy(s);
        after.getJSONObject("status").put("gold", 50);
        after.getJSONObject("inventory").put("4001", 9);
        after.getJSONObject("inventory").remove("p_" + CN_ONLY);
        after.getJSONObject("troop").getJSONObject("chars").getJSONObject("1").put("level", 20);
        after.getJSONObject("troop").getJSONObject("squads").getJSONObject("0").put("slots",
                JSON.parseArray("[{\"charInstId\":3,\"skillIndex\":0},{\"charInstId\":1,\"skillIndex\":0},null]"));
        JSONObject out = RegionView.protect(s, after, defaults, NOW);
        assertEquals(50, out.getJSONObject("status").getIntValue("gold"));
        assertEquals(9, out.getJSONObject("inventory").getIntValue("4001"));
        assertEquals(20, out.getJSONObject("troop").getJSONObject("chars").getJSONObject("1").getIntValue("level"));
        assertNotNull(out.getJSONObject("troop").getJSONObject("chars").getJSONObject("2"));
        assertEquals(3, out.getJSONObject("inventory").getIntValue("p_" + CN_ONLY));
        assertEquals(3, out.getJSONObject("troop").getJSONObject("squads").getJSONObject("0").getJSONArray("slots").getJSONObject(0).getIntValue("charInstId"),
                "a place EN filled itself belongs to EN's choice");
    }

    @Test
    void combiningKeepsTheBestOfBoth() {
        JSONObject a = save();
        JSONObject b = copy(a);
        b.getJSONObject("status").put("gold", 70);
        b.getJSONObject("inventory").put("4001", 8);
        JSONObject chars = b.getJSONObject("troop").getJSONObject("chars");
        chars.getJSONObject("1").put("level", 40);
        chars.getJSONObject("2").put("level", 5);
        chars.put("7", JSON.parseObject("{\"instId\":7,\"charId\":\"char_010_chen\",\"level\":3,\"evolvePhase\":0,\"skills\":[]}"));
        b.getJSONObject("shop").getJSONObject("GP").put("oneTime", JSON.parseObject("{\"info\":[{\"id\":\"GP_Once_1\",\"count\":1},{\"id\":\"GP_Once_2\",\"count\":1}]}"));
        String wasA = a.toJSONString();
        String wasB = b.toJSONString();
        JSONObject c = AccountMerge.combine(a, b);
        assertEquals(wasA, a.toJSONString());
        assertEquals(wasB, b.toJSONString());
        assertEquals(100, c.getJSONObject("status").getIntValue("gold"), "the higher amount, not the sum");
        assertEquals(8, c.getJSONObject("inventory").getIntValue("4001"));
        JSONObject cc = c.getJSONObject("troop").getJSONObject("chars");
        assertEquals(4, cc.size());
        assertEquals(40, cc.getJSONObject("1").getIntValue("level"));
        assertEquals(90, cc.getJSONObject("2").getIntValue("level"));
        assertEquals("char_010_chen", cc.getJSONObject("4").getString("charId"));
        assertEquals(4, cc.getJSONObject("4").getIntValue("instId"));
        assertEquals(5, c.getJSONObject("troop").getIntValue("curCharInstId"));
        assertEquals(2, c.getJSONObject("shop").getJSONObject("GP").getJSONObject("oneTime").getJSONArray("info").size());
    }

    /** Optional: private copies of real saves, never part of the project. */
    @Test
    void realSavesSurviveTheRoundTrip() throws Exception {
        String dir = System.getenv("LARK_TEST_SAVES");
        org.junit.jupiter.api.Assumptions.assumeTrue(dir != null);
        JSONObject cn = JSON.parseObject(Files.readString(Path.of(dir, "save_10000002.json")));
        JSONObject en = JSON.parseObject(Files.readString(Path.of(dir, "save_10000004.json")));
        for (JSONObject s : new JSONObject[]{cn, en, AccountMerge.combine(cn, en)}) {
            JSONObject shown = copy(en(s));
            for (Object ch : shown.getJSONObject("troop").getJSONObject("chars").values()) {
                assertFalse(RegionIds.hidden(((JSONObject) ch).getString("charId")));
            }
            // An EN action works on the real save; what the game itself sends back is what it was shown.
            JSONObject after = copy(s);
            for (String part : new String[]{"troop", "building", "skin", "status", "background", "homeTheme", "avatar", "inventory", "medal"}) {
                if (shown.get(part) != null) {
                    after.put(part, shown.get(part));
                }
            }
            JSONObject out = copy(RegionView.protect(s, after, defaults, NOW));
            JSONObject want = copy(s);
            for (String part : want.keySet()) {
                assertEquals(want.get(part), out.get(part), part);
            }
        }
        JSONObject both = AccountMerge.combine(cn, en);
        System.out.println("combined: operators " + cn.getJSONObject("troop").getJSONObject("chars").size() + " + "
                + en.getJSONObject("troop").getJSONObject("chars").size() + " -> " + both.getJSONObject("troop").getJSONObject("chars").size());
        for (String part : cn.keySet()) {
            assertTrue(both.containsKey(part), part);
        }
    }
}
