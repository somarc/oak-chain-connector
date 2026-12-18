package com.oakchain.connector.mount.optin;

import static org.junit.Assert.assertEquals;

import java.util.List;

import org.junit.Test;

public class AemHomeTest {

    private static final String LOGBACK = "18.12.2026 15:10:15.183 *INFO* [FelixStartLevel] "
            + "org.apache.sling.commons.log.logback.internal.Activator LogbackManager initialized at bundle startup";
    private static final String READ_ID = "18.12.2026 15:10:15.212 *INFO* [FelixStartLevel] "
            + "org.apache.sling.settings.impl.SlingSettingsServiceImpl Read Sling ID 6ce2cba7 from file /x/sling.id.file";
    private static final String CREATED_ID = "18.12.2026 15:16:32.117 *INFO* [FelixStartLevel] "
            + "org.apache.sling.settings.impl.SlingSettingsServiceImpl Created new Sling ID 6ce2cba7";

    @Test
    public void lts65UsesTheLatestLogbackLine() {
        List<String> log = List.of(LOGBACK, READ_ID, "old boot ERROR", LOGBACK, READ_ID, "this boot");
        assertEquals(3, AemHome.bootStart(log));
    }

    @Test
    public void cloudServiceSdkFallsBackToTheLatestSlingIdLine() {
        List<String> log = List.of(CREATED_ID, "first boot", READ_ID, "failed boot ERROR", READ_ID, "this boot");
        assertEquals(4, AemHome.bootStart(log));
    }

    @Test
    public void withoutAMarkerTheWholeLogCounts() {
        assertEquals(0, AemHome.bootStart(List.of("a", "b")));
    }
}
