package com.hypergryph.arknights.core.function;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.work.processArray;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Puts the operators who appear in a stage's story into the squad for that battle, when the player has them.
 *
 * Who appears where is data/story_cast.json, made from the game's own story scripts by tools/build_story_cast.py.
 * Operators the stage hands out by itself are not in that list. The player's saved squad is never changed.
 */
public final class StorySquad {
    private static final int SQUAD_SIZE = 12;
    private static volatile JSONObject cast;
    private static volatile JSONObject personSource;
    private static volatile Map<String, String> person = new HashMap<>();

    private StorySquad() {
    }

    public static boolean isEnabled() {
        JSONObject battle = ArknightsApplication.serverConfig == null ? null
                : ArknightsApplication.serverConfig.getJSONObject("battle");
        return battle == null || !battle.containsKey("storySquad") || battle.getBooleanValue("storySquad");
    }

    /** Operators in the story of a stage, the most important first. Easy, hard and challenge versions count as the stage. */
    public static List<String> castOf(String stageId) {
        JSONObject all = cast;
        if (all == null) {
            try {
                Path p = Path.of(System.getProperty("user.dir"), "data", "story_cast.json");
                all = JSON.parseObject(Files.readString(p)).getJSONObject("stages");
            } catch (Exception e) {
                ArknightsApplication.LOGGER.warn("[storySquad] no story list: {}", e.toString());
                all = new JSONObject();
            }
            cast = all;
        }
        JSONArray ids = stageId == null ? null : all.getJSONArray(stageId);
        if (ids == null) {
            ids = all.getJSONArray(String.valueOf(StoryAtlasHelper.normalStageId(stageId)));
        }
        return ids == null ? new ArrayList<>() : ids.toJavaList(String.class);
    }

    /**
     * Changes the slots of one battle. Free places are used first, then the last members who are not in the story.
     *
     * @return the operators that were put in
     */
    public static List<String> addCast(JSONObject user, JSONObject battleReq, JSONArray slots, String stageId, boolean isGlobal) {
        List<String> added = new ArrayList<>();
        // auto deploy repeats a recorded battle and needs exactly the recorded squad
        if (!isEnabled() || battleReq.getBooleanValue("isReplay")) {
            return added;
        }
        List<String> ids = castOf(stageId);
        JSONObject chars = user.getJSONObject("troop").getJSONObject("chars");
        if (ids.isEmpty()) {
            return added;
        }
        Map<String, List<String>> owned = new HashMap<>();              // person -> inst ids
        for (String inst : chars.keySet()) {
            JSONObject c = chars.getJSONObject(inst);
            if (c != null && c.getString("charId") != null) {
                owned.computeIfAbsent(personOf(c.getString("charId")), k -> new ArrayList<>()).add(inst);
            }
        }
        Set<String> wanted = new HashSet<>();
        ids.forEach(id -> wanted.add(personOf(id)));
        Set<String> present = new HashSet<>();
        for (int i = 0; i < slots.size(); i++) {
            JSONObject c = charAt(slots, i, chars);
            if (c != null) {
                present.add(personOf(c.getString("charId")));
            }
        }
        JSONObject friend = battleReq.getJSONObject("assistFriend");
        JSONObject friendChar = friend == null ? null : friend.getJSONObject("assistChar");
        if (friendChar != null && friendChar.getString("charId") != null) {
            present.add(personOf(friendChar.getString("charId")));      // the same operator can't be there twice
        }
        while (slots.size() < SQUAD_SIZE) {
            slots.add(null);
        }
        for (String id : ids) {
            String who = personOf(id);
            String inst = present.contains(who) ? null : pick(owned.get(who), id, chars, isGlobal);
            if (inst == null) {
                continue;
            }
            int at = freePlace(slots, chars, wanted);
            if (at < 0) {
                break;                                                  // only story operators are left
            }
            slots.set(at, slotFor(chars.getJSONObject(inst), inst));
            present.add(who);
            added.add(chars.getJSONObject(inst).getString("charId"));
        }
        if (!added.isEmpty()) {
            ArknightsApplication.LOGGER.info("[storySquad] {}: {} joined from the story", stageId, added);
        }
        return added;
    }

    /** The form shown in the story, else another form of the same person that the player has. */
    private static String pick(List<String> insts, String charId, JSONObject chars, boolean isGlobal) {
        String other = null;
        for (String inst : insts == null ? new ArrayList<String>() : insts) {
            String have = chars.getJSONObject(inst).getString("charId");
            if (isGlobal && !EnCatalog.enHasChar(have)) {
                continue;
            }
            if (have.equals(charId)) {
                return inst;
            }
            other = inst;
        }
        return other;
    }

    private static int freePlace(JSONArray slots, JSONObject chars, Set<String> wanted) {
        for (int i = 0; i < slots.size(); i++) {
            if (charAt(slots, i, chars) == null) {
                return i;
            }
        }
        for (int i = slots.size() - 1; i >= 0; i--) {
            if (!wanted.contains(personOf(charAt(slots, i, chars).getString("charId")))) {
                return i;
            }
        }
        return -1;
    }

    private static JSONObject charAt(JSONArray slots, int i, JSONObject chars) {
        JSONObject slot = slots.getJSONObject(i);
        String inst = slot == null ? null : slot.getString("charInstId");
        return inst == null ? null : chars.getJSONObject(inst);
    }

    private static JSONObject slotFor(JSONObject ch, String inst) {
        JSONObject slot = new JSONObject(true);
        slot.put("charInstId", Integer.parseInt(inst));
        slot.put("skillIndex", ch.containsKey("defaultSkillIndex") ? ch.getIntValue("defaultSkillIndex") : -1);
        slot.put("currentEquip", ch.getString("currentEquip"));
        String form = ch.getString("currentTmpl");
        JSONObject forms = ch.getJSONObject("tmpl");
        if (form != null && forms != null) {                            // Amiya: every class has its own picks
            JSONObject picks = new JSONObject(true);
            for (String f : forms.keySet()) {
                JSONObject node = forms.getJSONObject(f);
                picks.put(f, new JSONObject(true).fluentPut("skillIndex", node.getIntValue("defaultSkillIndex"))
                        .fluentPut("currentEquip", node.getString("currentEquip")));
            }
            slot.put("currentTmpl", form);
            slot.put("tmpl", picks);
        }
        return slot;
    }

    /** One id for all forms of a person (Ch'en and Ch'en the Holungday). */
    private static String personOf(String charId) {
        JSONObject meta = ArknightsApplication.charMetaTable;
        if (meta != personSource) {
            Map<String, String> m = new HashMap<>();
            JSONObject groups = meta == null ? null : meta.getJSONObject("spCharGroups");
            if (groups != null) {
                for (String first : groups.keySet()) {
                    groups.getJSONArray(first).forEach(id -> m.put(String.valueOf(id), first));
                }
            }
            person = m;
            personSource = meta;
        }
        return person.getOrDefault(charId, charId);
    }
}
