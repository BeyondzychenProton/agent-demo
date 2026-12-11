package com.beyondzy.demo.web.chat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.beyondzy.demo.exception.chat.HtmlArtifactException;
import com.beyondzy.demo.service.chat.HtmlArtifactService;
import com.beyondzy.demo.support.ChatTestDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class HtmlArtifactControllerTest {
    @Test void requiresAuthenticationAndReturnsJsonWithNoStoreAndNoSniff() {
        var service = mock(HtmlArtifactService.class);
        var controller = new HtmlArtifactController(service);
        assertEquals(401, assertThrows(ResponseStatusException.class,
                () -> controller.read("session", "a".repeat(32)).block()).getStatusCode().value());
        verifyNoInteractions(service);
        when(service.read("1", "session", "a".repeat(32))).thenReturn(new HtmlArtifactService.Content(
                "a".repeat(32), "标题", "摘要", "<p>x</p>", "f".repeat(64), 8));
        var response = controller.read("session", "a".repeat(32)).contextWrite(ChatTestDatabase.security()).block();
        assertNotNull(response); assertEquals("no-store", response.getHeaders().getCacheControl());
        assertEquals("nosniff", response.getHeaders().getFirst("X-Content-Type-Options"));
        assertNull(response.getHeaders().getFirst("Access-Control-Allow-Origin"));
        assertEquals("<p>x</p>", response.getBody().html());
    }
    @Test void notFoundIsUniformAndStorageErrorsAreSafeUnavailable() {
        var service = mock(HtmlArtifactService.class); var controller = new HtmlArtifactController(service);
        for (String code : new String[]{"session_unavailable", "disabled", "storage_unavailable"}) {
            doThrow(new HtmlArtifactException(com.beyondzy.demo.enums.chat.HtmlArtifactReason.valueOf(code)))
                    .when(service).read(anyString(), anyString(), anyString());
            var error = assertThrows(ResponseStatusException.class,
                    () -> controller.read("session", "a".repeat(32)).contextWrite(ChatTestDatabase.security()).block());
            assertEquals(code.equals("session_unavailable") ? 404 : 503, error.getStatusCode().value());
            assertEquals("HTML产物不可用", error.getReason());
        }
    }
}
