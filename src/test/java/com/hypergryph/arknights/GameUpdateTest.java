package com.hypergryph.arknights;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.region.RegionIdsBuilder;
import com.hypergryph.arknights.core.update.GameUpdate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class GameUpdateTest {
    @TempDir
    Path dir;
    private String wd;

    @BeforeEach
    void folder() {
        wd = System.getProperty("user.dir");
        ArknightsApplication.serverConfig = JSON.parseObject("{\"server\":{}}");
        System.setProperty("user.dir", dir.toString());
    }

    @AfterEach
    void back() {
        System.setProperty("user.dir", wd);
    }

    private void write(String name, String text) throws Exception {
        Path p = dir.resolve(name);
        Files.createDirectories(p.getParent());
        Files.writeString(p, text);
    }

    private String live() throws Exception {
        return Files.readString(dir.resolve("data/excel/a.json"));
    }

    private JSONObject state() throws Exception {
        return JSON.parseObject(Files.readString(dir.resolve("game_updates/state.json")));
    }

    private void stage() throws Exception {
        write("data/excel/a.json", "{\"old\":1}");
        write("game_updates/staged/data/excel/a.json", "{\"new\":1}");
        write("game_updates/staged/ready.json", "{\"cn\":\"c2\",\"en\":\"e1\"}");
    }

    @Test
    void newTablesSwitchOnAtTheNextStart() throws Exception {
        stage();
        GameUpdate.beforeStart();
        assertEquals("{\"new\":1}", live());
        assertEquals("{\"old\":1}", Files.readString(dir.resolve("game_updates/previous/excel/a.json")));
        assertNotNull(state().get("trying"));
        assertFalse(Files.exists(dir.resolve("game_updates/staged")));
    }

    @Test
    void halfLoadedTablesNeverSwitchOn() throws Exception {
        stage();
        Files.delete(dir.resolve("game_updates/staged/ready.json"));
        GameUpdate.beforeStart();
        assertEquals("{\"old\":1}", live());
    }

    @Test
    void twoFailedStartsBringTheOldTablesBack() throws Exception {
        stage();
        GameUpdate.beforeStart();
        GameUpdate.beforeStart();
        assertEquals("{\"new\":1}", live(), "one start that was closed early is not a failure yet");
        GameUpdate.beforeStart();
        assertEquals("{\"old\":1}", live());
        assertEquals("c2", state().getJSONObject("bad").get("cn"));
        assertNull(state().get("trying"));
    }

    @Test
    void turnedOffMeansNothingChanges() throws Exception {
        stage();
        ArknightsApplication.serverConfig = JSON.parseObject("{\"server\":{\"autoUpdate\":false}}");
        GameUpdate.beforeStart();
        assertEquals("{\"old\":1}", live());
    }

    private String check(String old, String now) throws Exception {
        write("o/t.json", old);
        write("n/t.json", now);
        Method m = GameUpdate.class.getDeclaredMethod("check", Path.class, Path.class);
        m.setAccessible(true);
        try {
            m.invoke(null, dir.resolve("o/t.json"), dir.resolve("n/t.json"));
            return null;
        } catch (java.lang.reflect.InvocationTargetException e) {
            return e.getCause().getMessage();
        }
    }

    @Test
    void brokenOrShrunkTablesAreRefused() throws Exception {
        String hundred = "{" + java.util.stream.IntStream.range(0, 100).mapToObj(i -> "\"k" + i + "\":1").collect(Collectors.joining(",")) + "}";
        String half = "{" + java.util.stream.IntStream.range(0, 50).mapToObj(i -> "\"k" + i + "\":1").collect(Collectors.joining(",")) + "}";
        assertNull(check(hundred, hundred));
        assertNull(check("{\"items\":" + hundred + "}", "{\"items\":" + hundred + ",\"more\":{}}"));
        assertNotNull(check(hundred, half));
        assertNotNull(check("{\"items\":" + hundred + "}", "{\"items\":" + half + "}"));
        assertNotNull(check("{\"items\":" + hundred + "}", "{\"things\":" + hundred + "}"));
        assertNotNull(check("{\"items\":1}", "{\"items\":"));
        assertNotNull(check("{\"items\":1}", "[]"));
    }

    @Test
    void fingerprintIsTheSameForBothLineEnds() throws Exception {
        Method m = GameUpdate.class.getDeclaredMethod("isFile", String.class, byte[].class);
        m.setAccessible(true);
        String sha = "ce013625030ba8dba906f756967f9e9ca394464a";       // git hash-object of "hello\n"
        assertEquals(true, m.invoke(null, sha, "hello\n".getBytes()));
        assertEquals(true, m.invoke(null, sha, "hello\r\n".getBytes()));
        assertEquals(false, m.invoke(null, sha, "hallo\n".getBytes()));
    }

    /** Needs the EN tables, which are not part of the project. */
    @Test
    void listOfCnOnlyThings() throws Exception {
        String en = System.getenv("LARK_EN_TABLES");
        org.junit.jupiter.api.Assumptions.assumeTrue(en != null);
        Path data = Path.of(wd, "LocalArknights_rootlocation", "data");
        List<String> names;
        try (var s = Files.list(data.resolve("excel"))) {
            names = s.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".json")).map(n -> n.substring(0, n.length() - 5)).sorted().collect(Collectors.toList());
        }
        JSONObject got = RegionIdsBuilder.build(names, n -> data.resolve("excel").resolve(n + ".json"), n -> Path.of(en, n + ".json"));
        JSONObject want = JSON.parseObject(Files.readString(data.resolve("excel_en/cn_only.json")));
        assertEquals(want.getJSONArray("ids").stream().sorted().collect(Collectors.toList()), got.getJSONArray("ids").stream().sorted().collect(Collectors.toList()));
        assertEquals(want.getJSONObject("seasons").toJSONString(), JSON.parseObject(got.toJSONString()).getJSONObject("seasons").toJSONString());
    }
}
