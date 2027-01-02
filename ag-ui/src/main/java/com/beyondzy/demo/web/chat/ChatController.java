package com.beyondzy.demo.web.chat;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.agentscope.core.util.JsonUtils;
import com.beyondzy.demo.handler.admin.AuthRequests;
import com.beyondzy.demo.handler.admin.CurrentUser;
import com.beyondzy.demo.exception.session.SessionNotFoundException;
import com.beyondzy.demo.contract.UserContext;
import com.beyondzy.demo.contract.ThreadView;
import com.beyondzy.demo.session.ChatSessions;
import com.beyondzy.demo.readmodel.ChatHistory;
import com.beyondzy.demo.readmodel.IncrementalEventProjection;
import com.beyondzy.demo.readmodel.HtmlArtifactExposure;
import com.beyondzy.demo.readmodel.OpenUiCatalogExposure;
import com.beyondzy.demo.web.chat.req.ApprovalAnswerRequest;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * 最小后端 API：列表 / 快照 / 提交 / SSE 增量。
 *
 * <p>不提供前端页面，用 curl 或任意 HTTP 客户端验证闭环。
 */
@Tag(name = "会话", description = "会话列表、快照、提交和增量事件")
@RestController
@RequestMapping(value = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
public class ChatController {
    private final ChatSessions sessions;

    public ChatController(ChatSessions sessions) {
        this.sessions = sessions;
    }

    /** 在当前登录用户上下文中执行同步读取，避免阻塞 WebFlux 事件循环。 */
    private Mono<String> json(Supplier<?> read) {
        return AuthRequests.call(() -> JsonUtils.getJsonCodec().toJson(read.get()));
    }

    /**
     * GET /api/sessions：已落盘会话列表 + 当前模型名。
     */
    @GetMapping("/sessions")
    @Operation(summary = "查询会话列表")
    public Mono<String> list() {
        return json(() -> Map.of("sessions", sessions.list(), "model", sessions.modelName()));
    }

    /**
     * GET /api/sessions/{id}：现算快照（消息 + 卡片 + turn + pending + cursor）。
     */
    @GetMapping("/sessions/{id}")
    @Operation(summary = "查询会话快照")
    public Mono<String> snapshot(@PathVariable String id) {
        return json(() -> new HtmlArtifactExposure().copy(new OpenUiCatalogExposure().copy(sessions.snapshot(id))));
    }

    /**
     * POST /api/sessions/{id}/turns：提交一次任务，body={request_id, message}。
     */
    @PostMapping("/sessions/{id}/turns")
    @Operation(summary = "提交一轮对话")
    public Mono<String> submit(
            @PathVariable String id, @RequestBody com.beyondzy.demo.web.chat.req.SubmitTurnRequest body) {
        return json(() -> {
            if (body.attachmentIds()!=null) throw new IllegalArgumentException("附件请通过输入队列提交");
            var submission = sessions.submitWithActivity(id, body.request_id(), body.message(), body.selected_skill(),
                    body.ui_version(), body.ui_channel(), body.ui_submission(), body.html_ui_version());
            var task = submission.task();
            return new TurnReceipt(task.commandId(), task.turnId(), task.runId(), task.status(), task.error(),
                    submission.lastMessageTime());
        });
    }

    public record TurnReceipt(String commandId, String turnId, String runId, String status, String error,
                              long lastMessageTime) {}

    @GetMapping("/sessions/{id}/cards")
    public Mono<String> cards(@PathVariable String id,@RequestParam java.util.List<String> messages) {
        return json(()->sessions.cards().window(id,messages));
    }

    @GetMapping("/sessions/{id}/cards/{cardId}")
    public Mono<String> card(@PathVariable String id,@PathVariable String cardId) {
        return json(()->sessions.cards().detail(id,cardId));
    }

    @PostMapping("/sessions/{id}/cards/{cardId}/responses")
    public Mono<String> respond(@PathVariable String id,@PathVariable String cardId,
            @RequestBody com.beyondzy.demo.web.chat.req.CardResponseRequest body) {
        return json(()->sessions.cards().respond(id,cardId,body));
    }

    @PostMapping("/sessions/{id}/attachments")
    public Mono<String> upload(@PathVariable String id,@RequestBody com.beyondzy.demo.session.ChatAttachments.Upload body) {
        return json(()->{
            var ops=sessions.operations();
            if (ops==null || !ops.enabled(id)) throw new IllegalArgumentException("此会话未开启附件");
            return ops.attachments().upload(id,body);
        });
    }

    @org.springframework.web.bind.annotation.DeleteMapping("/sessions/{id}/attachments/{file}")
    public Mono<String> cancelFile(@PathVariable String id,@PathVariable String file) {
        return json(()->{
            return java.util.Map.of("removed",sessions.operations()!=null && sessions.operations().attachments().cancel(id,file));
        });
    }

    @PostMapping("/sessions/{id}/inputs")
    public Mono<String> accept(@PathVariable String id, @RequestBody com.beyondzy.demo.web.chat.req.SubmitTurnRequest body,
            @org.springframework.web.bind.annotation.RequestHeader(value="X-Chat-Operations",required=false) String capability) {
        return json(()->sessions.inputs().accept(id,body,"v1".equals(capability)));
    }

    @GetMapping("/sessions/{id}/inputs/{requestId}")
    public Mono<String> input(@PathVariable String id, @PathVariable String requestId) {
        return json(()->sessions.inputs().get(id,requestId));
    }

    @PostMapping("/sessions/{id}/inputs/{requestId}/withdraw")
    public Mono<String> withdraw(@PathVariable String id, @PathVariable String requestId) {
        return json(()->sessions.inputs().withdraw(id,requestId));
    }

    @GetMapping("/v2/threads/{id}/queue")
    public Mono<String> queue(@PathVariable String id,@RequestParam(defaultValue="0") long after,
                              @RequestParam(defaultValue="30") int limit) {
        return json(()->sessions.inputs().page(id,after,limit));
    }

    @GetMapping("/chat/skills")
    @Operation(summary = "当前用户可选择的聊天技能")
    public Mono<String> chatSkills() { return json(sessions::skillOptions); }

    @GetMapping("/chat/sidebar")
    @Operation(summary = "查询当前用户的会话侧栏置顶状态")
    public Mono<String> chatSidebar() { return json(() -> Map.of("pinned", sessions.pinnedThreads())); }

    /**
     * GET /api/sessions/{id}/stream：SSE 增量通道（大纲 5.4.2 第 2 步）。
     *
     * <p>after 参数与 Last-Event-ID 头取较大水位；300ms 轮询 committed 批次逐帧推送，
     * 每帧带 id=水位；15s keepalive 注释帧防止代理断开空连接。
     */
    @GetMapping(value = "/sessions/{id}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "订阅会话增量")
    public Flux<ServerSentEvent<String>> stream(
            @PathVariable String id,
            @RequestParam(required = false) String after,
            @RequestHeader(value = "Last-Event-ID", required = false) String lastEventId) {
        return subscribe(id, after, lastEventId, false);
    }

    /**
     * GET /api/threads/{id}/view：6.1.8 SnapshotResponse（页面视图 + 待答 + 水位）。
     */
    @GetMapping("/threads/{id}/view")
    @Operation(summary = "查询会话展示")
    public Mono<String> view(@PathVariable String id) {
        return json(() -> new HtmlArtifactExposure().copy(sessions.view(id)));
    }

    /**
     * GET /api/threads/{id}/view/events：增量通道（committed 批次 → IncrementalEvent）。
     *
     * <p>与 /stream 共用水位规则：after 与 Last-Event-ID 取较大者，300ms 轮询，15s 心跳。
     */
    @GetMapping(
            value = "/threads/{id}/view/events",
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "订阅展示增量")
    public Flux<ServerSentEvent<String>> viewEvents(
            @PathVariable String id,
            @RequestParam(required = false) String after,
            @RequestHeader(value = "Last-Event-ID", required = false) String lastEventId) {
        return subscribe(id, after, lastEventId, true);
    }

    /** 两个旧版通道共用一次快照和轮询。内部消息也要推进读取位置，防止反复拉取。 */
    private Flux<ServerSentEvent<String>> subscribe(String id, String after, String lastEventId, boolean view) {
        return CurrentUser.requireUserId().flatMapMany(userId -> {
            String uid = String.valueOf(userId);
            return Mono.fromCallable(() -> UserContext.call(uid, () -> {
                long position = Math.max(ChatHistory.position(id, after), ChatHistory.position(id, lastEventId));
                var history = sessions.history(id);
                var origin = history.originAt(sessions.log(id), position);
                var catalog = new OpenUiCatalogExposure().seed(history.snapshot());
                var html = new HtmlArtifactExposure().seed(history.snapshot());
                var projection = view ? new IncrementalEventProjection(origin.checkpoint()) : null;
                var cursor = new AtomicLong(position);
                return Flux.interval(Duration.ZERO, Duration.ofMillis(300))
                        .onBackpressureDrop()
                        .concatMap(tick -> Mono.fromCallable(() -> UserContext.call(uid, () ->
                                sessions.events(id, cursor.get(), 128))).subscribeOn(Schedulers.boundedElastic()), 1)
                        .flatMapIterable(batch -> batch)
                        .concatMap(event -> {
                            cursor.set(event.seq());
                            String eventId = ChatHistory.cursor(id, event.seq());
                            if (projection == null && !origin.accept(event)) return Flux.empty();
                            var safe = html.event(catalog.event(event));
                            if (projection == null) return Flux.just(frame("committed", eventId, ChatHistory.frame(safe)));
                            return Flux.fromIterable(projection.apply(List.of(safe)))
                                    .map(value -> frame("view", eventId, value));
                        });
            })).subscribeOn(Schedulers.boundedElastic()).flatMapMany(committed -> {
                var heartbeat = Flux.interval(Duration.ofSeconds(15))
                        .map(tick -> ServerSentEvent.<String>builder().comment("keepalive").build());
                return Flux.merge(committed, heartbeat)
                        .startWith(ServerSentEvent.<String>builder().comment("connected").build());
            });
        });
    }

    private static ServerSentEvent<String> frame(String type, String id, Object value) {
        return ServerSentEvent.builder(JsonUtils.getJsonCodec().toJson(value)).event(type).id(id).build();
    }

    /**
     * 审批提交入口，所有阻塞日志操作切至弹性线程池。
     *
     * <p>202 表示新决定已持久接收，200 表示查回已有同一决定；二者都不保证工具成功。
     * 状态冲突返回 409 并附当前视图；视图暂不可读时明确需要核对，不编造接收失败。
     */
    @PostMapping("/threads/{id}/interactions/{requestId}/answer")
    @Operation(summary = "提交审批答复")
    public Mono<ResponseEntity<String>> answer(@PathVariable String id,
            @PathVariable String requestId, @RequestBody ApprovalAnswerRequest body) {
        return AuthRequests.call(() -> {
            var operations=sessions.operations();
            if (operations!=null && operations.exists(id,requestId)) {
                var result=operations.answer(id,requestId,body);
                return ResponseEntity.status(result.status()).body(JsonUtils.getJsonCodec().toJson(result));
            }
            var receipt = sessions.answerAction(id, requestId, body.decision(), body.reason(), body.action());
            return ResponseEntity.status(receipt.created() ? 202 : 200)
                    .body(JsonUtils.getJsonCodec().toJson(receipt));
        }).onErrorResume(IllegalStateException.class, error -> currentConflict(id, error));
    }

    /** 原始选项和用户补充内容一起答复当前业务选择。 */
    @PostMapping("/threads/{id}/interactions/{requestId}/choice")
    @Operation(summary = "提交业务选项答复")
    public Mono<ResponseEntity<String>> choice(@PathVariable String id, @PathVariable String requestId,
            @RequestBody com.beyondzy.demo.web.chat.req.ChoiceAnswerRequest body) {
        return AuthRequests.call(() -> {
            var receipt = sessions.choose(id, requestId, body.option_id(), body.other_text());
            return ResponseEntity.status(receipt.created() ? 202 : 200).body(JsonUtils.getJsonCodec().toJson(receipt));
        }).onErrorResume(IllegalStateException.class, error -> currentConflict(id, error));
    }

    /** 只取消尚未答复的当前任务。 */
    @PostMapping("/threads/{id}/turns/{turnId}/cancel")
    @Operation(summary = "取消一轮对话")
    public Mono<ResponseEntity<String>> cancel(@PathVariable String id, @PathVariable String turnId) {
        return AuthRequests.call(() -> ResponseEntity.ok(JsonUtils.getJsonCodec()
                        .toJson(sessions.cancelPending(id, turnId))))
                .onErrorResume(IllegalStateException.class, error -> currentConflict(id, error));
    }

    /** 冲突不是用户的拒绝决定；返回事实帮助旧设备恢复，而不是静默覆盖先前答复。 */
    private Mono<ResponseEntity<String>> currentConflict(String id, IllegalStateException error) {
        return AuthRequests.call(() -> {
            Object current;
            try {
                current = new HtmlArtifactExposure().copy(sessions.view(id));
            } catch (RuntimeException unavailable) {
                current = Map.of("status", "reconciling");
            }
            return ResponseEntity.status(409).body(JsonUtils.getJsonCodec().toJson(
                    Map.of("error", error.getMessage(), "code", "APPROVAL_EXPIRED".equals(error.getMessage()) ? "APPROVAL_EXPIRED" : "INTERACTION_CONFLICT", "currentView", current)));
        });
    }

    /**
     * 从双日志发现已持久化的交互变化，每个订阅首次都通知，断线后无需碰巧等到新事件。
     *
     * <p>该通道不承载卡片数据，不设置执行日志事件 ID；前端收到通知后读统一视图。
     * 普通消息仍走原 view/events 增量流。重启后从日志重新发现变化，不依赖易失内存通知。
     */
    @GetMapping(value = "/threads/{id}/interactions/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "订阅待处理交互")
    public Flux<ServerSentEvent<String>> interactionEvents(@PathVariable String id) {
        return CurrentUser.requireUserId().flatMapMany(userId -> {
            String uid = String.valueOf(userId);
            Flux<ServerSentEvent<String>> changes = Flux.interval(Duration.ZERO, Duration.ofMillis(500))
                    .onBackpressureDrop()
                    .concatMap(tick -> Mono.fromCallable(() ->
                                    UserContext.call(uid, () -> sessions.interactionRevision(id)))
                            .subscribeOn(Schedulers.boundedElastic()), 1)
                    .distinctUntilChanged()
                    .map(revision -> ServerSentEvent.<String>builder("{\"type\":\"hitl-view-changed\"}")
                            .event("hitl-view-changed").build());
            Flux<ServerSentEvent<String>> heartbeat = Flux.interval(Duration.ofSeconds(15))
                    .map(tick -> ServerSentEvent.<String>builder().comment("keepalive").build());
            return Flux.merge(changes, heartbeat);
        });
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> invalid(IllegalArgumentException error) {
        return Map.of("error", error.getMessage());
    }

    @ExceptionHandler(SessionNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Map<String, String> missing(SessionNotFoundException error) {
        return Map.of("error", error.getMessage());
    }

    @ExceptionHandler(IllegalStateException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Map<String, String> conflict(IllegalStateException error) {
        String message = String.valueOf(error.getMessage());
        return Map.of("error",message,"code",java.util.Set.of("REQUEST_CONFLICT","ALREADY_CLAIMED","CARD_ALREADY_SUBMITTED","CARD_SOURCE_CONFLICT").contains(message) ? message : "CONFLICT");
    }
}
