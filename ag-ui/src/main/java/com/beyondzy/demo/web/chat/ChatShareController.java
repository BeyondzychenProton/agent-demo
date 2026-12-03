package com.beyondzy.demo.web.chat;
import com.beyondzy.demo.handler.admin.AuthRequests;
import com.beyondzy.demo.service.chat.ChatShareService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.beyondzy.demo.web.chat.req.PublishChatShareRequest;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

/** 分享管理始终使用登录身份和会话归属校验。 */
@Tag(name = "会话分享")
@RestController @RequestMapping("/api/threads/{id}/share")
public class ChatShareController {
    private final ChatShareService service;
    public ChatShareController(ChatShareService service) { this.service = service; }
    @GetMapping @Operation(summary="读取当前分享") public Mono<ChatShareService.State> current(@PathVariable String id) { return AuthRequests.call(() -> service.current(id)); }
    @PostMapping @Operation(summary="一键生成当前对话分享链接") public Mono<ChatShareService.Link> publish(@PathVariable String id, @RequestBody PublishChatShareRequest body) { return AuthRequests.call(() -> service.shareNow(id, body.request_id())); }
    @DeleteMapping @Operation(summary="停止分享") public Mono<ChatShareService.State> revoke(@PathVariable String id, @RequestParam long revision) { return AuthRequests.call(() -> service.revoke(id, revision)); }
}
