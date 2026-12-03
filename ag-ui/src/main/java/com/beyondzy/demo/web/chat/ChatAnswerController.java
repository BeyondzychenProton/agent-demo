package com.beyondzy.demo.web.chat;

import com.beyondzy.demo.handler.admin.AuthRequests;
import com.beyondzy.demo.service.chat.AnswerActionService;
import com.beyondzy.demo.web.chat.req.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

/** 回答展示附加操作，不重新提交聊天任务。 */
@RestController
@RequestMapping("/api/threads/{id}")
@Tag(name = "回答操作")
public class ChatAnswerController {
    private final AnswerActionService service;
    public ChatAnswerController(AnswerActionService service) { this.service = service; }
    @PostMapping("/answers/metadata") @Operation(summary = "批量读取回答版本和评价")
    public Mono<Map<String, AnswerActionService.Answer>> metadata(@PathVariable String id, @RequestBody AnswerMetadataRequest body) {
        return AuthRequests.call(() -> service.describe(id, body.message_ids() == null ? java.util.List.of() : body.message_ids()));
    }
    @GetMapping("/answers/{message}/variants/{version}") @Operation(summary = "读取回答原文或版本")
    public Mono<AnswerActionService.Body> body(@PathVariable String id, @PathVariable String message, @PathVariable String version) {
        return AuthRequests.call(() -> service.body(id, message, version));
    }
    @PostMapping("/answers/{message}/variants") @Operation(summary = "受理无工具回答重写")
    public Mono<AnswerActionService.Body> regenerate(@PathVariable String id, @PathVariable String message,
                                                   @RequestBody RegenerateAnswerRequest body) {
        return AuthRequests.call(() -> service.regenerate(id, message, body.request_id(), body.source_content_hash()));
    }
    @PutMapping("/answers/{message}/feedback") @Operation(summary = "保存回答版本评价")
    public Mono<AnswerActionService.Feedback> feedback(@PathVariable String id, @PathVariable String message,
                                                       @RequestBody AnswerFeedbackRequest body) {
        return AuthRequests.call(() -> service.feedback(id, message, body.version_key(), body.rating(), body.reason(), body.expected_revision()));
    }
}
