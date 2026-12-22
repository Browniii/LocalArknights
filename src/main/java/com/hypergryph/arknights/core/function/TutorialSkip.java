package com.hypergryph.arknights.core.function;

import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.core.file.IOTools;

/**
 * 跳过新手教程：把所有引导剧情 (obt/guide/*、obt/tutorial/*、序章 obt/main/level_main_00-*) 标记为已读，
 * 并把序章关卡 main_00-01 ~ main_00-11 标记为三星通关、解锁 main_01-01、把主线进度推进到 1-1。
 * 改完需要玩家重新登录（syncData 重新下发存档）。
 */
public final class TutorialSkip {
    private static JSONObject storyTable;

    private TutorialSkip() {
    }

    private static synchronized JSONObject storyTable() {
        if (storyTable == null) {
            storyTable = IOTools.ReadJsonFile(System.getProperty("user.dir") + "/data/excel/story_table.json");
            if (storyTable == null) storyTable = new JSONObject();
        }
        return storyTable;
    }

    /** @return 新标记的剧情数 + 新通关的关卡数 */
    public static int apply(JSONObject user) {
        int changed = 0;
        JSONObject status = user.getJSONObject("status");
        if (status == null) {
            status = new JSONObject(true);
            user.put("status", status);
        }
        JSONObject flags = status.getJSONObject("flags");
        if (flags == null) {
            flags = new JSONObject(true);
            status.put("flags", flags);
        }
        flags.put("init", 1);
        for (String id : storyTable().keySet()) {
            boolean tutorial = id.startsWith("obt/guide/") || id.startsWith("obt/tutorial/")
                    || id.startsWith("obt/main/level_main_00-");
            if (tutorial && flags.getIntValue(id) != 1) {
                flags.put(id, 1);
                changed++;
            }
        }

        JSONObject dungeon = user.getJSONObject("dungeon");
        if (dungeon == null) {
            dungeon = new JSONObject(true);
            user.put("dungeon", dungeon);
        }
        JSONObject stages = dungeon.getJSONObject("stages");
        if (stages == null) {
            stages = new JSONObject(true);
            dungeon.put("stages", stages);
        }
        for (int i = 1; i <= 11; i++) {
            String stageId = String.format("main_00-%02d", i);
            JSONObject st = stages.getJSONObject(stageId);
            if (st == null) {
                st = newStage(stageId);
                stages.put(stageId, st);
            }
            if (st.getIntValue("state") < 3) {
                st.put("state", 3);
                st.put("startTimes", Math.max(1, st.getIntValue("startTimes")));
                st.put("completeTimes", Math.max(1, st.getIntValue("completeTimes")));
                changed++;
            }
        }
        if (!stages.containsKey("main_01-01")) {
            stages.put("main_01-01", newStage("main_01-01"));
        }

        // 序章过后主线进度应指向 1-1（和正常通关时 quest 推进的结果一致），否则地图停在教学关。
        // 只前进、不回退：已经打到更后面的账号保持不动。
        String msp = status.getString("mainStageProgress");
        if (msp == null || msp.isEmpty() || !msp.startsWith("main_") || msp.compareTo("main_01-01") < 0) {
            status.put("mainStageProgress", "main_01-01");
            changed++;
        }
        return changed;
    }

    private static JSONObject newStage(String stageId) {
        JSONObject st = new JSONObject(true);
        st.put("stageId", stageId);
        st.put("completeTimes", 0);
        st.put("startTimes", 0);
        st.put("practiceTimes", 0);
        st.put("state", 0);
        st.put("hasBattleReplay", 0);
        st.put("noCostCnt", 0);
        return st;
    }

    /** config.json server.skipTutorial = true 时，新账号创建存档后自动跳过教程 */
    public static boolean autoSkipForNewAccounts() {
        try {
            return ArknightsApplication.serverConfig.getJSONObject("server").getBooleanValue("skipTutorial");
        } catch (Exception e) {
            return false;
        }
    }
}
