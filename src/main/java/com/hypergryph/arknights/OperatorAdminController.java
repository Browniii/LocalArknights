package com.hypergryph.arknights;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.alibaba.fastjson.serializer.SerializerFeature;
import com.hypergryph.arknights.core.dao.userDao;
import com.hypergryph.arknights.core.function.LivePush;
import com.hypergryph.arknights.core.pojo.Account;
import com.hypergryph.arknights.core.work.processArray;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Operator manager for the GM panel ({@code /admin/operators}): train or recruit many operators at once.
 *
 * <p>Every limit is read from the game tables, so nothing can go past what the game itself allows:
 * level per rarity and promotion, skill level and mastery, potential, trust, module level and trust.
 * A change runs under the account lock, in one read and one write, after the whole save was backed up.
 */
@RestController
public class OperatorAdminController {

    private static final int KEEP_BACKUPS = 20;
    private static final Pattern AVATAR_ID = Pattern.compile("^(char|avatar|furni)_[A-Za-z0-9_@#+]{1,60}$");
    private static final Pattern ICON_ID = Pattern.compile("^[A-Za-z0-9_@#+-]{1,80}$");
    private static final Pattern BACKUP_ID = Pattern.compile("^\\d{13}_[a-z]+_\\d+$");

    private static volatile JSONObject catalogSource;
    private static volatile String catalogMode;
    private static volatile JSONArray catalog;

    // ───────────────────────── page and pictures ─────────────────────────

    @GetMapping(value = {"/admin/operators"}, produces = "text/html;charset=UTF-8")
    public ResponseEntity<String> page() {
        return ResponseEntity.status(HttpStatus.FOUND)
                .header("Location", "http://127.0.0.1:10030/#train")
                .build();
    }

    /** Operator picture: downloaded once, then served from disk, so the list also works offline. */
    @GetMapping("/admin/ops/avatar")
    public ResponseEntity<byte[]> avatar(@RequestParam String id) {
        if (!AVATAR_ID.matcher(id).matches()) {
            return ResponseEntity.badRequest().build();
        }
        return picture("avatar/" + id);
    }

    @GetMapping("/admin/ops/icon")
    public ResponseEntity<byte[]> icon(@RequestParam String id) {
        return ICON_ID.matcher(id).matches() ? picture("item/" + id) : ResponseEntity.badRequest().build();
    }

    private static ResponseEntity<byte[]> picture(String name) {
        try {
            byte[] png = PictureStore.get(name);
            if (png != null) {
                return ResponseEntity.ok()
                        .contentType(MediaType.IMAGE_PNG)
                        .header("Cache-Control", "public, max-age=31536000, immutable")
                        .body(png);
            }
        } catch (IOException e) {
            ArknightsApplication.LOGGER.warn("[pictures] {}: {}", name, e.toString());
        }
        return ResponseEntity.notFound().build();
    }

    /** Fetches every picture the pages can show once, so nobody waits for them later. */
    @EventListener(ApplicationReadyEvent.class)
    public void savePictures() {
        Thread t = new Thread(() -> {
            try {
                for (int i = 0; i < 120 && ArknightsApplication.lastReloadTs == 0; i++) {
                    Thread.sleep(1000);
                }
                Set<String> names = new LinkedHashSet<>();
                for (String id : ArknightsApplication.characterJson.keySet()) {
                    if (obtainable(id) != null) {
                        names.add("avatar/" + id);
                    }
                }
                names.addAll(ItemAdminController.pictures());
                names.addAll(CollectionAdminController.pictures());
                PictureStore.fetchAll(names);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException | RuntimeException e) {
                ArknightsApplication.LOGGER.warn("[pictures] not saved in advance: {}", e.toString());
            }
        }, "pictures-start");
        t.setDaemon(true);
        t.start();
    }

    // ───────────────────────── reading ─────────────────────────

    @GetMapping(value = "/admin/ops/data", produces = "application/json;charset=UTF-8")
    public JSONObject data(@RequestHeader(value = "GMKey", required = false) String key,
                           @RequestParam(required = false) Long uid) {
        JSONObject refused = refuse(key);
        if (refused != null) {
            return refused;
        }
        JSONArray accounts = new JSONArray();
        Long newest = null;
        long newestTs = -1;
        for (Map<String, Object> r : ArknightsApplication.jdbcTemplate.queryForList(
                "SELECT uid, phone, JSON_UNQUOTE(JSON_EXTRACT(user,'$.status.nickName')) nick,"
                        + " JSON_EXTRACT(user,'$.status.level') lv, JSON_EXTRACT(user,'$.status.lastOnlineTs') ts"
                        + " FROM account ORDER BY uid LIMIT 200")) {
            JSONObject a = new JSONObject(true);
            a.put("uid", r.get("uid"));
            a.put("phone", r.get("phone"));
            Object nick = r.get("nick");
            a.put("nick", nick == null || "null".equals(nick) ? "" : nick);
            a.put("level", number(r.get("lv")));
            accounts.add(a);
            long ts = number(r.get("ts"));
            if (ts > newestTs) {
                newestTs = ts;
                newest = ((Number) r.get("uid")).longValue();
            }
        }
        JSONObject out = new JSONObject(true);
        out.put("code", 200);
        out.put("accounts", accounts);
        out.put("operators", catalog());
        Long use = uid != null ? uid : newest;
        out.put("uid", use);
        JSONObject user = use == null ? null : loadUser(use);
        JSONObject chars = charsOf(user);
        out.put("ready", chars != null);
        out.put("owned", chars == null ? new JSONObject(true) : ownedRows(chars));
        out.put("backups", use == null ? new JSONArray() : listBackups(use));
        return out;
    }

    private static long number(Object o) {
        if (o == null) {
            return 0;
        }
        try {
            return (long) Double.parseDouble(o.toString());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Fixed facts per operator. Rebuilt only after the tables were reloaded. */
    private static JSONArray catalog() {
        JSONObject table = ArknightsApplication.characterJson;
        String mode = com.hypergryph.arknights.core.function.EnCatalog.cacheKey();
        if (catalog != null && catalogSource == table && mode.equals(catalogMode)) {
            return catalog;
        }
        JSONObject teams = factions();
        JSONArray list = new JSONArray();
        for (String id : table.keySet()) {
            JSONObject def = obtainable(id);
            if (def == null) {
                continue;
            }
            JSONObject o = new JSONObject(true);
            o.put("id", id);
            o.put("name", def.getString("name"));
            String enName = com.hypergryph.arknights.core.function.EnCatalog.charName(id);
            o.put("en", enName != null ? enName : def.getString("appellation"));
            o.put("stars", stars(def));
            o.put("prof", def.getString("profession"));
            o.put("sub", def.getString("subProfessionId"));
            o.put("pos", def.getString("position"));
            o.put("tags", def.getJSONArray("tagList"));
            String group = firstSet(def.getString("teamId"), def.getString("groupId"), def.getString("nationId"));
            JSONObject team = teams.getJSONObject(group);
            o.put("faction", team == null ? group : team.getString("powerCode"));
            o.put("obtain", def.getString("itemObtainApproach"));
            o.put("order", def.getIntValue("sortIndex"));
            o.put("caps", levelCaps(def));
            o.put("skills", def.getJSONArray("skills") == null ? 0 : def.getJSONArray("skills").size());
            o.put("skillMax", skillCap(def, 99));
            o.put("masteryMax", masteryCap(def, 0));
            o.put("potMax", def.getIntValue("maxPotentialLevel"));
            o.put("modules", advancedModules(id));
            JSONObject stats = finalStats(def);
            if (stats != null) {
                for (String k : new String[]{"cost", "maxHp", "atk", "def", "magicResistance"}) {
                    o.put(k, stats.get(k));
                }
            }
            list.add(o);
        }
        catalog = list;
        catalogSource = table;
        catalogMode = com.hypergryph.arknights.core.function.EnCatalog.cacheKey();
        return list;
    }

    private static JSONObject factions() {
        try {
            return JSONObject.parseObject(Files.readString(Path.of(System.getProperty("user.dir"),
                    "data", "excel", "handbook_team_table.json"), StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            return new JSONObject();
        }
    }

    private static String firstSet(String... values) {
        for (String v : values) {
            if (v != null && !v.isEmpty()) {
                return v;
            }
        }
        return "none";
    }

    private static JSONObject finalStats(JSONObject def) {
        JSONArray phases = def.getJSONArray("phases");
        JSONArray frames = phases.getJSONObject(phases.size() - 1).getJSONArray("attributesKeyFrames");
        return frames == null || frames.isEmpty() ? null : frames.getJSONObject(frames.size() - 1).getJSONObject("data");
    }

    private static JSONObject ownedRows(JSONObject chars) {
        JSONObject out = new JSONObject(true);
        for (String inst : chars.keySet()) {
            JSONObject c = chars.getJSONObject(inst);
            if (c != null && c.getString("charId") != null) {
                out.put(c.getString("charId"), ownedRow(c));
            }
        }
        return out;
    }

    private static JSONObject ownedRow(JSONObject c) {
        JSONObject r = new JSONObject(true);
        r.put("phase", c.getIntValue("evolvePhase"));
        r.put("level", c.getIntValue("level"));
        r.put("skill", c.getIntValue("mainSkillLvl"));
        r.put("pot", c.getIntValue("potentialRank"));
        r.put("trust", trustPercent(c.getIntValue("favorPoint")));
        r.put("gain", c.getLongValue("gainTime"));
        JSONArray mastery = new JSONArray();
        JSONObject active = processArray.activeCharData(c);
        JSONArray skills = active.getJSONArray("skills");
        for (int i = 0; skills != null && i < skills.size(); i++) {
            mastery.add(skills.getJSONObject(i).getIntValue("specializeLevel"));
        }
        r.put("mastery", mastery);
        JSONArray modules = new JSONArray();
        JSONObject equip = active.getJSONObject("equip");
        if (equip != null) {
            for (String id : equip.keySet()) {
                if (isAdvanced(id)) {
                    modules.add(moduleLevel(equip.getJSONObject(id)));
                }
            }
        }
        r.put("modules", modules);
        String skin = processArray.getSkin(c);
        JSONObject skinDef = skin == null || ArknightsApplication.skinTable == null ? null
                : ArknightsApplication.skinTable.getJSONObject(skin);
        r.put("avatar", skinDef == null ? c.getString("charId") : skinDef.getString("avatarId"));
        return r;
    }

    // ───────────────────────── changing ─────────────────────────

    /**
     * Body: {uid, charIds: [...] or "owned", set: {phase+level, skill, mastery: [s1,s2,s3], potential, trust, module},
     * onlyRaise, dryRun}. Anything left out of "set" stays as it is. With set.promote and no phase, operators go up
     * to the Elite level that the wanted skill level or mastery needs.
     */
    @PostMapping(value = "/admin/ops/train", produces = "application/json;charset=UTF-8")
    public JSONObject train(@RequestHeader(value = "GMKey", required = false) String key, @RequestBody JSONObject body) {
        JSONObject refused = refuse(key);
        if (refused != null) {
            return refused;
        }
        Long uid = body.getLong("uid");
        JSONObject set = body.getJSONObject("set");
        if (uid == null || set == null || set.isEmpty()) {
            return fail(400, "Nothing to change");
        }
        if (!"owned".equals(body.get("charIds")) && !(body.get("charIds") instanceof java.util.Collection)) {
            return fail(400, "Say which operators: a list of ids, or \"owned\"");
        }
        boolean dryRun = body.getBooleanValue("dryRun");
        boolean onlyRaise = !Boolean.FALSE.equals(body.getBoolean("onlyRaise"));
        synchronized (ArknightsApplication.userLock(uid)) {
            JSONObject user = loadUser(uid);
            JSONObject chars = charsOf(user);
            if (chars == null) {
                return fail(409, "This account has no save yet. Log in to the game once first.");
            }
            Set<String> wanted = idsOf(body.get("charIds"));
            String before = dryRun ? null : toJson(user);
            Report report = new Report();
            for (String inst : new ArrayList<>(chars.keySet())) {
                JSONObject c = chars.getJSONObject(inst);
                if (c != null && (wanted == null || wanted.contains(c.getString("charId")))) {
                    trainOne(user, c, set, onlyRaise, report);
                }
            }
            if (!dryRun && report.changed > 0) {
                backup(uid, before, "train", report.changed);
                userDao.setUserData(uid, user);
                ArknightsApplication.LOGGER.info("[operators] uid {} trained {} operators: {}", uid, report.changed, set);
            }
            return report.toJson(uid, dryRun);
        }
    }

    /** Body: {uid, charIds: [...], potential (0-based, capped per operator), set: optional training afterwards}. */
    @PostMapping(value = "/admin/ops/recruit", produces = "application/json;charset=UTF-8")
    public JSONObject recruit(@RequestHeader(value = "GMKey", required = false) String key, @RequestBody JSONObject body) {
        JSONObject refused = refuse(key);
        if (refused != null) {
            return refused;
        }
        Long uid = body.getLong("uid");
        Set<String> wanted = idsOf(body.get("charIds"));
        if (uid == null || wanted == null || wanted.isEmpty()) {
            return fail(400, "Pick at least one operator");
        }
        for (String id : wanted) {
            if (obtainable(id) == null) {
                return fail(400, "Not a recruitable operator: " + id);
            }
        }
        int potential = body.containsKey("potential") ? body.getIntValue("potential") : 99;
        JSONObject set = body.getJSONObject("set");
        synchronized (ArknightsApplication.userLock(uid)) {
            JSONObject user = loadUser(uid);
            JSONObject chars = charsOf(user);
            if (chars == null) {
                return fail(409, "This account has no save yet. Log in to the game once first.");
            }
            String before = toJson(user);
            Report report = new Report();
            Set<String> have = new LinkedHashSet<>();
            for (String inst : chars.keySet()) {
                have.add(chars.getJSONObject(inst).getString("charId"));
            }
            JSONObject potentialOnly = new JSONObject();
            potentialOnly.put("potential", potential);
            for (String id : wanted) {
                if (have.contains(id)) {
                    continue;       // already here: nothing to recruit, and no duplicate rewards
                }
                processArray.grantChar(user, id, 1);
                JSONObject c = findChar(chars, id);
                Report ignored = new Report();
                trainOne(user, c, potentialOnly, true, ignored);
                if (set != null && !set.isEmpty()) {
                    trainOne(user, c, set, true, ignored);
                }
                report.changed++;
                report.rows.put(id, ownedRow(c));
            }
            report.unchanged = wanted.size() - report.changed;
            if (report.changed > 0) {
                backup(uid, before, "recruit", report.changed);
                userDao.setUserData(uid, user);
                ArknightsApplication.LOGGER.info("[operators] uid {} recruited {} operators", uid, report.changed);
            }
            return report.toJson(uid, false);
        }
    }

    /**
     * Body: {uid, charIds: [...]}.
     * Completely removes selected operators from roster, squads, Base rooms, support units,
     * assistant slot (falling back to Amiya), and Operator Archive/Dex.
     * Protects Amiya (char_002_amiya) and creates a gzipped Undo backup beforehand.
     */
    @PostMapping(value = "/admin/ops/remove", produces = "application/json;charset=UTF-8")
    public JSONObject remove(@RequestHeader(value = "GMKey", required = false) String key,
                             @RequestBody JSONObject body) {
        JSONObject refused = refuse(key);
        if (refused != null) {
            return refused;
        }
        Long uid = body.getLong("uid");
        Set<String> wanted = idsOf(body.get("charIds"));
        if (uid == null || wanted == null || wanted.isEmpty()) {
            return fail(400, "Pick at least one operator to remove");
        }
        synchronized (ArknightsApplication.userLock(uid)) {
            JSONObject user = loadUser(uid);
            JSONObject chars = charsOf(user);
            if (chars == null) {
                return fail(409, "This account has no save yet. Log in to the game once first.");
            }
            String before = toJson(user);
            JSONArray removed = new JSONArray();
            JSONArray skipped = new JSONArray();

            // Map charId -> instId for owned operators
            Map<String, String> charIdToInst = new LinkedHashMap<>();
            for (String inst : new ArrayList<>(chars.keySet())) {
                JSONObject c = chars.getJSONObject(inst);
                if (c != null && c.getString("charId") != null) {
                    charIdToInst.put(c.getString("charId"), inst);
                }
            }

            // Determine which operators can be removed while keeping Amiya and >= 1 operator
            List<String> toRemoveIds = new ArrayList<>();
            for (String charId : wanted) {
                if ("char_002_amiya".equals(charId)) {
                    skipped.add(charId + " (Amiya is protected)");
                    continue;
                }
                if (!charIdToInst.containsKey(charId)) {
                    skipped.add(charId + " (not owned)");
                    continue;
                }
                toRemoveIds.add(charId);
            }

            if (toRemoveIds.isEmpty()) {
                JSONObject out = new JSONObject(true);
                out.put("code", 200);
                out.put("changed", 0);
                out.put("removed", removed);
                out.put("skipped", skipped);
                out.put("owned", ownedRows(chars));
                out.put("backups", listBackups(uid));
                out.put("live", LivePush.online(uid));
                return out;
            }
            if (chars.size() - toRemoveIds.size() < 1) {
                return fail(400, "Cannot remove every operator; at least one must remain.");
            }

            JSONObject troop = user.getJSONObject("troop");
            JSONObject charGroup = troop == null ? null : troop.getJSONObject("charGroup");
            JSONObject squads = troop == null ? null : troop.getJSONObject("squads");
            JSONObject building = user.getJSONObject("building");
            JSONObject bChars = building == null ? null : building.getJSONObject("chars");
            JSONObject roomSlots = building == null ? null : building.getJSONObject("roomSlots");
            JSONObject status = user.getJSONObject("status");
            JSONObject social = user.getJSONObject("social");
            JSONObject dexNav = user.getJSONObject("dexNav");
            JSONObject dexChars = dexNav == null ? null : dexNav.getJSONObject("character");
            JSONObject teamV2 = dexNav == null ? null : dexNav.getJSONObject("teamV2");

            Set<Integer> removedInstInts = new LinkedHashSet<>();
            Set<String> removedInstStrs = new LinkedHashSet<>();
            Set<String> removedCharIds = new LinkedHashSet<>();

            for (String charId : toRemoveIds) {
                String instStr = charIdToInst.get(charId);
                if (instStr == null) continue;
                chars.remove(instStr);
                if (charGroup != null) {
                    charGroup.remove(charId);
                }
                if (bChars != null) {
                    bChars.remove(instStr);
                }
                if (dexChars != null) {
                    dexChars.remove(charId);
                }
                removed.add(charId);
                removedCharIds.add(charId);
                removedInstStrs.add(instStr);
                try {
                    removedInstInts.add(Integer.parseInt(instStr));
                } catch (NumberFormatException ignored) {
                }
            }

            // Clean troop.squads
            if (squads != null) {
                for (String sqKey : squads.keySet()) {
                    JSONObject sq = squads.getJSONObject(sqKey);
                    JSONArray slots = sq == null ? null : sq.getJSONArray("slots");
                    if (slots == null) continue;
                    for (int i = 0; i < slots.size(); i++) {
                        JSONObject sl = slots.getJSONObject(i);
                        if (sl != null && removedInstInts.contains(sl.getIntValue("charInstId"))) {
                            slots.set(i, null);
                        }
                    }
                }
            }

            // Clean building.roomSlots[*].charInstIds and assist
            if (roomSlots != null) {
                for (String slotKey : roomSlots.keySet()) {
                    JSONObject rs = roomSlots.getJSONObject(slotKey);
                    JSONArray arr = rs == null ? null : rs.getJSONArray("charInstIds");
                    if (arr != null) {
                        for (int i = 0; i < arr.size(); i++) {
                            Integer idVal = arr.getInteger(i);
                            if (idVal != null && removedInstInts.contains(idVal)) {
                                arr.set(i, -1);
                            }
                        }
                    }
                }
            }
            if (building != null) {
                JSONArray assist = building.getJSONArray("assist");
                if (assist != null) {
                    for (int i = 0; i < assist.size(); i++) {
                        Integer idVal = assist.getInteger(i);
                        if (idVal != null && removedInstInts.contains(idVal)) {
                            assist.set(i, -1);
                        }
                    }
                }
            }

            // Clean secretary fallback to Amiya
            if (status != null && removedCharIds.contains(status.getString("secretary"))) {
                status.put("secretary", "char_002_amiya");
                status.put("secretarySkinId", "char_002_amiya#1");
            }

            // Clean social.assistCharList
            if (social != null) {
                JSONArray assistList = social.getJSONArray("assistCharList");
                if (assistList != null) {
                    for (int i = 0; i < assistList.size(); i++) {
                        JSONObject item = assistList.getJSONObject(i);
                        if (item != null && removedInstInts.contains(item.getIntValue("charInstId"))) {
                            assistList.set(i, null);
                        }
                    }
                }
            }

            // Clean dexNav.teamV2
            if (teamV2 != null) {
                for (String teamKey : teamV2.keySet()) {
                    JSONObject teamObj = teamV2.getJSONObject(teamKey);
                    if (teamObj != null) {
                        for (String instStr : removedInstStrs) {
                            teamObj.remove(instStr);
                        }
                    }
                }
            }

            backup(uid, before, "remove", removed.size());
            userDao.setUserData(uid, user);
            try {
                com.hypergryph.arknights.game.social.repairAssistColumn(user, uid);
            } catch (Exception ignored) {
            }
            ArknightsApplication.LOGGER.info("[operators] uid {} removed {} operators: {}", uid, removed.size(), removed);

            JSONObject out = new JSONObject(true);
            out.put("code", 200);
            out.put("changed", removed.size());
            out.put("removed", removed);
            out.put("skipped", skipped);
            out.put("owned", ownedRows(chars));
            out.put("backups", listBackups(uid));
            out.put("live", LivePush.online(uid));
            return out;
        }
    }

    /** Puts a whole save back. The current one is backed up first, so this can be undone as well. */
    @PostMapping(value = "/admin/ops/restore", produces = "application/json;charset=UTF-8")
    public JSONObject restore(@RequestHeader(value = "GMKey", required = false) String key,
                              @RequestBody JSONObject body) throws IOException {
        JSONObject refused = refuse(key);
        if (refused != null) {
            return refused;
        }
        Long uid = body.getLong("uid");
        String id = body.getString("id");
        if (uid == null || id == null || !BACKUP_ID.matcher(id).matches()) {
            return fail(400, "Unknown backup");
        }
        Path file = backupDir(uid).resolve(id + ".json.gz");
        if (!Files.isRegularFile(file)) {
            return fail(404, "That backup is gone");
        }
        synchronized (ArknightsApplication.userLock(uid)) {
            JSONObject old;
            try (GZIPInputStream in = new GZIPInputStream(Files.newInputStream(file))) {
                old = JSONObject.parseObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            JSONObject current = loadUser(uid);
            if (current == null || charsOf(old) == null) {
                return fail(409, "That backup can't be used");
            }
            backup(uid, toJson(current), "restore", charsOf(old).size());
            userDao.setUserData(uid, old);
            ArknightsApplication.LOGGER.info("[operators] uid {} restored backup {}", uid, id);
            JSONObject out = new JSONObject(true);
            out.put("code", 200);
            out.put("owned", ownedRows(charsOf(old)));
            out.put("backups", listBackups(uid));
            out.put("live", LivePush.online(uid));
            return out;
        }
    }

    private static final class Report {
        int changed;
        int unchanged;
        final Map<String, Integer> limits = new LinkedHashMap<>();
        final JSONObject rows = new JSONObject(true);

        void limit(String why) {
            limits.merge(why, 1, Integer::sum);
        }

        JSONObject toJson(Long uid, boolean dryRun) {
            JSONObject out = new JSONObject(true);
            out.put("code", 200);
            out.put("dryRun", dryRun);
            out.put("changed", changed);
            out.put("unchanged", unchanged);
            out.put("limits", limits);
            out.put("owned", rows);
            if (!dryRun) {
                out.put("backups", listBackups(uid));
                out.put("live", LivePush.online(uid));
            }
            return out;
        }
    }

    private static void trainOne(JSONObject user, JSONObject c, JSONObject set, boolean onlyRaise, Report report) {
        String id = c.getString("charId");
        JSONObject def = ArknightsApplication.characterJson.getJSONObject(id);
        if (def == null) {
            return;
        }
        String before = toJson(c);
        Set<String> limits = new LinkedHashSet<>();

        if (set.containsKey("level")) {
            setLevel(c, id, def, set.getIntValue("phase"), set.getIntValue("level"), onlyRaise, limits);
        } else if (set.getBooleanValue("promote")) {
            int need = phaseNeeded(def, set);
            if (need > c.getIntValue("evolvePhase")) {
                setLevel(c, id, def, need, 1, true, limits);
                limits.add("promoted" + need);
            }
        }
        if (set.containsKey("skill")) {
            int want = Math.max(1, set.getIntValue("skill"));
            int cap = skillCap(def, c.getIntValue("evolvePhase"));
            if (want > cap) {
                limits.add(skillCap(def, 99) <= 1 ? "noSkill" : "skill");
            }
            c.put("mainSkillLvl", pick(c.getIntValue("mainSkillLvl"), Math.min(want, cap), onlyRaise));
        }
        if (set.getJSONArray("mastery") != null) {
            setMastery(c, def, set.getJSONArray("mastery"), onlyRaise, limits);
        }
        if (set.containsKey("potential")) {
            int cap = def.getIntValue("maxPotentialLevel");
            int want = Math.max(0, set.getIntValue("potential"));
            if (cap == 0 && want > 0) {
                limits.add("noPotential");
            }
            c.put("potentialRank", pick(c.getIntValue("potentialRank"), Math.min(want, cap), onlyRaise));
        }
        if (set.containsKey("trust")) {
            int favor = pick(c.getIntValue("favorPoint"), trustPoints(set.getIntValue("trust")), onlyRaise);
            if (favor != c.getIntValue("favorPoint")) {
                c.put("favorPoint", favor);
                JSONObject groups = user.getJSONObject("troop").getJSONObject("charGroup");
                JSONObject group = groups == null ? null : groups.getJSONObject(id);
                if (group != null) {
                    group.put("favorPoint", favor);
                }
            }
        }
        if (set.containsKey("module")) {
            setModules(c, id, set.getIntValue("module"), onlyRaise, limits);
        }

        for (String l : limits) {
            report.limit(l);
        }
        if (toJson(c).equals(before)) {
            report.unchanged++;
        } else {
            report.changed++;
            report.rows.put(id, ownedRow(c));
        }
    }

    private static int pick(int current, int wanted, boolean onlyRaise) {
        return onlyRaise ? Math.max(current, wanted) : wanted;
    }

    /**
     * Whether freshly-acquired operators should arrive fully maxed.
     * Driven by {@code config.json operators.maxOnAcquire} (default {@code false} when absent).
     */
    public static boolean maxOnAcquireEnabled() {
        JSONObject ops = ArknightsApplication.serverConfig == null ? null
                : ArknightsApplication.serverConfig.getJSONObject("operators");
        return ops != null && ops.getBooleanValue("maxOnAcquire");
    }

    /**
     * Fully max one operator in place: E2, max level, max skill level, all masteries,
     * max potential, max trust and all modules. Reuses {@link #trainOne} so every value is
     * clamped to that operator's own legal caps (a 3-star gets no modules, no E2, etc.).
     * The operator must already be in {@code troop.chars} (and {@code troop.charGroup} for trust).
     */
    public static void maxOut(JSONObject user, JSONObject charInstance) {
        if (user == null || charInstance == null
                || ArknightsApplication.characterJson == null
                || ArknightsApplication.characterJson.getJSONObject(charInstance.getString("charId")) == null) {
            return;
        }
        JSONObject set = new JSONObject();
        set.put("phase", 2);        // clamped down for lower rarities by setLevel
        set.put("level", 999);      // clamped to the operator's real level cap
        set.put("skill", 10);       // clamped by skillCap
        JSONArray mastery = new JSONArray();
        mastery.add(3);
        mastery.add(3);
        mastery.add(3);
        set.put("mastery", mastery);
        set.put("potential", 99);   // clamped to maxPotentialLevel
        set.put("trust", 200);      // clamped to max favor
        set.put("module", 99);      // clamped per module
        trainOne(user, charInstance, set, true, new Report());
    }

    private static void setLevel(JSONObject c, String id, JSONObject def, int phase, int level,
                                 boolean onlyRaise, Set<String> limits) {
        JSONArray caps = levelCaps(def);
        int last = caps.size() - 1;
        int toPhase = Math.max(0, phase);
        int toLevel = Math.max(1, level);
        if (toPhase > last) {
            // no such promotion for this rarity: as far as the operator can go
            toPhase = last;
            toLevel = caps.getIntValue(last);
            limits.add("level");
        } else if (toLevel > caps.getIntValue(toPhase)) {
            toLevel = caps.getIntValue(toPhase);
            limits.add("level");
        }
        int fromPhase = c.getIntValue("evolvePhase");
        int fromLevel = c.getIntValue("level");
        boolean higher = toPhase > fromPhase || (toPhase == fromPhase && toLevel > fromLevel);
        if ((toPhase == fromPhase && toLevel == fromLevel) || (onlyRaise && !higher)) {
            return;
        }
        c.put("evolvePhase", toPhase);
        c.put("level", toLevel);
        c.put("exp", 0);
        // the same steps as the game's own promotion (charBuild.evolveChar)
        for (int p = fromPhase + 1; p <= toPhase; p++) {
            processArray.applyEvolveSkin(c, id, p);
            processArray.unlockSkillsForPhase(c, id, p);
        }
        if (toPhase >= 2) {
            processArray.setEquipHidden(c, false);
            processArray.ensureDefaultCurrentEquip(c, id, 2);
        }
        if (!higher) {
            lowerLeftovers(c, id, def, toPhase, toLevel);
        }
    }

    /** After a demotion nothing may stay that the lower level couldn't have. */
    private static void lowerLeftovers(JSONObject c, String id, JSONObject def, int phase, int level) {
        processArray.applyEvolveSkin(c, id, phase);
        c.put("mainSkillLvl", Math.min(c.getIntValue("mainSkillLvl"), skillCap(def, phase)));
        for (JSONArray skills : processArray.allSkillArrays(c)) {
            for (int i = 0; i < skills.size(); i++) {
                JSONObject s = skills.getJSONObject(i);
                s.put("unlock", 0);
                if (phase < 2) {
                    s.put("specializeLevel", 0);
                }
            }
        }
        processArray.unlockSkillsForPhase(c, id, phase);
        for (JSONObject node : equipNodes(c)) {
            JSONArray skills = node.getJSONArray("skills");
            int slot = node.getIntValue("defaultSkillIndex");
            if (skills != null && slot >= 0 && slot < skills.size()
                    && skills.getJSONObject(slot).getIntValue("unlock") == 0) {
                node.put("defaultSkillIndex", 0);
            }
            JSONObject equip = node.getJSONObject("equip");
            if (equip == null) {
                continue;
            }
            for (String equipId : equip.keySet()) {
                if (isAdvanced(equipId) && (phase < 2 || level < moduleDef(equipId).getIntValue("unlockLevel"))) {
                    lockModule(node, equip, equipId);
                }
            }
            if (phase < 2) {
                node.put("currentEquip", null);
            }
        }
        if (phase < 2) {
            processArray.setEquipHidden(c, true);
        }
    }

    private static void setMastery(JSONObject c, JSONObject def, JSONArray wanted, boolean onlyRaise, Set<String> limits) {
        boolean ready = c.getIntValue("evolvePhase") >= 2 && c.getIntValue("mainSkillLvl") >= 7;
        for (JSONArray skills : processArray.allSkillArrays(c)) {
            for (int i = 0; i < skills.size() && i < wanted.size(); i++) {
                if (wanted.get(i) == null) {
                    continue;
                }
                int want = Math.max(0, wanted.getIntValue(i));
                JSONObject s = skills.getJSONObject(i);
                if (s.getIntValue("state") != 0) {
                    limits.add("training");     // being trained in the base right now
                    continue;
                }
                int cap = masteryCap(def, i);
                if (want > 0 && cap == 0) {
                    limits.add("noMastery");
                } else if (want > 0 && !ready) {
                    limits.add("mastery");
                }
                int to = ready ? Math.min(want, cap) : 0;
                s.put("specializeLevel", pick(s.getIntValue("specializeLevel"), to, onlyRaise));
            }
        }
        if (def.getJSONArray("skills") == null || def.getJSONArray("skills").isEmpty()) {
            limits.add("noMastery");
        }
    }

    private static void setModules(JSONObject c, String id, int wanted, boolean onlyRaise, Set<String> limits) {
        int phase = c.getIntValue("evolvePhase");
        int level = c.getIntValue("level");
        int favor = c.getIntValue("favorPoint");
        boolean any = false;
        for (JSONObject node : equipNodes(c)) {
            JSONObject equip = node.getJSONObject("equip");
            if (equip == null) {
                continue;
            }
            String first = null;
            for (String equipId : equip.keySet()) {
                if (!isAdvanced(equipId)) {
                    continue;
                }
                any = true;
                JSONObject def = moduleDef(equipId);
                JSONObject slot = equip.getJSONObject(equipId);
                int have = moduleLevel(slot);
                int to = 0;
                if (wanted > 0) {
                    if (phase < ArknightsApplication.getCharPhase(def.getString("unlockEvolvePhase"))
                            || level < def.getIntValue("unlockLevel")) {
                        limits.add("moduleLevel");
                    } else {
                        JSONObject costs = def.getJSONObject("itemCost");
                        int cap = Math.min(wanted, costs == null ? 1 : Math.max(1, costs.size()));
                        JSONObject favors = def.getJSONObject("unlockFavors");
                        while (to < cap && (favors == null || favor >= favors.getIntValue(String.valueOf(to + 1)))) {
                            to++;
                        }
                        if (to < cap) {
                            limits.add("moduleTrust");
                        }
                    }
                }
                to = pick(have, to, onlyRaise);
                if (to > 0) {
                    slot.put("locked", 0);
                    slot.put("level", to);
                    first = first == null ? equipId : first;
                } else {
                    lockModule(node, equip, equipId);
                }
            }
            // put the first real module on if only the plain badge was equipped
            String current = node.getString("currentEquip");
            if (first != null && (current == null || !isAdvanced(current))) {
                node.put("currentEquip", first);
            }
        }
        if (!any && wanted > 0) {
            limits.add("noModule");
        }
    }

    private static void lockModule(JSONObject node, JSONObject equip, String equipId) {
        JSONObject slot = equip.getJSONObject(equipId);
        slot.put("locked", 1);
        slot.put("level", 1);
        if (equipId.equals(node.getString("currentEquip"))) {
            String base = null;
            for (String other : equip.keySet()) {
                if (!isAdvanced(other)) {
                    base = other;
                    break;
                }
            }
            node.put("currentEquip", base);
        }
    }

    /** Where modules are stored: the operator, or each form of Amiya once she has several. */
    private static List<JSONObject> equipNodes(JSONObject c) {
        List<JSONObject> nodes = new ArrayList<>();
        JSONObject forms = c.getJSONObject("tmpl");
        if (forms == null || forms.isEmpty()) {
            nodes.add(c);
        } else {
            for (String form : forms.keySet()) {
                nodes.add(forms.getJSONObject(form));
            }
        }
        return nodes;
    }

    // ───────────────────────── limits from the game tables ─────────────────────────

    private static JSONObject obtainable(String id) {
        if (id == null || !id.startsWith("char_")) {
            return null;
        }
        JSONObject def = ArknightsApplication.characterJson.getJSONObject(id);
        if (def == null || def.getBooleanValue("isNotObtainable")) {
            return null;
        }
        // EN mode: an operator the Global client does not have would break its screens
        return com.hypergryph.arknights.core.function.EnCatalog.allowChar(id) ? def : null;
    }

    private static int stars(JSONObject def) {
        String r = def.getString("rarity");
        return Integer.parseInt(r.substring(r.lastIndexOf('_') + 1));
    }

    /** Highest level per promotion, e.g. [50, 80, 90] for 6★ and [30] for 1★. */
    private static JSONArray levelCaps(JSONObject def) {
        JSONArray caps = new JSONArray();
        JSONArray phases = def.getJSONArray("phases");
        for (int i = 0; i < phases.size(); i++) {
            caps.add(phases.getJSONObject(i).getIntValue("maxLevel"));
        }
        return caps;
    }

    /** Highest skill level at a promotion: 4 at E0, 7 from E1; 1 for operators without skills. */
    private static int skillCap(JSONObject def, int phase) {
        JSONArray ups = def.getJSONArray("allSkillLvlup");
        int cap = 1;
        for (int i = 0; ups != null && i < ups.size(); i++) {
            JSONObject cond = ups.getJSONObject(i).getJSONObject("unlockCond");
            if (cond != null && ArknightsApplication.getCharPhase(cond.getString("phase")) > phase) {
                break;
            }
            cap++;
        }
        return cap;
    }

    /** Lowest promotion at which this operator can have the wanted skill level and masteries, as far as it can at all. */
    private static int phaseNeeded(JSONObject def, JSONObject set) {
        int last = levelCaps(def).size() - 1;
        JSONArray mastery = set.getJSONArray("mastery");
        for (int i = 0; mastery != null && i < mastery.size(); i++) {
            if (mastery.getIntValue(i) > 0 && masteryCap(def, i) > 0) {
                return Math.min(2, last);
            }
        }
        int skill = Math.min(set.getIntValue("skill"), skillCap(def, last));
        int phase = 0;
        while (phase < last && skillCap(def, phase) < skill) {
            phase++;
        }
        return phase;
    }

    private static int masteryCap(JSONObject def, int skill) {
        JSONArray skills = def.getJSONArray("skills");
        if (skills == null || skill >= skills.size()) {
            return 0;
        }
        JSONArray steps = skills.getJSONObject(skill).getJSONArray("levelUpCostCond");
        return steps == null ? 0 : steps.size();
    }

    private static JSONObject moduleDef(String equipId) {
        return ArknightsApplication.uniequipTable.getJSONObject(equipId);
    }

    private static boolean isAdvanced(String equipId) {
        JSONObject def = moduleDef(equipId);
        return def != null && "ADVANCED".equals(def.getString("type"));
    }

    private static int advancedModules(String charId) {
        int n = 0;
        for (String equipId : processArray.buildEquipSlots(charId).keySet()) {
            n += isAdvanced(equipId) ? 1 : 0;
        }
        return n;
    }

    private static int moduleLevel(JSONObject slot) {
        return slot == null || slot.getIntValue("locked") != 0 ? 0 : slot.getIntValue("level");
    }

    private static int trustPercent(int points) {
        int percent = 0;
        JSONArray frames = ArknightsApplication.favorTable.getJSONArray("favorFrames");
        for (int i = 0; frames != null && i < frames.size(); i++) {
            JSONObject f = frames.getJSONObject(i).getJSONObject("data");
            if (f.getIntValue("favorPoint") > points) {
                break;
            }
            percent = f.getIntValue("percent");
        }
        return percent;
    }

    private static int trustPoints(int percent) {
        JSONArray frames = ArknightsApplication.favorTable.getJSONArray("favorFrames");
        for (int i = 0; frames != null && i < frames.size(); i++) {
            JSONObject f = frames.getJSONObject(i).getJSONObject("data");
            if (f.getIntValue("percent") >= percent) {
                return f.getIntValue("favorPoint");
            }
        }
        return ArknightsApplication.favorTable.getIntValue("maxFavor");
    }

    // ───────────────────────── saves ─────────────────────────

    static JSONObject loadUser(Long uid) {
        List<Account> found = userDao.queryAccountByUid(uid);
        return found == null || found.size() != 1 ? null : JSONObject.parseObject(found.get(0).getUser());
    }

    static JSONObject charsOf(JSONObject user) {
        JSONObject troop = user == null ? null : user.getJSONObject("troop");
        return troop == null ? null : troop.getJSONObject("chars");
    }

    private static JSONObject findChar(JSONObject chars, String id) {
        for (String inst : chars.keySet()) {
            JSONObject c = chars.getJSONObject(inst);
            if (c != null && id.equals(c.getString("charId"))) {
                return c;
            }
        }
        throw new IllegalStateException("Operator was not added: " + id);
    }

    private static Set<String> idsOf(Object raw) {
        if (!(raw instanceof java.util.Collection)) {
            return null;
        }
        Set<String> ids = new LinkedHashSet<>();
        for (Object o : (java.util.Collection<?>) raw) {
            ids.add(String.valueOf(o));
        }
        return ids;
    }

    static String toJson(JSONObject o) {
        return JSON.toJSONString(o, SerializerFeature.WriteMapNullValue, SerializerFeature.DisableCircularReferenceDetect);
    }

    private static Path backupDir(Long uid) {
        return Path.of(System.getProperty("user.dir"), "backups", "operators", String.valueOf(uid));
    }

    /** Written before the change; if it can't be written, the change doesn't happen. */
    static void backup(Long uid, String json, String why, int count) {
        Path dir = backupDir(uid);
        try {
            Files.createDirectories(dir);
            Path file = dir.resolve(System.currentTimeMillis() + "_" + why + "_" + count + ".json.gz");
            try (GZIPOutputStream out = new GZIPOutputStream(Files.newOutputStream(file))) {
                out.write(json.getBytes(StandardCharsets.UTF_8));
            }
            File[] all = backupFiles(uid);
            for (int i = KEEP_BACKUPS; i < all.length; i++) {
                Files.deleteIfExists(all[i].toPath());
            }
        } catch (IOException e) {
            throw new IllegalStateException("Save backup failed, nothing was changed: " + e.getMessage(), e);
        }
    }

    private static File[] backupFiles(Long uid) {
        File[] all = backupDir(uid).toFile().listFiles((d, n) -> n.endsWith(".json.gz")
                && BACKUP_ID.matcher(n.substring(0, n.length() - 8)).matches());
        if (all == null) {
            return new File[0];
        }
        Arrays.sort(all, Comparator.comparing(File::getName).reversed());
        return all;
    }

    static JSONArray listBackups(Long uid) {
        JSONArray out = new JSONArray();
        for (File f : backupFiles(uid)) {
            String id = f.getName().substring(0, f.getName().length() - 8);
            String[] parts = id.split("_");
            JSONObject b = new JSONObject(true);
            b.put("id", id);
            b.put("time", Long.parseLong(parts[0]));
            b.put("why", parts[1]);
            b.put("count", Integer.parseInt(parts[2]));
            out.add(b);
        }
        return out;
    }

    /** The two "new operators" defaults, as the GM panel reads them. */
    @GetMapping(value = "/admin/ops/defaults", produces = "application/json;charset=UTF-8")
    public JSONObject getOperatorDefaults(@RequestHeader(value = "GMKey", required = false) String key) {
        JSONObject refused = refuse(key);
        if (refused != null) {
            return refused;
        }
        JSONObject ops = ArknightsApplication.serverConfig == null ? null
                : ArknightsApplication.serverConfig.getJSONObject("operators");
        String lan = ops == null ? null : ops.getString("defaultVoiceLan");
        JSONObject out = new JSONObject(true);
        out.put("code", 200);
        out.put("maxOnAcquire", ops != null && ops.getBooleanValue("maxOnAcquire"));
        out.put("defaultVoiceLan", (lan == null || lan.isEmpty()) ? "EN" : lan);
        return out;
    }

    /** Save the two "new operators" defaults: takes effect immediately and persists to config.json. */
    @PostMapping(value = "/admin/ops/defaults", produces = "application/json;charset=UTF-8")
    public JSONObject setOperatorDefaults(@RequestHeader(value = "GMKey", required = false) String key,
                                          @RequestParam(required = false) Boolean maxOnAcquire,
                                          @RequestParam(required = false) String defaultVoiceLan) {
        JSONObject refused = refuse(key);
        if (refused != null) {
            return refused;
        }
        if (ArknightsApplication.serverConfig == null) {
            return fail(500, "Server config not loaded");
        }
        JSONObject ops = ArknightsApplication.serverConfig.getJSONObject("operators");
        if (ops == null) {
            ops = new JSONObject(true);
            ArknightsApplication.serverConfig.put("operators", ops);
        }
        if (maxOnAcquire != null) {
            ops.put("maxOnAcquire", maxOnAcquire.booleanValue());
        }
        if (defaultVoiceLan != null && !defaultVoiceLan.isEmpty()) {
            ops.put("defaultVoiceLan", defaultVoiceLan);
        }
        com.hypergryph.arknights.core.file.IOTools.SaveJsonFile(
                System.getProperty("user.dir") + "/config.json", ArknightsApplication.serverConfig);
        JSONObject out = new JSONObject(true);
        out.put("code", 200);
        out.put("msg", "Saved");
        out.put("maxOnAcquire", ops.getBooleanValue("maxOnAcquire"));
        out.put("defaultVoiceLan", ops.getString("defaultVoiceLan"));
        return out;
    }

    /** null if the request may go on, otherwise the reply to send */
    static JSONObject refuse(String key) {
        String expect = ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey");
        if (expect == null || expect.isEmpty() || !expect.equals(key)) {
            return fail(401, "Wrong GM key");
        }
        // HTTP answers a few seconds before the game tables are loaded
        if (ArknightsApplication.characterJson == null || ArknightsApplication.characterJson.isEmpty()
                || ArknightsApplication.uniequipTable == null || ArknightsApplication.favorTable == null) {
            return fail(503, "The server is still starting. Try again in a few seconds.");
        }
        return null;
    }

    static JSONObject fail(int code, String msg) {
        JSONObject out = new JSONObject(true);
        out.put("code", code);
        out.put("msg", msg);
        return out;
    }
}
