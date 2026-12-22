package com.hypergryph.arknights.core.region;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * One save, two games. The EN game must not see what it does not have yet, and must not be able to lose it either.
 *
 * <p>{@link #hide} makes the EN version of a save or of a part of it: CN-only operators, skins, stages and so on are
 * left out, a CN-only choice (skin, module, background ...) becomes the default, and a CN-only operator in a squad or
 * in the base becomes a gap. It never changes what it is given; untouched parts are shared with the original.
 *
 * <p>{@link #protect} is the way back. When an EN action saves the account, everything the EN game could not see and
 * only repeated the way it was shown to it (a gap, a default) goes back to what it really is.
 */
public final class RegionView {
    /** list entries are left out when one of these names something EN lacks */
    private static final String[] NAMES = {"id", "charId", "skinId", "itemId", "stageId", "furniId"};
    /** the parts of a save an EN player can overwrite without having seen all of them */
    private static final Set<String> PROTECTED = new HashSet<>(Arrays.asList(
            "troop", "skin", "building", "inventory", "medal", "equipment", "background", "homeTheme", "avatar", "nameCardStyle",
            "dungeon", "storyreview", "social", "status", "charRotation", "dexNav", "gallery", "collectionReward"));
    /** these have their own numbering of operators, unrelated to troop.chars */
    private static final Set<String> OWN_NUMBERS = new HashSet<>(Arrays.asList("rlv2", "tower", "sandboxPerm", "autochessPerm"));
    /** a CN-only Integrated Strategies run waits here while the EN game plays its own */
    public static final String WAITING_RUN = "_rlv2Waiting";

    private RegionView() {
    }

    // ───────────── out: what the EN game gets to see ─────────────

    /** Numbers of the owned operators EN does not have. */
    public static Set<Integer> hiddenOperators(JSONObject user) {
        JSONObject troop = user == null ? null : object(user.get("troop"));
        JSONObject chars = troop == null ? null : object(troop.get("chars"));
        if (chars == null) {
            return Collections.emptySet();
        }
        Set<Integer> out = new HashSet<>();
        for (Map.Entry<String, Object> e : chars.entrySet()) {
            JSONObject ch = object(e.getValue());
            if (ch != null && RegionIds.hidden(ch.getString("charId"))) {
                out.add(Integer.valueOf(e.getKey()));
            }
        }
        return out;
    }

    /** The EN version of a save, or of the changed parts of one. */
    public static JSONObject hide(JSONObject user, Set<Integer> hiddenOperators, JSONObject defaults, long now) {
        JSONObject out = new JSONObject(true);
        for (Map.Entry<String, Object> e : user.entrySet()) {
            if (RegionIds.hidden(e.getKey())) {
                continue;
            }
            Set<Integer> gone = OWN_NUMBERS.contains(e.getKey()) ? Collections.emptySet() : hiddenOperators;
            JSONObject def = defaults == null ? null : object(defaults.get(e.getKey()));
            out.put(e.getKey(), walk(e.getKey(), e.getValue(), gone, def));
        }
        status(user, out, defaults);
        rlv2(user, out, defaults);
        JSONObject season = object(object(out.get("tower")) == null ? null : out.getJSONObject("tower").get("season"));
        if (season != null && RegionIds.hidden(season.getString("id"))) {
            JSONObject tower = copy(out.getJSONObject("tower"));
            JSONObject s = copy(season);
            s.put("id", RegionIds.towerSeason(now));
            tower.put("season", s);
            out.put("tower", tower);
        }
        JSONObject campaigns = object(out.get("campaignsV2"));
        JSONObject open = campaigns == null ? null : object(campaigns.get("open"));
        if (open != null && RegionIds.hidden(open.getString("rotate"))) {
            JSONObject c = copy(campaigns);
            JSONObject o = copy(open);
            o.put("rotate", lastKnown(object(user.getJSONObject("campaignsV2").get("instances")), "camp_r_", open.getString("rotate")));
            c.put("open", o);
            out.put("campaignsV2", c);
        }
        return out;
    }

    /** Any other part of an answer: lists of friends, goods, rewards ... */
    public static Object hideAny(Object value) {
        return walk("", value, Collections.emptySet(), null);
    }

    private static Object walk(String name, Object value, Set<Integer> gone, JSONObject defaults) {
        if (value instanceof Map) {
            return walkObject(name, asObject((Map<?, ?>) value), gone, defaults);
        }
        if (value instanceof List) {
            return walkList(name, (List<?>) value, gone);
        }
        if (value instanceof String && RegionIds.hidden((String) value)) {
            return standIn(name, (String) value, defaults);
        }
        return value;
    }

    private static Object walkObject(String name, JSONObject in, Set<Integer> gone, JSONObject defaults) {
        JSONObject out = null;
        boolean byOperator = !gone.isEmpty() && ("chars".equals(name));
        for (Map.Entry<String, Object> e : in.entrySet()) {
            String key = e.getKey();
            Object old = e.getValue();
            JSONObject child = object(old);
            boolean drop = RegionIds.hidden(key)
                    || (byOperator && isNumber(key) && gone.contains(Integer.valueOf(key)))
                    || (child != null && RegionIds.hidden(text(child, "charId")));
            Object now = drop ? null : walk(key, old, gone, child == null || defaults == null ? defaults : object(defaults.get(key)));
            if (drop || now != old) {
                if (out == null) {
                    out = copy(in);
                }
                if (drop) {
                    out.remove(key);
                } else {
                    out.put(key, now);
                }
            }
        }
        return out == null ? in : out;
    }

    private static Object walkList(String name, List<?> in, Set<Integer> gone) {
        JSONArray out = new JSONArray(in.size());
        boolean changed = false;
        // lists with fixed places keep the place and show a gap
        boolean numbers = "charInstIds".equals(name) || "assist".equals(name) || "presetQueue".equals(name);
        for (Object old : in) {
            if (old instanceof Number && numbers && gone.contains(((Number) old).intValue())) {
                out.add(-1);
                changed = true;
                continue;
            }
            JSONObject o = object(old);
            if (o != null && o.get("charInstId") instanceof Number && gone.contains(o.getIntValue("charInstId"))) {
                out.add(null);
                changed = true;
                continue;
            }
            if ((old instanceof String && RegionIds.hidden((String) old)) || (o != null && namesHidden(o))) {
                changed = true;
                continue;
            }
            Object now = walk(name, old, gone, null);
            changed |= now != old;
            out.add(now);
        }
        return changed ? out : in;
    }

    private static boolean namesHidden(JSONObject o) {
        for (String n : NAMES) {
            if (RegionIds.hidden(text(o, n))) {
                return true;
            }
        }
        for (String inner : new String[]{"mission", "item"}) {
            JSONObject i = object(o.get(inner));
            if (i != null && RegionIds.hidden(text(i, "id"))) {
                return true;
            }
        }
        return false;
    }

    /** What to show in place of a chosen thing EN lacks. */
    private static Object standIn(String name, String value, JSONObject defaults) {
        if (value.startsWith("uniequip_")) {
            String basic = "uniequip_001_" + value.substring(value.indexOf('_', 9) + 1);
            return RegionIds.hidden(basic) ? null : basic;
        }
        if (value.startsWith("char_") && (value.indexOf('@') > 0 || value.indexOf('#') > 0)) {
            String who = value.substring(0, value.indexOf('@') > 0 ? value.indexOf('@') : value.indexOf('#'));
            return who + (who.startsWith("char_10") && who.contains("_amiya") ? "#2" : "#1");   // Amiya's other classes start at #2
        }
        Object def = defaults == null ? null : defaults.get(name);
        return def instanceof String && !RegionIds.hidden((String) def) && !((String) def).isEmpty() ? def : value;
    }

    private static void status(JSONObject user, JSONObject out, JSONObject defaults) {
        JSONObject real = object(user.get("status"));
        JSONObject shown = real == null ? null : object(out.get("status"));
        if (shown == null) {
            return;
        }
        JSONObject s = null;
        if (RegionIds.hidden(real.getString("secretary"))) {
            s = copy(shown);
            s.put("secretary", "char_002_amiya");
            s.put("secretarySkinId", "char_002_amiya#1");
        }
        JSONObject avatar = object(real.get("avatar"));
        if (avatar != null && RegionIds.hidden(avatar.getString("id"))) {
            s = s == null ? copy(shown) : s;
            JSONObject a = new JSONObject(true);
            a.put("type", "ICON");
            a.put("id", "avatar_def_01");
            s.put("avatar", a);
        }
        String stage = real.getString("mainStageProgress");
        if (RegionIds.hidden(stage)) {
            s = s == null ? copy(shown) : s;
            JSONObject dungeon = object(user.get("dungeon"));
            s.put("mainStageProgress", lastKnown(dungeon == null ? null : object(dungeon.get("stages")), "main_", null));
        }
        if (s != null) {
            out.put("status", s);
        }
    }

    /** The last stage of a kind EN knows, by name. */
    private static String lastKnown(JSONObject stages, String prefix, String otherwise) {
        String best = null;
        if (stages != null) {
            for (String id : stages.keySet()) {
                if (id.startsWith(prefix) && !RegionIds.hidden(id) && !id.contains("#") && (best == null || id.compareTo(best) > 0)) {
                    best = id;
                }
            }
        }
        return best == null ? otherwise : best;
    }

    private static String theme(JSONObject user) {
        JSONObject r = object(user.get("rlv2"));
        JSONObject current = r == null ? null : object(r.get("current"));
        JSONObject game = current == null ? null : object(current.get("game"));
        return game == null ? null : game.getString("theme");
    }

    private static void rlv2(JSONObject user, JSONObject out, JSONObject defaults) {
        if (!RegionIds.hidden(theme(user))) {
            return;
        }
        JSONObject r = copy(out.getJSONObject("rlv2"));
        JSONObject def = defaults == null ? null : object(defaults.get("rlv2"));
        if (def != null && def.get("current") != null) {
            r.put("current", def.get("current"));
        } else {
            r.remove("current");
        }
        out.put("rlv2", r);
    }

    // ───────────── in: what an EN action may not take away ─────────────

    /** The save to store after an EN action: {@code after}, with everything put back that EN could not see. */
    public static JSONObject protect(JSONObject before, JSONObject after, JSONObject defaults, long now) {
        Set<Integer> gone = hiddenOperators(before);
        JSONObject shown = hide(before, gone, defaults, now);
        JSONObject out = copy(after);
        for (String part : PROTECTED) {
            if (before.get(part) != null && after.get(part) != null) {
                out.put(part, back(before.get(part), shown.get(part), after.get(part)));
            }
        }
        base(before, out, gone);
        // a CN-only run stays, even when EN started its own
        if (RegionIds.hidden(theme(before)) && !Objects.equals(theme(before), theme(after))) {
            out.put(WAITING_RUN, before.getJSONObject("rlv2").get("current"));
        }
        return out;
    }

    /** Called when the CN game loads the save: a waiting CN-only run comes back once no other run is going on. */
    public static void continueWaitingRun(JSONObject user) {
        Object run = user.get(WAITING_RUN);
        String theme = theme(user);
        if (run != null && (theme == null || theme.isEmpty()) && user.getJSONObject("rlv2") != null) {
            user.getJSONObject("rlv2").put("current", run);
            user.remove(WAITING_RUN);
        }
    }

    private static Object back(Object real, Object shown, Object now) {
        if (real == shown) {
            return now;                                     // EN saw it as it is, so what it did counts
        }
        if (real instanceof Map && now instanceof Map && shown instanceof Map) {
            JSONObject r = asObject((Map<?, ?>) real);
            JSONObject s = asObject((Map<?, ?>) shown);
            JSONObject n = asObject((Map<?, ?>) now);
            JSONObject out = null;
            for (Map.Entry<String, Object> e : r.entrySet()) {
                String key = e.getKey();
                Object value;
                if (!n.containsKey(key)) {
                    if (s.containsKey(key)) {
                        continue;                           // removed by something EN could see
                    }
                    value = e.getValue();
                } else if (!s.containsKey(key)) {
                    continue;                               // hidden from EN, still there
                } else {
                    value = back(e.getValue(), s.get(key), n.get(key));
                    if (value == n.get(key)) {
                        continue;
                    }
                }
                if (out == null) {
                    out = copy(n);
                }
                out.put(key, value);
            }
            return out == null ? now : out;
        }
        if (real instanceof List && now instanceof List && shown instanceof List) {
            List<?> r = (List<?>) real;
            List<?> s = (List<?>) shown;
            List<?> n = (List<?>) now;
            JSONArray out = new JSONArray(n.size());
            out.addAll(n);
            if (r.size() == s.size()) {
                for (int i = 0; i < r.size(); i++) {
                    if (i < n.size()) {
                        out.set(i, sameOperator(r.get(i), n.get(i)) ? back(r.get(i), s.get(i), n.get(i)) : n.get(i));
                    } else if (s.get(i) == null && r.get(i) != null) {
                        while (out.size() < i) {
                            out.add(null);
                        }
                        out.add(r.get(i));                  // a shorter list than before: keep the hidden place
                    }
                }
            } else if (s.equals(n)) {
                return real;                                // only repeated what it was shown
            } else {
                for (Object o : r) {
                    if (o instanceof String && RegionIds.hidden((String) o) && !n.contains(o)) {
                        out.add(o);
                    }
                }
            }
            return out.equals(n) ? now : out;
        }
        return Objects.equals(shown, now) ? real : now;
    }

    /** A place in a squad only gets its CN-only module or skin back when the same operator still stands there. */
    private static boolean sameOperator(Object a, Object b) {
        JSONObject x = object(a);
        JSONObject y = object(b);
        return x == null || y == null || Objects.equals(x.get("charInstId"), y.get("charInstId"));
    }

    /** Hidden operators keep their room in the base unless EN gave the place to somebody else. */
    private static void base(JSONObject before, JSONObject out, Set<Integer> gone) {
        JSONObject b = object(before.get("building"));
        JSONObject now = object(out.get("building"));
        if (gone.isEmpty() || b == null || now == null || b.get("chars") == null || now.get("chars") == null || now.get("roomSlots") == null) {
            return;
        }
        JSONObject chars = null;
        for (Integer id : gone) {
            JSONObject was = b.getJSONObject("chars").getJSONObject(id.toString());
            JSONObject is = now.getJSONObject("chars").getJSONObject(id.toString());
            String room = was == null ? null : was.getString("roomSlotId");
            if (is == null || room == null || room.isEmpty()) {
                continue;
            }
            JSONObject slot = now.getJSONObject("roomSlots").getJSONObject(room);
            int place = slot == null || slot.getJSONArray("charInstIds") == null ? -1 : slot.getJSONArray("charInstIds").indexOf(id);
            String wantRoom = place >= 0 ? room : "";
            if (wantRoom.equals(is.getString("roomSlotId")) && is.getIntValue("index") == place) {
                continue;
            }
            if (chars == null) {
                chars = copy(now.getJSONObject("chars"));
            }
            JSONObject c = copy(is);
            c.put("roomSlotId", wantRoom);
            c.put("index", place);
            chars.put(id.toString(), c);
        }
        if (chars != null) {
            JSONObject n = copy(now);
            n.put("chars", chars);
            out.put("building", n);
        }
    }

    // ───────────── small helpers ─────────────

    private static JSONObject object(Object o) {
        return o instanceof Map ? asObject((Map<?, ?>) o) : null;
    }

    @SuppressWarnings("unchecked")
    private static JSONObject asObject(Map<?, ?> m) {
        return m instanceof JSONObject ? (JSONObject) m : new JSONObject((Map<String, Object>) m);
    }

    private static JSONObject copy(JSONObject o) {
        JSONObject c = new JSONObject(true);
        c.putAll(o);
        return c;
    }

    private static String text(JSONObject o, String key) {
        Object v = o.get(key);
        return v instanceof String ? (String) v : null;
    }

    private static boolean isNumber(String s) {
        return !s.isEmpty() && s.length() < 10 && s.chars().allMatch(Character::isDigit);
    }
}
