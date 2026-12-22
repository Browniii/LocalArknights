package com.hypergryph.arknights.auth;

import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.dao.userDao;

import javax.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Who may join this server.
 *
 * <p>There is one invite: a long random code in a link. The host can turn it off or replace it. A player the host
 * removes is signed out and blocked (the game's own "ban" column) until the host brings them back; the save stays.
 */
public final class Invites {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long SEEN_EVERY_MS = 60_000L;
    /** seen this recently = online; a running game asks the server far more often */
    public static final long ONLINE_S = 180;

    private static boolean ready;
    /** uid → when it was last written down */
    private static final Map<Long, Long> WRITTEN = new ConcurrentHashMap<>();

    private Invites() {
    }

    private static synchronized void prepare() {
        if (ready) {
            return;
        }
        ArknightsApplication.jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS invite ("
                + " id TINYINT NOT NULL, code VARCHAR(64) NOT NULL, active TINYINT NOT NULL, PRIMARY KEY (id)"
                + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin");
        ArknightsApplication.jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS player_access ("
                + " uid BIGINT NOT NULL, removed TINYINT NOT NULL DEFAULT 0, old_ban INT NOT NULL DEFAULT 0,"
                + " last_seen BIGINT NOT NULL DEFAULT 0, PRIMARY KEY (uid)"
                + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        ArknightsApplication.jdbcTemplate.update("INSERT IGNORE INTO invite (id, code, active) VALUES (1, ?, 1)", newCode());
        ready = true;
    }

    // ───────────── the code ─────────────

    public static String newCode() {
        byte[] b = new byte[24];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    public static final class Invite {
        public final String code;
        public final boolean on;

        public Invite(String code, boolean on) {
            this.code = code;
            this.on = on;
        }

        /** OK, OFF (right code, switched off) or WRONG. Never says which code would be right. */
        public Check check(String typed) {
            boolean right = typed != null && MessageDigest.isEqual(
                    code.getBytes(StandardCharsets.UTF_8), typed.getBytes(StandardCharsets.UTF_8));
            return !right ? Check.WRONG : on ? Check.OK : Check.OFF;
        }
    }

    public enum Check {OK, OFF, WRONG}

    public static Invite current() {
        prepare();
        return ArknightsApplication.jdbcTemplate.queryForObject("SELECT code, active FROM invite WHERE id = 1",
                (r, i) -> new Invite(r.getString(1), r.getBoolean(2)));
    }

    public static void turn(boolean on) {
        prepare();
        ArknightsApplication.jdbcTemplate.update("UPDATE invite SET active = ? WHERE id = 1", on);
    }

    /** The old link stops working; the new one is on. */
    public static void replace() {
        prepare();
        ArknightsApplication.jdbcTemplate.update("UPDATE invite SET code = ?, active = 1 WHERE id = 1", newCode());
    }

    // ───────────── removed players ─────────────

    public static boolean removed(long uid) {
        prepare();
        return !ArknightsApplication.jdbcTemplate.queryForList(
                "SELECT uid FROM player_access WHERE uid = ? AND removed = 1", Long.class, uid).isEmpty();
    }

    /** Signs the player out and keeps them out. Returns false when there is no such player. */
    public static boolean remove(long uid) {
        prepare();
        if (AccountLogin.namesOf(uid).isEmpty()) {
            return false;
        }
        synchronized (ArknightsApplication.userLock(uid)) {
            if (!removed(uid)) {
                List<Integer> ban = ArknightsApplication.jdbcTemplate.queryForList(
                        "SELECT COALESCE(ban, 0) FROM account WHERE uid = ?", Integer.class, uid);
                ArknightsApplication.jdbcTemplate.update("INSERT INTO player_access (uid, removed, old_ban) VALUES (?, 1, ?)"
                        + " ON DUPLICATE KEY UPDATE removed = 1, old_ban = VALUES(old_ban)", uid, ban.isEmpty() ? 0 : ban.get(0));
                userDao.setBanStatus((int) uid, 1);
            }
            AccountLogin.signOut(uid);
        }
        ArknightsApplication.LOGGER.info("[invite] uid={} was removed by the host", uid);
        return true;
    }

    /** Lets a removed player in again. Returns false when the player was not removed. */
    public static boolean bringBack(long uid) {
        prepare();
        synchronized (ArknightsApplication.userLock(uid)) {
            if (!removed(uid)) {
                return false;
            }
            Integer ban = ArknightsApplication.jdbcTemplate.queryForObject(
                    "SELECT old_ban FROM player_access WHERE uid = ?", Integer.class, uid);
            userDao.setBanStatus((int) uid, ban == null ? 0 : ban);
            ArknightsApplication.jdbcTemplate.update("UPDATE player_access SET removed = 0 WHERE uid = ?", uid);
        }
        ArknightsApplication.LOGGER.info("[invite] uid={} was brought back by the host", uid);
        return true;
    }

    // ───────────── who is here ─────────────

    /** Called for every request of a signed-in game; written down at most once a minute. */
    public static void seen(long uid) {
        long now = System.currentTimeMillis();
        Long last = WRITTEN.get(uid);
        if (last != null && now - last < SEEN_EVERY_MS) {
            return;
        }
        WRITTEN.put(uid, now);
        try {
            prepare();
            ArknightsApplication.jdbcTemplate.update("INSERT INTO player_access (uid, last_seen) VALUES (?, ?)"
                    + " ON DUPLICATE KEY UPDATE last_seen = VALUES(last_seen)", uid, now / 1000);
        } catch (Exception e) {
            ArknightsApplication.LOGGER.warn("[invite] could not note that uid={} is here: {}", uid, e.toString());
        }
    }

    /** uid → {removed (0/1), last seen (epoch seconds)} */
    public static Map<Long, long[]> access() {
        prepare();
        Map<Long, long[]> out = new HashMap<>();
        ArknightsApplication.jdbcTemplate.query("SELECT uid, removed, last_seen FROM player_access",
                (org.springframework.jdbc.core.RowCallbackHandler) r -> out.put(r.getLong(1), new long[]{r.getInt(2), r.getLong(3)}));
        return out;
    }

    // ───────────── limits ─────────────

    /** At most {@code each} hits from one address and {@code all} together, within the window. */
    public static final class Limit {
        private final int each, all;
        private final long windowMs;
        /** every hit in the window, oldest first; never longer than {@code all} */
        private final Deque<Object[]> hits = new ArrayDeque<>();
        private final Map<String, Integer> counts = new HashMap<>();

        public Limit(int each, int all, long windowMs) {
            this.each = each;
            this.all = all;
            this.windowMs = windowMs;
        }

        private void forget(long now) {
            while (!hits.isEmpty() && now - (Long) hits.peekFirst()[1] >= windowMs) {
                counts.computeIfPresent((String) hits.pollFirst()[0], (k, n) -> n > 1 ? n - 1 : null);
            }
        }

        public synchronized boolean full(String address, long now) {
            forget(now);
            return hits.size() >= all || counts.getOrDefault(address, 0) >= each;
        }

        /** Counts one hit; false (and not counted) when the limit is already reached. */
        public synchronized boolean take(String address, long now) {
            if (full(address, now)) {
                return false;
            }
            hits.addLast(new Object[]{address, now});
            counts.merge(address, 1, Integer::sum);
            return true;
        }

        /** Gives back a hit that was taken for something that then did not happen. */
        public synchronized void giveBack(String address) {
            for (java.util.Iterator<Object[]> it = hits.descendingIterator(); it.hasNext(); ) {
                if (it.next()[0].equals(address)) {
                    it.remove();
                    counts.computeIfPresent(address, (k, n) -> n > 1 ? n - 1 : null);
                    return;
                }
            }
        }
    }

    /**
     * Where a request really comes from. The tunnel reaches the server from this PC and names the visitor in
     * Cf-Connecting-Ip; anyone else is judged by their own address, whatever they claim. IPv6 users have a
     * whole block of addresses, so only its first half counts.
     */
    public static String address(HttpServletRequest request) {
        String ip = request.getRemoteAddr();
        if ("127.0.0.1".equals(ip) || "::1".equals(ip) || "0:0:0:0:0:0:0:1".equals(ip)) {
            String visitor = request.getHeader("Cf-Connecting-Ip");
            if (visitor != null && visitor.length() <= 45 && visitor.matches("[0-9a-fA-F:.]+")) {
                ip = visitor;
            }
        }
        if (ip.indexOf(':') >= 0) {
            try {
                byte[] b = InetAddress.getByName(ip).getAddress();     // a literal address: no DNS lookup
                if (b.length == 16) {
                    return String.format("%02x%02x%02x%02x%02x%02x%02x%02x/64", b[0], b[1], b[2], b[3], b[4], b[5], b[6], b[7]);
                }
            } catch (Exception ignored) {
            }
        }
        return ip;
    }
}
