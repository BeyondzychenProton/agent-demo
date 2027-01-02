package com.beyondzy.demo.service.mcp;

import static org.junit.jupiter.api.Assertions.*;

import com.beyondzy.demo.enums.mcp.McpApprovalPolicy;
import com.beyondzy.demo.exception.mcp.*;
import com.beyondzy.demo.mcp.*;
import com.beyondzy.demo.service.mcp.impl.McpApprovalPolicyServiceImpl;
import io.agentscope.core.permission.*;
import io.agentscope.core.tool.Toolkit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import com.beyondzy.demo.session.ChatSessions;
import com.beyondzy.demo.support.ChatTestDatabase;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import io.agentscope.core.session.*;
import io.agentscope.harness.agent.filesystem.local.LocalFilesystem;
import io.agentscope.harness.agent.session.WorkspaceSessionLogStore;
import reactor.core.publisher.Flux;

class McpApprovalPolicyTest {
    @TempDir Path workspace;

    @Test void migrationBackfillsExistingToolsButNewToolsDefaultToAsk() throws Exception {
        var ds=new org.h2.jdbcx.JdbcDataSource();
        ds.setURL("jdbc:h2:mem:migration_"+java.util.UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
        String ddl=new org.springframework.core.io.ClassPathResource("db/mysql/V14__mcp_management.sql")
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8)
                .replaceAll("CHARACTER SET utf8mb4 COLLATE utf8mb4_bin","")
                .replaceAll("ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci","");
        String insert="INSERT INTO ai_mcp_tool (service_id,tool_key,write_flag,definition_hash,first_discovered_at,last_seen_at,gmt_create,gmt_modified) VALUES ";
        ddl+=insert+"(1,'old.read',0,'hash',NOW(),NOW(),NOW(),NOW()),(1,'old.write',1,'hash',NOW(),NOW(),NOW(),NOW());";
        var h=new McpHarness(ds,ddl);
        assertEquals("AUTO",h.jdbc.queryForObject("SELECT approval_policy FROM ai_mcp_tool WHERE tool_key='old.read'",String.class));
        assertEquals("ASK",h.jdbc.queryForObject("SELECT approval_policy FROM ai_mcp_tool WHERE tool_key='old.write'",String.class));
        h.jdbc.update(insert+"(1,'new.read',0,'hash',NOW(),NOW(),NOW(),NOW())");
        assertEquals("ASK",h.jdbc.queryForObject("SELECT approval_policy FROM ai_mcp_tool WHERE tool_key='new.read'",String.class));
    }

    private static class Script implements Model {
        final AtomicInteger calls=new AtomicInteger();
        public String getModelName() { return "approval-policy-script"; }
        public Flux<ChatResponse> stream(List<Msg> messages,List<ToolSchema> tools,GenerateOptions options) {
            int index=calls.incrementAndGet();
            ContentBlock block=index%2==1 ? ToolUseBlock.builder().id("call-"+index).name("room_reserve")
                    .input(Map.of()).content("{}").build() : TextBlock.builder().text("处理结束").build();
            return Flux.just(ChatResponse.builder().id("response-"+index).content(List.of(block))
                    .finishReason(index%2==1?"tool_calls":"stop").build());
        }
    }

    private static void await(BooleanSupplier condition) throws Exception {
        long end=System.nanoTime()+Duration.ofSeconds(20).toNanos();
        while(System.nanoTime()<end) { if(condition.getAsBoolean()) return; Thread.sleep(40); }
        fail("等待审批状态超时");
    }

    private static void idle(ChatSessions sessions,String id) throws Exception {
        await(()->sessions.pendingTask(id)==null && sessions.snapshot(id).activeRun()==null);
    }

    private ManagedMcpServer managed(McpHarness h,AtomicInteger sends) {
        var raw=new McpHarness.Server() {
            @Override public McpCallResult callTool(String name,Map<String,Object> args,String user) {
                sends.incrementAndGet();return McpCallResult.success("done");
            }
        };
        raw.definitions=List.of(new McpToolDefinition("room.reserve","预订",Map.of("type","object"),true));
        h.register(raw);
        return new ManagedMcpServer(raw,h.service,h.registry,(p,t,u)->true,h.approvalPolicies);
    }

    private ChatSessions sessions(ChatTestDatabase db,Script model,McpServer server) {
        return new ChatSessions(workspace,model,new WorkspaceSessionLogStore(new LocalFilesystem(workspace)),
                "1",db.display,db.readModels,null,List.of(server));
    }

    @Test void actualHarnessKeepsPendingAfterPolicyChangeAndUsesNewPolicyOnSameSession() throws Exception {
        var h=McpHarness.open(); var sends=new AtomicInteger();var server=managed(h,sends);
        try(var db=new ChatTestDatabase();var sessions=sessions(db,new Script(),server)) {
            sessions.submit("policy","one","预订");idle(sessions,"policy");
            var pending=sessions.snapshot("policy").pending();assertEquals(1,pending.size());assertEquals(0,sends.get());
            String request=(String)pending.getFirst().data().get("requestId");
            long tool=h.toolId("room.reserve");h.service.approvalPolicy(h.id(),tool,"AUTO",0,McpHarness.ADMIN);
            assertEquals(1,sessions.snapshot("policy").pending().size());assertEquals(0,sends.get());
            sessions.answer("policy",request,"approve","");idle(sessions,"policy");assertEquals(1,sends.get());
            sessions.submit("policy","two","再次预订");idle(sessions,"policy");
            assertTrue(sessions.snapshot("policy").pending().isEmpty());assertEquals(2,sends.get());
            h.service.approvalPolicy(h.id(),tool,"ASK",1,McpHarness.ADMIN);
            sessions.submit("policy","three","再次预订");idle(sessions,"policy");
            pending=sessions.snapshot("policy").pending();assertEquals(1,pending.size());assertEquals(2,sends.get());
            sessions.answer("policy",(String)pending.getFirst().data().get("requestId"),"reject","取消预订");
            idle(sessions,"policy");assertEquals(2,sends.get());
        }
    }

    @Test void legacyCheckpointRulesUpgradeWithoutLosingPendingAndDoNotReturnAfterRestart() throws Exception {
        var h=McpHarness.open();var sends=new AtomicInteger();var server=managed(h,sends);var model=new Script();
        try(var db=new ChatTestDatabase()) {
            String request;
            try(var sessions=sessions(db,model,server)) {
                sessions.submit("legacy","one","预订");idle(sessions,"legacy");
                request=(String)sessions.snapshot("legacy").pending().getFirst().data().get("requestId");
            }
            var context=RuntimeContext.builder().userId("1").sessionId("legacy").build();
            var store=new WorkspaceSessionLogStore(new LocalFilesystem(workspace));
            var log=store.open(new SessionKey("1","session-chat","legacy"),context);
            SessionStateAccess.update(log,()->{throw new AssertionError();},"seed_legacy_policy",state->
                    state.setPermissionContext(PermissionContextState.builder()
                            .addAskRule("room_reserve",new PermissionRule("room_reserve",null,PermissionBehavior.ASK,"会议写入需用户确认"))
                            .addAllowRule("meeting_list_mine",new PermissionRule("meeting_list_mine",null,PermissionBehavior.ALLOW,"会议查询"))
                            .build()));
            h.service.approvalPolicy(h.id(),h.toolId("room.reserve"),"AUTO",0,McpHarness.ADMIN);
            try(var reopened=sessions(db,model,server)) {
                assertEquals(1,reopened.snapshot("legacy").pending().size());assertEquals(0,sends.get());
                var policies=SessionProjection.read(reopened.log("legacy")).restore().getPermissionContext();
                assertTrue(policies.getAskRules().isEmpty());assertTrue(policies.getAllowRules().isEmpty());
                reopened.answer("legacy",request,"approve","");idle(reopened,"legacy");
                reopened.submit("legacy","two","再次预订");idle(reopened,"legacy");
                assertTrue(reopened.snapshot("legacy").pending().isEmpty());assertEquals(2,sends.get());
            }
            try(var reopened=sessions(db,model,server)) {
                var events=reopened.log("legacy");int upgrades=0;
                for(var event:events.scan(0,events.head().seq()))
                    if("mcp_dynamic_approval_upgrade".equals(event.data().get("reason"))) upgrades++;
                assertTrue(upgrades>0);assertEquals(2,sends.get());
            }
        }
    }
    @Test void policyIsIndependentOfReadWriteAndDiscoveryAndDoesNotChangeDefinitionHash() throws Exception {
        var h=McpHarness.open(); var server=new McpHarness.Server(); h.mount(server);
        long id=h.id(), tool=h.toolId("meeting.list_mine");
        assertEquals("ASK",h.service.toolDetail(id,tool).get("approvalPolicy"));
        String hash=h.jdbc.queryForObject("SELECT definition_hash FROM ai_mcp_tool WHERE id=?",String.class,tool);
        h.service.approvalPolicy(id,tool,"AUTO",0,McpHarness.ADMIN);
        assertEquals(McpApprovalPolicy.AUTO,h.approvalPolicies.resolve(server.id(),"meeting.list_mine"));
        assertEquals(hash,h.jdbc.queryForObject("SELECT definition_hash FROM ai_mcp_tool WHERE id=?",String.class,tool));
        assertFalse((Boolean)h.service.toolDetail(id,tool).get("definitionChanged"));
        server.definitions=List.of(); h.service.verify(id,McpHarness.ADMIN);
        assertEquals(409,assertThrows(McpManagementException.class,
                ()->h.service.approvalPolicy(id,tool,"ASK",1,McpHarness.ADMIN)).status());
        server.definitions=List.of(new McpToolDefinition("meeting.list_mine","changed",Map.of("type","object"),true));
        h.service.verify(id,McpHarness.ADMIN); h.mount(server);
        var current=h.service.toolDetail(id,tool);
        assertTrue((Boolean)current.get("write")); assertEquals("AUTO",current.get("approvalPolicy"));
        assertEquals(1L,current.get("controlVersion"));
    }

    @Test void policyAndSwitchShareVersionAndAuditFailureRollsBack() throws Exception {
        var h=McpHarness.open(); var server=new McpHarness.Server(); h.mount(server);
        long id=h.id(),tool=h.toolId("meeting.list_mine");
        assertEquals(400,assertThrows(McpManagementException.class,
                ()->h.service.approvalPolicy(id,tool,"ALLOW",0,McpHarness.ADMIN)).status());
        h.service.approvalPolicy(id,tool,"AUTO",0,McpHarness.ADMIN);
        assertEquals(409,assertThrows(McpManagementException.class,
                ()->h.service.toolStatus(id,tool,false,0,McpHarness.ADMIN)).status());
        int records=h.jdbc.queryForObject("SELECT COUNT(*) FROM ai_mcp_operation",Integer.class);
        h.service.approvalPolicy(id,tool,"AUTO",1,McpHarness.ADMIN);
        assertEquals(records,h.jdbc.queryForObject("SELECT COUNT(*) FROM ai_mcp_operation",Integer.class));
        assertTrue(h.service.history(id,1,20).toString().contains("TOOL_APPROVAL_POLICY_CHANGED"));
        h.jdbc.execute("DROP TABLE ai_mcp_operation");
        assertThrows(RuntimeException.class,()->h.service.approvalPolicy(id,tool,"ASK",1,McpHarness.ADMIN));
        assertEquals(McpApprovalPolicy.AUTO,h.approvalPolicies.resolve(server.id(),"meeting.list_mine"));
        assertEquals(1L,h.toolVersion(id,tool));
    }

    @Test void concurrentAdminUpdatesOnlyAcceptOneVersion() throws Exception {
        var h=McpHarness.open(); var server=new McpHarness.Server(); h.mount(server);
        long id=h.id(),tool=h.toolId("meeting.list_mine");
        var gate=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            Callable<Boolean> action=()->{
                gate.await();
                try { h.service.approvalPolicy(id,tool,"AUTO",0,McpHarness.ADMIN); return true; }
                catch(McpManagementException e) { assertEquals(409,e.status()); return false; }
            };
            var a=pool.submit(action);var b=pool.submit(action);gate.countDown();
            assertNotEquals(a.get(10,TimeUnit.SECONDS),b.get(10,TimeUnit.SECONDS));
        }
        assertEquals(1,h.jdbc.queryForObject("SELECT COUNT(*) FROM ai_mcp_operation WHERE action='TOOL_APPROVAL_POLICY_CHANGED'",Integer.class));
    }

    @Test void executionChecksRealOwnerAndRevocationAfterApproval() throws Exception {
        var h=McpHarness.open();
        var sends=new AtomicInteger();
        var allowed=new java.util.concurrent.atomic.AtomicBoolean(true);
        var owner=new java.util.concurrent.atomic.AtomicReference<String>();
        var raw=new McpHarness.Server() {
            @Override public McpCallResult callTool(String name,Map<String,Object> args,String user) {
                sends.incrementAndGet();return McpCallResult.success("done");
            }
        };
        raw.definitions=List.of(new McpToolDefinition("room.reserve","预订",Map.of("type","object"),true));
        h.register(raw);
        var server=new ManagedMcpServer(raw,h.service,h.registry,(p,t,u)->{owner.set(u);return allowed.get();},h.approvalPolicies);
        try(var db=new ChatTestDatabase();var sessions=db.sessionsWithDirectory(workspace,new Script(),List.of(server))) {
            sessions.enableInputs(db.jdbc.getDataSource());
            sessions.submit("policy","first","预订");
            idle(sessions,"policy");
            var request=(String)sessions.snapshot("policy").pending().getFirst().data().get("requestId");
            allowed.set(false);
            sessions.answer("policy",request,"approve","");
            await(()->sessions.snapshot("policy").pending().isEmpty() && sessions.snapshot("policy").activeRun()==null);
            assertEquals("1",owner.get());
            assertEquals(0,sends.get());
        }
    }

    @Test void sameMountedToolSeesAnotherInstancePolicyAndFailsClosedOnStorageFailure() throws Exception {
        var h=McpHarness.open(); var raw=new McpHarness.Server();h.register(raw);
        var secondReader=new McpApprovalPolicyServiceImpl(h.services,h.manager);
        var managed=new ManagedMcpServer(raw,h.service,h.registry,(p,t,u)->true,secondReader);
        var bound=McpToolMount.install(new Toolkit(),managed).getFirst();
        var engine=new PermissionEngine(PermissionContextState.builder().build());
        assertEquals(PermissionBehavior.ASK,engine.checkPermission(bound,Map.of()).block().getBehavior());
        h.service.approvalPolicy(h.id(),h.toolId("meeting.list_mine"),"AUTO",0,McpHarness.ADMIN);
        assertEquals(PermissionBehavior.ALLOW,engine.checkPermission(bound,Map.of()).block().getBehavior());
        h.service.approvalPolicy(h.id(),h.toolId("meeting.list_mine"),"ASK",1,McpHarness.ADMIN);
        assertEquals(PermissionBehavior.ASK,engine.checkPermission(bound,Map.of()).block().getBehavior());
        h.jdbc.execute("DROP TABLE ai_mcp_tool");
        assertEquals(PermissionBehavior.DENY,engine.checkPermission(bound,Map.of()).block().getBehavior());
        var blocked=bound.callAsync(io.agentscope.core.tool.ToolCallParam.builder().input(Map.of())
                .runtimeContext(RuntimeContext.builder().userId("1").sessionId("test").build()).build()).block();
        assertEquals(ToolResultState.ERROR,blocked.getState());
    }
}
