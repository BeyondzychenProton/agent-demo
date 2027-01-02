package com.beyondzy.demo.session;

import static org.junit.jupiter.api.Assertions.*;
import com.beyondzy.demo.contract.ThreadView;
import io.agentscope.core.model.*;
import io.agentscope.core.message.*;
import io.agentscope.core.event.ConfirmResult;
import io.agentscope.core.session.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import com.beyondzy.demo.support.ChatTestDatabase;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;

/** 使用脚本模型驱动真实 Harness、JDBC 事务和模拟 MCP 写工具，不依赖真实模型服务。 */
class HitlIntegrationTest {
    @TempDir Path workspace;
    final ChatTestDatabase database = new ChatTestDatabase();
    @AfterEach void closeDatabase() { database.close(); }
    private final java.util.concurrent.atomic.AtomicLong time = new java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis());
    private ChatSessions timed(Model model) {
        var sessions=database.sessionsWithDirectory(workspace,model);
        var clock=org.mockito.Mockito.mock(java.time.Clock.class);
        org.mockito.Mockito.when(clock.millis()).thenAnswer(i->time.get());
        sessions.enableInputs(database.jdbc.getDataSource(),clock,false);
        return sessions;
    }
    private void suspended(ChatSessions sessions,int count) throws Exception {
        waitFor(()->sessions.session("test").pending().size()==count && sessions.log("test").head().owner()==null);
    }
    private org.springframework.http.ResponseEntity<String> answerHttp(ChatSessions sessions,String id,String decision) {
        return new com.beyondzy.demo.web.chat.ChatController(sessions).answer("test",id,
                new com.beyondzy.demo.web.chat.req.ApprovalAnswerRequest(decision,""))
                .contextWrite(ChatTestDatabase.security()).block(Duration.ofSeconds(10));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(longs={-1,0,1})
    void deadlineBoundary(long delta) throws Exception {
        try(var sessions=timed(new ScriptModel())) {
            sessions.submit("test","first","写笔记");
            suspended(sessions,1);
            var request=sessions.session("test").pending().values().iterator().next();
            String id=String.valueOf(request.data().get("requestId"));
            long deadline=request.occurredAt()+180000;
            time.set(deadline+delta);
            var response=answerHttp(sessions,id,"approve");
            assertEquals(delta<0?202:409,response.getStatusCode().value());
            if (delta>=0) assertTrue(response.getBody().contains("APPROVAL_EXPIRED"));
            time.set(deadline+2000);
            assertEquals(delta<0?200:409,answerHttp(sessions,id,"approve").getStatusCode().value());
            assertEquals(409,answerHttp(sessions,id,"reject").getStatusCode().value());
            assertThrows(IllegalStateException.class,()->sessions.cancelPending("test",request.turnId()));
            sessions.scanApprovals();
            suspended(sessions,0);
            sessions.scanApprovals();
            var h=card(sessions).hitl();
            assertEquals(deadline,h.deadlineAt());
            assertEquals(delta<0?"USER":"TIMEOUT",h.decisionSource());
            assertEquals(delta<0?"approved":"expired",h.interactionStatus());
            assertFalse(h.canDecide());
            assertEquals(delta<0?1:0,dispatchCount(sessions));
            if (delta>=0) assertTrue(sessions.log("test").readAfter(0,500).stream()
                    .anyMatch(e->"request/prepared".equals(e.type()) && e.payloadJson().contains(ApprovalDecisions.EXPIRED)));
        }
    }

    @Test void duplicateDecisionAndLostDeliveryReceipt() throws Exception {
        String id;
        try (var sessions=timed(new ScriptModel());var pool=Executors.newFixedThreadPool(2)) {
            sessions.submit("test","first","写笔记");
            suspended(sessions,1);
            id=card(sessions).hitl().requestId();
            var gate=new CyclicBarrier(2);
            Callable<Boolean> decide=()->{gate.await();return sessions.answer("test",id,"approve"," 原说明 ").created();};
            var one=pool.submit(decide);
            var two=pool.submit(decide);
            assertNotEquals(one.get(),two.get());
            assertThrows(IllegalStateException.class,()->sessions.answer("test",id,"approve","新说明"));
            database.jdbc.execute("ALTER TABLE chat_approval_decision ADD CONSTRAINT no_delivery CHECK (delivery_state <> 'delivered')");
            sessions.scanApprovals();
            suspended(sessions,0);
            assertEquals("ready",database.jdbc.queryForObject("SELECT delivery_state FROM chat_approval_decision",String.class));
            database.jdbc.execute("ALTER TABLE chat_approval_decision DROP CONSTRAINT no_delivery");
        }
        try(var sessions=timed(new ScriptModel())) {
            sessions.scanApprovals();
            var receipt=sessions.answer("test",id,"approve","原说明");
            assertFalse(receipt.created());
            assertNotNull(receipt.commandId());
            assertEquals(1,dispatchCount(sessions));
            assertEquals(1,new SessionInbox(sessions.log("test")).snapshot().commands().stream()
                    .filter(command->"respond".equals(command.kind())).count());
        }
    }

    @Test void 三项独立决定重启后串行交付() throws Exception {
        Model model=new ScriptModel() {
            @Override public Flux<ChatResponse> stream(List<Msg> messages,List<ToolSchema> tools,GenerateOptions options) {
                if (ChatTestDatabase.titleInput(messages,tools)!=null || messages.stream().anyMatch(m->m.hasContentBlocks(ToolUseBlock.class)))
                    return super.stream(messages,tools,options);
                var calls=new ArrayList<ContentBlock>();
                for(String id:List.of("a","b","c")) {
                    var args=Map.<String,Object>of("path",id+".txt","content","14:00");
                    calls.add(ToolUseBlock.builder().id(id).name("write_note").input(args)
                            .content(com.beyondzy.demo.readmodel.ReadModelStore.json(args)).build());
                }
                return Flux.just(ChatResponse.builder().id("three").content(calls).finishReason("tool_calls").build());
            }
        };
        long deadline;
        try (var sessions=timed(model)) {
            sessions.inputs().accept("test",InputQueueTest.body("first","三项审批"));
            suspended(sessions,3);
            var pending=sessions.session("test").pending();
            deadline=pending.get("b").occurredAt()+180000;
            // SDK 同批事件可能同毫秒。只在登记时模拟三个错开的事件时间，不改写任一日志。
            var source=org.mockito.Mockito.mock(io.agentscope.harness.agent.session.AgentSession.class);
            org.mockito.Mockito.when(source.log()).thenReturn(sessions.log("test"));
            org.mockito.Mockito.when(source.sessionId()).thenReturn("test");
            var staggered=new LinkedHashMap<String,SessionEvent>();
            for (var event:pending.values()) {
                String id=String.valueOf(event.data().get("requestId"));
                long at=deadline-180000+("abc".indexOf(id)-1)*100L;
                staggered.put(id,new SessionEvent(event.schemaVersion(),event.eventId(),event.seq(),at,
                        event.type(),event.executionRunId(),event.turnId(),event.required(),event.payloadJson()));
            }
            org.mockito.Mockito.when(source.pending()).thenReturn(staggered);
            sessions.inputs().accept("test",InputQueueTest.body("follow","改为15:00"));
            sessions.inputs().withdraw("test","follow");
            sessions.approvals().checkCancel(source,pending.get("b").turnId());
            sessions.scanApprovals();
            assertEquals(3,sessions.approvals().count("test"));
            var api=new com.beyondzy.demo.web.readmodel.ReadModelController(sessions);
            var page=api.interactions("test",0,1,"confirmation").contextWrite(ChatTestDatabase.security()).block();
            assertTrue(page.contains("\"total\":3") && page.contains("\"reminder\":true") && page.contains("14:00"),page);
            assertFalse(page.contains("15:00"));
            var log=sessions.log("test");
            var lease=log.acquire("occupied",Duration.ofSeconds(30));
            try {
                time.set(deadline-1000);
                var b=sessions.answerAction("test","b","approve","","approve");
                assertNull(b.commandId());
                assertFalse(sessions.answer("test","b","approve","").created());
                assertThrows(IllegalStateException.class,()->sessions.cancelPending("test",b.turnId()));
                var c=sessions.view("test").view().stream().filter(ThreadView.ToolCardViewModel.class::isInstance)
                        .map(ThreadView.ToolCardViewModel.class::cast).filter(x->x.toolCallId().equals("c")).findFirst().orElseThrow();
                assertFalse(c.hitl().canRespond());
                assertTrue(c.hitl().canDecide());
                time.set(deadline-100);
                sessions.scanApprovals();
                assertEquals(1,sessions.approvals().count("test"));
                assertEquals(409,answerHttp(sessions,"a","approve").getStatusCode().value());
                sessions.answerAction("test","c","reject","换日期","modify");
                assertThrows(IllegalStateException.class,()->sessions.answerAction("test","c","reject","","abandon"));
                assertEquals(0,sessions.approvals().count("test"));
                sessions.scanApprovals();
                assertEquals(3,sessions.session("test").pending().size());
            } finally { log.release(lease); }
        }
        time.set(deadline+2000);
        try (var sessions=timed(model)) {
            for(int remaining=2;remaining>=0;remaining--) {
                sessions.scanApprovals();
                suspended(sessions,remaining);
            }
            sessions.scanApprovals();
            assertEquals(1,dispatchCount(sessions));
            assertEquals("14:00",Files.readString(workspace.resolve("b.txt")));
            assertFalse(Files.exists(workspace.resolve("a.txt")));
            assertFalse(Files.exists(workspace.resolve("c.txt")));
            assertEquals(200,answerHttp(sessions,"b","approve").getStatusCode().value());
            var cards=sessions.view("test").view().stream().filter(ThreadView.ToolCardViewModel.class::isInstance)
                    .map(ThreadView.ToolCardViewModel.class::cast).toList();
            for(var card:cards) {
                var h=card.hitl();
                assertEquals(180000,h.deadlineAt()-h.requestedAt());
                assertEquals(deadline+("abc".indexOf(h.requestId())-1)*100L,h.deadlineAt());
                assertTrue(h.reminder());
                assertEquals("resolved",h.deliveryState());
                assertEquals(switch(h.requestId()){case "a"->"reject";case "b"->"approve";default->"modify";},h.action());
            }
            assertEquals(3,new SessionInbox(sessions.log("test")).snapshot().commands().stream().filter(c->c.kind().equals("respond")).count());
        }
    }

    static class ScriptModel implements Model {
        final String path;
        ScriptModel() { this("notes/审批记录.md"); }
        ScriptModel(String path) { this.path = path; }
        public String getModelName() { return "本地审批脚本模型"; }
        public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            boolean asked = messages.stream().anyMatch(m -> m.hasContentBlocks(ToolUseBlock.class));
            ContentBlock content = asked ? TextBlock.builder().text("已根据人工决定处理，本次不再重复申请。").build()
                    : ToolUseBlock.builder().id("approval-tool-001").name("write_note")
                        .input(Map.of("path", path, "content", "经人工审批写入的记录"))
                        .content(io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(Map.of("path", path, "content", "经人工审批写入的记录"))).build();
            return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString()).content(List.of(content))
                    .finishReason(asked ? "stop" : "tool_calls").build());
        }
    }
    @Test void 业务选择答复后卡片完成且刷新投影一致() throws Exception {
        Model model = new ScriptModel() {
            @Override public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                boolean answered = messages.stream().flatMap(m -> m.getContentBlocks(ToolResultBlock.class).stream())
                        .anyMatch(r -> "choice-001".equals(r.getId()) && !r.isSuspended());
                ContentBlock block = answered ? TextBlock.builder().text("选择完成").build()
                        : ToolUseBlock.builder().id("choice-001").name("request_user_choice")
                        .input(Map.of("question", "选择会议室", "options", List.of(Map.of("id", "1801", "label", "蒲公英"))))
                        .content(io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(Map.of("question", "选择会议室", "options", List.of(Map.of("id", "1801", "label", "蒲公英"))))).build();
                return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString()).content(List.of(block))
                        .finishReason(answered ? "stop" : "tool_calls").build());
            }
        };
        try (var sessions = database.sessionsWithDirectory(workspace,model)) {
            sessions.submit("test", "choice-test", "选择会议室");
            waitFor(() -> !sessions.snapshot("test").pending().isEmpty() && sessions.snapshot("test").activeRun() == null);
            var requestId = card(sessions).hitl().requestId();
            sessions.enableInputs(database.jdbc.getDataSource(),java.time.Clock.offset(java.time.Clock.systemUTC(),java.time.Duration.ofSeconds(300)),false);
            sessions.scanApprovals();
            assertEquals(0,sessions.approvals().count("test"));
            assertNull(card(sessions).hitl().deadlineAt());
            assertThrows(IllegalArgumentException.class, () -> sessions.choose("test", requestId, "forged"));
            assertThrows(IllegalArgumentException.class, () -> sessions.choose("test", requestId, "1801", "extra"));
            sessions.choose("test", requestId, "1801");
            waitFor(() -> "selected".equals(card(sessions).hitl().interactionStatus()) && sessions.snapshot("test").activeRun() == null);
            assertEquals("completed", card(sessions).status(), "选择已解决后不能继续显示正在运行");
            assertNotNull(card(sessions).endedAt());
            sessions.projection().sync("test");
            var saved = sessions.projection().store().page("test", 50, null).items().stream()
                    .filter(i -> "tool-card".equals(i.item().get("kind"))).findFirst().orElseThrow();
            assertEquals("completed", saved.item().get("status"));
        }
    }
    @Test void 重开后基础视图命中持久索引且答复仍联合最新Inbox() throws Exception {
        try (var sessions = database.sessions(workspace, new ScriptModel())) {
            pending(sessions);
            sessions.view("test");
        }
        try (var reopened = database.sessions(workspace, new ScriptModel())) {
            var current = reopened.view("test");
            assertEquals(0, reopened.viewReadStats().builds(), "重开后的基础视图不应再次重建");
            assertTrue(reopened.viewReadStats().indexHits() > 0);
            assertFalse(current.pendingInteractions().isEmpty());
            var requestId = card(reopened).hitl().requestId();
            reopened.answer("test", requestId, "reject", "校验缓存不会覆盖新答复");
            waitFor(() -> "rejected".equals(card(reopened).hitl().interactionStatus()));
            assertFalse(card(reopened).hitl().canRespond());
        }
    }

    private ThreadView.ToolCardViewModel card(ChatSessions sessions) {
        return sessions.view("test").view().stream().filter(ThreadView.ToolCardViewModel.class::isInstance)
                .map(ThreadView.ToolCardViewModel.class::cast).filter(c -> c.hitl() != null).findFirst().orElseThrow();
    }

    @Test void 增量展示审批与旧视图一致并跟随Inbox答复() throws Exception {
        try (var sessions = database.sessions(workspace, new ScriptModel())) {
            pending(sessions);
            sessions.projection().sync("test");
            var initial = sessions.projection().store().pending("test");
            assertEquals(1, initial.size());
            assertEquals("pending", ((Map<?, ?>) initial.get(0).item().get("hitl")).get("interactionStatus"));
            String requestId = card(sessions).hitl().requestId();
            sessions.answer("test", requestId, "reject", "验证增量展示");
            waitFor(() -> "rejected".equals(card(sessions).hitl().interactionStatus()) && sessions.snapshot("test").activeRun() == null);
            sessions.projection().sync("test");
            assertEquals(0, sessions.projection().store().pendingCount("test"));
            var page = sessions.projection().store().page("test", 50, null);
            var actual = page.items().stream().filter(item -> item.item().get("kind").equals("tool-card")).findFirst().orElseThrow();
            var expected = sessions.view("test").view().stream().filter(ThreadView.ToolCardViewModel.class::isInstance).findFirst().orElseThrow();
            assertEquals(io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(expected),
                    io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(actual.item()));
        }
    }
    private void waitFor(BooleanSupplier condition) throws Exception {
        long limit = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        Throwable last = null;
        while (System.nanoTime() < limit) {
            try { if (condition.getAsBoolean()) return; } catch (RuntimeException error) { last = error; }
            Thread.sleep(50);
        }
        throw new AssertionError("等待框架处理超时", last);
    }
    private void pending(ChatSessions sessions) throws Exception {
        sessions.submit("test", "first", "请记录审批测试笔记");
        waitFor(() -> !sessions.snapshot("test").pending().isEmpty() && sessions.snapshot("test").activeRun() == null);
        assertEquals("pending", card(sessions).hitl().interactionStatus());
        assertFalse(Files.exists(workspace.resolve("notes/审批记录.md")), "审批前不得产生写入效果");
    }
    private long dispatchCount(ChatSessions sessions) {
        var log = sessions.log("test");
        long count = 0;
        for (var event : log.scan(0, log.head().seq()))
            if (event.type().equals("tool/dispatch") && "write_note".equals(event.data().get("name"))) count++;
        return count;
    }
    @Test void 批准刷新重试与冲突不会重复执行() throws Exception {
        try (var sessions = database.sessions(workspace, new ScriptModel())) {
            pending(sessions);
            String id = card(sessions).hitl().requestId();
            var receipt = sessions.answer("test", id, "approve", "确认写入");
            waitFor(() -> Files.exists(workspace.resolve("notes/审批记录.md")) && sessions.snapshot("test").activeRun() == null);
            assertEquals("approved", card(sessions).hitl().interactionStatus());
            assertFalse(card(sessions).hitl().canRespond());
            var retry = sessions.answer("test", id, "approve", "确认写入");
            assertFalse(retry.created());
            assertEquals(receipt.commandId(), retry.commandId());
            assertThrows(IllegalStateException.class, () -> sessions.answer("test", id, "reject", "确认写入"));
            assertEquals(1, dispatchCount(sessions));
        }
        try (var reopened = database.sessions(workspace, new ScriptModel())) {
            assertEquals("approved", card(reopened).hitl().interactionStatus());
            assertEquals(1, dispatchCount(reopened));
        }
    }
    @Test void 拒绝原因进入上下文且不写文件() throws Exception {
        try (var sessions = database.sessions(workspace, new ScriptModel())) {
            pending(sessions);
            sessions.answer("test", card(sessions).hitl().requestId(), "reject", "内容需要修改");
            waitFor(() -> card(sessions).hitl().interactionStatus().equals("rejected") && sessions.snapshot("test").activeRun() == null);
            assertEquals("内容需要修改", card(sessions).hitl().reason());
            assertEquals(0, dispatchCount(sessions));
            assertFalse(Files.exists(workspace.resolve("notes/审批记录.md")));
        }
    }
    @Test void 取消后旧卡片不能恢复任务() throws Exception {
        try (var sessions = database.sessions(workspace, new ScriptModel())) {
            pending(sessions);
            var c = card(sessions);
            sessions.cancelPending("test", c.turnId());
            assertEquals("cancelled", card(sessions).hitl().interactionStatus());
            assertThrows(IllegalStateException.class, () -> sessions.answer("test", c.hitl().requestId(), "approve", ""));
            assertEquals("cancelled", sessions.cancelPending("test", c.turnId()).get("status"));
            assertEquals(0, dispatchCount(sessions));
        }
    }
    @Test void 待答任务重启后仍能批准() throws Exception {
        try (var sessions = database.sessions(workspace, new ScriptModel())) { pending(sessions); }
        try (var sessions = database.sessions(workspace, new ScriptModel())) {
            assertEquals("pending", card(sessions).hitl().interactionStatus());
            sessions.answer("test", card(sessions).hitl().requestId(), "approve", "");
            waitFor(() -> Files.exists(workspace.resolve("notes/审批记录.md")));
        }
    }
    @Test void 已接收未启动的答复在重启后执行() throws Exception {
        ToolUseBlock call; String turn;
        try (var sessions = database.sessions(workspace, new ScriptModel())) {
            pending(sessions);
            var c = card(sessions); turn = c.turnId();
            call = io.agentscope.core.util.JsonUtils.getJsonCodec().convertValue(
                    sessions.snapshot("test").pending().getFirst().data().get("call"), ToolUseBlock.class);
        }
        // 此时没有调度器，精确构造持久接收后、执行前的恢复点。
        var store = new io.agentscope.harness.agent.session.WorkspaceSessionLogStore(
                new io.agentscope.harness.agent.filesystem.local.LocalFilesystem(workspace));
        // 借用未启动的框架会话读取同一日志。
        var agent = io.agentscope.harness.agent.HarnessAgent.builder().name("恢复验证").agentId("session-chat")
                .model(new ScriptModel()).workspace(workspace).sessionLogStore(store).build();
        var session = agent.session(io.agentscope.core.agent.RuntimeContext.builder().userId("1").sessionId("test").build());
        var command = new SessionInbox.Command("durable-answer", "respond", turn,
                List.of(UserMessage.builder().textContent("").metadata(Map.of(Msg.METADATA_CONFIRM_RESULTS,
                        List.of(new ConfirmResult(true, call)))).build()), List.of(call.getId()));
        new SessionInbox(session.log()).locked(tx -> tx.accept(command));
        assertEquals("processing", new HitlService().interactions(session).get(call.getId()).hitl().interactionStatus());
        session.close(); agent.close();
        try (var reopened = database.sessions(workspace, new ScriptModel())) {
            waitFor(() -> Files.exists(workspace.resolve("notes/审批记录.md")));
            waitFor(() -> card(reopened).hitl().interactionStatus().equals("approved"));
            assertEquals(1, dispatchCount(reopened));
        }
    }
    @Test void 批准后工具失败仍保留批准事实() throws Exception {
        try (var sessions = database.sessions(workspace, new ScriptModel("../不允许.md"))) {
            pending(sessions);
            sessions.answer("test", card(sessions).hitl().requestId(), "approve", "");
            waitFor(() -> sessions.snapshot("test").activeRun() == null && card(sessions).status().equals("failed"));
            assertEquals("approved", card(sessions).hitl().interactionStatus());
            assertEquals(1, dispatchCount(sessions));
        }
    }
    @Test void 两端相同提交合并相反提交冲突() throws Exception {
        try (var sessions = database.sessions(workspace, new ScriptModel())) {
            pending(sessions);
            String id = card(sessions).hitl().requestId();
            try (var pool = Executors.newFixedThreadPool(2)) {
                var gate = new CountDownLatch(1);
                Callable<HitlService.AnswerReceipt> action = () -> { gate.await(); return sessions.answer("test", id, "approve", ""); };
                var first = pool.submit(action); var second = pool.submit(action); gate.countDown();
                var a = first.get(20, TimeUnit.SECONDS); var b = second.get(20, TimeUnit.SECONDS);
                assertEquals(a.commandId(), b.commandId()); assertNotEquals(a.created(), b.created());
            }
            assertThrows(IllegalStateException.class, () -> sessions.answer("test", id, "reject", ""));
            waitFor(() -> Files.exists(workspace.resolve("notes/审批记录.md")));
            assertEquals(1, dispatchCount(sessions));
        }
    }
    @Test void 批准与取消竞争只形成可解释结果() throws Exception {
        try (var sessions = database.sessions(workspace, new ScriptModel())) {
            pending(sessions); var c = card(sessions);
            try (var pool = Executors.newFixedThreadPool(2)) {
                var gate = new CountDownLatch(1);
                Callable<Boolean> approve = () -> { gate.await(); try { sessions.answer("test", c.hitl().requestId(), "approve", ""); return true; } catch (IllegalStateException e) { return false; } };
                Callable<Boolean> cancel = () -> { gate.await(); try { sessions.cancelPending("test", c.turnId()); return true; } catch (IllegalStateException e) { return false; } };
                var a = pool.submit(approve); var b = pool.submit(cancel); gate.countDown();
                assertNotEquals(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS));
            }
            waitFor(() -> sessions.snapshot("test").activeRun() == null && Set.of("approved", "cancelled").contains(card(sessions).hitl().interactionStatus()));
            var h = card(sessions).hitl();
            if (h.interactionStatus().equals("cancelled")) assertEquals(0, dispatchCount(sessions));
            else { assertEquals("approved", h.interactionStatus()); assertEquals(1, dispatchCount(sessions)); }
        }
    }
    @Test void 重连通知无需等待新事件且不伪造日志游标() throws Exception {
        try (var sessions = database.sessions(workspace, new ScriptModel())) {
            pending(sessions);
            var controller = new com.beyondzy.demo.web.chat.ChatController(sessions);
            var first = controller.interactionEvents("test").next().contextWrite(ChatTestDatabase.security()).block(Duration.ofSeconds(5));
            assertNotNull(first); assertEquals("hitl-view-changed", first.event()); assertNull(first.id());
            var receipt = sessions.answer("test", card(sessions).hitl().requestId(), "reject", "");
            var reconnect = controller.interactionEvents("test").next().contextWrite(ChatTestDatabase.security()).block(Duration.ofSeconds(5));
            assertNotNull(reconnect); assertEquals("hitl-view-changed", reconnect.event());
            // 收到通知不代表答复执行已收尾，关闭临时日志前等本轮写入者释放租约。
            waitFor(() -> sessions.task("test", receipt.commandId()).settled()
                    && sessions.log("test").head().owner() == null);
        }
    }

    @Test void 接口返回接收重复与冲突状态码() throws Exception {
        try (var sessions = database.sessions(workspace, new ScriptModel())) {
            pending(sessions);
            var controller = new com.beyondzy.demo.web.chat.ChatController(sessions);
            String id = card(sessions).hitl().requestId();
            var approved = new com.beyondzy.demo.web.chat.req.ApprovalAnswerRequest("approve", "");
            assertEquals(202, controller.answer("test", id, approved).contextWrite(ChatTestDatabase.security()).block(Duration.ofSeconds(10)).getStatusCode().value());
            assertEquals(200, controller.answer("test", id, approved).contextWrite(ChatTestDatabase.security()).block(Duration.ofSeconds(10)).getStatusCode().value());
            var conflict = controller.answer("test", id, new com.beyondzy.demo.web.chat.req.ApprovalAnswerRequest("reject", ""))
                    .contextWrite(ChatTestDatabase.security()).block(Duration.ofSeconds(10));
            assertEquals(409, conflict.getStatusCode().value());
            assertTrue(conflict.getBody().contains("currentView"));
        }
    }

    @Test void 两端同时提交相反决定只接收一方() throws Exception {
        try (var sessions = database.sessions(workspace, new ScriptModel())) {
            pending(sessions);
            String id = card(sessions).hitl().requestId();
            try (var pool = Executors.newFixedThreadPool(2)) {
                var gate = new CountDownLatch(1);
                java.util.function.Function<String, Boolean> send = decision -> {
                    try { sessions.answer("test", id, decision, ""); return true; }
                    catch (IllegalStateException error) { return false; }
                };
                var a = pool.submit(() -> { gate.await(); return send.apply("approve"); });
                var b = pool.submit(() -> { gate.await(); return send.apply("reject"); });
                gate.countDown();
                assertNotEquals(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS));
            }
            waitFor(() -> Set.of("approved", "rejected").contains(card(sessions).hitl().interactionStatus())
                    && sessions.snapshot("test").activeRun() == null);
            assertEquals(card(sessions).hitl().decision().equals("approved") ? 1 : 0, dispatchCount(sessions));
        }
    }

    @Test void 取消接口幂等并在旧批准冲突时返回当前视图() throws Exception {
        try (var sessions = database.sessions(workspace, new ScriptModel())) {
            pending(sessions);
            var c = card(sessions);
            var controller = new com.beyondzy.demo.web.chat.ChatController(sessions);
            assertEquals(200, controller.cancel("test", c.turnId()).contextWrite(ChatTestDatabase.security()).block(Duration.ofSeconds(10)).getStatusCode().value());
            assertEquals(200, controller.cancel("test", c.turnId()).contextWrite(ChatTestDatabase.security()).block(Duration.ofSeconds(10)).getStatusCode().value());
            var stale = controller.answer("test", c.hitl().requestId(),
                    new com.beyondzy.demo.web.chat.req.ApprovalAnswerRequest("approve", ""))
                    .contextWrite(ChatTestDatabase.security()).block(Duration.ofSeconds(10));
            assertEquals(409, stale.getStatusCode().value());
            assertTrue(stale.getBody().contains("cancelled"));
            assertEquals(0, dispatchCount(sessions));
        }
    }

    @Test void 普通文本分片不触发完整交互快照通知() throws Exception {
        try (var sessions = database.sessions(workspace, new ScriptModel())) {
            pending(sessions);
            String before = sessions.interactionRevision("test");
            var log = sessions.log("test");
            var writer = log.acquire("文本分片验证", Duration.ofSeconds(10));
            try {
                long seq = log.head().seq();
                var text = new SessionEvent(1, UUID.randomUUID().toString(), seq + 1,
                        System.currentTimeMillis(), "model/chunk", writer.owner(), "first", true,
                        io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(Map.of("modelCallId", "增量测试",
                                "chunk", Map.of("id", "增量消息", "content", List.of(TextBlock.builder().text("新增文本").build())))));
                log.commit(writer, UUID.randomUUID().toString(), seq, List.of(text));
            } finally { log.release(writer); }
            assertEquals(before, sessions.interactionRevision("test"));
        }
    }

}
