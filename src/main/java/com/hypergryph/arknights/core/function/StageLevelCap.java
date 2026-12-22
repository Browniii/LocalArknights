package com.hypergryph.arknights.core.function;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.work.processArray;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lowers over-levelled squad operators to a stage's recommended level, for one battle.
 *
 * The save itself is never lowered. Battle start sends the game lowered COPIES of the operators; every battle
 * ending (win, loss, practice) sends the real ones back; a game that crashed gets the real ones at its next login.
 *
 * The game refuses to start a battle ("does not satisfy the unlockCond of skill ...") when an operator's elite or
 * level is too low for the skill picked in the squad, so an operator is never sent with a skill or module that
 * its lowered level does not allow: either the pick is swapped for the best legal one, or the operator is only
 * lowered as far as the pick allows.
 */
public final class StageLevelCap {

    /** Save key: ids of the operators the game currently shows lowered, plus the squad that was swapped. */
    public static final String SENT_KEY = "_levelCapSent";
    /** Save key written by older versions, which lowered the save itself. */
    public static final String LEGACY_KEY = "_levelCapRestore";

    /** "LV.40", "精英1 LV.35", "精英化1 LV.35", "精英二 LV.1", "推荐平均等级：精英2 LV.20" */
    private static final Pattern DANGER_LEVEL =
            Pattern.compile("(?i)(?:(?:精英化?|E)\\s*([0-2一二]))?\\s*LV\\.?\\s*(\\d+)");

    private StageLevelCap() {
    }

    public static boolean isEnabled() {
        JSONObject battle = battleConfig();
        return battle == null || !battle.containsKey("stageLevelCap") || battle.getBooleanValue("stageLevelCap");
    }

    private static JSONObject battleConfig() {
        JSONObject cfg = ArknightsApplication.serverConfig;
        return cfg == null ? null : cfg.getJSONObject("battle");
    }

    /** true: swap a locked skill/module for the best legal one. false: lower only as far as the pick allows. */
    private static boolean swapPicks() {
        JSONObject battle = battleConfig();
        return battle != null && battle.getBooleanValue("levelCapSwapPicks");
    }

    /** stage_table.dangerLevel as {elite, level}, or null when the stage recommends no level. */
    public static int[] parse(String dangerLevel) {
        if (dangerLevel == null) {
            return null;
        }
        Matcher m = DANGER_LEVEL.matcher(dangerLevel);
        if (!m.find()) {
            return null;
        }
        String elite = m.group(1);
        int phase = elite == null ? 0 : "一".equals(elite) ? 1 : "二".equals(elite) ? 2 : Integer.parseInt(elite);
        return new int[]{phase, Math.max(1, Integer.parseInt(m.group(2)))};
    }

    /**
     * Battle start: builds the troop part of the reply (lowered operators, and the squad if it changed because
     * story operators joined or picks were swapped).
     * Only remembers in the save which operators were sent lowered. Returns null when nothing has to change.
     */
    public static JSONObject lowerForBattle(JSONObject user, JSONObject battleReq, JSONObject stage, boolean isGlobal) {
        if (user == null || battleReq == null || stage == null) {
            return null;
        }
        int[] cap = isEnabled() ? parse(stage.getString("dangerLevel")) : null;
        JSONObject squad = battleReq.getJSONObject("squad");
        JSONArray slots = squad == null ? null : squad.getJSONArray("slots");
        JSONObject chars = charsOf(user);
        if (slots == null || chars == null) {
            return null;
        }
        JSONObject lowered = new JSONObject(true);
        JSONArray newSlots = JSONArray.parseArray(slots.toJSONString());
        boolean squadChanged = !StorySquad.addCast(user, battleReq, newSlots, stage.getString("stageId"), isGlobal).isEmpty();
        for (int i = 0; cap != null && i < newSlots.size(); i++) {
            JSONObject slot = newSlots.getJSONObject(i);
            String instId = slot == null ? null : slot.getString("charInstId");
            JSONObject real = instId == null ? null : chars.getJSONObject(instId);
            if (real == null) {
                continue;
            }
            JSONObject copy = JSONObject.parseObject(real.toJSONString());
            JSONObject before = JSONObject.parseObject(slot.toJSONString());
            // for an operator the story brought in, the server chose the skill, so it may choose another one
            boolean ours = i >= slots.size() || !slot.equals(slots.getJSONObject(i));
            if (lower(copy, slot, cap, ours || swapPicks())) {
                lowered.put(instId, copy);
                squadChanged |= !before.equals(slot);
            }
        }
        if (lowered.isEmpty() && !squadChanged) {
            return null;
        }
        JSONObject troop = new JSONObject(true);
        troop.put("chars", lowered);
        JSONObject sent = new JSONObject(true);
        sent.put("chars", new JSONArray(new java.util.ArrayList<Object>(lowered.keySet())));
        String squadId = squad.getString("squadId");
        JSONObject savedSquad = squadId == null ? null : squadOf(user, squadId);
        if (squadChanged && savedSquad != null) {
            JSONObject swapped = JSONObject.parseObject(savedSquad.toJSONString());
            swapped.put("slots", newSlots);
            JSONObject squads = new JSONObject(true);
            squads.put(squadId, swapped);
            troop.put("squads", squads);
            sent.put("squadId", squadId);
        }
        user.put(SENT_KEY, sent);
        if (cap != null && !lowered.isEmpty()) {
            ArknightsApplication.LOGGER.info("[stageLevelCap] {} operators lowered to about E{} Lv{} for {}",
                    lowered.size(), cap[0], cap[1], stage.getString("stageId"));
        }
        return troop;
    }

    /**
     * Lowers one operator (and its squad slot) in place. Returns false, changing nothing, if it is not above the cap.
     */
    public static boolean lower(JSONObject ch, JSONObject slot, int[] cap, boolean swapPicks) {
        String charId = ch.getString("charId");
        JSONObject def = processArray.charDef(charId);
        JSONArray phases = def == null ? null : def.getJSONArray("phases");
        if (phases == null || phases.isEmpty()) {
            return false;
        }
        int phase = Math.min(cap[0], phases.size() - 1);
        int level = Math.min(cap[1], phases.getJSONObject(phase).getIntValue("maxLevel"));
        // a stage asking for more elite than this rarity has: its last elite at full level is the closest
        if (cap[0] > phase) {
            level = phases.getJSONObject(phase).getIntValue("maxLevel");
        }
        int[] target = {phase, level};

        String form = ch.getString("currentTmpl");
        boolean templated = form != null && !form.isEmpty() && ch.getJSONObject("tmpl") != null
                && ch.getJSONObject("tmpl").getJSONObject(form) != null;
        JSONObject node = templated ? ch.getJSONObject("tmpl").getJSONObject(form) : ch;
        JSONObject slotForm = templated && slot.getJSONObject("tmpl") != null
                ? slot.getJSONObject("tmpl").getJSONObject(form) : null;
        JSONObject pick = slotForm != null ? slotForm : slot;
        JSONArray skillDefs = templated
                ? processArray.charDef(form).getJSONArray("skills") : def.getJSONArray("skills");

        Integer pickedSkill = pick.getInteger("skillIndex");
        String pickedEquip = pick.getString("currentEquip");
        if (!swapPicks) {
            target = max(target, skillNeeds(skillDefs, pickedSkill));
            target = max(target, equipNeeds(pickedEquip));
        }
        int[] now = {ch.getIntValue("evolvePhase"), ch.getIntValue("level")};
        if (compare(now, target) <= 0) {
            return false;
        }

        ch.put("evolvePhase", target[0]);
        ch.put("level", target[1]);
        ch.put("exp", 0);
        int skillCap = target[0] == 0 ? 4 : 7;
        if (ch.getIntValue("mainSkillLvl") > skillCap) {
            ch.put("mainSkillLvl", skillCap);
        }
        if (target[0] < 2) {
            for (JSONArray skills : processArray.allSkillArrays(ch)) {
                for (int i = 0; i < skills.size(); i++) {
                    if (skills.getJSONObject(i) != null) {
                        skills.getJSONObject(i).put("specializeLevel", 0);
                    }
                }
            }
        }

        // whatever the operator itself has selected must be legal too, not only the squad's pick
        if (compare(skillNeeds(skillDefs, node.getInteger("defaultSkillIndex")), target) > 0) {
            node.put("defaultSkillIndex", bestSkill(skillDefs, target));
        }
        if (compare(equipNeeds(node.getString("currentEquip")), target) > 0) {
            node.put("currentEquip", basicEquip(node));
        }
        if (compare(skillNeeds(skillDefs, pickedSkill), target) > 0) {
            pick.put("skillIndex", bestSkill(skillDefs, target));
        }
        if (compare(equipNeeds(pickedEquip), target) > 0) {
            pick.put("currentEquip", basicEquip(node));
        }
        return true;
    }

    /** Elite/level a skill needs ({0, 1} when there is no such skill). */
    public static int[] skillNeeds(JSONArray skillDefs, Integer index) {
        if (skillDefs == null || index == null || index < 0 || index >= skillDefs.size()) {
            return new int[]{0, 1};
        }
        JSONObject cond = skillDefs.getJSONObject(index).getJSONObject("unlockCond");
        if (cond == null || cond.getString("phase") == null) {
            return new int[]{0, 1};
        }
        return new int[]{ArknightsApplication.getCharPhase(cond.getString("phase")),
                Math.max(1, cond.getIntValue("level"))};
    }

    /** Elite/level a module needs ({0, 1} for none or the basic one). */
    public static int[] equipNeeds(String equipId) {
        JSONObject def = equipId == null || ArknightsApplication.uniequipTable == null
                ? null : ArknightsApplication.uniequipTable.getJSONObject(equipId);
        if (def == null || def.getString("unlockEvolvePhase") == null) {
            return new int[]{0, 1};
        }
        return new int[]{ArknightsApplication.getCharPhase(def.getString("unlockEvolvePhase")),
                Math.max(1, def.getIntValue("unlockLevel"))};
    }

    private static int bestSkill(JSONArray skillDefs, int[] at) {
        for (int i = skillDefs == null ? -1 : skillDefs.size() - 1; i >= 0; i--) {
            if (compare(skillNeeds(skillDefs, i), at) <= 0) {
                return i;
            }
        }
        return -1;
    }

    /** The operator's basic (level 0) module, which every elite may use, or null. */
    private static String basicEquip(JSONObject node) {
        JSONObject equip = node.getJSONObject("equip");
        if (equip != null) {
            for (String id : equip.keySet()) {
                JSONObject def = ArknightsApplication.uniequipTable.getJSONObject(id);
                if (def != null && "INITIAL".equals(def.getString("type"))) {
                    return id;
                }
            }
        }
        return null;
    }

    private static int compare(int[] a, int[] b) {
        return a[0] != b[0] ? Integer.compare(a[0], b[0]) : Integer.compare(a[1], b[1]);
    }

    private static int[] max(int[] a, int[] b) {
        return compare(a, b) >= 0 ? a : b;
    }

    /** Battle end: takes (and clears) the note of what the game shows lowered. Null when nothing was lowered. */
    public static JSONObject takeSent(JSONObject user) {
        restoreLegacy(user);
        return user == null ? null : (JSONObject) user.remove(SENT_KEY);
    }

    /** Puts the real operators (and squad) into a battle-end reply, so the game shows them as they really are. */
    public static JSONObject sendReal(JSONObject reply, JSONObject user, JSONObject sent) {
        JSONObject delta = sent == null || reply == null ? null : reply.getJSONObject("playerDataDelta");
        JSONObject modified = delta == null ? null : delta.getJSONObject("modified");
        JSONObject real = charsOf(user);
        if (modified == null || real == null) {
            return reply;
        }
        JSONObject troop = child(modified, "troop");
        JSONObject chars = child(troop, "chars");
        JSONArray ids = sent.getJSONArray("chars");
        for (int i = 0; ids != null && i < ids.size(); i++) {
            JSONObject ch = real.getJSONObject(ids.getString(i));
            if (ch != null) {
                chars.put(ids.getString(i), ch);
            }
        }
        String squadId = sent.getString("squadId");
        JSONObject squad = squadId == null ? null : squadOf(user, squadId);
        if (squad != null) {
            child(troop, "squads").put(squadId, squad);
        }
        return reply;
    }

    /** Undoes what older versions wrote into the save itself. */
    public static boolean restoreLegacy(JSONObject user) {
        JSONObject backup = user == null ? null : (JSONObject) user.remove(LEGACY_KEY);
        JSONObject chars = charsOf(user);
        if (backup == null || backup.isEmpty() || chars == null) {
            return backup != null;
        }
        for (String instId : backup.keySet()) {
            JSONObject orig = backup.getJSONObject(instId);
            JSONObject ch = chars.getJSONObject(instId);
            if (orig == null || ch == null) {
                continue;
            }
            for (String key : new String[]{"evolvePhase", "level", "exp", "mainSkillLvl", "currentEquip"}) {
                if (orig.containsKey(key)) {
                    ch.put(key, orig.get(key));
                }
            }
            JSONArray masteries = orig.getJSONArray("masteries");
            JSONArray skills = ch.getJSONArray("skills");
            for (int i = 0; masteries != null && skills != null && i < Math.min(masteries.size(), skills.size()); i++) {
                if (skills.getJSONObject(i) != null) {
                    skills.getJSONObject(i).put("specializeLevel", masteries.getIntValue(i));
                }
            }
        }
        ArknightsApplication.LOGGER.info("[stageLevelCap] {} operators put back to their real level", backup.size());
        return true;
    }

    private static JSONObject charsOf(JSONObject user) {
        JSONObject troop = user == null ? null : user.getJSONObject("troop");
        return troop == null ? null : troop.getJSONObject("chars");
    }

    private static JSONObject squadOf(JSONObject user, String squadId) {
        JSONObject squads = user.getJSONObject("troop").getJSONObject("squads");
        return squads == null ? null : squads.getJSONObject(squadId);
    }

    private static JSONObject child(JSONObject parent, String key) {
        JSONObject c = parent.getJSONObject(key);
        if (c == null) {
            c = new JSONObject(true);
            parent.put(key, c);
        }
        return c;
    }
}
