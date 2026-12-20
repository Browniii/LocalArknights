package com.hypergryph.arknights;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * The pictures of the admin pages, kept on this PC after the first download.
 *
 * They are all in one file, cache/pictures.pack: a drive with large blocks (4 MB on exFAT) would otherwise
 * need 10 GB for 3,000 small files. The file is a row of records: name length, name, picture length, picture.
 */
final class PictureStore {

    private static final String GITHUB = "https://raw.githubusercontent.com/Yuanyan3060/ArknightsGameResource/main/";
    private static final String WIKI = "https://torappu.prts.wiki/assets/";
    private static final long RETRY_MISSING_MS = 600_000L;
    private static final int BIGGEST = 20_000_000;

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    /** name → {position, length} in the file */
    private static final Map<String, long[]> INDEX = new HashMap<>();
    /** pictures no source has, so they aren't requested again and again */
    private static final Map<String, Long> MISSING = new ConcurrentHashMap<>();
    private static RandomAccessFile pack;

    private PictureStore() {
    }

    /** @param name "item/..." for item icons, "avatar/..." for everything else; null when no source has it */
    static byte[] get(String name) throws IOException {
        byte[] saved = read(name);
        return saved != null ? saved : download(name);
    }

    /** Downloads what isn't here yet, in the background. */
    static void fetchAll(Collection<String> names) {
        ExecutorService pool = Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "pictures");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
        int waiting = 0;
        for (String name : names) {
            if (!has(name)) {
                waiting++;
                pool.execute(() -> {
                    try {
                        get(name);
                    } catch (IOException | RuntimeException e) {
                        ArknightsApplication.LOGGER.info("[pictures] {}: {}", name, e.toString());
                    }
                });
            }
        }
        pool.shutdown();
        ArknightsApplication.LOGGER.info("[pictures] {} of {} saved, downloading {}", names.size() - waiting, names.size(), waiting);
        try {
            if (waiting > 0 && pool.awaitTermination(2, TimeUnit.HOURS)) {
                ArknightsApplication.LOGGER.info("[pictures] finished, {} have no picture", MISSING.size());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static synchronized boolean has(String name) {
        try {
            open();
        } catch (IOException e) {
            return false;
        }
        return INDEX.containsKey(name);
    }

    private static synchronized byte[] read(String name) throws IOException {
        open();
        long[] at = INDEX.get(name);
        if (at == null) {
            return null;
        }
        byte[] b = new byte[(int) at[1]];
        pack.seek(at[0]);
        pack.readFully(b);
        return b;
    }

    private static synchronized void add(String name, byte[] picture) throws IOException {
        open();
        if (INDEX.containsKey(name)) {
            return;
        }
        byte[] n = name.getBytes(StandardCharsets.UTF_8);
        java.nio.ByteBuffer record = java.nio.ByteBuffer.allocate(6 + n.length + picture.length);
        record.putShort((short) n.length).put(n).putInt(picture.length).put(picture);
        long start = pack.length();
        pack.seek(start);
        pack.write(record.array());
        INDEX.put(name, new long[]{start + 6 + n.length, picture.length});
    }

    private static void open() throws IOException {
        if (pack != null) {
            return;
        }
        Path dir = Path.of(System.getProperty("user.dir"), "cache");
        Files.createDirectories(dir);
        RandomAccessFile f = new RandomAccessFile(dir.resolve("pictures.pack").toFile(), "rw");
        long good = 0;
        long size = f.length();
        while (good + 6 <= size) {
            f.seek(good);
            byte[] n = new byte[f.readUnsignedShort()];
            if (good + 6 + n.length > size) {
                break;
            }
            f.readFully(n);
            int length = f.readInt();
            long start = good + 6 + n.length;
            if (length <= 0 || length > BIGGEST || start + length > size) {
                break;
            }
            INDEX.put(new String(n, StandardCharsets.UTF_8), new long[]{start, length});
            good = start + length;
        }
        if (good < size) {
            f.setLength(good);      // the server was closed in the middle of a write: drop that last record
        }
        pack = f;
        takeOver(dir.resolve("avatars"), "avatar/");
        takeOver(dir.resolve("items"), "item/");
    }

    /** Moves the single files of the first version into the one file. */
    private static void takeOver(Path folder, String prefix) {
        if (!Files.isDirectory(folder)) {
            return;
        }
        try (DirectoryStream<Path> files = Files.newDirectoryStream(folder)) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                byte[] b = Files.readAllBytes(file);
                if (name.endsWith(".png") && isPng(b)) {
                    add(prefix + name.substring(0, name.length() - 4), b);
                }
                Files.delete(file);
            }
            Files.delete(folder);
        } catch (IOException e) {
            ArknightsApplication.LOGGER.warn("[pictures] {} stays as it is: {}", folder, e.toString());
        }
    }

    private static String[] sources(String name) {
        String id = name.substring(name.indexOf('/') + 1);
        if (name.startsWith("item/")) {
            return new String[]{GITHUB + "item/", WIKI + "item_icon/"};
        }
        return id.startsWith("avatar_") ? new String[]{WIKI + "player_avatar/"}
                : id.startsWith("furni_") ? new String[]{WIKI + "furniture/"}
                : new String[]{GITHUB + "avatar/", WIKI + "char_avatar/"};
    }

    private static byte[] download(String name) throws IOException {
        Long failed = MISSING.get(name);
        if (failed != null && System.currentTimeMillis() - failed < RETRY_MISSING_MS) {
            return null;
        }
        String file = URLEncoder.encode(name.substring(name.indexOf('/') + 1), StandardCharsets.UTF_8) + ".png";
        for (String source : sources(name)) {
            try {
                HttpResponse<byte[]> r = HTTP.send(
                        HttpRequest.newBuilder(URI.create(source + file)).timeout(Duration.ofSeconds(12)).build(),
                        HttpResponse.BodyHandlers.ofByteArray());
                if (r.statusCode() == 200 && isPng(r.body())) {
                    add(name, r.body());
                    MISSING.remove(name);
                    return r.body();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            } catch (IOException e) {
                ArknightsApplication.LOGGER.info("[pictures] source failed for {}: {}", name, e.toString());
            }
        }
        MISSING.put(name, System.currentTimeMillis());
        return null;
    }

    private static boolean isPng(byte[] b) {
        return b.length > 8 && b.length <= BIGGEST && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G';
    }
}
