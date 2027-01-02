package com.beyondzy.demo.web.readmodel;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.beyondzy.demo.handler.admin.AuthRequests;
import com.beyondzy.demo.handler.admin.CurrentUser;
import com.beyondzy.demo.exception.session.SessionNotFoundException;
import com.beyondzy.demo.contract.UserContext;
import com.beyondzy.demo.readmodel.ProjectionService;
import com.beyondzy.demo.readmodel.ReadModelStore;
import com.beyondzy.demo.session.ChatSessions;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** 有界历史和内容块接口；旧接口继续保留兼容，不把部分历史伪装成完整快照。 */
@Tag(name = "读模型", description = "有界历史和内容块")
@RestController
@ConditionalOnProperty(name = "chat.read-model-v2-enabled", havingValue = "true", matchIfMissing = true)
@RequestMapping(value = "/api/v2/threads", produces = MediaType.APPLICATION_JSON_VALUE)
public final class ReadModelController {
    private final ProjectionService projection;
    private final ChatSessions sessions;
    public ReadModelController(ChatSessions sessions) { this.sessions = sessions; projection = sessions.projection(); }

    @GetMapping
    @Operation(summary = "查询会话列表")
    public Mono<String> threads(@RequestParam(defaultValue = "20") int limit,
                                @RequestParam(required = false) String cursor) {
        return AuthRequests.call(() -> ReadModelStore.json(sessions.threads(limit, cursor)));
    }

    public Mono<String> view(String id, int limit, String before) {
        return view(id, limit, before, null, null);
    }

    @GetMapping("/{id}/view")
    @Operation(summary = "查询有界会话展示")
    public Mono<String> view(@PathVariable String id, @RequestParam(defaultValue = "50") int limit,
                             @RequestParam(required = false) String before,
                             @RequestParam(required = false) Long beforeOrder,
                             @RequestParam(required = false) Long afterOrder) {
        return AuthRequests.call(() -> {
            sessions.assertAccessible(id);
            projection.watch(id);
            var page = projection.store().page(id, limit, before, beforeOrder, afterOrder);
            var result = new LinkedHashMap<String, Object>();
            var status = projection.status(id);
            result.put("page",status.inputQueue()==null ? page : page.withInteractionRevision(status.inputQueue().interactionRevision()));
            result.put("status",status);
            if (sessions.approvals()!=null) result.put("serverNow",sessions.approvals().now());
            result.put("pending", projection.store().pending(id).stream().map(item -> {
                var hitl = (Map<?, ?>) item.item().get("hitl");
                return Map.of("itemId", item.itemId(), "requestId", hitl.get("requestId"),
                        "status", hitl.get("interactionStatus"));
            }).toList());
            return ReadModelStore.json(result);
        });
    }

    public Mono<String> interactions(String id,long after,int limit) {
        return interactions(id,after,limit,null);
    }

    @GetMapping("/{id}/interactions")
    @Operation(summary = "查询待处理交互")
    public Mono<String> interactions(@PathVariable String id, @RequestParam(defaultValue = "0") long after,
                                     @RequestParam(defaultValue = "20") int limit,
                                     @RequestParam(required=false) String kind) {
        return AuthRequests.call(() -> {
            sessions.assertAccessible(id);
            projection.watch(id);
            if (kind!=null) {
                if ("operation".equals(kind) && sessions.operations()!=null)
                    return ReadModelStore.json(sessions.operations().page(id,after,limit));
                var approvals=sessions.approvals();
                if (!"confirmation".equals(kind) || approvals==null || after<0 || limit<1 || limit>50)
                    throw new IllegalArgumentException("审批分页参数无效");
                projection.sync(id);
                var status=projection.status(id);
                var rows=approvals.page(id,after,limit+1);
                var result=rows.stream().limit(limit).map(row->projection.store().current(id,row.itemId()))
                        .filter(Objects::nonNull).toList();
                return ReadModelStore.json(Map.of("items",result,"total",approvals.count(id),
                        "serverNow",approvals.now(),"interactionRevision",status.inputQueue().interactionRevision(),
                        "nextCursor",rows.size()>limit?Long.toString(rows.get(limit-1).seq()):""));
            }
            var items = projection.store().pending(id, after, limit);
            return ReadModelStore.json(Map.of("items", items, "total", projection.store().pendingCount(id),
                    "nextCursor", items.isEmpty() ? "" : Long.toString(items.get(items.size() - 1).orderKey())));
        });
    }

    @GetMapping("/{id}/items/{itemId}/content")
    @Operation(summary = "查询条目内容块")
    public Mono<String> content(@PathVariable String id, @PathVariable String itemId,
            @RequestParam long version, @RequestParam String field, @RequestParam(defaultValue = "0") int cursor) {
        return AuthRequests.call(() -> {
            sessions.assertAccessible(id);
            projection.watch(id);
            var raw = projection.store().raw(id, itemId);
            if (raw != null && raw.call() != null && com.beyondzy.demo.readmodel.OpenUiCatalogExposure.internal(raw.call().getName()))
                throw new ReadModelStore.Gone("内部目录仅提供展示摘要");
            return ReadModelStore.json(projection.store().content(id, itemId, version, field, cursor));
        });
    }

    @GetMapping("/{id}/tool-results/{toolCallId}")
    @Operation(summary = "读取回答引用的原始工具结果")
    public Mono<String> toolResult(@PathVariable String id, @PathVariable String toolCallId, @RequestParam String answerId) {
        return AuthRequests.call(() -> {
            sessions.assertAccessible(id);
            projection.watch(id);
            projection.sync(id);
            return ReadModelStore.json(com.beyondzy.demo.readmodel.ToolResultResolver.resolve(projection.store(), id, answerId, toolCallId));
        });
    }

    @GetMapping(value = "/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "订阅读模型增量")
    public Flux<ServerSentEvent<String>> events(@PathVariable String id, @RequestParam String after,
            @RequestHeader(value = "Last-Event-ID", required = false) String lastEventId) {
        return CurrentUser.requireUserId().flatMapMany(userId -> {
            String uid = String.valueOf(userId);
            return Flux.defer(() -> {
                var cursor = new AtomicReference<>(lastEventId == null || lastEventId.isBlank() ? after : lastEventId);
                var status = new AtomicReference<>("");
                var title = new AtomicReference<com.beyondzy.demo.service.session.AgentSessionService.Title>();
                Flux<ServerSentEvent<String>> changes = Flux.interval(Duration.ZERO, Duration.ofMillis(projection.pollMillis()))
                        .onBackpressureDrop().concatMap(tick -> Mono.fromCallable(() -> UserContext.call(uid, () -> {
                            sessions.assertAccessible(id);
                            projection.watch(id);
                            var frames = new ArrayList<ServerSentEvent<String>>();
                            for (var change : projection.store().changes(id, cursor.get())) {
                                frames.add(ServerSentEvent.<String>builder(ReadModelStore.json(change))
                                        .event("item").id(change.cursor()).build());
                                cursor.set(change.cursor());
                            }
                            String current = ReadModelStore.json(projection.status(id));
                            if (!current.equals(status.getAndSet(current)))
                                frames.add(ServerSentEvent.<String>builder(current).event("status").build());
                            // 标题独立于执行日志水位；后台生成不会产生新的消息事件。
                            if (tick % Math.max(1, 1000 / projection.pollMillis()) == 0) {
                                var name = sessions.savedTitleState(id);
                                if (name != null && !name.equals(title.getAndSet(name)))
                                    frames.add(ServerSentEvent.<String>builder(ReadModelStore.json(
                                            Map.of("id", id, "name", name.name(), "titleRevision", name.revision())))
                                            .event("thread-title").build());
                            }
                            return frames;
                        })).subscribeOn(Schedulers.boundedElastic()), 1).flatMapIterable(frames -> frames)
                        .onErrorResume(ReadModelStore.Gone.class, error -> Flux.just(ServerSentEvent.<String>builder(
                                "{\"reason\":\"历史水位已过期\"}").event("reset-required").build()));
                var heartbeat = Flux.interval(Duration.ofSeconds(15)).map(tick ->
                        ServerSentEvent.<String>builder().comment("keepalive").build());
                return Flux.merge(changes, heartbeat).takeUntil(frame -> "reset-required".equals(frame.event()))
                        .onBackpressureBuffer(32, ignored -> {}, reactor.core.publisher.BufferOverflowStrategy.ERROR);
            });
        });
    }

    @ExceptionHandler(ReadModelStore.Gone.class)
    public ResponseEntity<Map<String, String>> gone(ReadModelStore.Gone error) {
        return ResponseEntity.status(410).body(Map.of("error", error.getMessage()));
    }

    @ExceptionHandler(SessionNotFoundException.class)
    public ResponseEntity<Map<String, String>> missing(SessionNotFoundException error) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", error.getMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> invalid(IllegalArgumentException error) {
        return ResponseEntity.badRequest().body(Map.of("error", error.getMessage()));
    }
}
