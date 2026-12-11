package com.beyondzy.demo.web.chat;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HtmlPreviewControllerTest {
    @Test void fixedShellHasEnforcingHeadersAndNoBusinessBridge() throws Exception {
        var response = new HtmlPreviewController().preview();
        assertEquals("(); webrtc=block; redirects=block", response.getHeaders().getFirst("Connection-Allowlist"));
        assertTrue(response.getHeaders().getFirst("Content-Security-Policy").contains("sandbox allow-scripts"));
        assertEquals("no-store", response.getHeaders().getFirst("Cache-Control"));
        assertTrue(response.getBody().contains("event.source === parent"));
        assertTrue(response.getBody().contains("event.source === inner.contentWindow"));
        assertFalse(response.getBody().contains("fetch("));
        assertFalse(response.getBody().contains("allow-same-origin"));
    }
}
