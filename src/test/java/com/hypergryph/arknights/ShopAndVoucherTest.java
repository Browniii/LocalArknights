package com.hypergryph.arknights;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.voucher.VoucherTable;
import com.hypergryph.arknights.core.work.processArray;
import com.hypergryph.arknights.game.crisisV2;
import com.hypergryph.arknights.game.depot;
import com.hypergryph.arknights.game.shop;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ShopAndVoucherTest {

    private static MockMvc shopMvc;
    private static MockMvc crisisMvc;
    private static MockMvc depotMvc;
    private static Path rootDir;

    @BeforeAll
    static void setup() throws Exception {
        Path wd = Path.of(System.getProperty("user.dir"));
        rootDir = Files.isDirectory(wd.resolve("LocalArknights_rootlocation"))
                ? wd.resolve("LocalArknights_rootlocation") : wd;
        assertTrue(Files.isDirectory(rootDir.resolve("data")), "Expected data/ under " + rootDir);
        System.setProperty("user.dir", rootDir.toAbsolutePath().toString());

        ArknightsApplication.serverConfig = JSONObject.parseObject(
                Files.readString(rootDir.resolve("config.json"), StandardCharsets.UTF_8));
        ArknightsApplication.characterJson = JSONObject.parseObject(
                Files.readString(rootDir.resolve("data/excel/character_table.json"), StandardCharsets.UTF_8));
        ArknightsApplication.itemTable = JSONObject.parseObject(
                Files.readString(rootDir.resolve("data/excel/item_table.json"), StandardCharsets.UTF_8))
                .getJSONObject("items");
        ArknightsApplication.skinTable = JSONObject.parseObject(
                Files.readString(rootDir.resolve("data/excel/skin_table.json"), StandardCharsets.UTF_8))
                .getJSONObject("charSkins");
        ArknightsApplication.buildingData = JSONObject.parseObject(
                Files.readString(rootDir.resolve("data/excel/building_data.json"), StandardCharsets.UTF_8));
        ArknightsApplication.DefaultSyncData = JSONObject.parseObject(
                Files.readString(rootDir.resolve("data/defaultSyncData.json"), StandardCharsets.UTF_8));
        ArknightsApplication.LowGoodList = JSONObject.parseObject(
                Files.readString(rootDir.resolve("data/shop/LowGoodList.json"), StandardCharsets.UTF_8));
        ArknightsApplication.HighGoodList = JSONObject.parseObject(
                Files.readString(rootDir.resolve("data/shop/HighGoodList.json"), StandardCharsets.UTF_8));
        ArknightsApplication.ClassicGoodList = JSONObject.parseObject(
                Files.readString(rootDir.resolve("data/shop/ClassicGoodList.json"), StandardCharsets.UTF_8));
        ArknightsApplication.ExtraGoodList = JSONObject.parseObject(
                Files.readString(rootDir.resolve("data/shop/ExtraGoodList.json"), StandardCharsets.UTF_8));
        ArknightsApplication.EPGSGoodList = JSONObject.parseObject(
                Files.readString(rootDir.resolve("data/shop/EPGSGoodList.json"), StandardCharsets.UTF_8));
        ArknightsApplication.RepGoodList = JSONObject.parseObject(
                Files.readString(rootDir.resolve("data/shop/RepGoodList.json"), StandardCharsets.UTF_8));
        ArknightsApplication.SocialGoodList = JSONObject.parseObject(
                Files.readString(rootDir.resolve("data/shop/SocialGoodList.json"), StandardCharsets.UTF_8));
        VoucherTable.load();

        shopMvc = MockMvcBuilders.standaloneSetup(new shop()).build();
        crisisMvc = MockMvcBuilders.standaloneSetup(new crisisV2()).build();
        depotMvc = MockMvcBuilders.standaloneSetup(new depot()).build();
    }

    private JSONObject postJson(MockMvc mvc, String uri, String body, String hostHeader) throws Exception {
        var req = post(uri).contentType(MediaType.APPLICATION_JSON).content(body == null ? "{}" : body);
        if (hostHeader != null) req.header("X-Lark-Host", hostHeader);
        MvcResult res = mvc.perform(req).andExpect(status().isOk()).andReturn();
        return JSONObject.parseObject(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    void greenCertStoreTiersAndCurrencyExchangesAreExact() throws Exception {
        JSONObject low = postJson(shopMvc, "/shop/getLowGoodList", "{}", null);
        JSONArray groups = low.getJSONArray("groupsInfo");
        assertEquals(3, groups.size());
        assertEquals(0, groups.getJSONObject(0).getIntValue("lggThreshold"));
        assertEquals(5, groups.getJSONObject(1).getIntValue("lggThreshold"));
        assertEquals(10, groups.getJSONObject(2).getIntValue("lggThreshold"));

        JSONArray gl = low.getJSONArray("goodList");
        assertEquals(83, gl.size(), "Expected T1(10) + T2(8) + T3(65) = 83 goods");

        Map<String, JSONObject> byId = new HashMap<>();
        for (int i = 0; i < gl.size(); i++) {
            JSONObject g = gl.getJSONObject(i);
            byId.put(g.getString("goodId"), g);
        }
        // Tier 1 checks
        assertEquals(1000000, byId.get("LS_T1_LMD").getJSONObject("item").getIntValue("count"));
        assertEquals(10, byId.get("LS_T1_LMD").getIntValue("price"));
        assertEquals(5, byId.get("LS_T1_INFO_FRAG").getIntValue("price"));
        assertEquals(5, byId.get("LS_T1_FURN_PART").getIntValue("price"));
        assertEquals(100, byId.get("LS_T1_FURN_PART").getJSONObject("item").getIntValue("count"));
        for (String ex : List.of("LS_T1_EXCH_GOLD", "LS_T1_EXCH_BLUE", "LS_T1_EXCH_PURCHASE", "LS_T1_EXCH_CRYSTAL", "LS_T1_EXCH_EPGS", "LS_T1_EXCH_INTEL")) {
            assertEquals(10, byId.get(ex).getIntValue("price"), ex + " price");
            assertEquals(10, byId.get(ex).getJSONObject("item").getIntValue("count"), ex + " count");
        }
        // Tier 2 checks: Base mats except Keel (3105)
        assertFalse(byId.containsKey("LS_T2_BASE_3105"), "Keel must be excluded");
        for (String mid : List.of("3112", "3113", "3114", "3131", "3132", "3133")) {
            JSONObject g = byId.get("LS_T2_BASE_" + mid);
            assertEquals(5, g.getIntValue("price"));
            assertEquals(100, g.getJSONObject("item").getIntValue("count"));
        }
        assertEquals(1, byId.get("LS_T2_RECRUIT").getIntValue("price"));
        assertEquals(1, byId.get("LS_T2_EXPEDITE").getIntValue("price"));
        // Tier 3 checks: ALL special Sanity items (AP_ITEM + AP_SUPPLY) EXCEPT the basic 5, 1 for 3 each
        for (String basic : List.of("ap_supply_lt_010", "ap_supply_lt_60", "ap_supply_lt_80", "ap_supply_lt_100", "ap_supply_lt_120")) {
            assertFalse(byId.containsKey("LS_T3_" + basic), "Basic 5 sanity potion must be excluded from Tier 3: " + basic);
        }
        int t3Count = 0;
        for (int i = 0; i < gl.size(); i++) {
            JSONObject g = gl.getJSONObject(i);
            if ("lggShdShop_Group_3".equals(g.getString("groupId"))) {
                t3Count++;
                assertEquals(3, g.getIntValue("price"));
                assertEquals(1, g.getJSONObject("item").getIntValue("count"));
                String itype = g.getJSONObject("item").getString("type");
                assertTrue("AP_SUPPLY".equals(itype) || "AP_ITEM".equals(itype), "Tier 3 must only have sanity items: " + itype);
            }
        }
        assertEquals(65, t3Count, "Expected all 65 non-basic-5 sanity items in Tier 3");

        assertTrue(low.getLongValue("shopEndTime") <= Integer.MAX_VALUE,
                "shopEndTime must fit in signed 32-bit int for Unity client");
        // Verify legacy group ID (e.g. lggShdShopnumber92_Group_1) heals into modified delta
        JSONObject legacyUser = JSONObject.parseObject(ArknightsApplication.DefaultSyncData.toJSONString());
        legacyUser.getJSONObject("shop").getJSONObject("LS").put("curGroupId", "lggShdShopnumber92_Group_1");
        JSONObject healMod = new JSONObject(true);
        assertTrue(shop.refreshLowShopGroup(legacyUser, healMod));
        assertEquals("lggShdShop_Group_1",
                healMod.getJSONObject("shop").getJSONObject("LS").getString("curGroupId"));

        // Verify Crystal Contract Bounty (CRS_SHOP_COIN_V2) grants cleanly into user.crisisV2.shop.coin
        JSONObject u = JSONObject.parseObject(ArknightsApplication.DefaultSyncData.toJSONString());
        int beforeC2 = u.getJSONObject("crisisV2").getJSONObject("shop").getIntValue("coin");
        JSONObject grantC2 = new JSONObject(true).fluentPut("id", "CRISIS_SHOP_COIN_V2").fluentPut("type", "CRS_SHOP_COIN_V2").fluentPut("count", 10);
        processArray.handleUserDataChange(grantC2, u, 1L, 0);
        assertEquals(beforeC2 + 10, u.getJSONObject("crisisV2").getJSONObject("shop").getIntValue("coin"));
    }

    @Test
    void bluePurchaseCrystalAndGoldStoresHaveExactGoodsAndGlobalFiltering() throws Exception {
        // Blue Cert Store: 22 No-AVG ops (10 certs, 1/1) + 1 green exchange (CN); 21 ops + 1 on Global (Caleido filtered)
        JSONObject clsCn = postJson(shopMvc, "/shop/getClassicGoodList", "{}", null);
        assertEquals(23, clsCn.getJSONArray("goodList").size());
        JSONObject clsEn = postJson(shopMvc, "/shop/getClassicGoodList", "{}", "gs.arknights.global");
        assertEquals(22, clsEn.getJSONArray("goodList").size(), "CN-only char_4169_caledo must be filtered on Global");

        // Purchase Cert Store: 60 upgrade mats + 3 module upgrade mats (10 for 1) + 1 green exchange = 64
        JSONObject ext = postJson(shopMvc, "/shop/getExtraGoodList", "{}", null);
        JSONArray extGl = ext.getJSONArray("goodList");
        assertEquals(64, extGl.size());
        assertEquals("ES_EXCH_GREEN", extGl.getJSONObject(0).getString("goodId"));
        Set<String> extItemIds = new HashSet<>();
        for (int i = 1; i < extGl.size(); i++) {
            JSONObject g = extGl.getJSONObject(i);
            assertEquals(1, g.getIntValue("price"));
            assertEquals(10, g.getJSONObject("item").getIntValue("count"));
            extItemIds.add(g.getJSONObject("item").getString("id"));
        }
        assertTrue(extItemIds.containsAll(List.of("mod_unlock_token", "mod_update_token_1", "mod_update_token_2", "30165", "30011")));

        // EPGS Store (Cert Store Tab 5) & Crystal Contract Bounty Store (/crisisV2/getGoodList):
        // Both have 1 green exchange + 7 EXP/skills + 25 chips = 33 goods (all 10 for 10)
        JSONObject epgs = postJson(shopMvc, "/shop/getEPGSGoodList", "{}", null);
        JSONArray epgsGl = epgs.getJSONArray("goodList");
        assertEquals(33, epgsGl.size());
        assertEquals("EPGS_EXCH_GREEN", epgsGl.getJSONObject(0).getString("goodId"));
        for (int i = 0; i < epgsGl.size(); i++) {
            JSONObject g = epgsGl.getJSONObject(i);
            assertEquals(10, g.getIntValue("price"));
            assertEquals(10, g.getJSONObject("item").getIntValue("count"));
        }

        JSONObject c2 = postJson(crisisMvc, "/crisisV2/getGoodList", "{}", null);
        JSONArray perm = c2.getJSONArray("permanent");
        assertEquals(33, perm.size());
        for (int i = 0; i < perm.size(); i++) {
            JSONObject g = perm.getJSONObject(i);
            assertEquals(10, g.getIntValue("price"));
            assertEquals(10, g.getJSONObject("item").getIntValue("count"));
        }

        // Gold Cert Store: 12 IS/RA ops + 1 green exchange + 48 wildcard tokens = 61
        JSONObject hi = postJson(shopMvc, "/shop/getHighGoodList", "{}", null);
        assertEquals(61, hi.getJSONArray("goodList").size());
    }

    @Test
    void intelligenceCertStoreVouchersAllGrantAndResolveProperly() throws Exception {
        JSONObject repCn = postJson(shopMvc, "/shop/getRepGoodList", "{}", null);
        JSONArray gl = repCn.getJSONArray("goodList");
        assertEquals(42, gl.size(), "1 green exchange + 17 core vouchers + 24 red envelopes/keepsakes/event/anniversary boxes");
        assertEquals("REP_EXCH_GREEN", gl.getJSONObject(0).getString("goodId"));
        // Verify most-likely-to-buy priority ordering at top
        assertEquals("voucher_elite_II_6", gl.getJSONObject(1).getJSONObject("item").getString("id"));
        assertEquals("voucher_levelmax_6", gl.getJSONObject(4).getJSONObject("item").getString("id"));
        assertEquals("voucher_skill_specialLevelMax_6", gl.getJSONObject(7).getJSONObject("item").getString("id"));
        assertEquals("voucher_skin", gl.getJSONObject(10).getJSONObject("item").getString("id"));

        JSONObject repEn = postJson(shopMvc, "/shop/getRepGoodList", "{}", "gs.arknights.global");
        assertTrue(repEn.getJSONArray("goodList").size() < gl.size(), "CN-only items must be filtered on Global");

        int renamingCards = 0;
        Set<String> seenNames = new HashSet<>();
        Set<String> seenIds = new HashSet<>();
        JSONObject user = JSONObject.parseObject(ArknightsApplication.DefaultSyncData.toJSONString());
        for (int i = 1; i < gl.size(); i++) {
            JSONObject item = gl.getJSONObject(i).getJSONObject("item");
            String id = item.getString("id");
            String type = item.getString("type");
            String name = ArknightsApplication.itemTable.getJSONObject(id).getString("name");

            assertTrue(seenIds.add(id), "Duplicate itemId: " + id);
            assertTrue(seenNames.add(name), "Duplicate display name in Intelligence Cert Store: " + name + " (" + id + ")");
            assertNotEquals("VOUCHER_FULL_POTENTIAL", type, "Operator max potential vouchers must be excluded: " + id);
            assertNotEquals("GIFTPACKAGE_TKT", type, "Paid shop-pack money certs must be excluded: " + id);
            assertNotEquals("RANDOM_VOUCHER_SKIN", type, "Missing-texture random skin vouchers must be excluded: " + id);
            assertNotEquals("VOUCHER_PICK", type, "Operator selector vouchers must be excluded: " + id);
            assertNotEquals("OPTIONAL_VOUCHER_PICK", type, "Operator selector vouchers must be excluded: " + id);
            assertFalse(id.startsWith("randomMaterialRune_"), "CC supply boxes must be excluded from Intelligence Cert Store: " + id);
            assertFalse(id.startsWith("itempack_leaf_") || id.startsWith("itempack_stickers_") || "act1vhalfidle_itempack_asc".equals(id),
                    "Album/sticker/event keepsake packs belong in Credit Store: " + id);
            assertFalse(id.startsWith("itempack_main_") || id.startsWith("itempack_mod_") || id.startsWith("itempack_material_"),
                    "Generic itempack must be excluded: " + id);
            assertFalse(id.matches("^randomMaterial_(1|5|6|7|8|9|10|11|12|13)$"),
                    "Generic Rhodes Island supply I-X must be excluded: " + id);
            if ("RENAMING_CARD".equals(type)) {
                renamingCards++;
                assertEquals("renamingCard", id);
            }

            // Verify granting works cleanly without throwing
            processArray.handleUserDataChange(new JSONObject(true).fluentPut("id", id).fluentPut("type", type).fluentPut("count", 1), user, 1L, -1);
            if ("ITEM_PACK".equals(type)) {
                assertTrue(user.getJSONObject("inventory").getIntValue(id) >= 1, "ITEM_PACK should enter inventory: " + id);
            } else if ("MCARD_VOUCHER".equals(type)) {
                assertTrue(user.getJSONObject("status").getLongValue("monthlySubscriptionEndTime") > 0, "MCARD_VOUCHER should activate monthly card");
            } else {
                JSONObject cons = user.getJSONObject("consumable").getJSONObject(id);
                assertNotNull(cons, "Voucher failed to enter user.consumable: " + id + " (" + type + ")");
                assertFalse(cons.isEmpty(), "Empty consumable slot for voucher: " + id);
            }

            if ("MATERIAL_ISSUE_VOUCHER".equals(type)) {
                JSONObject det = postJson(depotMvc, "/depot/getMaterialVoucherDetail", "{\"itemId\":\"" + id + "\"}", null);
                assertFalse(det.getJSONObject("info").getJSONArray("pool").isEmpty(), "Empty pool from /depot/getMaterialVoucherDetail for " + id);
            } else if ("VOUCHER_SKIN".equals(type)) {
                assertFalse(VoucherTable.itemList(id).isEmpty(), "Empty skin pool for voucher_skin");
            }
        }
        assertTrue(seenIds.containsAll(List.of("randomMaterial_3", "randomMaterial_message1", "randomDiamondShd_1")));
        assertEquals(1, renamingCards, "Intelligence Cert Store must contain exactly one name change voucher");

        // Credit / Trust Points Store (SocialGoodList.json): 12 Album Themes, Sticker Packs & Unique Event Keepsakes, 100 -> 1 (99% off)
        JSONObject soc = postJson(shopMvc, "/shop/getSocialGoodList", "{}", null);
        JSONArray sgl = soc.getJSONArray("goodList");
        assertEquals(12, sgl.size(), "Credit Store should hold exactly the 12 moved album/sticker/keepsake packs");
        for (int i = 0; i < sgl.size(); i++) {
            JSONObject g = sgl.getJSONObject(i);
            assertEquals(100, g.getIntValue("originPrice"));
            assertEquals(1, g.getIntValue("price"));
            assertEquals(0.99, g.getDoubleValue("discount"), 0.001);
            assertEquals(-1, g.getIntValue("availCount"));
        }
    }

    @Test
    void recommendedShopCleanAndFurnitureStoreHasAll392StandaloneItems() throws Exception {
        // Permanent GP packs (Monthly Card, Level Packs, Monthly Packs, permanent One-Time Packs) must stay available,
        // while limited-time / returnee (GP_Condition_*) / newbie-promo (GP_Once_106/438/521/522, GP_NpOne_*) are stripped
        JSONObject gp = postJson(shopMvc, "/shop/getGPGoodList", "{}", null);
        assertFalse(gp.getJSONArray("monthlySub").isEmpty(), "Monthly Card must remain in Packs");
        assertFalse(gp.getJSONArray("levelGP").isEmpty(), "Level packs must remain in Packs");
        assertFalse(gp.getJSONObject("monthlyGroup").getJSONObject("packages").isEmpty(), "Monthly packs must remain in Packs");
        JSONArray oneTime = gp.getJSONArray("oneTimeGP");
        assertFalse(oneTime.isEmpty(), "Permanent one-time packs must remain in Packs");
        for (int i = 0; i < oneTime.size(); i++) {
            String gid = oneTime.getJSONObject(i).getString("goodId");
            assertFalse(gid.startsWith("GP_Condition_") || gid.startsWith("GP_NpOne_")
                    || "GP_Once_106".equals(gid) || "GP_Once_438".equals(gid)
                    || "GP_Once_521".equals(gid) || "GP_Once_522".equals(gid),
                    "Suppressed limited/newbie pack leaked: " + gid);
        }

        // Skin shop must remain functional with SKIN_STORE_ goodIds (no SS_* recommend matches)
        JSONObject skins = postJson(shopMvc, "/shop/getSkinGoodList", "{}", null);
        JSONArray sgl = skins.getJSONArray("goodList");
        assertTrue(sgl.size() > 100, "Outfit Store must still list outfits");
        for (int i = 0; i < sgl.size(); i++) {
            String gid = sgl.getJSONObject(i).getString("goodId");
            assertTrue(gid.startsWith("SKIN_STORE_"), "Expected SKIN_STORE_ prefix to suppress Recommended tab skin banner: " + gid);
        }

        // Furniture store must have ALL 392 standalone non-theme furnitures and ZERO themed furnitures
        JSONObject furni = postJson(shopMvc, "/shop/getFurniGoodList", "{}", null);
        JSONArray fgoods = furni.getJSONArray("goods");
        assertEquals(392, fgoods.size(), "Expected exact 392 standalone non-theme furnitures");
        assertTrue(furni.getJSONArray("groups").isEmpty());
        JSONObject customData = ArknightsApplication.buildingData.getJSONObject("customData");
        JSONObject allFurns = customData.getJSONObject("furnitures");
        JSONObject allThemes = customData.getJSONObject("themes");
        for (int i = 0; i < fgoods.size(); i++) {
            JSONObject g = fgoods.getJSONObject(i);
            String fid = g.getString("furniId");
            assertEquals(100, g.getIntValue("priceCoin"));
            assertEquals(0, g.getIntValue("priceDia"));
            JSONObject def = allFurns.getJSONObject(fid);
            assertNotNull(def, "Unknown furniId: " + fid);
            String tid = def.getString("themeId");
            assertTrue(tid == null || tid.isEmpty() || !allThemes.containsKey(tid),
                    "Themed furniture wrongly included in standalone store: " + fid + " theme=" + tid);
        }
    }
}
