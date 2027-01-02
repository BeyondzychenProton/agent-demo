package com.beyondzy.demo.session;

import static com.beyondzy.demo.session.InputQueueTest.*;
import static com.beyondzy.demo.readmodel.ReadModelStore.json;
import static org.junit.jupiter.api.Assertions.*;
import com.beyondzy.demo.support.ChatTestDatabase;
import com.beyondzy.demo.mcp.*;
import com.beyondzy.demo.enums.mcp.McpApprovalPolicy;
import com.beyondzy.demo.web.chat.req.ApprovalAnswerRequest;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import java.nio.file.Path;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;

class OperationContinuationTest {
    @TempDir Path root;
    private final String thread="follow-"+UUID.randomUUID();

    @Test void laterInputDoesNotHideEarlierTargetAndWithdrawalReleasesOnlyItself() throws Exception {
        var script=new BusinessCardTest();
        try (var db=new ChatTestDatabase(); var sessions=db.sessionsWithDirectory(root,script.model)) {
            sessions.enableInputs(db.jdbc.getDataSource());
            sessions.enableOperations(Clock.systemUTC(),Set.of(thread),Set.of("test-notes/write_note"));
            var ops=sessions.operations();
            var q=sessions.inputs();
            q.accept(thread,body("origin","等待审批"));
            await(()->ops.page(thread,0,10).items().stream().anyMatch(ApprovalOperations.Card::canDecide));
            q.accept(thread,body("first","竞争"));
            await(()->script.seen.contains("竞争"));
            try {
                q.accept(thread,body("second","另一个问题"));
                var scope=q.scope(thread,false);
                assertEquals(1,OperationReview.pending(q,scope,"first").size());
                q.withdraw(thread,"second");
                assertTrue(OperationReview.pending(q,scope,"second").isEmpty());
                assertTrue(ops.page(thread,0,10).items().getFirst().reviewRequired());
                q.tx.executeWithoutResult(tx->ops.releaseReview(q.scope(thread,true),"first",
                        ops.page(thread,0,10).items().getFirst().operationId()));
                assertFalse(ops.page(thread,0,10).items().getFirst().reviewRequired());
                q.accept(thread,body("third","临时请求"));
                assertTrue(ops.page(thread,0,10).items().getFirst().reviewRequired());
                q.withdraw(thread,"third");
                assertFalse(ops.page(thread,0,10).items().getFirst().reviewRequired());
            } finally { script.gate.tryEmitEmpty(); }
            await(()->sessions.log(thread).head().owner()==null);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"success","occupied","lost","wrong-id","ask","deny","busy","expires","revoked","omit","check-omit","check-edit","independent"})
    void reservationFeedback(String mode) throws Exception {
        String goal="预约成功后通知参会人，无论是否成功都把议程写到 agenda.txt";
        var sent=new AtomicInteger();
        boolean separate=Set.of("ask","deny","busy","expires","revoked","check-omit","check-edit").contains(mode);
        boolean notify=Set.of("success","ask","check-edit").contains(mode);
        var clock=org.mockito.Mockito.mock(Clock.class);
        var now=new AtomicLong(System.currentTimeMillis());
        org.mockito.Mockito.when(clock.millis()).thenAnswer(i->now.get());
        var searches=new AtomicInteger();
        var bookings=new AtomicInteger();
        var room=new McpServer() {
            public String id() { return "isolated"; }
            public McpOperationPolicy operationPolicy() {
                return new com.beyondzy.demo.mcp.mantianxing.RoomAvailability(){
                    @Override public Dependency dependency(String name) {
                        return "notify".equals(name)?new Dependency("room.reserve","meetingId","meetingId"):null;
                    }
                };
            }
            public boolean supportsOperation(String name,String user,Map<String,Object> args) {
                return !(mode.equals("revoked") && searches.get()>0 && name.equals("room.reserve"));
            }
            public McpApprovalPolicy approvalPolicy(String name) { return !separate && name.equals("room.search")?McpApprovalPolicy.AUTO:McpApprovalPolicy.ASK; }
            public List<McpToolDefinition> listTools() {
                return List.of(new McpToolDefinition("room.search","查房",Map.of("type","object","properties",Map.of("attendeeCount",Map.of("type","integer"))),false),
                        new McpToolDefinition("room.reserve","预约",Map.of("type","object"),true),
                        new McpToolDefinition("notify","通知",Map.of("type","object"),true));
            }
            public McpCallResult callTool(String name,Map<String,Object> args,String user) {
                if (name.equals("room.reserve")) bookings.incrementAndGet();
                if (name.equals("room.search")) {
                    assertEquals(Map.of("startTime","2040-01-02 09:30:00","endTime","2040-01-02 10:00:00","attendeeCount",1),args);
                    searches.incrementAndGet();
                }
                if (name.equals("room.search")) return McpCallResult.success(Map.of("status","SUCCESS","rooms",
                        mode.equals("independent") || mode.equals("occupied") || mode.equals("busy")?List.of():List.of(Map.of("chamberId",1))));
                if (name.equals("room.reserve")) return mode.equals("lost")?McpCallResult.failure("TIMEOUT","",null)
                        :McpCallResult.success(Map.of("status","CREATED","meetingId",17));
                assertEquals(17,args.get("meetingId"));
                sent.incrementAndGet();
                return McpCallResult.success(Map.of());
            }
        };
        var revokedInFeedback=new AtomicBoolean();
        var notificationAvailable=new AtomicBoolean();
        var omitted=new AtomicBoolean();
        var started=new AtomicBoolean();
        var reviewed=new AtomicBoolean();
        var resumed=new AtomicBoolean();
        var tried=new AtomicBoolean();
        var completed=new AtomicBoolean();
        var model=new HitlIntegrationTest.ScriptModel() {
            @Override public Flux<ChatResponse> stream(List<Msg> msgs,List<ToolSchema> tools,GenerateOptions opts) {
                boolean title=ChatTestDatabase.titleInput(msgs,tools)!=null;
                String text=msgs.stream().filter(m->m.getRole()==MsgRole.USER).reduce((a,b)->b).orElseThrow().getTextContent();
                String name=null;
                Map<String,Object> args=Map.of();
                if (!title && text.equals(goal) && started.compareAndSet(false,true)) {
                    name="room_reserve";
                    args=Map.of("roomId",1,"startTime","2040-01-02 09:30:00","durationMinutes",30);
                } else if (!title && text.equals("复查改成两人") && !omitted.getAndSet(true)) {
                    name=OperationReview.NAME;
                    args=Map.of("operationId","P2","version",2,"action","replace","changes",Map.of("attendeeCount",2));
                } else if (!title && text.equals("会议照订，不用通知了") && !omitted.getAndSet(true)) {
                    name=OperationReview.NAME;
                    args=Map.of("operationId",mode.equals("check-omit")?"P2":"P1","version",mode.equals("check-omit")?2:3,"action","cancel","scope","followup","followupTool","notify");
                } else if (!title && text.equals("写日报") && reviewed.compareAndSet(false,true)) {
                    name=OperationReview.NAME;
                    args=Map.of("operationId","P1","version",mode.equals("omit")?4:3,"action","keep");
                } else if (!title && text.contains("平台操作事件") && tried.compareAndSet(false,true)) {
                    resumed.set(msgs.stream().anyMatch(msg->msg.getTextContent().contains("原任务") && msg.getTextContent().contains(goal)));
                    // 即使模型在冲突、丢回执时仍强行请求通知，也必须被服务端阻止。
                    revokedInFeedback.set(msgs.stream().anyMatch(m->m.getTextContent().contains("withdrawn") && m.getTextContent().contains("不用通知了")));
                    notificationAvailable.set(tools.stream().anyMatch(t->t.getName().equals("notify")));
                    name=mode.equals("independent")?"write_note":"notify";
                    args=mode.equals("independent")?Map.of("path","agenda.txt","content","议程"):Map.of("meetingId",mode.equals("wrong-id")?18:17);
                }
                if (!title && text.contains("平台操作事件") && name==null &&
                        msgs.stream().anyMatch(msg->msg.getTextContent().contains("原任务") && msg.getTextContent().contains(goal)))
                    completed.set(true);
                ContentBlock block=name==null?TextBlock.builder().text("议程").build():
                        ToolUseBlock.builder().name(name).id(UUID.randomUUID().toString()).input(args).content(json(args)).build();
                return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString()).content(List.of(block))
                        .finishReason(name==null?"stop":"tool_calls").build());
            }
        };
        try (var db=new ChatTestDatabase();var sessions=db.sessionsWithDirectory(root,model,List.of(room))) {
            sessions.enableInputs(db.jdbc.getDataSource());
            sessions.enableOperations(clock,Set.of(thread),Set.of("isolated/room.search","isolated/room.reserve","isolated/notify","test-notes/write_note"));
            var ops=sessions.operations();
            sessions.inputs().accept(thread,body("book",goal));
            await(()->ops.page(thread,0,10).items().stream().anyMatch(ApprovalOperations.Card::canDecide));
            if(mode.equals("omit")) {
                sessions.inputs().accept(thread,body("omit","会议照订，不用通知了"));
                await(()->omitted.get() && sessions.log(thread).head().owner()==null);
            }
            sessions.inputs().accept(thread,body("daily","写日报"));
            await(()->reviewed.get() && sessions.log(thread).head().owner()==null);
            var card=ops.page(thread,0,10).items().getFirst();
            assertFalse(card.reviewRequired());
            assertEquals("pending",card.decision());
            assertEquals(200,ops.answer(thread,card.operationId(),new ApprovalAnswerRequest("approved",null,null,"book-ok",card.version(),false)).status());
            if (separate) {
                await(()->ops.page(thread,0,10).items().size()==2 || tried.get());
                var check=ops.page(thread,0,10).items().getLast();
                assertEquals("预约前复查会议室",check.presentation().operationName());
                assertEquals(0,searches.get());
                assertEquals(0,bookings.get());
                if (mode.equals("check-edit")) {
                    sessions.inputs().accept(thread,body("edit","复查改成两人"));
                    await(()->omitted.get() && sessions.log(thread).head().owner()==null);
                    var original=check;
                    check=ops.page(thread,0,10).items().getLast();
                    assertEquals(original.operationId(),check.operationId());
                    assertEquals("pending",check.decision());
                    assertTrue(check.reviewRequired());
                    assertEquals(0,searches.get());
                }
                if (mode.equals("check-omit")) {
                    sessions.inputs().accept(thread,body("omit","会议照订，不用通知了"));
                    await(()->omitted.get() && sessions.log(thread).head().owner()==null);
                    check=ops.page(thread,0,10).items().getLast();
                    assertFalse(check.reviewRequired());
                    assertTrue(check.canDecide());
                    assertEquals(0,searches.get());
                    assertEquals(0,bookings.get());
                }
                if (mode.equals("expires")) now.set(check.deadlineAt());
                var answer=new ApprovalAnswerRequest(mode.equals("deny")?"rejected":"approved",null,null,"check",check.version(),mode.equals("check-edit"));
                assertEquals(mode.equals("expires")?409:200,ops.answer(thread,check.operationId(),answer).status());
                assertEquals(mode.equals("expires")?409:200,ops.answer(thread,check.operationId(),answer).status());
            }
            await(()->(tried.get() || db.jdbc.queryForObject("SELECT COUNT(*) FROM chat_input WHERE kind='operation_result' AND state='failed'",Integer.class)>0)
                    && sessions.log(thread).head().owner()==null);
            assertTrue(resumed.get());
            assertEquals(mode.endsWith("omit"),revokedInFeedback.get());
            assertEquals(notify || mode.equals("wrong-id"),notificationAvailable.get());
            if (separate) {
                assertEquals(1,db.jdbc.queryForObject("SELECT COUNT(*) FROM chat_input WHERE kind='operation_result'",Integer.class));
                if (mode.equals("deny") || mode.equals("expires"))
                    assertTrue(db.jdbc.queryForObject("SELECT result_ref FROM chat_approval_operation WHERE operation_id=?",
                            String.class,card.operationId()).contains(mode.equals("deny")?"rejected":"expired"));
            }
            assertEquals(0,sent.get());
            assertEquals(switch(mode) {case "lost"->"unknown"; case "independent","occupied","busy","deny","expires","revoked"->"failed"; default->"succeeded";},
                    ops.page(thread,0,10).items().getFirst().executionState());
            assertEquals(Set.of("deny","expires").contains(mode)?0:1,searches.get());
            assertEquals(Set.of("independent","busy","occupied","deny","expires","revoked").contains(mode)?0:1,bookings.get());
            if (notify || mode.equals("independent")) {
                await(()->ops.page(thread,0,10).items().stream().anyMatch(ApprovalOperations.Card::canDecide));
                var notice=ops.page(thread,0,10).items().getLast();
                assertEquals(200,ops.answer(thread,notice.operationId(),new ApprovalAnswerRequest("approved",null,null,"send-ok",notice.version(),false)).status());
                await(()->completed.get() && sessions.log(thread).head().owner()==null);
                assertEquals(notify?1:0,sent.get());
                if (!notify) assertEquals("议程",java.nio.file.Files.readString(root.resolve("agenda.txt")));
                assertEquals("succeeded",ops.page(thread,0,10).items().getLast().executionState());
                assertEquals(separate?3:2,ops.page(thread,0,10).items().size());
            } else assertEquals(separate?2:1,ops.page(thread,0,10).items().size());
        }
    }
}
