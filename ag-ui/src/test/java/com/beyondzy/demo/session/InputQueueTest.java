package com.beyondzy.demo.session;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.beyondzy.demo.config.skill.VersionedSkillRepository;
import com.beyondzy.demo.contract.UserContext;
import com.beyondzy.demo.support.ChatTestDatabase;
import com.beyondzy.demo.web.chat.req.SubmitTurnRequest;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;

class InputQueueTest {
    @TempDir Path root;
    final String thread = "p1-"+UUID.randomUUID();
    final List<List<String>> seen = new CopyOnWriteArrayList<>();
    final Model model = new HitlIntegrationTest.ScriptModel() {
        @Override public Flux<ChatResponse> stream(List<Msg> msgs,List<ToolSchema> tools,GenerateOptions options) {
            String title = ChatTestDatabase.titleInput(msgs,tools);
            if (title!=null) return Flux.just(ChatResponse.builder().id("title")
                    .content(List.of(TextBlock.builder().text(title).build())).finishReason("stop").build());
            seen.add(msgs.stream().filter(m->m.getRole()==MsgRole.USER).map(Msg::getTextContent).toList());
            return super.stream(msgs,tools,options);
        }
    };
    static SubmitTurnRequest body(String request,String text) { return new SubmitTurnRequest(request,text,null); }
    static void await(BooleanSupplier test) throws Exception {
        for (int i=0;i<400;i++) { if (test.getAsBoolean()) return; Thread.sleep(50); }
        fail("等待队列超时");
    }
    ChatSessions open(ChatTestDatabase db) {
        var sessions = db.sessionsWithDirectory(root,model);
        sessions.enableInputs(db.jdbc.getDataSource());
        return sessions;
    }
    private ChatTestDatabase database() {
        String url = Boolean.getBoolean("p1.mysql") ?
            "jdbc:mysql://127.0.0.1:13389/openui_acceptance?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai" : null;
        return new ChatTestDatabase(url);
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"valid","withdraw","revoked"})
    void skillBarrier(String mode) throws Exception {
        var repo = mock(VersionedSkillRepository.class);
        var skill = new io.agentscope.core.skill.AgentSkill("quote","报价规则","报价正文",Map.of(),
                com.beyondzy.demo.config.skill.SkillJdbc.SOURCE);
        var snapshot = new VersionedSkillRepository.Snapshot(List.of(skill),Map.of("quote",11L));
        when(repo.capture(anyString(),anyString())).thenReturn(snapshot);
        when(repo.restore(anyString(),anyString(),anyString())).thenReturn(snapshot);
        when(repo.getSource()).thenReturn(skill.getSource());
        when(repo.getAllSkills(any(io.agentscope.core.agent.RuntimeContext.class))).thenCallRealMethod();
        var selected = new com.beyondzy.demo.contract.SelectedChatSkill("quote",VersionedSkillRepository.fingerprint(skill));
        try (var db = database(); var sessions = new ChatSessions(root,model,
                new io.agentscope.core.session.InMemorySessionLogStore(),"1",db.display,db.readModels,
                db.agentSessions,List.of(ChatTestDatabase.noteTool(root)),repo)) {
            sessions.enableInputs(db.jdbc.getDataSource());
            var q = sessions.inputs();
            q.accept(thread,body("A","first"));
            var log = sessions.log(thread);
            await(()->!sessions.session(thread).pending().isEmpty() && log.head().owner()==null);
            q.accept(thread,body("B","same"));
            q.accept(thread,new SubmitTurnRequest("C","skill",selected));
            q.accept(thread,body("D","same"));
            if ("withdraw".equals(mode)) q.withdraw(thread,"C");
            if ("revoked".equals(mode)) when(repo.capture(anyString(),anyString()))
                    .thenReturn(new VersionedSkillRepository.Snapshot(List.of(),Map.of()));
            assertEquals("queued",q.get(thread,"B").state());
            sessions.answer(thread,sessions.session(thread).pending().keySet().iterator().next(),"reject","test");
            await(()->!q.status(thread).pending() && log.head().owner()==null &&
                    "delivered".equals(q.get(thread,"D").state()));
            var a=q.get(thread,"A");
            var b=q.get(thread,"B");
            var c=q.get(thread,"C");
            var d=q.get(thread,"D");
            assertEquals(a.turnId(),b.turnId());
            assertNotEquals(b.messageId(),d.messageId());
            assertEquals(b,q.accept(thread,body("B","same")));
            assertEquals("withdraw".equals(mode),a.turnId().equals(d.turnId()));
            if ("valid".equals(mode)) {
                assertNotEquals(a.turnId(),c.turnId());
                assertEquals(c.turnId(),d.turnId());
                assertEquals(List.of("first","same","skill","same"),seen.getLast());
            } else {
                assertEquals("withdraw".equals(mode)?"withdrawn":"failed",c.state());
                assertNull(c.commandId());
                assertEquals(List.of("first","same","same"),seen.getLast());
            }
            var expected = "valid".equals(mode) ? List.of("A","B","C","D") : List.of("A","B","D");
            var commands = new io.agentscope.core.session.SessionInbox(log).snapshot().commands().stream()
                    .filter(x->!"respond".equals(x.kind())).toList();
            assertEquals(expected,commands.stream().map(x->x.id()).toList());
            var applied = io.agentscope.core.session.SessionTurns.read(log).applied();
            for (var command:commands) if ("steer".equals(command.kind())) {
                assertTrue(applied.contains(command.id()));
                assertFalse(command.messages().getFirst().getMetadata().containsKey(VersionedSkillRepository.TURN_PINS));
            }
            assertEquals(expected.stream().map(id->"message:input-"+id+"-0").toList(),
                    sessions.snapshot(thread).items().stream().filter(i->"user".equals(i.role())).map(i->i.id()).toList());
            sessions.projection().sync(thread);
            assertTrue(sessions.projection().status(thread).commands().stream()
                    .anyMatch(x->"B".equals(x.commandId()) && "applied".equals(x.status())));
        }
    }

    @Test void liveReasoningConsumesTwoRequestsOnce() throws Exception {
        var gate = reactor.core.publisher.Sinks.<Void>one();
        var held = new HitlIntegrationTest.ScriptModel() {
            @Override public Flux<ChatResponse> stream(List<Msg> msgs,List<ToolSchema> tools,GenerateOptions options) {
                var reply = ChatResponse.builder().id(UUID.randomUUID().toString())
                        .content(List.of(TextBlock.builder().text("done").build())).finishReason("stop").build();
                if (ChatTestDatabase.titleInput(msgs,tools)!=null) return Flux.just(reply);
                seen.add(msgs.stream().filter(m->m.getRole()==MsgRole.USER).map(Msg::getId).toList());
                return seen.size()==1 ? gate.asMono().thenMany(Flux.just(reply)) : Flux.just(reply);
            }
        };
        try (var db = database();var sessions = db.sessionsWithDirectory(root,held)) {
            sessions.enableInputs(db.jdbc.getDataSource());
            var q = sessions.inputs();
            q.accept(thread,body("A","first"));
            await(()->seen.size()==1);
            for (String id:List.of("B","D","B")) q.accept(thread,body(id,"same"));
            await(()->"delivered".equals(q.get(thread,"D").state()));
            sessions.projection().sync(thread);
            assertEquals(2,sessions.projection().status(thread).commands().stream()
                    .filter(x->"processing".equals(x.status())).count());
            assertEquals(0,q.status(thread).queuedCount());
            assertThrows(IllegalStateException.class,()->q.withdraw(thread,"B"));
            gate.tryEmitEmpty();
            await(()->seen.size()==2 && sessions.log(thread).head().owner()==null);
            assertEquals(List.of("input-A-0","input-B-0","input-D-0"),seen.getLast());
            assertEquals(q.get(thread,"A").turnId(),q.get(thread,"D").turnId());
        } finally { gate.tryEmitEmpty(); }
    }

    @Test void timeoutCannotRetryBeforeQueuedInstruction() throws Exception {
        var clock=mock(java.time.Clock.class);
        when(clock.millis()).thenReturn(System.currentTimeMillis());
        var toolsSeen=new CopyOnWriteArrayList<Boolean>();
        String stop="不需要另发查询。请只回复 9 加 6 的结果，不调用任何工具。";
        var retrying=new HitlIntegrationTest.ScriptModel() {
            @Override public Flux<ChatResponse> stream(List<Msg> msgs,List<ToolSchema> tools,GenerateOptions options) {
                if (ChatTestDatabase.titleInput(msgs,tools)!=null) return model.stream(msgs,tools,options);
                var users=msgs.stream().filter(m->m.getRole()==MsgRole.USER).map(Msg::getTextContent).toList();
                seen.add(users);
                boolean callable=tools!=null && tools.stream().anyMatch(tool->"write_note".equals(tool.getName()));
                toolsSeen.add(callable);
                // 模拟旧上下文仍会继续申请同一工具，新用户要求可见后才停止。
                if (callable && !users.contains(stop)) {
                    var args=Map.<String,Object>of("path","notes/验收.md","content","验收");
                    var call=ToolUseBlock.builder().id("attempt-"+seen.size()).name("write_note").input(args)
                            .content(io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(args)).build();
                    return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString()).content(List.of(call)).finishReason("tool_calls").build());
                }
                return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString()).content(List.of(
                        TextBlock.builder().text(users.contains(stop)?"15":"已超时").build())).finishReason("stop").build());
            }
        };
        try (var db=database(); var sessions=db.sessionsWithDirectory(root,retrying)) {
            sessions.enableInputs(db.jdbc.getDataSource(),clock,false);
            var q=sessions.inputs();
            q.accept(thread,body("A","first"));
            await(()->!sessions.session(thread).pending().isEmpty() && sessions.log(thread).head().owner()==null);
            var deadline=sessions.session(thread).pending().values().iterator().next().occurredAt()+180000;
            q.accept(thread,body("B",stop));
            assertEquals("queued",q.get(thread,"B").state());
            when(clock.millis()).thenReturn(deadline+1);
            sessions.scanApprovals();
            await(()->seen.size()>=2 && sessions.log(thread).head().owner()==null);
            sessions.scanApprovals();
            assertTrue(sessions.session(thread).pending().isEmpty(),"超时后不应再次申请原工具");
            await(()->seen.size()>=3 && sessions.log(thread).head().owner()==null && "delivered".equals(q.get(thread,"B").state()));
            assertEquals(List.of(true,false,true),toolsSeen);
            assertEquals(1,Collections.frequency(seen.getLast(),stop));
            assertNotEquals(q.get(thread,"A").turnId(),q.get(thread,"B").turnId());
            assertEquals(1,db.jdbc.queryForObject("SELECT COUNT(*) FROM chat_approval_decision",Integer.class));
            assertFalse(java.nio.file.Files.exists(root.resolve("notes/验收.md")));
        }
    }

    @Test void offlineExpiryUsesOriginalClockAndSurvivesRedeliveryCheck() throws Exception {
        try (var db=database()) {
            long deadline;
            try (var sessions=db.sessionsWithDirectory(root,model)) {
                sessions.submit(thread,"first","first");
                await(()->!sessions.session(thread).pending().isEmpty() && sessions.log(thread).head().owner()==null);
                deadline=sessions.session(thread).pending().values().iterator().next().occurredAt()+180000;
            }
            var clock=java.time.Clock.fixed(java.time.Instant.ofEpochMilli(deadline+1),java.time.ZoneOffset.UTC);
            try (var sessions=db.sessionsWithDirectory(root,model)) {
                sessions.enableInputs(db.jdbc.getDataSource(),clock,false,false);
                assertEquals(new ApprovalDecisions.Inventory(1,1,0),sessions.approvals().inventory());
                sessions.scanApprovals();
                await(()->sessions.session(thread).pending().isEmpty() && sessions.log(thread).head().owner()==null && seen.size()==2);
                sessions.scanApprovals();
                assertEquals(0,sessions.approvals().count(thread));
                var card=sessions.view(thread).view().stream().filter(com.beyondzy.demo.contract.ThreadView.ToolCardViewModel.class::isInstance)
                        .map(com.beyondzy.demo.contract.ThreadView.ToolCardViewModel.class::cast).findFirst().orElseThrow();
                assertEquals("TIMEOUT",card.hitl().decisionSource());
                assertEquals("expired",card.hitl().interactionStatus());
                assertEquals(deadline,card.hitl().deadlineAt());
                assertEquals("resolved",card.hitl().deliveryState());
            }
            try (var sessions=db.sessionsWithDirectory(root,model)) {
                sessions.enableInputs(db.jdbc.getDataSource(),clock,false);
                sessions.scanApprovals();
                assertEquals(1,new io.agentscope.core.session.SessionInbox(sessions.log(thread)).snapshot()
                        .commands().stream().filter(c->"respond".equals(c.kind())).count());
                assertFalse(java.nio.file.Files.exists(root.resolve("notes/审批记录.md")));
            }
        }
    }

    @Test void cancellationKeepsUnclaimedTextForNextTurn() throws Exception {
        try (var db = database(); var sessions = open(db)) {
            var q = sessions.inputs();
            q.accept(thread,body("A","first"));
            await(()->!sessions.session(thread).pending().isEmpty() && sessions.log(thread).head().owner()==null
                    && q.get(thread,"A").turnId()!=null);
            q.accept(thread,body("B","second"));
            sessions.cancelPending(thread,q.get(thread,"A").turnId());
            await(()->"delivered".equals(q.get(thread,"B").state()) && sessions.log(thread).head().owner()==null);
            assertNotEquals(q.get(thread,"A").turnId(),q.get(thread,"B").turnId());
            assertEquals(1,seen.getLast().stream().filter("second"::equals).count());
        }
    }

    @Test void steerWritebackAfterRestart() throws Exception {
        try (var db = database()) {
            try (var sessions = open(db)) {
                var q = sessions.inputs();
                q.accept(thread,body("A","first"));
                await(()->!sessions.session(thread).pending().isEmpty() && sessions.log(thread).head().owner()==null
                        && "delivered".equals(q.get(thread,"A").state()));
                db.jdbc.execute("ALTER TABLE chat_input ADD CONSTRAINT stop_steer CHECK (route <> 'steer' OR state <> 'delivered')");
                q.accept(thread,body("B","second"));
                sessions.answer(thread,sessions.session(thread).pending().keySet().iterator().next(),"reject","test");
                await(()->seen.size()==3 && sessions.log(thread).head().owner()==null);
                assertEquals("dispatching",q.get(thread,"B").state());
                sessions.projection().sync(thread);
                assertTrue(sessions.projection().status(thread).commands().stream()
                        .anyMatch(x->"B".equals(x.commandId()) && "applied".equals(x.status())));
            }
            db.jdbc.execute("ALTER TABLE chat_input DROP CONSTRAINT stop_steer");
            try (var sessions = open(db)) {
                var q = sessions.inputs();
                await(()->"delivered".equals(q.get(thread,"B").state()));
                assertEquals(q.get(thread,"A").turnId(),q.get(thread,"B").turnId());
                assertEquals(3,seen.size());
                assertEquals(1,new io.agentscope.core.session.SessionInbox(sessions.log(thread)).snapshot()
                        .commands().stream().filter(cmd->"B".equals(cmd.id())).count());
                assertEquals(q.get(thread,"B").acceptedAt(),SessionActivity.history(sessions.log(thread)).last);
            }
        }
    }

    @Test void queueAndResume() throws Exception {
        try (var db = database()) {
            long time;
            try (var sessions = open(db)) {
                var q = sessions.inputs();
                q.accept(thread,body("A","first"));
                await(()->!sessions.session(thread).pending().isEmpty() && sessions.log(thread).head().owner()==null);
                var b = q.accept(thread,body("B","second"));
                time = b.acceptedAt();
                assertEquals(2,b.seq());
                assertEquals(time,q.accept(thread,body("B","second")).acceptedAt());
                assertThrows(IllegalStateException.class,()->q.accept(thread,body("B","other")));
                assertThrows(IllegalStateException.class,()->sessions.submit(thread,"bypass","legacy"));
                assertThrows(com.beyondzy.demo.exception.session.SessionNotFoundException.class,
                        ()->UserContext.run("2",()->q.get(thread,"B")));
                assertThrows(com.beyondzy.demo.exception.session.SessionNotFoundException.class,()->q.get("other","B"));
                q.accept(thread,body("C","excluded"));
                assertEquals(2,q.page(thread,0,1).total());
                assertEquals("C",q.page(thread,b.seq(),1).items().getFirst().requestId());
                assertEquals("withdrawn",q.withdraw(thread,"C").state());
                assertEquals(1,q.status(thread).queuedCount());
                try (var pool = Executors.newFixedThreadPool(6)) {
                    var rename = pool.submit(()->sessions.renameThread(thread,"保留标题"));
                    var pin = pool.submit(()->sessions.pinThread(thread,true));
                    var hide = pool.submit(()->assertThrows(IllegalStateException.class,()->sessions.hideThread(thread)));
                    var results = new HashSet<Long>();
                    var tasks = new ArrayList<Future<InputQueue.Receipt>>();
                    for (int i=0;i<10;i++) {
                        String id="x"+i;
                        tasks.add(pool.submit(()->q.accept(thread,body(id,"temp"))));
                    }
                    for (var task:tasks) {
                        var item = task.get(20,TimeUnit.SECONDS);
                        results.add(item.seq());
                        q.withdraw(thread,item.requestId());
                    }
                    assertEquals(10,results.size());
                    rename.get(); pin.get(); hide.get();
                    assertTrue(sessions.pinnedThreads().contains(thread));
                    assertEquals("保留标题",db.jdbc.queryForObject("SELECT title FROM agent_session WHERE session_id=?",String.class,thread));
                }
                assertEquals(1,seen.size());
                q.accept(thread+"-other",body("A","separate"));
                await(()->!sessions.session(thread+"-other").pending().isEmpty());
                assertEquals("queued",q.get(thread,"B").state());
            }
            try (var sessions = open(db)) {
                var q = sessions.inputs();
                assertEquals(time,q.get(thread,"B").acceptedAt());
                assertEquals(1,q.status(thread).queuedCount());
                String pending = sessions.session(thread).pending().keySet().iterator().next();
                sessions.answer(thread,pending,"reject","test");
                await(()->"delivered".equals(q.get(thread,"B").state()) && seen.size()>=4 && sessions.log(thread).head().owner()==null);
                assertEquals(List.of("first","second"),seen.getLast());
                assertTrue(seen.stream().noneMatch(row->row.contains("excluded")));
                assertThrows(IllegalStateException.class,()->q.withdraw(thread,"B"));
                assertEquals(q.get(thread,"A").turnId(),q.get(thread,"B").turnId());
                assertTrue(io.agentscope.core.session.SessionTurns.read(sessions.log(thread)).applied().contains("B"));
                assertEquals(2,sessions.snapshot(thread).items().stream().filter(i->"user".equals(i.role())).count());
            }
        }
    }

    @Test void acceptedOnlyRestartAndClaimRace() throws Exception {
        try (var db = database()) {
            try (var sessions = open(db)) {
                var q = sessions.inputs();
                q.close(); // 暂停唤醒，模拟受理完成后进程退出
                q.accept(thread,body("start","first"));
                assertEquals(0,sessions.log(thread).head().seq());
                assertNotNull(sessions.thread(thread));
            }
            try (var sessions = open(db); var pool = Executors.newFixedThreadPool(2)) {
                var q = sessions.inputs();
                await(()->!sessions.session(thread).pending().isEmpty() && sessions.log(thread).head().owner()==null);
                sessions.answer(thread,sessions.session(thread).pending().keySet().iterator().next(),"reject","test");
                await(()->seen.size()==2 && sessions.log(thread).head().owner()==null && !q.status(thread).pending());
                q.accept(thread,body("race","race"));
                var gate = new CyclicBarrier(2);
                var start = pool.submit(()->{gate.await(); q.advance(thread); return true;});
                var cancel = pool.submit(()->{
                    gate.await();
                    try { return q.withdraw(thread,"race").state(); }
                    catch (IllegalStateException conflict) { return conflict.getMessage(); }
                });
                start.get();
                var outcome = cancel.get();
                assertTrue(Set.of("withdrawn","ALREADY_CLAIMED").contains(outcome));
                await(()->!q.status(thread).pending() && sessions.log(thread).head().owner()==null);
                assertEquals("withdrawn".equals(outcome)?0:1,seen.stream().filter(row->row.contains("race")).count());
            }
        }
    }

    @Test void recoverAfterInboxAcceptanceBeforeReceiptWriteback() throws Exception {
        try (var db = new ChatTestDatabase()) {
            db.jdbc.execute("ALTER TABLE chat_input ADD CONSTRAINT stop_delivery CHECK (state <> 'delivered')");
            try (var sessions = open(db)) {
                var q = sessions.inputs();
                q.close();
                q.accept(thread,body("first","first"));
                try { q.advance(thread); }
                catch (org.springframework.dao.DataIntegrityViolationException expected) { /* 可能在首次投递内已启动 */ }
                await(()->!sessions.session(thread).pending().isEmpty() && sessions.log(thread).head().owner()==null);
                assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->q.advance(thread));
                assertEquals("dispatching",q.get(thread,"first").state());
                assertEquals(1,seen.size());
            }
            db.jdbc.execute("ALTER TABLE chat_input DROP CONSTRAINT stop_delivery");
            try (var sessions = open(db)) {
                var q = sessions.inputs();
                await(()->q.get(thread,"first").state().equals("delivered"));
                var receipt = q.accept(thread,body("first","first"));
                assertEquals("first",receipt.commandId());
                assertEquals("input-first-0",receipt.messageId());
                assertEquals(1,new io.agentscope.core.session.SessionInbox(sessions.log(thread)).snapshot().commands().size());
                assertEquals(1,seen.size());
            }
        }
    }

    @Test void originalReceiptSurvivesCommandWindow() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(Boolean.getBoolean("p1.history"));
        // 长窗口只更换 SDK 的原子存储，保留原生 Journal、投影和同一业务库。重启用例另用磁盘。
        try (var db = database(); var sessions = new ChatSessions(root,model,
                new io.agentscope.core.session.InMemorySessionLogStore(),"1",db.display,db.readModels,
                db.agentSessions,List.of(ChatTestDatabase.noteTool(root)))) {
            sessions.enableInputs(db.jdbc.getDataSource());
            var q = sessions.inputs();
            q.close();
            for (int i=0;i<66;i++) {
                String id = "m"+i;
                q.accept(thread,body(id,id));
                q.advance(thread);
                await(()->sessions.log(thread).head().owner()==null && sessions.task(thread,id)!=null &&
                        Set.of("suspended","completed").contains(sessions.task(thread,id).status()));
                if (i==0) {
                    sessions.answer(thread,sessions.session(thread).pending().keySet().iterator().next(),"reject","test");
                    // 本用例手动关闭了调度器，审批决定仍需通过同一仲裁入口交付。
                    sessions.scanApprovals();
                    await(()->seen.size()==2 && sessions.log(thread).head().owner()==null);
                }
                q.advance(thread);
                assertEquals("delivered",q.get(thread,id).state());
            }
            sessions.projection().sync(thread);
            var commands = sessions.projection().status(thread).commands();
            assertEquals(64,commands.size());
            assertFalse(commands.stream().anyMatch(c->"m0".equals(c.commandId())));
            assertEquals(1,q.accept(thread,body("m0","m0")).seq());
            assertEquals(67,seen.size());
        }
    }
}
