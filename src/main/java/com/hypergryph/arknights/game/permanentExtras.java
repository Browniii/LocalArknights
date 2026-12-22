package com.hypergryph.arknights.game;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.function.CollabActivityHelper;
import com.hypergryph.arknights.core.function.GameTable;
import com.hypergryph.arknights.core.function.MissionHelper;
import com.hypergryph.arknights.core.function.SaveCall;
import com.hypergryph.arknights.core.function.StageExtras;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static com.hypergryph.arknights.core.function.CollabActivityHelper.ensureNode;
import static com.hypergryph.arknights.core.function.SaveCall.refuseIf;

/** Small requests of features that are always open: settings, squads of charms and traps, training camp and so on. */
@RestController
public class permanentExtras {

    private static final String JSON = "application/json;charset=UTF-8";

    /** the game's own order of voice languages */
    private static final List<String> VOICES = List.of("NONE", "JP", "CN_MANDARIN", "EN", "KR", "CN_TOPOLECT",
            "LINKAGE", "ITA", "GER", "RUS", "FRE", "SPA");

    // ---------------------------------------------------------------- settings

    @PostMapping(value = "/setting/perf/setLowPower", produces = JSON)
    public JSONObject setLowPower(@RequestHeader(value = "secret", required = false) String secret,
                                  @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            p.need("newValue");
            ensureNode(ensureNode(p.user, "setting"), "perf").put("lowPower", p.body.getIntValue("newValue") != 0);
        });
    }

    @PostMapping(value = "/setting/friendPrivate", produces = JSON)
    public JSONObject setFriendPrivate(@RequestHeader(value = "secret", required = false) String secret,
                                       @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            p.need("newValue");
            ensureNode(p.user, "setting").put("friendPrivate", p.body.getIntValue("newValue") != 0);
        });
    }

    @PostMapping(value = "/npcAudio/changeLan", produces = JSON)
    public JSONObject changeNpcVoice(@RequestHeader(value = "secret", required = false) String secret,
                                     @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            String id = p.need("id");
            String voice = p.need("voiceLan");
            if (voice.matches("\\d{1,2}") && Integer.parseInt(voice) < VOICES.size()) {
                voice = VOICES.get(Integer.parseInt(voice));
            }
            JSONObject npcs = ensureNode(p.user, "npcAudio");
            refuseIf(!npcs.containsKey(id) && !GameTable.part("charword_table", "voiceLangDict").containsKey(id),
                    "unknown character");
            refuseIf(!VOICES.contains(voice), "unknown language");
            ensureNode(npcs, id).put("npcShowAudioInfoFlag", voice);
        });
    }

    // ---------------------------------------------------------------- charms, traps, fireworks

    @PostMapping(value = "/charm/setSquad", produces = JSON)
    public JSONObject setCharmSquad(@RequestHeader(value = "secret", required = false) String secret,
                                    @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            JSONArray squad = p.body.getJSONArray("squad");
            refuseIf(squad == null, "missing squad");
            refuseIf(squad.size() > GameTable.get("gamedata_const").getIntValue("charmEquipCount"), "too many charms");
            JSONObject charm = ensureNode(p.user, "charm");
            JSONObject owned = ensureNode(charm, "charms");
            JSONObject used = new JSONObject();
            for (int i = 0; i < squad.size(); i++) {
                String id = squad.getString(i);
                used.put(String.valueOf(id), used.getIntValue(String.valueOf(id)) + 1);
                refuseIf(id == null || owned.getIntValue(id) < used.getIntValue(id), "charm not owned");
            }
            charm.put("squad", squad);
        });
    }

    @PostMapping(value = "/templateTrap/setTrapSquad", produces = JSON)
    public JSONObject setTrapSquad(@RequestHeader(value = "secret", required = false) String secret,
                                   @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            String domainId = p.need("trapDomainId");
            JSONArray squad = p.body.getJSONArray("trapSquad");
            JSONObject domains = ensureNode(ensureNode(p.user, "templateTrap"), "domains");
            JSONObject domain = domains.getJSONObject(domainId);
            JSONObject rules = GameTable.part("activity_table", "activityTraps", domainId).getJSONObject("trapConstData");
            refuseIf(domain == null || rules == null || squad == null, "unknown trap set");
            refuseIf(squad.size() > rules.getIntValue("trapMaximum"), "too many traps");
            refuseIf(squad.isEmpty() && rules.getBooleanValue("mustSelectTrap"), "a trap must be chosen");
            JSONObject traps = ensureNode(domain, "traps");
            for (int i = 0; i < squad.size(); i++) {
                refuseIf(squad.getString(i) == null || !traps.containsKey(squad.getString(i))
                        || squad.indexOf(squad.get(i)) != i, "trap not owned");
            }
            domain.put("squad", squad);
            p.reply.put("trapDomainId", domainId);
            p.reply.put("trapSquad", squad);
        });
    }

    @PostMapping(value = "/firework/changeAnimal", produces = JSON)
    public JSONObject changeFireworkAnimal(@RequestHeader(value = "secret", required = false) String secret,
                                           @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            String animal = p.need("animal");
            StageExtras.sync(p.user);
            JSONObject node = ensureNode(ensureNode(p.user, "firework"), "animal");
            refuseIf(ensureNode(node, "unlock").getIntValue(animal) == 0, "not unlocked");
            node.put("select", animal);
            p.reply.put("animal", animal);
        });
    }

    @PostMapping(value = "/firework/savePlateSlots", produces = JSON)
    public JSONObject saveFireworkPlates(@RequestHeader(value = "secret", required = false) String secret,
                                         @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            JSONArray slots = p.body.getJSONArray("slots");
            refuseIf(slots == null, "missing slots");
            StageExtras.sync(p.user);
            JSONObject plate = ensureNode(ensureNode(p.user, "firework"), "plate");
            JSONObject unlocked = ensureNode(plate, "unlock");
            JSONObject defs = GameTable.part("activity_table", "fireworkData", "plateData");
            JSONArray clean = new JSONArray();
            for (int i = 0; i < slots.size(); i++) {
                JSONObject slot = slots.getJSONObject(i);
                String id = slot == null ? null : slot.getString("id");
                JSONObject def = id == null ? null : defs.getJSONObject(id);
                refuseIf(def == null || unlocked.getIntValue(id) == 0, "not unlocked");
                int idx = slot.getIntValue("idx");
                refuseIf(idx < 0 || idx >= def.getJSONArray("plateContents").size(), "unknown direction");
                JSONObject one = new JSONObject(true);
                one.put("id", id);
                one.put("idx", idx);
                clean.add(one);
            }
            refuseIf(clean.size() > GameTable.part("activity_table", "fireworkData", "constData")
                    .getIntValue("maxFireworkNum"), "too many fireworks");
            plate.put("slots", clean);
        });
    }

    // ---------------------------------------------------------------- one-time rewards

    /** Counts a shared picture. None of these missions has a reward in the game's tables. */
    @PostMapping(value = "/share/confirmShareMission", produces = JSON)
    public JSONObject confirmShareMission(@RequestHeader(value = "secret", required = false) String secret,
                                          @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            String id = p.need("shareMissionId");
            refuseIf(!GameTable.part("mission_table", "crossAppShareMissions").containsKey(id), "unknown mission");
            JSONObject m = ensureNode(ensureNode(ensureNode(p.user, "share"), "shareMissions"), id);
            m.put("counter", m.getIntValue("counter") + 1);
            p.reply.put("items", new JSONArray());
        });
    }

    @PostMapping(value = "/user/recvLongTermCheckInReward", produces = JSON)
    public JSONObject longTermCheckInReward(@RequestHeader(value = "secret", required = false) String secret,
                                            @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            String groupId = p.need("groupId");
            JSONArray groups = GameTable.part("open_server_table", "longTermCheckInData").getJSONArray("groupList");
            JSONObject group = null;
            for (int i = 0; groups != null && i < groups.size(); i++) {
                if (groupId.equals(groups.getJSONObject(i).getString("groupId"))) {
                    group = groups.getJSONObject(i);
                }
            }
            refuseIf(group == null || group.getLongValue("startTs") > ArknightsApplication.getTimestamp(),
                    "unknown reward");
            JSONObject checkIn = ensureNode(p.user, "checkIn");
            JSONObject taken = ensureNode(checkIn, "longTermRecvRecord");
            refuseIf(taken.containsKey(groupId), "taken already");
            refuseIf(ensureNode(p.user, "status").getIntValue("level") < group.getIntValue("level"), "level too low");
            refuseIf(checkIn.getIntValue("showCount") < group.getIntValue("days"), "not enough check-ins");
            taken.put(groupId, 1);
            p.reply.put("rewards", p.give(group.getJSONArray("rewardList")));
        });
    }

    /** A private letter brings its operator to full potential and uses up that operator's tokens. */
    @PostMapping(value = "/depot/useFullPotentialItem", produces = JSON)
    public JSONObject useFullPotentialItem(@RequestHeader(value = "secret", required = false) String secret,
                                           @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            String itemId = p.need("itemId");
            JSONObject owners = GameTable.part("item_table", "fullPotentialCharacters");
            String charId = null;
            for (String id : owners.keySet()) {
                if (itemId.equals(owners.getJSONObject(id).getString("itemId"))) {
                    charId = id;
                }
            }
            refuseIf(charId == null, "not such an item");
            JSONObject chars = p.user.getJSONObject("troop").getJSONObject("chars");
            JSONObject chr = null;
            for (String inst : chars.keySet()) {
                if (charId.equals(chars.getJSONObject(inst).getString("charId"))) {
                    chr = chars.getJSONObject(inst);
                }
            }
            JSONObject def = ArknightsApplication.characterJson.getJSONObject(charId);
            refuseIf(chr == null || def == null, "operator not owned");
            int full = def.getJSONArray("potentialRanks").size();
            refuseIf(chr.getIntValue("potentialRank") >= full, "already at full potential");
            refuseIf(!spendOne(p.user, itemId), "item not owned");
            chr.put("potentialRank", full);
            JSONObject inventory = p.user.getJSONObject("inventory");
            String token = def.getString("potentialItemId");
            if (token != null && inventory.getIntValue(token) > 0) {
                inventory.put(token, 0);
            }
            MissionHelper.refreshGuideV3(p.user);
        });
    }

    /** Letters handed out before they were kept with the materials are among the consumables. */
    private static boolean spendOne(JSONObject user, String itemId) {
        JSONObject inventory = ensureNode(user, "inventory");
        if (inventory.getIntValue(itemId) > 0) {
            inventory.put(itemId, inventory.getIntValue(itemId) - 1);
            return true;
        }
        JSONObject consumable = user.getJSONObject("consumable");
        JSONObject slots = consumable == null ? null : consumable.getJSONObject(itemId);
        if (slots != null) {
            for (String slot : slots.keySet()) {
                JSONObject one = slots.getJSONObject(slot);
                if (one.getIntValue("count") > 0) {
                    one.put("count", one.getIntValue("count") - 1);
                    return true;
                }
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- training camp

    private static JSONObject camp() {
        return GameTable.part("story_review_meta_table", "trainingCampData");
    }

    @PostMapping(value = "/trainingGround/battleStart", produces = JSON)
    public JSONObject trainingStart(@RequestHeader(value = "secret", required = false) String secret,
                                    @RequestBody(required = false) JSONObject body) {
        return SaveCall.read(secret, body, p -> {
            String stageId = p.need("stageId");
            refuseIf(camp().getJSONObject("stageData") == null
                    || !camp().getJSONObject("stageData").containsKey(stageId), "unknown stage");
            refuseIf(!CollabActivityHelper.isStageCleared(p.user, camp().getJSONObject("consts")
                    .getString("unlockStageId")), "not open yet");
            p.reply.put("battleId", stageId);
        });
    }

    @PostMapping(value = "/trainingGround/battleFinish", produces = JSON)
    public JSONObject trainingFinish(@RequestHeader(value = "secret", required = false) String secret,
                                     @RequestBody(required = false) JSONObject body) {
        return SaveCall.run(secret, body, p -> {
            JSONObject battle = BattleReport.read(p);
            String stageId = battle.getString("battleId");
            JSONObject defs = camp().getJSONObject("stageData");
            refuseIf(stageId == null || defs == null || !defs.containsKey(stageId), "unknown stage");
            refuseIf(!CollabActivityHelper.isStageCleared(p.user, camp().getJSONObject("consts")
                    .getString("unlockStageId")), "not open yet");
            JSONObject st = ensureNode(ensureNode(ensureNode(p.user, "trainingGround"), "stages"), stageId);
            st.putIfAbsent("stageId", stageId);
            st.putIfAbsent("state", 0);
            st.putIfAbsent("rts", -1);
            JSONArray first = new JSONArray();
            int stars = battle.getIntValue("completeState");
            if (stars >= 2) {
                st.put("state", Math.max(st.getIntValue("state"), Math.min(stars, 3)));
                if (st.getLongValue("rts") <= 0) {
                    st.put("rts", ArknightsApplication.getTimestamp());
                    JSONArray reward = new JSONArray();
                    reward.add(camp().getJSONObject("consts").getJSONObject("rewardItem"));
                    first = p.give(reward);
                }
            }
            BattleReport.fill(p.reply);
            p.reply.put("firstRewards", first);
        });
    }
}
