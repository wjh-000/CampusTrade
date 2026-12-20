package cn.campustrade.auth;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ShareEntryTest {
    private final String entry = "index-test2026.js";
    private final String html = "<script src=\"./assets/" + entry + "\"></script><a href=\"/api/config\">API</a>";

    @Test void onlyPinnedAssetsMayMoveToCdn() {
        String rendered = ShareEntry.rewrite(html, "b".repeat(40), entry);
        assertTrue(rendered.contains("https://cdn.jsdelivr.net/gh/wjh-000/CampusTrade@"));
        assertTrue(rendered.contains("href=\"/api/config\""));
        assertEquals(html, ShareEntry.rewrite(html, "main", entry));
        assertEquals(html, ShareEntry.rewrite(html, "b".repeat(40), "index-00000000.js"));
    }
}
