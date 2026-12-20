package com.hypergryph.arknights.core.function;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.dao.userDao;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shows panel changes in the running game without a new login.
 *
 * The game asks /account/syncPushMessage for news at the time the last answer named. When a panel call (/admin/...)
 * saves an account, the changed paths are remembered here, and the next of those answers carries their values.
 * Only paths are kept: the values come from the save at that moment, so nothing outdated is ever sent.
 */
public final class LivePush {

    /** seconds until the game asks again (it was a fixed 60) */
    public static final int POLL_SECONDS = 5;

    /** uid → tree of changed paths; a null leaf means "everything from here on" */
    private static final Map<Long, JSONObject> PENDING = new ConcurrentHashMap<>();
    private static final Map<Long, Long> LAST_SEEN = new ConcurrentHashMap<>();

    private LivePush() {
    }

    /** Called by userDao right before an account is written. */
    public static void beforeSave(Long uid, String newJson) {
        RequestAttributes at = RequestContextHolder.getRequestAttributes();
        if (uid == null || !(at instanceof ServletRequestAttributes)
                || !((ServletRequestAttributes) at).getRequest().getRequestURI().startsWith("/admin/")) {
            return;
        }
        String oldJson = userDao.queryUserJsonByUid(uid);
        JSONObject old = oldJson == null ? null : JSONObject.parseObject(oldJson);
        if (old == null || old.isEmpty()) {
            return;
        }
        JSONObject changed = diff(old, JSONObject.parseObject(newJson));
        if (!changed.isEmpty()) {
            PENDING.merge(uid, changed, LivePush::join);
        }
    }

    /** Adds what is waiting for this account to an answer of the game. Call it under the account lock. */
    public static void deliver(Long uid, JSONObject user, JSONObject modified, JSONObject deleted) {
        LAST_SEEN.put(uid, System.currentTimeMillis());
        JSONObject paths = PENDING.remove(uid);
        if (paths == null) {
            return;
        }
        for (String node : paths.keySet()) {
            if (modified.containsKey(node) || !user.containsKey(node)) {
                continue;       // the answer already carries this part as a whole
            }
            Object value = user.get(node);
            Object below = paths.get(node);
            if (!(below instanceof JSONObject) || !(value instanceof JSONObject)) {
                modified.put(node, value);
                continue;
            }
            JSONObject set = new JSONObject(true);
            Object gone = collect((JSONObject) below, (JSONObject) value, set);
            if (!set.isEmpty()) {
                modified.put(node, set);
            }
            if (gone != null) {
                deleted.put(node, gone);
            }
        }
    }

    /** The game just loaded the whole save, so nothing is waiting any more. */
    public static void loadedEverything(Long uid) {
        PENDING.remove(uid);
        LAST_SEEN.put(uid, System.currentTimeMillis());
    }

    /** True while the game of this account is running and will pick changes up by itself. */
    public static boolean online(Long uid) {
        Long seen = LAST_SEEN.get(uid);
        return seen != null && System.currentTimeMillis() - seen < 75_000L;
    }

    /** Fills "set" with current values; returns what is gone in the game's format: {node: [keys]} or [keys]. */
    private static Object collect(JSONObject paths, JSONObject value, JSONObject set) {
        JSONArray gone = new JSONArray();
        JSONObject deeper = new JSONObject(true);
        for (String key : paths.keySet()) {
            Object below = paths.get(key);
            Object now = value.get(key);
            if (!value.containsKey(key)) {
                gone.add(key);
            } else if (below instanceof JSONObject && now instanceof JSONObject) {
                JSONObject part = new JSONObject(true);
                Object lost = collect((JSONObject) below, (JSONObject) now, part);
                if (!part.isEmpty()) {
                    set.put(key, part);
                }
                if (lost != null) {
                    deeper.put(key, lost);
                }
            } else {
                set.put(key, now);
            }
        }
        return !gone.isEmpty() ? gone : deeper.isEmpty() ? null : deeper;
    }

    private static JSONObject diff(JSONObject a, JSONObject b) {
        JSONObject out = new JSONObject(true);
        Set<String> keys = new LinkedHashSet<>(a.keySet());
        keys.addAll(b.keySet());
        for (String key : keys) {
            Object x = a.get(key);
            Object y = b.get(key);
            if (Objects.equals(x, y) && a.containsKey(key) == b.containsKey(key)) {
                continue;
            }
            out.put(key, x instanceof JSONObject && y instanceof JSONObject ? diff((JSONObject) x, (JSONObject) y) : null);
        }
        return out;
    }

    private static JSONObject join(JSONObject a, JSONObject b) {
        JSONObject out = new JSONObject(true);
        out.putAll(a);
        for (String key : b.keySet()) {
            Object x = a.get(key);
            Object y = b.get(key);
            out.put(key, !a.containsKey(key) ? y
                    : x instanceof JSONObject && y instanceof JSONObject ? join((JSONObject) x, (JSONObject) y) : null);
        }
        return out;
    }
}
