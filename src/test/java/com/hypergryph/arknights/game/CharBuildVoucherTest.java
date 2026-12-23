package com.hypergryph.arknights.game;

import com.alibaba.fastjson.JSONObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Regression for the training-voucher bug: using one voucher ({@code /charBuild/evolveCharUseItem},
 * {@code /upgradeCharLevelMaxUseItem}, {@code /upgradeSpecializedSkillUseItem} all go through
 * {@link charBuild#spendConsumable}) used to zero the whole stack, so a single use ate every copy.
 */
class CharBuildVoucherTest {

    private static JSONObject userWithVoucher(String itemId, String instId, int count) {
        JSONObject slot = new JSONObject(true);
        slot.put("ts", 1893456000L);   // some future expiry, must survive a partial spend
        slot.put("count", count);
        JSONObject byInst = new JSONObject(true);
        byInst.put(instId, slot);
        JSONObject consumable = new JSONObject(true);
        consumable.put(itemId, byInst);
        JSONObject user = new JSONObject(true);
        user.put("consumable", consumable);
        return user;
    }

    @Test
    void usingOneVoucherRemovesExactlyOne() {
        JSONObject user = userWithVoucher("VOUCHER_ELITE_II_6", "7", 5);
        JSONObject delta = charBuild.spendConsumable(user, "VOUCHER_ELITE_II_6", 7);
        assertNotNull(delta, "a voucher that exists must be spendable");

        JSONObject slot = user.getJSONObject("consumable").getJSONObject("VOUCHER_ELITE_II_6").getJSONObject("7");
        assertEquals(4, slot.getIntValue("count"), "exactly one voucher is used, the other four stay");
        assertEquals(1893456000L, slot.getLongValue("ts"), "the remaining stack keeps its expiry");
        assertEquals(4, delta.getJSONObject("VOUCHER_ELITE_II_6").getJSONObject("7").getIntValue("count"),
                "the client delta must report the real remaining count");
    }

    @Test
    void usingTheLastVoucherLeavesCountZero() {
        JSONObject user = userWithVoucher("VOUCHER_LEVELMAX_5", "3", 1);
        JSONObject delta = charBuild.spendConsumable(user, "VOUCHER_LEVELMAX_5", 3);
        assertNotNull(delta);
        JSONObject slot = user.getJSONObject("consumable").getJSONObject("VOUCHER_LEVELMAX_5").getJSONObject("3");
        assertEquals(0, slot.getIntValue("count"), "the last one leaves count 0 (official keeps the slot)");
        assertEquals(-1, slot.getIntValue("ts"));
    }

    @Test
    void emptyOrMissingVoucherSpendsNothing() {
        assertNull(charBuild.spendConsumable(userWithVoucher("VOUCHER_ELITE_II_6", "7", 0), "VOUCHER_ELITE_II_6", 7),
                "a depleted stack cannot be spent");
        assertNull(charBuild.spendConsumable(new JSONObject(true), "VOUCHER_ELITE_II_6", 7),
                "no consumable node at all cannot be spent");
    }
}
