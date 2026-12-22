package com.hypergryph.arknights.auth;

import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.dao.userDao;
import com.hypergryph.arknights.core.pojo.Account;
import com.hypergryph.arknights.core.region.RegionContext;
import org.springframework.util.DigestUtils;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * How players sign in.
 *
 * <p>One account can have two names: an e-mail for the EN game and an 11-digit number for the CN game. Both lead to
 * the same save and share one 6-digit PIN and one lock after wrong tries. The first PIN a new name signs in with
 * becomes the PIN of its new account.
 *
 * <p>Two keys, on purpose: the <b>token</b> belongs to a name and stays the same, so the game can sign in by itself
 * next time. The <b>secret</b> belongs to one running game: every sign-in makes a new one, which signs the other game
 * out ("newest login wins") and keeps its late saves out.
 */
public final class AccountLogin {
    private static final String PIN = "pbkdf2$";
    private static final String OLD_PIN = "pin$";
    /** public in the source since the first version, so tokens and passwords made with it prove nothing */
    private static final String PUBLIC_KEY = "IxMMveJRWsxStJgX";
    private static final String SHARED_PASSWORD = "ArkNightsLoongling001";
    private static final int ROUNDS = 120_000;
    private static final int MAX_FAILS = 5;
    private static final long LOCK_MS = 10 * 60 * 1000L;
    private static final SecureRandom RANDOM = new SecureRandom();
    /** uid → {wrong tries, locked until} */
    private static final Map<Long, long[]> FAILS = new ConcurrentHashMap<>();
    /** uid → the login that counts now */
    private static final Map<Long, RegionContext.Session> CURRENT = new ConcurrentHashMap<>();
    private static final long PASS_MS = 24 * 60 * 60 * 1000L;
    /** pass → the weak token it stands for; see {@link #carry} */
    private static final Map<String, Pass> PASSES = new ConcurrentHashMap<>();

    private static final class Pass {
        final String token;
        final long until;

        Pass(String token, long until) {
            this.token = token;
            this.until = until;
        }
    }

    private AccountLogin() {
    }

    /** One name an account can be reached by. */
    public static final class Name {
        public final String name;
        public final String region;
        public final long uid;
        public final String token;
        /** made with the public key: only good on the host PC, until the next sign-in with a PIN */
        public final boolean weak;

        Name(String name, String region, long uid, String token, boolean weak) {
            this.name = name;
            this.region = region;
            this.uid = uid;
            this.token = token;
            this.weak = weak;
        }
    }

    public static final class Result {
        public final Name name;       // null on failure
        public final String error;    // null on success
        public final boolean created;

        Result(Name name, String error, boolean created) {
            this.name = name;
            this.error = error;
            this.created = created;
        }
    }

    // ───────────── names ─────────────

    public static String clean(String name) {
        return name == null ? "" : name.trim().toLowerCase();
    }

    /** EN for an e-mail, CN for an 11-digit number, null for anything else */
    public static String regionOf(String name) {
        if (name.length() <= 120 && name.matches("[a-z0-9._%+-]+@[a-z0-9.-]+\\.[a-z]{2,}")) {
            return RegionContext.EN;
        }
        return name.matches("\\d{11}") ? RegionContext.CN : null;
    }

    public static boolean validPin(String pin) {
        return pin != null && pin.matches("\\d{6}");
    }

    private static List<Name> names(String where, Object... args) {
        return ArknightsApplication.jdbcTemplate.query("SELECT name, region, uid, token, weak FROM account_login WHERE " + where,
                (r, i) -> new Name(r.getString(1), r.getString(2), r.getLong(3), r.getString(4), r.getBoolean(5)), args);
    }

    public static Name find(String name) {
        List<Name> l = names("name = ?", clean(name));
        return l.isEmpty() ? null : l.get(0);
    }

    public static Name byToken(String token) {
        if (token == null || token.isEmpty()) {
            return null;
        }
        List<Name> l = names("token = ?", token);
        return l.isEmpty() ? null : l.get(0);
    }

    public static List<Name> namesOf(long uid) {
        return names("uid = ? ORDER BY region DESC, name", uid);
    }

    private static Name add(String name, String region, long uid, String token, boolean weak) {
        ArknightsApplication.jdbcTemplate.update(
                "INSERT INTO account_login (name, region, uid, token, weak, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                name, region, uid, token, weak, System.currentTimeMillis() / 1000);
        return new Name(name, region, uid, token, weak);
    }

    /** Creates the tables, and gives every account from before a name. Runs at every start. */
    public static void prepare() {
        ArknightsApplication.jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS account_login ("
                + " name VARCHAR(160) NOT NULL, region VARCHAR(4) NOT NULL, uid BIGINT NOT NULL,"
                + " token VARCHAR(255) NOT NULL, weak TINYINT NOT NULL DEFAULT 0, created_at BIGINT NOT NULL,"
                + " PRIMARY KEY (name), UNIQUE KEY uk_login_token (token), KEY idx_login_uid (uid)"
                + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin");
        ArknightsApplication.jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS account_session ("
                + " uid BIGINT NOT NULL, region VARCHAR(4) NOT NULL, started_at BIGINT NOT NULL, PRIMARY KEY (uid)"
                + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin");
        // orders belong to the account, not to one running game
        ArknightsApplication.jdbcTemplate.update("UPDATE orders o JOIN account a ON a.secret = o.secret COLLATE utf8mb4_bin SET o.secret = CONCAT('uid:', a.uid)");
        List<Map<String, Object>> old = ArknightsApplication.jdbcTemplate.queryForList(
                "SELECT a.uid, a.phone, a.secret, COALESCE(LENGTH(a.user), 0) size FROM account a LEFT JOIN account_login l ON l.uid = a.uid"
                        + " LEFT JOIN account_login n ON n.name = LOWER(a.phone)"
                        + " WHERE l.uid IS NULL AND n.name IS NULL AND a.phone IS NOT NULL");
        old.sort(java.util.Comparator.comparingLong(r -> -((Number) r.get("size")).longValue()));
        for (Map<String, Object> row : old) {
            long uid = ((Number) row.get("uid")).longValue();
            String phone = (String) row.get("phone");
            String token = (String) row.get("secret");
            boolean weak = token == null || token.isEmpty() || token.equals(guessable(phone)) || token.equals(guessable(clean(phone)));
            if (find(phone) != null) {
                ArknightsApplication.LOGGER.warn("[login] uid={} has no name now: another account with more progress uses the same one", uid);
                continue;                       // two old accounts with the same name: the one with the bigger save keeps it
            }
            add(clean(phone), phone.contains("@") ? RegionContext.EN : RegionContext.CN, uid,
                    token == null || token.isEmpty() ? random() : token, weak);
            if (weak) {
                ArknightsApplication.jdbcTemplate.update("UPDATE account SET secret = ? WHERE uid = ?", random(), uid);
            }
            ArknightsApplication.LOGGER.info("[login] uid={} moved to the new sign-in{}", uid, weak ? " (needs a PIN away from the host PC)" : "");
        }
    }

    // ───────────── PINs and old passwords ─────────────

    public static String random() {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        return hex(b);
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private static String guessable(String name) {
        return DigestUtils.md5DigestAsHex((name + PUBLIC_KEY).getBytes(StandardCharsets.UTF_8));
    }

    static String hash(String pin) {
        return hash(pin, random());
    }

    private static String hash(String pin, String salt) {
        try {
            PBEKeySpec spec = new PBEKeySpec(pin.toCharArray(), salt.getBytes(StandardCharsets.UTF_8), ROUNDS, 256);
            return PIN + salt + "$" + hex(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean same(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    /** true, false, or null when this account has nothing that proves who somebody is */
    static Boolean matches(Account account, String typed) {
        String stored = account.getPassword() == null ? "" : account.getPassword();
        String name = clean(account.getPhone());        // the name the account was made with
        typed = typed == null ? "" : typed.trim();
        if (stored.startsWith(PIN)) {
            return same(stored, hash(typed, stored.substring(PIN.length(), stored.lastIndexOf('$'))));
        }
        if (stored.startsWith(OLD_PIN)) {
            try {
                byte[] d = MessageDigest.getInstance("SHA-256")
                        .digest(("localark-pin:" + name + ":" + typed).getBytes(StandardCharsets.UTF_8));
                return same(stored, OLD_PIN + hex(d));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
        if (stored.isEmpty() || stored.startsWith("mail$") || name.contains("@") || stored.equals(guessable(SHARED_PASSWORD))) {
            return null;
        }
        return same(stored, guessable(typed));
    }

    public static void setPin(long uid, String pin) {
        if (!validPin(pin)) {
            throw new IllegalArgumentException("the PIN has 6 digits");
        }
        ArknightsApplication.jdbcTemplate.update("UPDATE account SET password = ? WHERE uid = ?", hash(pin), uid);
        ArknightsApplication.jdbcTemplate.query("SELECT name FROM account_login WHERE uid = ? AND weak = 1", (r, i) -> r.getString(1), uid)
                .forEach(n -> ArknightsApplication.jdbcTemplate.update(
                        "UPDATE account_login SET token = ?, weak = 0 WHERE name = ?", random(), n));
        FAILS.remove(uid);
    }

    public static boolean hasPin(long uid) {
        List<String> l = ArknightsApplication.jdbcTemplate.queryForList("SELECT password FROM account WHERE uid = ?", String.class, uid);
        return !l.isEmpty() && l.get(0) != null && (l.get(0).startsWith(PIN) || l.get(0).startsWith(OLD_PIN));
    }

    // ───────────── signing in ─────────────

    public static boolean registrationOpen() {
        try {
            JSONObject s = ArknightsApplication.serverConfig.getJSONObject("server");
            return !s.containsKey("allowRegister") || s.getBooleanValue("allowRegister");
        } catch (Exception e) {
            return true;
        }
    }

    /**
     * @param pin       what the player typed as password or code; null when a mail server has already checked the code
     * @param onHostPc  the game runs on the host PC: the host may give an old account without a PIN its first one
     * @param mayCreate a new name may make a new account
     */
    public static Result signIn(String rawName, String pin, boolean onHostPc, boolean mayCreate) {
        String name = clean(rawName);
        String typed = pin == null ? null : pin.trim();
        synchronized (AccountLogin.class) {
            Name known = find(name);
            if (known == null) {
                String region = regionOf(name);
                if (region == null) {
                    return fail("use an e-mail, or a number with 11 digits / 请输入邮箱或11位数字");
                }
                if (!mayCreate) {
                    return fail("no account with this name yet: sign in from the game first");
                }
                if (!onHostPc) {
                    // friends make their account on the invite page (/join/<code>), never by trying names in the game
                    return fail("no account with this name: open your invite link to make one / 没有这个账号，请打开邀请链接注册");
                }
                if (!registrationOpen()) {
                    return fail("this server is not taking new accounts / 本服务器暂不接受新账号");
                }
                if (typed != null && !validPin(typed)) {
                    return fail("choose a PIN with 6 digits / 请设置6位数字PIN");
                }
                return new Result(create(name, region, typed), null, true);
            }
            long now = System.currentTimeMillis();
            long[] f = FAILS.get(known.uid);
            if (f != null && f[1] > now) {
                return fail("too many wrong PINs, try again in 10 minutes / 错误次数过多，请10分钟后再试");
            }
            if (typed == null) {
                return new Result(strong(known), null, false);
            }
            Account a = userDao.queryAccountByUid(known.uid).get(0);
            Boolean ok = matches(a, typed);
            boolean oldPassword = !hasPin(known.uid);
            if (ok == null || (!ok && oldPassword && onHostPc && validPin(typed) && known.weak)) {
                // an account from before PINs
                if (!onHostPc) {
                    return fail("this account has no PIN yet: ask the host to set one / 此账号还没有PIN，请联系服主设置");
                }
                if (!validPin(typed)) {
                    return fail("choose a PIN with 6 digits / 请设置6位数字PIN");
                }
                setPin(known.uid, typed);
                ArknightsApplication.LOGGER.info("[login] uid={} got its PIN on the host PC", known.uid);
                return new Result(find(name), null, false);
            }
            if (!ok) {
                long[] cur = FAILS.computeIfAbsent(known.uid, k -> new long[2]);
                if (++cur[0] >= MAX_FAILS) {
                    cur[0] = 0;
                    cur[1] = now + LOCK_MS;
                }
                ArknightsApplication.LOGGER.warn("[login] wrong PIN for uid={}", known.uid);
                return fail("wrong PIN / PIN错误");
            }
            FAILS.remove(known.uid);
            if (validPin(typed) && !String.valueOf(a.getPassword()).startsWith(PIN)) {
                setPin(known.uid, typed);
                return new Result(find(name), null, false);
            }
            return new Result(strong(known), null, false);
        }
    }

    /** A name that proved itself gets a token nobody can work out. */
    private static Name strong(Name n) {
        if (!n.weak) {
            return n;
        }
        String token = random();
        ArknightsApplication.jdbcTemplate.update("UPDATE account_login SET token = ?, weak = 0 WHERE name = ?", token, n.name);
        return new Name(n.name, n.region, n.uid, token, false);
    }

    private static Result fail(String error) {
        return new Result(null, error, false);
    }

    /** A new account. {@code pin} is null only when a mail server checks the player instead. */
    public static Name create(String name, String region, String pin) {
        String secret = random();
        userDao.RegisterAccount(name, pin == null ? "mail$" : hash(pin), secret);
        long uid = ArknightsApplication.jdbcTemplate.queryForObject("SELECT uid FROM account WHERE secret = ?", Long.class, secret);
        ArknightsApplication.LOGGER.info("[login] new {} account uid={}", region, uid);
        return add(name, region, uid, random(), false);
    }

    /** True when this PIN (or old password) belongs to the account the name leads to; counts as a try. */
    public static Result prove(String name, String pin) {
        return signIn(name, pin == null ? "" : pin, false, false);
    }

    // ───────────── one account, two names ─────────────

    /** Lets an account also be reached by a second name. Null when done, otherwise why not. */
    public static String link(long uid, String rawName) {
        String name = clean(rawName);
        String region = regionOf(name);
        if (region == null) {
            return "use an e-mail, or a number with 11 digits";
        }
        synchronized (AccountLogin.class) {
            Name taken = find(name);
            if (taken != null) {
                return taken.uid == uid ? null : "taken";
            }
            for (Name n : namesOf(uid)) {
                if (n.region.equals(region)) {
                    return "this account already has " + (RegionContext.EN.equals(region) ? "an e-mail" : "a number");
                }
            }
            add(name, region, uid, random(), false);
            return null;
        }
    }

    public static String unlink(long uid, String rawName) {
        synchronized (AccountLogin.class) {
            Name n = find(rawName);
            if (n == null || n.uid != uid) {
                return "this name does not belong to the account";
            }
            if (namesOf(uid).size() < 2) {
                return "an account needs at least one name";
            }
            ArknightsApplication.jdbcTemplate.update("DELETE FROM account_login WHERE name = ?", n.name);
            return null;
        }
    }

    // ───────────── the running game ─────────────

    /** The account behind the token the game signs in with, or null. A weak old token only counts on the host PC. */
    public static Name enter(String token, HttpServletRequest request) {
        Pass pass = token == null ? null : PASSES.get(token);
        if (pass != null) {
            // gone as soon as the name gets a PIN: the weak token it stands for is replaced then
            return pass.until < System.currentTimeMillis() ? null : byToken(pass.token);
        }
        Name n = byToken(token);
        return n == null || (n.weak && !onHostPc(request)) ? null : n;
    }

    /**
     * What the game carries to the next steps of its sign-in. The CN game on the host PC takes only the first step
     * through the local proxy; the rest goes to the server's public address, where a weak token counts for nothing.
     * So the first step, proven to be on the host PC by {@link #enter}, gives it a random pass for one day instead.
     */
    public static String carry(Name n) {
        if (!n.weak) {
            return n.token;
        }
        long now = System.currentTimeMillis();
        PASSES.values().removeIf(p -> p.until < now);
        String pass = random();
        PASSES.put(pass, new Pass(n.token, now + PASS_MS));
        return pass;
    }

    /** Starts a new login: from now on only its secret is good. */
    public static String start(Name n) {
        synchronized (ArknightsApplication.userLock(n.uid)) {
            String secret = random();
            ArknightsApplication.jdbcTemplate.update("UPDATE account SET secret = ? WHERE uid = ?", secret, n.uid);
            ArknightsApplication.jdbcTemplate.update("REPLACE INTO account_session (uid, region, started_at) VALUES (?, ?, ?)",
                    n.uid, n.region, System.currentTimeMillis() / 1000);
            CURRENT.put(n.uid, new RegionContext.Session(n.uid, secret, n.region));
            return secret;
        }
    }

    /** The login a secret belongs to, or null when a newer one has replaced it. */
    public static RegionContext.Session session(String secret) {
        for (RegionContext.Session s : CURRENT.values()) {
            if (s.secret.equals(secret)) {
                return s;
            }
        }
        List<RegionContext.Session> l = ArknightsApplication.jdbcTemplate.query(
                "SELECT a.uid, a.secret, s.region FROM account a LEFT JOIN account_session s ON s.uid = a.uid WHERE a.secret = ?",
                (r, i) -> new RegionContext.Session(r.getLong(1), r.getString(2), r.getString(3)), secret);
        if (l.size() != 1) {
            return null;
        }
        CURRENT.put(l.get(0).uid, l.get(0));
        return l.get(0);
    }

    /** false when a newer login has replaced this one */
    public static boolean stillCurrent(RegionContext.Session s) {
        RegionContext.Session now = CURRENT.get(s.uid);
        return now == null || now.secret.equals(s.secret);
    }

    /** Signs the account out everywhere. */
    public static void signOut(long uid) {
        synchronized (ArknightsApplication.userLock(uid)) {
            String secret = random();
            ArknightsApplication.jdbcTemplate.update("UPDATE account SET secret = ? WHERE uid = ?", secret, uid);
            CURRENT.put(uid, new RegionContext.Session(uid, secret, null));
        }
    }

    // ───────────── where the game runs ─────────────

    /**
     * True when the game itself runs on the host PC. Friends reach the server through programs on this PC as well, so
     * the address proves nothing. The local proxy puts a word on such requests that it made up at its start.
     */
    public static boolean onHostPc(HttpServletRequest request) {
        if (request == null || request.getHeader("Cf-Connecting-Ip") != null || request.getHeader("Cf-Ray") != null
                || request.getHeader("Cdn-Loop") != null) {
            return false;
        }
        String ip = request.getRemoteAddr();
        String mark = request.getHeader("X-Lark-Here");
        if (mark == null || mark.length() < 16 || !("127.0.0.1".equals(ip) || "::1".equals(ip) || "0:0:0:0:0:0:0:1".equals(ip))) {
            return false;
        }
        try {
            Path file = Path.of(System.getProperty("server.hereFile",
                    Path.of(System.getProperty("user.dir"), "..", "runtime", "here_mark.txt").toString()));
            return same(Files.readString(file).trim(), mark);
        } catch (Exception e) {
            return false;
        }
    }
}
