package com.beyondzy.demo.session;

import static org.junit.jupiter.api.Assertions.*;
import static com.beyondzy.demo.session.InputQueueTest.*;
import com.beyondzy.demo.support.ChatTestDatabase;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import reactor.core.publisher.Flux;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ApprovalOperationsTest {
    @TempDir Path root;
    private ChatTestDatabase database() {
        return new ChatTestDatabase(Boolean.getBoolean("p1.mysql")
                ?"jdbc:mysql://127.0.0.1:13389/openui_acceptance?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai":null);
    }
    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named="operations.live", matches="true")
    void liveConversation() throws Exception {
        var model=com.beyondzy.demo.readmodel.ReadModelTestServer.operationModel();
        String thread="isolated-"+java.util.UUID.randomUUID();
        try (var db=database();var sessions=db.sessionsWithDirectory(root,model)) {
            sessions.enableInputs(db.jdbc.getDataSource());
            sessions.enableOperations(Clock.systemUTC(),Set.of(thread),Set.of("test-notes/write_note"));
            var ops=sessions.operations();
            sessions.inputs().accept(thread,body("origin","请只调用一次 write_note 将青禾写入 hold.txt，等我在审批卡确认。"));
            waitLive(()->ops.page(thread,0,10).items().stream().anyMatch(c->c.executionState().equals("waiting")));
            var card=ops.page(thread,0,10).items().getFirst();
            for (var sample:java.util.List.of(new String[]{"17加25","42"}, new String[]{"9加6","15"})) {
                long before=sessions.log(thread).head().seq();
                sessions.inputs().accept(thread,body("r"+sample[1],"不调用工具，不修改待审批笔记。只回复"+sample[0]+"的数字结果。"));
                waitLive(()->{
                    var log=sessions.log(thread);
                    if (log.head().owner()!=null || log.head().seq()<=before) return false;
                    for (var e:log.scan(before,log.head().seq())) if ("turn/output".equals(e.type())
                            && com.beyondzy.demo.support.Payloads.message(e.data().get("message")).getTextContent().contains(sample[1])) return true;
                    return false;
                });
                var page=ops.page(thread,0,10);
                assertEquals(1,page.total());
                assertEquals(card.operationId(),page.items().getFirst().operationId());
                assertTrue(page.serverNow()<card.deadlineAt());
                System.out.println("LIVE answer="+sample[1]+" elapsed="+(page.serverNow()-card.createdAt()));
            }
            assertFalse(Files.exists(root.resolve("hold.txt")));
            sessions.inputs().accept(thread,body("change","明确修改待审批笔记：请用 review_pending_operation 的 replace 将笔记正文改成蓝天。不要写入。"));
            waitLive(()->ops.page(thread,0,10).items().stream().anyMatch(c->card.operationId().equals(c.replacesId()) && c.canDecide()));
            var changed=ops.page(thread,0,10).items().getLast();
            assertEquals("superseded",ops.page(thread,0,10).items().getFirst().decision());
            assertTrue(changed.presentation().fields().stream().anyMatch(v->v.displayValue().equals("蓝天")));
            long beforeCancel=sessions.log(thread).head().seq();
            sessions.inputs().accept(thread,body("cancel","请取消刚才那份待审批的蓝天笔记，明确撤销这份待办。"));
            waitLive(()->{
                var log=sessions.log(thread);
                var turn=sessions.inputs().get(thread,"cancel").turnId();
                if (turn==null || log.head().owner()!=null) return false;
                for (var e:log.scan(beforeCancel,log.head().seq()))
                    if (turn.equals(e.turnId()) && "turn/output".equals(e.type())) return true;
                return false;
            });
            var last=ops.page(thread,0,10).items().getLast();
            assertEquals(changed.operationId(),last.operationId());
            assertEquals("cancelled",last.decision(),"撤销轮已结束，目标卡没有取消");
            assertEquals(0,db.jdbc.queryForObject("SELECT COUNT(*) FROM chat_business_card WHERE session_pk=? AND origin_turn_id=?",
                    Integer.class,sessions.inputs().scope(thread,false).pk(),sessions.inputs().get(thread,"cancel").turnId()),
                    "明确撤销不应再生成业务选择卡");
            assertFalse(Files.exists(root.resolve("hold.txt")));
        }
    }
    private static void waitLive(java.util.function.BooleanSupplier done) throws Exception {
        for (int i=0;i<450;i++) { if (done.getAsBoolean()) return; Thread.sleep(200); }
        fail("真实模型未在时限内完成");
    }

    @Test void rejectsForgedAndMixedCallsWithoutAnyWrites() throws Exception {
        var returned=new java.util.concurrent.ConcurrentHashMap<String,ToolResultState>();
        var model=new HitlIntegrationTest.ScriptModel(){
            @Override public Flux<ChatResponse> stream(List<Msg> msgs,List<ToolSchema> tools,GenerateOptions opts) {
                var blocks=new ArrayList<ContentBlock>();
                boolean title=ChatTestDatabase.titleInput(msgs,tools)!=null;
                if (!title) for (var msg:msgs) for (var result:msg.getContentBlocks(ToolResultBlock.class))
                    returned.put(result.getId(),result.getState());
                if (title || !returned.isEmpty()) blocks.add(TextBlock.builder().text("本次没有执行").build());
                else {
                    assertFalse(tools.stream().anyMatch(tool->OperationMiddleware.NAME.equals(tool.getName())));
                    var args=Map.<String,Object>of("path","forged.txt","content","不可写入");
                    for (var name:List.of("write_note",OperationMiddleware.NAME))
                        blocks.add(ToolUseBlock.builder().name(name).id(name).input(args)
                                .content(com.beyondzy.demo.readmodel.ReadModelStore.json(args)).build());
                }
                return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString()).content(blocks)
                        .finishReason(blocks.getFirst() instanceof ToolUseBlock?"tool_calls":"stop").build());
            }
        };
        String thread="mixed-"+UUID.randomUUID();
        try (var db=database();var sessions=db.sessionsWithDirectory(root,model)) {
            sessions.enableInputs(db.jdbc.getDataSource());
            sessions.enableOperations(Clock.systemUTC(),Set.of(thread),Set.of("test-notes/write_note"));
            sessions.inputs().accept(thread,body("mixed","混批验证"));
            await(()->returned.size()==2 && sessions.log(thread).head().owner()==null);
            assertEquals(Set.of("write_note",OperationMiddleware.NAME),returned.keySet());
            assertTrue(returned.values().stream().allMatch(state->state==ToolResultState.ERROR));
            assertTrue(sessions.operations().page(thread,0,10).items().isEmpty());
            assertFalse(Files.exists(root.resolve("forged.txt")));
        }
    }

    @Test void deadlineWinsAndNoDuplicateFeedback() throws Exception {
        var script=new BusinessCardTest();
        String thread=script.thread;
        var clock=org.mockito.Mockito.mock(Clock.class);
        org.mockito.Mockito.when(clock.millis()).thenReturn(1000L);
        try (var db=database(); var sessions=db.sessionsWithDirectory(root,script.model)) {
            sessions.enableInputs(db.jdbc.getDataSource());
            sessions.enableOperations(clock,Set.of(thread),Set.of("test-notes/write_note"));
            var ops=sessions.operations();
            sessions.inputs().accept(thread,body("origin","等待审批"));
            await(()->ops.page(thread,0,10).items().stream().anyMatch(c->c.canDecide()));
            var card=ops.page(thread,0,10).items().getFirst();
            org.mockito.Mockito.when(clock.millis()).thenReturn(card.deadlineAt());
            var vote=new com.beyondzy.demo.web.chat.req.ApprovalAnswerRequest("approved",null,null,"late",card.version(),false);
            assertEquals(409,ops.answer(thread,card.operationId(),vote).status());
            ops.tick();
            assertEquals("expired",ops.page(thread,0,10).items().getFirst().decision());
            await(()->script.seen.stream().anyMatch(x->x.contains("expired")) && sessions.log(thread).head().owner()==null);
            assertFalse(Files.exists(root.resolve("hold.txt")));
            assertEquals(1,script.seen.stream().filter(x->x.contains("expired")).count());
        }
    }

    @Test void scopedTextAttachment() throws Exception {
        var script=new BusinessCardTest();
        String thread=script.thread;
        try (var db=database();var sessions=db.sessionsWithDirectory(root,script.model)) {
            sessions.enableInputs(db.jdbc.getDataSource());
            sessions.enableOperations(Clock.systemUTC(),Set.of(thread),Set.of("test-notes/write_note"));
            var ops=sessions.operations();
            ops.enableAttachments();
            sessions.inputs().accept(thread,body("origin","等待审批"));
            await(()->ops.page(thread,0,10).items().stream().anyMatch(c->c.executionState().equals("waiting")));
            String code=java.util.UUID.randomUUID().toString();
            var file=ops.attachments().upload(thread,new ChatAttachments.Upload("测试.txt",java.util.Base64.getEncoder().encodeToString(code.getBytes())));
            var request=new com.beyondzy.demo.web.chat.req.SubmitTurnRequest("file","读取编号",null,null,null,null,null,java.util.List.of(file.id()));
            sessions.inputs().accept(thread,request);
            sessions.inputs().accept(thread,request);
            await(()->script.seen.stream().anyMatch(x->x.contains(code)) && sessions.log(thread).head().owner()==null);
            assertThrows(IllegalArgumentException.class,()->sessions.inputs().accept(thread,
                    new com.beyondzy.demo.web.chat.req.SubmitTurnRequest("other","重用",null,null,null,null,null,request.attachmentIds())));
            assertEquals(1,ops.page(thread,0,10).total());
        }
    }

    @Test void releasesTurn() throws Exception {
        var script=new BusinessCardTest();
        String thread=script.thread;
        try (var db=database();var sessions=db.sessionsWithDirectory(root,script.model)) {
            sessions.enableInputs(db.jdbc.getDataSource());
            sessions.enableOperations(Clock.systemUTC(),Set.of(thread),Set.of("test-notes/write_note"));
            var ops=sessions.operations();
            sessions.inputs().accept(thread,body("origin","等待审批"));
            await(()->ops.page(thread,0,10).items().stream().anyMatch(c->c.executionState().equals("waiting")));
            var card=ops.page(thread,0,10).items().getFirst();
            assertEquals(300000,card.deadlineAt()-card.createdAt());
            assertTrue(card.canDecide());
            assertThrows(com.beyondzy.demo.exception.session.SessionNotFoundException.class,
                    ()->com.beyondzy.demo.contract.UserContext.run("2",()->ops.page(thread,0,10)));
            for (String text:Set.of("日报","精简")) {
                sessions.inputs().accept(thread,body(text.equals("日报")?"a":"b",text));
                await(()->script.seen.contains(text) && sessions.log(thread).head().owner()==null);
            }
            assertEquals(1,ops.page(thread,0,10).total());
            var stale=new com.beyondzy.demo.web.chat.req.ApprovalAnswerRequest("approved",null,null,"click",card.version(),false);
            assertEquals(409,ops.answer(thread,card.operationId(),stale).status());
            var updated=ops.page(thread,0,10).items().getFirst();
            var unverified=new com.beyondzy.demo.web.chat.req.ApprovalAnswerRequest("approved",null,null,"verify",updated.version(),false);
            assertEquals(202,ops.answer(thread,card.operationId(),unverified).status());
            assertEquals(202,ops.answer(thread,card.operationId(),unverified).status());
            assertFalse(Files.exists(root.resolve("hold.txt")));
            var approve=new com.beyondzy.demo.web.chat.req.ApprovalAnswerRequest("approved",null,null,"click",updated.version(),true);
            assertEquals(200,ops.answer(thread,card.operationId(),approve).status());
            assertEquals(200,ops.answer(thread,card.operationId(),approve).status());
            await(()->script.seen.stream().anyMatch(x->x.contains("平台操作事件")));
            assertEquals("succeeded",ops.page(thread,0,10).items().getFirst().executionState());
            assertEquals("no",Files.readString(root.resolve("hold.txt")));
            assertEquals(1,db.jdbc.queryForObject("SELECT COUNT(*) FROM chat_input WHERE kind='operation_result' AND session_pk=?",Integer.class,sessions.inputs().scope(thread,false).pk()));
            await(()->sessions.log(thread).head().owner()==null);
        }
    }
}
