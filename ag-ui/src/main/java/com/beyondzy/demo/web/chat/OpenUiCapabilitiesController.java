package com.beyondzy.demo.web.chat;

import com.beyondzy.demo.contract.UserContext;
import com.beyondzy.demo.handler.admin.AuthRequests;
import com.beyondzy.demo.session.ChatSessions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** 鉴权后的Web表达能力协商。 */
@Tag(name = "聊天UI", description = "Web表达能力")
@RestController
public final class OpenUiCapabilitiesController {
    private final ChatSessions sessions;
    @org.springframework.beans.factory.annotation.Value("${chat.specialists.enabled:false}")
    private boolean specialists;
    public OpenUiCapabilitiesController(ChatSessions sessions) { this.sessions = sessions; }
    @GetMapping("/api/chat/ui-capabilities")
    @Operation(summary = "查询当前用户的Web表达能力")
    public Mono<Map<String, Object>> capabilities(@RequestParam String channel) {
        return AuthRequests.call(() -> {
            String user = UserContext.require();
            var caps = new java.util.LinkedHashMap<String,Object>(sessions.openUiPolicy().capabilities(user, channel));
            caps.put("htmlUi", sessions.htmlUiPolicy().capabilities(user, channel));
            if (specialists) caps.put("specialists", true);
            if ("web-pc".equals(channel)) caps.put("files", sessions.fileCapabilities());
            return Map.copyOf(caps);
        });
    }
}
