package com.hypergryph.arknights.core.function;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.dao.userDao;
import com.hypergryph.arknights.core.pojo.Account;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * One request that changes a player's save: locks the account, reads the save again inside the lock, runs the
 * change, saves, and answers with exactly what changed. A refused change saves nothing.
 */
public final class SaveCall {

    /** Refuses the request; the message goes back to the game as {"result":1,"error":...}. */
    public static final class Refused extends RuntimeException {
        public Refused(String message) {
            super(message, null, false, false);
        }
    }

    @FunctionalInterface
    public interface Change {
        void run(Player p);
    }

    public static final class Player {
        public final long uid;
        public final JSONObject user;
        public final JSONObject body;
        public final JSONObject reply;

        Player(long uid, JSONObject user, JSONObject body, JSONObject reply) {
            this.uid = uid;
            this.user = user;
            this.body = body;
            this.reply = reply;
        }

        /** A text value the request must have. */
        public String need(String key) {
            String v = body.getString(key);
            if (v == null || v.isEmpty()) {
                throw new Refused("missing " + key);
            }
            return v;
        }

        /** Adds the items to the save, returns them the way the game shows them. */
        public JSONArray give(JSONArray items) {
            JSONArray got = ArknightsApplication.grantRewardList(user, uid, items);
            com.hypergryph.arknights.core.work.processArray.updateCharNumMedals(user);
            return got;
        }
    }

    /** Tests set this to run without a database: secret -> save. */
    public static volatile Function<String, JSONObject> testSaves = null;

    private SaveCall() {
    }

    public static void refuseIf(boolean wrong, String message) {
        if (wrong) {
            throw new Refused(message);
        }
    }

    /** Checks only that the player is known; for requests that change nothing. */
    public static JSONObject read(String secret, JSONObject body, Change change) {
        return run(secret, body, change, false);
    }

    public static JSONObject run(String secret, JSONObject body, Change change) {
        return run(secret, body, change, true);
    }

    private static JSONObject run(String secret, JSONObject body, Change change, boolean save) {
        if (testSaves != null) {
            JSONObject stored = testSaves.apply(secret);
            if (stored == null) {
                return error(2, "account not found");
            }
            JSONObject user = JSONObject.parseObject(stored.toJSONString());
            JSONObject reply = apply(1L, stored, user, body, change);
            if (save && reply.getIntValue("result") == 0) {
                stored.clear();
                stored.putAll(user);
            }
            return reply;
        }
        List<Account> found = secret == null ? List.of() : userDao.queryAccountBySecret(secret);
        if (found.size() != 1) {
            return error(2, "account not found");
        }
        synchronized (ArknightsApplication.userLock(found.get(0).getUid())) {
            found = userDao.queryAccountBySecret(secret);
            if (found.size() != 1) {
                return error(2, "account not found");
            }
            Account account = found.get(0);
            if (account.getBan() == 1L) {
                return error(1, "account is banned");
            }
            JSONObject before = JSONObject.parseObject(account.getUser());
            JSONObject user = JSONObject.parseObject(account.getUser());
            JSONObject reply = apply(account.getUid(), before, user, body, change);
            if (save && reply.getIntValue("result") == 0 && reply.getJSONObject("playerDataDelta") != null
                    && !before.equals(user)) {
                userDao.setUserData(account.getUid(), user);
            }
            return reply;
        }
    }

    private static JSONObject apply(long uid, JSONObject before, JSONObject user, JSONObject body, Change change) {
        JSONObject reply = new JSONObject(true);
        reply.put("result", 0);
        JSONArray push = null;
        try {
            change.run(new Player(uid, user, body == null ? new JSONObject() : body, reply));
        } catch (Refused e) {
            return error(1, e.getMessage());
        } catch (NumberFormatException | ClassCastException | com.alibaba.fastjson.JSONException
                 | com.alibaba.fastjson2.JSONException e) {
            // a value of the wrong kind in the request
            ArknightsApplication.LOGGER.warn("[request refused] {}", e.toString());
            return error(1, "bad request");
        }
        if (!before.equals(user)) {
            push = MedalHelper.syncAndPutDelta(user, new JSONObject(true), null);
        }
        JSONObject modified = new JSONObject(true);
        JSONObject deleted = new JSONObject(true);
        diff(before, user, modified, deleted);
        JSONObject delta = new JSONObject(true);
        delta.put("modified", modified);
        delta.put("deleted", deleted);
        reply.put("playerDataDelta", delta);
        if (push != null && !push.isEmpty()) {
            JSONArray own = reply.getJSONArray("pushMessage");
            if (own != null) {
                own.addAll(push);
            } else {
                reply.put("pushMessage", push);
            }
        }
        return reply;
    }

    /** True when the request lacks one of these values. */
    public static boolean lacks(JSONObject body, String... keys) {
        for (String key : keys) {
            if (body == null || body.get(key) == null) {
                return true;
            }
        }
        return false;
    }

    public static JSONObject error(int code, String message) {
        JSONObject out = new JSONObject(true);
        out.put("result", code);
        out.put("error", message);
        return out;
    }

    /** What is different between two saves: new values in modified, names of removed keys in deleted. */
    static void diff(JSONObject before, JSONObject after, JSONObject modified, JSONObject deleted) {
        for (String key : after.keySet()) {
            Object now = after.get(key);
            Object old = before.get(key);
            if (Objects.equals(old, now) && before.containsKey(key)) {
                continue;
            }
            if (old instanceof JSONObject && now instanceof JSONObject) {
                JSONObject m = new JSONObject(true);
                JSONObject d = new JSONObject(true);
                diff((JSONObject) old, (JSONObject) now, m, d);
                if (!m.isEmpty()) {
                    modified.put(key, m);
                }
                if (!d.isEmpty()) {
                    deleted.put(key, d);
                } else {
                    JSONArray gone = goneKeys((JSONObject) old, (JSONObject) now);
                    if (!gone.isEmpty()) {
                        deleted.put(key, gone);
                    }
                }
            } else {
                modified.put(key, now);
            }
        }
    }

    private static JSONArray goneKeys(JSONObject old, JSONObject now) {
        JSONArray gone = new JSONArray();
        for (String key : old.keySet()) {
            if (!now.containsKey(key)) {
                gone.add(key);
            }
        }
        return gone;
    }
}
