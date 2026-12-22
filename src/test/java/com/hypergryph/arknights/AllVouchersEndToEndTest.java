package com.hypergryph.arknights;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.voucher.VoucherTable;
import com.hypergryph.arknights.core.work.processArray;
import com.hypergryph.arknights.game.depot;
import com.hypergryph.arknights.game.useItem;
import com.hypergryph.arknights.game.users;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * End-to-end verification that EVERY voucher sold in RepGoodList.json (and all RandomSkinbox_*)
 * can be granted via handleUserDataChange AND redeemed/used without error or crash.
 */
class AllVouchersEndToEndTest {

    private static Path root;
    private static String origUserDir;

    @BeforeAll
    static void init() throws Exception {
        origUserDir = System.getProperty("user.dir");
        root = Path.of("LocalArknights_rootlocation").toAbsolutePath();
        System.setProperty("user.dir", root.toString());
        ArknightsApplication.itemTableFull = JSON.parseObject(
                Files.readString(root.resolve("data/excel/item_table.json"), StandardCharsets.UTF_8));
        ArknightsApplication.itemTable = ArknightsApplication.itemTableFull.getJSONObject("items");
        JSONObject sk = JSON.parseObject(
                Files.readString(root.resolve("data/excel/skin_table.json"), StandardCharsets.UTF_8));
        ArknightsApplication.skinTable = sk.getJSONObject("charSkins");
        ArknightsApplication.GPGoodList = JSON.parseObject(
                Files.readString(root.resolve("data/shop/GPGoodList.json"), StandardCharsets.UTF_8));
        ArknightsApplication.serverConfig = JSON.parseObject(
                Files.readString(root.resolve("config.json"), StandardCharsets.UTF_8));
        ArknightsApplication.characterJson = JSON.parseObject(
                Files.readString(root.resolve("data/excel/character_table.json"), StandardCharsets.UTF_8));
        JSONObject checkIn = JSON.parseObject(
                Files.readString(root.resolve("data/excel/checkin_table.json"), StandardCharsets.UTF_8));
        ArknightsApplication.monthlyPass = checkIn.getJSONObject("monthlySubItem");
        VoucherTable.load();
    }

    @AfterAll
    static void tearDown() {
        if (origUserDir != null) {
            System.setProperty("user.dir", origUserDir);
        }
    }

    private static JSONObject freshUser() {
        JSONObject u = new JSONObject(true);
        JSONObject status = new JSONObject(true);
        status.put("nickName", "Doctor");
        status.put("gold", 50000);
        status.put("diamondShard", 1000);
        status.put("lggShard", 100);
        status.put("ap", 50);
        status.put("maxAp", 135);
        status.put("lastApAddTime", ArknightsApplication.getTimestamp());
        status.put("monthlySubscriptionStartTime", 0);
        status.put("monthlySubscriptionEndTime", 0);
        u.put("status", status);
        u.put("inventory", new JSONObject(true));
        u.put("consumable", new JSONObject(true));
        JSONObject skin = new JSONObject(true);
        skin.put("characterSkins", new JSONObject(true));
        skin.put("skinTs", new JSONObject(true));
        u.put("skin", skin);
        JSONObject building = new JSONObject(true);
        building.put("furniture", new JSONObject(true));
        building.put("chars", new JSONObject(true));
        u.put("building", building);
        JSONObject gallery = new JSONObject(true);
        gallery.put("stickerMap", new JSONObject(true));
        gallery.put("leafMap", new JSONObject(true));
        u.put("gallery", gallery);
        u.put("avatar", new JSONObject(true));
        u.getJSONObject("avatar").put("avatar_icon", new JSONObject(true));
        u.put("activity", new JSONObject(true));
        return u;
    }

    @Test
    void everyVoucherInRepGoodListWorksEndToEnd() throws Exception {
        JSONObject rep = JSON.parseObject(
                Files.readString(root.resolve("data/shop/RepGoodList.json"), StandardCharsets.UTF_8));
        JSONArray goodList = rep.getJSONArray("goodList");
        assertNotNull(goodList);
        assertFalse(goodList.isEmpty());

        int tested = 0;
        for (int i = 0; i < goodList.size(); i++) {
            JSONObject g = goodList.getJSONObject(i);
            JSONObject item = g.getJSONObject("item");
            String id = item.getString("id");
            String type = item.getString("type");
            if ("LGG_SHD".equals(type)) {
                continue;
            }
            JSONObject user = freshUser();
            JSONObject grant = new JSONObject(true);
            grant.put("id", id);
            grant.put("type", type);
            grant.put("count", 1);
            processArray.handleUserDataChange(grant, user, 1L, -1, null);

            switch (type) {
                case "MCARD_VOUCHER" -> {
                    assertTrue(user.getJSONObject("status").getLongValue("monthlySubscriptionEndTime") > 0,
                            "mcardVoucher must activate monthlySubscriptionEndTime");
                }
                case "RENAMING_CARD" -> {
                    assertTrue(user.getJSONObject("consumable").containsKey(id), "renamingCard must land in consumable");
                    JSONObject res = users.applyRenameCard(user, id, null, "NewDoc");
                    assertEquals(0, res.getIntValue("result"), "applyRenameCard failed: " + res);
                    assertEquals("NewDoc", user.getJSONObject("status").getString("nickName"));
                }
                case "VOUCHER_SKIN", "VOUCHER_SKIN_V2" -> {
                    JSONArray allowed = VoucherTable.itemList(id);
                    assertNotNull(allowed, "Missing itemList for " + id);
                    assertFalse(allowed.isEmpty(), "Empty itemList for " + id);
                    String targetSkin = allowed.getJSONObject(0).getString("id");
                    JSONObject res = depot.applyUseVoucherSkin(user, id, "", targetSkin);
                    assertNull(res.getString("error"), "applyUseVoucherSkin failed for " + id + ": " + res.getString("error"));
                    assertEquals(1, user.getJSONObject("skin").getJSONObject("characterSkins").getIntValue(targetSkin));
                }
                case "MATERIAL_ISSUE_VOUCHER" -> {
                    JSONArray allowed = VoucherTable.itemList(id);
                    assertNotNull(allowed, "Missing itemList for " + id);
                    assertFalse(allowed.isEmpty(), "Empty itemList for " + id);
                    JSONArray choices = new JSONArray();
                    JSONObject ch = new JSONObject();
                    ch.put("id", allowed.getJSONObject(0).getString("id"));
                    ch.put("count", 1);
                    choices.add(ch);
                    JSONObject res = depot.applyUseVoucher(user, id, "", 1, choices, false);
                    assertNull(res.getString("error"), "applyUseVoucher failed for " + id + ": " + res.getString("error"));
                }
                case "VOUCHER_MGACHA" -> {
                    JSONArray pool = VoucherTable.pool(id);
                    assertNotNull(pool, "Missing pool for " + id);
                    assertFalse(pool.isEmpty(), "Empty pool for " + id);
                    JSONObject res = depot.applyUseVoucher(user, id, "", 1, null, true);
                    assertNull(res.getString("error"), "applyUseVoucher(random) failed for " + id + ": " + res.getString("error"));
                    assertFalse(res.getJSONArray("itemGet").isEmpty(), "Empty itemGet for " + id);
                }
                case "ITEM_PACK" -> {
                    JSONObject res = useItem.applyUseItem(user, id, "", 1);
                    assertNull(res.getString("error"), "applyUseItem(ITEM_PACK) failed for " + id + ": " + res.getString("error"));
                    assertFalse(res.getJSONArray("items").isEmpty(), "Empty items for ITEM_PACK " + id);
                }
                case "VOUCHER_ELITE_II_4", "VOUCHER_ELITE_II_5", "VOUCHER_ELITE_II_6",
                     "VOUCHER_LEVELMAX_4", "VOUCHER_LEVELMAX_5", "VOUCHER_LEVELMAX_6",
                     "VOUCHER_SKILL_SPECIALLEVELMAX_4", "VOUCHER_SKILL_SPECIALLEVELMAX_5", "VOUCHER_SKILL_SPECIALLEVELMAX_6",
                     "EXTERMINATION_AGENT" -> {
                    JSONObject stack = user.getJSONObject("consumable").getJSONObject(id);
                    assertNotNull(stack, "Consumable slot missing for " + id);
                    assertFalse(stack.isEmpty());
                }
                default -> fail("Unexpected voucher item type in RepGoodList: " + type + " (" + id + ")");
            }
            tested++;
        }
        assertTrue(tested >= 50, "Expected >= 50 vouchers tested, got " + tested);
    }

    @Test
    void allRandomSkinboxesWorkEndToEnd() {
        String[] boxes = {
                "RandomSkinbox_1", "RandomSkinbox_2", "RandomSkinbox_3", "RandomSkinbox_4",
                "RandomSkinbox_5", "RandomSkinbox_arkhub_1", "RandomSkinbox_arkhub_2"
        };
        for (String box : boxes) {
            JSONObject user = freshUser();
            JSONObject grant = new JSONObject(true);
            grant.put("id", box);
            grant.put("type", "RANDOM_VOUCHER_SKIN");
            grant.put("count", 1);
            processArray.handleUserDataChange(grant, user, 1L, -1, null);

            JSONObject res = depot.applyUseVoucher(user, box, "", 1, null, true);
            assertNull(res.getString("error"), "RandomSkinbox failed for " + box + ": " + res.getString("error"));
            assertFalse(user.getJSONObject("skin").getJSONObject("characterSkins").isEmpty(),
                    "RandomSkinbox " + box + " must unlock a skin");
        }
    }

    @Test
    void monthlyCardWorksUnderHistoricalEventTimestampAndAlignsOnTimeTravel() {
        JSONObject user = freshUser();
        long eventTs = 1663633151L; // historical event timestamp (year 2022)
        long endTs = com.hypergryph.arknights.core.monthlycard.MonthlyCard.activate(user, eventTs);
        assertEquals(eventTs, user.getJSONObject("status").getLongValue("monthlySubscriptionStartTime"));
        assertEquals(eventTs + 30L * 86400L, endTs);
        assertTrue(com.hypergryph.arknights.core.monthlycard.MonthlyCard.isActive(user, eventTs));

        // GPGoodList.monthlySub lookup + daily bonus resolution
        JSONObject mcardGood = com.hypergryph.arknights.core.monthlycard.MonthlyCard.findGoodByCardId("mCard_1");
        assertNotNull(mcardGood, "GP_mCard_1 must be resolvable from GPGoodList.monthlySub");
        assertEquals("GP_mCard_1", mcardGood.getString("goodId"));
        JSONArray daily = com.hypergryph.arknights.core.monthlycard.MonthlyCard.dailyItems("mCard_1", eventTs);
        assertNotNull(daily);
        assertEquals(2, daily.size());

        // Simulate switching from a future Live Time subscription back to a 2022 event
        JSONObject user2 = freshUser();
        com.hypergryph.arknights.core.monthlycard.MonthlyCard.activate(user2, 1797901448L);
        assertFalse(com.hypergryph.arknights.core.monthlycard.MonthlyCard.isActive(user2, eventTs));
        assertTrue(com.hypergryph.arknights.core.monthlycard.MonthlyCard.alignToServerTime(user2, eventTs));
        assertTrue(com.hypergryph.arknights.core.monthlycard.MonthlyCard.isActive(user2, eventTs));
    }
}
