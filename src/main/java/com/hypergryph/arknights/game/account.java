package com.hypergryph.arknights.game;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.dao.mailInstanceDao;
import com.hypergryph.arknights.core.dao.userDao;
import com.hypergryph.arknights.core.pojo.Account;

import java.util.*;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.web.bind.annotation.*;

import static com.hypergryph.arknights.core.shop.PeriodicShopReset.resetIfNeeded;
import static com.hypergryph.arknights.core.work.checkAccount.checkAccount;
import static com.hypergryph.arknights.core.work.checkAccount.createError;
import static com.hypergryph.arknights.core.work.checkActLogin.needAddIndex;
import static com.hypergryph.arknights.core.work.checkActLogin.needResetIndex;
import static com.hypergryph.arknights.core.work.checkCanCheckIn.canCheckIn;
import static com.hypergryph.arknights.core.work.checkCanCheckIn.checkInDayIndex;
import static com.hypergryph.arknights.core.work.checkNeedChangeGroup.needChange;
import static com.hypergryph.arknights.core.work.checkNeedChangeGroup.nextGroupId;

@RestController
@RequestMapping({"/account"})
public class account {
    private static final Logger LOGGER = LogManager.getLogger();

    public account() {
    }

    @PostMapping(
            value = {"/login"},
            produces = {"application/json; charset=utf-8"}
    )
    public JSONObject Login(@RequestBody JSONObject JsonBody, HttpServletResponse response, HttpServletRequest request) {
        String clientIp = ArknightsApplication.getIpAddr(request);
        LOGGER.info("[/" + clientIp + "] /account/login");
        LOGGER.info("Received JSON: " + JsonBody.toJSONString());

        String token = JsonBody.getString("token");
        com.hypergryph.arknights.auth.AccountLogin.Name name = com.hypergryph.arknights.auth.AccountLogin.enter(token, request);
        // 国际服的 clientVersion / resVersion 跟国服配置对不上，不能套用同一套版本校验。
        boolean isGlobal = name != null && com.hypergryph.arknights.core.region.RegionContext.EN.equals(name.region);
        // Newest login wins: from here on only this game's secret is good.
        String secret = name == null || !ArknightsApplication.enableServer || userDao.queryAccountByUid(name.uid).get(0).getBan() == 1L
                ? token : com.hypergryph.arknights.auth.AccountLogin.start(name);
        // getInteger 返回包装类型 Integer，请求体缺 platform 字段时拆箱直接 NPE（500 无响应体）。
        // 用 getIntValue 兜底 0；版本号比较同样补 null 判断（见下方 sameVersion）。
        int platform = JsonBody.getIntValue("platform");
        String assetsVersion = JsonBody.getString("assetsVersion");
        String clientVersion = JsonBody.getString("clientVersion");
        LOGGER.info("[login] uid={} isGlobal={} platform={} clientVersion={} resVersion={}",
                name == null ? "?" : name.uid, isGlobal, platform, clientVersion, assetsVersion);
        com.hypergryph.arknights.core.update.GameUpdate.seen(isGlobal, platform, clientVersion, assetsVersion);

        List<Account> Accounts = userDao.queryAccountBySecret(secret);
        JSONObject result = new JSONObject(true);
        if (checkAccount(secret)) {
            Long uid = ((Account) Accounts.get(0)).getUid();
            // 本地私服场景下，客户端可能已更新至官服最新热更/版本，而 config.json 尚未同步；
            // 无论国服还是国际服，版本不一致都只记日志并照常放行，避免客户端卡在"数据文件已过期，请重新登录"(result=4)死循环。
            JSONObject versionCfg = ArknightsApplication.serverConfig.getJSONObject("version");
            if (versionCfg != null) {
                String cfgKey;
                if (isGlobal) {
                    cfgKey = platform == 2 ? "global_Windows" : "global_Android";
                } else {
                    cfgKey = platform == 2 ? "Windows" : (platform == 1 ? "Android" : "ios");
                }
                JSONObject v = versionCfg.getJSONObject(cfgKey);
                if (v != null && (!sameVersion(clientVersion, v.getString("clientVersion"))
                        || !sameVersion(assetsVersion, v.getString("resVersion")))) {
                    LOGGER.info("[login] {}版本与 config.version.{} 不一致（放行）: client={} res={} (config {} / {})",
                            isGlobal ? "国际服" : "国服", cfgKey, clientVersion, assetsVersion,
                            v.getString("clientVersion"), v.getString("resVersion"));
                }
            }

            if (((Account) Accounts.get(0)).getUser().equals("{}")) {
                // 用「按当前时间归一」的模板生成，避免签到组/剿灭期次等时间快照过期
                JSONObject userData = ArknightsApplication.newUserDataFromTemplate();
                if (com.hypergryph.arknights.core.function.TutorialSkip.autoSkipForNewAccounts()) {
                    com.hypergryph.arknights.core.function.TutorialSkip.apply(userData);
                    LOGGER.info("[login] uid={} 新账号已自动跳过新手教程 (server.skipTutorial)", uid);
                }
                userDao.setUserData(uid, userData);
                LOGGER.info("[login] uid={} 新账号存档已按当前时间归一（签到组/剿灭/赛季/活动）", uid);
            }

            try {
                List<Account> fresh = userDao.queryAccountBySecret(secret);
                JSONObject loginUserData = JSONObject.parseObject(fresh.get(0).getUser());
                if (resetIfNeeded(loginUserData)) {
                    userDao.setUserData(uid, loginUserData);
                    LOGGER.info("[login] uid={} 周/月礼包商店已按周期重置", uid);
                }
            } catch (Exception e) {
                LOGGER.warn("[login] 周/月礼包商店重置失败: {}", e.toString());
            }
            //ArknightsApplication.addSecretForIP(clientIp, secret);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("result", 0);
            data.put("uid", uid);
            data.put("secret", secret);
            data.put("token", token);
            data.put("serviceLicenseVersion", 0);
            result.put("result", 0);
            result.put("uid", uid);
            result.put("token", token);
            result.put("secret", secret);
            result.put("serviceLicenseVersion", 0);
            result.put("data", data);
        }
        else {
            JSONObject error = createError(secret, response);
            return error == null ? result : error;
        }
        return result;
    }


    /** 版本号比较（null 安全，避免登录请求缺字段时 NPE） */
    private static boolean sameVersion(String actual, String expected) {
        return actual != null && actual.equals(expected);
    }

    /**
     * 每日「04:00 业务日」重置（原先全部挂在 {@code status.lastOnlineTs} 上）。
     *
     * <p>问题：{@code lastOnlineTs} 是「上次在线时间」，与「上次每日重置」语义不同——
     * 短时间内重登、或长时间挂机后重登，都会让演习券 / 碎石回体次数 / 开服链式登录 / 活动签到
     * 的重置时机错位（要么一天重置多次，要么跨天不重置）。
     *
     * <p>判定基准用**官服已有字段** {@code status.lastRefreshTs}（IL2CPP dump 的
     * {@code Torappu.PlayerStatus.lastRefreshTs}），不新增自造字段：
     * 本方法在 {@code syncData}/{@code syncStatus} 覆盖 {@code lastRefreshTs} <b>之前</b>调用，
     * 读到的仍是上一次刷新的时间；按 {@code Asia/Shanghai} 04:00 业务日
     * （{@link com.hypergryph.arknights.core.work.checkCanCheckIn#checkInDayIndex(long)}）比较，
     * 跨日才重置。
     *
     * <ul>
     *   <li>演习券恢复到 30 张、{@code buyApRemainTimes} 恢复到 10 次（保留高于上限的特权存档值）；</li>
     *   <li>开服链式登录 {@code openServer.chainLogin.nowIndex} 前进 / 三日复位；</li>
     *   <li>{@code openServer.checkIn} 与活动签到 {@code activity.refreshCheckInActivities}；</li>
     *   <li>V3 每日签到任务 {@link com.hypergryph.arknights.core.function.MissionHelper#dailyCheckInV3}。</li>
     * </ul>
     *
     * @return 是否发生了跨业务日重置
     */
    private static boolean applyDailyReset(JSONObject userData, long nowSec) {
        if (userData == null) {
            return false;
        }
        JSONObject status = userData.getJSONObject("status");
        if (status == null) {
            status = new JSONObject(true);
            userData.put("status", status);
        }
        // 官服真实字段 lastRefreshTs：调用点都在本方法之后才把它置为 now，所以这里读到的是上次刷新时间
        long last = status.getLongValue("lastRefreshTs");
        long resetBase = last;
        if (last <= 0) {
            // 老存档没有 lastRefreshTs：退回 lastOnlineTs 做基准
            long legacy = status.getLongValue("lastOnlineTs");
            resetBase = legacy;
            if (legacy > 0 && checkInDayIndex(nowSec) <= checkInDayIndex(legacy)) {
                return false;
            }
        } else if (checkInDayIndex(nowSec) <= checkInDayIndex(last)) {
            return false;
        }
        // 演习券恢复 30 张、碎石回体次数恢复 10 次（保留高于上限的特权存档值）
        if (status.getIntValue("practiceTicket") < 30) {
            status.put("practiceTicket", 30);
        }
        if (status.getIntValue("buyApRemainTimes") < 10) {
            status.put("buyApRemainTimes", 10);
        }
        // Daily logins / openServer / openServerV3 check-in progression is disabled
        // 活动签到：history 里没有 1（未签到）就补一个 1
        try {
            com.hypergryph.arknights.game.activity.refreshCheckInActivities(userData);
        } catch (Exception e) {
            LOGGER.warn("[account] 活动签到补齐失败: " + e.toString());
        }
        // 不再写额外标记字段：syncData / syncStatus 随后会把官服字段 lastRefreshTs 置为 now
        return true;
    }

    /**
     * Permanently suppress monthly check-in popups, 7/14-day new-player login events (openServer / openServerV3),
     * beginner/pinboard guide missions (GUIDE / GUIDE_V3 / newguide_g_1), and home-screen newbie pack banners.
     * Normal DAILY / WEEKLY / MAIN / SUB missions and the regular shop remain intact.
     */
    public static void suppressDailyAndNewbieSystems(JSONObject userData) {
        if (userData == null) {
            return;
        }
        // 1. Monthly daily check-in & home-screen newbie packs
        JSONObject checkIn = userData.getJSONObject("checkIn");
        if (checkIn != null) {
            checkIn.put("canCheckIn", 0);
            JSONObject newbiePkg = checkIn.getJSONObject("newbiePackage");
            if (newbiePkg != null) {
                newbiePkg.put("open", false);
                newbiePkg.put("finish", 0L);
                newbiePkg.put("stopSale", 0L);
            }
            checkIn.put("newbieChooseGP", new JSONObject(true));
        }
        JSONObject stNode = userData.getJSONObject("status");
        if (stNode != null) {
            stNode.put("lastCheckInTs", ArknightsApplication.getTimestamp());
        }

        // 2. Legacy 7/14-day new-player login events (openServer)
        JSONObject openServer = userData.getJSONObject("openServer");
        if (openServer != null) {
            JSONObject osCheckIn = openServer.getJSONObject("checkIn");
            if (osCheckIn != null) {
                osCheckIn.put("isAvailable", false);
                osCheckIn.put("history", new JSONArray());
            }
            JSONObject chainLogin = openServer.getJSONObject("chainLogin");
            if (chainLogin != null) {
                chainLogin.put("isAvailable", false);
                chainLogin.put("history", new JSONArray());
                chainLogin.put("finalReward", 0);
            }
            JSONObject fullOpen = openServer.getJSONObject("fullOpen");
            if (fullOpen != null) {
                fullOpen.put("isAvailable", false);
                fullOpen.put("remain", 0);
            }
        }

        // 3. V3 new-player login & beginner pinboard milestone (openServerV3)
        JSONObject openServerV3 = userData.getJSONObject("openServerV3");
        if (openServerV3 != null) {
            JSONObject v3CheckIn = openServerV3.getJSONObject("checkIn");
            if (v3CheckIn != null) {
                v3CheckIn.put("groupId", "");
                v3CheckIn.put("history", new JSONArray());
            }
            JSONObject v3Mission = openServerV3.getJSONObject("mission");
            if (v3Mission != null) {
                JSONObject milestone = v3Mission.getJSONObject("milestone");
                if (milestone != null) {
                    milestone.put("groupId", "");
                    milestone.put("point", 0);
                    milestone.put("got", new JSONArray());
                }
            }
            JSONObject v3FullOpen = openServerV3.getJSONObject("fullOpen");
            if (v3FullOpen != null) {
                v3FullOpen.put("today", false);
                v3FullOpen.put("remain", 0);
            }
        }

        // 4. Beginner / Pinboard missions (keep DAILY, WEEKLY, MAIN, SUB intact)
        JSONObject mission = userData.getJSONObject("mission");
        if (mission != null) {
            JSONObject missionGroups = mission.getJSONObject("missionGroups");
            if (missionGroups != null) {
                for (String k : new ArrayList<>(missionGroups.keySet())) {
                    String lower = k.toLowerCase();
                    if (lower.contains("newguide") || lower.startsWith("guide") || lower.contains("openserver")) {
                        missionGroups.remove(k);
                    }
                }
            }
            JSONObject missions = mission.getJSONObject("missions");
            if (missions != null) {
                if (missions.containsKey("GUIDE")) {
                    missions.put("GUIDE", new JSONObject(true));
                }
                if (missions.containsKey("GUIDE_V3")) {
                    missions.put("GUIDE_V3", new JSONObject(true));
                }
                if (missions.containsKey("OPENSERVER")) {
                    missions.put("OPENSERVER", new JSONObject(true));
                }
            }
        }

        // 5. Home-screen newbie starter pack conditionChoose banner + hide Newbie/Returnee gacha banners
        JSONObject shop = userData.getJSONObject("shop");
        JSONObject gp = shop == null ? null : shop.getJSONObject("GP");
        JSONObject condChoose = gp == null ? null : gp.getJSONObject("conditionChoose");
        if (condChoose != null) {
            condChoose.put("valid", new JSONArray());
        }
        JSONObject gachaNode = userData.getJSONObject("gacha");
        if (gachaNode != null) {
            JSONObject newbee = gachaNode.getJSONObject("newbee");
            if (newbee != null) {
                newbee.put("openFlag", 1);
                if (newbee.getIntValue("cnt") < 21) {
                    newbee.put("cnt", 21);
                }
            }
        }
        JSONObject backflow = userData.getJSONObject("backflow");
        if (backflow != null) {
            backflow.put("open", false);
        }
    }

    /**
     * 校准历史受损的 maxAp（早期版本用未扩容的旧表，升级后上限会缩水到 84/128 等）。
     * 返回是否发生了修正。
     */
    private static boolean calibrateMaxAp(JSONObject userData) {
        if (userData == null) {
            return false;
        }
        JSONObject status = userData.getJSONObject("status");
        if (status == null) {
            return false;
        }
        int level = status.getIntValue("level");
        if (level <= 0) {
            return false;
        }
        int want = com.hypergryph.arknights.game.quest.expectedMaxApForLevel(level);
        if (status.getIntValue("maxAp") != want) {
            ArknightsApplication.LOGGER.info("[account] 校准 maxAp：Lv.{} {} → {}",
                    level, status.getIntValue("maxAp"), want);
            status.put("maxAp", want);
            return true;
        }
        return false;
    }


    /**
     * 校准 pushFlags.hasFriendRequest：只认 direction == 1（收到的申请），
     * 发送方自己 direction == 0 不应亮红点。
     */
    private static boolean calibrateFriendRequestFlag(JSONObject userData, long uid) {
        if (userData == null) {
            return false;
        }
        boolean has = com.hypergryph.arknights.game.social.hasIncomingFriendRequestOf(uid);
        JSONObject flags = userData.getJSONObject("pushFlags");
        if (flags == null) {
            if (!has) {
                return false;
            }
            flags = new JSONObject(true);
            userData.put("pushFlags", flags);
        }
        int want = has ? 1 : 0;
        if (flags.getIntValue("hasFriendRequest") != want) {
            flags.put("hasFriendRequest", want);
            return true;
        }
        return false;
    }

    @PostMapping(
            value = {"/syncData"},
            produces = {"application/json;charset=UTF-8"}
    )
    public JSONObject SyncData(@RequestHeader(value = "secret", required = false)String secret,HttpServletRequest request, HttpServletResponse response) {
        String clientIp = ArknightsApplication.getIpAddr(request);
        LOGGER.info("[/" + clientIp + "] /account/syncData");
        //String secret = ArknightsApplication.getSecretByIP(clientIp);
        long uid = userDao.queryUidBySecret(secret);
        if (checkAccount(secret)) {
            // **查询数据库**
            List<Account> accounts = userDao.queryAccountBySecret(secret);
            if (accounts.size() != 1) {
                return createErrorResponse(2, "无法查询到此账户");
            }
            synchronized (ArknightsApplication.userLock(accounts.get(0).getUid())) {
                // 账号锁 + 锁内重读（syncData/syncStatus 并发会把自愈结果互相覆盖）
                accounts = userDao.queryAccountBySecret(secret);
                if (accounts.size() != 1) {
                    return createErrorResponse(2, "无法查询到此账户");
                }
                // **获取用户数据**
                Account user = accounts.get(0);
                com.hypergryph.arknights.core.function.LivePush.loadedEverything(user.getUid());
                boolean isGlobal = com.hypergryph.arknights.core.region.RegionContext.isGlobal(request);
                // **解析用户数据**
                JSONObject UserSyncData;
                try {
                    UserSyncData = JSONObject.parseObject(user.getUser());
                    if (UserSyncData == null) {
                        throw new Exception("解析用户数据失败");
                    }
                } catch (Exception e) {
                    LOGGER.error("解析用户数据失败, UID: " + uid, e);
                    return createErrorResponse(2, "用户数据损坏");
                }
                if (UserSyncData.containsKey("monthlySub")) {
                    UserSyncData.remove("monthlySub");
                    LOGGER.info("[syncData] 已清掉不兼容的 monthlySub（uid=" + uid + "）");
                }
                // 2026-12-20 特勤干员：旧存档已领 RL 战令 bp_level_1 但旧服务只落了 inventory 脏数据 → 补发 + 初始化
                try {
                    int soFixed = com.hypergryph.arknights.game.SpecialOperatorHelper
                            .backfillClaimedBattlePass(UserSyncData);
                    if (soFixed > 0) {
                        userDao.setUserData(uid, UserSyncData);
                        LOGGER.info("[syncData] 特勤干员补发/自愈 " + soFixed + " 项（bp_level_1 旧存档）");
                    }
                } catch (Exception e) {
                    LOGGER.warn("[syncData] 特勤干员补发失败: " + e.toString());
                }
                try {
                    int ticketFixed = com.hypergryph.arknights.core.work.processArray
                            .repairTicketPlacement(UserSyncData);
                    if (ticketFixed > 0) {
                        userDao.setUserData(uid, UserSyncData);
                        LOGGER.info("[syncData] 票券归位搬回 status " + ticketFixed + " 类");
                    }
                } catch (Exception e) {
                    LOGGER.warn("[syncData] 票券归位失败: " + e.toString());
                }
                try {
                    int rlFixed = com.hypergryph.arknights.game.reslock
                            .normalizeInventoryLock(UserSyncData);
                    if (rlFixed > 0) {
                        userDao.setUserData(uid, UserSyncData);
                        LOGGER.info("[syncData] reslock.inventory 归一为整数 " + rlFixed + " 条");
                    }
                } catch (Exception e) {
                    LOGGER.warn("[syncData] reslock.inventory 归一失败: " + e.toString());
                }
                try {
                    int stageFixed = com.hypergryph.arknights.core.work.processArray
                            .repairLegacyStageFields(UserSyncData);
                    if (stageFixed > 0) {
                        userDao.setUserData(uid, UserSyncData);
                        LOGGER.info("[syncData] 清理了 " + stageFixed + " 条关卡的 noCostCnt 非官方字段");
                    }
                } catch (Exception e) {
                    LOGGER.warn("[syncData] 清理关卡非官方字段失败: " + e.toString());
                }
                try {
                    int fixed = com.hypergryph.arknights.core.work.processArray.repairConsumableTs(UserSyncData);
                    if (fixed > 0) {
                        boolean friendFlagChanged = calibrateFriendRequestFlag(UserSyncData, uid);
                        boolean retroChanged = false;
                        try {
                            retroChanged = com.hypergryph.arknights.game.retro.syncRetroWeekly(UserSyncData);
                        } catch (Exception e) {
                            ArknightsApplication.LOGGER.warn("[account] retro 周补给同步失败: {}", e.toString());
                        }
                        userDao.setUserData(uid, UserSyncData);
                        LOGGER.info("[syncData] 修补了 " + fixed + " 条时限消耗品的过期时间");
                    }
                } catch (Exception e) {
                    LOGGER.warn("[syncData] 修补消耗品过期时间失败: " + e.toString());
                }
                try {
                    int equipFixed = com.hypergryph.arknights.core.work.processArray.repairCurrentEquip(UserSyncData);
                    if (equipFixed > 0) {
                        boolean friendFlagChanged = calibrateFriendRequestFlag(UserSyncData, uid);
                        boolean retroChanged = false;
                        try {
                            retroChanged = com.hypergryph.arknights.game.retro.syncRetroWeekly(UserSyncData);
                        } catch (Exception e) {
                            ArknightsApplication.LOGGER.warn("[account] retro 周补给同步失败: {}", e.toString());
                        }
                        userDao.setUserData(uid, UserSyncData);
                        LOGGER.info("[syncData] 补了 " + equipFixed + " 个干员的默认基础模组（currentEquip）");
                    }
                } catch (Exception e) {
                    LOGGER.warn("[syncData] 修复默认基础模组失败: " + e.toString());
                }
                try {
                    // 模组解锁任务：补齐占位并校准目标值（不覆盖已有真实进度）
                    int missionFixed = com.hypergryph.arknights.game.charBuild.repairEquipMissions(UserSyncData);
                    if (missionFixed > 0) {
                        userDao.setUserData(uid, UserSyncData);
                        LOGGER.info("[syncData] 补齐/校准了 " + missionFixed + " 条模组任务记录");
                    }
                } catch (Exception e) {
                    LOGGER.warn("[syncData] 补齐模组任务记录失败: " + e.toString());
                }
                try {
                    int skinFixed = com.hypergryph.arknights.core.work.processArray.repairBuildinSkins(UserSyncData);
                    if (skinFixed > 0) {
                        boolean friendFlagChanged = calibrateFriendRequestFlag(UserSyncData, uid);
                        boolean retroChanged = false;
                        try {
                            retroChanged = com.hypergryph.arknights.game.retro.syncRetroWeekly(UserSyncData);
                        } catch (Exception e) {
                            ArknightsApplication.LOGGER.warn("[account] retro 周补给同步失败: {}", e.toString());
                        }
                        userDao.setUserData(uid, UserSyncData);
                        LOGGER.info("[syncData] 修复了 " + skinFixed + " 个无效的默认皮肤（#1+ / 不存在的 #2）");
                    }
                } catch (Exception e) {
                    LOGGER.warn("[syncData] 修复默认皮肤失败: " + e.toString());
                }
                try {
                    // 2026-12-20：按 HIRE(人才办公室) 等级自愈公招位解锁（Lv2→slot2、Lv3→slot3；通关0-2→slot0/1）
                    if (gacha.autoUnlockRecruitSlots(UserSyncData)) {
                        userDao.setUserData(uid, UserSyncData);
                        LOGGER.info("[syncData] 已按 HIRE 等级自动解锁公招位");
                    }
                } catch (Exception e) {
                    LOGGER.warn("[syncData] 自动解锁公招位失败: " + e.toString());
                }
                try {
                    if (com.hypergryph.arknights.game.campaignV2.syncRotationAndWeekly(UserSyncData)) {
                        boolean friendFlagChanged = calibrateFriendRequestFlag(UserSyncData, uid);
                        boolean retroChanged = false;
                        try {
                            retroChanged = com.hypergryph.arknights.game.retro.syncRetroWeekly(UserSyncData);
                        } catch (Exception e) {
                            ArknightsApplication.LOGGER.warn("[account] retro 周补给同步失败: {}", e.toString());
                        }
                        userDao.setUserData(uid, UserSyncData);
                        LOGGER.info("[syncData] 剿灭开放配置/周刷新已同步（open + campaignCurrentFee）");
                    }
                } catch (Exception e) {
                    LOGGER.warn("[syncData] 剿灭配置同步失败: " + e.toString());
                }
                try {
                    if (com.hypergryph.arknights.core.function.MissionHelper.resetPeriodicalMissions(UserSyncData)) {
                        boolean friendFlagChanged = calibrateFriendRequestFlag(UserSyncData, uid);
                        boolean retroChanged = false;
                        try {
                            retroChanged = com.hypergryph.arknights.game.retro.syncRetroWeekly(UserSyncData);
                        } catch (Exception e) {
                            ArknightsApplication.LOGGER.warn("[account] retro 周补给同步失败: {}", e.toString());
                        }
                        userDao.setUserData(uid, UserSyncData);
                        LOGGER.info("[syncData] 每日/每周任务已重置");
                    }
                } catch (Exception e) {
                    LOGGER.warn("[syncData] 任务重置失败: " + e.toString());
                }
                try {
                    // 存档自愈：越级遗留的主线任务 + 任务组标记
                    try {
                        if (com.hypergryph.arknights.core.function.MissionHelper
                                .healStrandedMainMissions(UserSyncData) > 0) { }
                        if (com.hypergryph.arknights.core.function.MissionHelper
                                .repairMissionGroups(UserSyncData) > 0) { }
                    } catch (Exception ignored) {
                    }
                    // Beginner/Pinboard Guide V3 missions are intentionally suppressed.
                } catch (Exception e) {
                    LOGGER.warn("[syncData] 任务自愈失败: " + e.toString());
                }
                try {
                    // 集成战略（RL v2）：补齐 rlv2 存档节点（outer 六主题 + 空 current）
                    boolean rlv2Changed = com.hypergryph.arknights.core.function.Rlv2Helper.ensure(UserSyncData);
                    if (rlv2Changed) {
                        boolean friendFlagChanged = calibrateFriendRequestFlag(UserSyncData, uid);
                        boolean retroChanged = false;
                        try {
                            retroChanged = com.hypergryph.arknights.game.retro.syncRetroWeekly(UserSyncData);
                        } catch (Exception e) {
                            ArknightsApplication.LOGGER.warn("[account] retro 周补给同步失败: {}", e.toString());
                        }
                        userDao.setUserData(uid, UserSyncData);
                        LOGGER.info("[syncData] 已补齐 rlv2（集成战略）节点");
                    }
                    // 历史坏数据自愈：rlv2.outer.*.record.bandCnt 旧结构 {band:int} → {band:{ending:int}}（客户端强类型）
                    if (com.hypergryph.arknights.game.rlv2.repairOuterRecords(UserSyncData)) {
                        userDao.setUserData(uid, UserSyncData);
                        LOGGER.info("[syncData] rlv2.outer.record 字段类型已修正（bandCnt 嵌套结构）");
                    }
                    // 局内状态自愈：卡住的 GAME_SETTLE 待办 / PENDING 空待办
                    if (com.hypergryph.arknights.game.rlv2.repairCurrent(UserSyncData)) {
                        boolean friendFlagChanged = calibrateFriendRequestFlag(UserSyncData, uid);
                        boolean retroChanged = false;
                        try {
                            retroChanged = com.hypergryph.arknights.game.retro.syncRetroWeekly(UserSyncData);
                        } catch (Exception e) {
                            ArknightsApplication.LOGGER.warn("[account] retro 周补给同步失败: {}", e.toString());
                        }
                        userDao.setUserData(uid, UserSyncData);
                        LOGGER.info("[syncData] 集成战略局内状态已自愈");
                    }
                } catch (Exception e) {
                    LOGGER.warn("[syncData] rlv2 节点自愈失败: " + e.toString());
                }
                try {
                    com.hypergryph.arknights.game.social.repairAssistColumn(UserSyncData, uid);
                } catch (Exception e) {
                    LOGGER.warn("[syncData] 助战列自愈失败: " + e.toString());
                }
                Long ts = ArknightsApplication.getTimestamp();
                Long lastLogin = UserSyncData.getJSONObject("status").getLong("lastOnlineTs");
                if (lastLogin == null) {
                    // 老存档可能没有 lastOnlineTs，按「刚登录过」处理，别 NPE
                    lastLogin = ts;
                    UserSyncData.getJSONObject("status").put("lastOnlineTs", ts);
                }
                Long lastCKTs = UserSyncData.getJSONObject("status").getLong("lastCheckInTs");
                if (lastCKTs == null) {
                    // 老存档可能没有 lastCheckInTs：按「从未签到」处理，判定用 0 而不是 null
                    lastCKTs = 0L;
                    UserSyncData.getJSONObject("status").put("lastCheckInTs", 0L);
                }
                // ── 跨月签到组 / 每日信用结算 / ACT9D0+tshop 补齐 / 过期消耗品清理 ──
                try {
                    boolean ckChanged = syncMonthlyCheckInGroup(UserSyncData, ts);
                    boolean creditChanged = applyDailySocialCreditReset(UserSyncData, ts);
                    boolean actChanged = repairActiveAct9D0AndTshop(UserSyncData, ts);
                    boolean consumableChanged = cleanupExpiredConsumables(UserSyncData, ts);
                    boolean towerChanged = com.hypergryph.arknights.game.tower
                            .syncSeason(UserSyncData, ts);
                    // 记录修复区块/足迹节点自愈（按 retro_table 补 block{locked:1,open:1} 与 trail）
                    int retroBlockFixed = com.hypergryph.arknights.game.retro.syncRetroBlocks(UserSyncData);
                    // 异格任务状态自愈（0 UNCOMPLETE → 1 FULLFILLED，条件达成后客户端才出现「领取」）
                    int spCharMissionFixed = com.hypergryph.arknights.game.charBuild
                            .syncSpCharMissionStates(UserSyncData);
                    if (ckChanged || creditChanged || actChanged || consumableChanged || towerChanged
                            || retroBlockFixed > 0 || spCharMissionFixed > 0) {
                        LOGGER.info("[syncData] uid={} 自愈：签到组={} 信用结算={} ACT9D0/tshop={} 过期消耗品={} 保全赛季={} 记录修复区块={} 异格任务={}",
                                uid, ckChanged, creditChanged, actChanged, consumableChanged, towerChanged,
                                retroBlockFixed, spCharMissionFixed);
                    }
                } catch (Exception e) {
                    LOGGER.warn("[syncData] 签到/信用/活动/消耗品自愈失败: " + e.toString());
                }
                // 老存档缺节点时链式解引用会空指针（audit-d）
                com.hypergryph.arknights.game.autoChessPerm
                        .ensurePath(UserSyncData, "autochessPerm", "seasons", "act3autochess");
                String ACPVer = UserSyncData.getJSONObject("autochessPerm").getJSONObject("seasons").getJSONObject("act3autochess").getString("versionId");
                if (ACPVer.equals("V3_1")) {
                    try {
                        UserSyncData.getJSONObject("autochessPerm").getJSONObject("seasons").getJSONObject("act3autochess").put("versionId", "V3_1_1");
                        UserSyncData.getJSONObject("autochessPerm").put("latestVersion", "V3_1_1");
                    } catch (Exception e) {
                        LOGGER.warn("[syncData] 卫戍协议版本更新失败: " + e.toString());
                    }
                }
                // ── 每日重置与「每日签到」彻底解耦 ──
                // 演习券 / 碎石回体 / 开服链式登录 / 活动签到 / V3 签到任务：
                //   统一由 applyDailyReset 用官服 status.lastRefreshTs（Asia/Shanghai 04:00 业务日）驱动；
                // 每日签到 canCheckIn：只认 status.lastCheckInTs（原先误用 lastOnlineTs，重登即重复重置）。
                try {
                    if (applyDailyReset(UserSyncData, ts)) {
                        LOGGER.info("[syncData] uid={} 已跨 04:00 业务日：演习券/碎石/活动签到/链式登录已重置", uid);
                    }
                } catch (Exception e) {
                    LOGGER.warn("[syncData] 跨日重置失败: " + e.toString());
                }
                // Suppress daily logins, beginner missions, and newbie packs; unlock full enemy database & album/stronghold; restore any mid-battle level cap
                suppressDailyAndNewbieSystems(UserSyncData);
                com.hypergryph.arknights.game.shop.refreshLowShopGroup(UserSyncData, null);
                ArknightsApplication.unlockAllEnemies(UserSyncData);
                com.hypergryph.arknights.CollectionAdminController.unlockAllAlbumAndStronghold(UserSyncData, uid);
                com.hypergryph.arknights.core.function.StageLevelCap.takeSent(UserSyncData);
                if (!isGlobal) {
                    com.hypergryph.arknights.core.region.RegionView.continueWaitingRun(UserSyncData);
                }
                com.hypergryph.arknights.core.function.StoryAtlasHelper.catchUpAtLogin(UserSyncData, uid, isGlobal);
                JSONObject stObj = UserSyncData.getJSONObject("status");
                if (stObj != null && stObj.getIntValue("friendNumLimit") < 500) {
                    stObj.put("friendNumLimit", 500);
                }
                UserSyncData.getJSONObject("status").put("lastOnlineTs", ts);
                UserSyncData.getJSONObject("status").put("lastRefreshTs", ts);
                UserSyncData.getJSONObject("pushFlags").put("status", ts);

                JSONArray missionBecame = com.hypergryph.arknights.core.function.MissionHelper
                        .refreshActiveMissions(UserSyncData);
                if (!missionBecame.isEmpty()) {
                    LOGGER.info("[MissionHelper] syncData 自愈任务: " + missionBecame.toJSONString());
                }

                try {
                    com.hypergryph.arknights.game.building.grantTutorialKit(UserSyncData);
                } catch (Exception ignored) {
                }

                try {
                    int fixedRooms = com.hypergryph.arknights.game.building.repairAutoRooms(UserSyncData);
                    if (fixedRooms > 0) {
                        LOGGER.info("[building] syncData 修复自动房间槽 {} 个", fixedRooms);
                    }
                } catch (Exception ignored) {
                }

                try {
                    if (resetIfNeeded(UserSyncData)) {
                        LOGGER.info("[syncData] uid={} 周/月礼包商店已按周期重置", uid);
                    }
                } catch (Exception e) {
                    LOGGER.warn("[syncData] 周/月礼包商店重置失败: {}", e.toString());
                }

                // 登录自愈：双 UP 选调节点（老存档只有 gacha.normal.cnt，没有 gacha.double）
                try {
                    int doubleRepaired = com.hypergryph.arknights.game.gacha.repairDoubleGachaState(UserSyncData);
                    if (doubleRepaired > 0) {
                        LOGGER.info("[syncData] 选调节点自愈 " + doubleRepaired + " 个池");
                    }
                } catch (Exception e) {
                    LOGGER.warn("[syncData] 选调节点自愈失败: " + e.toString());
                }

                // 登录自愈：补标连带通关的剧情环境关 + 按条件表补解锁（第 11 章起卡关的老存档）
                try {
                    int[] stageRepair = com.hypergryph.arknights.game.quest.repairStageProgress(UserSyncData);
                    if (stageRepair[0] > 0 || stageRepair[1] > 0) {
                        LOGGER.info("[syncData] 关卡自愈：连带标记 " + stageRepair[0]
                                + " 张，条件解锁 " + stageRepair[1] + " 张");
                    }
                } catch (Exception e) {
                    LOGGER.warn("[syncData] 关卡自愈失败: " + e.toString());
                }

                try {
                    if (com.hypergryph.arknights.game.crisisV2.ensureUserCrisisV2(UserSyncData)) {
                        LOGGER.info("[crisisV2] syncData uid={} 已自愈危机合约 V2 赛季结构", uid);
                    }
                    if (migrateLegacyCrisisV2Snapshots(UserSyncData)) {
                        LOGGER.info("[crisisV2] syncData uid={} 已迁移历史常驻图快照至内部节点", uid);
                    }
                } catch (Exception e) {
                    LOGGER.warn("[crisisV2] syncData 自愈失败: {}", e.toString());
                }

                try {
                    if (com.hypergryph.arknights.game.recalRune.ensureUserRecalRune(UserSyncData)) {
                        LOGGER.info("[recalRune] syncData uid={} 已自愈全息作战矩阵结构", uid);
                    }
                } catch (Exception e) {
                    LOGGER.warn("[recalRune] syncData 自愈失败: {}", e.toString());
                }

                try {
                    if (com.hypergryph.arknights.core.function.MedalHelper.syncOnLogin(UserSyncData)) {
                        LOGGER.info("[MedalHelper] syncData uid={} 已回溯同步蚀刻章进度", uid);
                    }
                } catch (Exception e) {
                    LOGGER.warn("[MedalHelper] syncData 回溯同步失败: {}", e.toString());
                }

                try {
                    int unlockedCosmetics = com.hypergryph.arknights.core.function.CosmeticUnlockHelper.syncUser(UserSyncData, uid);
                    if (unlockedCosmetics > 0) {
                        LOGGER.info("[CosmeticUnlock] syncData uid={} granted {} missing cosmetics/furnitures", uid, unlockedCosmetics);
                    }
                } catch (Exception e) {
                    LOGGER.warn("[CosmeticUnlock] syncData sync failed: {}", e.toString());
                }

                try {
                    int archiveMails = com.hypergryph.arknights.core.function.ArchiveMailHelper.syncForUser(uid, UserSyncData, isGlobal);
                    if (archiveMails > 0) {
                        LOGGER.info("[ArchiveMail] syncData uid={} delivered {} recovered operator/special mails", uid, archiveMails);
                    }
                } catch (Exception e) {
                    LOGGER.warn("[ArchiveMail] syncData sync failed: {}", e.toString());
                }

                try {
                    long mcardNow = ArknightsApplication.getTimestamp();
                    com.hypergryph.arknights.core.monthlycard.MonthlyCard.alignToServerTime(UserSyncData, mcardNow);
                    if (com.hypergryph.arknights.core.monthlycard.MonthlyCard.isActive(UserSyncData, mcardNow)) {
                        com.hypergryph.arknights.core.monthlycard.MonthlyCard.grantDailyBonus(
                                UserSyncData, com.hypergryph.arknights.core.monthlycard.MonthlyCard.currentCardId());
                    }
                } catch (Exception e) {
                    LOGGER.warn("[MonthlyCard] syncData sync failed: {}", e.toString());
                }

                // 自愈 status.uid 为字符串，避免早期绑定昵称写入数值类型
                JSONObject stNodeForUid = UserSyncData.getJSONObject("status");
                if (stNodeForUid != null) {
                    Object curUidObj = stNodeForUid.get("uid");
                    String uidStr = String.valueOf(uid);
                    if (!(curUidObj instanceof String) || ((String) curUidObj).isEmpty()) {
                        stNodeForUid.put("uid", uidStr);
                    }
                }

                // Keep STORY_REVIEW_COIN & retro.coin topped up so Archives & Terminal unlocking are never time-gated
                JSONObject invObj = UserSyncData.getJSONObject("inventory");
                if (invObj != null && invObj.getIntValue("STORY_REVIEW_COIN") < 99) {
                    invObj.put("STORY_REVIEW_COIN", 99);
                }
                JSONObject retroObj = UserSyncData.getJSONObject("retro");
                if (retroObj != null && retroObj.getIntValue("coin") < 3) {
                    retroObj.put("coin", 3);
                }
                // Ensure both SANDBOX_V2 and SANDBOX_V3 templates exist for Reclamation Algorithm
                try {
                    sandboxPerm.ensureSandboxPerm(UserSyncData);
                } catch (Exception e) {
                    LOGGER.warn("[account] ensureSandboxPerm failed: {}", e.toString());
                }

                try {
                    boolean friendFlagChanged = calibrateFriendRequestFlag(UserSyncData, uid);
                    boolean retroChanged = false;
                    try {
                        retroChanged = com.hypergryph.arknights.game.retro.syncRetroWeekly(UserSyncData);
                    } catch (Exception e) {
                        ArknightsApplication.LOGGER.warn("[account] retro 周补给同步失败: {}", e.toString());
                    }
                    userDao.setUserData(uid, UserSyncData);
                } catch (Exception e) {
                    LOGGER.error("写入用户数据失败, UID: " + uid, e);
                    return createErrorResponse(2, "数据存储失败");
                }

                // 出站副本剥离内部持久化键，确保落库保留而客户端不接收未知顶层键
                JSONObject outboundUser = new JSONObject(true);
                outboundUser.putAll(UserSyncData);
                outboundUser.remove("_medalMeta");
                outboundUser.remove("_crisisV2Snapshots");
                outboundUser.remove("_storyAtlasClaimed");
                outboundUser.remove(com.hypergryph.arknights.core.function.StoryAtlasHelper.PENDING_KEY);
                outboundUser.remove(com.hypergryph.arknights.core.region.RegionView.WAITING_RUN);
                outboundUser.remove(com.hypergryph.arknights.core.function.StageLevelCap.LEGACY_KEY);
                outboundUser.remove(com.hypergryph.arknights.core.function.StageLevelCap.SENT_KEY);
                // 生息演算引擎私有计数节点（sandboxPermMeta.bossKillsByDiff 等）：仅服务端持久化用，官方无此顶层键 → 不下发
                outboundUser.remove("sandboxPermMeta");

                JSONObject result = new JSONObject(true);
                JSONObject playerDataDelta = new JSONObject(true);
                playerDataDelta.put("deleted", new JSONObject(true));  // 空对象而非null
                playerDataDelta.put("modified", new JSONObject(true)); // 空对象而非null
                result.put("playerDataDelta", playerDataDelta);
                result.put("result", 0);
                result.put("ts", ts);
                result.put("user", outboundUser);
                LOGGER.info("用户数据同步成功, UID: " + uid);
                return result;
            }
        }
        return new JSONObject();
    }

    // ───────────────────── 登录/轮询自愈方法组 ─────────────────────

    /** 官服 gamedata_const.creditLimit（信用点自然上限 300） */
    private static volatile Integer CREDIT_LIMIT_CACHE = null;

    private static int creditLimit() {
        if (CREDIT_LIMIT_CACHE != null) {
            return CREDIT_LIMIT_CACHE;
        }
        int limit = 300;
        try {
            String raw = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(
                    System.getProperty("user.dir") + "/data/excel/gamedata_const.json")),
                    java.nio.charset.StandardCharsets.UTF_8);
            JSONObject gc = JSONObject.parseObject(raw);
            if (gc != null && gc.getIntValue("creditLimit") > 0) {
                limit = gc.getIntValue("creditLimit");
            }
        } catch (Exception e) {
            LOGGER.warn("[account] 读取 gamedata_const.creditLimit 失败，用默认 300: {}", e.toString());
        }
        CREDIT_LIMIT_CACHE = limit;
        return limit;
    }

    /** activity_table.basicInfo 缓存（活动类型/时间窗） */
    private static volatile JSONObject ACT_BASIC_INFO_CACHE = null;
    private static volatile long ACT_BASIC_INFO_TS = -1L;

    private static JSONObject actBasicInfo() {
        long ts = ArknightsApplication.lastReloadTs;
        if (ACT_BASIC_INFO_CACHE != null && ACT_BASIC_INFO_TS == ts) {
            return ACT_BASIC_INFO_CACHE;
        }
        synchronized (account.class) {
            if (ACT_BASIC_INFO_CACHE != null && ACT_BASIC_INFO_TS == ts) {
                return ACT_BASIC_INFO_CACHE;
            }
            JSONObject basic = new JSONObject(true);
            try {
                String raw = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(
                        System.getProperty("user.dir") + "/data/excel/activity_table.json")),
                        java.nio.charset.StandardCharsets.UTF_8);
                JSONObject table = JSONObject.parseObject(raw);
                JSONObject b = table == null ? null : table.getJSONObject("basicInfo");
                if (b != null) {
                    basic = b;
                }
            } catch (Exception e) {
                LOGGER.warn("[account] 读取 activity_table.basicInfo 失败: {}", e.toString());
            }
            ACT_BASIC_INFO_CACHE = basic;
            ACT_BASIC_INFO_TS = ts;
            return basic;
        }
    }

    /**
     * 每月签到组按 {@code checkin_table.json} 的真实时间窗
     * （{@code signStartTime}/{@code signEndTime}）切换。
     * <ul>
     *   <li>跨入新的签到组：写回新 groupId、{@code checkInRewardIndex=0}、
     *       {@code checkInHistory=[]}（新月重新从第 1 天签）；</li>
     *   <li>同一组但历史比本月已过的 04:00 业务日还长（老存档跨月没切组攒下来的假记录）：
     *       截断到至多 {@link com.hypergryph.arknights.core.work.checkNeedChangeGroup#daysElapsedInMonth(long)}
     *       条，并把 rewardIndex 收敛到 history.size()。</li>
     * </ul>
     *
     * @return 是否发生变更
     */
    private static boolean syncMonthlyCheckInGroup(JSONObject userData, long nowSec) {
        if (userData == null) {
            return false;
        }
        JSONObject checkIn = userData.getJSONObject("checkIn");
        if (checkIn == null) {
            checkIn = new JSONObject(true);
            userData.put("checkIn", checkIn);
        }
        String activeGroup = com.hypergryph.arknights.core.work.checkNeedChangeGroup
                .resolveActiveGroup(nowSec);
        if (activeGroup == null || activeGroup.isEmpty()) {
            return false;
        }
        boolean changed = false;
        String current = checkIn.getString("checkInGroupId");
        if (!activeGroup.equals(current)) {
            checkIn.put("checkInGroupId", activeGroup);
            checkIn.put("checkInRewardIndex", 0);
            checkIn.put("checkInHistory", new JSONArray());
            changed = true;
            LOGGER.info("[account] 签到组跨月切换：{} → {}（now={}）", current, activeGroup, nowSec);
        } else {
            int maxDays = com.hypergryph.arknights.core.work.checkNeedChangeGroup
                    .daysElapsedInMonth(nowSec);
            JSONArray history = checkIn.getJSONArray("checkInHistory");
            if (history != null && history.size() > maxDays) {
                JSONArray trimmed = new JSONArray();
                for (int i = 0; i < maxDays; i++) {
                    trimmed.add(history.get(i));
                }
                checkIn.put("checkInHistory", trimmed);
                changed = true;
                LOGGER.info("[account] 签到历史越界截断：{} → {}（本月已过 {} 天 04:00）",
                        history.size(), maxDays, maxDays);
                history = trimmed;
            }
            int idx = checkIn.getIntValue("checkInRewardIndex");
            int size = history == null ? 0 : history.size();
            if (idx > size) {
                checkIn.put("checkInRewardIndex", size);
                changed = true;
            }
        }
        return changed;
    }

    /** 宿舍总氛围 → 昨日信用点（官服口径：每间 min(50, 10 + round(min(5000, comfort) * 40 / 5000))） */
    private static int dormComfortCredit(JSONObject userData) {
        JSONObject building = userData == null ? null : userData.getJSONObject("building");
        JSONObject rooms = building == null ? null : building.getJSONObject("rooms");
        JSONObject dorms = rooms == null ? null : rooms.getJSONObject("DORMITORY");
        if (dorms == null) {
            return 0;
        }
        int total = 0;
        for (String slot : dorms.keySet()) {
            JSONObject room = dorms.getJSONObject(slot);
            if (room == null) {
                continue;
            }
            int comfort = room.getIntValue("comfort");
            if (comfort <= 0) {
                continue;
            }
            int capped = Math.min(5000, comfort);
            int per = (int) (10 + Math.round(capped * 40.0 / 5000.0));
            total += Math.min(50, per);
        }
        return total;
    }

    /** 已挂助战槽位 → 昨日信用点（每槽 +20，合计上限 60；与存档值取高，封顶 90） */
    private static int assistCredit(JSONObject userData) {
        JSONObject social = userData == null ? null : userData.getJSONObject("social");
        JSONArray list = social == null ? null : social.getJSONArray("assistCharList");
        int slots = 0;
        if (list != null) {
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i) != null) {
                    slots++;
                }
            }
        }
        return Math.min(60, slots * 20);
    }

    /**
     * 每 04:00 业务日跨日时结算 {@code social.yesterdayReward}：
     * <ol>
     *   <li>{@code status.socialPoint} 超过 {@code creditLimit}（官服 300）时衰减回上限；</li>
     *   <li>{@code comfortAmount} = 已建宿舍氛围累加（4 间满氛围 5000 = 200，官服存档实测
     *       2 间 comfort=750 宿舍 → 16+16=32）；</li>
     *   <li>{@code assistAmount} = 助战槽位 ×20（上限 60），与存档值取高、封顶 90；</li>
     *   <li>置 {@code canReceive=1}，客户端主界面即可领昨日信用。</li>
     * </ol>
     * 用 {@code status.lastRefreshTs}（官服已有字段）判断是否已经跨过 04:00，避免同一天反复重置
     * 变成无限信用。本方法由 syncData / syncStatus 调用，读取的是写入前的老 lastRefreshTs。
     *
     * @return 是否发生变更
     */
    private static boolean applyDailySocialCreditReset(JSONObject userData, long nowSec) {
        if (userData == null) {
            return false;
        }
        JSONObject status = userData.getJSONObject("status");
        JSONObject social = userData.getJSONObject("social");
        if (status == null || social == null) {
            return false;
        }
        long lastRefresh = status.getLongValue("lastRefreshTs");
        if (lastRefresh > 0
                && com.hypergryph.arknights.core.work.checkNeedChangeGroup
                .businessDate(lastRefresh).equals(
                        com.hypergryph.arknights.core.work.checkNeedChangeGroup.businessDate(nowSec))) {
            return false;
        }
        boolean changed = false;
        JSONObject yesterday = social.getJSONObject("yesterdayReward");
        if (yesterday == null) {
            yesterday = new JSONObject(true);
            yesterday.put("canReceive", 0);
            yesterday.put("assistAmount", 0);
            yesterday.put("comfortAmount", 0);
            yesterday.put("first", 0);
            social.put("yesterdayReward", yesterday);
            changed = true;
        }
        int comfort = dormComfortCredit(userData);
        int prevComfort = yesterday.getIntValue("comfortAmount");
        if (comfort != prevComfort) {
            yesterday.put("comfortAmount", comfort);
            changed = true;
        }
        int assist = Math.min(90, Math.max(yesterday.getIntValue("assistAmount"),
                assistCredit(userData)));
        if (assist != yesterday.getIntValue("assistAmount")) {
            yesterday.put("assistAmount", assist);
            changed = true;
        }
        if (yesterday.getIntValue("canReceive") != 1) {
            yesterday.put("canReceive", 1);
            changed = true;
        }
        int limit = creditLimit();
        if (status.getIntValue("socialPoint") > limit) {
            LOGGER.info("[account] 信用点超上限衰减：{} → {}", status.getIntValue("socialPoint"), limit);
            status.put("socialPoint", limit);
            changed = true;
        }
        if (changed) {
            LOGGER.info("[account] 昨日信用结算：comfort={} assist={} canReceive=1（跨 04:00 业务日）",
                    comfort, assist);
        }
        return changed;
    }

    /**
     * 给老存档补齐未结束的 TYPE_ACT9D0 活动与对应 {@code tshop.shop_<actId>} 节点。
     * 活动节点形状照官服存档：{@code activity.TYPE_ACT9D0.<actId> = {coin, favorList, news}}；
     * 模板商店节点形状：{@code tshop.shop_<actId> = {coin, info, progressInfo}}。
     * 覆盖 2026-12 的 {@code act56side} 与 2026-12-16 开启的复刻 {@code act47sre}。
     *
     * @return 是否发生变更
     */
    public static boolean repairActiveAct9D0AndTshop(JSONObject userData, long nowSec) {
        if (userData == null) {
            return false;
        }
        JSONObject basic = actBasicInfo();
        if (basic == null || basic.isEmpty()) {
            return false;
        }
        JSONObject activity = userData.getJSONObject("activity");
        if (activity == null) {
            activity = new JSONObject(true);
            userData.put("activity", activity);
        }
        JSONObject actGroup = activity.getJSONObject("TYPE_ACT9D0");
        if (actGroup == null) {
            actGroup = new JSONObject(true);
            activity.put("TYPE_ACT9D0", actGroup);
        }
        JSONObject tshop = userData.getJSONObject("tshop");
        if (tshop == null) {
            tshop = new JSONObject(true);
            userData.put("tshop", tshop);
        }
        boolean changed = false;
        for (String actId : basic.keySet()) {
            JSONObject info = basic.getJSONObject(actId);
            if (info == null) {
                continue;
            }
            String type = info.getString("type");
            if (type == null || type.isEmpty()) {
                continue;
            }
            long startTs = info.getLongValue("startTime");
            long endTs = Math.max(info.getLongValue("endTime"), info.getLongValue("rewardEndTime"));

            if ("TYPE_ACT9D0".equals(type)) {
                if (endTs > 0 && nowSec > endTs) {
                    continue;
                }
                if (actGroup.getJSONObject(actId) == null) {
                    JSONObject st = new JSONObject(true);
                    st.put("coin", 0);
                    st.put("favorList", new JSONArray());
                    st.put("news", new JSONObject(true));
                    actGroup.put(actId, st);
                    changed = true;
                    LOGGER.info("[account] 补齐活动节点 TYPE_ACT9D0.{}", actId);
                }
                String shopId = info.getString("templateShopId");
                if (shopId == null || shopId.isEmpty()) {
                    shopId = "shop_" + actId;
                }
                if (tshop.getJSONObject(shopId) == null) {
                    JSONObject shop = new JSONObject(true);
                    shop.put("coin", 0);
                    shop.put("info", new JSONArray());
                    shop.put("progressInfo", new JSONObject(true));
                    tshop.put(shopId, shop);
                    changed = true;
                    LOGGER.info("[account] 补齐模板商店节点 tshop.{}", shopId);
                }
                continue;
            }

            // General active-window initialization for non-TYPE_ACT9D0 playable events & special modes
            boolean inWindow = (startTs <= 0 || nowSec >= startTs - 86400L) && (endTs <= 0 || nowSec <= endTs + 86400L);
            if (!inWindow) {
                continue;
            }
            if ("MINISTORY".equals(type) || "TYPE_ACT4D0".equals(type)
                    || "TYPE_ACT53SIDE".equals(type) || "TYPE_ACT55SIDE".equals(type)) {
                JSONObject bucket = activity.getJSONObject(type);
                if (bucket == null) {
                    bucket = new JSONObject(true);
                    activity.put(type, bucket);
                }
                if (bucket.getJSONObject(actId) == null) {
                    JSONObject st = new JSONObject(true);
                    st.put("coin", 0);
                    st.put("favorList", new JSONArray());
                    st.put("news", new JSONObject(true));
                    bucket.put(actId, st);
                    changed = true;
                    LOGGER.info("[account] 补齐活动节点 {}.{}", type, actId);
                }
                String shopId = info.getString("templateShopId");
                if (shopId == null || shopId.isEmpty()) {
                    shopId = "shop_" + actId;
                }
                if (tshop.getJSONObject(shopId) == null) {
                    JSONObject shop = new JSONObject(true);
                    shop.put("coin", 0);
                    shop.put("info", new JSONArray());
                    shop.put("progressInfo", new JSONObject(true));
                    tshop.put(shopId, shop);
                    changed = true;
                }
            } else if ("APRIL_FOOL".equals(type)) {
                JSONObject bucket = activity.getJSONObject("APRIL_FOOL");
                if (bucket == null) {
                    bucket = new JSONObject(true);
                    activity.put("APRIL_FOOL", bucket);
                }
                if (bucket.getJSONObject(actId) == null) {
                    JSONObject st = new JSONObject(true);
                    st.put("stages", new JSONObject(true));
                    st.put("rewards", new JSONArray());
                    bucket.put(actId, st);
                    changed = true;
                    LOGGER.info("[account] 补齐愚人节活动节点 APRIL_FOOL.{}", actId);
                }
            } else if ("BOSS_RUSH".equals(type)) {
                JSONObject bucket = activity.getJSONObject("BOSS_RUSH");
                if (bucket == null) {
                    bucket = new JSONObject(true);
                    activity.put("BOSS_RUSH", bucket);
                }
                if (bucket.getJSONObject(actId) == null) {
                    JSONObject st = new JSONObject(true);
                    st.put("stage", new JSONObject(true));
                    JSONObject relic = new JSONObject(true);
                    relic.put("select", "");
                    relic.put("unlock", new JSONArray());
                    st.put("relic", relic);
                    JSONObject ms = new JSONObject(true);
                    ms.put("point", 0);
                    ms.put("got", new JSONArray());
                    st.put("milestone", ms);
                    bucket.put(actId, st);
                    changed = true;
                    LOGGER.info("[account] 补齐引航者试炼节点 BOSS_RUSH.{}", actId);
                }
            } else if ("VEC_BREAK_V2".equals(type) || "TYPE_ACT42D0".equals(type) || "INTERLOCK".equals(type)
                    || "ARCADE".equals(type) || "ENEMY_DUEL".equals(type) || "HALFIDLE_VERIFY1".equals(type)
                    || "ACT_FOOTBALL".equals(type) || "ARK_HUB".equals(type) || "ACT_DP".equals(type)
                    || "MULTIPLAY".equals(type) || "MULTIPLAY_VERIFY2".equals(type) || "MULTIPLAY_V3".equals(type)) {
                JSONObject bucket = activity.getJSONObject(type);
                if (bucket == null) {
                    bucket = new JSONObject(true);
                    activity.put(type, bucket);
                }
                if (bucket.getJSONObject(actId) == null) {
                    JSONObject st = new JSONObject(true);
                    st.put("stages", new JSONObject(true));
                    st.put("defend", new JSONObject(true));
                    st.put("buffs", new JSONArray());
                    JSONObject ms = new JSONObject(true);
                    ms.put("point", 0);
                    ms.put("got", new JSONArray());
                    st.put("milestone", ms);
                    bucket.put(actId, st);
                    changed = true;
                    LOGGER.info("[account] 补齐特殊模式节点 {}.{}", type, actId);
                }
            } else if ("CHECKIN_ONLY".equals(type) || "CHECKIN_VIDEO".equals(type)
                    || "LOGIN_ONLY".equals(type) || "PRAY_ONLY".equals(type)
                    || "COLLECTION".equals(type) || "CHECKIN_ACCESS".equals(type)
                    || "UNIQUE_ONLY".equals(type) || "CHECKIN_VS".equals(type)
                    || "BLESS_ONLY".equals(type)) {
                // Bring back event-specific companion logins, check-ins, lucky walls & collections active in this event window
                JSONObject bucket = activity.getJSONObject(type);
                if (bucket == null) {
                    bucket = new JSONObject(true);
                    activity.put(type, bucket);
                }
                if (bucket.getJSONObject(actId) == null) {
                    JSONObject st = new JSONObject(true);
                    if ("CHECKIN_ONLY".equals(type) || "CHECKIN_VIDEO".equals(type) || "CHECKIN_ACCESS".equals(type)) {
                        JSONArray hist = new JSONArray();
                        hist.add(1);
                        st.put("history", hist);
                        st.put("lastTs", nowSec - 86400L);
                    } else if ("LOGIN_ONLY".equals(type)) {
                        st.put("reward", 0);
                    } else if ("PRAY_ONLY".equals(type)) {
                        st.put("lastTs", 0L);
                        st.put("praying", false);
                        st.put("prayArray", new JSONArray());
                        st.put("prayDaily", 2);
                        st.put("prayMaxIndex", 0);
                    } else if ("COLLECTION".equals(type)) {
                        st.put("point", 0);
                        st.put("history", new JSONObject(true));
                    }
                    bucket.put(actId, st);
                    changed = true;
                    LOGGER.info("[account] 补齐伴生活动节点 {}.{}", type, actId);
                }
            }
        }
        // Always refresh active event check-ins (works even when time-traveling backward!)
        try {
            com.hypergryph.arknights.game.activity.refreshCheckInActivities(userData);
        } catch (Exception e) {
            LOGGER.warn("[account] 活动签到刷新失败: {}", e.toString());
        }
        // Seed any missing ACTIVITY missions for currently active events
        try {
            JSONObject actTable = com.hypergryph.arknights.game.activity.activityTable();
            JSONArray missionData = actTable == null ? null : actTable.getJSONArray("missionData");
            JSONObject missionNode = userData.getJSONObject("mission");
            JSONObject missions = missionNode == null ? null : missionNode.getJSONObject("missions");
            JSONObject actMissions = missions == null ? null : missions.getJSONObject("ACTIVITY");
            if (missionData != null && actMissions != null) {
                for (int i = 0; i < missionData.size(); i++) {
                    JSONObject m = missionData.getJSONObject(i);
                    if (m == null) continue;
                    String mId = m.getString("id");
                    String mGrp = m.getString("missionGroup");
                    if (mId == null || mGrp == null || actMissions.containsKey(mId)) continue;
                    JSONObject bi = basic.getJSONObject(mGrp);
                    if (bi == null) continue;
                    long st = bi.getLongValue("startTime");
                    long en = Math.max(bi.getLongValue("endTime"), bi.getLongValue("rewardEndTime"));
                    if ((st <= 0 || nowSec >= st - 86400L) && (en <= 0 || nowSec <= en + 86400L)) {
                        JSONObject entry = new JSONObject(true);
                        entry.put("state", 1);
                        JSONArray prog = new JSONArray();
                        JSONObject p0 = new JSONObject(true);
                        p0.put("target", 1);
                        p0.put("value", 0);
                        prog.add(p0);
                        entry.put("progress", prog);
                        actMissions.put(mId, entry);
                        changed = true;
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.warn("[account] 活动任务补齐失败: {}", e.toString());
        }
        if (com.hypergryph.arknights.core.function.CollabActivityHelper.ensureCollabActivities(userData, nowSec)) {
            changed = true;
        }
        return changed;
    }

    /**
     * 清理 {@code userData.consumable} 里
     * {@code ts > 0 && now >= ts}（到期限时消耗品）或 {@code count <= 0}（耗尽实例）的槽位。
     * consumable 形状是 {@code {itemId: {slotId: {ts, count}}}}（官方是槽位对象，不是整数计数）。
     *
     * @return 清理掉的槽位数
     */
    private static boolean cleanupExpiredConsumables(JSONObject userData, long nowSec) {
        if (userData == null) {
            return false;
        }
        JSONObject consumable = userData.getJSONObject("consumable");
        if (consumable == null) {
            return false;
        }
        int removed = 0;
        for (String itemId : new ArrayList<>(consumable.keySet())) {
            JSONObject bucket = consumable.getJSONObject(itemId);
            if (bucket == null) {
                continue;
            }
            for (String slot : new ArrayList<>(bucket.keySet())) {
                JSONObject entry = bucket.getJSONObject(slot);
                if (entry == null) {
                    continue;
                }
                long ts = entry.getLongValue("ts");
                int count = entry.getIntValue("count");
                if ((ts > 0 && nowSec >= ts) || count <= 0) {
                    bucket.remove(slot);
                    removed++;
                }
            }
            if (bucket.isEmpty()) {
                consumable.remove(itemId);
            }
        }
        if (removed > 0) {
            LOGGER.info("[account] 清理过期/耗尽消耗品槽位 {} 个", removed);
        }
        return removed > 0;
    }

    /**
     * 将历史存档中挂载在 crisisV2.seasons.<sid>.permanent.snapshot 的快照迁入顶层 _crisisV2Snapshots，
     * 避免未知字段污染常驻图节点导致客户端反序列化异常。
     */
    private static boolean migrateLegacyCrisisV2Snapshots(JSONObject userData) {
        if (userData == null) {
            return false;
        }
        JSONObject crisisV2 = userData.getJSONObject("crisisV2");
        JSONObject seasons = crisisV2 == null ? null : crisisV2.getJSONObject("seasons");
        if (seasons == null || seasons.isEmpty()) {
            return false;
        }
        boolean migrated = false;
        for (String sid : new ArrayList<>(seasons.keySet())) {
            JSONObject sn = seasons.getJSONObject(sid);
            JSONObject pMap = sn == null ? null : sn.getJSONObject("permanent");
            if (pMap != null && pMap.containsKey("snapshot")) {
                Object legacySnap = pMap.remove("snapshot");
                if (legacySnap instanceof JSONObject) {
                    JSONObject snaps = userData.getJSONObject("_crisisV2Snapshots");
                    if (snaps == null) {
                        snaps = new JSONObject(true);
                        userData.put("_crisisV2Snapshots", snaps);
                    }
                    if (!snaps.containsKey(sid)) {
                        snaps.put(sid, legacySnap);
                    }
                }
                migrated = true;
            }
        }
        return migrated;
    }

    private JSONObject createErrorResponse(int code, String message) {
        JSONObject result = new JSONObject(true);
        result.put("result", code);
        result.put("error", message);
        return result;
    }

    @PostMapping(
            value = {"/syncStatus"},
            produces = {"application/json;charset=UTF-8"}
    )
    public JSONObject SyncStatus(@RequestHeader(value = "secret", required = false)String secret,@RequestBody JSONObject JsonBody, HttpServletResponse response, HttpServletRequest request) {
        String clientIp = ArknightsApplication.getIpAddr(request);
        LOGGER.info("[/" + clientIp + "] /account/syncStatus");
        LOGGER.info("SyncS" + JsonBody);
        //String secret = ArknightsApplication.getSecretByIP(clientIp);
        if (!ArknightsApplication.enableServer) {
            response.setStatus(400);
            JSONObject result = new JSONObject(true);
            result.put("statusCode", 400);
            result.put("error", "Bad Request");
            result.put("message", "server is close");
            return result;
        } else {
            List<Account> Accounts = userDao.queryAccountBySecret(secret);
            if (Accounts.size() != 1) {
                return createErrorResponse(2, "无法查询到此账户");
            }
            synchronized (ArknightsApplication.userLock(Accounts.get(0).getUid())) {
                // 账号锁 + 锁内重读（syncData/syncStatus 并发会把自愈结果互相覆盖）
                Accounts = userDao.queryAccountBySecret(secret);
                if (Accounts.size() != 1) {
                    return createErrorResponse(2, "无法查询到此账户");
                }
                if (Accounts.size() != 1) {
                    JSONObject result = new JSONObject(true);
                    result.put("result", 2);
                    result.put("error", "无法查询到此账户");
                    return result;
                } else {
                    Long uid = ((Account) Accounts.get(0)).getUid();
                    JSONObject UserSyncData;
                    if (((Account) Accounts.get(0)).getBan() == 1L) {
                        response.setStatus(500);
                        UserSyncData = new JSONObject(true);
                        UserSyncData.put("statusCode", 403);
                        UserSyncData.put("error", "Bad Request");
                        UserSyncData.put("message", "error");
                        return UserSyncData;
                    } else {
                        UserSyncData = JSONObject.parseObject(((Account) Accounts.get(0)).getUser());
                        // 每 60s 轮询也会跨 04:00 / 跨月，签到组与信用点结算放这里一起自愈
                        boolean ckGroupChanged = false;
                        try {
                            long syncNow = ArknightsApplication.getTimestamp();
                            ckGroupChanged = syncMonthlyCheckInGroup(UserSyncData, syncNow);
                            boolean creditChanged = applyDailySocialCreditReset(UserSyncData, syncNow);
                            boolean actChanged = repairActiveAct9D0AndTshop(UserSyncData, syncNow);
                            boolean consumableChanged = cleanupExpiredConsumables(UserSyncData, syncNow);
                            boolean towerChanged = com.hypergryph.arknights.game.tower
                                    .syncSeason(UserSyncData, syncNow);
                            // 每日重置（04:00 业务日 / 官服 lastRefreshTs 口径）在 60s 轮询里也生效
                            boolean dailyReset = applyDailyReset(UserSyncData, syncNow);
                            // 记录修复区块/足迹节点自愈（幂等）
                            int retroBlockFixed = com.hypergryph.arknights.game.retro.syncRetroBlocks(UserSyncData);
                            if (ckGroupChanged || creditChanged || actChanged || consumableChanged
                                    || towerChanged || dailyReset || retroBlockFixed > 0) {
                                LOGGER.info("[syncStatus] uid={} 自愈：签到组={} 信用结算={} ACT9D0/tshop={} 过期消耗品={} 保全赛季={} 每日重置={} 记录修复区块={}",
                                        uid, ckGroupChanged, creditChanged, actChanged, consumableChanged,
                                        towerChanged, dailyReset, retroBlockFixed);
                            }
                        } catch (Exception e) {
                            LOGGER.warn("[syncStatus] 签到/信用/活动/消耗品自愈失败: " + e.toString());
                        }
                        UserSyncData.getJSONObject("status").put("lastOnlineTs", ArknightsApplication.getTimestamp());
                        UserSyncData.getJSONObject("status").put("lastRefreshTs", ArknightsApplication.getTimestamp());
                        UserSyncData.getJSONObject("pushFlags").put("hasGifts", 0);
                        UserSyncData.getJSONObject("pushFlags").put("hasFriendRequest", 0);
                        // 邮件已经落 mail_instance 表：先按持有干员补发一次干员/纪念邮件，再清过期并按未领取附件算 hasGifts
                        try {
                            boolean statusIsGlobal = com.hypergryph.arknights.core.function.ArchiveMailHelper.isGlobalRequest(request);
                            com.hypergryph.arknights.core.function.ArchiveMailHelper.syncForUser(uid, UserSyncData, statusIsGlobal);
                        } catch (Exception e) {
                            LOGGER.warn("[ArchiveMail] syncStatus sync failed: {}", e.toString());
                        }
                        long mailNow = (new Date()).getTime() / 1000L;
                        mailInstanceDao.deleteExpired(uid, mailNow);
                        if (mailInstanceDao.countUnreceived(uid, mailNow) > 0) {
                            UserSyncData.getJSONObject("pushFlags").put("hasGifts", 1);
                        }

                        // 只认「收到的申请」（direction==1）；原来按 request.size()!=0 会把自己发出的申请也算成红点
                        // （「发送方幽灵红点」修复）
                        if (com.hypergryph.arknights.game.social.hasIncomingFriendRequestOf(uid)) {
                            UserSyncData.getJSONObject("pushFlags").put("hasFriendRequest", 1);
                        }

                        JSONObject modified = new JSONObject(true);

                        // Daily login check-in is intentionally disabled across all servers (CN/EN)
                        suppressDailyAndNewbieSystems(UserSyncData);
                        JSONObject ckNode = UserSyncData.getJSONObject("checkIn");
                        if (ckNode != null) {
                            ckNode.put("canCheckIn", 0);
                            JSONObject checkIn = new JSONObject(true);
                            checkIn.put("canCheckIn", 0);
                            modified.put("checkIn", checkIn);
                        }
                        userDao.setUserData(uid, UserSyncData);
                        if (ckGroupChanged) {
                            JSONObject ck = modified.getJSONObject("checkIn");
                            if (ck == null) {
                                ck = new JSONObject(true);
                                modified.put("checkIn", ck);
                            }
                            ck.put("checkInGroupId", UserSyncData.getJSONObject("checkIn").getString("checkInGroupId"));
                            ck.put("checkInHistory", UserSyncData.getJSONObject("checkIn").getJSONArray("checkInHistory"));
                            ck.put("checkInRewardIndex", UserSyncData.getJSONObject("checkIn").getIntValue("checkInRewardIndex"));
                        }
                        JSONObject result = new JSONObject(true);
                        JSONObject playerDataDelta = new JSONObject(true);
                        modified.put("status", UserSyncData.getJSONObject("status"));
                        modified.put("gacha", UserSyncData.getJSONObject("gacha"));
                        modified.put("inventory", UserSyncData.getJSONObject("inventory"));
                        modified.put("pushFlags", UserSyncData.getJSONObject("pushFlags"));
                        modified.put("consumable", UserSyncData.getJSONObject("consumable"));
                        modified.put("rlv2", UserSyncData.getJSONObject("rlv2"));
                        playerDataDelta.put("modified", modified);
                        playerDataDelta.put("deleted", new JSONObject(true));
                        result.put("playerDataDelta", playerDataDelta);
                        JSONObject result_announcement = new JSONObject(true);
                        result.put("result", result_announcement);
                        return result;
                    }
                }
            }
        }
    }

    @PostMapping(
            value = {"/syncPushMessage"},
            produces = {"application/json;charset=UTF-8"}
    )
    public JSONObject SyncPushMessage(@RequestHeader(value = "secret", required = false) String secret,
                                      @RequestBody JSONObject JsonBody, HttpServletResponse response, HttpServletRequest request) {
        String clientIp = ArknightsApplication.getIpAddr(request);
        JSONObject result = new JSONObject();
        long now = ArknightsApplication.getTimestamp();
        result.put("now", now);
        result.put("next", now + com.hypergryph.arknights.core.function.LivePush.POLL_SECONDS);
        JSONObject modified = new JSONObject(true);
        JSONObject deleted = new JSONObject(true);
        // 客户端每 60s 轮询一次：把每日/每周重置放在这里，玩家不重登也能在 04:00 后拿到新任务
        try {
            java.util.List<Account> accounts = userDao.queryAccountBySecret(secret);
            if (accounts.size() != 1) {
                return createErrorResponse(2, "无法查询到此账户");
            }
            synchronized (ArknightsApplication.userLock(accounts.get(0).getUid())) {
                // 账号锁 + 锁内重读（syncData/syncStatus 并发会把自愈结果互相覆盖）
                accounts = userDao.queryAccountBySecret(secret);
                if (accounts.size() != 1) {
                    return createErrorResponse(2, "无法查询到此账户");
                }
                if (accounts.size() == 1) {
                    Account account = accounts.get(0);
                    JSONObject userData = JSONObject.parseObject(account.getUser());
                    boolean changed = com.hypergryph.arknights.core.function.MissionHelper
                            .resetPeriodicalMissions(userData);
                    if (changed) {
                        userDao.setUserData(account.getUid(), userData);
                        modified.put("mission", userData.getJSONObject("mission"));
                        LOGGER.info("[syncPushMessage] 每日/每周任务已重置并推送");
                    }
                    com.hypergryph.arknights.core.function.LivePush
                            .deliver(account.getUid(), userData, modified, deleted);
                }
            }
        } catch (Exception e) {
            LOGGER.warn("[syncPushMessage] 任务重置失败: " + e.toString());
        }
        JSONObject playerDataDelta = new JSONObject();
        playerDataDelta.put("modified", modified);
        playerDataDelta.put("deleted", deleted);
        result.put("playerDataDelta", playerDataDelta);
        return result;
    }
}