package com.hypergryph.arknights;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Rearranging the production floors to "Power / Factory / Trading" per floor, all maxed.
 * Mirrors account 10000006's actual slots (5,6,7 | 14,15,16 | 24,25,26).
 */
class BaseLayoutTest {

    private static void slot(JSONObject slots, String id, String roomId, int workers) {
        JSONObject s = new JSONObject(true);
        s.put("level", 3);
        s.put("state", 2);
        s.put("roomId", roomId);
        JSONArray cis = new JSONArray();
        for (int i = 0; i < workers; i++) {
            cis.add(-1);
        }
        s.put("charInstIds", cis);
        s.put("completeConstructTime", -1);
        slots.put(id, s);
    }

    private static void room(JSONObject rooms, String type, String slotId) {
        JSONObject bucket = rooms.getJSONObject(type);
        if (bucket == null) {
            bucket = new JSONObject(true);
            rooms.put(type, bucket);
        }
        JSONObject r = new JSONObject(true);
        r.put("state", 0);
        r.put("tag", type + "@" + slotId);   // marker so we can see objects are reused, not invented
        bucket.put(slotId, r);
    }

    private static JSONObject sampleBuilding() {
        JSONObject slots = new JSONObject(true);
        JSONObject rooms = new JSONObject(true);
        // floor 1
        slot(slots, "slot_5", "TRADING", 3);       room(rooms, "TRADING", "slot_5");
        slot(slots, "slot_6", "MANUFACTURE", 3);   room(rooms, "MANUFACTURE", "slot_6");
        slot(slots, "slot_7", "MANUFACTURE", 3);   room(rooms, "MANUFACTURE", "slot_7");
        // floor 2
        slot(slots, "slot_14", "TRADING", 3);      room(rooms, "TRADING", "slot_14");
        slot(slots, "slot_15", "POWER", 1);        room(rooms, "POWER", "slot_15");
        slot(slots, "slot_16", "POWER", 1);        room(rooms, "POWER", "slot_16");
        // floor 3
        slot(slots, "slot_24", "TRADING", 3);      room(rooms, "TRADING", "slot_24");
        slot(slots, "slot_25", "MANUFACTURE", 3);  room(rooms, "MANUFACTURE", "slot_25");
        slot(slots, "slot_26", "POWER", 1);        room(rooms, "POWER", "slot_26");
        // a non-production room that must be left alone
        slot(slots, "slot_3", "DORMITORY", 5);     room(rooms, "DORMITORY", "slot_3");

        JSONObject building = new JSONObject(true);
        building.put("roomSlots", slots);
        building.put("rooms", rooms);
        building.put("chars", new JSONObject(true));
        return building;
    }

    @Test
    void eachFloorBecomesPowerFactoryTrading() {
        JSONObject b = sampleBuilding();
        String summary = Admin.rearrangeProductionLayout(b);
        assertNotNull(summary);

        JSONObject slots = b.getJSONObject("roomSlots");
        String[] ids = {"slot_5", "slot_6", "slot_7", "slot_14", "slot_15", "slot_16", "slot_24", "slot_25", "slot_26"};
        String[] want = {"POWER", "MANUFACTURE", "TRADING", "POWER", "MANUFACTURE", "TRADING", "POWER", "MANUFACTURE", "TRADING"};
        for (int i = 0; i < ids.length; i++) {
            JSONObject s = slots.getJSONObject(ids[i]);
            assertEquals(want[i], s.getString("roomId"), ids[i] + " room type");
            assertEquals(3, s.getIntValue("level"), ids[i] + " is max level");
            int expectWorkers = "POWER".equals(want[i]) ? 1 : 3;
            assertEquals(expectWorkers, s.getJSONArray("charInstIds").size(), ids[i] + " worker slots");
        }

        // counts preserved: 3 of each type
        JSONObject rooms = b.getJSONObject("rooms");
        assertEquals(3, rooms.getJSONObject("POWER").size());
        assertEquals(3, rooms.getJSONObject("MANUFACTURE").size());
        assertEquals(3, rooms.getJSONObject("TRADING").size());
        // rooms buckets are keyed by the new target slots
        assertTrue(rooms.getJSONObject("POWER").containsKey("slot_5"));
        assertTrue(rooms.getJSONObject("TRADING").containsKey("slot_7"));
        // the non-production room is untouched
        assertEquals("DORMITORY", slots.getJSONObject("slot_3").getString("roomId"));
        assertTrue(rooms.getJSONObject("DORMITORY").containsKey("slot_3"));
    }

    @Test
    void operatorsInChangedSlotsGetUnbound() {
        JSONObject b = sampleBuilding();
        // put an operator to work in slot_5 (currently TRADING, becomes POWER)
        JSONObject bchars = b.getJSONObject("chars");
        JSONObject worker = new JSONObject(true);
        worker.put("roomSlotId", "slot_5");
        worker.put("index", 0);
        bchars.put("42", worker);
        b.getJSONObject("roomSlots").getJSONObject("slot_5").getJSONArray("charInstIds").set(0, 42);

        Admin.rearrangeProductionLayout(b);

        assertEquals("", bchars.getJSONObject("42").getString("roomSlotId"), "worker unbound");
        assertEquals(-1, bchars.getJSONObject("42").getIntValue("index"));
    }

    @Test
    void nullAndEmptyAreSafe() {
        assertNull(Admin.rearrangeProductionLayout(null));
        JSONObject empty = new JSONObject(true);
        empty.put("roomSlots", new JSONObject(true));
        empty.put("rooms", new JSONObject(true));
        assertNull(Admin.rearrangeProductionLayout(empty), "no production rooms -> null");
    }
}
