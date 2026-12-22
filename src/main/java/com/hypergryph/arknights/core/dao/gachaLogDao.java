package com.hypergryph.arknights.core.dao;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 寻访记录持久化（MySQL {@code gacha_log} 表）。
 *
 * <p>每次高级寻访（单抽 / 十连 / 新手 / 标准 / 中坚 / 限定 / 联动 / 特别）都会按批次写入：
 * 同一批次共享同一个毫秒时间戳 {@code gacha_ts}，通过 {@code pos} (0..N-1) 保持单次十连顺序，
 * 与官服 {@code ak-webview.hypergryph.com/api/gacha/history} 的游标翻页字段
 * {@code (gachaTs, pos)} 完全对齐。
 */
public class gachaLogDao {

    public static final String CAT_ALL = "all";
    public static final String CAT_NORM = "norm";
    public static final String CAT_CLASSIC = "classic";
    public static final String CAT_LIMITED = "limited";
    public static final String CAT_LINKAGE = "linkage";
    public static final String CAT_BOOT = "boot";

    private static volatile boolean schemaReady = false;

    public static void ensureSchema() {
        if (schemaReady) {
            return;
        }
        synchronized (gachaLogDao.class) {
            if (schemaReady) {
                return;
            }
            if (ArknightsApplication.jdbcTemplate == null) {
                return;
            }
            ArknightsApplication.jdbcTemplate.execute(
                    "CREATE TABLE IF NOT EXISTS gacha_log ("
                            + " id BIGINT NOT NULL AUTO_INCREMENT,"
                            + " uid BIGINT NOT NULL,"
                            + " pool_id VARCHAR(128) NOT NULL,"
                            + " pool_name VARCHAR(255) NOT NULL,"
                            + " category VARCHAR(64) NOT NULL,"
                            + " char_id VARCHAR(128) NOT NULL,"
                            + " char_name VARCHAR(128) NOT NULL,"
                            + " rarity INT NOT NULL,"
                            + " is_new TINYINT NOT NULL DEFAULT 0,"
                            + " gacha_ts BIGINT NOT NULL,"
                            + " pos INT NOT NULL DEFAULT 0,"
                            + " PRIMARY KEY (id),"
                            + " KEY idx_gacha_uid_cat_ts (uid, category, gacha_ts, pos),"
                            + " KEY idx_gacha_uid_ts (uid, gacha_ts, pos)"
                            + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
            schemaReady = true;
        }
    }

    /** 将卡池 ID + 规则类型归类到历史记录页签（norm/classic/limited/linkage/boot）。 */
    public static String resolveCategory(String poolId, String ruleType) {
        String id = poolId == null ? "" : poolId.trim().toUpperCase(Locale.ROOT);
        String rule = ruleType == null ? "" : ruleType.trim().toUpperCase(Locale.ROOT);
        if (id.startsWith("BOOT")) {
            return CAT_BOOT;
        }
        if (id.startsWith("CLASSIC") || id.startsWith("FESCLASSIC") || rule.contains("CLASSIC")) {
            return CAT_CLASSIC;
        }
        if (id.startsWith("LINKAGE") || rule.contains("LINKAGE")) {
            return CAT_LINKAGE;
        }
        if (id.startsWith("LIMITED") || rule.contains("LIMITED")) {
            return CAT_LIMITED;
        }
        return CAT_NORM;
    }

    /** 记录一批寻访结果（单抽 1 条，十连 10 条）。 */
    public static void recordBatch(long uid, String poolId, String poolName, String category,
                                   JSONArray gachaResults, long gachaTsMs) {
        if (ArknightsApplication.jdbcTemplate == null || gachaResults == null || gachaResults.isEmpty()) {
            return;
        }
        ensureSchema();
        String safePoolId = poolId == null ? "" : poolId;
        String safePoolName = (poolName == null || poolName.isBlank()) ? safePoolId : poolName;
        String safeCategory = (category == null || category.isBlank()) ? CAT_NORM : category;
        long ts = gachaTsMs > 0 ? gachaTsMs : System.currentTimeMillis();

        String sql = "INSERT INTO gacha_log"
                + " (uid, pool_id, pool_name, category, char_id, char_name, rarity, is_new, gacha_ts, pos)"
                + " VALUES (?,?,?,?,?,?,?,?,?,?)";

        for (int i = 0; i < gachaResults.size(); i++) {
            JSONObject item = gachaResults.getJSONObject(i);
            if (item == null) {
                continue;
            }
            String charId = item.getString("charId");
            if (charId == null || charId.isBlank()) {
                continue;
            }
            String charName = resolveCharName(charId, false);
            int rarity = item.getIntValue("rarity");
            int isNew = isTruthy(item.get("isNew")) ? 1 : 0;
            ArknightsApplication.jdbcTemplate.update(sql,
                    uid, safePoolId, safePoolName, safeCategory,
                    charId, charName, rarity, isNew, ts, i);
        }
    }

    /** 列出某个玩家拥有记录的所有分类 ID。 */
    public static Set<String> distinctCategories(long uid) {
        Set<String> out = new HashSet<>();
        if (ArknightsApplication.jdbcTemplate == null) {
            return out;
        }
        ensureSchema();
        List<String> rows = ArknightsApplication.jdbcTemplate.queryForList(
                "SELECT DISTINCT category FROM gacha_log WHERE uid = ?", String.class, uid);
        if (rows != null) {
            out.addAll(rows);
        }
        return out;
    }

    /**
     * 按游标分页查询寻访记录。
     *
     * <p>排序为 {@code gacha_ts DESC, pos ASC, id DESC}（最新批次在前，同一十连内按 0..9 顺序展示）。
     * 当 {@code cursorTs != null} 时，返回游标之后的记录：
     * {@code (gacha_ts < cursorTs) OR (gacha_ts = cursorTs AND pos > cursorPos)}。
     *
     * @return 最多 {@code pageSize + 1} 条记录（调用方据此计算 {@code hasMore}）
     */
    public static List<Map<String, Object>> queryPage(long uid, String category,
                                                      Long cursorTs, Integer cursorPos,
                                                      int pageSize) {
        if (ArknightsApplication.jdbcTemplate == null) {
            return new ArrayList<>();
        }
        ensureSchema();
        int limit = Math.max(1, Math.min(pageSize, 50)) + 1;
        boolean filterCat = category != null && !category.isBlank() && !CAT_ALL.equalsIgnoreCase(category);
        boolean hasCursor = cursorTs != null && cursorTs > 0;
        int pos = cursorPos == null ? 0 : cursorPos;

        StringBuilder sql = new StringBuilder(
                "SELECT id, pool_id, pool_name, category, char_id, char_name, rarity, is_new, gacha_ts, pos"
                        + " FROM gacha_log WHERE uid = ?");
        List<Object> params = new ArrayList<>();
        params.add(uid);

        if (filterCat) {
            sql.append(" AND category = ?");
            params.add(category);
        }
        if (hasCursor) {
            sql.append(" AND (gacha_ts < ? OR (gacha_ts = ? AND pos > ?))");
            params.add(cursorTs);
            params.add(cursorTs);
            params.add(pos);
        }
        sql.append(" ORDER BY gacha_ts DESC, pos ASC, id DESC LIMIT ?");
        params.add(limit);

        return ArknightsApplication.jdbcTemplate.queryForList(sql.toString(), params.toArray());
    }

    /** 根据 character_table.json 解析干员名称（EN 取 appellation，CN 取 name）。 */
    public static String resolveCharName(String charId, boolean isEnglish) {
        if (charId == null || charId.isBlank()) {
            return "";
        }
        JSONObject table = ArknightsApplication.characterJson;
        if (table != null) {
            JSONObject row = table.getJSONObject(charId);
            if (row != null) {
                if (isEnglish) {
                    String app = row.getString("appellation");
                    if (app != null && !app.isBlank()) {
                        return app;
                    }
                }
                String name = row.getString("name");
                if (name != null && !name.isBlank()) {
                    return name;
                }
            }
        }
        return charId;
    }

    private static boolean isTruthy(Object v) {
        if (v == null) {
            return false;
        }
        if (v instanceof Boolean) {
            return (Boolean) v;
        }
        if (v instanceof Number) {
            return ((Number) v).intValue() != 0;
        }
        String s = String.valueOf(v).trim();
        return "1".equals(s) || "true".equalsIgnoreCase(s);
    }

    static void resetSchemaReadyForTest() {
        schemaReady = false;
    }
}
