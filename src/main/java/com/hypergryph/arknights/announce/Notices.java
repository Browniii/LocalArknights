package com.hypergryph.arknights.announce;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.function.EnCatalog;
import com.hypergryph.arknights.core.function.EventState;
import com.hypergryph.arknights.core.shop.EventShop;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The server's own in-game announcements: one for the running event, one "What's new" made from
 * data/changelog.json. Same fields as the official bulletin replies.
 *
 * <p>The number ids start with 90 (what's new) or 91 (event) so the proxy can tell them from official ones.
 * The game shows a popup id once, so a new version or event pops up again and the same one does not.
 */
public final class Notices {
    private static final int MAX_REWARDS = 8;

    private Notices() {
    }

    /** Full notices, newest first. */
    public static List<JSONObject> all(boolean english) {
        List<JSONObject> out = new ArrayList<>();
        JSONObject event = EventState.running();
        if (event != null) {
            out.add(event(event, english));
        }
        JSONObject news = whatsNew(english);
        if (news != null) {
            out.add(news);
        }
        return out;
    }

    static String id(String prefix, String key) {
        return prefix + String.format("%07d", Math.floorMod(key.hashCode(), 10_000_000));
    }

    private static JSONObject notice(String cid, String title, int category, String header, String content,
                                     String image, String date, long updatedAt) {
        JSONObject n = new JSONObject(true);
        n.put("cid", cid);
        n.put("displayType", 1);
        n.put("title", title);
        n.put("category", category);
        n.put("header", header);
        n.put("content", content);
        n.put("jumpLink", "");
        n.put("bannerImageUrl", image);
        n.put("displayTime", date);
        n.put("updatedAt", updatedAt);
        return n;
    }

    // ---- what's new ----

    static JSONObject whatsNew(boolean english) {
        JSONArray log = readArray("changelog.json");
        if (log.isEmpty()) {
            return null;
        }
        String lang = english ? "en" : "cn";
        String[][] sections = {
                {"new", english ? "New" : "新内容"},
                {"fixed", english ? "Fixed" : "修复"},
                {"howto", english ? "How to" : "使用方法"}};
        StringBuilder html = new StringBuilder();
        for (Object o : log) {
            JSONObject version = (JSONObject) o;
            html.append("<p><strong>").append(esc(version.getString("version"))).append(" · ")
                    .append(esc(version.getString("date"))).append("</strong></p>");
            for (String[] section : sections) {
                JSONArray lines = version.getJSONArray(section[0]);
                if (lines == null || lines.isEmpty()) {
                    continue;
                }
                html.append("<p><strong>").append(section[1]).append("</strong></p>");
                for (Object line : lines) {
                    html.append("<p>· ").append(esc(((JSONObject) line).getString(lang))).append("</p>");
                }
            }
        }
        JSONObject latest = log.getJSONObject(0);
        String version = latest.getString("version");
        String header = (english ? "What's new in " : "本服更新内容 ") + version;
        return notice(id("90", version), english ? "What's new\\n" + version : "更新内容\\n" + version,
                2, header, html.toString(), "", latest.getString("date"),
                LocalDate.parse(latest.getString("date")).atStartOfDay().toEpochSecond(ZoneOffset.UTC));
    }

    // ---- the running event ----

    static JSONObject event(JSONObject event, boolean english) {
        String actId = event.getString("id");
        String name = english ? event.getString("nameEn") : event.getString("nameCn");
        if (name == null || name.isEmpty()) {
            name = english ? event.getString("nameCn") : event.getString("nameEn");
        }
        JSONObject dated = event.getJSONObject(english ? "en" : "cn");
        long start = dated == null ? 0 : dated.getLongValue("start");
        long end = dated == null ? 0 : dated.getLongValue("end");

        StringBuilder html = new StringBuilder();
        String day = "";
        if (start > 0 && end > 0) {
            ZoneOffset zone = ZoneOffset.ofHours(english ? -7 : 8);
            day = Instant.ofEpochSecond(start).atOffset(zone).toLocalDate().toString();
            String last = Instant.ofEpochSecond(end).atOffset(zone).toLocalDate().toString();
            html.append("<p><strong>").append(english ? "Dates" : "活动时间").append("</strong></p><p>")
                    .append(day).append(english ? " to " : " 至 ").append(last).append("</p>");
        }
        section(html, english ? "Banner: featured operators" : "寻访：概率提升干员", featured(event, english));
        section(html, english ? "Rewards" : "活动奖励", rewards(actId, english));
        List<String> packs = new ArrayList<>();
        for (Object o : EventShop.packs(english)) {
            packs.add(((JSONObject) o).getString("displayName"));
        }
        section(html, english ? "Free packs in the shop" : "商店免费组合包", packs);

        return notice(id("91", actId), name + (english ? "\\nnow open" : "\\n活动开启中"), 1, name,
                html.toString(), bannerFile(actId) == null ? "" : "/lark/banner/" + actId,
                day, start);
    }

    private static void section(StringBuilder html, String title, Iterable<String> lines) {
        StringBuilder body = new StringBuilder();
        for (String line : lines) {
            body.append("<p>· ").append(esc(line)).append("</p>");
        }
        if (body.length() > 0) {
            html.append("<p><strong>").append(title).append("</strong></p>").append(body);
        }
    }

    /** 6★ then 5★ rate-up operators of the event's banners. */
    private static Set<String> featured(JSONObject event, boolean english) {
        Set<String> names = new LinkedHashSet<>();
        JSONArray banners = event.getJSONArray("banners");
        if (banners == null) {
            return names;
        }
        for (Object pool : banners) {
            JSONObject file = readObject("gacha/" + pool + ".json");
            JSONObject detail = file.getJSONObject("detailInfo");
            JSONObject up = detail == null ? null : detail.getJSONObject("upCharInfo");
            JSONArray per = up == null ? null : up.getJSONArray("perCharList");
            if (per == null) {
                continue;
            }
            for (int rank = 5; rank >= 4; rank--) {
                for (Object o : per) {
                    JSONObject row = (JSONObject) o;
                    if (row.getIntValue("rarityRank") != rank) {
                        continue;
                    }
                    for (Object charId : row.getJSONArray("charIdList")) {
                        String name = charName((String) charId, english);
                        if (name != null) {
                            names.add((rank + 1) + "★ " + name);
                        }
                    }
                }
            }
        }
        return names;
    }

    /** The headline rewards: operators and outfits first, then whatever else the event gives. */
    private static List<String> rewards(String actId, boolean english) {
        List<JSONObject> items = new ArrayList<>();
        JSONObject shop = readObject("shop/templateShop.json").getJSONObject("shop_" + actId);
        if (shop != null && shop.getJSONObject("shopGroup") != null) {
            for (Object group : shop.getJSONObject("shopGroup").values()) {
                JSONObject goods = ((JSONObject) group).getJSONObject("shopGood");
                if (goods == null) {
                    continue;
                }
                for (Object good : goods.values()) {
                    JSONObject item = ((JSONObject) good).getJSONObject("item");
                    if (item != null) {
                        items.add(item);
                    }
                }
            }
        }
        JSONObject table = com.hypergryph.arknights.game.activity.activityTable();
        JSONArray missions = table.getJSONArray("missionData");
        if (missions != null) {
            for (Object o : missions) {
                JSONObject mission = (JSONObject) o;
                if (actId.equals(mission.getString("missionGroup")) && mission.getJSONArray("rewards") != null) {
                    for (Object r : mission.getJSONArray("rewards")) {
                        items.add((JSONObject) r);
                    }
                }
            }
        }
        JSONObject activity = table.getJSONObject("activity");
        for (String type : new String[]{"LOGIN_ONLY", "SWITCH_ONLY"}) {
            JSONObject byType = activity == null ? null : activity.getJSONObject(type);
            JSONObject cfg = byType == null ? null : byType.getJSONObject(actId);
            if (cfg == null) {
                continue;
            }
            JSONArray login = cfg.getJSONArray("itemList");
            if (login != null) {
                for (Object o : login) {
                    items.add((JSONObject) o);
                }
            }
            JSONObject gifts = cfg.getJSONObject("rewards");
            if (gifts != null) {
                for (Object list : gifts.values()) {
                    if (list instanceof JSONArray) {
                        for (Object o : (JSONArray) list) {
                            items.add((JSONObject) o);
                        }
                    }
                }
            }
        }

        Set<String> names = new LinkedHashSet<>();
        for (String want : new String[]{"CHAR", "CHAR_SKIN", "FURN", null}) {
            for (JSONObject item : items) {
                if (names.size() >= MAX_REWARDS) {
                    return new ArrayList<>(names);
                }
                String type = item.getString("type");
                if (want != null && !want.equals(type)) {
                    continue;
                }
                String name = itemName(item.getString("id"), type, english);
                if (name != null) {
                    names.add(name);
                }
            }
        }
        return new ArrayList<>(names);
    }

    private static volatile JSONObject furnitureTable;

    /** building_data.json is big, so it is read once. */
    private static JSONObject furniture() {
        JSONObject table = furnitureTable;
        if (table == null) {
            JSONObject custom = readObject("excel/building_data.json").getJSONObject("customData");
            table = custom == null ? null : custom.getJSONObject("furnitures");
            furnitureTable = table = table == null ? new JSONObject() : table;
        }
        return table;
    }

    private static String charName(String charId, boolean english) {
        if (english) {
            return EnCatalog.charName(charId);
        }
        JSONObject c = ArknightsApplication.characterJson == null ? null
                : ArknightsApplication.characterJson.getJSONObject(charId);
        return c == null ? null : c.getString("name");
    }

    /** Name of one reward, or null when this region's tables don't have it (never show raw ids). */
    private static String itemName(String id, String type, boolean english) {
        if (id == null) {
            return null;
        }
        if ("CHAR".equals(type)) {
            return charName(id, english);
        }
        if ("CHAR_SKIN".equals(type)) {
            String owner = charName(id.split("[@#]")[0], english);
            return owner == null ? null : owner + (english ? " outfit" : " 时装");
        }
        if ("FURN".equals(type)) {
            JSONObject f = english ? null : furniture().getJSONObject(id);
            // EN has no furniture table here
            return f != null ? f.getString("name") : english ? "Event furniture" : "活动家具";
        }
        if (english) {
            return EnCatalog.itemName(id);
        }
        JSONObject item = ArknightsApplication.itemTable == null ? null : ArknightsApplication.itemTable.getJSONObject(id);
        return item == null ? null : item.getString("name");
    }

    // ---- files ----

    /** The event picture the GM panel downloaded, or null. */
    static Path bannerFile(String actId) {
        if (actId == null || !actId.matches("[A-Za-z0-9_\\-]+")) {
            return null;
        }
        for (String ext : new String[]{".png", ".jpg", ".webp"}) {
            Path p = Path.of(System.getProperty("user.dir"), "cache", "event_banners", actId + ext);
            if (Files.isRegularFile(p)) {
                return p;
            }
        }
        return null;
    }

    private static String read(String name) {
        try {
            String raw = Files.readString(Path.of(System.getProperty("user.dir"), "data", name), StandardCharsets.UTF_8);
            return raw.startsWith("\uFEFF") ? raw.substring(1) : raw;
        } catch (IOException e) {
            return null;
        }
    }

    private static JSONObject readObject(String name) {
        JSONObject o = JSON.parseObject(read(name));
        return o == null ? new JSONObject() : o;
    }

    private static JSONArray readArray(String name) {
        JSONArray a = JSON.parseArray(read(name));
        return a == null ? new JSONArray() : a;
    }

    static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
