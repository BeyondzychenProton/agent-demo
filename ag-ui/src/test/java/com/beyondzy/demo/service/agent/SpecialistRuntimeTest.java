package com.beyondzy.demo.service.agent;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.beyondzy.demo.config.skill.VersionedSkillRepository;
import com.beyondzy.demo.domain.agent.Specialist;
import com.beyondzy.demo.domain.agent.Specialist.Audience;
import com.beyondzy.demo.domain.user.UserBean;
import com.beyondzy.demo.exception.skill.SkillException;
import com.beyondzy.demo.mapper.agent.SpecialistMapper;
import com.beyondzy.demo.mapper.agent.SpecialistMapper.*;
import com.beyondzy.demo.mapper.knowledge.KnowledgeAccessMapper;
import com.beyondzy.demo.mapper.permission.PermissionStateMapper;
import com.beyondzy.demo.mapper.skill.*;
import com.beyondzy.demo.mcp.*;
import com.beyondzy.demo.service.agent.SpecialistRuntime.*;
import com.beyondzy.demo.service.session.AgentSessionService;
import com.beyondzy.demo.service.skill.SkillVisibilityService;
import com.beyondzy.demo.service.skill.support.SkillJson;
import com.beyondzy.demo.service.user.UserService;
import com.beyondzy.demo.session.ChatSessions;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import io.agentscope.core.skill.repository.AgentSkillRepository;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import reactor.core.publisher.Flux;

/** 真实 Harness、岗位中间件、审批与日志。模型、组织目录和远端业务均隔离。 */
class SpecialistRuntimeTest {
    @TempDir Path workspace;
    final SpecialistMapper mapper = mock(SpecialistMapper.class);
    final KnowledgeAccessMapper org = mock(KnowledgeAccessMapper.class);
    final UserService users = mock(UserService.class);
    final SpecialistCatalog catalog = new SpecialistCatalog(mapper, org, users);
    final AgentSessionService directory = mock(AgentSessionService.class);
    final AgentSkillMapper bindings = mock(AgentSkillMapper.class);
    final SkillVersionMapper versions = mock(SkillVersionMapper.class);
    final PermissionStateMapper permissions = mock(PermissionStateMapper.class);
    final ChatSessions chat = mock(ChatSessions.class);
    final SkillVisibilityService visibility = mock(SkillVisibilityService.class);
    final Map<String, Work> works = new ConcurrentHashMap<>();
    final Map<String, Release> releases = new ConcurrentHashMap<>();
    final AtomicInteger writes = new AtomicInteger();
    final Key meeting = new Key(11, "root", "meeting");
    final Key analysis = new Key(11, "root", "analysis");
    final List<String> prompts = new CopyOnWriteArrayList<>();
    final List<List<String>> toolLists = new CopyOnWriteArrayList<>();

    static Specialist role(String title, boolean booking) {
        var staff = new Audience(Set.of(12L), Set.of(1L), Set.of(13L));
        return new Specialist(title, "办理业务", "不得发送材料", "返回依据", "按员工要求办理", true,
                staff, booking ? List.of(new Specialist.Tool("fixture","room.reserve", staff, true)) : List.of(), Set.of());
    }

    void release(String agent, long revision, Specialist d) {
        releases.put(agent, new Release(agent, revision, SkillJson.write(d), 1));
    }

    @BeforeEach void setup() {
        for (long id : List.of(11L,12L,13L)) {
            var user = new UserBean();
            user.setId(id);
            when(users.findById(id)).thenReturn(user);
            when(org.employees(id)).thenReturn(List.of(new KnowledgeAccessMapper.Employee(id, 0, id == 12 ? 0 : 2)));
        }
        when(org.departments()).thenReturn(List.of(new KnowledgeAccessMapper.Department(2,1L,"分部"),
                new KnowledgeAccessMapper.Department(1,null,"总部")));
        when(directory.registeredAndVisible(anyLong(),eq("session-chat"),eq("root"))).thenReturn(true);
        when(mapper.latest(anyString())).thenAnswer(c -> releases.get(c.getArgument(0)));
        when(mapper.current()).thenAnswer(c -> List.copyOf(releases.values()));
        when(mapper.work(anyString())).thenAnswer(c -> works.get(c.getArgument(0)));
        when(mapper.byRoot(anyLong(),anyString())).thenAnswer(c -> works.values().stream()
                .filter(w -> Objects.equals(w.userId(),c.getArgument(0)) && w.rootId().equals(c.getArgument(1))).toList());
        when(mapper.find(anyLong(),anyString(),anyString())).thenAnswer(c -> works.values().stream()
                .filter(w -> Objects.equals(w.userId(),c.getArgument(0)) && w.rootId().equals(c.getArgument(1))
                        && w.agentId().equals(c.getArgument(2))).findFirst().orElse(null));
        doAnswer(c -> {Work w = c.getArgument(0); works.put(w.workId(),w); return null;}).when(mapper).register(any());
        release("meeting", 1, role("会议岗", true));
        release("analysis", 1, role("分析岗", false));
        var server = new McpServer() {
            public String id() { return "fixture"; }
            public List<McpToolDefinition> listTools() { return List.of(); }
            public McpCallResult callTool(String n, Map<String,Object> args, String user) {
                throw new AssertionError("不允许走主聊天权限");
            }
            public McpCallResult callScoped(String n, Map<String,Object> args, String user,
                    com.beyondzy.demo.config.skill.SkillTurn.Call call, McpGrant grant) {
                assertTrue(grant.allows(id(), n, user));
                writes.incrementAndGet();
                return McpCallResult.success("MOCK");
            }
        };
        when(chat.mountedTools()).thenReturn(List.of(new McpBoundTool(server,"room_reserve",
                new McpToolDefinition("room.reserve","预订",Map.of("type","object"),true))));
        when(chat.model()).thenReturn(new Model() {
            public String getModelName() { return "script"; }
            public Flux<ChatResponse> stream(List<Msg> msgs, List<ToolSchema> tools, GenerateOptions options) {
                String text = msgs.stream().map(Msg::getTextContent).filter(Objects::nonNull).reduce("",String::concat);
                prompts.add(text);
                toolLists.add(tools.stream().map(ToolSchema::getName).toList());
                if (text.contains("选择时段") && msgs.stream().noneMatch(m -> m.hasContentBlocks(ToolUseBlock.class))) {
                    var args = Map.<String,Object>of("question","何时开会？",
                            "options",List.of(Map.of("id","am","label","上午"),Map.of("id","pm","label","下午")));
                    var pick = ToolUseBlock.builder().id("pick-1").name("request_user_choice")
                            .input(args).content(SkillJson.write(args)).build();
                    return Flux.just(ChatResponse.builder().id("pick").content(List.of(pick)).finishReason("tool_calls").build());
                }
                if (text.contains("加载技能") && msgs.stream().noneMatch(m -> m.hasContentBlocks(ToolUseBlock.class))) {
                    var args = Map.<String,Object>of("path","SKILL.md","skillId","booking_jdbc_agentscope_skills");
                    var load = ToolUseBlock.builder().id("load-1").name("load_skill_through_path")
                            .input(args).content(SkillJson.write(args)).build();
                    return Flux.just(ChatResponse.builder().id("load").content(List.of(load)).finishReason("tool_calls").build());
                }
                if (text.contains("缺统计口径") && !text.contains("按确认收入")) {
                    var gap=TextBlock.builder().text("【待补充】请提供统计口径").build();
                    return Flux.just(ChatResponse.builder().id("gap").content(List.of(gap)).finishReason("stop").build());
                }
                boolean ask = text.contains("订会") && msgs.stream().flatMap(m -> m.getContentBlocks(ToolUseBlock.class).stream())
                        .noneMatch(t -> t.getName().equals("room_reserve"));
                ContentBlock out = ask ? ToolUseBlock.builder().id("book-1").name("room_reserve")
                        .input(Map.of()).content("{}").build() : TextBlock.builder().text("已核对").build();
                return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString()).content(List.of(out))
                        .finishReason(ask ? "tool_calls" : "stop").build());
            }
        });
    }

    SpecialistRuntime open() {
        return open(mapper, workspace, null, "local");
    }

    SpecialistRuntime open(SpecialistMapper registry, Path root, javax.sql.DataSource source, String mode) {
        var skills = new VersionedSkillRepository(mock(AgentSkillRepository.class), bindings,
                versions, mock(SkillVersionFileMapper.class), visibility);
        return new SpecialistRuntime(registry, catalog, directory, permissions,
                visibility, skills, chat, root.toString(), source, mode);
    }

    Receipt run(SpecialistRuntime runtime, Key key, String command, String text, String expected) {
        var receipt = runtime.submit(key,command,text);
        var result = runtime.await(key,receipt).block(Duration.ofSeconds(10));
        assertNotNull(result);
        assertEquals(expected,result.status(),result.error());
        return receipt;
    }

    @Test void webDiscoveryDoesNotExposeInstructionsOrAuthorization() throws Exception {
        var handler = new com.beyondzy.demo.web.agent.SpecialistController(catalog);
        var auth = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                new com.beyondzy.demo.contract.AuthPrincipal(11, 1, "test", "test"), null, List.of());
        var web = WebTestClient.bindToController(handler)
                .controllerAdvice(new com.beyondzy.demo.handler.skill.SkillExceptionHandler())
                .webFilter((e,c) -> c.filter(e).contextWrite(
                        ReactiveSecurityContextHolder.withAuthentication(auth)))
                .build();
        web.get().uri("/api/admin/specialists").exchange().expectStatus().isForbidden();
        var body = web.get().uri("/api/specialists").exchange().expectStatus().isOk()
                .expectBody(String.class).returnResult().getResponseBody();
        var summaries = new com.fasterxml.jackson.databind.ObjectMapper().readTree(body);
        assertEquals(2, summaries.size());
        for (var summary : summaries) {
            var fields = new HashSet<String>();
            summary.fieldNames().forEachRemaining(fields::add);
            assertEquals(Set.of("agentId","title","responsibility","limits","delivery"),fields);
        }
        var request = new com.beyondzy.demo.web.agent.req.PublishSpecialistRequest(1L,role("会议岗",true));
        web.put().uri("/api/admin/specialists/meeting").bodyValue(request).exchange().expectStatus().isForbidden();
        users.findById(11).setIsAdmin(UserBean.ADMINISTRATOR);
        when(mapper.publish(any())).thenReturn(1);
        web.put().uri("/api/admin/specialists/meeting").bodyValue(request).exchange().expectStatus().isOk();
        verify(mapper).publish(argThat(v -> v.publishedBy()==11 && v.revision()==2));
        web.put().uri("/api/admin/specialists/session-chat").bodyValue(request).exchange().expectStatus().isBadRequest();
    }

    @Test void publicationRequiresBothReleaseAndInitialBindings() {
        users.findById(11).setIsAdmin(UserBean.ADMINISTRATOR);
        var definition = role("其他", false);
        when(mapper.publish(any())).thenReturn(0, 1);
        assertThrows(IllegalStateException.class, () -> catalog.publish(11, "other", 0, definition));
        verify(mapper, never()).initBindings(anyString());
        when(mapper.initBindings("other")).thenReturn(0, 1);
        assertThrows(IllegalStateException.class, () -> catalog.publish(11, "other", 0, definition));
        assertEquals(1, catalog.publish(11, "other", 0, definition).revision());
    }

    @Test void discoveryAndIsolation() {
        assertEquals(2,catalog.available(11).size());
        assertEquals(2,catalog.available(12).size());
        assertTrue(catalog.available(13).isEmpty());
        assertThrows(SkillException.class, () -> catalog.publish(11,"other",0,role("其他",false)));
        try (var runtime = open()) {
            assertTrue(runtime.interactions(analysis).isEmpty());
            assertTrue(works.isEmpty());
            assertThrows(RuntimeException.class, () -> runtime.submit(new Key(11,"hidden","analysis"),"job","资料"));
            assertThrows(SkillException.class, () -> runtime.submit(new Key(13,"root","meeting"),"job","资料"));
            var first = run(runtime,analysis,"first","第一份资料","completed");
            assertFalse(toolLists.getFirst().contains("room_reserve"));
            assertFalse(toolLists.getFirst().contains("wait_async_results"));
            assertEquals("已核对", runtime.output(analysis,first).text());
            assertTrue(prompts.getFirst().contains("分析岗"));
            assertEquals(first.workId(),run(runtime,analysis,"second","接着核对","completed").workId());
            assertTrue(prompts.getLast().contains("第一份资料"));
            release("analysis",2, role("新版分析员",false));
            runtime.submit(analysis,"first","第一份资料");
            assertEquals(2,prompts.size());
            assertThrows(IllegalStateException.class, () -> runtime.submit(analysis,"first","改过内容"));
            run(runtime,analysis,"third","下一轮","completed");
            assertTrue(prompts.getLast().contains("新版分析员"));
            var other = run(runtime,new Key(12,"root","analysis"),"first","其他员工","completed");
            assertNotEquals(first.workId(),other.workId());
            assertFalse(prompts.getLast().contains("第一份资料"));
        }
    }

    @Test void approvalSurvivesReopenAndCanOnlyReturnToOriginalWork() throws Exception {
        Pending pending;
        try (var runtime = open()) {
            var ticket = run(runtime,meeting,"job","订会","suspended");
            assertTrue(toolLists.getFirst().contains("room_reserve"));
            assertEquals(0,writes.get());
            pending = new Pending(ticket.workId(),ticket.command().turnId(),"book-1");
            run(runtime,analysis,"job","报表","completed");
        }
        try (var runtime = open()) {
            assertThrows(SkillException.class, () -> runtime.answer(analysis,pending,"approve",null));
            assertThrows(SkillException.class, () -> runtime.answer(meeting,
                    new Pending(pending.workId(),"wrong","book-1"),"approve",null));
            var approved = runtime.answer(meeting,pending,"approve",null);
            assertTrue(approved.created());
            var wrong = new com.beyondzy.demo.session.HitlService.AnswerReceipt(false, approved.requestId(),
                    "another-command", approved.turnId(), approved.runId(), approved.status());
            assertThrows(SkillException.class, () -> runtime.awaitAnswer(meeting, pending, wrong));
            assertThrows(SkillException.class, () -> runtime.awaitAnswer(analysis, pending, approved));
            assertEquals("completed",runtime.awaitAnswer(meeting,pending,approved).block(Duration.ofSeconds(10)).status());
            assertEquals(1,writes.get());
            assertFalse(runtime.answer(meeting,pending,"approve",null).created());
            assertThrows(IllegalStateException.class, () -> runtime.answer(meeting,pending,"reject",null));
            assertEquals(1,writes.get());
        }
    }

    @Test void changedToolDefinitionBlocksOldApprovalAfterRestart() {
        Pending pending;
        try (var runtime = open()) {
            var job = run(runtime,meeting,"old","订会","suspended");
            pending = new Pending(job.workId(),job.command().turnId(),"book-1");
        }
        var changed = mock(McpServer.class);
        when(changed.id()).thenReturn("fixture");
        var replacement = new McpBoundTool(changed,"room_reserve",
                new McpToolDefinition("room.reserve","预约并通知",Map.of("type","object"),true));
        when(chat.mountedTools()).thenReturn(List.of(replacement));
        try (var runtime = open()) {
            assertThrows(IllegalStateException.class, () -> runtime.answer(meeting,pending,"approve",null));
            assertEquals(0,writes.get());
        }
    }

    @Test void changedReleaseBlocksOldApprovalButAllowsCancellation() {
        try (var runtime = open()) {
            var job = run(runtime,meeting,"old","订会","suspended");
            var pending = new Pending(job.workId(),job.command().turnId(),"book-1");
            release("meeting",2,role("新岗位",false));
            assertThrows(IllegalStateException.class, () -> runtime.answer(meeting,pending,"approve",null));
            assertEquals("cancelled",runtime.cancel(meeting,pending).get("status"));
            assertEquals(0,writes.get());
        }
    }

    @Test void onlySuccessfullyLoadedSkillExposesItsToolAndResumes() throws Exception {
        var d = role("会议技能岗",false);
        release("meeting", 2, new Specialist(d.title(),d.responsibility(),d.limits(),d.delivery(),d.instructions(),
                true,d.audience(),List.of(new Specialist.Tool("fixture","room.reserve",null,false)),Set.of()));
        var skill = new com.beyondzy.demo.domain.skill.SkillBean();
        skill.setId(5L);
        skill.setName("booking");
        skill.setVersionId(9L);
        skill.setStatus("0");
        var published = new com.beyondzy.demo.domain.skill.SkillVersionBean();
        published.setId(9L);
        published.setSkillId(5L);
        published.setSkillName("booking");
        published.setDescription("会议");
        published.setState("PUBLISHED");
        published.setSkillContent("查询并申请会议室");
        when(visibility.namesFor("meeting","11")).thenReturn(List.of("booking"));
        when(visibility.visibleTo(any(),eq(11L))).thenReturn(true);
        when(bindings.listBound("meeting")).thenReturn(List.of(skill));
        when(versions.listByIds(List.of(9L))).thenReturn(List.of(published));
        when(permissions.forTool("fixture","room.reserve","meeting")).thenReturn(List.of(skill));
        try (var runtime = open()) {
            var job = run(runtime,meeting,"load","加载技能后订会","suspended");
            assertFalse(toolLists.getFirst().contains("room_reserve"));
            assertTrue(toolLists.getLast().contains("room_reserve"));
            var pending = new Pending(job.workId(),job.command().turnId(),"book-1");
            var approved = runtime.answer(meeting,pending,"approve",null);
            assertEquals("completed",runtime.awaitAnswer(meeting,pending,approved).block(Duration.ofSeconds(10)).status());
            assertEquals(1,writes.get());
            var output = runtime.output(meeting,job);
            assertEquals("已核对",output.text());
            assertTrue(output.evidence().stream().anyMatch(e -> "book-1".equals(e.toolCallId())
                    && e.state()==ToolResultState.SUCCESS));
        }
    }

    @Test void choiceAndWriteApprovalAreSeparateEvenAfterRecovery() throws Exception {
        Receipt job;
        try (var runtime = open()) {
            job = run(runtime,meeting,"pick","选择时段后订会","suspended");
        }
        when(mapper.page("")).thenReturn(List.copyOf(works.values()));
        try (var runtime = open()) {
            runtime.recover();
            var pick = new Pending(job.workId(),job.command().turnId(),"pick-1");
            assertTrue(runtime.interactions(meeting).get("pick-1").hitl().canRespond());
            assertThrows(IllegalArgumentException.class, () -> runtime.choose(meeting,pick,"bad",null));
            var chosen = runtime.choose(meeting,pick,"am",null);
            assertTrue(chosen.created());
            assertEquals("suspended",runtime.awaitAnswer(meeting,pick,chosen).block(Duration.ofSeconds(10)).status());
            assertTrue(runtime.interactions(meeting).get("book-1").hitl().canRespond());
            assertEquals(0,writes.get());
            var approval = new Pending(job.workId(),job.command().turnId(),"book-1");
            assertThrows(IllegalArgumentException.class, () -> runtime.choose(meeting,approval,"am",null));
            assertThrows(IllegalStateException.class, () -> runtime.cancel(meeting,pick));
            runtime.cancel(meeting,approval);
            assertEquals("selected",runtime.interactions(meeting).get("pick-1").hitl().interactionStatus());
            assertEquals("cancelled",runtime.interactions(meeting).get("book-1").hitl().interactionStatus());
            assertEquals(0,writes.get());
        }
    }

    @Test void cancellationLetsNextCommandRunWithoutResendingOldTool() {
        try (var runtime = open()) {
            var job = run(runtime,meeting,"old","订会","suspended");
            var next = runtime.submit(meeting,"new","查询空闲时段");
            assertEquals("queued",next.command().status());
            runtime.cancel(meeting,new Pending(job.workId(),job.command().turnId(),"book-1"));
            assertEquals("completed",runtime.await(meeting,next).block(Duration.ofSeconds(10)).status());
            assertEquals(0,writes.get());
        }
    }

    private static Map<String,Object> brief(String agent, boolean operation) {
        return Map.of("agentId",agent, "title","复盘和周会","goal",agent.equals("meeting") ? "订会" : "核对数据",
                "constraints","不向参会人发送报告","materials","指定时段","delivery","交回结果和依据","operation",operation);
    }

    private WorkCoordinator coordinator(SpecialistRuntime runtime) {
        return new WorkCoordinator(mapper,catalog,directory,()->runtime);
    }

    @Test void fixedReferenceRechecksSourceVisibilityOwnerAndVersionAfterReopen() {
        String reference;
        try (var runtime=open()) {
            var service=coordinator(runtime);
            service.delegate(11,"root","one","a",brief("analysis",false)).block(Duration.ofSeconds(12));
            reference=service.view(11,"root").tasks().getFirst().entries().getFirst().reference();
            assertNotNull(reference);
            service.delegate(11,"root","two","b",brief("analysis",false)).block(Duration.ofSeconds(12));
            assertNotEquals(reference,service.view(11,"root").tasks().getFirst().entries().getFirst().reference());
            service.delegate(11,"root","three","c",brief("meeting",true)).block(Duration.ofSeconds(12));
            assertNull(service.view(11,"root").tasks().getFirst().entries().getFirst().reference());
        }
        try (var runtime=open()) {
            var service=coordinator(runtime);
            assertTrue(service.material(11,"new",reference).contains("已核对"));
            assertThrows(IllegalArgumentException.class,()->service.material(12,"new",reference));
            assertThrows(IllegalArgumentException.class,()->service.material(11,"root",reference));
            assertThrows(IllegalArgumentException.class,()->service.material(11,"new",reference.substring(0,37)+"0".repeat(64)));
            when(directory.registeredAndVisible(11L,"session-chat","root")).thenReturn(false);
            assertThrows(IllegalArgumentException.class,()->service.material(11,"new",reference));
            when(directory.registeredAndVisible(11L,"session-chat","root")).thenReturn(true);
            release("analysis",2,role("新版",false));
            assertThrows(IllegalArgumentException.class,()->service.material(11,"new",reference));
            assertEquals(0,writes.get());
        }
    }

    @Test void workViewReadsOneConsistentPrefixWhileExecutionKeepsAppending() {
        var work = new Work(UUID.randomUUID().toString(),11,"root","meeting");
        works.put(work.workId(),work);
        var runtime = mock(SpecialistRuntime.class);
        var session = mock(io.agentscope.harness.agent.session.AgentSession.class);
        var log = mock(io.agentscope.core.session.SessionLog.class);
        var inbox = mock(io.agentscope.core.session.SessionLog.class);
        when(runtime.owned(meeting,work.workId())).thenReturn(session);
        when(session.log()).thenReturn(log);
        when(log.inbox()).thenReturn(inbox);
        var writer = new AtomicInteger();
        when(log.head()).thenAnswer(c -> new io.agentscope.core.session.SessionLog.Head(
                writer.incrementAndGet(),1,"run",Long.MAX_VALUE,"commit"));
        // 第一次采样恰好有新答复入队，第二次采样期间只有执行日志增长。
        when(inbox.head()).thenReturn(new io.agentscope.core.session.SessionLog.Head(0,0,null,0,null),
                new io.agentscope.core.session.SessionLog.Head(1,0,null,0,null));
        when(log.scan(0,2)).thenReturn(List.of());
        when(inbox.scan(0,1)).thenReturn(List.of());
        var view = new WorkBoard(mapper,catalog,directory,()->runtime).read(11,"root");
        assertTrue(view.tasks().isEmpty());
        verify(log).scan(0,2);
        verify(inbox).scan(0,1);
        verify(log,never()).scan(0,1);
        verify(session,never()).start();
    }

    @Test void workViewResumesAfterReopenAndOnlyRoutesOriginalRequest() throws Exception {
        WorkBoard.Entry meetingJob;
        try (var runtime=open()) {
            var service=coordinator(runtime);
            assertTrue(service.view(11,"root").tasks().isEmpty());
            service.delegate(11,"root","main-1","c1",brief("meeting",true)).block(Duration.ofSeconds(12));
            service.delegate(11,"root","main-1","c2",brief("analysis",false)).block(Duration.ofSeconds(12));
            service.delegate(11,"root","main-1","other-id",brief("analysis",false)).block(Duration.ofSeconds(12));
            var view=service.view(11,"root");
            assertEquals(1,view.tasks().size());
            var task=view.tasks().getFirst();
            assertEquals("waiting",task.status());
            assertEquals(2,task.entries().size());
            assertTrue(task.entries().stream().anyMatch(e -> e.status().equals("returned") && e.agentId().equals("analysis")));
            meetingJob=task.entries().stream().filter(e->e.agentId().equals("meeting")).findFirst().orElseThrow();
            assertTrue(meetingJob.todos().getFirst().canRespond());
            assertEquals(0,writes.get());
            assertTrue(service.view(12,"root").tasks().isEmpty());
            assertFalse(service.review(11,"root",null).contains(meetingJob.workId()));
            assertThrows(RuntimeException.class,()->service.view(11,"hidden"));
        }
        try (var runtime=open()) {
            var service=coordinator(runtime);
            var handler=new com.beyondzy.demo.web.agent.WorkController(service);
            var auth=new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                    new com.beyondzy.demo.contract.AuthPrincipal(11,1,"test","test"),null,List.of());
            var client=WebTestClient.bindToController(handler)
                    .controllerAdvice(new com.beyondzy.demo.handler.skill.SkillExceptionHandler())
                    .webFilter((e,c) -> c.filter(e).contextWrite(ReactiveSecurityContextHolder.withAuthentication(auth))).build();
            String path="/api/sessions/root/work";
            var body=client.get().uri(path).exchange().expectStatus().isOk().expectBody(String.class)
                    .returnResult().getResponseBody();
            assertTrue(body.contains("book-1") && body.contains("operationName"));
            var invalid=new com.beyondzy.demo.web.agent.req.WorkDecision("analysis",meetingJob.workId(),
                    meetingJob.turnId(),"book-1","approve",null,null,null);
            client.post().uri(path+"/decision").bodyValue(invalid).exchange().expectStatus().isForbidden();
            var answer=new com.beyondzy.demo.web.agent.req.WorkDecision("meeting",meetingJob.workId(),
                    meetingJob.turnId(),"book-1","approve",null,null,null);
            client.post().uri(path+"/decision").bodyValue(answer).exchange().expectStatus().isAccepted();
            var pending=new Pending(meetingJob.workId(),meetingJob.turnId(),"book-1");
            var existing=runtime.answer(meeting,pending,"approve",null);
            assertFalse(existing.created());
            runtime.awaitAnswer(meeting,pending,existing).block(Duration.ofSeconds(10));
            assertEquals(1,writes.get());
            assertTrue(service.view(11,"root").tasks().getFirst().entries().stream()
                    .anyMatch(e -> "verify".equals(e.status()) && e.todos().isEmpty() && !e.evidence().isEmpty()));
            when(org.employees(11L)).thenReturn(List.of());
            assertTrue(service.view(11,"root").tasks().isEmpty());
            assertEquals(2,service.view(11,"root").unavailable());
        }
    }

    @Test void realMainHarnessDiscoversDelegatesAndCollectsWithoutSendingTheWholeChat() throws Exception {
        var received=new CopyOnWriteArrayList<String>();
        var afterDelegation=new CopyOnWriteArrayList<String>();
        var model=new Model() {
            public String getModelName() {return "main-test";}
            public Flux<ChatResponse> stream(List<Msg> msgs,List<ToolSchema> tools,GenerateOptions options) {
                if (tools.stream().noneMatch(t -> t.getName().equals("delegate_work")))
                    return Flux.just(ChatResponse.builder().id("title").content(List.of(TextBlock.builder().text("标题").build())).finishReason("stop").build());
                var results=msgs.stream().flatMap(m -> m.getContentBlocks(ToolResultBlock.class).stream()).toList();
                if (!results.isEmpty()) {
                    afterDelegation.addAll(tools.stream().map(ToolSchema::getName).toList());
                    received.add(SkillJson.write(results.getLast().getOutput()));
                }
                var args=brief("analysis",false);
                ContentBlock block=results.isEmpty() ? ToolUseBlock.builder().name("delegate_work").id("call-01")
                        .input(args).content(SkillJson.write(args)).build() : TextBlock.builder().text("已收到分析结果").build();
                return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString()).content(List.of(block))
                        .finishReason(results.isEmpty()?"tool_calls":"stop").build());
            }
        };
        try (var runtime=open();var db=new com.beyondzy.demo.support.ChatTestDatabase();
             var main=db.sessionsWithDirectory(workspace.resolve("main"),model,List.of(),
                     com.beyondzy.demo.support.ChatTestDatabase.openUiPolicy(),
                     List.of(new com.beyondzy.demo.config.chat.DelegationTools(coordinator(runtime))))) {
            var submitted=com.beyondzy.demo.contract.UserContext.call("11",()->main.submit("root","start","主会话私有内容，请分析"));
            for (int i=0;i<300;i++) {
                var state=com.beyondzy.demo.contract.UserContext.call("11",()->main.task("root",submitted.commandId()));
                if (state.settled()) {assertEquals("completed",state.status(),state.error());break;}
                Thread.sleep(50);
            }
            assertFalse(received.isEmpty(),"主会话未收到委派结果");
            assertTrue(afterDelegation.contains("review_work"));
            assertFalse(afterDelegation.contains("wait_async_results"),"协作任务不能按异步工具任务等待");
            assertTrue(received.getFirst().contains("returned"),received.toString());
            assertTrue(prompts.getFirst().contains("不向参会人发送报告"));
            assertFalse(prompts.getFirst().contains("主会话私有内容"));
            assertFalse(toolLists.getFirst().contains("delegate_work"));
        }
    }

    @Test void ordinaryGapSurvivesTopicChangeAndIsContinuedOnTheSameTask() {
        try (var runtime=open()) {
            var service=coordinator(runtime);
            var args=new HashMap<>(brief("analysis",false));
            args.put("goal","核对数据，缺统计口径");
            service.delegate(11,"root","one","call",args).block(Duration.ofSeconds(10));
            var first=service.view(11,"root").tasks().getFirst();
            assertEquals("waiting",first.status());
            assertEquals("needs_input",first.entries().getFirst().status());
            service.delegate(11,"root","two","call",brief("analysis",false)).block(Duration.ofSeconds(10));
            assertEquals(2,service.view(11,"root").tasks().size());
            args.put("taskId",first.taskId());
            args.put("follows",first.entries().getFirst().id());
            args.put("materials","按确认收入");
            assertThrows(SkillException.class,()->service.delegate(12,"root","three","call",args).block());
            service.delegate(11,"root","three","call",args).block(Duration.ofSeconds(10));
            var continued=service.view(11,"root").tasks().stream().filter(t->t.taskId().equals(first.taskId())).findFirst().orElseThrow();
            assertEquals(2,continued.entries().size());
            assertEquals("returned",continued.status());
            assertThrows(IllegalArgumentException.class,()->service.delegate(11,"root","four","call",args).block());
        }
    }

    @Test void readOnlyAssignmentCannotInvokeWriteEvenWhenModelGuessesTheTool() {
        try (var runtime=open()) {
            var service=coordinator(runtime);
            service.delegate(11,"root","one","call",brief("meeting",false)).block(Duration.ofSeconds(10));
            assertFalse(toolLists.getFirst().contains("room_reserve"));
            assertEquals(0,writes.get());
            var entry=service.view(11,"root").tasks().getFirst().entries().getFirst();
            assertTrue(entry.todos().isEmpty());
            assertNotEquals("returned",entry.status());
        }
    }

    @Test void revokedWhilePending() {
        try (var runtime = open()) {
            var job = run(runtime,meeting,"A","订会","suspended");
            when(org.employees(11L)).thenReturn(List.of());
            assertThrows(SkillException.class, () -> runtime.answer(meeting,
                    new Pending(job.workId(),job.command().turnId(),"book-1"),"approve",null));
            assertEquals(0,writes.get());
        }
    }
}
