package com.hypergryph.arknights.game;

import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.function.GameTable;
import com.hypergryph.arknights.core.function.SaveCall;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.hypergryph.arknights.core.function.CollabActivityHelper.ensureNode;
import static com.hypergryph.arknights.core.function.SaveCall.refuseIf;

/** The self-driving car of Ideal City. */
@RestController
@RequestMapping("/car")
public class car {

    /** {"car": {place on the car: part}} */
    @PostMapping(value = "/confirmBattleCar", produces = "application/json;charset=UTF-8")
    public JSONObject confirmBattleCar(@RequestHeader(value = "secret", required = false) String secret,
                                       @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            JSONObject wanted = p.body.getJSONObject("car");
            refuseIf(wanted == null, "missing car");
            JSONObject node = ensureNode(p.user, "car");
            JSONObject owned = ensureNode(node, "accessories");
            JSONObject used = new JSONObject();
            JSONObject clean = new JSONObject(true);
            for (String place : wanted.keySet()) {
                String part = wanted.getString(place);
                if (part == null || part.isEmpty()) {
                    continue;
                }
                JSONObject def = GameTable.part("activity_table", "carData", "carDict").getJSONObject(part);
                refuseIf(def == null || !def.getJSONArray("posList").contains(place), "part does not fit there");
                used.put(part, used.getIntValue(part) + 1);
                JSONObject have = owned.getJSONObject(part);
                refuseIf(have == null || have.getIntValue("num") < used.getIntValue(part), "part not owned");
                clean.put(place, part);
            }
            node.put("battleCar", clean);
        });
    }
}
