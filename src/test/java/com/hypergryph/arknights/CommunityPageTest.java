package com.hypergryph.arknights;

import com.hypergryph.arknights.announce.OfficialFetch;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The social page (Rhodes Island Communication Channel) needs its pictures, fonts and scripts from the official site. */
class CommunityPageTest {
    private static final String FILE = "webview/m114Lb9F2RNzXrZy/communication_channel/767.b2e30f.js";

    @Test
    void filesAreAskedForWhereTheOfficialSiteHasThem() {
        assertEquals("/loongling/localark/arknights/" + FILE, OfficialFetch.rewriteText("https://web.hycdn.cn/arknights/" + FILE));
        for (String local : new String[]{"/arknights/" + FILE, "/announce/" + FILE}) {
            assertEquals("/arknights/" + FILE, OfficialFetch.proxyUpstreamPath(local));
            assertEquals(List.of("web.hycdn.cn"), OfficialFetch.proxyUpstreamHosts(local));
        }
        assertEquals("/announce/images/a.png", OfficialFetch.proxyUpstreamPath("/announce/images/a.png"));
    }
}
