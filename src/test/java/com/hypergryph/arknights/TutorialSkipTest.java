package com.hypergryph.arknights;

import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.function.TutorialSkip;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Skipping the tutorial must leave the save as if the player had cleared the prologue by hand. */
class TutorialSkipTest {

    private static JSONObject accountAt(String mainStageProgress) {
        JSONObject user = new JSONObject(true);
        JSONObject status = new JSONObject(true);
        if (mainStageProgress != null) {
            status.put("mainStageProgress", mainStageProgress);
        }
        user.put("status", status);
        return user;
    }

    @Test
    void skipClearsPrologueAndPointsMainlineAtOneOne() {
        JSONObject user = accountAt("main_00-01");
        TutorialSkip.apply(user);

        JSONObject stages = user.getJSONObject("dungeon").getJSONObject("stages");
        for (int i = 1; i <= 11; i++) {
            String id = String.format("main_00-%02d", i);
            assertEquals(3, stages.getJSONObject(id).getIntValue("state"), id + " should be 3-star cleared");
        }
        assertTrue(stages.containsKey("main_01-01"), "1-1 should be unlocked");
        assertEquals("main_01-01", user.getJSONObject("status").getString("mainStageProgress"),
                "mainline progress should advance to 1-1, not stay on the prologue");
    }

    @Test
    void skipFillsMainlineProgressWhenMissingOrStillOnATutorialStage() {
        JSONObject fromTutorial = accountAt("tr_01");
        TutorialSkip.apply(fromTutorial);
        assertEquals("main_01-01", fromTutorial.getJSONObject("status").getString("mainStageProgress"));

        JSONObject fromNothing = accountAt(null);
        TutorialSkip.apply(fromNothing);
        assertEquals("main_01-01", fromNothing.getJSONObject("status").getString("mainStageProgress"));
    }

    @Test
    void skipDoesNotPullBackAnAccountAlreadyPastChapterOne() {
        JSONObject user = accountAt("main_05-03");
        TutorialSkip.apply(user);
        assertEquals("main_05-03", user.getJSONObject("status").getString("mainStageProgress"),
                "a further-on account must keep its real progress");
    }
}
