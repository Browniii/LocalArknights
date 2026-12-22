package com.hypergryph.arknights;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.file.IOTools;
import com.hypergryph.arknights.core.function.ArchiveMailHelper;
import com.hypergryph.arknights.game.mail;
import com.hypergryph.arknights.game.shop;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ArchiveMailAndFixesTest {

    private static Path root;
    private static String origUserDir;

    @BeforeAll
    static void init() throws Exception {
        origUserDir = System.getProperty("user.dir");
        root = Path.of("LocalArknights_rootlocation").toAbsolutePath();
        System.setProperty("user.dir", root.toString());
        ArknightsApplication.characterJson = JSON.parseObject(
                Files.readString(root.resolve("data/excel/character_table.json"), StandardCharsets.UTF_8));
        JSONObject bd = JSON.parseObject(
                Files.readString(root.resolve("data/excel/building_data.json"), StandardCharsets.UTF_8));
        ArknightsApplication.buildingFurnitureData = bd.getJSONObject("customData").getJSONObject("furnitures");
        ArknightsApplication.itemTableFull = JSON.parseObject(
                Files.readString(root.resolve("data/excel/item_table.json"), StandardCharsets.UTF_8));
        ArknightsApplication.itemTable = ArknightsApplication.itemTableFull.getJSONObject("items");
        ArknightsApplication.serverConfig = JSON.parseObject(
                Files.readString(root.resolve("config.json"), StandardCharsets.UTF_8));
        ArknightsApplication.lastReloadTs = System.currentTimeMillis();
    }

    @org.junit.jupiter.api.AfterAll
    static void tearDown() {
        if (origUserDir != null) {
            System.setProperty("user.dir", origUserDir);
        }
    }

    @Test
    void lowGoodListHasGroupsArrayAndValidPerGroupSlotIds() throws Exception {
        JSONObject low = JSON.parseObject(
                Files.readString(root.resolve("data/shop/LowGoodList.json"), StandardCharsets.UTF_8));
        JSONArray groups = low.getJSONArray("groups");
        JSONArray groupsInfo = low.getJSONArray("groupsInfo");
        assertNotNull(groups, "LowGoodList.json MUST contain top-level 'groups' array for Unity client");
        assertNotNull(groupsInfo);
        assertEquals(3, groups.size());
        assertEquals(groupsInfo.size(), groups.size());
        for (int i = 0; i < groups.size(); i++) {
            assertEquals(groupsInfo.getJSONObject(i).getString("groupId"), groups.getString(i));
        }
        assertTrue(low.getLongValue("shopEndTime") <= Integer.MAX_VALUE, "shopEndTime must fit 32-bit int");

        Map<String, Integer> expectedSlot = new HashMap<>();
        JSONArray goodList = low.getJSONArray("goodList");
        assertEquals(83, goodList.size());
        for (int i = 0; i < goodList.size(); i++) {
            JSONObject g = goodList.getJSONObject(i);
            String gid = g.getString("groupId");
            int next = expectedSlot.getOrDefault(gid, 0) + 1;
            expectedSlot.put(gid, next);
            assertEquals(next, g.getIntValue("slotId"), "Per-group slotId mismatch on " + g.getString("goodId"));
        }
        assertEquals(10, expectedSlot.get("lggShdShop_Group_1"));
        assertEquals(8, expectedSlot.get("lggShdShop_Group_2"));
        assertEquals(65, expectedSlot.get("lggShdShop_Group_3"));
    }

    @Test
    void furniShopHidesOwnedSingleCopyAndCapsMultiCopyItems() {
        JSONObject table = IOTools.ReadJsonFile(root.resolve("data/shop/FurniGoodList.json").toString());
        assertNotNull(table);

        // Fresh account owning nothing -> sees all 392 standalone furnitures
        JSONArray allUnowned = shop.filterFurniGoodsForUser(table, new JSONObject(), ArknightsApplication.buildingFurnitureData);
        assertEquals(392, allUnowned.size());

        // Account owning 1 copy of every standalone furniture (like after CosmeticUnlockHelper)
        JSONObject user = new JSONObject();
        JSONObject building = new JSONObject();
        JSONObject ownedMap = new JSONObject();
        for (int i = 0; i < allUnowned.size(); i++) {
            String fid = allUnowned.getJSONObject(i).getString("furniId");
            JSONObject entry = new JSONObject();
            entry.put("count", 1);
            entry.put("inUse", 0);
            ownedMap.put(fid, entry);
        }
        building.put("furniture", ownedMap);
        user.put("building", building);

        JSONArray filtered = shop.filterFurniGoodsForUser(table, user, ArknightsApplication.buildingFurnitureData);
        // 392 total - 349 isOnly==1 = 43 remaining (10 isOnly==2 with remaining count 1, + 33 unlimited)
        assertEquals(43, filtered.size(), "All 349 owned isOnly==1 furnitures must be hidden");
        int cappedTwo = 0;
        int unlimited = 0;
        for (int i = 0; i < filtered.size(); i++) {
            JSONObject g = filtered.getJSONObject(i);
            String fid = g.getString("furniId");
            int isOnly = ArknightsApplication.buildingFurnitureData.getJSONObject(fid).getIntValue("isOnly");
            assertNotEquals(1, isOnly, "Owned isOnly==1 furniture must not be displayed: " + fid);
            if (isOnly == 2) {
                assertEquals(1, g.getIntValue("count"), "Remaining buyable count for isOnly==2 with 1 owned should be 1");
                cappedTwo++;
                // Now own 2 copies of it and verify it disappears on next check
                ownedMap.getJSONObject(fid).put("count", 2);
            } else {
                unlimited++;
            }
        }
        assertEquals(10, cappedTwo);
        assertEquals(33, unlimited);

        JSONArray onlyUnlimited = shop.filterFurniGoodsForUser(table, user, ArknightsApplication.buildingFurnitureData);
        assertEquals(33, onlyUnlimited.size(), "Once isOnly==2 items have 2 copies owned, only unlimited items remain");
    }

    @Test
    void archiveMailsDeliverStartupOnceAndOperatorMailsOnAcquisitionOnlyOnce() {
        List<ArchiveMailHelper.ArchiveMailEntry> catalog = ArchiveMailHelper.loadCatalog();
        assertEquals(94, catalog.size(), "Expected all 94 official mailArchiveInfoDict mails");

        // Fresh user with zero operators
        JSONObject user = new JSONObject();
        JSONObject troop = new JSONObject();
        JSONObject chars = new JSONObject();
        troop.put("chars", chars);
        user.put("troop", troop);

        Set<String> sent = new HashSet<>();
        List<ArchiveMailHelper.ArchiveMailEntry> startup = ArchiveMailHelper.collectPendingMails(user, sent, false);
        assertEquals(11, startup.size(), "User with 0 operators should receive exactly 11 non-playable startup mails");
        for (ArchiveMailHelper.ArchiveMailEntry e : startup) {
            assertNull(e.linkedCharId, "Startup mail must not be linked to a playable operator: " + e.defId);
            sent.add(e.defId);
        }

        // Re-running with same sent set sends nothing
        assertTrue(ArchiveMailHelper.collectPendingMails(user, sent, false).isEmpty(), "Startup mails must only send once");

        // Acquire Ch'en (char_010_chen)
        JSONObject chen = new JSONObject();
        chen.put("charId", "char_010_chen");
        chars.put("10", chen);

        List<ArchiveMailHelper.ArchiveMailEntry> chenMails = ArchiveMailHelper.collectPendingMails(user, sent, false);
        assertEquals(1, chenMails.size(), "Owning Ch'en should unlock her 1 archive mail");
        assertEquals("mail_newyear_2020_2", chenMails.get(0).defId);
        sent.add(chenMails.get(0).defId);

        // Even after claiming/deleting, defId stays in sent -> never sent again
        assertTrue(ArchiveMailHelper.collectPendingMails(user, sent, false).isEmpty(), "Operator mail must never send twice");

        // Global safety check: no CN-only items leak when isGlobal=true
        List<ArchiveMailHelper.ArchiveMailEntry> globalStartup = ArchiveMailHelper.collectPendingMails(user, new HashSet<>(), true);
        assertFalse(globalStartup.isEmpty());
        for (ArchiveMailHelper.ArchiveMailEntry e : globalStartup) {
            assertTrue(ArchiveMailHelper.isRewardListSafeForGlobal(e.rewardList),
                    "Global mail must only contain EN-safe attachments: " + e.defId);
        }
    }

    @Test
    void applyReceiveMailExpandsItemPackAndDiffsAllRewardNodes() {
        JSONObject user = new JSONObject();
        JSONObject status = new JSONObject();
        status.put("gold", 1000);
        status.put("ap", 10);
        status.put("maxAp", 135);
        status.put("lastApAddTime", 1700000000L);
        user.put("status", status);
        user.put("inventory", new JSONObject());
        user.put("consumable", new JSONObject());
        JSONObject building = new JSONObject();
        building.put("furniture", new JSONObject());
        user.put("building", building);
        JSONObject skin = new JSONObject();
        skin.put("characterSkins", new JSONObject());
        skin.put("skinTs", new JSONObject());
        user.put("skin", skin);
        user.put("pushFlags", new JSONObject());

        JSONArray mails = new JSONArray();
        JSONObject m = new JSONObject(true);
        m.put("mailId", 9001);
        m.put("state", 0);
        m.put("hasItem", 1);
        m.put("type", 1);
        JSONArray items = new JSONArray();
        JSONObject pack = new JSONObject();
        pack.put("id", "itempack_gold_1");
        pack.put("type", "ITEM_PACK");
        pack.put("count", 1);
        items.add(pack);
        JSONObject ap = new JSONObject();
        ap.put("id", "ap_supply_lt_100");
        ap.put("type", "AP_SUPPLY");
        ap.put("count", 1);
        items.add(ap);
        JSONObject furn = new JSONObject();
        furn.put("id", "furni_act57d6_docCake_01");
        furn.put("type", "FURN");
        furn.put("count", 1);
        items.add(furn);
        JSONObject sk = new JSONObject();
        sk.put("id", "char_002_amiya@test#1");
        sk.put("type", "CHAR_SKIN");
        sk.put("count", 1);
        items.add(sk);
        m.put("items", items);
        mails.add(m);

        JSONObject res = mail.applyReceiveMail(mails, user, 9001, 1L);
        assertNull(res.getString("error"));
        assertEquals(31000, user.getJSONObject("status").getIntValue("gold"), "ITEM_PACK should expand to +30000 LMD");
        JSONObject mod = res.getJSONObject("modified");
        assertTrue(mod.containsKey("status"), "Delta must include status");
        assertTrue(mod.containsKey("consumable"), "Delta must include consumable for AP_SUPPLY");
        assertTrue(mod.containsKey("building"), "Delta must include building for FURN");
        assertTrue(mod.containsKey("skin"), "Delta must include skin for CHAR_SKIN");
    }

    @Test
    void bindBirthdayPersistsAndReturnsDeltaAndSurveysAreDisabled() {
        assertTrue(com.hypergryph.arknights.game.users.isValidBirthday(12, 16));
        assertTrue(com.hypergryph.arknights.game.users.isValidBirthday(2, 29));
        assertFalse(com.hypergryph.arknights.game.users.isValidBirthday(2, 30));
        assertFalse(com.hypergryph.arknights.game.users.isValidBirthday(0, 10));
        assertFalse(com.hypergryph.arknights.game.users.isValidBirthday(13, 1));

        JSONObject user = new JSONObject();
        user.put("status", new JSONObject());
        JSONObject resp = com.hypergryph.arknights.game.users.applyBindBirthday(user, 12, 16);
        assertEquals(0, resp.getIntValue("result"));
        JSONObject stored = user.getJSONObject("status").getJSONObject("birthday");
        assertNotNull(stored);
        assertEquals(12, stored.getIntValue("month"));
        assertEquals(16, stored.getIntValue("day"));
        JSONObject deltaBd = resp.getJSONObject("playerDataDelta")
                .getJSONObject("modified")
                .getJSONObject("status")
                .getJSONObject("birthday");
        assertEquals(12, deltaBd.getIntValue("month"));
        assertEquals(16, deltaBd.getIntValue("day"));

        assertTrue(com.hypergryph.arknights.core.dao.mailInstanceDao.surveyTemplates().isEmpty(),
                "Survey mail templates must be disabled");
    }
}
