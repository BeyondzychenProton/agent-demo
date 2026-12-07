package com.beyondzy.demo.service.skill;

import com.beyondzy.demo.service.skill.support.SkillDraft;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import com.beyondzy.demo.config.skill.SkillJdbc;
import com.beyondzy.demo.config.skill.VersionedSkillRepository;
import com.beyondzy.demo.mapper.skill.AgentSkillMapper;
import com.beyondzy.demo.mapper.skill.SkillVersionMapper;
import com.beyondzy.demo.mapper.skill.SkillVersionFileMapper;
import com.beyondzy.demo.service.readmodel.ReadModelPersistenceService;
import com.beyondzy.demo.session.ChatSessions;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.core.message.Msg;
import io.agentscope.core.skill.SkillFilter;
import io.agentscope.core.session.SessionKey;
import io.agentscope.core.session.SessionLog;
import io.agentscope.core.session.SessionLogStore;
import io.agentscope.core.tool.ToolCallParam;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.middleware.HarnessSkillMiddleware;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;

/**
 * 同一智能体、两个部门的用户。过滤器只放技能名。
 * 名单外的 skill-id 加载不到，系统提示和上下文里也没有技能全文。
 */
class SkillTurnFilterTest {

    @TempDir Path workspace;

    @Test
    void cachedSessionRefreshesTheVersionedCatalogBeforeItsNextExecution() throws Exception {
        var prompts = new java.util.concurrent.CopyOnWriteArrayList<String>();
        Model model = new Model() {
            public String getModelName() { return "skill-catalog-refresh"; }
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                prompts.add(messages.stream().filter(message -> message.getRole() == io.agentscope.core.message.MsgRole.SYSTEM)
                        .map(Msg::getTextContent).collect(java.util.stream.Collectors.joining("\n")));
                return Flux.just(ChatResponse.builder().id(java.util.UUID.randomUUID().toString())
                        .content(List.of(TextBlock.builder().text("完成").build())).finishReason("stop").build());
            }
        };
        try (var harness = people(); var database = new com.beyondzy.demo.support.ChatTestDatabase()) {
            var repository = org.mockito.Mockito.spy(new VersionedSkillRepository(harness.repository,
                    harness.mapper(AgentSkillMapper.class), harness.mapper(SkillVersionMapper.class),
                    harness.mapper(SkillVersionFileMapper.class), harness.visibility));
            try (var sessions = new ChatSessions(workspace, model,
                    new io.agentscope.harness.agent.session.WorkspaceSessionLogStore(
                            new io.agentscope.harness.agent.filesystem.local.LocalFilesystem(workspace)),
                    "1", database.display, database.readModels, null, null, repository, null, null, harness.visibility)) {
                sessions.log("same-thread").head();
                org.mockito.Mockito.verify(repository, org.mockito.Mockito.never()).capture(
                        org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString());
                for (int turn = 1; turn <= 2; turn++) {
                    if (turn == 2) harness.admin.setEnabled("public-skill", false);
                    String request = "turn-" + turn;
                    sessions.submit("same-thread", request, "读取当前可用技能");
                    long deadline = System.nanoTime() + java.time.Duration.ofSeconds(15).toNanos();
                    while (!sessions.task("same-thread", request).settled() && System.nanoTime() < deadline) Thread.sleep(25);
                    assertEquals("completed", sessions.task("same-thread", request).status());
                }
                assertEquals(2, prompts.size());
                assertTrue(prompts.getFirst().contains("public-skill"));
                assertFalse(prompts.getLast().contains("public-skill"));
                assertTrue(prompts.getLast().contains("dept-skill"));
                org.mockito.Mockito.verify(repository, org.mockito.Mockito.times(2)).capture("session-chat", "1");
            }
        }
    }

    @Test
    void twoUsersSeeOnlyTheIntersection() throws Exception {
        try (SkillAdminHarness harness = people();
                ChatSessions sessions = sessions(harness)) {
            assertEquals(List.of("dept-skill", "owner-skill", "public-skill"), names(harness, "1"));
            assertEquals(List.of("public-skill"), names(harness, "2"));
            assertEquals(List.of("public-skill"), names(harness, "3"));
            assertEquals(List.of(), names(harness, "abc"));
            assertEquals(List.of(), names(harness, "0"));
            assertEquals(List.of(), names(harness, "4"));
            assertEquals(List.of(), names(harness, "99"));

            RuntimeContext alice = context(sessions, "1");
            SkillFilter filter = alice.get(SkillFilter.class);
            assertTrue(filter.isAllowed("public-skill"));
            assertTrue(filter.isAllowed("dept-skill"));
            assertFalse(filter.isAllowed("unbound-public"));
            assertFalse(filter.isAllowed("disabled-public"));
            assertFalse(filter.isAllowed("public-skill_" + SkillJdbc.SOURCE));
            assertFalse(alice.getExtra().toString().contains("PUBLIC_BODY"));

            HarnessAgent agent = agent(sessions);
            HarnessSkillMiddleware middleware = agent.getDelegate().getMiddlewares().stream()
                    .filter(HarnessSkillMiddleware.class::isInstance)
                    .map(HarnessSkillMiddleware.class::cast)
                    .findFirst()
                    .orElseThrow();
            String prompt = middleware.onSystemPrompt(agent.getDelegate(), alice, "系统提示").block();
            assertTrue(prompt.contains("public-skill"));
            assertFalse(prompt.contains("PUBLIC_BODY"));
            assertFalse(prompt.contains("DEPT_BODY"));
            assertFalse(prompt.contains("UNBOUND_BODY"));

            String allowed = text(middleware.runtime().loadTool().callAsync(ToolCallParam.builder()
                    .runtimeContext(alice)
                    .input(Map.of("skillId", "public-skill_" + SkillJdbc.SOURCE, "path", "SKILL.md"))
                    .build()).block());
            assertTrue(allowed.contains("PUBLIC_BODY"));

            String missing = text(middleware.runtime().loadTool().callAsync(ToolCallParam.builder()
                    .runtimeContext(alice)
                    .input(Map.of("skillId", "unbound-public_" + SkillJdbc.SOURCE, "path", "SKILL.md"))
                    .build()).block());
            assertTrue(missing.contains("Skill not found"));
            assertFalse(missing.contains("UNBOUND_BODY"));

            RuntimeContext bob = context(sessions, "2");
            assertTrue(bob.get(SkillFilter.class).isAllowed("public-skill"));
            assertFalse(bob.get(SkillFilter.class).isAllowed("dept-skill"));
            assertFalse(bob.get(SkillFilter.class).isAllowed("owner-skill"));
        }
    }

    @Test
    void explicitSelectionIsFrozenWithItsRequestAndRecheckedAfterRestart() throws Exception {
        var prompts = new java.util.concurrent.CopyOnWriteArrayList<String>();
        Model model = new Model() {
            public String getModelName() { return "selected-skill"; }
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                prompts.add(messages.stream().map(Msg::getTextContent).collect(java.util.stream.Collectors.joining("\n")));
                return Flux.just(ChatResponse.builder().id(java.util.UUID.randomUUID().toString())
                        .content(List.of(TextBlock.builder().text("完成").build())).finishReason("stop").build());
            }
        };
        try (var harness = people(); var db = new com.beyondzy.demo.support.ChatTestDatabase()) {
            var repository = new VersionedSkillRepository(harness.repository, harness.mapper(AgentSkillMapper.class),
                    harness.mapper(SkillVersionMapper.class), harness.mapper(SkillVersionFileMapper.class), harness.visibility);
            var logs = new io.agentscope.harness.agent.session.WorkspaceSessionLogStore(
                    new io.agentscope.harness.agent.filesystem.local.LocalFilesystem(workspace));
            var selectedAtSubmit = new java.util.concurrent.atomic.AtomicReference<com.beyondzy.demo.contract.SelectedChatSkill>();
            try (var sessions = new ChatSessions(workspace, model, logs, "1", db.display, db.readModels, null, null,
                    repository, null, null, harness.visibility)) {
                var skill = sessions.skillOptions().stream().filter(s -> s.name().equals("public-skill")).findFirst().orElseThrow();
                var selected = new com.beyondzy.demo.contract.SelectedChatSkill(skill.name(), skill.contentHash());
                selectedAtSubmit.set(selected);
                sessions.submit("selected", "same-request", "使用指定技能", selected);
                long deadline = System.nanoTime() + java.time.Duration.ofSeconds(15).toNanos();
                while (!sessions.task("selected", "same-request").settled() && System.nanoTime() < deadline) Thread.sleep(25);
                assertEquals("completed", sessions.task("selected", "same-request").status());
                assertTrue(prompts.getFirst().contains("PUBLIC_BODY"));
                var task = sessions.submit("selected", "same-request", "使用指定技能", selected);
                assertEquals(sessions.task("selected", "same-request").commandId(), task.commandId());
                assertEquals(1, prompts.size());
                var inbox = sessions.log("selected").inbox();
                var frozen = new java.util.ArrayList<io.agentscope.core.session.SessionEvent>(); inbox.scan(0, inbox.head().seq()).forEach(frozen::add);
                assertTrue(frozen.stream().filter(e -> e.type().equals("inbox/accepted"))
                        .map(e -> e.payload(io.agentscope.core.session.SessionInbox.Command.class))
                        .anyMatch(c -> c.messages().stream().anyMatch(m -> "public-skill".equals(m.getMetadata().get("selected_skill_name")))));
                harness.admin.setEnabled("public-skill", false);
                org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                        () -> sessions.submit("selected", "new-request", "不可用", selected));
            }
            try (var sessions = new ChatSessions(workspace, model, logs, "1", db.display, db.readModels, null, null,
                    repository, null, null, harness.visibility)) {
                assertEquals("same-request", sessions.submit("selected", "same-request", "使用指定技能", selectedAtSubmit.get()).commandId());
                assertEquals(1, prompts.size());
            }
        }
    }

    private ChatSessions sessions(SkillAdminHarness harness) {
        return new ChatSessions(workspace, new IdleModel(), new EmptyStore(), "1",
                null, mock(ReadModelPersistenceService.class), null, null,
                new VersionedSkillRepository(harness.repository, harness.mapper(AgentSkillMapper.class),
                        harness.mapper(SkillVersionMapper.class), harness.mapper(SkillVersionFileMapper.class), harness.visibility),
                null, null, harness.visibility);
    }

    @Test
    void selectionSurvivesPendingContinuationButDoesNotBecomeANewTurnPreference() throws Exception {
        var prompts = new java.util.concurrent.CopyOnWriteArrayList<String>();
        Model model = new Model() {
            public String getModelName() { return "selected-continuation"; }
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                prompts.add(messages.stream().filter(m -> m.getRole() == io.agentscope.core.message.MsgRole.SYSTEM)
                        .map(Msg::getTextContent).collect(java.util.stream.Collectors.joining("\n")));
                String user = messages.stream().filter(m -> m.getRole() == io.agentscope.core.message.MsgRole.USER)
                        .reduce((a,b) -> b).map(Msg::getTextContent).orElse("");
                boolean answered = messages.stream().flatMap(m -> m.getContentBlocks(ToolResultBlock.class).stream())
                        .anyMatch(r -> "skill-choice".equals(r.getId()));
                if (user.contains("选择") && !answered) {
                    var args = Map.of("question", "请选择", "options", List.of(Map.of("id", "a", "label", "方案A")));
                    return Flux.just(ChatResponse.builder().id("choice-response").content(List.of(io.agentscope.core.message.ToolUseBlock.builder()
                            .id("skill-choice").name("request_user_choice").input(args)
                            .content(io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(args)).build())).finishReason("tool_calls").build());
                }
                return Flux.just(ChatResponse.builder().id(java.util.UUID.randomUUID().toString())
                        .content(List.of(TextBlock.builder().text("完成").build())).finishReason("stop").build());
            }
        };
        try (var harness = people(); var db = new com.beyondzy.demo.support.ChatTestDatabase()) {
            var repository = new VersionedSkillRepository(harness.repository, harness.mapper(AgentSkillMapper.class),
                    harness.mapper(SkillVersionMapper.class), harness.mapper(SkillVersionFileMapper.class), harness.visibility);
            var logs = new io.agentscope.harness.agent.session.WorkspaceSessionLogStore(
                    new io.agentscope.harness.agent.filesystem.local.LocalFilesystem(workspace));
            try (var sessions = new ChatSessions(workspace, model, logs, "1", db.display, db.readModels, null, null,
                    repository, null, null, harness.visibility)) {
                var skill = sessions.skillOptions().stream().filter(s -> s.name().equals("public-skill")).findFirst().orElseThrow();
                sessions.submit("resume-selection", "first", "选择方案", new com.beyondzy.demo.contract.SelectedChatSkill(skill.name(), skill.contentHash()));
                long deadline = System.nanoTime() + java.time.Duration.ofSeconds(15).toNanos();
                while ((sessions.snapshot("resume-selection").pending().isEmpty() || sessions.log("resume-selection").head().owner() != null)
                        && System.nanoTime() < deadline) Thread.sleep(25);
                assertFalse(sessions.snapshot("resume-selection").pending().isEmpty());
            }
            try (var sessions = new ChatSessions(workspace, model, logs, "1", db.display, db.readModels, null, null,
                    repository, null, null, harness.visibility)) {
                var receipt = sessions.choose("resume-selection", "skill-choice", "a");
                long deadline = System.nanoTime() + java.time.Duration.ofSeconds(15).toNanos();
                while (!sessions.task("resume-selection", receipt.commandId()).settled() && System.nanoTime() < deadline) Thread.sleep(25);
                assertEquals("completed", sessions.task("resume-selection", receipt.commandId()).status());
                assertTrue(prompts.getLast().contains("PUBLIC_BODY"));
                sessions.submit("resume-selection", "next-turn", "普通闲聊");
                deadline = System.nanoTime() + java.time.Duration.ofSeconds(15).toNanos();
                while (!sessions.task("resume-selection", "next-turn").settled() && System.nanoTime() < deadline) Thread.sleep(25);
                assertEquals("completed", sessions.task("resume-selection", "next-turn").status());
                assertFalse(prompts.getLast().contains("PUBLIC_BODY"));
            }
        }
    }

    private static List<String> names(SkillAdminHarness harness, String userId) {
        return harness.visibility.namesFor(SkillJdbc.SESSION_AGENT, userId);
    }

    private static RuntimeContext context(ChatSessions sessions, String userId) throws Exception {
        var context = RuntimeContext.builder().userId(userId).sessionId("thread-1").build();
        agent(sessions).getDelegate().getMiddlewares().stream()
                .filter(com.beyondzy.demo.config.skill.SkillTurnMiddleware.class::isInstance)
                .map(com.beyondzy.demo.config.skill.SkillTurnMiddleware.class::cast)
                .findFirst().orElseThrow().prepare(context);
        return context;
    }

    private static HarnessAgent agent(ChatSessions sessions) throws Exception {
        Field field = ChatSessions.class.getDeclaredField("agent");
        field.setAccessible(true);
        return (HarnessAgent) field.get(sessions);
    }

    private static String text(ToolResultBlock result) {
        if (result == null || result.getOutput() == null) return "";
        StringBuilder out = new StringBuilder();
        result.getOutput().forEach(block -> {
            if (block instanceof TextBlock text) out.append(text.getText());
        });
        return out.toString();
    }

    private static SkillAdminHarness people() {
        SkillAdminHarness harness = SkillAdminHarness.open();
        harness.department(10, null, "甲");
        harness.department(11, 10L, "甲的下级");
        harness.department(20, null, "乙");
        harness.user(1, 101L, 10, true);
        harness.user(2, 102L, 20, false);
        harness.user(3, 103L, 11, false);
        harness.jdbc.update(
                "INSERT INTO app_user (id, is_deleted, is_admin, mantianxing_user_id) VALUES (4, 1, 0, NULL)");
        create(harness, "public-skill", "0", null, "PUBLIC_BODY");
        create(harness, "dept-skill", "1", 10L, "DEPT_BODY");
        create(harness, "owner-skill", "2", null, "OWNER_BODY");
        create(harness, "unbound-public", "0", null, "UNBOUND_BODY");
        create(harness, "disabled-public", "0", null, "DISABLED_BODY");
        harness.admin.replaceBindings(1, SkillJdbc.SESSION_AGENT, List.of(
                "public-skill", "dept-skill", "owner-skill", "disabled-public"), harness.admin.agent("session-chat").revision());
        harness.admin.setEnabled("disabled-public", false);
        return harness;
    }

    private static void create(SkillAdminHarness harness, String name, String scope, Long departmentId, String body) {
        harness.admin.create(1, new SkillDraft(name, name + " 说明", body, scope, departmentId, "0", List.of()));
    }

    private static final class EmptyStore implements SessionLogStore {
        @Override
        public SessionLog open(SessionKey key, RuntimeContext context) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<SessionKey> list(RuntimeContext context) {
            return List.of();
        }
    }

    private static final class IdleModel implements Model {
        @Override
        public String getModelName() {
            return "skill-filter";
        }

        @Override
        public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            return Flux.empty();
        }
    }
}
