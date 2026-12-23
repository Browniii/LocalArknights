package com.hypergryph.arknights;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.dao.userDao;
import com.hypergryph.arknights.core.work.processArray;
import com.hypergryph.arknights.core.pojo.Account;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping({"/admin"})
public class Admin {
    public Admin() {
    }

    /**
     * GM 发放一件物品。落库完全复用游戏自己的发奖代码（grantRewardList），所以游戏里能发的类型这里都能发，
     * 存的位置也一样：头像、主页主题、背景、名片、表情、贴纸、家具、蚀刻章……
     *
     * <p>以前这里是另一套手写判断，没写到的类型会"提示成功但什么都没发"，
     * 黄票/绿票还会写进演习券。
     *
     * @return null = 已发放；否则是失败原因
     */
    public static String GM_GiveItem(JSONObject user, String id, String type, int count, JSONArray items) {
        String kind = type == null ? "" : type.trim().toUpperCase(java.util.Locale.ROOT);
        if (id == null || id.isEmpty() || count <= 0) {
            return "物品 id 或数量不正确";
        }
        if (ArknightsApplication.checkCheckInItemType(kind) < 0) {
            return "不支持的物品类型: " + type;
        }
        if ("CHAR".equals(kind)) {
            items.addAll(processArray.grantChar(user, id, count));
            return null;
        }
        JSONObject reward = new JSONObject(true);
        reward.put("id", id);
        reward.put("type", kind);
        reward.put("count", count);
        JSONArray one = new JSONArray();
        one.add(reward);
        items.addAll(ArknightsApplication.grantRewardList(user, 0L, one));
        return null;
    }

    /**
     * 跳过新手教程（引导剧情全部已读 + 序章 0-1~0-11 通关）。玩家需要重新登录才生效。
     * POST /admin/account/skipTutorial?uid=10000004   Header: GMKey
     */
    @RequestMapping({"/account/skipTutorial"})
    public JSONObject skipTutorial(@RequestHeader(value = "GMKey", required = false) String GMKey, @RequestParam Long uid) {
        JSONObject result = new JSONObject(true);
        String expect = ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey");
        if (expect == null || !expect.equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        List<Account> accounts = userDao.queryAccountByUid(uid);
        if (accounts.size() != 1) {
            result.put("code", 404);
            result.put("msg", "account not found");
            return result;
        }
        JSONObject userData = JSONObject.parseObject(accounts.get(0).getUser());
        if (userData == null || userData.isEmpty()) {
            result.put("code", 409);
            result.put("msg", "this account has never logged in yet: log in once, then skip");
            return result;
        }
        int changed = com.hypergryph.arknights.core.function.TutorialSkip.apply(userData);
        userDao.setUserData(uid, userData);
        result.put("code", 200);
        result.put("changed", changed);
        result.put("msg", "tutorial skipped: log out and back in (or restart the game)");
        return result;
    }

    /** 集成战略：按点分路径读取已加载的 roguelike_topic_table（调试用） */
    /**
     * 热重载全部 JSON：config.json + data/excel/* + data/shop/* + data/battle/* + 券池
     * 用法：POST /admin/reload   Header: GMKey: <config.server.GMKey>
     * 不重启进程即可让改动后的表生效。
     */
    @RequestMapping({"/reload"})
    public JSONObject reload(@RequestHeader(value = "GMKey", required = false) String GMKey) {
        JSONObject result = new JSONObject(true);
        String expect = ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey");
        if (expect == null || !expect.equals(GMKey)) {
            result.put("result", 1);
            result.put("error", "GMKey 不正确");
            return result;
        }
        try {
            ArknightsApplication.reloadServerConfig();
            result.put("result", 0);
            result.put("costMs", ArknightsApplication.lastReloadMs);
            result.put("ts", ArknightsApplication.lastReloadTs);
            JSONObject counts = new JSONObject(true);
            counts.put("character", ArknightsApplication.characterJson == null ? 0 : ArknightsApplication.characterJson.size());
            counts.put("item", ArknightsApplication.itemTable == null ? 0 : ArknightsApplication.itemTable.size());
            counts.put("stage", ArknightsApplication.stageTable == null ? 0 : ArknightsApplication.stageTable.size());
            counts.put("skin", ArknightsApplication.skinTable == null ? 0 : ArknightsApplication.skinTable.size());
            counts.put("allProduct", ArknightsApplication.AllProductList == null ? 0
                    : ArknightsApplication.AllProductList.getJSONArray("productList") == null ? 0
                    : ArknightsApplication.AllProductList.getJSONArray("productList").size());
            counts.put("skinGood", ArknightsApplication.skinGoodList == null ? 0
                    : ArknightsApplication.skinGoodList.getJSONArray("goodList") == null ? 0
                    : ArknightsApplication.skinGoodList.getJSONArray("goodList").size());
            counts.put("cashGood", ArknightsApplication.CashGoodList == null ? 0 : ArknightsApplication.CashGoodList.size());
            counts.put("furniGood", ArknightsApplication.FurniGoodList == null ? 0
                    : ArknightsApplication.FurniGoodList.getJSONArray("goods") == null ? 0
                    : ArknightsApplication.FurniGoodList.getJSONArray("goods").size());
            counts.put("voucher", com.hypergryph.arknights.core.voucher.VoucherTable.size());
            result.put("counts", counts);
        } catch (Exception e) {
            result.put("result", 2);
            result.put("error", e.toString());
        }
        return result;
    }

    @RequestMapping({"/rogue/table"})
    public JSONObject rogueTable(@RequestHeader("GMKey") String GMKey, @RequestParam String path,
                                 @RequestParam(defaultValue = "3000") int maxLen) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            return result;
        }
        Object cur = ArknightsApplication.roguelikeTopicTable;
        java.util.List<String> missing = new java.util.ArrayList<>();
        if (cur != null) {
            for (String seg : path.split("\\.")) {
                if (seg.isEmpty()) {
                    continue;
                }
                if (!(cur instanceof JSONObject)) {
                    missing.add(seg);
                    cur = null;
                    break;
                }
                Object next = ((JSONObject) cur).get(seg);
                if (next == null) {
                    missing.add(seg);
                    cur = null;
                    break;
                }
                cur = next;
            }
        }
        result.put("code", 200);
        result.put("found", cur != null);
        result.put("missing", missing);
        if (cur != null) {
            String text = com.alibaba.fastjson.JSON.toJSONString(cur);
            result.put("length", text.length());
            result.put("value", text.length() > maxLen ? text.substring(0, maxLen) : text);
        }
        return result;
    }

    /** 集成战略：查询某账号当前一局（roguelike_run 表） */
    @RequestMapping({"/rogue/run"})
    public JSONObject rogueRun(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            return result;
        }
        JSONObject run = com.hypergryph.arknights.core.dao.RogueRunDao.load(uid);
        result.put("code", 200);
        result.put("run", run);
        return result;
    }

    /** 集成战略：按 seed 查询历史对局 */
    @RequestMapping({"/rogue/seed"})
    public JSONObject rogueSeed(@RequestHeader("GMKey") String GMKey, @RequestParam String seed) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            return result;
        }
        result.put("code", 200);
        result.put("runs", com.hypergryph.arknights.core.dao.RogueRunDao.findBySeed(seed));
        return result;
    }

    @RequestMapping({"/send/character"})
    public JSONObject character(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid, @RequestParam String charId) {
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            JSONObject result = new JSONObject(true);
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        } else {
            synchronized (ArknightsApplication.userLock(uid)) {
            List<Account> user = userDao.queryAccountByUid(uid);
            JSONObject UserSyncData;
            if (user.size() != 1) {
                UserSyncData = new JSONObject(true);
                UserSyncData.put("code", 404);
                UserSyncData.put("msg", "无法找到该玩家的存档");
                return UserSyncData;
            } else {
                UserSyncData = JSONObject.parseObject(((Account)user.get(0)).getUser());
                JSONArray items = new JSONArray();
                GM_GiveItem(UserSyncData, charId, "CHAR", 1, items);
                userDao.setUserData(uid, UserSyncData);
                JSONObject result = new JSONObject(true);
                result.put("code", 200);
                result.put("items", items);
                return result;
            }
            }
        }
    }

    @RequestMapping({"/send/item"})
    public JSONObject item(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid, @RequestParam String itemType, @RequestParam String itemId, @RequestParam int count) {
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            JSONObject result = new JSONObject(true);
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        } else {
            synchronized (ArknightsApplication.userLock(uid)) {
            List<Account> user = userDao.queryAccountByUid(uid);
            JSONObject UserSyncData;
            if (user.size() != 1) {
                UserSyncData = new JSONObject(true);
                UserSyncData.put("code", 404);
                UserSyncData.put("msg", "无法找到该玩家的存档");
                return UserSyncData;
            } else {
                UserSyncData = JSONObject.parseObject(((Account)user.get(0)).getUser());
                JSONArray items = new JSONArray();
                String problem = GM_GiveItem(UserSyncData, itemId, itemType, count, items);
                if (problem != null) {
                    JSONObject bad = new JSONObject(true);
                    bad.put("code", 400);
                    bad.put("msg", problem);
                    return bad;
                }
                userDao.setUserData(uid, UserSyncData);
                JSONObject result = new JSONObject(true);
                result.put("code", 200);
                result.put("items", items);
                return result;
            }
            }
        }
    }

    @RequestMapping({"/charBuild/changeLevel"})
    public JSONObject level(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid, @RequestParam String charId, @RequestParam int value) {
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            JSONObject result = new JSONObject(true);
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        } else {
            List<Account> Accounts = userDao.queryAccountByUid(uid);
            JSONObject UserSyncData;
            if (Accounts.size() != 1) {
                UserSyncData = new JSONObject(true);
                UserSyncData.put("code", 404);
                UserSyncData.put("msg", "无法找到该玩家的存档");
                return UserSyncData;
            } else {
                UserSyncData = JSONObject.parseObject(((Account)Accounts.get(0)).getUser());
                Iterator var7 = UserSyncData.getJSONObject("troop").getJSONObject("chars").entrySet().iterator();

                Map.Entry entry;
                JSONObject charData;
                do {
                    if (!var7.hasNext()) {
                        JSONObject result = new JSONObject(true);
                        result.put("code", 404);
                        result.put("msg", "该玩家尚未拥有 " + charId);
                        return result;
                    }

                    entry = (Map.Entry)var7.next();
                    charData = UserSyncData.getJSONObject("troop").getJSONObject("chars").getJSONObject(entry.getKey().toString());
                } while(!charData.getString("charId").equals(charId));

                charData.put("level", value);
                UserSyncData.getJSONObject("troop").getJSONObject("chars").put(entry.getKey().toString(), charData);
                userDao.setUserData(uid, UserSyncData);
                JSONObject result = new JSONObject(true);
                result.put("code", 200);
                result.put("msg", "已改变 " + charId + " 的等级为" + value);
                return result;
            }
        }
    }

    @RequestMapping({"/charBuild/changeFavorPoint"})
    public JSONObject favorPoint(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid, @RequestParam String charId, @RequestParam int value) {
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            JSONObject result = new JSONObject(true);
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        } else {
            List<Account> Accounts = userDao.queryAccountByUid(uid);
            JSONObject UserSyncData;
            if (Accounts.size() != 1) {
                UserSyncData = new JSONObject(true);
                UserSyncData.put("code", 404);
                UserSyncData.put("msg", "无法找到该玩家的存档");
                return UserSyncData;
            } else {
                UserSyncData = JSONObject.parseObject(((Account)Accounts.get(0)).getUser());
                Iterator var7 = UserSyncData.getJSONObject("troop").getJSONObject("chars").entrySet().iterator();

                Map.Entry entry;
                JSONObject charData;
                do {
                    if (!var7.hasNext()) {
                        JSONObject result = new JSONObject(true);
                        result.put("code", 404);
                        result.put("msg", "该玩家尚未拥有 " + charId);
                        return result;
                    }

                    entry = (Map.Entry)var7.next();
                    charData = UserSyncData.getJSONObject("troop").getJSONObject("chars").getJSONObject(entry.getKey().toString());
                } while(!charData.getString("charId").equals(charId));

                charData.put("favorPoint", value);
                UserSyncData.getJSONObject("troop").getJSONObject("chars").put(entry.getKey().toString(), charData);
                userDao.setUserData(uid, UserSyncData);
                JSONObject result = new JSONObject(true);
                result.put("code", 200);
                result.put("msg", "已改变 " + charId + " 的信赖为" + value);
                return result;
            }
        }
    }

    @RequestMapping({"/charBuild/changePotentialRank"})
    public JSONObject PotentialRank(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid, @RequestParam String charId, @RequestParam int value) {
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            JSONObject result = new JSONObject(true);
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        } else {
            List<Account> Accounts = userDao.queryAccountByUid(uid);
            JSONObject UserSyncData;
            if (Accounts.size() != 1) {
                UserSyncData = new JSONObject(true);
                UserSyncData.put("code", 404);
                UserSyncData.put("msg", "无法找到该玩家的存档");
                return UserSyncData;
            } else {
                UserSyncData = JSONObject.parseObject(((Account)Accounts.get(0)).getUser());
                Iterator var7 = UserSyncData.getJSONObject("troop").getJSONObject("chars").entrySet().iterator();

                Map.Entry entry;
                JSONObject charData;
                do {
                    if (!var7.hasNext()) {
                        JSONObject result = new JSONObject(true);
                        result.put("code", 404);
                        result.put("msg", "该玩家尚未拥有 " + charId);
                        return result;
                    }

                    entry = (Map.Entry)var7.next();
                    charData = UserSyncData.getJSONObject("troop").getJSONObject("chars").getJSONObject(entry.getKey().toString());
                } while(!charData.getString("charId").equals(charId));

                charData.put("potentialRank", value);
                UserSyncData.getJSONObject("troop").getJSONObject("chars").put(entry.getKey().toString(), charData);
                userDao.setUserData(uid, UserSyncData);
                JSONObject result = new JSONObject(true);
                result.put("code", 200);
                result.put("msg", "已改变 " + charId + " 的潜能为 " + value);
                return result;
            }
        }
    }

    @RequestMapping({"/charBuild/changeMainSkillLvl"})
    public JSONObject mainSkillLvl(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid, @RequestParam String charId, @RequestParam int value) {
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            JSONObject result = new JSONObject(true);
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        } else {
            List<Account> Accounts = userDao.queryAccountByUid(uid);
            JSONObject UserSyncData;
            if (Accounts.size() != 1) {
                UserSyncData = new JSONObject(true);
                UserSyncData.put("code", 404);
                UserSyncData.put("msg", "无法找到该玩家的存档");
                return UserSyncData;
            } else {
                UserSyncData = JSONObject.parseObject(((Account)Accounts.get(0)).getUser());
                Iterator var7 = UserSyncData.getJSONObject("troop").getJSONObject("chars").entrySet().iterator();

                Map.Entry entry;
                JSONObject charData;
                do {
                    if (!var7.hasNext()) {
                        JSONObject result = new JSONObject(true);
                        result.put("code", 404);
                        result.put("msg", "该玩家尚未拥有 " + charId);
                        return result;
                    }

                    entry = (Map.Entry)var7.next();
                    charData = UserSyncData.getJSONObject("troop").getJSONObject("chars").getJSONObject(entry.getKey().toString());
                } while(!charData.getString("charId").equals(charId));

                charData.put("mainSkillLvl", value);
                UserSyncData.getJSONObject("troop").getJSONObject("chars").put(entry.getKey().toString(), charData);
                userDao.setUserData(uid, UserSyncData);
                JSONObject result = new JSONObject(true);
                result.put("code", 200);
                result.put("msg", "已改变 " + charId + " 的技能等级为 " + value);
                return result;
            }
        }
    }

    @RequestMapping({"/charBuild/changeExp"})
    public JSONObject Exp(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid, @RequestParam String charId, @RequestParam int value) {
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            JSONObject result = new JSONObject(true);
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        } else {
            List<Account> Accounts = userDao.queryAccountByUid(uid);
            JSONObject UserSyncData;
            if (Accounts.size() != 1) {
                UserSyncData = new JSONObject(true);
                UserSyncData.put("code", 404);
                UserSyncData.put("msg", "无法找到该玩家的存档");
                return UserSyncData;
            } else {
                UserSyncData = JSONObject.parseObject(((Account)Accounts.get(0)).getUser());
                Iterator var7 = UserSyncData.getJSONObject("troop").getJSONObject("chars").entrySet().iterator();

                Map.Entry entry;
                JSONObject charData;
                do {
                    if (!var7.hasNext()) {
                        JSONObject result = new JSONObject(true);
                        result.put("code", 404);
                        result.put("msg", "该玩家尚未拥有 " + charId);
                        return result;
                    }

                    entry = (Map.Entry)var7.next();
                    charData = UserSyncData.getJSONObject("troop").getJSONObject("chars").getJSONObject(entry.getKey().toString());
                } while(!charData.getString("charId").equals(charId));

                charData.put("exp", value);
                UserSyncData.getJSONObject("troop").getJSONObject("chars").put(entry.getKey().toString(), charData);
                userDao.setUserData(uid, UserSyncData);
                JSONObject result = new JSONObject(true);
                result.put("code", 200);
                result.put("msg", "已改变 " + charId + " 的经验为 " + value);
                return result;
            }
        }
    }

    /**
     * 开发用：把某个槽位强制设成指定房间（跳过材料/建造流程）。
     * POST /admin/building/forceRoom?uid=10000001&slotId=slot_28&roomId=DORMITORY&level=1
     */
    /**
     * 强制清空留言板待领状态（消红点）：sp.thisWeek=0、lastShowTs=now、所有访客标记已领。
     * POST /admin/building/clearMessageBoard?uid=10000001
     */
    @RequestMapping({"/building/clearMessageBoard"})
    public JSONObject clearMessageBoard(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        List<Account> Accounts = userDao.queryAccountByUid(uid);
        if (Accounts.size() != 1) {
            result.put("code", 404);
            result.put("msg", "无法找到该玩家的存档");
            return result;
        }
        Account account = Accounts.get(0);
        JSONObject userData = JSONObject.parseObject(account.getUser());
        JSONObject rooms = userData.getJSONObject("building").getJSONObject("rooms");
        JSONObject bucket = rooms == null ? null : rooms.getJSONObject("MEETING");
        if (bucket == null || bucket.isEmpty()) {
            result.put("code", 404);
            result.put("msg", "没有会客室数据");
            return result;
        }
        long now = com.hypergryph.arknights.ArknightsApplication.getTimestamp();
        for (String slotId : bucket.keySet()) {
            JSONObject node = bucket.getJSONObject(slotId);
            if (node == null) continue;
            node.put("received", 0);
            JSONObject leave = node.getJSONObject("messageLeave");
            if (leave == null) {
                leave = new JSONObject(true);
                node.put("messageLeave", leave);
            }
            leave.put("lastVisitTs", now);
            leave.put("lastShowTs", now);
            leave.put("inUse", true);
            JSONObject sp = leave.getJSONObject("sp");
            if (sp == null) {
                sp = new JSONObject(true);
                sp.put("lastWeek", 0);
                sp.put("lastWeekSum", 0);
                leave.put("sp", sp);
            }
            sp.put("thisWeek", 0);
            sp.put("lastWeek", 0);
        }
        userDao.setUserData(account.getUid(), userData);
        try {
            com.hypergryph.arknights.core.dao.visitDao.markClaimed(account.getUid());
        } catch (Exception ignored) {
        }
        result.put("code", 200);
        result.put("msg", "留言板待领状态已清空 lastVisitTs=lastShowTs=" + now);
        return result;
    }

    /**
     * 手动修单个账号的剿灭关卡记录：只保留「该号真正解锁到的那一关」，
     * 其余 camp_* 条目删掉（之前一次性补 37 条会让客户端把剿灭全部显示成已解锁）。
     * POST /admin/account/fixCampaignStages?uid=10000001&keep=camp_01
     */
    @RequestMapping({"/account/fixCampaignStages"})
    public JSONObject fixCampaignStages(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid,
                                        @RequestParam(required = false, defaultValue = "camp_01") String keep) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        List<Account> Accounts = userDao.queryAccountByUid(uid);
        if (Accounts.size() != 1) {
            result.put("code", 404);
            result.put("msg", "无法找到该玩家的存档");
            return result;
        }
        Account account = Accounts.get(0);
        JSONObject userData = JSONObject.parseObject(account.getUser());

        JSONObject dungeon = userData.getJSONObject("dungeon");
        if (dungeon == null) {
            dungeon = new JSONObject(true);
            userData.put("dungeon", dungeon);
        }
        JSONObject stages = dungeon.getJSONObject("stages");
        if (stages == null) {
            stages = new JSONObject(true);
            dungeon.put("stages", stages);
        }
        // ① 删掉没打过（completeTimes=0 且 startTimes=0）且不在保留名单里的 camp_* 条目
        java.util.Set<String> keepSet = new java.util.HashSet<>();
        for (String s : keep.split(",")) {
            String t = s.trim();
            if (!t.isEmpty()) {
                keepSet.add(t);
            }
        }
        int removed = 0;
        for (String id : new java.util.ArrayList<>(stages.keySet())) {
            if (!id.startsWith("camp_") || keepSet.contains(id)) {
                continue;
            }
            JSONObject one = stages.getJSONObject(id);
            if (one == null) {
                continue;
            }
            if (one.getIntValue("completeTimes") == 0 && one.getIntValue("startTimes") == 0) {
                stages.remove(id);
                removed++;
            }
        }
        // ② 保留的关卡没有条目就补上（与官服 camp_01 字段一致）
        int added = 0;
        for (String id : keepSet) {
            if (stages.containsKey(id)) {
                continue;
            }
            JSONObject one = new JSONObject(true);
            one.put("stageId", id);
            one.put("completeTimes", 0);
            one.put("startTimes", 0);
            one.put("practiceTimes", 0);
            one.put("state", 0);
            one.put("hasBattleReplay", 0);
            stages.put(id, one);
            added++;
        }

        // ② mainStageProgress 按「已通关的最高主线关卡」推下一关（不能是 tr_08 这种教学关）
        int progressFixed = 0;
        JSONObject status = userData.getJSONObject("status");
        if (status != null) {
            java.util.List<String> cleared = new java.util.ArrayList<>();
            for (String id : stages.keySet()) {
                if (id.startsWith("main_") && id.indexOf('#') < 0
                        && stages.getJSONObject(id).getIntValue("state") == 3) {
                    cleared.add(id);
                }
            }
            java.util.Collections.sort(cleared);
            if (!cleared.isEmpty()) {
                String highest = cleared.get(cleared.size() - 1);
                String next = highest;
                try {
                    String path = System.getProperty("user.dir") + "/data/excel/stage_table.json";
                    JSONObject table = JSONObject.parseObject(new String(
                            java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(path)),
                            java.nio.charset.StandardCharsets.UTF_8)).getJSONObject("stages");
                    java.util.List<String> allMain = new java.util.ArrayList<>();
                    for (String id : table.keySet()) {
                        if (id.startsWith("main_") && id.indexOf('#') < 0) {
                            allMain.add(id);
                        }
                    }
                    java.util.Collections.sort(allMain);
                    int idx = allMain.indexOf(highest);
                    if (idx >= 0 && idx + 1 < allMain.size()) {
                        next = allMain.get(idx + 1);
                    }
                } catch (Exception e) {
                    ArknightsApplication.LOGGER.warn("[GM] 读取 stage_table 失败: " + e.toString());
                }
                String msp = status.getString("mainStageProgress");
                if (msp == null || !msp.equals(next)) {
                    status.put("mainStageProgress", next);
                    progressFixed = 1;
                }
            }
        }

        // ③ campaignsV2 补齐成官服模板
        int campaignFixed = com.hypergryph.arknights.core.work.processArray.repairCampaignsV2(userData);

        userDao.setUserData(account.getUid(), userData);
        result.put("code", 200);
        result.put("msg", "uid " + uid + " 已修复：补剿灭关卡 " + added + " 条，mainStageProgress "
                + progressFixed + " 处，剿灭结构 " + campaignFixed + " 处");
        return result;
    }

    /**
     * 重置某个剿灭关的击杀记录与破关奖励领取状态（测试用）。
     * POST /admin/campaign/resetReward?uid=10000001&stage=camp_01
     */
    @RequestMapping({"/campaign/resetReward"})
    public JSONObject resetCampaignReward(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid,
                                          @RequestParam String stage) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        List<Account> Accounts = userDao.queryAccountByUid(uid);
        if (Accounts.size() != 1) {
            result.put("code", 404);
            result.put("msg", "无法找到该玩家的存档");
            return result;
        }
        Account account = Accounts.get(0);
        JSONObject userData = JSONObject.parseObject(account.getUser());
        JSONObject camp = userData.getJSONObject("campaignsV2");
        JSONObject inst = camp == null ? null
                : camp.getJSONObject("instances") == null ? null
                : camp.getJSONObject("instances").getJSONObject(stage);
        if (inst == null) {
            result.put("code", 404);
            result.put("msg", "该账号没有 " + stage + " 的剿灭记录");
            return result;
        }
        inst.put("maxKills", 0);
        com.alibaba.fastjson.JSONArray rs = new com.alibaba.fastjson.JSONArray();
        for (int i = 0; i < 8; i++) {
            rs.add(0);
        }
        inst.put("rewardStatus", rs);
        userDao.setUserData(account.getUid(), userData);
        result.put("code", 200);
        result.put("msg", uid + " 的 " + stage + " 已重置（maxKills=0，rewardStatus 全 0）");
        return result;
    }

    /**
     * 手动跑一次剿灭解锁判定（按 stage_table 的 unlockCondition），用于已有存档。
     * POST /admin/campaign/syncUnlock?uid=10000001
     */
    @RequestMapping({"/campaign/syncUnlock"})
    public JSONObject syncCampaignUnlock(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid,
                                         @RequestParam(required = false, defaultValue = "false") Boolean prune) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        List<Account> Accounts = userDao.queryAccountByUid(uid);
        if (Accounts.size() != 1) {
            result.put("code", 404);
            result.put("msg", "无法找到该玩家的存档");
            return result;
        }
        Account account = Accounts.get(0);
        JSONObject userData = JSONObject.parseObject(account.getUser());
        int removed = 0;
        if (Boolean.TRUE.equals(prune)) {
            // 先把「没打过又不满足解锁条件」的 camp_* 清掉，再按条件重新解锁
            JSONObject stages = userData.getJSONObject("dungeon").getJSONObject("stages");
            for (String id : new java.util.ArrayList<>(stages.keySet())) {
                if (!id.startsWith("camp_")) {
                    continue;
                }
                JSONObject one = stages.getJSONObject(id);
                if (one.getIntValue("completeTimes") == 0 && one.getIntValue("startTimes") == 0) {
                    stages.remove(id);
                    removed++;
                }
            }
        }
        int added = com.hypergryph.arknights.game.quest.unlockCampaignByConditions(userData, null, null);
        added += com.hypergryph.arknights.game.quest.unlockCampaignStages(userData, null, null);
        // 永久剿灭（camp_01/02/03）由主表 stage.json 的 sub/star/next 链决定，这里一并重算
        int mainAdded = com.hypergryph.arknights.game.quest.applyStageUnlocks(userData);
        userDao.setUserData(account.getUid(), userData);
        JSONObject stages = userData.getJSONObject("dungeon").getJSONObject("stages");
        java.util.List<String> camp = new java.util.ArrayList<>();
        for (String id : stages.keySet()) {
            if (id.startsWith("camp_")) {
                camp.add(id);
            }
        }
        java.util.Collections.sort(camp);
        result.put("code", 200);
        result.put("msg", "uid " + uid + " 清理 " + removed + " 张、campaignStages 解锁 " + added
                + " 张、主表链解锁 " + mainAdded + " 张，当前共 " + camp.size() + " 张");
        result.put("campaignStages", camp);
        return result;
    }

    /**
     * 立刻重置某类任务（DAILY/WEEKLY），用于验证重置逻辑。
     * POST /admin/mission/resetNow?uid=10000001&type=WEEKLY
     */
    @RequestMapping({"/mission/resetNow"})
    public JSONObject resetMissionNow(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid,
                                      @RequestParam(required = false, defaultValue = "DAILY") String type) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        List<Account> Accounts = userDao.queryAccountByUid(uid);
        if (Accounts.size() != 1) {
            result.put("code", 404);
            result.put("msg", "无法找到该玩家的存档");
            return result;
        }
        Account account = Accounts.get(0);
        JSONObject userData = JSONObject.parseObject(account.getUser());
        com.hypergryph.arknights.core.function.MissionHelper.forceResetGroup(userData, type);
        userDao.setUserData(account.getUid(), userData);
        JSONObject bucket = userData.getJSONObject("mission").getJSONObject("missions").getJSONObject(type);
        java.util.Map<Integer, Integer> dist = new java.util.TreeMap<>();
        if (bucket != null) {
            for (String id : bucket.keySet()) {
                int s = bucket.getJSONObject(id).getIntValue("state");
                dist.merge(s, 1, Integer::sum);
            }
        }
        result.put("code", 200);
        result.put("msg", uid + " 的 " + type + " 已重置");
        result.put("stateDistribution", dist);
        return result;
    }

    /**
     * 重建某个账号的 V3 见习任务（清掉测试残留的已领取记录，按条件重新解锁）。
     * POST /admin/opv3/resetGuideV3?uid=10000001
     */
    @RequestMapping({"/opv3/resetGuideV3"})
    public JSONObject opv3ResetGuide(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        List<Account> Accounts = userDao.queryAccountByUid(uid);
        if (Accounts.size() != 1) {
            result.put("code", 404);
            result.put("msg", "无法找到该玩家的存档");
            return result;
        }
        Account account = Accounts.get(0);
        JSONObject userData = JSONObject.parseObject(account.getUser());
        JSONObject mission = userData.getJSONObject("mission");
        if (mission != null && mission.getJSONObject("missions") != null) {
            mission.getJSONObject("missions").remove("GUIDE_V3");
        }
        com.hypergryph.arknights.core.function.MissionHelper.ensureGuideV3(userData);
        com.hypergryph.arknights.core.function.MissionHelper.refreshGuideV3(userData);
        userDao.setUserData(account.getUid(), userData);
        JSONObject bucket = userData.getJSONObject("mission").getJSONObject("missions").getJSONObject("GUIDE_V3");
        int locked = 0, doing = 0, claimed = 0;
        for (String id : bucket.keySet()) {
            int s = bucket.getJSONObject(id).getIntValue("state");
            if (s == 1) locked++; else if (s == 2) doing++; else if (s == 3) claimed++;
        }
        result.put("code", 200);
        result.put("total", bucket.size());
        result.put("locked", locked);
        result.put("inProgress", doing);
        result.put("claimed", claimed);
        return result;
    }
    /**
     * 测试用：把某个账号的 V3 节点整个删掉（验证 syncData 自愈补齐）。
     * POST /admin/opv3/strip?uid=10000000
     */
    @RequestMapping({"/opv3/strip"})
    public JSONObject opv3Strip(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        List<Account> Accounts = userDao.queryAccountByUid(uid);
        if (Accounts.size() != 1) {
            result.put("code", 404);
            result.put("msg", "无法找到该玩家的存档");
            return result;
        }
        Account account = Accounts.get(0);
        JSONObject userData = JSONObject.parseObject(account.getUser());
        userData.remove("openServerV3");
        JSONObject mission = userData.getJSONObject("mission");
        if (mission != null && mission.getJSONObject("missions") != null) {
            mission.getJSONObject("missions").remove("GUIDE_V3");
        }
        userDao.setUserData(account.getUid(), userData);
        result.put("code", 200);
        result.put("msg", "已删除 openServerV3 + GUIDE_V3");
        return result;
    }
    /**
     * 模拟「新的一天登录」：跑一次 V3 签到解锁 + 见习任务刷新。
     * POST /admin/opv3/tick?uid=10000001
     */
    @RequestMapping({"/opv3/tick"})
    public JSONObject opv3Tick(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        List<Account> Accounts = userDao.queryAccountByUid(uid);
        if (Accounts.size() != 1) {
            result.put("code", 404);
            result.put("msg", "无法找到该玩家的存档");
            return result;
        }
        Account account = Accounts.get(0);
        JSONObject userData = JSONObject.parseObject(account.getUser());
        boolean a = com.hypergryph.arknights.core.function.MissionHelper.dailyCheckInV3(userData);
        boolean b = com.hypergryph.arknights.core.function.MissionHelper.refreshGuideV3(userData);
        if (a || b) {
            userDao.setUserData(account.getUid(), userData);
        }
        JSONObject v3 = userData.getJSONObject("openServerV3");
        result.put("code", 200);
        result.put("checkInUnlocked", a);
        result.put("guideV3Refreshed", b);
        result.put("history", v3 == null ? null : v3.getJSONObject("checkIn").getJSONArray("history"));
        result.put("milestone", v3 == null ? null : v3.getJSONObject("mission").getJSONObject("milestone"));
        return result;
    }
    /**
     * 给某个账号加任务点数（测试点数里程碑兑换用）。
     * POST /admin/mission/addPoint?uid=10000001&type=DAILY&n=20
     */
    @RequestMapping({"/mission/addPoint"})
    public JSONObject addMissionPoint(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid,
                                      @RequestParam(required = false, defaultValue = "DAILY") String type,
                                      @RequestParam(required = false, defaultValue = "10") int n) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        List<Account> Accounts = userDao.queryAccountByUid(uid);
        if (Accounts.size() != 1) {
            result.put("code", 404);
            result.put("msg", "无法找到该玩家的存档");
            return result;
        }
        Account account = Accounts.get(0);
        JSONObject userData = JSONObject.parseObject(account.getUser());
        JSONObject mr = userData.getJSONObject("mission").getJSONObject("missionRewards");
        String key = "DAILY".equals(type) ? "dailyPoint" : "weeklyPoint";
        mr.put(key, mr.getIntValue(key) + n);
        userDao.setUserData(account.getUid(), userData);
        result.put("code", 200);
        result.put("msg", uid + " " + key + " +" + n + " → " + mr.getIntValue(key));
        return result;
    }

    /**
     * 查看/清空 account.assistCharList 列（验证助战自愈用）。
     * POST /admin/social/assistColumn?uid=10000001&clear=true
     */
    @RequestMapping({"/social/assistColumn"})
    public JSONObject assistColumn(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid,
                                   @RequestParam(required = false, defaultValue = "false") boolean clear) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        try {
            java.util.List<com.hypergryph.arknights.core.pojo.UserInfo> infos = userDao.queryUserInfo(uid);
            String current = infos == null || infos.isEmpty() ? null : infos.get(0).getAssistCharList();
            result.put("code", 200);
            result.put("assistCharList", current);
            if (clear) {
                userDao.setAssistCharListData(uid, new JSONObject(true));
                result.put("msg", "已清空，下一次 syncData 会触发自愈");
            }
            return result;
        } catch (Exception e) {
            result.put("code", 500);
            result.put("msg", e.toString());
            return result;
        }
    }

    /**
     * 把剿灭的 lastRefreshTs 往前推 N 天，用来测周刷新。
     * POST /admin/campaign/ageWeek?uid=10000001&days=8
     */
    @RequestMapping({"/campaign/ageWeek"})
    public JSONObject ageCampaignWeek(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid,
                                      @RequestParam(required = false, defaultValue = "8") int days) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        List<Account> Accounts = userDao.queryAccountByUid(uid);
        if (Accounts.size() != 1) {
            result.put("code", 404);
            result.put("msg", "无法找到该玩家的存档");
            return result;
        }
        Account account = Accounts.get(0);
        JSONObject userData = JSONObject.parseObject(account.getUser());
        JSONObject camp = userData.getJSONObject("campaignsV2");
        if (camp == null) {
            result.put("code", 404);
            result.put("msg", "该账号没有 campaignsV2 数据");
            return result;
        }
        long old = camp.getLongValue("lastRefreshTs");
        long nu = old - (long) days * 86400L;
        camp.put("lastRefreshTs", nu);
        userDao.setUserData(account.getUid(), userData);
        result.put("code", 200);
        result.put("msg", "lastRefreshTs 从 " + old + " 减到 " + nu + "（-" + days + " 天）");
        return result;
    }

    /**
     * 重置本周剿灭合成玉进度（把 currentFee 清零、上限回 1200），测试用。
     * POST /admin/campaign/resetWeek?uid=10000001
     */
    @RequestMapping({"/campaign/resetWeek"})
    public JSONObject resetCampaignWeek(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        List<Account> Accounts = userDao.queryAccountByUid(uid);
        if (Accounts.size() != 1) {
            result.put("code", 404);
            result.put("msg", "无法找到该玩家的存档");
            return result;
        }
        Account account = Accounts.get(0);
        JSONObject userData = JSONObject.parseObject(account.getUser());
        JSONObject camp = userData.getJSONObject("campaignsV2");
        if (camp == null) {
            result.put("code", 404);
            result.put("msg", "该账号没有 campaignsV2 数据");
            return result;
        }
        camp.put("campaignCurrentFee", 0);
        camp.put("campaignTotalFee", 1200);
        userDao.setUserData(account.getUid(), userData);
        result.put("code", 200);
        result.put("msg", uid + " 本周剿灭进度已清零（0 / 1200）");
        return result;
    }

    /**
     * 标记主线关卡通关（用于验证剿灭解锁规则）。
     * 1-5 解锁常驻剿灭，2-8 解锁轮换/训练场。
     * POST /admin/campaign/unlock?uid=10000000&stage=main_01-05
     */
    @RequestMapping({"/campaign/unlock"})
    public JSONObject unlockCampaign(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid,
                                     @RequestParam(required = false, defaultValue = "main_01-05") String stage) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        List<Account> Accounts = userDao.queryAccountByUid(uid);
        if (Accounts.size() != 1) {
            result.put("code", 404);
            result.put("msg", "无法找到该玩家的存档");
            return result;
        }
        Account account = Accounts.get(0);
        JSONObject userData = JSONObject.parseObject(account.getUser());
        // 阶段记录在 user.dungeon.stages（不是 user.stage）
        JSONObject dungeon = userData.getJSONObject("dungeon");
        if (dungeon == null) {
            dungeon = new JSONObject(true);
            userData.put("dungeon", dungeon);
        }
        JSONObject stageMap = dungeon.getJSONObject("stages");
        if (stageMap == null) {
            stageMap = new JSONObject(true);
            dungeon.put("stages", stageMap);
        }
        JSONObject one = new JSONObject(true);
        one.put("stageId", stage);
        one.put("completeTimes", 1);
        one.put("startTimes", 1);
        one.put("practiceTimes", 0);
        one.put("state", 3);
        one.put("hasBattleReplay", 0);
        stageMap.put(stage, one);
        userDao.setUserData(account.getUid(), userData);
        result.put("code", 200);
        result.put("msg", "已标记 " + stage + " 通关（写入 dungeon.stages，state=3）");
        return result;
    }

    /**
     * 把会客室 lastUpdateTime 往前推 N 小时（测试自动收集线索用）。
     * POST /admin/building/fastForward?uid=10000001&hours=20
     */
    @RequestMapping({"/building/fastForward"})
    public JSONObject fastForward(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid,
                                  @RequestParam(required = false, defaultValue = "20") Integer hours) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        List<Account> Accounts = userDao.queryAccountByUid(uid);
        if (Accounts.size() != 1) {
            result.put("code", 404);
            result.put("msg", "无法找到该玩家的存档");
            return result;
        }
        Account account = Accounts.get(0);
        JSONObject userData = JSONObject.parseObject(account.getUser());
        JSONObject rooms = userData.getJSONObject("building").getJSONObject("rooms");
        long back = (long) (hours == null ? 20 : hours) * 3600L;
        int n = 0;
        for (String type : new String[]{"MEETING", "MANUFACTURE", "TRADING"}) {
            JSONObject bucket = rooms == null ? null : rooms.getJSONObject(type);
            if (bucket == null) continue;
            for (String slotId : bucket.keySet()) {
                JSONObject node = bucket.getJSONObject(slotId);
                if (node == null) continue;
                long last = node.getLongValue("lastUpdateTime");
                if (last > 0) {
                    node.put("lastUpdateTime", last - back);
                    n++;
                }
            }
        }
        userDao.setUserData(account.getUid(), userData);
        result.put("code", 200);
        result.put("msg", "已把 " + n + " 个房间的 lastUpdateTime 往前推 " + hours + " 小时");
        return result;
    }

    /**
     * 把留言板 lastUpdateSpTs 往前推 N 天（测试「自然周翻转」用）。
     * POST /admin/building/shiftSpWeek?uid=10000001&days=8
     */
    @RequestMapping({"/building/shiftSpWeek"})
    public JSONObject shiftSpWeek(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid,
                                  @RequestParam(required = false, defaultValue = "8") Integer days) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        List<Account> Accounts = userDao.queryAccountByUid(uid);
        if (Accounts.size() != 1) {
            result.put("code", 404);
            result.put("msg", "无法找到该玩家的存档");
            return result;
        }
        Account account = Accounts.get(0);
        JSONObject userData = JSONObject.parseObject(account.getUser());
        JSONObject rooms = userData.getJSONObject("building").getJSONObject("rooms");
        JSONObject bucket = rooms == null ? null : rooms.getJSONObject("MEETING");
        if (bucket == null || bucket.isEmpty()) {
            result.put("code", 404);
            result.put("msg", "没有会客室数据");
            return result;
        }
        long now = com.hypergryph.arknights.ArknightsApplication.getTimestamp();
        int n = 0;
        for (String slotId : bucket.keySet()) {
            JSONObject node = bucket.getJSONObject(slotId);
            if (node == null) continue;
            JSONObject leave = node.getJSONObject("messageLeave");
            if (leave == null) continue;
            leave.put("lastUpdateSpTs", now - (long) (days == null ? 8 : days) * 86400L);
            n++;
        }
        userDao.setUserData(account.getUid(), userData);
        result.put("code", 200);
        result.put("msg", "已把 " + n + " 个会客室的 lastUpdateSpTs 往前推 " + days + " 天");
        return result;
    }

    /**
     * 造访客记录（测试多访客用）。
     * POST /admin/building/fakeVisit?host=10000001&visitor=10000009&nick=测试&count=1
     */
    @RequestMapping({"/building/fakeVisit"})
    public JSONObject fakeVisit(@RequestHeader("GMKey") String GMKey,
                                @RequestParam Long host,
                                @RequestParam Long visitor,
                                @RequestParam(required = false, defaultValue = "访客") String nick,
                                @RequestParam(required = false, defaultValue = "1") Integer count) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        long now = com.hypergryph.arknights.ArknightsApplication.getTimestamp();
        int n = Math.max(1, count == null ? 1 : count);
        for (int i = 0; i < n; i++) {
            com.hypergryph.arknights.core.dao.visitDao.addVisit(host, visitor + i, nick + (n > 1 ? (i + 1) : ""),
                    "0000", 1, "avatar_def_10", now - i);
        }
        // 同步模拟真实访问对宿主留言板的影响：lastVisitTs=now、sp.thisWeek += 30*n
        List<Account> hosts = userDao.queryAccountByUid(host);
        if (hosts.size() == 1) {
            Account hostAcc = hosts.get(0);
            JSONObject hostData = JSONObject.parseObject(hostAcc.getUser());
            JSONObject rooms = hostData.getJSONObject("building").getJSONObject("rooms");
            JSONObject bucket = rooms == null ? null : rooms.getJSONObject("MEETING");
            if (bucket != null) {
                for (String slotId : bucket.keySet()) {
                    JSONObject node = bucket.getJSONObject(slotId);
                    if (node == null) continue;
                    JSONObject leave = node.getJSONObject("messageLeave");
                    if (leave == null) {
                        leave = new JSONObject(true);
                        leave.put("inUse", true);
                        leave.put("lastShowTs", 0);
                        leave.put("lastUpdateSpTs", now);
                        node.put("messageLeave", leave);
                    }
                    leave.put("lastVisitTs", now);
                    JSONObject sp = leave.getJSONObject("sp");
                    if (sp == null) {
                        sp = new JSONObject(true);
                        sp.put("lastWeek", 0);
                        sp.put("lastWeekSum", 0);
                        leave.put("sp", sp);
                    }
                    sp.put("thisWeek", sp.getIntValue("thisWeek") + 30 * n);
                }
            }
            userDao.setUserData(hostAcc.getUid(), hostData);
        }
        result.put("code", 200);
        result.put("msg", "已写入 " + n + " 条访客记录 host=" + host + "（并点亮留言板）");
        return result;
    }

    /**
     * 会客室：把库存里「阵营重复/板上已有」的线索重掷成缺少的阵营，方便测试一键放置。
     * POST /admin/building/rerollClues?uid=10000001
     */
    @RequestMapping({"/building/rerollClues"})
    public JSONObject rerollClues(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        List<Account> Accounts = userDao.queryAccountByUid(uid);
        if (Accounts.size() != 1) {
            result.put("code", 404);
            result.put("msg", "无法找到该玩家的存档");
            return result;
        }
        Account account = Accounts.get(0);
        JSONObject userData = JSONObject.parseObject(account.getUser());
        JSONObject rooms = userData.getJSONObject("building").getJSONObject("rooms");
        JSONObject bucket = rooms == null ? null : rooms.getJSONObject("MEETING");
        if (bucket == null || bucket.isEmpty()) {
            result.put("code", 404);
            result.put("msg", "没有会客室数据");
            return result;
        }
        String[] all = {"RHINE", "PENGUIN", "BLACKSTEEL", "URSUS", "GLASGOW", "KJERAG", "RHODES"};
        int changed = 0;
        for (String slotId : bucket.keySet()) {
            JSONObject node = bucket.getJSONObject(slotId);
            if (node == null) continue;
            JSONObject board = node.getJSONObject("board");
            JSONArray stock = node.getJSONArray("ownStock");
            if (stock == null) continue;
            // 标记板上和库存里已用掉的阵营
            java.util.Set<String> used = new java.util.HashSet<>();
            if (board != null) {
                used.addAll(board.keySet());
            }
            for (int i = 0; i < stock.size(); i++) {
                JSONObject c = stock.getJSONObject(i);
                if (c == null || c.getIntValue("inUse") == 1) continue;
                String t = c.getString("type");
                if (t != null && !used.contains(t)) {
                    used.add(t);
                    continue;
                }
                // 阵营重复 → 换一个还没用的
                for (String f : all) {
                    if (!used.contains(f)) {
                        c.put("type", f);
                        c.put("id", String.valueOf(account.getUid()) + "#" + (i + 1) + "#"
                                + com.hypergryph.arknights.ArknightsApplication.getTimestamp());
                        used.add(f);
                        changed++;
                        break;
                    }
                }
            }
        }
        userDao.setUserData(account.getUid(), userData);
        result.put("code", 200);
        result.put("msg", "重掷了 " + changed + " 条重复阵营的线索");
        return result;
    }

    /**
     * 会客室：重置每日线索产出（把 clueProduceTs 清零、dailyReward 清空），下次 sync 会重新产出待领线索。
     * POST /admin/building/resetDailyClue?uid=10000001
     */
    @RequestMapping({"/building/resetDailyClue"})
    public JSONObject resetDailyClue(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        List<Account> Accounts = userDao.queryAccountByUid(uid);
        if (Accounts.size() != 1) {
            result.put("code", 404);
            result.put("msg", "无法找到该玩家的存档");
            return result;
        }
        Account account = Accounts.get(0);
        JSONObject userData = JSONObject.parseObject(account.getUser());
        JSONObject rooms = userData.getJSONObject("building").getJSONObject("rooms");
        JSONObject bucket = rooms == null ? null : rooms.getJSONObject("MEETING");
        if (bucket == null || bucket.isEmpty()) {
            result.put("code", 404);
            result.put("msg", "没有会客室数据");
            return result;
        }
        int n = 0;
        for (String slotId : bucket.keySet()) {
            JSONObject node = bucket.getJSONObject(slotId);
            if (node == null) continue;
            node.put("clueProduceTs", 0L);
            node.put("dailyReward", null);
            n++;
        }
        userDao.setUserData(account.getUid(), userData);
        result.put("code", 200);
        result.put("msg", "已重置 " + n + " 个会客室的每日线索");
        return result;
    }

    /**
     * 会客室线索交流：直接把倒计时清零（测领取用）。
     * POST /admin/building/finishClueExchange?uid=10000001
     */
    @RequestMapping({"/building/finishClueExchange"})
    public JSONObject finishClueExchange(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        List<Account> Accounts = userDao.queryAccountByUid(uid);
        if (Accounts.size() != 1) {
            result.put("code", 404);
            result.put("msg", "无法找到该玩家的存档");
            return result;
        }
        Account account = Accounts.get(0);
        JSONObject userData = JSONObject.parseObject(account.getUser());
        JSONObject rooms = userData.getJSONObject("building").getJSONObject("rooms");
        JSONObject bucket = rooms == null ? null : rooms.getJSONObject("MEETING");
        if (bucket == null || bucket.isEmpty()) {
            result.put("code", 404);
            result.put("msg", "没有会客室数据");
            return result;
        }
        long now = com.hypergryph.arknights.ArknightsApplication.getTimestamp();
        int n = 0;
        for (String slotId : bucket.keySet()) {
            JSONObject node = bucket.getJSONObject(slotId);
            if (node == null) continue;
            node.put("processPoint", 0);
            node.put("completeWorkTime", now);
            node.put("lastUpdateTime", now);
            node.put("clueExchangeReady", true);
            JSONObject infoShare = node.getJSONObject("infoShare");
            if (infoShare == null) {
                infoShare = new JSONObject(true);
                infoShare.put("reward", 0);
                node.put("infoShare", infoShare);
            }
            infoShare.put("ts", now - 1);
            n++;
        }
        userDao.setUserData(account.getUid(), userData);
        result.put("code", 200);
        result.put("msg", "已把 " + n + " 个会客室的线索交流倒计时清零");
        return result;
    }

    /**
     * 拆房间（测试/救急用）：把槽位恢复成「未建造」。
     * POST /admin/building/removeRoom?uid=10000001&slotId=slot_13
     * 效果：删 roomSlots[slotId] 与 rooms[roomType][slotId]，并把里面驻扎的干员解绑。
     */
    @RequestMapping({"/building/removeRoom"})
    public JSONObject removeRoom(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid,
                                 @RequestParam String slotId) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        List<Account> Accounts = userDao.queryAccountByUid(uid);
        if (Accounts.size() != 1) {
            result.put("code", 404);
            result.put("msg", "无法找到该玩家的存档");
            return result;
        }
        Account account = Accounts.get(0);
        JSONObject userData = JSONObject.parseObject(account.getUser());
        JSONObject building = userData.getJSONObject("building");
        JSONObject slots = building.getJSONObject("roomSlots");
        JSONObject slot = slots == null ? null : slots.getJSONObject(slotId);
        if (slot == null) {
            result.put("code", 404);
            result.put("msg", "槽位不存在或已拆: " + slotId);
            return result;
        }
        String roomId = slot.getString("roomId");

        // 解绑驻扎干员
        JSONArray ids = slot.getJSONArray("charInstIds");
        JSONObject bchars = building.getJSONObject("chars");
        if (ids != null && bchars != null) {
            for (int i = 0; i < ids.size(); i++) {
                Integer v = ids.getInteger(i);
                if (v == null || v <= 0) {
                    continue;
                }
                JSONObject c = bchars.getJSONObject(String.valueOf(v));
                if (c != null) {
                    c.put("roomSlotId", "");
                    c.put("index", -1);
                    c.put("changeScale", 0);
                }
            }
        }
        // 删房间节点
        JSONObject rooms = building.getJSONObject("rooms");
        JSONObject bucket = rooms == null ? null : rooms.getJSONObject(roomId);
        if (bucket != null) {
            bucket.remove(slotId);
            if (bucket.isEmpty()) {
                rooms.remove(roomId);
            }
        }
        slots.remove(slotId);

        userDao.setUserData(account.getUid(), userData);
        result.put("code", 200);
        result.put("msg", "已拆掉 " + slotId + "（" + roomId + "）");
        result.put("roomId", roomId);
        return result;
    }

    /** 满级生产房的工位数：发电站 1、制造站 3、贸易站 3。 */
    private static int productionWorkers(String roomId) {
        return "POWER".equals(roomId) ? 1 : 3;
    }

    /**
     * 把所有已建成的生产房（发电站 POWER / 制造站 MANUFACTURE / 贸易站 TRADING）重排为
     * 「每层 发电-制造-贸易」并设为满级（3 级）。按槽位编号升序排列后，以 POWER→MANUFACTURE→TRADING
     * 循环分配——槽号天然按层分组（5,6,7 | 14,15,16 | 24,25,26），所以每层正好排成发电-制造-贸易。
     *
     * <p>复用玩家已有的同类型房间数据（不够时按同类型模板补齐），解绑这些槽里原来的驻员。
     * 纯数据重排，不新建槽位。返回每个槽的最终类型；无生产房或缺模板时返回 {@code null}。
     */
    static String rearrangeProductionLayout(JSONObject building) {
        if (building == null) {
            return null;
        }
        JSONObject slots = building.getJSONObject("roomSlots");
        JSONObject rooms = building.getJSONObject("rooms");
        JSONObject bchars = building.getJSONObject("chars");
        if (slots == null || rooms == null) {
            return null;
        }
        final String[] pattern = {"POWER", "MANUFACTURE", "TRADING"};

        // 1) 找出所有生产槽，按槽号升序
        java.util.List<String> prodSlots = new java.util.ArrayList<>();
        for (String slotId : slots.keySet()) {
            String rid = slots.getJSONObject(slotId).getString("roomId");
            if ("POWER".equals(rid) || "MANUFACTURE".equals(rid) || "TRADING".equals(rid)) {
                prodSlots.add(slotId);
            }
        }
        if (prodSlots.isEmpty()) {
            return null;
        }
        prodSlots.sort(java.util.Comparator.comparingInt(s -> {
            try {
                return Integer.parseInt(s.substring(s.lastIndexOf('_') + 1));
            } catch (RuntimeException e) {
                return Integer.MAX_VALUE;
            }
        }));

        // 2) 每种类型已有的房间对象作为素材池 + 模板
        java.util.Map<String, java.util.Deque<JSONObject>> pool = new java.util.HashMap<>();
        java.util.Map<String, JSONObject> template = new java.util.HashMap<>();
        for (String t : pattern) {
            java.util.Deque<JSONObject> dq = new java.util.ArrayDeque<>();
            JSONObject bucket = rooms.getJSONObject(t);
            if (bucket != null) {
                for (String sId : bucket.keySet()) {
                    JSONObject room = bucket.getJSONObject(sId);
                    dq.add(room);
                    template.putIfAbsent(t, room);
                }
            }
            pool.put(t, dq);
        }

        // 3) 解绑生产槽里的驻员
        for (String slotId : prodSlots) {
            JSONArray ids = slots.getJSONObject(slotId).getJSONArray("charInstIds");
            if (ids == null || bchars == null) {
                continue;
            }
            for (int i = 0; i < ids.size(); i++) {
                Integer v = ids.getInteger(i);
                if (v == null || v <= 0) {
                    continue;
                }
                JSONObject c = bchars.getJSONObject(String.valueOf(v));
                if (c != null) {
                    c.put("roomSlotId", "");
                    c.put("index", -1);
                    c.put("changeScale", 0);
                }
            }
        }

        // 4) 按目标重建三种生产房的 rooms 桶（其它房间类型原样保留）
        java.util.Map<String, JSONObject> newBucket = new java.util.HashMap<>();
        for (String t : pattern) {
            newBucket.put(t, new JSONObject(true));
        }
        StringBuilder summary = new StringBuilder();
        for (int i = 0; i < prodSlots.size(); i++) {
            String slotId = prodSlots.get(i);
            String type = pattern[i % pattern.length];
            JSONObject room = pool.get(type).poll();
            if (room == null) {
                JSONObject tpl = template.get(type);
                if (tpl == null) {
                    return null;   // 该类型一个都没有，无法补齐
                }
                room = JSONObject.parseObject(tpl.toJSONString());
            }
            newBucket.get(type).put(slotId, room);

            JSONObject slot = slots.getJSONObject(slotId);
            slot.put("level", 3);
            slot.put("state", 2);
            slot.put("roomId", type);
            JSONArray cis = new JSONArray();
            for (int k = 0; k < productionWorkers(type); k++) {
                cis.add(-1);
            }
            slot.put("charInstIds", cis);
            slot.put("completeConstructTime", -1);

            summary.append(slotId).append("=").append(type).append(' ');
        }
        for (String t : pattern) {
            rooms.put(t, newBucket.get(t));
        }
        return summary.toString().trim();
    }

    /**
     * GM：把生产房重排为「每层 发电-制造-贸易」满级。/admin 路径会自动热推送给在线玩家。
     * POST /admin/building/setProductionLayout?uid=10000006
     */
    @RequestMapping({"/building/setProductionLayout"})
    public JSONObject setProductionLayout(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        List<Account> accounts = userDao.queryAccountByUid(uid);
        if (accounts.size() != 1) {
            result.put("code", 404);
            result.put("msg", "无法找到该玩家的存档");
            return result;
        }
        Account account = accounts.get(0);
        JSONObject userData = JSONObject.parseObject(account.getUser());
        String summary = rearrangeProductionLayout(userData.getJSONObject("building"));
        if (summary == null) {
            result.put("code", 409);
            result.put("msg", "该存档没有可重排的生产房（或缺少某类型模板）");
            return result;
        }
        userDao.setUserData(account.getUid(), userData);
        result.put("code", 200);
        result.put("msg", "基建已重排为满级「每层 发电-制造-贸易」：" + summary);
        return result;
    }

    /**
     * 训练室：直接把「剩余训练点数」设成指定值（测结算用）。
     * POST /admin/building/trainPoint?uid=10000001&point=5
     */
    @RequestMapping({"/building/trainPoint"})
    public JSONObject setTrainPoint(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid,
                                    @RequestParam double point) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        List<Account> Accounts = userDao.queryAccountByUid(uid);
        if (Accounts.size() != 1) {
            result.put("code", 404);
            result.put("msg", "无法找到该玩家的存档");
            return result;
        }
        Account account = Accounts.get(0);
        JSONObject userData = JSONObject.parseObject(account.getUser());
        JSONObject rooms = userData.getJSONObject("building").getJSONObject("rooms");
        JSONObject bucket = rooms == null ? null : rooms.getJSONObject("TRAINING");
        if (bucket == null || bucket.isEmpty()) {
            result.put("code", 404);
            result.put("msg", "没有训练室数据");
            return result;
        }
        long now = com.hypergryph.arknights.ArknightsApplication.getTimestamp();
        int n = 0;
        for (String slotId : bucket.keySet()) {
            JSONObject node = bucket.getJSONObject(slotId);
            JSONObject trainee = node == null ? null : node.getJSONObject("trainee");
            if (trainee == null || trainee.getIntValue("state") != 1) {
                continue;
            }
            trainee.put("processPoint", point);
            node.put("lastUpdateTime", now);
            n++;
        }
        userDao.setUserData(account.getUid(), userData);
        result.put("code", 200);
        result.put("msg", "已把 " + n + " 个训练中的点数设为 " + point);
        return result;
    }

    /**
     * 送家具：POST /admin/send/furniture?uid=10000001&furniId=furni_inkArt_table_01&count=1
     * 写 building.furniture[id] = {count, inUse} 和 solution.furnitureTs[id]
     */
    @RequestMapping({"/send/furniture"})
    public JSONObject sendFurniture(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid,
                                    @RequestParam String furniId,
                                    @RequestParam(defaultValue = "1") int count) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        List<Account> Accounts = userDao.queryAccountByUid(uid);
        if (Accounts.size() != 1) {
            result.put("code", 404);
            result.put("msg", "无法找到该玩家的存档");
            return result;
        }
        Account account = Accounts.get(0);
        JSONObject userData = JSONObject.parseObject(account.getUser());
        JSONObject building = userData.getJSONObject("building");
        if (building == null) {
            result.put("code", 404);
            result.put("msg", "没有基建数据");
            return result;
        }
        JSONObject furni = building.getJSONObject("furniture");
        if (furni == null) {
            furni = new JSONObject(true);
            building.put("furniture", furni);
        }
        JSONObject entry = furni.getJSONObject(furniId);
        if (entry == null) {
            entry = new JSONObject(true);
            entry.put("count", 0);
            entry.put("inUse", 0);
        }
        entry.put("count", entry.getIntValue("count") + count);
        furni.put(furniId, entry);

        JSONObject solution = building.getJSONObject("solution");
        if (solution == null) {
            solution = new JSONObject(true);
            building.put("solution", solution);
        }
        JSONObject ts = solution.getJSONObject("furnitureTs");
        if (ts == null) {
            ts = new JSONObject(true);
            solution.put("furnitureTs", ts);
        }
        ts.put(furniId, com.hypergryph.arknights.ArknightsApplication.getTimestamp());

        userDao.setUserData(account.getUid(), userData);
        result.put("code", 200);
        result.put("msg", "已送 " + furniId + " x" + count + "（现有 " + entry.getIntValue("count") + " 件）");
        return result;
    }

    @RequestMapping({"/building/forceRoom"})
    public JSONObject forceRoom(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid,
                                @RequestParam String slotId, @RequestParam String roomId,
                                @RequestParam(defaultValue = "1") int level) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        List<Account> Accounts = userDao.queryAccountByUid(uid);
        if (Accounts.size() != 1) {
            result.put("code", 404);
            result.put("msg", "无法找到该玩家的存档");
            return result;
        }
        Account account = Accounts.get(0);
        JSONObject userData = JSONObject.parseObject(account.getUser());
        JSONObject building = userData.getJSONObject("building");
        JSONObject slots = building.getJSONObject("roomSlots");
        JSONObject slot = slots.getJSONObject(slotId);
        if (slot == null) {
            slot = new JSONObject(true);
            slots.put(slotId, slot);
        }
        slot.put("level", Math.max(1, level));
        slot.put("state", 2);
        slot.put("roomId", roomId);
        slot.put("charInstIds", new com.alibaba.fastjson.JSONArray());
        slot.put("completeConstructTime", -1);

        JSONObject rooms = building.getJSONObject("rooms");
        if (rooms == null) {
            rooms = new JSONObject(true);
            building.put("rooms", rooms);
        }
        JSONObject bucket = rooms.getJSONObject(roomId);
        if (bucket == null) {
            bucket = new JSONObject(true);
            rooms.put(roomId, bucket);
        }
        bucket.put(slotId, com.hypergryph.arknights.game.building.createRoomNode(roomId, Math.max(1, level)));

        userDao.setUserData(account.getUid(), userData);
        result.put("code", 200);
        result.put("msg", "槽位 " + slotId + " 已设为 " + roomId + " Lv" + level);
        result.put("room", bucket.getJSONObject(slotId));
        return result;
    }

    /**
     * 心情（基建 ap）操作：
     * - 不带参数：全部干员补满（ap=8640000）
     * - charInstId=N：只改这一个，值取 ap 参数（默认 0），用于测宿舍回复/消耗
     * POST /admin/building/resetAp?uid=10000001
     * POST /admin/building/resetAp?uid=10000001&charInstId=9&ap=8000000
     */
    @RequestMapping({"/building/resetAp"})
    public JSONObject resetBuildingAp(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid,
                                      @RequestParam(required = false) Long charInstId,
                                      @RequestParam(defaultValue = "0") int ap) {
        JSONObject result = new JSONObject(true);
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        }
        List<Account> Accounts = userDao.queryAccountByUid(uid);
        if (Accounts.size() != 1) {
            result.put("code", 404);
            result.put("msg", "无法找到该玩家的存档");
            return result;
        }
        Account account = Accounts.get(0);
        JSONObject userData = JSONObject.parseObject(account.getUser());
        JSONObject building = userData.getJSONObject("building");
        if (building == null || building.getJSONObject("chars") == null) {
            result.put("code", 404);
            result.put("msg", "没有基建数据");
            return result;
        }
        long now = com.hypergryph.arknights.ArknightsApplication.getTimestamp();
        JSONObject chars = building.getJSONObject("chars");
        if (charInstId != null) {
            JSONObject c = chars.getJSONObject(String.valueOf(charInstId));
            if (c == null) {
                result.put("code", 404);
                result.put("msg", "该干员不在基建 chars 里: " + charInstId);
                return result;
            }
            c.put("ap", ap);
            c.put("lastApAddTime", now);
            userDao.setUserData(account.getUid(), userData);
            result.put("code", 200);
            result.put("msg", "干员 " + charInstId + " 的心情设为 " + ap);
            return result;
        }
        for (String key : chars.keySet()) {
            JSONObject c = chars.getJSONObject(key);
            if (c == null) {
                continue;
            }
            c.put("ap", 8640000);
            c.put("lastApAddTime", now);
            c.put("workTime", 0);
            c.put("changeScale", 0);
        }
        userDao.setUserData(account.getUid(), userData);
        result.put("code", 200);
        result.put("msg", "已把 " + chars.size() + " 个基建干员的心情补满（ap=8640000）");
        return result;
    }

    @RequestMapping({"/charBuild/changeEvolvePhase"})
    public JSONObject evolvePhase(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid, @RequestParam String charId, @RequestParam int value) {
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            JSONObject result = new JSONObject(true);
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        } else {
            List<Account> Accounts = userDao.queryAccountByUid(uid);
            JSONObject UserSyncData;
            if (Accounts.size() != 1) {
                UserSyncData = new JSONObject(true);
                UserSyncData.put("code", 404);
                UserSyncData.put("msg", "无法找到该玩家的存档");
                return UserSyncData;
            } else {
                UserSyncData = JSONObject.parseObject(((Account)Accounts.get(0)).getUser());
                Iterator var7 = UserSyncData.getJSONObject("troop").getJSONObject("chars").entrySet().iterator();

                Map.Entry entry;
                JSONObject charData;
                do {
                    if (!var7.hasNext()) {
                        JSONObject result = new JSONObject(true);
                        result.put("code", 404);
                        result.put("msg", "该玩家尚未拥有 " + charId);
                        return result;
                    }

                    entry = (Map.Entry)var7.next();
                    charData = UserSyncData.getJSONObject("troop").getJSONObject("chars").getJSONObject(entry.getKey().toString());
                } while(!charData.getString("charId").equals(charId));

                charData.put("evolvePhase", value);
                UserSyncData.getJSONObject("troop").getJSONObject("chars").put(entry.getKey().toString(), charData);
                userDao.setUserData(uid, UserSyncData);
                JSONObject result = new JSONObject(true);
                result.put("code", 200);
                result.put("msg", "已改变 " + charId + " 的精英化等级为 " + value);
                return result;
            }
        }
    }

    @RequestMapping({"/charBuild/changeDefaultSkillIndex"})
    public JSONObject defaultSkillIndex(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid, @RequestParam String charId, @RequestParam int value) {
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            JSONObject result = new JSONObject(true);
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        } else {
            List<Account> Accounts = userDao.queryAccountByUid(uid);
            JSONObject UserSyncData;
            if (Accounts.size() != 1) {
                UserSyncData = new JSONObject(true);
                UserSyncData.put("code", 404);
                UserSyncData.put("msg", "无法找到该玩家的存档");
                return UserSyncData;
            } else {
                UserSyncData = JSONObject.parseObject(((Account)Accounts.get(0)).getUser());
                Iterator var7 = UserSyncData.getJSONObject("troop").getJSONObject("chars").entrySet().iterator();

                Map.Entry entry;
                JSONObject charData;
                do {
                    if (!var7.hasNext()) {
                        JSONObject result = new JSONObject(true);
                        result.put("code", 404);
                        result.put("msg", "该玩家尚未拥有 " + charId);
                        return result;
                    }

                    entry = (Map.Entry)var7.next();
                    charData = UserSyncData.getJSONObject("troop").getJSONObject("chars").getJSONObject(entry.getKey().toString());
                } while(!charData.getString("charId").equals(charId));

                charData.put("defaultSkillIndex", value);
                UserSyncData.getJSONObject("troop").getJSONObject("chars").put(entry.getKey().toString(), charData);
                userDao.setUserData(uid, UserSyncData);
                JSONObject result = new JSONObject(true);
                result.put("code", 200);
                result.put("msg", "已改变 " + charId + " 的默认技能为 " + value);
                return result;
            }
        }
    }

    @RequestMapping({"/charBuild/changeSkin"})
    public JSONObject skin(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid, @RequestParam String charId, @RequestParam String value) {
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            JSONObject result = new JSONObject(true);
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        } else {
            List<Account> Accounts = userDao.queryAccountByUid(uid);
            JSONObject UserSyncData;
            if (Accounts.size() != 1) {
                UserSyncData = new JSONObject(true);
                UserSyncData.put("code", 404);
                UserSyncData.put("msg", "无法找到该玩家的存档");
                return UserSyncData;
            } else {
                UserSyncData = JSONObject.parseObject(((Account)Accounts.get(0)).getUser());
                Iterator var7 = UserSyncData.getJSONObject("troop").getJSONObject("chars").entrySet().iterator();

                Map.Entry entry;
                JSONObject charData;
                do {
                    if (!var7.hasNext()) {
                        JSONObject result = new JSONObject(true);
                        result.put("code", 404);
                        result.put("msg", "该玩家尚未拥有 " + charId);
                        return result;
                    }

                    entry = (Map.Entry)var7.next();
                    charData = UserSyncData.getJSONObject("troop").getJSONObject("chars").getJSONObject(entry.getKey().toString());
                } while(!charData.getString("charId").equals(charId));

                charData.put("skin", value);
                UserSyncData.getJSONObject("troop").getJSONObject("chars").put(entry.getKey().toString(), charData);
                userDao.setUserData(uid, UserSyncData);
                JSONObject result = new JSONObject(true);
                result.put("code", 200);
                result.put("msg", "已改变 " + charId + " 的默认皮肤为 " + value);
                return result;
            }
        }
    }

    @RequestMapping({"/charBuild/unlockAllSkills"})
    public JSONObject unlockAllSkills(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid, @RequestParam String charId) {
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            JSONObject result = new JSONObject(true);
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        } else {
            List<Account> Accounts = userDao.queryAccountByUid(uid);
            JSONObject UserSyncData;
            if (Accounts.size() != 1) {
                UserSyncData = new JSONObject(true);
                UserSyncData.put("code", 404);
                UserSyncData.put("msg", "无法找到该玩家的存档");
                return UserSyncData;
            } else {
                UserSyncData = JSONObject.parseObject(((Account)Accounts.get(0)).getUser());
                Iterator var6 = UserSyncData.getJSONObject("troop").getJSONObject("chars").entrySet().iterator();

                Map.Entry entry;
                JSONObject charData;
                do {
                    if (!var6.hasNext()) {
                        JSONObject result = new JSONObject(true);
                        result.put("code", 404);
                        result.put("msg", "该玩家尚未拥有 " + charId);
                        return result;
                    }

                    entry = (Map.Entry)var6.next();
                    charData = UserSyncData.getJSONObject("troop").getJSONObject("chars").getJSONObject(entry.getKey().toString());
                } while(!charData.getString("charId").equals(charId));

                // 模板干员的技能在 tmpl 各 patch 里，基节点 skills 是空的
                for (com.alibaba.fastjson.JSONArray skillArr : com.hypergryph.arknights.core.work.processArray.allSkillArrays(charData)) {
                    for (int i = 0; i < skillArr.size(); ++i) {
                        skillArr.getJSONObject(i).put("unlock", 1);
                    }
                }

                UserSyncData.getJSONObject("troop").getJSONObject("chars").put(entry.getKey().toString(), charData);
                userDao.setUserData(uid, UserSyncData);
                JSONObject result = new JSONObject(true);
                result.put("code", 200);
                result.put("msg", "已解锁 " + charId + " 的所有技能");
                return result;
            }
        }
    }

    @RequestMapping({"/charBuild/changeSpecializeLevel"})
    public JSONObject UpSpecializeLevel(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid, @RequestParam String charId, @RequestParam int value) {
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            JSONObject result = new JSONObject(true);
            result.put("code", 401);
            result.put("msg", "Unauthorized");
            return result;
        } else {
            List<Account> Accounts = userDao.queryAccountByUid(uid);
            JSONObject UserSyncData;
            if (Accounts.size() != 1) {
                UserSyncData = new JSONObject(true);
                UserSyncData.put("code", 404);
                UserSyncData.put("msg", "无法找到该玩家的存档");
                return UserSyncData;
            } else {
                UserSyncData = JSONObject.parseObject(((Account)Accounts.get(0)).getUser());
                Iterator var7 = UserSyncData.getJSONObject("troop").getJSONObject("chars").entrySet().iterator();

                Map.Entry entry;
                JSONObject charData;
                do {
                    if (!var7.hasNext()) {
                        JSONObject result = new JSONObject(true);
                        result.put("code", 404);
                        result.put("msg", "该玩家尚未拥有 " + charId);
                        return result;
                    }

                    entry = (Map.Entry)var7.next();
                    charData = UserSyncData.getJSONObject("troop").getJSONObject("chars").getJSONObject(entry.getKey().toString());
                } while(!charData.getString("charId").equals(charId));

                for (com.alibaba.fastjson.JSONArray skillArr : com.hypergryph.arknights.core.work.processArray.allSkillArrays(charData)) {
                    for (int i = 0; i < skillArr.size(); ++i) {
                        skillArr.getJSONObject(i).put("specializeLevel", value);
                    }
                }

                UserSyncData.getJSONObject("troop").getJSONObject("chars").put(entry.getKey().toString(), charData);
                userDao.setUserData(uid, UserSyncData);
                JSONObject result = new JSONObject(true);
                result.put("code", 200);
                result.put("msg", "已把 " + charId + " 的所有技能专精提升至 " + value);
                return result;
            }
        }
    }
    /**
     * 给某个玩家发一封邮件（模板来自 MySQL mail 表，可重复发）。
     * <pre>POST /admin/mail/send?uid=10000001&mailId=1   Header: GMKey</pre>
     */
    @RequestMapping({"/mail/send"})
    public JSONObject sendMail(@RequestHeader("GMKey") String GMKey,
                               @RequestParam Long uid,
                               @RequestParam(required = false) Integer mailId,
                               @RequestParam(required = false) String templateName,
                               @RequestParam(required = false, defaultValue = "365") Long expireDays,
                               @RequestParam(required = false) String from) {
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            JSONObject denied = new JSONObject(true);
            denied.put("code", 401);
            denied.put("msg", "Unauthorized");
            return denied;
        }
        if (mailId == null && (templateName == null || templateName.isBlank())) {
            JSONObject bad = new JSONObject(true);
            bad.put("code", 400);
            bad.put("msg", "mailId 或 templateName 必须传一个");
            return bad;
        }
        JSONObject r = com.hypergryph.arknights.core.mail.MailService.send(uid, mailId, templateName, expireDays, from);
        if (r.getIntValue("result") != 0) {
            JSONObject fail = new JSONObject(true);
            fail.put("code", 404);
            fail.put("msg", r.getString("error"));
            return fail;
        }
        return r;
    }

    /**
     * 把 data/mail/mail_templates.json 导入 mail 表（按 name 幂等：有则更新、无则插入）。
     * type=2 的调研模板跳过——那些进 mail_survey 表。
     */
    @RequestMapping({"/mail/importTemplates"})
    public JSONObject importTemplates(@RequestHeader("GMKey") String GMKey) {
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            JSONObject denied = new JSONObject(true);
            denied.put("code", 401);
            denied.put("msg", "Unauthorized");
            return denied;
        }
        String path = System.getProperty("user.dir") + "/data/mail/mail_templates.json";
        JSONObject file;
        try {
            file = com.hypergryph.arknights.core.file.IOTools.ReadJsonFile(path);
        } catch (Exception e) {
            JSONObject bad = new JSONObject(true);
            bad.put("code", 500);
            bad.put("msg", "读模板文件失败: " + e.getMessage());
            return bad;
        }
        JSONArray templates = file == null ? null : file.getJSONArray("templates");
        if (templates == null) {
            JSONObject bad = new JSONObject(true);
            bad.put("code", 404);
            bad.put("msg", "模板文件里没有 templates 数组");
            return bad;
        }
        JSONArray imported = new JSONArray();
        int skipped = 0;
        for (int i = 0; i < templates.size(); i++) {
            JSONObject t = templates.getJSONObject(i);
            if (t == null || t.getString("name") == null) {
                continue;
            }
            if (t.getIntValue("type") == 2 || t.getString("surveyMailId") != null) {
                skipped++;
                continue;
            }
            com.hypergryph.arknights.core.dao.mailDao.upsertTemplate(
                    t.getString("name"),
                    t.getString("from"),
                    t.getString("subject"),
                    t.getString("content"),
                    t.getJSONArray("items"));
            imported.add(t.getString("name"));
        }
        JSONObject result = new JSONObject(true);
        result.put("code", 200);
        result.put("imported", imported);
        result.put("skippedSurveys", skipped);
        result.put("msg", "已导入 " + imported.size() + " 个模板，跳过 " + skipped + " 个调研模板");
        return result;
    }

    /** 重发调研邮件：抹掉墓碑，下次读邮箱时按模板重新补一封 */
    @RequestMapping({"/mail/resetSurvey"})
    public JSONObject resetSurvey(@RequestHeader("GMKey") String GMKey,
                                  @RequestParam Long uid,
                                  @RequestParam String surveyMailId) {
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            JSONObject denied = new JSONObject(true);
            denied.put("code", 401);
            denied.put("msg", "Unauthorized");
            return denied;
        }
        int n = com.hypergryph.arknights.core.dao.mailInstanceDao.resetSurvey(uid, surveyMailId);
        JSONObject r = new JSONObject(true);
        r.put("code", 200);
        r.put("deleted", n);
        r.put("msg", "已抹掉 " + surveyMailId + " 的墓碑，玩家下次读邮箱会重新收到");
        return r;
    }

    /** 看某个玩家现在有哪些邮件 */
    @RequestMapping({"/mail/list"})
    public JSONObject listMails(@RequestHeader("GMKey") String GMKey, @RequestParam Long uid) {
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            JSONObject denied = new JSONObject(true);
            denied.put("code", 401);
            denied.put("msg", "Unauthorized");
            return denied;
        }
        JSONArray mails = com.hypergryph.arknights.core.mail.MailService.mailsOf(uid);
        if (mails == null) {
            JSONObject notFound = new JSONObject(true);
            notFound.put("code", 404);
            notFound.put("msg", "无法找到该玩家的存档");
            return notFound;
        }
        JSONObject result = new JSONObject(true);
        result.put("result", 0);
        result.put("mails", mails);
        return result;
    }

    /** 删掉某个玩家的一封邮件 */
    @RequestMapping({"/mail/delete"})
    public JSONObject deleteMail(@RequestHeader("GMKey") String GMKey,
                                 @RequestParam Long uid,
                                 @RequestParam Integer mailId) {
        if (!ArknightsApplication.serverConfig.getJSONObject("server").getString("GMKey").equals(GMKey)) {
            JSONObject denied = new JSONObject(true);
            denied.put("code", 401);
            denied.put("msg", "Unauthorized");
            return denied;
        }
        int n = com.hypergryph.arknights.core.mail.MailService.delete(uid, mailId);
        if (n < 0) {
            JSONObject notFound = new JSONObject(true);
            notFound.put("code", 404);
            notFound.put("msg", "无法找到该玩家的存档");
            return notFound;
        }
        if (n == 0) {
            JSONObject bad = new JSONObject(true);
            bad.put("code", 404);
            bad.put("msg", "这个玩家没有 mailId=" + mailId);
            return bad;
        }
        JSONObject result = new JSONObject(true);
        result.put("result", 0);
        result.put("remaining", com.hypergryph.arknights.core.mail.MailService.mailsOf(uid).size());
        return result;
    }
}
