package com.hypergryph.arknights;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.announce.Notices;
import com.hypergryph.arknights.core.file.IOTools;
import com.hypergryph.arknights.core.function.EventState;
import com.hypergryph.arknights.core.shop.EventShop;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Every catalog event, on CN and EN: what the server switches on for it. */
class EventSwitchTest {
    private static String userDir;
    private static File data;
    private static JSONObject gpFile;

    @BeforeAll
    static void load() {
        userDir = System.getProperty("user.dir");
        Path root = Path.of(userDir, "LocalArknights_rootlocation").toAbsolutePath();
        System.setProperty("user.dir", root.toString());
        data = root.resolve("data").toFile();
        ArknightsApplication.characterJson = read("excel/character_table.json");
        ArknightsApplication.itemTable = read("excel/item_table.json").getJSONObject("items");
        gpFile = read("shop/GPGoodList.json");
    }

    @AfterAll
    static void restore() {
        System.setProperty("user.dir", userDir);
    }

    private static JSONObject read(String name) {
        return IOTools.ReadJsonFile(new File(data, name).getPath());
    }

    private static void switchOn(JSONObject event, String region) {
        JSONObject dated = event.getJSONObject(region);
        JSONObject timer = new JSONObject(true);
        timer.put("set_server_time", dated.getString("ts"));
        timer.put("stop_at", dated.get("stop_at"));
        timer.put("event_id", event.getString("id"));
        timer.put("region", region);
        JSONObject config = new JSONObject(true);
        config.put("timer", timer);
        ArknightsApplication.serverConfig = config;
        ArknightsApplication.noteEventStart(config, System.currentTimeMillis() / 1000L);
    }

    private static boolean poolOpen(String pool) throws Exception {
        Method m = Class.forName("com.hypergryph.arknights.game.gacha").getDeclaredMethod("isPoolOpen", String.class);
        m.setAccessible(true);
        return (boolean) m.invoke(null, pool);
    }

    @SuppressWarnings("unchecked")
    private static List<JSONObject> openTabs(long now) throws Exception {
        Method m = EventShop.class.getDeclaredMethod("openTabs", long.class);
        m.setAccessible(true);
        return (List<JSONObject>) m.invoke(null, now);
    }

    @Test
    void everyEventOnBothRegions() throws Exception {
        List<String> wrong = new ArrayList<>();
        JSONArray catalog = EventState.catalog();
        assertTrue(catalog.size() > 100);
        for (Object o : catalog) {
            JSONObject event = (JSONObject) o;
            for (String region : new String[]{"cn", "en"}) {
                String what = event.getString("id") + " " + region + ": ";
                JSONObject v = event.getJSONObject(region);
                String status = v.getString("status");
                if (!Set.of("Full", "Archive", "Story only", "Needs files").contains(status)) {
                    wrong.add(what + "status " + status);
                }
                if ("Needs files".equals(status) && v.getJSONArray("missing").isEmpty()) {
                    wrong.add(what + "nothing named as missing");
                }
                long ts = v.getLongValue("ts");
                long end = v.getLongValue("end");
                Long stop = v.getLong("stop_at");
                if (ts < v.getLongValue("start") || (stop != null && (ts > stop || stop > end + 7 * 86400L))) {
                    wrong.add(what + "date " + ts + " not inside the event");
                }

                switchOn(event, region);
                assertSame(event, EventState.running(), what);
                JSONObject timer = ArknightsApplication.serverConfig.getJSONObject("timer");
                long at = timer.getJSONObject("started") == null ? 0 : timer.getJSONObject("started").getLongValue("at");
                long later = ArknightsApplication.clockAt(timer, at + 60);
                if (later != (stop == null ? ts + 60 : Math.min(ts + 60, stop))) {
                    wrong.add(what + "clock does not run");
                }
                if (stop != null && ArknightsApplication.clockAt(timer, at + 3650L * 86400) != stop) {
                    wrong.add(what + "clock passes the end");
                }

                for (Object pool : event.getJSONArray("banners")) {
                    if (!new File(data, "gacha/" + pool + ".json").isFile() || !poolOpen((String) pool)) {
                        wrong.add(what + "banner " + pool);
                    }
                }
                assertFalse(poolOpen("LIMITED_NO_SUCH_POOL"));
                assertTrue(poolOpen("BOOT_0_1_1"));

                boolean english = "en".equals(region);
                JSONObject gp = JSON.parseObject(gpFile.toJSONString());
                EventShop.present(gp, english);
                for (JSONObject pack : EventShop.packs(english)) {
                    if (pack.getString("displayName") == null || pack.getJSONArray("items").isEmpty()) {
                        wrong.add(what + "empty pack " + pack.getString("goodId"));
                    }
                }
                String shop = gp.toJSONString();
                for (JSONObject tab : openTabs(ArknightsApplication.getTimestamp())) {
                    if ("TIMELY".equals(tab.getString("tabType")) && !shop.contains("\"" + tab.getString("tabId") + "\"")) {
                        wrong.add(what + "empty shop tab " + tab.getString("tabId"));
                    }
                }

                List<JSONObject> notices = Notices.all(english);
                String name = event.getString(english ? "nameEn" : "nameCn");
                if (notices.size() != 2 || (name != null && !name.equals(notices.get(0).getString("header")))) {
                    wrong.add(what + "announcement");
                } else if (notices.get(0).getString("content").contains(english ? "活动时间" : "<strong>Dates")) {
                    wrong.add(what + "announcement language");
                }
            }
        }
        assertEquals(List.of(), wrong);
    }

    @Test
    void liveTimeHasOnlyWhatsNewAndTheBeginnerBanner() throws Exception {
        ArknightsApplication.serverConfig = JSON.parseObject("{\"timer\":{\"set_server_time\":\"-1\"}}");
        assertNull(EventState.running());
        assertTrue(EventShop.packs(false).isEmpty());
        assertFalse(poolOpen("LIMITED_1_0_1"));
        for (boolean english : new boolean[]{false, true}) {
            List<JSONObject> notices = Notices.all(english);
            assertEquals(1, notices.size());
            assertTrue(notices.get(0).getString("cid").matches("90\\d{7}"));
            assertTrue(notices.get(0).getString("content").contains(english ? "How to" : "使用方法"));
        }
    }

    @Test
    void goingYearsBackKeepsTimersAndDoneMarks() {
        long now = 1_797_000_000L;
        long then = 1_589_000_000L;
        JSONObject user = JSON.parseObject("{\"status\":{\"lastApAddTime\":" + (now - 600)
                + ",\"lastRefreshTs\":" + (now - 60) + "},\"mission\":{\"lastWeeklyReset\":" + now + "},\"other\":{\"ts\":" + now + "}}");
        EventState.shiftTimers(user, now, then);
        assertEquals(then - 600, user.getJSONObject("status").getLongValue("lastApAddTime"), "AP age stays");
        assertEquals(0, (user.getJSONObject("status").getLongValue("lastRefreshTs") - (now - 60)) % 86400, "whole days");
        assertEquals(now, user.getJSONObject("other").getLongValue("ts"), "other numbers are left alone");
        EventState.shiftTimers(user, then, now);
        assertEquals(now - 600, user.getJSONObject("status").getLongValue("lastApAddTime"));
        assertEquals(now - 60, user.getJSONObject("status").getLongValue("lastRefreshTs"));
        assertEquals(now, user.getJSONObject("mission").getLongValue("lastWeeklyReset"));
    }
}
