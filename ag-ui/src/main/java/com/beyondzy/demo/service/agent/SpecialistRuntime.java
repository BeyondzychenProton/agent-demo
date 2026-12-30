package com.beyondzy.demo.service.agent;

import com.beyondzy.demo.config.chat.ApprovalPresentationMiddleware;
import com.beyondzy.demo.config.skill.*;
import com.beyondzy.demo.mapper.agent.SpecialistMapper;
import com.beyondzy.demo.mapper.agent.SpecialistMapper.Work;
import com.beyondzy.demo.mapper.permission.PermissionStateMapper;
import com.beyondzy.demo.mcp.McpBoundTool;
import com.beyondzy.demo.service.session.AgentSessionService;
import com.beyondzy.demo.service.skill.SkillVisibilityService;
import com.beyondzy.demo.session.*;
import com.beyondzy.demo.tools.ClockTools;
import com.beyondzy.demo.tools.UserChoiceTools;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.*;
import io.agentscope.core.model.Model;
import io.agentscope.core.permission.*;
import io.agentscope.core.session.*;
import io.agentscope.core.skill.SkillFilter;
import io.agentscope.core.skill.repository.AgentSkillRepository;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.session.AgentSession;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/** 供服务端协调器使用。工作会话不加入聊天目录，不提供按客户端传入的工作 ID 执行的入口。 */
@Service
@ConditionalOnProperty(name = "chat.specialists.enabled", havingValue = "true")
public class SpecialistRuntime implements AutoCloseable {
    public record Key(long user, String root, String agent) {}
    public record Receipt(String workId, AgentSession.Task command) {}
    public record Pending(String workId, String turnId, String requestId) {}
    public record Evidence(String toolCallId, String tool, ToolResultState state, long seq) {}
    public record Output(String turnId, String text, List<Evidence> evidence) {}

    private final SpecialistMapper mapper;
    private final SpecialistJournal journal;
    private final SpecialistCatalog catalog;
    private final AgentSessionService directory;
    private final PermissionStateMapper permissions;
    private final SkillVisibilityService visibility;
    private final VersionedSkillRepository skills;
    private final Model model;
    private final List<McpBoundTool> mounted;
    private final Path workspace;
    private final HitlService hitl = new HitlService();
    private final Map<String, HarnessAgent> agents = new ConcurrentHashMap<>();
    private boolean closed;

    public SpecialistRuntime(SpecialistMapper mapper, SpecialistCatalog catalog, AgentSessionService directory,
            PermissionStateMapper permissions, SkillVisibilityService visibility, AgentSkillRepository skills,
            ChatSessions chat, @Value("${chat.workspace}") String workspace, javax.sql.DataSource source,
            @Value("${chat.specialists.journal:local}") String mode) {
        this.mapper = mapper;
        this.journal = new SpecialistJournal(mapper, source, mode);
        this.catalog = catalog;
        this.directory = directory;
        this.permissions = permissions;
        this.visibility = visibility;
        this.skills = (VersionedSkillRepository) skills;
        this.model = chat.model();
        this.mounted = chat.mountedTools();
        this.workspace = Path.of(workspace).toAbsolutePath().normalize().resolve(".specialists");
    }

    private SpecialistCatalog.Access check(Key key) {
        SessionAccess.requireRegistered(directory, SkillJdbc.SESSION_AGENT, key.root(), Long.toString(key.user()));
        return catalog.require(key.user(), key.agent());
    }

    private Work find(Key key) {
        return mapper.find(key.user(), key.root(), key.agent());
    }

    /** 同一工作会话串行接收。重复提交必须重用原始快照，不能用发布后的版本重新构造命令。 */
    public Receipt submit(Key key, String commandId, String goal) {
        return submit(key, commandId, goal, null);
    }

    Receipt submit(Key key, String commandId, String goal, Assignment assignment) {
        if (commandId == null || !commandId.matches("[a-zA-Z0-9_-]{1,100}")
                || goal == null || goal.isBlank() || goal.length() > 20000)
            throw new IllegalArgumentException("无效的岗位命令");
        check(key);
        if (find(key) == null) journal.register(new Work(UUID.randomUUID().toString(), key.user(), key.root(), key.agent()));
        var work = Objects.requireNonNull(find(key));
        var session = session(work);
        var receipt = accept(work.workId(), () -> {
            var access = check(key);
            String request = "job-" + commandId;
            var inbox = session.log().inbox();
            for (var e : inbox.scan(0, inbox.head().seq())) {
                if (!"inbox/accepted".equals(e.type())) continue;
                var prior = e.payload(SessionInbox.Command.class);
                if (!"submit".equals(prior.kind())) continue;
                var original = prior.messages().getFirst();
                var accepted = Assignment.read(original);
                if (!request.equals(prior.id())) {
                    // 同轮重复生成不同工具调用 ID 时，完全相同的约定仍然只接收一次。
                    if (assignment != null && assignment.equals(accepted))
                        return new Receipt(work.workId(), session.task(prior.id()));
                    if (assignment != null && accepted != null && assignment.follows() != null
                            && assignment.follows().equals(accepted.follows()))
                        throw new IllegalStateException("已接收该委派的补充资料");
                    continue;
                }
                if (!Objects.equals(assignment, accepted) || !goal.equals(original.getTextContent()))
                    throw new IllegalStateException("命令标识已用于不同委派内容");
                return new Receipt(work.workId(), session.task(request));
            }
            var snapshot = skills.capture(key.agent(), Long.toString(key.user()));
            var metadata = new LinkedHashMap<String,Object>();
            metadata.put(SpecialistPolicy.REVISION, access.version().revision());
            metadata.put(VersionedSkillRepository.TURN_PINS, VersionedSkillRepository.freeze(snapshot));
            if (assignment != null) metadata.put(Assignment.TAG, assignment.json());
            var message = Msg.builder().id("request:" + request).role(MsgRole.USER).metadata(metadata)
                    .content(TextBlock.builder().text(goal).build()).build();
            return new Receipt(work.workId(), session.submit(request, List.of(message)));
        });
        // SDK 的首轮调度可能在事务提交前看到空 Inbox 并退出。提交后再唤醒同一调度器。
        if (journal.shared() && "queued".equals(receipt.command().status())) session.start();
        return receipt;
    }

    /** 等待命令到达暂停或终态，调用方仍需检查待办和工具回执。 */
    public Mono<AgentSession.Task> await(Key key, Receipt receipt) {
        var session = owned(key, receipt.workId());
        return session.await(command(session, receipt.command().commandId(), receipt.command().turnId()));
    }

    /** 答复产生独立的 Inbox 命令。等待它才能区分继续挂起、失败及完成，不能重复等待首次提交。 */
    public Mono<AgentSession.Task> awaitAnswer(Key key, Pending pending, HitlService.AnswerReceipt answer) {
        var session = owned(key, pending.workId());
        if (!pending.requestId().equals(answer.requestId()) || !pending.turnId().equals(answer.turnId())
                || answer.commandId() == null) throw SpecialistCatalog.denied();
        // 只核对已受理命令与原请求的绑定。后续执行会持续追加日志，等待无需读取实时按钮状态。
        // 先固定 Inbox 前缀，再读取已包含原请求的执行记录，沿用审批投影排除被拒绝的命令。
        var log = session.log();
        var inbox = log.inbox();
        List<SessionEvent> inputs = new ArrayList<>(), facts = new ArrayList<>();
        inbox.scan(0, inbox.head().seq()).forEach(inputs::add);
        log.scan(0, log.head().seq()).forEach(facts::add);
        var interaction = HitlService.project(facts, inputs).get(pending.requestId());
        if (interaction == null || !pending.turnId().equals(interaction.turnId())
                || !answer.commandId().equals(interaction.hitl().commandId())) throw SpecialistCatalog.denied();
        return session.await(command(session, answer.commandId(), pending.turnId()));
    }

    private static AgentSession.Task command(AgentSession session, String id, String turnId) {
        var task = session.task(id);
        if (task == null || !Objects.equals(task.turnId(), turnId)) throw SpecialistCatalog.denied();
        return task;
    }

    /** 只读取指定工作会话、指定轮次的交付与证据位置。工具成功不等于业务已生效。 */
    public Output output(Key key, Receipt receipt) {
        var session = owned(key, receipt.workId());
        var original = command(session, receipt.command().commandId(), receipt.command().turnId());
        var log = session.log();
        List<SessionEvent> events = new ArrayList<>();
        for (var e : log.scan(0, log.head().seq())) if (original.turnId().equals(e.turnId())) events.add(e);
        return output(original.turnId(), events);
    }

    static Output output(String turnId, List<SessionEvent> events) {
        List<Evidence> evidence = new ArrayList<>();
        String text = null;
        for (var e : events) {
            if (WorkReceipts.END.equals(e.type())) {
                evidence.add(new Evidence(e.eventId(),"calendar.verify",
                        Boolean.TRUE.equals(e.data().get("verified")) ? ToolResultState.SUCCESS : ToolResultState.ERROR,e.seq()));
            }
            if (e.data().get("message") == null) continue;
            if ("turn/output".equals(e.type()) && "completed".equals(e.data().get("status"))) {
                var message = com.beyondzy.demo.support.Payloads.message(e.data().get("message"));
                if (message.getRole() == MsgRole.ASSISTANT && !message.hasContentBlocks(ToolUseBlock.class))
                    text = message.getTextContent();
            } else if ("tool/result".equals(e.type())) {
                var message = com.beyondzy.demo.support.Payloads.message(e.data().get("message"));
                for (var result : message.getContentBlocks(ToolResultBlock.class))
                    evidence.add(new Evidence(result.getId(), result.getName(), result.getState(), e.seq()));
            }
        }
        return new Output(turnId, text, List.copyOf(evidence));
    }

    public Map<String, HitlService.Interaction> interactions(Key key) {
        check(key);
        var work = find(key);
        return work == null ? Map.of() : hitl.interactions(session(work));
    }

    public HitlService.AnswerReceipt answer(Key key, Pending pending, String decision, String reason) {
        var session = request(key, pending);
        var receipt = accept(pending.workId(), () -> answer(key, pending, decision, reason, session));
        if (journal.shared() && receipt.created()) session.start();
        return receipt;
    }

    private <T> T accept(String workId, java.util.function.Supplier<T> command) {
        return hitl.coordinated(workId, () -> journal.accept(workId, command));
    }

    private HitlService.AnswerReceipt answer(Key key, Pending pending, String decision, String reason, AgentSession session) {
        var original = hitl.interactions(session).get(pending.requestId());
        if ("approve".equals(decision) && original.hitl().decision() == null) {
            verifyRevision(key, session, pending);
            var snapshot = WorkReceipts.approval(original);
            var tool = mounted.stream().filter(t -> t.getName().equals(original.call().getName())).findFirst();
            if (snapshot == null || tool.isEmpty() || !tool.get().approvalIdentity().equals(snapshot.toolIdentity()))
                throw new IllegalStateException("工具身份已变化，请取消原操作后重新申请");
            if (snapshot.approvalBlocked()) throw new IllegalStateException("关键资料不足，请补齐后重新申请");
        }
        return hitl.answer(session, pending.requestId(), decision, reason);
    }

    public HitlService.AnswerReceipt choose(Key key, Pending pending, String option, String otherText) {
        var session = request(key, pending);
        var receipt = accept(pending.workId(), () -> {
            verifyRevision(key, session, pending);
            return hitl.choose(session, pending.requestId(), option, otherText);
        });
        if (journal.shared() && receipt.created()) session.start();
        return receipt;
    }

    private void verifyRevision(Key key, AgentSession session, Pending pending) {
        long live = check(key).version().revision();
        var inbox = session.log().inbox();
        for (var e : inbox.scan(0, inbox.head().seq())) {
            if (!"inbox/accepted".equals(e.type())) continue;
            var command = e.payload(SessionInbox.Command.class);
            if ("submit".equals(command.kind()) && pending.turnId().equals(command.turnId())
                    && command.messages().getFirst().getMetadata().get(SpecialistPolicy.REVISION) instanceof Number n
                    && n.longValue() == live) return;
        }
        throw new IllegalStateException("岗位版本已变化，请取消旧请求并重新核对");
    }

    public Map<String, String> cancel(Key key, Pending pending) {
        var session = request(key, pending);
        var result = accept(pending.workId(), () -> hitl.cancel(session, pending.turnId(), pending.requestId()));
        startQueued(session);
        return result;
    }

    private static void startQueued(AgentSession session) {
        if (session.tasks().stream().anyMatch(t -> "queued".equals(t.status()))) session.start();
    }

    private AgentSession request(Key key, Pending pending) {
        var session = owned(key, pending.workId());
        var original = hitl.interactions(session).get(pending.requestId());
        if (original == null || !original.turnId().equals(pending.turnId())) throw SpecialistCatalog.denied();
        return session;
    }

    AgentSession owned(Key key, String workId) {
        check(key);
        var work = find(key);
        if (work == null || !work.workId().equals(workId)) throw SpecialistCatalog.denied();
        return session(work);
    }

    private AgentSession session(Work work) {
        journal.requireStore(work.workId());
        return open(work);
    }

    private synchronized AgentSession open(Work work) {
        if (closed) throw new IllegalStateException("岗位运行服务已关闭");
        return agents.computeIfAbsent(work.agentId(), this::build).session(RuntimeContext.builder()
                .userId(Long.toString(work.userId())).sessionId(work.workId()).build());
    }

    private HarnessAgent build(String id) {
        var policy = new SpecialistPolicy(id, catalog, mapper, directory, permissions, visibility,
                mounted, ctx -> agents.get(id).sessionLog(ctx));
        var toolkit = new Toolkit();
        toolkit.registerTool(new ClockTools());
        toolkit.registerTool(new UserChoiceTools());
        var tools = mounted.stream().map(t -> t.forSpecialist(policy)).toList();
        tools.forEach(toolkit::registerAgentTool);
        String retrieval = tools.stream().filter(McpBoundTool::isKnowledgeRetrieval)
                .map(McpBoundTool::getName).findFirst().orElse(null);
        var rules = PermissionContextState.builder();
        for (String name : List.of("get_current_time", UserChoiceTools.NAME))
            rules.addAllowRule(name, new PermissionRule(name, null, PermissionBehavior.ALLOW, "本地交互"));
        // 只复用模型客户端、技能仓库和已发现的 MCP 定义。岗位不继承文件、Shell 或二次委派能力。
        var builder = HarnessAgent.builder().agentId(id).name(id).model(model).workspace(workspace.resolve(id));
        if (journal.shared()) builder.sessionLogStore(journal);
        return builder
                .toolkit(toolkit).permissionContext(rules.build())
                .sysPrompt("你是海卓大脑的专业岗位，向主助手交付工作结果。")
                .middleware(policy)
                .middleware(new SkillTurnMiddleware(id, visibility, skills, policy::metadata, retrieval,
                        policy::facts, skill -> true))
                .middleware(new ApprovalPresentationMiddleware(tools, ctx -> {
                    SessionRecorder.from(ctx).flushNow();
                    return policy.facts(ctx);
                }))
                .skillRepository(skills).skillFilter(SkillFilter.none())
                .disableShellTool().disableFilesystemTools().disableWebTools()
                .disableSubagents().disableDynamicSubagents().disableDefaultWorkspaceSkills()
                .disableMemoryTools().disableMemoryHooks().disableToolsConfig()
                .disableWorkspaceContext().disableAtPathExpansion().enableAgentTracingLog(false)
                .maxIters(16).build();
    }

    /** 恢复仅启动 SDK 已接受的队列。历史读取、未知结果和已中断命令均不产生新提交。 */
    @EventListener(ApplicationReadyEvent.class)
    public void recover() {
        String after = "";
        while (true) {
            var page = mapper.page(after);
            if (page.isEmpty()) return;
            for (var work : page) {
                after = work.workId();
                try {
                    check(new Key(work.userId(), work.rootId(), work.agentId()));
                    var session = session(work);
                    startQueued(session);
                } catch (RuntimeException failure) {
                    org.slf4j.LoggerFactory.getLogger(getClass()).warn("岗位会话暂不恢复，原因 {}", failure.getClass().getSimpleName());
                }
            }
        }
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        agents.values().forEach(HarnessAgent::close);
        agents.clear();
    }
}
