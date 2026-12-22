package com.hypergryph.arknights;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Appender;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.impl.Log4jLogEvent;
import org.apache.logging.log4j.message.SimpleMessage;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ServerClockAndLogTest {

    @Test
    void anEventClockRunsAndSurvivesARestart() {
        JSONObject cfg = JSON.parseObject("{\"timer\":{\"set_server_time\":\"1663633151\"}}");
        assertTrue(ArknightsApplication.noteEventStart(cfg, 1000), "first load notes the start");
        cfg = JSON.parseObject(cfg.toJSONString());
        assertFalse(ArknightsApplication.noteEventStart(cfg, 5000), "a restart keeps it");
        JSONObject timer = cfg.getJSONObject("timer");
        assertEquals(1663633151L, ArknightsApplication.runningEventTime(timer, 1663633151L, 1000));
        assertEquals(1663633151L + 4321, ArknightsApplication.runningEventTime(timer, 1663633151L, 5321));
        timer.put("stop_at", 1663633151L + 100);
        assertEquals(1663633151L + 100, ArknightsApplication.runningEventTime(timer, 1663633151L, 5321));

        timer.put("set_server_time", "1700000000");
        assertTrue(ArknightsApplication.noteEventStart(cfg, 9000), "another event starts at its own time");
        assertEquals(9000, timer.getJSONObject("started").getLongValue("at"));
        timer.put("set_server_time", "-1");
        assertTrue(ArknightsApplication.noteEventStart(cfg, 9500));
        assertEquals(JSON.parseObject("{\"set_server_time\":\"-1\"}"), timer);
        assertFalse(ArknightsApplication.noteEventStart(cfg, 9600));
    }

    @Test
    void theClockReallyMoves() throws Exception {
        JSONObject before = ArknightsApplication.serverConfig;
        try {
            for (String set : new String[]{"1663633151", "-1", "2022-09-20 08:00:00"}) {
                JSONObject cfg = new JSONObject(true);
                cfg.put("timer", JSON.parseObject("{\"set_server_time\":\"" + set + "\"}"));
                ArknightsApplication.noteEventStart(cfg, System.currentTimeMillis() / 1000L);
                ArknightsApplication.serverConfig = cfg;
                long a = ArknightsApplication.getTimestamp();
                Thread.sleep(2100);
                long moved = ArknightsApplication.getTimestamp() - a;
                assertTrue(moved >= 2 && moved <= 4, set + " moved " + moved);
            }
        } finally {
            ArknightsApplication.serverConfig = before;
        }
    }

    private static String logged(String message) {
        LoggerContext ctx = (LoggerContext) LogManager.getContext(false);
        Appender file = ctx.getConfiguration().getAppender("File");
        assertNotNull(file, "log4j2.xml in use");
        return new String(file.getLayout().toByteArray(Log4jLogEvent.newBuilder().setLevel(Level.INFO)
                .setLoggerName("t").setMessage(new SimpleMessage(message)).build()), java.nio.charset.StandardCharsets.UTF_8);
    }

    @Test
    void loginsNeverReachTheLog() {
        String s = "Zx81aQ77secretvalue";
        for (String m : new String[]{
                "Params: platform=Windows&u8_token=" + s + "&lang=zh",
                "Headers:\n  secret: " + s + "\n  seqnum: 4",
                "Received JSON: {\"account\":\"a@b.c\",\"password\":\"" + s + "\"}",
                "{\"extension\":\"{\\\"code\\\":\\\"x\\\"}\",\"token\":\"" + s + "\"}",
                "authorization: {\"Head\":{\"PID\":\"1\",\"Token\":\"" + s + "\",\"UID\":\"3\"}}",
                "[quick-login] Token=" + s + " UID=3", "token: " + s, "GMKey: " + s,
                "{\"accessToken\": \"" + s + "\"}", "{\"Code\":\"481516\",\"Account\":\"a\"}", "pin=" + s}) {
            String out = logged(m);
            assertFalse(out.contains(s) || out.contains("481516"), out);
        }
        // ordinary lines stay readable
        for (String m : new String[]{"{\"code\":0,\"msg\":\"OK\"}", "/quest/battleStart main_03-01",
                "{\"charId\":\"token_10000_silent_healrb\",\"level\":5}", "[battleStart] 283 -> 268"}) {
            assertTrue(logged(m).contains(m), logged(m));
        }
    }
}
