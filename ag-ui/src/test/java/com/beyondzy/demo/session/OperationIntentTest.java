package com.beyondzy.demo.session;

import static com.beyondzy.demo.session.InputQueueTest.*;
import static com.beyondzy.demo.readmodel.ReadModelStore.json;
import static org.junit.jupiter.api.Assertions.*;
import com.beyondzy.demo.support.ChatTestDatabase;
import com.beyondzy.demo.mcp.*;
import com.beyondzy.demo.web.chat.req.ApprovalAnswerRequest;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import java.nio.file.Path;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import reactor.core.publisher.*;

class OperationIntentTest {
    @TempDir Path root;
    final String thread="intent-"+UUID.randomUUID();
    final Map<String,ToolUseBlock> script=new ConcurrentHashMap<>();
    final Map<String,ToolUseBlock> followup=new ConcurrentHashMap<>();
    final Set<String> seen=ConcurrentHashMap.newKeySet();
    final Sinks.One<Void> gate=Sinks.one();
    final CountDownLatch gap=new CountDownLatch(1),resume=new CountDownLatch(1);
    volatile boolean pauseRegistration;
    static final String CANCEL_NOTE="请取消刚才那份待审批的蓝天笔记，明确撤销这份待办。";
    volatile List<Msg> cancelInput;
    volatile String feedbackPath;
    volatile boolean noteVisible;
    final AtomicInteger sent=new AtomicInteger();
    final List<String> people=java.util.stream.IntStream.rangeClosed(1,20).mapToObj(i->"候选人"+i).toList();
    final McpServer invites=new McpServer() {
        public String id(){return "test-invites";}
        public McpOperationPolicy operationPolicy(){return new McpOperationPolicy(){ public Set<String> objectFields(String name){return Set.of("recipients");} };}
        // Schema 和提供方校验发生在旧卡失效前，准备后继展示时才真正进入两次提交的间隙。
        public com.beyondzy.demo.contract.ApprovalPresentation.Settings approvalDisplay(String name) {
            if (pauseRegistration && "invite".equals(name)) {
                gap.countDown();
                try { if (!resume.await(30,TimeUnit.SECONDS)) throw new IllegalStateException("等待后续输入超时"); }
                catch (InterruptedException e) { Thread.currentThread().interrupt();throw new IllegalStateException(e); }
            }
            return McpServer.super.approvalDisplay(name);
        }
        public List<McpToolDefinition> listTools(){return List.of(new McpToolDefinition("invite","邀请",Map.of("type","object","properties",Map.of("recipients",Map.of("type","array"),"content",Map.of("type","string"))),true));}
        public McpCallResult callTool(String name,Map<String,Object> args,String user){
            sent.incrementAndGet();
            return McpCallResult.success(Map.of());
        }
    };
    final HitlIntegrationTest.ScriptModel model=new HitlIntegrationTest.ScriptModel(){
        @Override public Flux<ChatResponse> stream(List<Msg> messages,List<ToolSchema> tools,GenerateOptions opts){
            var text=messages.stream().filter(m->m.getRole()==MsgRole.USER).reduce((a,b)->b).orElseThrow().getTextContent();
            var first=ChatTestDatabase.titleInput(messages,tools)==null && seen.add(text);
            var call=first?script.get(text):ChatTestDatabase.titleInput(messages,tools)==null?followup.remove(text):null;
            if (first && text.equals(CANCEL_NOTE)) cancelInput=List.copyOf(messages);
            if (first && text.contains("平台操作事件") && feedbackPath!=null) {
                assertTrue(messages.stream().noneMatch(m->m.getTextContent().contains("stoppedObjects")));
                noteVisible=tools.stream().anyMatch(tool->tool.getName().equals("write_note"));
                var args=Map.<String,Object>of("path",feedbackPath,"content","新议程");
                feedbackPath=null;
                call=ToolUseBlock.builder().name("write_note").id("agenda").input(args).content(json(args)).build();
            }
            ContentBlock block=call==null?TextBlock.builder().text("完成").build():call;
            var response=ChatResponse.builder().id(UUID.randomUUID().toString()).content(List.of(block))
                    .finishReason(block instanceof ToolUseBlock?"tool_calls":"stop").build();
            return first && text.equals("只给前五人发")?gate.asMono().thenReturn(response).flux():Flux.just(response);
        }
    };
    void submit(ChatSessions s,String key,String text,String tool,Map<String,Object> args){
        script.put(text,ToolUseBlock.builder().name(tool).id("tool-"+key).input(args).content(json(args)).build());
        s.inputs().accept(thread,body(key,text));
    }
    void done(ChatSessions s,String text) throws Exception {
        await(()->seen.contains(text) && s.log(thread).head().owner()==null);
    }
    void note(ChatSessions s,String key,String text,String path) throws Exception {
        submit(s,key,text,"write_note",Map.of("path",path,"content","内容"+key));
        done(s,text);
    }
    void enable(ChatTestDatabase db,ChatSessions s){
        s.enableInputs(db.jdbc.getDataSource());
        s.enableOperations(Clock.systemUTC(),Set.of(thread),Set.of("test-notes/write_note","test-invites/invite"));
    }
    List<ApprovalOperations.Card> cards(ChatSessions s){return s.operations().page(thread,0,20).items();}

    @ParameterizedTest @ValueSource(strings={"取消邀请","只给前三人发","登记间隙取消"})
    void queuedChangeFollowsInvitationFamily(String next) throws Exception {
        try(var db=new ChatTestDatabase();var s=db.sessionsWithDirectory(root,model,List.of(invites))){
            enable(db,s);
            submit(s,"a","发邀请","invite",Map.of("recipients",people,"content","原文"));
            await(()->cards(s).stream().anyMatch(ApprovalOperations.Card::canDecide));
            var a=cards(s).getFirst();
            submit(s,"b","只给前五人发",OperationReview.NAME,Map.of("operationId","P1","version",3,"action","replace","changes",Map.of("recipients",people.subList(0,5))));
            await(()->seen.contains("只给前五人发"));
            if (next.equals("登记间隙取消")) {
                pauseRegistration=true;
                gate.tryEmitEmpty();
                assertTrue(gap.await(30,TimeUnit.SECONDS));
                assertEquals("superseded",cards(s).getFirst().decision());
                next="取消邀请";
            }
            boolean cancel=next.equals("取消邀请");
            submit(s,"c",next,OperationReview.NAME,cancel?Map.of("operationId","P2","version",2,"action","cancel"):
                    Map.of("operationId","P2","version",2,"action","replace","changes",Map.of("recipients",people.subList(0,3))));
            assertEquals(409,s.operations().answer(thread,a.operationId(),new ApprovalAnswerRequest("approved",null,null,"old",a.version(),false)).status());
            resume.countDown();
            gate.tryEmitEmpty();
            done(s,next);
            var list=cards(s);
            assertEquals("superseded",list.getFirst().decision());
            assertEquals(cancel?"cancelled":"superseded",list.get(1).decision());
            if(!cancel){
                assertEquals(list.get(1).operationId(),list.get(2).replacesId());
                String snapshot=db.jdbc.queryForObject("SELECT snapshot FROM chat_approval_operation WHERE request_seq=3",String.class);
                assertTrue(snapshot.contains("候选人3") && !snapshot.contains("候选人4"));
            }
            assertEquals(0,sent.get());
        } finally {resume.countDown();gate.tryEmitEmpty();}
    }

    @org.junit.jupiter.api.Test
    void cancellationSeesOnlyReplacementNextToRequest() throws Exception {
        try(var db=new ChatTestDatabase();var s=db.sessionsWithDirectory(root,model)){
            enable(db,s);
            note(s,"a","写 hold.txt","hold.txt");
            await(()->cards(s).getFirst().canDecide());
            submit(s,"b","改成蓝天",OperationReview.NAME,Map.of("operationId","P1","version",3,
                    "action","replace","changes",Map.of("content","蓝天")));
            await(()->cards(s).size()==2 && cards(s).getLast().canDecide());
            var replacement=cards(s).getLast();
            submit(s,"c",CANCEL_NOTE,OperationReview.NAME,Map.of("operationId","P2","version",replacement.version()+1,"action","cancel"));
            done(s,CANCEL_NOTE);
            assertEquals("superseded",cards(s).getFirst().decision());
            assertEquals("cancelled",cards(s).getLast().decision());
            assertFalse(java.nio.file.Files.exists(root.resolve("hold.txt")));
            assertEquals(CANCEL_NOTE,cancelInput.getLast().getTextContent());
            var snapshot=cancelInput.get(cancelInput.size()-2);
            assertEquals(MsgRole.USER,snapshot.getRole(),"待办快照应紧邻本轮用户请求，不能合并到历史开头的系统消息");
            var data=snapshot.getTextContent();
            assertTrue(data.contains("P2") && data.contains("蓝天") && !data.contains("P1"));
        }
    }

    @ParameterizedTest @ValueSource(strings={"取消 P2","取消 beta.txt","那个先别弄了","取消 P1","不要取消 P2","他说“取消 P2”"})
    void sameNameRequiresUserEvidence(String instruction) throws Exception {
        try(var db=new ChatTestDatabase();var s=db.sessionsWithDirectory(root,model)){
            enable(db,s);
            note(s,"a","写 alpha.txt","alpha.txt");
            await(()->cards(s).getFirst().canDecide());
            note(s,"b","写 beta.txt","beta.txt");
            await(()->cards(s).getLast().canDecide());
            submit(s,"c",instruction,OperationReview.NAME,Map.of("operationId","P2","version",3,"action","cancel"));
            done(s,instruction);
            assertEquals("pending",cards(s).getFirst().decision());
            assertEquals(Set.of("取消 P2","取消 beta.txt").contains(instruction)?"cancelled":"pending",cards(s).getLast().decision());
        }
    }

    @org.junit.jupiter.api.Test
    void standardDiscoveredToolReplacesOnlySchemaArgumentsAndRunsOnce() throws Exception {
        var calls=new CopyOnWriteArrayList<Map<String,Object>>();
        var server=new McpServer() {
            public String id(){return "standard";}
            public List<McpToolDefinition> listTools(){
                return List.of(new McpToolDefinition("draft","生成草稿",Map.of("type","object","properties",Map.of(
                        "owner",Map.of("type","string","readOnly",true),"quantity",Map.of("type","integer","minimum",1,"maximum",9),
                        "title",Map.of("type","string","minLength",1)),"required",List.of("owner","title","quantity"),
                        "additionalProperties",false),true));
            }
            public McpCallResult callTool(String name,Map<String,Object> args,String user){
                calls.add(Map.copyOf(args));
                return McpCallResult.success(Map.of("draftId",17,"status","SUCCESS"));
            }
        };
        try(var db=new ChatTestDatabase();var s=db.sessionsWithDirectory(root,model,List.of(server))){
            s.enableInputs(db.jdbc.getDataSource());
            s.enableOperations(Clock.systemUTC(),Set.of(thread),Set.of("standard/draft"));
            submit(s,"a","生成草稿","draft",Map.of("owner","demo","quantity",2,"title","初稿"));
            done(s,"生成草稿");
            assertEquals(1,cards(s).size());
            await(()->cards(s).getFirst().canDecide());
            var first=cards(s).getFirst();
            for (var change:List.of(Map.of("owner","other"),Map.of("quantity",10),Map.of("unlisted","value"))) {
                String key="x"+change.keySet().iterator().next();
                submit(s,key,key,OperationReview.NAME,Map.of("operationId","P1","version",cards(s).getFirst().version()+1,
                        "action","replace","changes",change));
                done(s,key);
                assertEquals("pending",cards(s).getFirst().decision());
            }
            submit(s,"b","改为三份终稿",OperationReview.NAME,Map.of("operationId","P1","version",cards(s).getFirst().version()+1,
                    "action","replace","changes",Map.of("quantity",3,"title","终稿")));
            done(s,"改为三份终稿");
            assertEquals("superseded",cards(s).getFirst().decision());
            assertEquals(409,s.operations().answer(thread,first.operationId(),new ApprovalAnswerRequest("approved",null,null,"old",first.version(),false)).status());
            await(()->cards(s).getLast().canDecide());
            var last=cards(s).getLast();
            var answer=new ApprovalAnswerRequest("approved",null,null,"new",last.version(),false);
            assertTrue(calls.isEmpty());
            for(int i=0;i<2;i++) assertEquals(200,s.operations().answer(thread,last.operationId(),answer).status());
            await(()->"succeeded".equals(cards(s).getLast().executionState()));
            assertEquals(List.of(Map.of("owner","demo","quantity",3,"title","终稿")),calls);
            var facts=s.operations().feedback(s.inputs().scope(thread,false).pk(),InputQueue.eventRequest(last.operationId(),1));
            assertEquals("生成草稿",facts.goal());
            assertTrue(facts.result().contains("draftId"));
        }
    }

    @org.junit.jupiter.api.Test
    void newRoomSearchNeedsCurrentEvidenceAndMatchingSlot() throws Exception {
        var room=new McpServer() {
            public String id(){return "isolated";}
            public McpOperationPolicy operationPolicy(){return com.beyondzy.demo.mcp.mantianxing.RoomAvailability.INSTANCE;}
            public boolean supportsOperation(String name,String user,Map<String,Object> args){return name.equals("room.search");}
            public List<McpToolDefinition> listTools(){return List.of(new McpToolDefinition("room.search","查房",Map.of("type","object"),false));}
            public McpCallResult callTool(String name,Map<String,Object> args,String user){throw new AssertionError("不应出站");}
        };
        try(var db=new ChatTestDatabase();var s=db.sessionsWithDirectory(root,model,List.of(room))){
            s.enableInputs(db.jdbc.getDataSource());
            s.enableOperations(Clock.systemUTC(),Set.of(thread),Set.of("isolated/room.search"));
            submit(s,"a","查一下早上的空闲会议室","room_search",Map.of("startTime","2040-01-04 09:00:00"));
            await(()->cards(s).stream().anyMatch(ApprovalOperations.Card::canDecide));
            var old=cards(s).getFirst();
            s.operations().answer(thread,old.operationId(),new ApprovalAnswerRequest("rejected",null,null,"no",old.version(),false));
            var next=Map.<String,Object>of("startTime","2040-01-05 14:00:00","endTime","2040-01-05 15:00:00","attendeeCount",3);
            var relation=Map.<String,Object>of("operationId","P1","version",old.version()+1,"action","new_request",
                    "evidence","明天下午两点","target",next.get("startTime"));
            for (var text:List.of("给我写日报","帮我看看明天下午两点有什么空闲会议室")) {
                String key=UUID.randomUUID().toString();
                followup.put(text,ToolUseBlock.builder().name("room_search").id("query-"+key).input(next).content(json(next)).build());
                submit(s,key,text,OperationReview.NAME,relation);
                done(s,text);
                assertTrue(followup.isEmpty());
                assertEquals(text.contains("日报")?1:2,cards(s).size());
            }
            assertEquals("pending",cards(s).getLast().decision());
        }
    }

    @org.junit.jupiter.api.Test
    void differentMeetingAfterRejectionUsesTheCurrentUserTarget() throws Exception {
        var room=new McpServer() {
            public String id(){return "isolated";}
            public McpOperationPolicy operationPolicy(){return com.beyondzy.demo.mcp.mantianxing.RoomAvailability.INSTANCE;}
            public boolean supportsOperation(String name,String user,Map<String,Object> args){return name.equals("room.reserve");}
            public List<McpToolDefinition> listTools(){return List.of(new McpToolDefinition("room.reserve","预约",Map.of("type","object"),true));}
            public McpCallResult callTool(String name,Map<String,Object> args,String user){throw new AssertionError("不应出站");}
        };
        try(var db=new ChatTestDatabase();var s=db.sessionsWithDirectory(root,model,List.of(room))){
            s.enableInputs(db.jdbc.getDataSource());
            s.enableOperations(Clock.systemUTC(),Set.of(thread),Set.of("isolated/room.reserve"));
            String origin="预订周三上午的设计会";
            submit(s,"a",origin,"room_reserve",Map.of("roomId",1,"meetingTheme","设计会","startTime","2040-01-04 09:00:00","durationMinutes",30));
            await(()->cards(s).stream().anyMatch(ApprovalOperations.Card::canDecide));
            var previous=cards(s).getFirst();
            s.operations().answer(thread,previous.operationId(),new ApprovalAnswerRequest("rejected",null,null,"decline",previous.version(),false));
            var proposal=Map.<String,Object>of("roomId",2,"meetingTheme","产品评审","startTime","2040-01-05 14:00:00","durationMinutes",60);
            submit(s,"b","帮我写日报","room_reserve",proposal);
            done(s,"帮我写日报");
            assertEquals(1,cards(s).size());
            String fresh="明天下午两点开产品评审，帮忙订一下第二会议室。";
            submit(s,"c",fresh,"room_reserve",proposal);
            done(s,fresh);
            assertEquals(2,cards(s).size());
            assertEquals("rejected",cards(s).getFirst().decision());
            assertEquals("pending",cards(s).getLast().decision());
            assertNull(cards(s).getLast().replacesId());
        }
    }

    @ParameterizedTest @ValueSource(strings={"beta.txt","alpha.txt","ALPHA.txt"})
    void independentFeedbackChecksObject(String path) throws Exception {
        try(var db=new ChatTestDatabase();var s=db.sessionsWithDirectory(root,model,List.of(invites))){
            enable(db,s);
            note(s,"a","请写入 alpha.txt","alpha.txt");
            await(()->cards(s).getFirst().canDecide());
            boolean unknown=path.equals("ALPHA.txt");
            db.jdbc.update("UPDATE chat_approval_operation SET decision=?,execution_state=?,decided_at=?,cutoff_seq=1 WHERE operation_id=?",
                    unknown?"approved":"rejected",unknown?"unknown":"skipped",System.currentTimeMillis(),cards(s).getFirst().operationId());
            submit(s,"b","发邀请，另将新议程写到 "+path,"invite",Map.of("recipients",people,"content","邀请"));
            await(()->cards(s).size()==2 && cards(s).getLast().canDecide());
            var invite=cards(s).getLast();
            feedbackPath=path;
            assertEquals(200,s.operations().answer(thread,invite.operationId(),new ApprovalAnswerRequest("rejected",null,null,"deny",invite.version(),false)).status());
            await(()->feedbackPath==null && s.log(thread).head().owner()==null);
            assertTrue(noteVisible);
            assertFalse(java.nio.file.Files.exists(root.resolve(path)));
            assertEquals(path.equals("beta.txt")?3:2,cards(s).size());
            if (path.equals("beta.txt")) {
                await(()->cards(s).getLast().canDecide());
                var note=cards(s).getLast();
                assertEquals(200,s.operations().answer(thread,note.operationId(),new ApprovalAnswerRequest("approved",null,null,"approve",note.version(),false)).status());
                await(()->cards(s).getLast().executionState().equals("succeeded"));
                assertEquals("新议程",java.nio.file.Files.readString(root.resolve(path)));
            }
            assertEquals(0,sent.get());
        }
    }

    @ParameterizedTest @ValueSource(strings={"rejected","expired","cancelled","unknown"})
    void noUnsolicitedReproposal(String state) throws Exception {
        // 这里验证跨轮重提和 H2 审批记录，避免反复回放磁盘日志耗尽队列等待时间。
        try(var db=new ChatTestDatabase();var s=new ChatSessions(root,model,
                new io.agentscope.core.session.InMemorySessionLogStore(),"1",db.display,db.readModels,
                db.agentSessions,List.of(ChatTestDatabase.noteTool(root)),null,null,List.of(),null,100,
                ChatTestDatabase.openUiPolicy())){
            enable(db,s);
            note(s,"a","请写入 alpha.txt","alpha.txt");
            await(()->cards(s).getFirst().canDecide());
            var card=cards(s).getFirst();
            // 单独构造已结束的持久化记录，验证后续轮次的登记边界。
            db.jdbc.update("UPDATE chat_approval_operation SET decision=?, execution_state=?, decided_at=?, cutoff_seq=1 WHERE operation_id=?",
                    state.equals("unknown")?"approved":state,state.equals("unknown")?"unknown":"skipped",System.currentTimeMillis(),card.operationId());
            note(s,"b","帮我写日报","alpha.txt");
            assertEquals(1,cards(s).size());
            if (state.equals("unknown")) {
                note(s,"case","请写入 ALPHA.txt","ALPHA.txt");
                assertEquals(1,cards(s).size());
            }
            if (state.equals("rejected")) {
                note(s,"quote","他之前说，向 alpha.txt 写入备注","alpha.txt");
                assertEquals(1,cards(s).size());
                note(s,"other","现在几点","other.txt");
                assertEquals(1,cards(s).size());
            }
            note(s,"c","请写入 beta.txt","beta.txt");
            assertEquals(2,cards(s).size());
            String retry="刚才的 P1 还是按原来的内容重新提交吧";
            var args=Map.<String,Object>of("path","alpha.txt","content","内容a");
            followup.put(retry,ToolUseBlock.builder().name("write_note").id("retry-note").input(args).content(json(args)).build());
            submit(s,"d",retry,OperationReview.NAME,Map.of("operationId","P1","version",card.version(),"action","retry","evidence","P1"));
            done(s,retry);
            assertTrue(followup.isEmpty());
            assertEquals(state.equals("unknown")?2:3,cards(s).size());
            assertTrue(cards(s).getLast().canDecide() || "verifying".equals(cards(s).getLast().executionState()));
            assertFalse(java.nio.file.Files.exists(root.resolve("alpha.txt")));
        }
    }
}
