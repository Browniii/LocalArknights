package com.hypergryph.arknights;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.function.StageLevelCap;
import com.hypergryph.arknights.core.work.processArray;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class StageLevelCapTest {

    private static JSONObject stages;

    @BeforeAll
    static void load() throws Exception {
        Path wd = Path.of(System.getProperty("user.dir"));
        Path root = Files.isDirectory(wd.resolve("LocalArknights_rootlocation"))
                ? wd.resolve("LocalArknights_rootlocation") : wd;
        Path excel = root.resolve("data/excel");
        ArknightsApplication.serverConfig = JSON.parseObject("{\"battle\":{}}");
        ArknightsApplication.characterJson = read(excel.resolve("character_table.json"));
        ArknightsApplication.charPatchTable = read(excel.resolve("char_patch_table.json"));
        ArknightsApplication.uniequipTable = read(excel.resolve("uniequip_table.json")).getJSONObject("equipDict");
        stages = read(excel.resolve("stage_table.json")).getJSONObject("stages");
    }

    private static JSONObject read(Path p) throws Exception {
        return JSON.parseObject(Files.readString(p));
    }

    @AfterEach
    void reset() {
        ArknightsApplication.serverConfig = JSON.parseObject("{\"battle\":{}}");
    }

    private static JSONArray phasesOf(String charId) {
        return processArray.charDef(charId).getJSONArray("phases");
    }

    /** A fully raised operator. form != null: Amiya in that form, with the base node emptied like the game does. */
    private static JSONObject maxed(String charId, String form, int skill, String equipId) {
        JSONArray phases = phasesOf(charId);
        JSONObject ch = new JSONObject(true);
        ch.put("charId", charId);
        ch.put("evolvePhase", phases.size() - 1);
        ch.put("level", phases.getJSONObject(phases.size() - 1).getIntValue("maxLevel"));
        ch.put("exp", 0);
        ch.put("mainSkillLvl", 7);
        JSONObject node = ch;
        if (form != null) {
            node = new JSONObject(true);
            JSONObject tmpl = new JSONObject(true);
            tmpl.put(form, node);
            ch.put("tmpl", tmpl);
            ch.put("currentTmpl", form);
            ch.put("skills", new JSONArray());
            ch.put("defaultSkillIndex", -1);
        }
        JSONArray skills = new JSONArray();
        JSONArray defs = processArray.charDef(form == null ? charId : form).getJSONArray("skills");
        for (int i = 0; i < defs.size(); i++) {
            JSONObject s = new JSONObject(true);
            s.put("skillId", defs.getJSONObject(i).getString("skillId"));
            s.put("unlock", 1);
            s.put("specializeLevel", 3);
            skills.add(s);
        }
        node.put("skills", skills);
        node.put("defaultSkillIndex", skill);
        node.put("equip", processArray.buildEquipSlots(form == null ? charId : form));
        node.put("currentEquip", equipId);
        return ch;
    }

    private static void assertLegal(String what, JSONObject ch, JSONObject slot) {
        String form = ch.getString("currentTmpl");
        JSONObject node = form == null ? ch : ch.getJSONObject("tmpl").getJSONObject(form);
        JSONArray defs = processArray.charDef(form == null ? ch.getString("charId") : form).getJSONArray("skills");
        int[] at = {ch.getIntValue("evolvePhase"), ch.getIntValue("level")};
        assertTrue(at[1] >= 1 && at[1] <= phasesOf(ch.getString("charId")).getJSONObject(at[0]).getIntValue("maxLevel"),
                what + ": level " + at[1] + " at elite " + at[0]);
        for (JSONObject picker : List.of(node, slot)) {
            int skill = picker.getIntValue(picker == node ? "defaultSkillIndex" : "skillIndex");
            assertTrue(skill >= -1 && skill < defs.size(), what + ": skill " + skill);
            assertFalse(skill == -1 && !defs.isEmpty(), what + ": has skills but none picked");
            int[] s = StageLevelCap.skillNeeds(defs, skill);
            int[] e = StageLevelCap.equipNeeds(picker.getString("currentEquip"));
            for (int[] need : List.of(s, e)) {
                assertTrue(at[0] > need[0] || at[0] == need[0] && at[1] >= need[1],
                        what + ": E" + at[0] + " Lv" + at[1] + " but the pick needs E" + need[0] + " Lv" + need[1]);
            }
        }
    }

    /** Every operator, at every recommended level any stage has, with every skill and module picked. */
    @Test
    void everyOperatorIsLegalAtEveryStageLevel() {
        Set<String> caps = new TreeSet<>();
        for (String id : stages.keySet()) {
            int[] cap = StageLevelCap.parse(stages.getJSONObject(id).getString("dangerLevel"));
            if (cap != null) {
                caps.add(cap[0] + "," + cap[1]);
            }
        }
        assertTrue(caps.size() > 25, "stage levels found: " + caps);

        List<String[]> operators = new ArrayList<>();
        for (String id : ArknightsApplication.characterJson.keySet()) {
            if (id.startsWith("char_") && ArknightsApplication.characterJson.getJSONObject(id).getJSONArray("phases") != null) {
                operators.add(new String[]{id, null});
            }
        }
        for (String form : ArknightsApplication.charPatchTable.getJSONObject("patchChars").keySet()) {
            operators.add(new String[]{"char_002_amiya", form});
        }
        assertTrue(operators.size() > 400);

        int checked = 0;
        for (String[] op : operators) {
            String self = op[1] == null ? op[0] : op[1];
            List<String> equips = new ArrayList<>(processArray.buildEquipSlots(self).keySet());
            equips.add(null);
            int skillCount = processArray.charDef(self).getJSONArray("skills").size();
            for (int skill = skillCount == 0 ? -1 : 0; skill < skillCount; skill++) {
                for (String equip : equips) {
                    JSONObject full = maxed(op[0], op[1], skill, equip);
                    String text = full.toJSONString();
                    for (String c : caps) {
                        int[] cap = Arrays.stream(c.split(",")).mapToInt(Integer::parseInt).toArray();
                        for (boolean swap : new boolean[]{true, false}) {
                            JSONObject ch = JSON.parseObject(text);
                            JSONObject slot = new JSONObject(true);
                            slot.put("charInstId", 2);
                            slot.put("skillIndex", skill);
                            slot.put("currentEquip", equip);
                            boolean lowered = StageLevelCap.lower(ch, slot, cap, swap);
                            String what = self + " skill " + skill + " " + equip + " cap " + c + " swap " + swap;
                            assertLegal(what, ch, slot);
                            if (!lowered) {
                                assertEquals(JSON.parseObject(text), ch, what + ": must stay untouched");
                            } else if (swap) {
                                assertTrue(ch.getIntValue("evolvePhase") <= cap[0], what);
                            } else {
                                assertEquals(skill, slot.getIntValue("skillIndex"), what + ": pick must stay");
                                assertEquals(equip, slot.getString("currentEquip"), what + ": pick must stay");
                            }
                            checked++;
                        }
                    }
                }
            }
        }
        assertTrue(checked > 50_000, "checked " + checked);
    }

    @Test
    void readsEveryWayTheGameWritesALevel() {
        assertArrayEquals(new int[]{0, 40}, StageLevelCap.parse("LV.40"));
        assertArrayEquals(new int[]{1, 35}, StageLevelCap.parse("精英1 LV.35"));
        assertArrayEquals(new int[]{1, 35}, StageLevelCap.parse("精英化1 LV.35"));
        assertArrayEquals(new int[]{2, 1}, StageLevelCap.parse("精英二 LV.1"));
        assertArrayEquals(new int[]{2, 20}, StageLevelCap.parse("推荐平均等级：精英2 LV.20"));
        for (String none : new String[]{null, "", "-", "推荐平均等级：-"}) {
            assertNull(StageLevelCap.parse(none));
        }
        // any stage text that names an elite must not be read as elite 0
        for (String id : stages.keySet()) {
            String raw = stages.getJSONObject(id).getString("dangerLevel");
            int[] cap = StageLevelCap.parse(raw);
            if (raw != null && raw.contains("精英")) {
                assertTrue(cap != null && cap[0] > 0, id + ": " + raw);
            }
        }
    }

    private static JSONObject accountWithAmiya() {
        JSONObject chars = new JSONObject(true);
        chars.put("2", maxed("char_002_amiya", null, 2, "uniequip_002_amiya"));
        chars.put("10", maxed("char_010_chen", null, 0, null));
        JSONObject slot = JSON.parseObject("{\"charInstId\":2,\"skillIndex\":2,\"currentEquip\":\"uniequip_002_amiya\"}");
        JSONObject slot2 = JSON.parseObject("{\"charInstId\":10,\"skillIndex\":0}");
        JSONObject squad = new JSONObject(true);
        squad.put("squadId", "0");
        squad.put("slots", new JSONArray(new ArrayList<>(Arrays.asList(slot, slot2, null))));
        JSONObject user = JSON.parseObject("{\"troop\":{\"squads\":{}}}");
        user.getJSONObject("troop").put("chars", chars);
        user.getJSONObject("troop").getJSONObject("squads").put("0", squad);
        return user;
    }

    private static JSONObject requestFor(JSONObject user) {
        JSONObject req = new JSONObject(true);
        req.put("squad", JSON.parse(user.getJSONObject("troop").getJSONObject("squads").getString("0")));
        return req;
    }

    /** The crash of 2026-12-21: 3-1 with Amiya's third skill picked. */
    @Test
    void threeOneWithAmiyaThirdSkill() {
        for (boolean swap : new boolean[]{true, false}) {
            ArknightsApplication.serverConfig.getJSONObject("battle").put("levelCapSwapPicks", swap);
            JSONObject user = accountWithAmiya();
            String troopBefore = user.getJSONObject("troop").toJSONString();
            JSONObject troop = StageLevelCap.lowerForBattle(user, requestFor(user), stages.getJSONObject("main_03-01"), false);
            assertNotNull(troop);
            assertEquals(troopBefore, user.getJSONObject("troop").toJSONString(), "the save must keep the real operators");

            JSONObject amiya = troop.getJSONObject("chars").getJSONObject("2");
            JSONObject slot = swap ? troop.getJSONObject("squads").getJSONObject("0").getJSONArray("slots").getJSONObject(0)
                    : requestFor(user).getJSONObject("squad").getJSONArray("slots").getJSONObject(0);
            assertLegal("Amiya in 3-1, swap " + swap, amiya, slot);
            JSONObject chen = troop.getJSONObject("chars").getJSONObject("10");
            assertEquals(0, chen.getIntValue("evolvePhase"));
            assertEquals(40, chen.getIntValue("level"));

            // the end of the battle shows the real ones again, once
            JSONObject sent = StageLevelCap.takeSent(user);
            JSONObject reply = JSON.parseObject("{\"playerDataDelta\":{\"modified\":{},\"deleted\":{}}}");
            StageLevelCap.sendReal(reply, user, sent);
            JSONObject shown = reply.getJSONObject("playerDataDelta").getJSONObject("modified").getJSONObject("troop");
            JSONObject real = JSON.parseObject(troopBefore);
            assertEquals(real.getJSONObject("chars"), JSON.parse(shown.getString("chars")));
            if (swap) {
                assertEquals(real.getJSONObject("squads"), JSON.parse(shown.getString("squads")));
            }
            assertNull(StageLevelCap.takeSent(user));
        }
    }

    @Test
    void offMeansOffAndLowOperatorsStayAsTheyAre() {
        JSONObject user = accountWithAmiya();
        JSONObject stage = stages.getJSONObject("main_03-01");
        ArknightsApplication.serverConfig.getJSONObject("battle").put("stageLevelCap", false);
        assertNull(StageLevelCap.lowerForBattle(user, requestFor(user), stage, false));
        ArknightsApplication.serverConfig.getJSONObject("battle").put("stageLevelCap", true);
        for (Object ch : user.getJSONObject("troop").getJSONObject("chars").values()) {
            ((JSONObject) ch).put("evolvePhase", 0);
            ((JSONObject) ch).put("level", 5);
        }
        assertNull(StageLevelCap.lowerForBattle(user, requestFor(user), stage, false));
        assertFalse(user.containsKey(StageLevelCap.SENT_KEY));
    }

    @Test
    void savesLoweredByTheOldVersionAreRepaired() {
        JSONObject user = accountWithAmiya();
        String before = user.toJSONString();
        JSONObject chen = user.getJSONObject("troop").getJSONObject("chars").getJSONObject("10");
        user.put(StageLevelCap.LEGACY_KEY, JSON.parseObject(
                "{\"10\":{\"evolvePhase\":2,\"level\":90,\"exp\":0,\"mainSkillLvl\":7,\"masteries\":[3,3,3]}}"));
        chen.put("evolvePhase", 0);
        chen.put("level", 40);
        chen.put("mainSkillLvl", 4);
        for (Object s : chen.getJSONArray("skills")) {
            ((JSONObject) s).put("specializeLevel", 0);
        }
        assertNull(StageLevelCap.takeSent(user));
        assertEquals(JSON.parseObject(before), JSON.parseObject(user.toJSONString()));
    }
}
