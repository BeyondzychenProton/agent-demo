package com.beyondzy.demo.session;

import static org.junit.jupiter.api.Assertions.*;
import com.beyondzy.demo.contract.*;
import com.beyondzy.demo.mcp.*;
import com.beyondzy.demo.support.ChatTestDatabase;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import io.agentscope.core.util.JsonUtils;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;

class ApprovalPresentationTest {
    @TempDir Path workspace;
    private static final Map<String,String> MAIL = Map.of("serviceKey","mail", "sourceToolKey","mail.send", "registeredName","mail_send");
    private static ApprovalDisplayConfig config(String title) {
        return new ApprovalDisplayConfig(1,title,"发送后收件人将收到邮件", List.of(new ApprovalDisplayConfig.Field("/to","收件人",true)));
    }
    private static ToolUseBlock call(String name,Map<String,Object> args) { return ToolUseBlock.builder().id("call").name(name).input(args).build(); }

    @Test void genericConfigCoversNewFieldsFalseZeroAndNestedValuesWithoutChangingArguments() {
        var args = new LinkedHashMap<String,Object>();
        args.put("to","fictional@example.test");args.put("count",0);args.put("notify",false);args.put("empty","");args.put("nested",Map.of("a",List.of(1,2)));
        var call=call("mail_send",args);
        var p=ApprovalPresentations.create(call,"t",List.of(),MAIL,Map.of(),new ApprovalPresentation.Settings(3,config("发送邮件")),false);
        assertEquals("发送邮件",p.operationName());assertEquals("收件人",p.fields().getFirst().label());
        assertEquals(Set.of("/to","/count","/notify","/nested"),p.fields().stream().map(ApprovalPresentation.Field::key).collect(java.util.stream.Collectors.toSet()));
        assertTrue(p.fields().stream().anyMatch(f->f.displayValue().equals("false")));
        assertTrue(p.fields().stream().anyMatch(f->f.displayValue().equals("0")));
        assertEquals(args,call.getInput());assertFalse(p.approvalBlocked());
        assertFalse(p.operationName().contains("取消"));assertNull(ApprovalPresentations.outcome(p,Map.of("status","CREATED")));
        var sameName=ApprovalPresentations.create(call("room_reserve",Map.of("to","fictional@example.test")),"t",List.of(),
                Map.of("serviceKey","other","sourceToolKey","room_reserve"),Map.of(),ApprovalPresentation.Settings.defaults(),false);
        assertNull(ApprovalPresentations.outcome(sameName,Map.of("status","CREATED")));
        assertEquals("to",sameName.fields().getFirst().label());
    }

    @Test void meetingIdentifiersHiddenAndParticipantNamesResolvedWithoutChangingArguments() {
        var args = Map.<String,Object>of("requestId", "internal-request", "meetingTheme", "项目例会", "meetingNote", "需投影",
                "roomId", 12, "startTime", "2026-12-23 15:00:00", "durationMinutes", 60,
                "attendeePhones", List.of("13900000000"));
        var c = call("room_reserve",args);
        var p = ApprovalPresentations.create(c,"t",List.of(),
                Map.of("serviceKey","mantianxing","sourceToolKey","room.reserve"),Map.of(),
                ApprovalPresentation.Settings.defaults(),false,Map.of("13900000000","测试用户"));
        assertTrue(p.fields().stream().noneMatch(f -> f.coveredArgumentPaths().contains("/requestId")));
        assertTrue(p.fields().stream().anyMatch(f -> f.label().equals("参会人") && f.displayValue().equals("测试用户（1 人）")));
        assertEquals(1,p.fields().stream().filter(f->f.displayValue().equals("需投影")
                && f.label().equals("备注") && f.coveredArgumentPaths().contains("/meetingNote")).count());
        assertEquals(args,c.getInput());
        var cancel = ApprovalPresentations.read(call("meeting_cancel",Map.of("meetingId",408)),"t",List.of());
        assertTrue(cancel.fields().stream().noneMatch(f -> f.coveredArgumentPaths().contains("/meetingId") || f.label().equals("预约编号")));
        assertTrue(cancel.approvalBlocked());
    }

    @Test void schemaTitlesAndInvalidConfigPathsFallBackWithoutDroppingRealArguments() {
        var c=new ApprovalDisplayConfig(1,"","",List.of(new ApprovalDisplayConfig.Field("/old","旧字段",true)));
        var p=ApprovalPresentations.create(call("mail_send",Map.of("new", "真实值")),"t",List.of(),MAIL,
                Map.of("properties",Map.of("new",Map.of("title","新字段"))),new ApprovalPresentation.Settings(1,c),false);
        assertEquals(1,p.fields().size());assertEquals("新字段",p.fields().getFirst().label());assertEquals("真实值",p.fields().getFirst().displayValue());
        assertThrows(IllegalArgumentException.class,()->ApprovalDisplayConfig.parse(Map.of("schemaVersion",1,"fields",List.of(Map.of("path","/x/y","label","x","hideWhenEmpty",true)))));
    }

    @Test void legacyCancellationBlocksMissingFactsAndCorruptedSnapshotNeverFallsBackToApprovable() {
        var c=call("meeting_cancel",Map.of("meetingId",999));
        var legacy=ApprovalPresentations.read(c,"t",List.of());
        assertEquals("legacy-reconstructed",legacy.origin());assertNull(legacy.generatedAt());assertTrue(legacy.approvalBlocked());
        var corrupt=ToolUseBlock.builder().id("call").name("other").input(Map.of("x",1))
                .metadata(Map.of(ApprovalPresentation.METADATA_KEY,Map.of("schemaVersion",999))).build();
        var blocked=ApprovalPresentations.read(corrupt,"t",List.of());
        assertTrue(blocked.approvalBlocked());assertEquals("snapshot",blocked.origin());
        var absent=ToolUseBlock.builder().id("call").name("other").input(Map.of("x",1))
                .metadata(Map.of(ApprovalPresentation.METADATA_VERSION_KEY,1)).build();
        assertTrue(ApprovalPresentations.read(absent,"t",List.of()).approvalBlocked());
    }

    static class Script implements Model {
        final String tool; final Map<String,Object> args;
        Script(String tool,Map<String,Object> args){this.tool=tool;this.args=args;}
        public String getModelName(){return "approval-display-script";}
        public Flux<ChatResponse> stream(List<Msg> messages,List<ToolSchema> tools,GenerateOptions options){
            boolean used=messages.stream().anyMatch(m->m.hasContentBlocks(ToolUseBlock.class));
            ContentBlock block=used?TextBlock.builder().text("已处理本次决定").build():ToolUseBlock.builder().id("call").name(tool).input(args)
                    .content(JsonUtils.getJsonCodec().toJson(args)).metadata(Map.of(ApprovalPresentation.METADATA_KEY,Map.of("operationName","模型伪造摘要"))).build();
            return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString()).content(List.of(block)).finishReason(used?"stop":"tool_calls").build());
        }
    }
    static void await(BooleanSupplier ready)throws Exception{long end=System.nanoTime()+java.time.Duration.ofSeconds(25).toNanos();while(System.nanoTime()<end){if(ready.getAsBoolean())return;Thread.sleep(40);}fail("等待会话超时");}
    static ThreadView.ToolCardViewModel card(ChatSessions sessions){return sessions.view("test").view().stream().filter(ThreadView.ToolCardViewModel.class::isInstance).map(ThreadView.ToolCardViewModel.class::cast).filter(c->c.hitl()!=null).findFirst().orElseThrow();}

    @Test void actualMiddlewarePersistsTrustedSnapshotAcrossConfigChangeRestartAndApprovalWithoutLeakingMetadata()throws Exception{
        var settings=new AtomicReference<>(new ApprovalPresentation.Settings(1,config("原发送摘要")));
        var executed=new AtomicInteger();var captured=new AtomicReference<Map<String,Object>>();
        McpServer server=new McpServer(){
            public String id(){return "mail";}
            public List<McpToolDefinition> listTools(){return List.of(new McpToolDefinition("mail.send","发送测试邮件",Map.of("type","object"),true));}
            public ApprovalPresentation.Settings approvalDisplay(String name){return settings.get();}
            public McpCallResult callTool(String name,Map<String,Object> args,String user){executed.incrementAndGet();captured.set(args);return McpCallResult.success(Map.of("status","INVALID_ARGUMENT"));}
        };
        var args=Map.<String,Object>of("to","fictional@example.test","subject","受控测试");
        var model=new Script("mail_send",args);
        try(var db=new ChatTestDatabase()){
            ApprovalPresentation original;
            try(var sessions=db.sessionsWithDirectory(workspace,model,List.of(server))){
                sessions.enableInputs(db.jdbc.getDataSource());
                sessions.submit("test","one","测试审批");await(()->!sessions.snapshot("test").pending().isEmpty()&&sessions.snapshot("test").activeRun()==null);
                original=card(sessions).hitl().presentation();assertEquals("原发送摘要",original.operationName());assertEquals("snapshot",original.origin());assertEquals(0,executed.get());
                var requested=new ArrayList<io.agentscope.core.session.SessionEvent>();sessions.log("test").scan(0,sessions.log("test").head().seq()).forEach(e->{if(e.type().equals("interaction/requested"))requested.add(e);});
                assertTrue(requested.getFirst().payloadJson().contains("app.approvalDisplay"));assertFalse(requested.getFirst().payloadJson().contains("模型伪造摘要"));
                sessions.inputs().accept("test",InputQueueTest.body("remind","请改收件人"));
                sessions.inputs().withdraw("test","remind");
                sessions.scanApprovals();
                assertTrue(card(sessions).hitl().reminder());
                settings.set(new ApprovalPresentation.Settings(2,config("新发送摘要")));
                assertEquals(original,card(sessions).hitl().presentation());
                sessions.projection().store().invalidate("test");sessions.projection().sync("test");
                var projected=sessions.projection().store().page("test",50,null).items().stream().filter(i->"tool-card".equals(i.item().get("kind"))).findFirst().orElseThrow();
                assertTrue(projected.item().toString().contains("原发送摘要"));assertFalse(projected.item().toString().contains("新发送摘要"));
                assertThrows(IllegalArgumentException.class,()->sessions.answerAction("test","call","approve","","modify"));
            }
            try(var reopened=db.sessionsWithDirectory(workspace,model,List.of(server))){
                reopened.enableInputs(db.jdbc.getDataSource());
                assertTrue(card(reopened).hitl().reminder());
                assertEquals(original,card(reopened).hitl().presentation());
                reopened.answerAction("test","call","approve","","approve");
                reopened.answerAction("test","call","approve","","approve");
                await(()->reopened.snapshot("test").activeRun()==null&&executed.get()==1);
                assertEquals(args,captured.get());assertEquals(original,card(reopened).hitl().presentation());
                assertNull(card(reopened).hitl().outcomeLabel());
            }
        }
    }

    @Test void missingCancellationDetailsRejectCraftedApproveAndSupplementDoesNotExecute()throws Exception{
        var sends=new AtomicInteger();
        McpServer server=new McpServer(){
            public String id(){return "mantianxing";}
            public List<McpToolDefinition> listTools(){return List.of(new McpToolDefinition("meeting_cancel","取消测试预约",Map.of("type","object"),true));}
            public McpCallResult callTool(String n,Map<String,Object>a,String u){sends.incrementAndGet();return McpCallResult.success(Map.of());}
        };
        try(var db=new ChatTestDatabase();var sessions=db.sessionsWithDirectory(workspace,new Script("meeting_cancel",Map.of("meetingId",999)),List.of(server))){
            sessions.submit("test","one","测试资料不足");await(()->!sessions.snapshot("test").pending().isEmpty()&&sessions.snapshot("test").activeRun()==null);
            assertTrue(card(sessions).hitl().presentation().approvalBlocked());
            assertThrows(IllegalStateException.class,()->sessions.answer("test","call","approve",""));
            assertThrows(IllegalArgumentException.class,()->sessions.answerAction("test","call","approve","请改到明天","modify"));
            assertThrows(IllegalArgumentException.class,()->sessions.answerAction("test","call","reject","x".repeat(1501),"modify"));
            sessions.answerAction("test","call","reject","请改到明天","modify");
            sessions.answerAction("test","call","reject","请改到明天","modify");
            // 先等原请求解决且续跑结束，避免在双日志仍在追加时反复构建整张审批卡。
            await(() -> {
                var snapshot = sessions.snapshot("test");
                return snapshot.pending().isEmpty() && snapshot.activeRun() == null;
            });
            var decision = card(sessions).hitl();
            assertEquals("rejected", decision.interactionStatus());
            assertEquals(0, sends.get());
            assertTrue(decision.reason().contains("本轮查询"));
            assertTrue(decision.reason().contains("用户修改要求：请改到明天"));
            assertThrows(IllegalStateException.class,()->sessions.answerAction("test","call","reject","另一个要求","modify"));
            assertThrows(IllegalStateException.class,()->sessions.answerAction("test","call","reject","","abandon"));
        }
    }

    @Test void snapshotPreparationFailureCannotPublishApprovableRequestOrExecuteTool()throws Exception{
        var sends=new AtomicInteger();
        McpServer server=new McpServer(){
            public String id(){return "mail";}
            public List<McpToolDefinition> listTools(){return List.of(new McpToolDefinition("mail.send","测试",Map.of("type","object"),true));}
            public ApprovalPresentation.Settings approvalDisplay(String n){throw new IllegalStateException("模拟配置存储故障");}
            public McpCallResult callTool(String n,Map<String,Object>a,String u){sends.incrementAndGet();return McpCallResult.success(Map.of());}
        };
        try(var db=new ChatTestDatabase();var sessions=db.sessionsWithDirectory(workspace,new Script("mail_send",Map.of("to","fictional@example.test")),List.of(server))){
            sessions.submit("test","one","测试准备失败");
            await(()->sessions.log("test").head().seq()>0&&sessions.snapshot("test").activeRun()==null&&sessions.pendingTask("test")==null);
            assertEquals(0,sends.get());assertTrue(sessions.snapshot("test").pending().isEmpty());
            var requested=new AtomicInteger();sessions.log("test").scan(0,sessions.log("test").head().seq()).forEach(e->{if(e.type().equals("interaction/requested"))requested.incrementAndGet();});
            assertEquals(0,requested.get());
        }
    }
}
