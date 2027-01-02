package com.beyondzy.demo.session;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.beyondzy.demo.mcp.*;
import com.beyondzy.demo.contract.UserContext;
import com.beyondzy.demo.support.ChatTestDatabase;
import com.beyondzy.demo.enums.mcp.McpApprovalPolicy;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;

import com.beyondzy.demo.web.chat.req.CardResponseRequest;
import static com.beyondzy.demo.readmodel.ReadModelStore.json;
import static com.beyondzy.demo.session.InputQueueTest.*;
import static com.beyondzy.demo.tools.UserChoiceTools.*;

class BusinessCardTest {
    @Test void activitySummaryUsesOnlyRecognizedFields() {
        var fields=List.of(new OpenUiCardHandler.Field("theme","活动主题","Input",List.of(),Map.of(),false,null),
                new OpenUiCardHandler.Field("attendeeCount","人数","number",List.of(),Map.of(),false,null),
                new OpenUiCardHandler.Field("note","备注","Input",List.of(),Map.of(),false,null),
                new OpenUiCardHandler.Field("topic","内部说明","Input",List.of(),Map.of(),false,null));
        var node=new OpenUiCardHandler.Node("form",0,"digest",fields,
                List.of(new OpenUiCardHandler.Action("send","提交","汇总活动",false)),"form");
        var schema=new BusinessCardHandler.Schema("",List.of(),new OpenUiCardHandler.Ui("pc","r1","",node));
        var handler=new OpenUiCardHandler();
        var text=handler.continuation(schema,new BusinessCardHandler.Answer("send","提交",null,
                Map.of("theme","春游","attendeeCount",8,"note","只在原卡","topic","不展示")));
        assertTrue(text.contains("活动主题：春游") && text.contains("人数：8"));
        assertTrue(text.contains("不可推断"));
        assertFalse(text.contains("只在原卡") || text.contains("不展示"));
        var privateText=handler.continuation(schema,new BusinessCardHandler.Answer("send","提交",null,
                Map.of("theme","密码123","attendeeCount","12345678901")));
        assertFalse(privateText.contains("123"));
    }

    @TempDir Path root;
    final String thread="p4-"+UUID.randomUUID();
    final List<String> seen=new CopyOnWriteArrayList<>();
    final reactor.core.publisher.Sinks.One<Void> gate=reactor.core.publisher.Sinks.one();
    final Model model=new HitlIntegrationTest.ScriptModel() {
        @Override public Flux<ChatResponse> stream(List<Msg> msgs,List<ToolSchema> tools,GenerateOptions opts) {
            var title=ChatTestDatabase.titleInput(msgs,tools);
            String text=msgs.stream().filter(m->m.getRole()==MsgRole.USER).reduce((a,b)->b).orElseThrow().getTextContent();
            if (title==null) seen.add(text);
            var blocks=new ArrayList<ContentBlock>();
            if (title==null && text.startsWith("原业务问题：") && tools.stream().anyMatch(tool->"room_reserve".equals(tool.getName()))
                    && msgs.stream().flatMap(m->m.getContentBlocks(ToolUseBlock.class).stream()).noneMatch(c->"reserve".equals(c.getId()))) {
                var params=Map.<String,Object>of("roomId",1,"startTime","2040-01-02 09:30:00","durationMinutes",30);
                blocks.add(ToolUseBlock.builder().id("reserve").name("room_reserve").input(params).content(json(params)).build());
            } else if (title==null && text.equals("等待审批") && msgs.stream().flatMap(m->m.getContentBlocks(ToolUseBlock.class).stream()).noneMatch(c->"hold".equals(c.getId()))) {
                var params=Map.<String,Object>of("path","hold.txt","content","no");
                blocks.add(ToolUseBlock.builder().id("hold").name("write_note").input(params).content(json(params)).build());
            } else if (title==null && (text.equals("会议室") || text.equals("竞争") || text.equals("混批") && msgs.stream().noneMatch(m->m.hasContentBlocks(ToolResultBlock.class)))) {
                assertTrue(tools.stream().anyMatch(tool->CARD.equals(tool.getName())));
                assertFalse(tools.stream().anyMatch(tool->NAME.equals(tool.getName())));
                var args=Map.<String,Object>of("question","明天14点3人选择会议室","options",List.of(Map.of("id","a","label","蒲公英"),Map.of("id","other","label","其他")));
                blocks.add(ToolUseBlock.builder().name(CARD).id("pick").input(args).content(json(args)).build());
                if (text.equals("混批")) {
                    var params=Map.<String,Object>of("path","bad.txt","content","no");
                    blocks.add(ToolUseBlock.builder().name("write_note").id("bad").input(params).content(json(params)).build());
                }
            } else blocks.add(TextBlock.builder().text(title!=null?title:text.equals("表单验证")?com.beyondzy.demo.readmodel.ReadModelTestServer.CARD_SAMPLE:"完成").build());
            var reply=Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString()).content(blocks)
                    .finishReason(blocks.getFirst() instanceof ToolUseBlock?"tool_calls":"stop").build());
            return title==null && text.equals("竞争") ? gate.asMono().thenMany(reply) : reply;
        }
    };

    ChatSessions open(ChatTestDatabase db) {
        var sessions=db.sessionsWithDirectory(root,model);
        sessions.enableInputs(db.jdbc.getDataSource());
        return sessions;
    }

    @Test void openUiNodesAndPrivateDetails() throws Exception {
        try (var db=new ChatTestDatabase(); var sessions=open(db)) {
            sessions.inputs().accept(thread,new com.beyondzy.demo.web.chat.req.SubmitTurnRequest("ui","表单验证",null,"chat-ui-v1","web-pc"));
            await(()->db.jdbc.queryForObject("SELECT COUNT(*) FROM chat_business_card",Integer.class)==4);
            var id=db.jdbc.queryForObject("SELECT DISTINCT message_id FROM chat_business_card",String.class);
            var service=sessions.cards();
            var cards=service.window(thread,List.of(id)).items();
            var left=cards.stream().filter(c->c.schema().ui().node().node().equals("form0")).findFirst().orElseThrow();
            var buy=cards.stream().filter(c->c.schema().ui().node().kind().equals("action")).findFirst().orElseThrow();
            var version=buy.sourceVersion();
            for (var v:List.<Map<String,Object>>of(Map.of("quantity",6,"total",61),Map.of("quantity",4,"total",40)))
                assertThrows(IllegalArgumentException.class,()->service.respond(thread,buy.cardId(),new CardResponseRequest("bad",version,version+".send0",v)));
            String marker="P5_PRIVATE_"+"a".repeat(1800);
            var values=Map.<String,Object>of("period","季度","note",marker);
            var v=left.sourceVersion();
            var bad=assertThrows(IllegalArgumentException.class,()->service.respond(thread,left.cardId(),new CardResponseRequest("bad",v,version+".send0",values)));
            assertFalse(bad.toString().contains(marker));
            var a=new CardResponseRequest("a",v,v+".send0",values);
            var b=new CardResponseRequest("b",v,v+".send1",values);
            try (var pool=Executors.newFixedThreadPool(2)) {
                var winners=pool.invokeAll(List.<Callable<Boolean>>of(()->submitUi(service,left,a),()->submitUi(service,left,b)));
                assertNotEquals(winners.getFirst().get(),winners.getLast().get());
            }
            var detail=service.detail(thread,left.cardId());
            assertEquals(values,detail.answer().values());
            assertEquals(detail.answer(),service.respond(thread,left.cardId(),"a".equals(detail.requestId())?a:b).answer());
            assertFalse(json(service.window(thread,List.of(id))).contains(marker));
            await(()->seen.stream().anyMatch(m->m.contains("季度")) && sessions.log(thread).head().owner()==null);
            service.respond(thread,buy.cardId(),new CardResponseRequest("buy",version,version+".send0",Map.of("quantity",6,"total",60)));
            await(()->seen.stream().anyMatch(m->m.contains("预算合计：60")) && sessions.log(thread).head().owner()==null);
            var log=sessions.log(thread);
            assertFalse(seen.toString().contains(marker));
            assertFalse(log.inbox().readAfter(0,999).toString().contains(marker));
            assertFalse(log.readAfter(0,999).stream().anyMatch(e->e.payloadJson().contains(marker)));
            sessions.projection().sync(thread);
            assertFalse(json(sessions.projection().store().page(thread,20,null)).contains(marker));
            assertFalse(sessions.shareSnapshot(thread).toString().contains(marker));
            assertFalse(sessions.inputs().get(thread,"buy").canWithdraw());
        }
    }

    private boolean submitUi(BusinessCardService service,BusinessCardService.Card card,CardResponseRequest request) {
        try { service.respond(thread,card.cardId(),request); return true; }
        catch (IllegalStateException conflict) { assertEquals("CARD_ALREADY_SUBMITTED",conflict.getMessage()); return false; }
    }

    @Test void mixedBatch() throws Exception {
        try (var db=new ChatTestDatabase(); var sessions=open(db)) {
            sessions.inputs().accept(thread,body("mix","混批"));
            await(()->seen.size()>=2 && sessions.log(thread).head().owner()==null);
            assertTrue(sessions.session(thread).pending().isEmpty());
            assertFalse(java.nio.file.Files.exists(root.resolve("bad.txt")));
            var ids=new HashSet<String>();
            for (var event:sessions.log(thread).scan(0,sessions.log(thread).head().seq()))
                if ("tool/result".equals(event.type()))
                    for (var r:com.beyondzy.demo.support.Payloads.message(event.data().get("message")).getContentBlocks(ToolResultBlock.class)) {
                        assertEquals(ToolResultState.ERROR,r.getState());
                        ids.add(r.getId());
                    }
            assertEquals(Set.of("pick","bad"),ids);
        }
    }

    @Test void steerDuringCardClosing() throws Exception {
        try (var db=new ChatTestDatabase();var sessions=open(db)) {
            var q=sessions.inputs();
            q.accept(thread,body("first","竞争"));
            await(()->seen.contains("竞争"));
            q.accept(thread,body("next","日报"));
            await(()->"delivered".equals(q.get(thread,"next").state()));
            gate.tryEmitEmpty();
            await(()->seen.contains("日报") && sessions.log(thread).head().owner()==null);
            sessions.scanApprovals();
            assertEquals(1,Collections.frequency(seen,"日报"));
            assertEquals(0,db.jdbc.queryForObject("SELECT COUNT(*) FROM chat_business_card",Integer.class));
        } finally { gate.tryEmitEmpty(); }
    }

    @Test void sourceTamperAndRegistrationRecovery() throws Exception {
        try(var db=new ChatTestDatabase();var sessions=db.sessionsWithDirectory(root,model)) {
            sessions.enableInputs(db.jdbc.getDataSource(),java.time.Clock.systemUTC(),false);
            sessions.inputs().accept(thread,body("first","会议室"));
            await(()->seen.contains("会议室") && sessions.log(thread).head().owner()==null);
            sessions.projection().sync(thread);
            assertEquals(0,db.jdbc.queryForObject("SELECT COUNT(*) FROM chat_business_card",Integer.class));
            sessions.scanApprovals();
            var card=db.jdbc.queryForObject("SELECT card_id FROM chat_business_card",String.class);
            var original=sessions.cards().detail(thread,card);
            db.jdbc.update("UPDATE chat_business_card SET context_ref=context_ref+1");
            assertThrows(IllegalStateException.class,()->sessions.cards().respond(thread,card,
                    new CardResponseRequest("forged",original.sourceVersion(),"choose",Map.of("option_id","a"))));
            assertNull(sessions.cards().detail(thread,card).requestId());
        }
    }

    @Test void busyAnswerIsNotWithdrawable() throws Exception {
        try(var db=new ChatTestDatabase();var sessions=open(db)) {
            var q=sessions.inputs();
            q.accept(thread,body("first","会议室"));
            await(()->db.jdbc.queryForObject("SELECT COUNT(*) FROM chat_business_card",Integer.class)==1);
            var id=db.jdbc.queryForObject("SELECT card_id FROM chat_business_card",String.class);
            var original=sessions.cards().detail(thread,id);
            q.accept(thread,body("next","等待审批"));
            await(()->!sessions.session(thread).pending().isEmpty() && sessions.log(thread).head().owner()==null);
            var receipt=sessions.cards().respond(thread,id,new CardResponseRequest("decline",original.sourceVersion(),"choose",Map.of("option_id","__decline")));
            assertEquals("queued",receipt.state());
            assertFalse(q.get(thread,"decline").canWithdraw());
            assertThrows(IllegalStateException.class,()->q.withdraw(thread,"decline"));
            sessions.answer(thread,sessions.session(thread).pending().keySet().iterator().next(),"reject","test");
            await(()->seen.stream().anyMatch(text->text.contains("不采用这些方案")) && sessions.log(thread).head().owner()==null);
            assertNotEquals(q.get(thread,"next").turnId(),q.get(thread,"decline").turnId());
            assertFalse(java.nio.file.Files.exists(root.resolve("hold.txt")));
        }
    }

    @Test void choiceContinuesWithIndependentApproval() throws Exception {
        var server=mock(McpServer.class);
        when(server.id()).thenReturn("mantianxing");
        when(server.operationPolicy()).thenReturn(com.beyondzy.demo.mcp.mantianxing.RoomAvailability.INSTANCE);
        when(server.toolsForMount()).thenReturn(List.of(new McpToolDefinition("room.reserve","预约",Map.of("type","object"),true)));
        when(server.approvalPolicy("room.reserve")).thenReturn(McpApprovalPolicy.ASK);
        when(server.supportsOperation(eq("room.reserve"),eq("1"),anyMap())).thenReturn(true);
        when(server.approvalDisplay(anyString())).thenReturn(com.beyondzy.demo.contract.ApprovalPresentation.Settings.defaults());
        when(server.describeTool(any())).thenReturn("预约");
        try(var db=new ChatTestDatabase();var sessions=db.sessionsWithDirectory(root,model,List.of(server))) {
            sessions.enableInputs(db.jdbc.getDataSource());
            sessions.enableOperations(java.time.Clock.systemUTC(),Set.of(thread),Set.of("mantianxing/room.reserve"));
            sessions.inputs().accept(thread,body("first","会议室"));
            await(()->db.jdbc.queryForObject("SELECT COUNT(*) FROM chat_business_card",Integer.class)==1);
            var id=db.jdbc.queryForObject("SELECT card_id FROM chat_business_card",String.class);
            var original=sessions.cards().detail(thread,id);
            sessions.cards().respond(thread,id,new CardResponseRequest("select",original.sourceVersion(),"choose",Map.of("option_id","a")));
            await(()->!sessions.session(thread).pending().isEmpty() || sessions.operations().page(thread,0,10).total()>0);
            assertTrue(sessions.session(thread).pending().isEmpty(),"选房后不应回到旧审批");
            assertEquals("select",db.jdbc.queryForObject("SELECT origin_request_id FROM chat_approval_operation",String.class));
            verify(server,never()).callTool(eq("room.reserve"),anyMap(),anyString());
        }
    }

    @Test void approvalResumeRechecksRoomWithCurrentIdentity() throws Exception {
        var server=mock(McpServer.class);
        when(server.id()).thenReturn("mantianxing");
        when(server.operationPolicy()).thenReturn(com.beyondzy.demo.mcp.mantianxing.RoomAvailability.INSTANCE);
        when(server.toolsForMount()).thenReturn(List.of(new McpToolDefinition("room.reserve","预约",Map.of("type","object"),true)));
        when(server.approvalPolicy("room.search")).thenReturn(McpApprovalPolicy.AUTO);
        when(server.approvalPolicy("room.reserve")).thenReturn(McpApprovalPolicy.ASK);
        when(server.approvalDisplay(anyString())).thenReturn(com.beyondzy.demo.contract.ApprovalPresentation.Settings.defaults());
        when(server.describeTool(any())).thenReturn("预约");
        when(server.callTool(eq("room.search"),anyMap(),eq("1"))).thenReturn(McpCallResult.success(Map.of("rooms",List.of())));
        try(var db=new ChatTestDatabase();var sessions=db.sessionsWithDirectory(root,model,List.of(server))) {
            sessions.enableInputs(db.jdbc.getDataSource());
            sessions.inputs().accept(thread,body("first","会议室"));
            await(()->db.jdbc.queryForObject("SELECT COUNT(*) FROM chat_business_card",Integer.class)==1);
            var id=db.jdbc.queryForObject("SELECT card_id FROM chat_business_card",String.class);
            var original=sessions.cards().detail(thread,id);
            sessions.cards().respond(thread,id,new CardResponseRequest("select",original.sourceVersion(),"choose",Map.of("option_id","a")));
            await(()->!sessions.session(thread).pending().isEmpty() && sessions.log(thread).head().owner()==null);
            sessions.answer(thread,sessions.session(thread).pending().keySet().iterator().next(),"approve",null);
            await(()->seen.size()>=3 && sessions.log(thread).head().owner()==null);
            verify(server).callTool(eq("room.search"),anyMap(),eq("1"));
            verify(server,never()).callTool(eq("room.reserve"),anyMap(),anyString());
            assertEquals("select",sessions.cards().detail(thread,id).requestId());
        }
    }

    @Test void unavailableRoomOrPermissionNeverWrites() {
        var server=mock(McpServer.class);
        when(server.id()).thenReturn("mantianxing");
        when(server.operationPolicy()).thenReturn(com.beyondzy.demo.mcp.mantianxing.RoomAvailability.INSTANCE);
        when(server.approvalPolicy("room.search")).thenReturn(McpApprovalPolicy.AUTO);
        when(server.approvalPolicy("room.reserve")).thenReturn(McpApprovalPolicy.ASK);
        var tool=new McpBoundTool(server,"room_reserve",new McpToolDefinition("room.reserve","预约",Map.of("type","object"),true));
        var ctx=io.agentscope.core.agent.RuntimeContext.builder().userId("1").sessionId(thread).build();
        var type=com.beyondzy.demo.config.chat.BusinessChoiceMiddleware.Response.class;
        ctx.put(type,new com.beyondzy.demo.config.chat.BusinessChoiceMiddleware.Response(false));
        var args=Map.<String,Object>of("roomId",1,"startTime","2040-01-02 09:30:00","durationMinutes",30);
        var call=ToolUseBlock.builder().id("reserve").name("room_reserve").input(args).state(ToolCallState.ALLOWED).build();
        var param=io.agentscope.core.tool.ToolCallParam.builder().runtimeContext(ctx).toolUseBlock(call).input(args).build();
        when(server.callTool(eq("room.search"),anyMap(),eq("1")))
                .thenReturn(McpCallResult.success(Map.of("rooms",List.of(Map.of("chamberId",2)))))
                .thenReturn(McpCallResult.failure("FORBIDDEN","无权访问",null));
        for (int i=0;i<2;i++) assertEquals(ToolResultState.ERROR,tool.callAsync(param).block().getState());
        verify(server,times(2)).callTool(eq("room.search"),eq(Map.of("startTime","2040-01-02 09:30:00","endTime","2040-01-02 10:00:00","attendeeCount",1)),eq("1"));
        verify(server,never()).callTool(eq("room.reserve"),anyMap(),anyString());
    }

    @Test void originalCardAndRace() throws Exception {
        try (var db=new ChatTestDatabase(Boolean.getBoolean("p1.mysql") ?
                "jdbc:mysql://127.0.0.1:13389/openui_acceptance?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai":null)) {
            String card;
            try(var sessions=open(db)) {
                sessions.inputs().accept(thread,body("first","会议室"));
                await(()->db.jdbc.queryForObject("SELECT COUNT(*) FROM chat_business_card WHERE session_pk=(SELECT id FROM agent_session WHERE session_id=?)",Integer.class,thread)==1);
                card=db.jdbc.queryForObject("SELECT card_id FROM chat_business_card WHERE session_pk=(SELECT id FROM agent_session WHERE session_id=?)",String.class,thread);
                assertTrue(sessions.session(thread).pending().isEmpty());
                sessions.inputs().accept(thread,body("daily","日报"));
                await(()->seen.contains("日报") && sessions.log(thread).head().owner()==null);
            }
            try (var sessions=db.sessionsWithDirectory(root,model)) {
                sessions.enableInputs(db.jdbc.getDataSource(),java.time.Clock.offset(java.time.Clock.systemUTC(),java.time.Duration.ofMinutes(5)),true);
                var service=sessions.cards();
                // 重启后时间已越过审批期限，业务卡仍可提交。普通文本不能成为受理记录。
                sessions.inputs().accept(thread,body("pasted",json(Map.of("card_id",card,"option_id","a"))));
                await(()->seen.stream().anyMatch(text->text.contains("card_id")) && sessions.log(thread).head().owner()==null);
                var original=service.detail(thread,card);
                assertNull(original.requestId());
                assertEquals(List.of(original),service.window(thread,List.of(original.messageId())).items());
                var version=original.sourceVersion();
                var a=new CardResponseRequest("answerA",version,"choose",Map.of("option_id","a"));
                var b=new CardResponseRequest("answerB",version,"choose",Map.of("option_id","other","other_text","露台"));
                assertThrows(RuntimeException.class,()->UserContext.run("2",()->service.detail(thread,card)));
                assertThrows(RuntimeException.class,()->service.respond("other",card,a));
                assertThrows(IllegalStateException.class,()->service.respond(thread,card,new CardResponseRequest("x","fake","choose",a.values())));
                for (var value:List.of(Map.<String,Object>of("option_id","bad"),Map.<String,Object>of("option_id","other"),
                        Map.<String,Object>of("option_id","a","other_text","改写"),Map.<String,Object>of("option_id","other","other_text","密码123")))
                    assertThrows(IllegalArgumentException.class,()->service.respond(thread,card,new CardResponseRequest("bad",version,"choose",value)));
                var futures=List.of(a,b).stream().map(r->CompletableFuture.supplyAsync(()->{
                    try { return service.respond(thread,card,r); }
                    catch (IllegalStateException ex) { assertEquals("CARD_ALREADY_SUBMITTED",ex.getMessage()); return null; }
                })).toList();
                assertEquals(1,futures.stream().map(CompletableFuture::join).filter(Objects::nonNull).count());
                var winner=service.detail(thread,card);
                var request=winner.requestId().equals(a.request_id())?a:b;
                assertEquals(winner.answer(),service.respond(thread,card,request).answer());
                assertThrows(IllegalStateException.class,()->sessions.inputs().withdraw(thread,winner.requestId()));
                await(()->seen.stream().anyMatch(text->text.contains("明天14点3人") && text.contains(request==a?"蒲公英":"露台")));
                assertEquals(1,db.jdbc.queryForObject("SELECT COUNT(*) FROM chat_input WHERE card_id=?",Integer.class,card));
                await(()->sessions.log(thread).head().owner()==null);
                sessions.projection().sync(thread);
                var page=json(sessions.projection().store().page(thread,50,null));
                assertFalse(page.contains("露台"));
                assertFalse(page.contains("原业务问题："));
                assertFalse(json(sessions.snapshot(thread).messages()).contains("原业务问题："));
                assertTrue(page.contains("已提交业务答复"));
            }
        }
    }
}
