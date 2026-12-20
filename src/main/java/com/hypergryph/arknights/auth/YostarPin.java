package com.hypergryph.arknights.auth;

import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.dao.userDao;
import com.hypergryph.arknights.core.pojo.Account;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Global (EN) accounts: e-mail + PIN.
 *
 * <p>The EN client logs in with an e-mail and a 6-digit "verification code". Without a mail server
 * that code proved nothing, and the account token was md5(e-mail + a key that is in the public
 * source), so anyone could log in as anyone. Now:
 * <ul>
 *   <li>the first code an e-mail ever logs in with becomes that account's PIN;</li>
 *   <li>after that the PIN must match (5 wrong tries lock the e-mail for 10 minutes);</li>
 *   <li>tokens (account secret) are random, and old guessable ones are replaced at the next login.</li>
 * </ul>
 * The same e-mail + PIN signs in to the player panel (/player).
 */
public final class YostarPin {
    private static final String PREFIX = "pin$";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_FAILS = 5;
    private static final long LOCK_MS = 10 * 60 * 1000L;
    private static final Map<String, long[]> FAILS = new ConcurrentHashMap<>(); // email -> {count, lockedUntil}

    private YostarPin() {
    }

    public static final class Result {
        public final Account account;   // null on failure
        public final String secret;     // the token to hand the client
        public final String error;      // null on success
        public final boolean created;

        Result(Account a, String secret, String error, boolean created) {
            this.account = a;
            this.secret = secret;
            this.error = error;
            this.created = created;
        }
    }

    public static String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase();
    }

    public static boolean validPin(String pin) {
        return pin != null && pin.trim().matches("\\d{4,8}");
    }

    static String hash(String email, String pin) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(("localark-pin:" + email + ":" + pin.trim()).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(PREFIX);
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String randomSecret() {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    /** exact (lower-case) e-mail match first; MySQL compares case-insensitively */
    static Account find(String email) {
        List<Account> list = userDao.queryAccountByPhone(email);
        if (list == null || list.isEmpty()) return null;
        for (Account a : list) {
            if (email.equals(a.getPhone())) return a;
        }
        return list.get(0);
    }

    public static boolean registrationOpen() {
        try {
            com.alibaba.fastjson.JSONObject s = ArknightsApplication.serverConfig.getJSONObject("server");
            return !s.containsKey("allowRegister") || s.getBooleanValue("allowRegister");
        } catch (Exception e) {
            return true;
        }
    }

    /**
     * @param pinRequired false when the code was already checked another way (mail server on)
     */
    public static Result signIn(String rawEmail, String pin, boolean pinRequired, boolean mayCreate) {
        String email = normalize(rawEmail);
        if (!email.matches("^[a-z0-9._%+-]+@[a-z0-9.-]+\\.[a-z]{2,}$")) {
            return new Result(null, null, "enter a valid e-mail", false);
        }
        long[] f = FAILS.get(email);
        long now = System.currentTimeMillis();
        if (f != null && f[1] > now) {
            return new Result(null, null, "too many wrong PINs, try again in 10 minutes", false);
        }
        if (pinRequired && !validPin(pin)) {
            return new Result(null, null, "the code is your PIN: 4 to 8 digits", false);
        }
        synchronized (YostarPin.class) {
            Account a = find(email);
            if (a == null) {
                if (!mayCreate) return new Result(null, null, "no account with this e-mail yet: log in from the game first", false);
                if (!registrationOpen()) return new Result(null, null, "this server is not taking new accounts", false);
                String secret = randomSecret();
                userDao.RegisterAccount(email, pinRequired ? hash(email, pin) : "mail$", secret);
                ArknightsApplication.LOGGER.info("[yostar] new account {} (PIN set on first login)", email);
                return new Result(find(email), secret, null, true);
            }
            String stored = a.getPassword() == null ? "" : a.getPassword();
            if (pinRequired && stored.startsWith(PREFIX) && !stored.equals(hash(email, pin))) {
                long[] cur = FAILS.computeIfAbsent(email, k -> new long[2]);
                cur[0]++;
                if (cur[0] >= MAX_FAILS) {
                    cur[0] = 0;
                    cur[1] = now + LOCK_MS;
                }
                ArknightsApplication.LOGGER.warn("[yostar] wrong PIN for {}", email);
                return new Result(null, null, "wrong PIN", false);
            }
            FAILS.remove(email);
            String secret = a.getSecret();
            // accounts from before PINs (or with a guessable md5 token): set the PIN now and a random token
            if (pinRequired && !stored.startsWith(PREFIX)) {
                secret = randomSecret();
                ArknightsApplication.jdbcTemplate.update(
                        "UPDATE account SET password = ?, secret = ? WHERE uid = ?", hash(email, pin), secret, a.getUid());
                ArknightsApplication.LOGGER.info("[yostar] {} claimed: PIN set, token replaced", email);
                a = find(email);
            }
            return new Result(a, secret, null, false);
        }
    }

    /** change the PIN (player panel) */
    public static void setPin(long uid, String email, String pin) {
        ArknightsApplication.jdbcTemplate.update("UPDATE account SET password = ? WHERE uid = ?", hash(normalize(email), pin), uid);
    }
}
