package com.beyondzy.demo.web.chat;

import com.beyondzy.demo.contract.UserContext;
import com.beyondzy.demo.exception.chat.HtmlArtifactException;
import com.beyondzy.demo.handler.admin.AuthRequests;
import com.beyondzy.demo.service.chat.HtmlArtifactService;
import com.beyondzy.demo.web.chat.res.HtmlArtifactResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

/** 产物只通过登录态 JSON 读取，禁止作为同源 HTML 文档导航。 */
@Tag(name = "聊天HTML产物")
@RestController
public final class HtmlArtifactController {
    private final HtmlArtifactService service;
    public HtmlArtifactController(HtmlArtifactService service) { this.service = service; }

    @GetMapping(value = "/api/sessions/{sessionId}/html-artifacts/{artifactId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "读取当前会话的HTML产物")
    public Mono<ResponseEntity<HtmlArtifactResponse>> read(@PathVariable String sessionId, @PathVariable String artifactId) {
        return AuthRequests.call(() -> {
            var value = service.read(UserContext.require(), sessionId, artifactId);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Content-Type-Options", "nosniff")
                    .body(new HtmlArtifactResponse(value.artifactId(), value.title(), value.summary(), value.html(), value.sha256(), value.bytes()));
        }).onErrorMap(HtmlArtifactException.class, error -> new ResponseStatusException(
                "session_unavailable".equals(error.reasonCode()) ? HttpStatus.NOT_FOUND : HttpStatus.SERVICE_UNAVAILABLE,
                "HTML产物不可用"));
    }
}
