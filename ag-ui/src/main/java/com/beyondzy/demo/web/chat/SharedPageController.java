package com.beyondzy.demo.web.chat;
import com.beyondzy.demo.service.chat.ChatShareService;
import org.springframework.http.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** 公开入口只输出已发布HTML，不暴露会话读取、身份或执行能力。 */
@Tag(name = "公开分享页面")
@RestController
public class SharedPageController {
    private final ChatShareService service;
    public SharedPageController(ChatShareService service) { this.service = service; }
    @Operation(summary = "读取已发布的会话快照页面")
    @GetMapping(value="/share/{key}.html", produces="text/html;charset=UTF-8")
    public Mono<ResponseEntity<String>> page(@PathVariable String key) {
        return Mono.fromCallable(() -> response(HttpStatus.OK, service.html(key)))
                .onErrorResume(org.springframework.web.server.ResponseStatusException.class, error -> {
                    if (error.getStatusCode().value() != 404) return Mono.error(error);
                    return Mono.just(response(HttpStatus.NOT_FOUND, "<!doctype html><html lang=\"zh-CN\"><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>分享不可用</title><h1>此分享已停止或不存在</h1><p>请联系分享者获取新的链接。</p></html>"));
                }).subscribeOn(Schedulers.boundedElastic());
    }
    private static ResponseEntity<String> response(HttpStatus status, String html) {
        return ResponseEntity.status(status).contentType(MediaType.TEXT_HTML)
                .header("Cache-Control", "no-store").header("Referrer-Policy", "no-referrer")
                .header("X-Robots-Tag", "noindex, nofollow").header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'")
                .body(html);
    }
}
