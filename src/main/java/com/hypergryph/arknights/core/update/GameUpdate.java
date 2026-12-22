package com.hypergryph.arknights.core.update;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.region.RegionIdsBuilder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

/**
 * Follows new versions of the CN and EN games by itself.
 *
 * <p>Every half hour it asks the official servers for their version and the public game data repositories for their
 * tables. Changed tables are downloaded and checked in the background. They are switched on at the next start of the
 * server, because many parts keep tables in memory and must not mix old and new ones. The tables from before are kept;
 * when a start with new tables does not finish, the next one goes back to them and leaves that set alone.
 *
 * <p>Tables only add knowledge. Whether a player sees new content is decided by the game they have installed.
 */
public final class GameUpdate {
    private static final String CN_REPO = "Kengxxiao/ArknightsGameData";
    private static final String CN_PATH = "zh_CN/gamedata/excel";
    private static final String EN_REPO = "ArknightsAssets/ArknightsGamedata";
    private static final String EN_PATH = "en/gamedata/excel";
    private static final long EVERY_MS = 30 * 60 * 1000L;
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL).build();

    private static final Map<String, JSONObject> OFFICIAL = new ConcurrentHashMap<>();      // config name -> {resVersion, clientVersion}
    private static final Map<String, Integer> NEW_REQUESTS = new ConcurrentHashMap<>();
    private static final Map<String, String> NOTES = new ConcurrentHashMap<>();
    private static final Object WAKE = new Object();
    private static volatile boolean checking;
    private static volatile long lastCheck;
    private static volatile boolean asked;

    private GameUpdate() {
    }

    // ───────────── folders ─────────────

    private static Path root() {
        return Path.of(System.getProperty("user.dir"));
    }

    private static Path cnLive() {
        return root().resolve("data/excel");
    }

    private static Path enLive() {
        return root().resolve("data/excel_en");
    }

    static Path work() {
        return root().resolve("game_updates");
    }

    private static JSONObject read(Path p) {
        try {
            return JSON.parseObject(Files.readString(p));
        } catch (Exception e) {
            return new JSONObject(true);
        }
    }

    private static void write(Path p, JSONObject o) throws IOException {
        Files.createDirectories(p.getParent());
        Path t = p.resolveSibling(p.getFileName() + ".tmp");
        Files.writeString(t, o.toJSONString());
        Files.move(t, p, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static void clear(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path p : s.sorted(java.util.Comparator.reverseOrder()).collect(Collectors.toList())) {
                Files.delete(p);
            }
        }
    }

    private static List<Path> files(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return new ArrayList<>();
        }
        try (Stream<Path> s = Files.walk(dir)) {
            return s.filter(Files::isRegularFile).collect(Collectors.toList());
        }
    }

    public static boolean on() {
        JSONObject c = ArknightsApplication.serverConfig == null ? null : ArknightsApplication.serverConfig.getJSONObject("server");
        return c == null || !c.containsKey("autoUpdate") || c.getBooleanValue("autoUpdate");
    }

    // ───────────── at the start of the server ─────────────

    /** Before any table is read. Either switches waiting tables on, or goes back when the last try did not come up. */
    public static void beforeStart() {
        try {
            JSONObject state = read(work().resolve("state.json"));
            JSONObject trying = state.getJSONObject("trying");
            if (trying != null && trying.getIntValue("tries") < 2) {
                trying.put("tries", trying.getIntValue("tries") + 1);       // the window may just have been closed too early
                write(work().resolve("state.json"), state);
                return;
            }
            if (trying != null) {
                putBack();
                state.put("bad", trying);
                state.remove("trying");
                state.remove("cnVersion");
                state.remove("enVersion");
                write(work().resolve("state.json"), state);
                ArknightsApplication.LOGGER.error("[update] the server did not start with the new game data: the data from before is back");
                return;
            }
            Path staged = work().resolve("staged");
            JSONObject ready = read(staged.resolve("ready.json"));
            if (!on() || ready.isEmpty()) {
                return;
            }
            clear(work().resolve("previous"));
            Path files = staged.resolve("data");
            for (Path f : files(files)) {                       // first keep everything that will be replaced
                Path name = files.relativize(f);
                Path live = root().resolve("data").resolve(name);
                Path old = work().resolve("previous").resolve(name);
                Files.createDirectories(old.getParent());
                if (Files.exists(live)) {
                    Files.copy(live, old);
                }
            }
            ready.put("tries", 1);
            state.put("trying", ready);
            write(work().resolve("state.json"), state);
            for (Path f : files(files)) {
                Files.move(f, root().resolve("data").resolve(files.relativize(f)), StandardCopyOption.REPLACE_EXISTING);
            }
            clear(staged);
            ArknightsApplication.LOGGER.info("[update] new game data switched on: {}", ready.toJSONString());
        } catch (Exception e) {
            ArknightsApplication.LOGGER.error("[update] could not switch new game data on", e);
        }
    }

    private static void putBack() throws IOException {
        Path prev = work().resolve("previous");
        for (Path f : files(prev)) {
            Files.copy(f, root().resolve("data").resolve(prev.relativize(f)), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** The server is up. From here on the new tables count as good, and the background check begins. */
    public static void started() {
        try {
            Path file = work().resolve("state.json");
            JSONObject state = read(file);
            JSONObject trying = state.getJSONObject("trying");
            if (trying != null) {
                trying.remove("tries");
                state.putAll(trying);
                state.remove("trying");
                state.put("switchedOn", System.currentTimeMillis() / 1000);
                write(file, state);
            }
        } catch (Exception e) {
            ArknightsApplication.LOGGER.warn("[update] {}", e.toString());
        }
        Thread t = new Thread(GameUpdate::loop, "game-update");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static void loop() {
        long wait = 15_000;
        while (true) {
            try {
                synchronized (WAKE) {
                    if (!asked) {
                        WAKE.wait(wait);
                    }
                    asked = false;
                }
                wait = EVERY_MS;
                if (on()) {
                    check();
                }
            } catch (InterruptedException e) {
                return;
            } catch (Throwable e) {
                ArknightsApplication.LOGGER.warn("[update] check failed: {}", e.toString());
            }
        }
    }

    public static void checkNow() {
        synchronized (WAKE) {
            asked = true;
            WAKE.notifyAll();
        }
    }

    // ───────────── the check ─────────────

    private static void check() {
        checking = true;
        try {
            for (String[] v : new String[][]{{"Windows", "https://ak-conf.hypergryph.com/config/prod/official/Windows/version"},
                    {"Android", "https://ak-conf.hypergryph.com/config/prod/official/Android/version"},
                    {"ios", "https://ak-conf.hypergryph.com/config/prod/official/IOS/version"},
                    {"global_Windows", "https://ark-us-static-online.yo-star.com/assetbundle/official/Windows/version"},
                    {"global_Android", "https://ark-us-static-online.yo-star.com/assetbundle/official/Android/version"},
                    {"global_IOS", "https://ark-us-static-online.yo-star.com/assetbundle/official/IOS/version"}}) {
                try {
                    JSONObject o = JSON.parseObject(new String(get(v[1]), StandardCharsets.UTF_8));
                    if (o.getString("resVersion").matches("[\\w-]{8,60}") && o.getString("clientVersion").matches("[\\d.]{3,20}")) {
                        OFFICIAL.put(v[0], o);
                    }
                } catch (Exception e) {
                    ArknightsApplication.LOGGER.info("[update] no answer about {}: {}", v[0], e.toString());
                }
            }
            putVersions(ArknightsApplication.serverConfig);
            tables();
            lastCheck = System.currentTimeMillis();
        } finally {
            checking = false;
        }
    }

    /** Games ask this server for the newest version, so it answers with the official one. */
    public static void putVersions(JSONObject config) {
        JSONObject v = config == null || !on() ? null : config.getJSONObject("version");
        if (v != null) {
            v.putAll(OFFICIAL);
        }
    }

    private static void tables() {
        Path staged = work().resolve("staged");
        JSONObject state = read(work().resolve("state.json"));
        JSONObject ready = read(staged.resolve("ready.json"));
        try {
            JSONObject cnTree = tree(CN_REPO, CN_PATH);
            JSONObject enTree = tree(EN_REPO, EN_PATH);
            JSONObject want = new JSONObject(true);
            want.put("cn", cnTree.getString("sha"));
            want.put("en", enTree.getString("sha"));
            JSONObject bad = state.getJSONObject("bad");
            if (bad != null && want.get("cn").equals(bad.get("cn")) && want.get("en").equals(bad.get("en"))) {
                NOTES.put("cn", "The newest game data did not work here, so the one from before stays.");
                return;
            }
            want.put("cnVersion", cnTree.getString("version"));
            want.put("enVersion", enTree.getString("version"));
            if (same(want, ready)) {
                return;
            }
            if (ready.isEmpty() && same(want, state)) {
                NOTES.clear();
                state.putAll(want);                             // a version without new tables
                write(work().resolve("state.json"), state);
                return;
            }
            clear(staged);
            Path data = staged.resolve("data");
            Path enAll = work().resolve("en");
            List<String> cnNames = new ArrayList<>();
            for (Path p : files(cnLive())) {
                if (p.getParent().equals(cnLive())) {
                    cnNames.add(p.getFileName().toString());
                }
            }
            int changed = fetch(cnTree, CN_REPO, CN_PATH, cnNames, cnLive(), data.resolve("excel"));
            fetch(enTree, EN_REPO, EN_PATH, RegionIdsBuilder.EN_TABLES.stream().map(n -> n + ".json").collect(Collectors.toList()), enAll, enAll);
            for (String n : RegionIdsBuilder.EN_KEPT) {
                Path f = enAll.resolve(n + ".json");
                check(enLive().resolve(n + ".json"), f);
                Path to = data.resolve("excel_en").resolve(n + ".json");
                Files.createDirectories(to.getParent());
                Files.copy(f, to, StandardCopyOption.REPLACE_EXISTING);
            }
            JSONObject only = RegionIdsBuilder.build(
                    cnNames.stream().filter(n -> n.endsWith(".json")).map(n -> n.substring(0, n.length() - 5)).collect(Collectors.toList()),
                    n -> {
                        Path p = data.resolve("excel").resolve(n + ".json");
                        return Files.exists(p) ? p : cnLive().resolve(n + ".json");
                    }, n -> enAll.resolve(n + ".json"));
            write(data.resolve("excel_en/cn_only.json"), only);
            boolean nothingNew = changed == 0 && only.equals(read(enLive().resolve("cn_only.json")));
            for (String n : RegionIdsBuilder.EN_KEPT) {
                Path mine = enLive().resolve(n + ".json");
                nothingNew &= Files.exists(mine) && isFile(blob(Files.readAllBytes(enAll.resolve(n + ".json"))), Files.readAllBytes(mine));
            }
            NOTES.clear();
            if (nothingNew) {
                clear(staged);
                state.putAll(want);
                write(work().resolve("state.json"), state);
                return;
            }
            write(staged.resolve("ready.json"), want);
            ArknightsApplication.LOGGER.info("[update] {} new CN tables are ready and switch on at the next start", changed);
        } catch (Exception e) {
            NOTES.put("cn", "Could not get the newest game data. It tries again by itself. (" + e.getMessage() + ")");
            ArknightsApplication.LOGGER.warn("[update] tables not updated: {}", e.toString());
            try {
                clear(staged);
            } catch (IOException ignored) {
            }
        }
    }

    private static boolean same(JSONObject a, JSONObject b) {
        return a.get("cn").equals(b.get("cn")) && a.get("en").equals(b.get("en"));
    }

    private static JSONObject tree(String repo, String path) throws IOException {
        JSONObject t = JSON.parseObject(new String(get("https://api.github.com/repos/" + repo + "/git/trees/master:" + path), StandardCharsets.UTF_8));
        if (t.getString("sha") == null || t.getJSONArray("tree") == null) {
            throw new IOException("the list of tables is not there");
        }
        if (CN_REPO.equals(repo)) {
            // the newest commit, also when it left the tables as they were: "[CN UPDATE] Client:2.8.01 Data:26-12-16-16-43-14-34448931"
            JSONArray c = JSON.parseArray(new String(get("https://api.github.com/repos/" + repo + "/commits?per_page=1"), StandardCharsets.UTF_8));
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("Data:([\\w-]+)").matcher(c.getJSONObject(0).getJSONObject("commit").getString("message"));
            t.put("version", m.find() ? m.group(1) : "");
        } else {
            JSONObject l = JSON.parseObject(new String(get("https://raw.githubusercontent.com/" + repo + "/master/en/hot_update_list.json"), StandardCharsets.UTF_8));
            t.put("version", l.getString("versionId"));
        }
        return t;
    }

    /** Downloads what differs from {@code have} into {@code to}, and refuses anything that looks broken. */
    private static int fetch(JSONObject tree, String repo, String path, List<String> names, Path have, Path to) throws IOException {
        Map<String, String> shas = new TreeMap<>();
        for (Object o : tree.getJSONArray("tree")) {
            shas.put(((JSONObject) o).getString("path"), ((JSONObject) o).getString("sha"));
        }
        int changed = 0;
        for (String name : names) {
            String want = shas.get(name);
            Path mine = have.resolve(name);
            if (want == null) {
                if (!Files.exists(mine)) {
                    throw new IOException(name + " is missing");
                }
                continue;                                       // no longer published: the one we have stays
            }
            if (Files.exists(mine) && isFile(want, Files.readAllBytes(mine))) {
                continue;
            }
            byte[] b = get("https://raw.githubusercontent.com/" + repo + "/master/" + path + "/" + name);
            if (!isFile(want, b)) {
                throw new IOException(name + " arrived damaged");
            }
            Files.createDirectories(to);
            Path temp = to.resolve(name + ".tmp");
            Files.write(temp, b);
            check(mine, temp);
            Files.move(temp, to.resolve(name), StandardCopyOption.REPLACE_EXISTING);
            changed++;
        }
        return changed;
    }

    /** A new table must still have every part of the old one, and must not have shrunk. */
    static void check(Path old, Path now) throws IOException {
        if (!old.getFileName().toString().endsWith(".json") || !Files.exists(old)) {
            return;
        }
        Object a = JSON.parse(Files.readString(old));
        Object b;
        try {
            b = JSON.parse(Files.readString(now));
        } catch (RuntimeException e) {
            throw new IOException(old.getFileName() + " can't be read");
        }
        String wrong = shrunk(a, b, "", 0);
        if (wrong != null) {
            throw new IOException(old.getFileName() + wrong);
        }
    }

    private static String shrunk(Object a, Object b, String at, int depth) {
        if (!(a instanceof JSONObject) || ((JSONObject) a).isEmpty()) {
            return null;
        }
        if (!(b instanceof JSONObject)) {
            return " has a new format" + at;
        }
        JSONObject x = (JSONObject) a;
        JSONObject y = (JSONObject) b;
        if (x.size() >= 40) {                                   // a list of things: a few may go, not many
            return y.size() >= x.size() * 0.9 ? null : " lost many entries" + at;
        }
        if (depth > 0) {
            return null;
        }
        for (String k : x.keySet()) {
            if (!y.containsKey(k)) {
                return " lost the part " + k;
            }
            String w = shrunk(x.get(k), y.get(k), " in " + k, depth + 1);
            if (w != null) {
                return w;
            }
        }
        return null;
    }

    /** Is this the published file? Git may have changed the line ends of our copy, which does not count. */
    static boolean isFile(String sha, byte[] raw) {
        if (sha.equals(blob(raw))) {
            return true;
        }
        ByteArrayOutputStream lf = new ByteArrayOutputStream(raw.length);
        ByteArrayOutputStream crlf = new ByteArrayOutputStream(raw.length + raw.length / 20);
        for (int i = 0; i < raw.length; i++) {
            if (raw[i] == '\r' && i + 1 < raw.length && raw[i + 1] == '\n') {
                continue;
            }
            lf.write(raw[i]);
            if (raw[i] == '\n') {
                crlf.write('\r');
            }
            crlf.write(raw[i]);
        }
        return sha.equals(blob(lf.toByteArray())) || sha.equals(blob(crlf.toByteArray()));
    }

    /** Git's fingerprint of a file. */
    private static String blob(byte[] raw) {
        try {
            MessageDigest d = MessageDigest.getInstance("SHA-1");
            d.update(("blob " + raw.length + "\0").getBytes(StandardCharsets.US_ASCII));
            StringBuilder sb = new StringBuilder();
            for (byte b : d.digest(raw)) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] get(String url) throws IOException {
        IOException last = null;
        for (int i = 0; i < 3; i++) {
            try {
                HttpResponse<InputStream> r = HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(3))
                        .header("User-Agent", "Mozilla/5.0").header("Accept-Encoding", "gzip").build(), HttpResponse.BodyHandlers.ofInputStream());
                try (InputStream in = "gzip".equals(r.headers().firstValue("Content-Encoding").orElse("")) ? new GZIPInputStream(r.body()) : r.body()) {
                    if (r.statusCode() != 200) {
                        throw new IOException("answer " + r.statusCode() + " from " + URI.create(url).getHost());
                    }
                    return in.readAllBytes();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("stopped");
            } catch (IOException e) {
                last = e;
            }
        }
        throw last;
    }

    // ───────────── what the games tell ─────────────

    /** A game signed in with this version. A new one is a reason to look right away. */
    public static void seen(boolean en, int platform, String client, String res) {
        JSONObject o = OFFICIAL.get((en ? "global_" : "") + (platform == 2 ? "Windows" : platform == 1 ? "Android" : en ? "IOS" : "ios"));
        if (on() && o != null && res != null && !res.isEmpty() && res.compareTo(o.getString("resVersion")) > 0) {
            checkNow();
        }
    }

    /** The game asked for something this server has no answer for yet. */
    public static void noAnswer(String uri) {
        String key = uri.length() > 120 ? uri.substring(0, 120) : uri;
        if (NEW_REQUESTS.size() < 300 || NEW_REQUESTS.containsKey(key)) {
            NEW_REQUESTS.merge(key, 1, Integer::sum);
        }
    }

    // ───────────── for the GM panel ─────────────

    public static JSONObject status() {
        JSONObject state = read(work().resolve("state.json"));
        JSONObject ready = read(work().resolve("staged/ready.json"));
        JSONObject out = new JSONObject(true);
        out.put("on", on());
        out.put("checking", checking);
        out.put("lastCheck", lastCheck / 1000);
        out.put("canGoBack", Files.isDirectory(work().resolve("previous")));
        for (String r : new String[]{"cn", "en"}) {
            JSONObject o = OFFICIAL.get("cn".equals(r) ? "Android" : "global_Android");
            String have = state.getString(r + "Version");
            JSONObject s = new JSONObject(true);
            s.put("game", o == null ? null : o.getString("clientVersion") + " (" + o.getString("resVersion") + ")");
            s.put("server", have);
            String note = NOTES.get(r);
            if (!on()) {
                s.put("state", "off");
                s.put("note", "Automatic updates are turned off.");
            } else if (note != null) {
                s.put("state", "problem");
                s.put("note", note);
            } else if (!ready.isEmpty() && !String.valueOf(ready.get(r)).equals(String.valueOf(state.get(r)))) {
                s.put("state", "ready");
                s.put("note", "New game data is ready. It switches on the next time the server starts.");
            } else if (o == null || have == null) {
                s.put("state", "checking");
                s.put("note", "Checking for new versions.");
            } else if (have.equals(o.getString("resVersion"))) {
                s.put("state", "ok");
                s.put("note", "Up to date.");
            } else {
                s.put("state", "waiting");
                s.put("note", "The game has a small new update. Its data is not published yet. You can keep playing.");
            }
            out.put(r, s);
        }
        JSONArray list = new JSONArray();
        new TreeMap<>(NEW_REQUESTS).forEach((k, v) -> list.add(new JSONObject(true).fluentPut("request", k).fluentPut("times", v)));
        out.put("newRequests", list);
        return out;
    }

    /** Puts the tables from before the last update back, for the next start. */
    public static void goBack() throws IOException {
        if (!Files.isDirectory(work().resolve("previous"))) {
            throw new IllegalArgumentException("there is no older game data to go back to");
        }
        JSONObject state = read(work().resolve("state.json"));
        JSONObject bad = new JSONObject(true);
        bad.put("cn", state.get("cn"));
        bad.put("en", state.get("en"));
        bad.put("tries", 9);
        state.put("trying", bad);                               // beforeStart() then restores and leaves this set alone
        write(work().resolve("state.json"), state);
    }
}
