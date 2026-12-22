package com.hypergryph.arknights;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.auth.AccountLogin;
import com.hypergryph.arknights.auth.Invites;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.*;

/** The rules for who may join, without a database. The rest is checked over HTTP on a test server. */
class InviteRulesTest {

    @Test
    void theCodeIsLongRandomAndOnlyItOpensTheDoor() {
        String a = Invites.newCode(), b = Invites.newCode();
        assertTrue(a.matches("[A-Za-z0-9_-]{32}"), a);
        assertNotEquals(a, b);
        Invites.Invite on = new Invites.Invite(a, true), off = new Invites.Invite(a, false);
        assertEquals(Invites.Check.OK, on.check(a));
        assertEquals(Invites.Check.OFF, off.check(a));
        for (String wrong : new String[]{null, "", b, a.substring(1), a + "x", a.toUpperCase(java.util.Locale.ROOT) + "?"}) {
            assertEquals(Invites.Check.WRONG, on.check(wrong), String.valueOf(wrong));
            assertEquals(Invites.Check.WRONG, off.check(wrong), "a wrong code never learns that the link is off");
        }
    }

    @Test
    void triesAreLimitedPerAddressAndInTotal() {
        Invites.Limit limit = new Invites.Limit(3, 5, 1000);
        for (int i = 0; i < 3; i++) {
            assertTrue(limit.take("a", 0));
        }
        assertFalse(limit.take("a", 10), "one address stops at 3");
        assertTrue(limit.take("b", 10));
        assertTrue(limit.take("c", 10));
        assertFalse(limit.take("d", 20), "all together stop at 5, also a new address");
        assertFalse(limit.full("a", 1000 - 1 + 0) && !limit.full("a", 999));
        assertTrue(limit.take("a", 1000), "the window has passed for the first hits");
    }

    @Test
    void aHitThatLedToNothingIsGivenBack() {
        Invites.Limit limit = new Invites.Limit(1, 10, 1000);
        assertTrue(limit.take("a", 0));
        assertFalse(limit.take("a", 1));
        limit.giveBack("a");
        assertTrue(limit.take("a", 2));
    }

    @Test
    void aVisitorCannotPickTheirOwnAddress() {
        MockHttpServletRequest lan = new MockHttpServletRequest();
        lan.setRemoteAddr("192.168.1.20");
        lan.addHeader("Cf-Connecting-Ip", "1.2.3.4");
        assertEquals("192.168.1.20", Invites.address(lan), "only the tunnel on this PC is believed");

        MockHttpServletRequest tunnel = new MockHttpServletRequest();
        tunnel.setRemoteAddr("127.0.0.1");
        tunnel.addHeader("Cf-Connecting-Ip", "1.2.3.4");
        assertEquals("1.2.3.4", Invites.address(tunnel));

        MockHttpServletRequest junk = new MockHttpServletRequest();
        junk.setRemoteAddr("127.0.0.1");
        junk.addHeader("Cf-Connecting-Ip", "evil.example.com");
        assertEquals("127.0.0.1", Invites.address(junk));

        MockHttpServletRequest six = new MockHttpServletRequest(), six2 = new MockHttpServletRequest();
        six.setRemoteAddr("2001:db8:1:2:aaaa::1");
        six2.setRemoteAddr("2001:db8:1:2:bbbb::9");
        assertEquals(Invites.address(six), Invites.address(six2), "one IPv6 block counts as one visitor");
    }

    @Test
    void anOutsideGameLoginNeverMakesAnAccount() {
        // no database is needed: the answer for a new name comes before anything is written
        JSONObject before = ArknightsApplication.serverConfig;
        org.springframework.jdbc.core.JdbcTemplate db = ArknightsApplication.jdbcTemplate;
        try {
            ArknightsApplication.serverConfig = JSON.parseObject("{\"server\":{}}");
            ArknightsApplication.jdbcTemplate = new org.springframework.jdbc.core.JdbcTemplate() {
                @Override
                public <T> java.util.List<T> query(String sql, org.springframework.jdbc.core.RowMapper<T> mapper, Object... args) {
                    return java.util.Collections.emptyList();     // no such name
                }
            };
            for (String name : new String[]{"stranger@example.com", "13800000000"}) {
                AccountLogin.Result r = AccountLogin.signIn(name, "123456", false, true);
                assertNull(r.name);
                assertFalse(r.created);
                assertTrue(r.error.contains("invite"), r.error);
            }
        } finally {
            ArknightsApplication.serverConfig = before;
            ArknightsApplication.jdbcTemplate = db;
        }
    }

    @Test
    void theNumberMadeForAPlayerFitsTheCnGame() {
        for (int i = 0; i < 200; i++) {
            String n = InviteController.newNumber();
            assertTrue(n.matches("1[3-9]\\d{9}"), n);
            assertEquals("CN", AccountLogin.regionOf(n));
        }
        assertEquals("EN", AccountLogin.regionOf("kaf" + InviteController.MAIL_DOMAIN));
    }
}
