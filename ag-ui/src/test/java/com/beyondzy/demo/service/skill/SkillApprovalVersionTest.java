package com.beyondzy.demo.service.skill;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.beyondzy.demo.config.skill.VersionedSkillRepository;
import com.beyondzy.demo.contract.SelectedChatSkill;
import com.beyondzy.demo.mapper.skill.*;
import com.beyondzy.demo.mcp.*;
import com.beyondzy.demo.service.mcp.*;
import com.beyondzy.demo.service.skill.support.SkillDraft;
import com.beyondzy.demo.session.ChatSessions;
import com.beyondzy.demo.support.ChatTestDatabase;
import io.agentscope.core.agent.*;
import io.agentscope.core.message.*;
import io.agentscope.core.middleware.*;
import io.agentscope.core.model.*;
import io.agentscope.harness.agent.filesystem.local.LocalFilesystem;
import io.agentscope.harness.agent.session.WorkspaceSessionLogStore;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import reactor.core.publisher.*;

/** 真实 Harness 审批与工作区日志，模型和远端写入用确定性替身。 */
class SkillApprovalVersionTest {
    @TempDir Path workspace;

    @ParameterizedTest
    @CsvSource({"true,none", "false,none", "true,disable", "false,disable", "true,revoke", "false,revoke"})
    void approvalResumePinsContentAcrossRestartButAuthorizationRemainsLive(boolean explicitSelection, String change) throws Exception {
        try (var h=SkillAdminHarness.open();var db=new ChatTestDatabase()) {
            h.user(1,null,0,true);
            h.admin.create(1,new SkillDraft("public-skill","说明 A","BODY_A","0",null,"0",
                    List.of(new SkillDraft.SkillFile("references/details.md","RESOURCE_A"))));
            h.admin.replaceBindings(1,"session-chat",List.of("public-skill"),0);
            var visibility=spy(h.visibility);
            var repository=repository(h,visibility);var sends=new AtomicInteger();
            String original=repository.capture("session-chat","1").skills().getFirst().getSkillContent();
            var raw=new McpServer() {
                public String id() { return "fixture"; }
                public List<McpToolDefinition> listTools() {
                    return List.of(new McpToolDefinition("room.reserve","预订",Map.of("type","object"),true));
                }
                public McpCallResult callTool(String name,Map<String,Object> arguments,String user) {
                    sends.incrementAndGet();return McpCallResult.success("done");
                }
            };
            var management=mock(McpManagementService.class);
            when(management.startup(raw)).thenReturn(raw.listTools());
            when(management.approvalDisplay(anyString(), anyString())).thenReturn(com.beyondzy.demo.contract.ApprovalPresentation.Settings.defaults());
            var managed=new ManagedMcpServer(raw,management,mock(McpRegistry.class),
                    (p,t,u)->visibility.namesFor("session-chat",u).contains("public-skill"),
                    (p,t)->com.beyondzy.demo.enums.mcp.McpApprovalPolicy.ASK);
            var seen=new CopyOnWriteArrayList<VersionedSkillRepository.Snapshot>();
            var observer=new MiddlewareBase() {
                public Set<ExtensionPoint> activePoints() { return Set.of(ExtensionPoint.ON_SYSTEM_PROMPT); }
                public Mono<String> onSystemPrompt(Agent agent,RuntimeContext context,String prompt) {
                    seen.add(context.get(VersionedSkillRepository.Snapshot.class));return Mono.just(prompt);
                }
            };
            var calls=new AtomicInteger();
            Model model=new Model() {
                public String getModelName() { return "skill-approval-version"; }
                public Flux<ChatResponse> stream(List<Msg> messages,List<ToolSchema> tools,GenerateOptions options) {
                    int call=calls.incrementAndGet();
                    ContentBlock content=call%2==1 ? ToolUseBlock.builder().id("reserve-"+call).name("room_reserve")
                            .input(Map.of()).content("{}").build() : TextBlock.builder().text("完成").build();
                    return Flux.just(ChatResponse.builder().id("response-"+call).content(List.of(content))
                            .finishReason(call%2==1?"tool_calls":"stop").build());
                }
            };
            String request;
            SelectedChatSkill selected=null;
            try (var sessions=sessions(db,model,repository,visibility,managed,observer)) {
                var option=sessions.skillOptions().getFirst();
                if (explicitSelection) selected=new SelectedChatSkill(option.name(),option.contentHash());
                sessions.submit("version","first","预订",selected);
                await(()->sessions.pendingTask("version")==null && !sessions.snapshot("version").pending().isEmpty());
                request=(String)sessions.snapshot("version").pending().getFirst().data().get("requestId");
                assertEquals(0,sends.get());assertEquals(original,seen.getLast().skills().getFirst().getSkillContent());
            }
            var draft=h.versions.create(1,new SkillVersionService.CreateRequest("public-skill",null,"说明 B","BODY_B","0",null,List.of()));
            h.versions.publish(1,Long.parseLong(draft.id()),new SkillVersionService.PublishRequest(draft.revision(),"2.0.0",List.of()));
            h.admin.replaceVersionBindings(1,"session-chat",List.of(new SkillAdminService.Binding("public-skill",draft.id())),1);
            if (change.equals("disable")) h.admin.setEnabled("public-skill",false);
            if (change.equals("revoke")) doReturn(List.of()).when(visibility).namesFor("session-chat","1");
            // 仓库和会话都重建；不能依赖上次运行的内存快照。
            try (var sessions=sessions(db,model,repository(h,visibility),visibility,managed,observer)) {
                sessions.submit("version","first","预订",selected);
                var receipt=sessions.answer("version",request,"approve","");
                await(()->sessions.task("version",receipt.commandId()).settled());
                assertEquals(change.equals("none")?1:0,sends.get());
                if (change.equals("none")) {
                    assertEquals("completed",sessions.task("version",receipt.commandId()).status());
                    var skill=seen.getLast().skills().getFirst();
                    assertEquals(original,skill.getSkillContent());
                    assertEquals("RESOURCE_A",skill.getResource("references/details.md"));
                    sessions.submit("version","next","再次预订");
                    await(()->sessions.pendingTask("version")==null && !sessions.snapshot("version").pending().isEmpty());
                    assertTrue(seen.getLast().skills().getFirst().getSkillContent().trim().endsWith("BODY_B"));
                }
            }
        }
    }

    @Test
    void unpinnedLegacyContinuationStopsBeforeAnyExecution() {
        var repository=mock(VersionedSkillRepository.class);
        var middleware=new com.beyondzy.demo.config.skill.SkillTurnMiddleware("session-chat",null,repository,
                context->Map.of(VersionedSkillRepository.UNPINNED_TURN,true));
        var executed=new AtomicInteger();
        var error=assertThrows(IllegalStateException.class,()->middleware.onAgent(null,
                RuntimeContext.builder().userId("1").sessionId("legacy").build(),new AgentInput(List.of()),
                input->{executed.incrementAndGet();return Flux.empty();}).blockLast());
        assertTrue(error.getMessage().contains("旧轮次没有固定技能版本"));
        assertEquals(0,executed.get());verifyNoInteractions(repository);
    }

    @Test
    void missingPinnedVersionDoesNotFallBackToNewBinding() {
        try (var h=SkillAdminHarness.open()) {
            h.user(1,null,0,true);
            h.admin.create(1,new SkillDraft("pinned","说明","BODY_A","0",null,"0",List.of()));
            h.admin.replaceBindings(1,"session-chat",List.of("pinned"),0);
            var repo=repository(h);String frozen=VersionedSkillRepository.freeze(repo.capture("session-chat","1"));
            var original=h.admin.agent("session-chat").skills().getFirst().versionId();
            var draft=h.versions.create(1,new SkillVersionService.CreateRequest("pinned",null,"说明","BODY_B","0",null,List.of()));
            h.versions.publish(1,Long.parseLong(draft.id()),new SkillVersionService.PublishRequest(draft.revision(),"2.0.0",List.of()));
            h.admin.replaceVersionBindings(1,"session-chat",List.of(new SkillAdminService.Binding("pinned",draft.id())),1);
            h.jdbc.update("DELETE FROM ai_skill_version WHERE id=?",Long.parseLong(original));
            assertThrows(IllegalStateException.class,()->repo.restore("session-chat","1",frozen));
        }
    }

    @Test
    void legacyContentIsFrozenAndCurrentPermissionStillFiltersIt() {
        try (var h=SkillAdminHarness.open()) {
            h.user(1,null,0,true);
            h.admin.create(1,new SkillDraft("legacy","说明","LEGACY_A","0",null,"0",List.of()));
            h.jdbc.update("INSERT INTO ai_agent_skill (agent_id,skill_id,created_by,gmt_create,gmt_modified) SELECT 'session-chat',id,1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP FROM agentscope_skills");
            var repo=repository(h);var snapshot=repo.capture("session-chat","1");
            String original=snapshot.skills().getFirst().getSkillContent();
            String frozen=VersionedSkillRepository.freeze(snapshot);
            h.jdbc.update("UPDATE agentscope_skills SET skill_content='LEGACY_B'");
            assertEquals(original,repo.restore("session-chat","1",frozen).skills().getFirst().getSkillContent());
            h.admin.setEnabled("legacy",false);
            assertTrue(repo.restore("session-chat","1",frozen).skills().isEmpty());
        }
    }

    @Test
    void explicitSkillStillAllowsInternalCatalogWithoutBusinessApproval() throws Exception {
        try (var h = SkillAdminHarness.open(); var db = new ChatTestDatabase()) {
            h.user(1, null, 0, true);
            h.admin.create(1, new SkillDraft("ui-skill", "界面业务说明", "SKILL_BODY_PINNED", "0", null, "0", List.of()));
            h.admin.replaceBindings(1, "session-chat", List.of("ui-skill"), 0);
            var repo = repository(h); var observed = new CopyOnWriteArrayList<String>();
            Model model = new Model() {
                public String getModelName() { return "explicit-skill-catalog"; }
                public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                    String text = com.beyondzy.demo.readmodel.ReadModelStore.json(messages); observed.add(text);
                    boolean loaded = text.contains("Component Signatures");
                    if (!loaded) assertTrue(tools.stream().anyMatch(t -> t.getName().equals("load_ui_catalog")));
                    ContentBlock block = loaded ? TextBlock.builder().text("```openui-lang\nroot = TextContent(\"受控Skill\")\n```").build()
                            : ToolUseBlock.builder().id("internal-catalog").name("load_ui_catalog").input(Map.of()).content("{}").build();
                    return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString()).content(List.of(block)).finishReason(loaded ? "stop" : "tool_calls").build());
                }
            };
            var policy = new com.beyondzy.demo.config.chat.OpenUiPolicy(true, com.beyondzy.demo.enums.chat.OpenUiGenerationMode.ON_DEMAND,
                    true, true, true, true, Set.of("1"), "explicit-isolated");
            try (var sessions = new ChatSessions(workspace, model, new WorkspaceSessionLogStore(new LocalFilesystem(workspace)),
                    "1", db.display, db.readModels, null, List.of(), repo, null, List.of(), h.visibility, 100, policy)) {
                var option = sessions.skillOptions().getFirst();
                sessions.submit("explicit-ui", "ui", "显示受控业务界面", new SelectedChatSkill(option.name(), option.contentHash()),
                        com.beyondzy.demo.config.chat.OpenUiTurnMiddleware.VERSION, "web-pc");
                await(() -> sessions.task("explicit-ui", "ui").settled());
                assertEquals("completed", sessions.task("explicit-ui", "ui").status());
                assertEquals(2, observed.size()); assertTrue(observed.stream().allMatch(t -> t.contains("SKILL_BODY_PINNED")));
                assertTrue(sessions.snapshot("explicit-ui").pending().isEmpty());
                assertEquals(option.contentHash(), sessions.skillOptions().getFirst().contentHash());
            }
        }
    }

    private ChatSessions sessions(ChatTestDatabase db,Model model,VersionedSkillRepository repository,
            SkillVisibilityService visibility,McpServer server,MiddlewareBase observer) {
        return new ChatSessions(workspace,model,new WorkspaceSessionLogStore(new LocalFilesystem(workspace)),
                "1",db.display,db.readModels,null,List.of(server),repository,null,List.of(observer),visibility);
    }
    private static VersionedSkillRepository repository(SkillAdminHarness h) {
        return repository(h,h.visibility);
    }
    private static VersionedSkillRepository repository(SkillAdminHarness h,SkillVisibilityService visibility) {
        return new VersionedSkillRepository(h.repository,h.mapper(AgentSkillMapper.class),h.mapper(SkillVersionMapper.class),
                h.mapper(SkillVersionFileMapper.class),visibility);
    }
    private static void await(BooleanSupplier condition) throws Exception {
        long end=System.nanoTime()+Duration.ofSeconds(15).toNanos();
        while (System.nanoTime()<end) { if (condition.getAsBoolean()) return;Thread.sleep(30); }
        fail("等待执行状态超时");
    }
}
