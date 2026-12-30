package com.beyondzy.demo.service.agent;

import com.beyondzy.demo.config.skill.SkillTurn;
import com.beyondzy.demo.config.skill.VersionedSkillRepository;
import com.beyondzy.demo.domain.agent.Specialist;
import com.beyondzy.demo.mapper.agent.SpecialistMapper;
import com.beyondzy.demo.mapper.agent.SpecialistMapper.Work;
import com.beyondzy.demo.mapper.permission.PermissionStateMapper;
import com.beyondzy.demo.mcp.McpBoundTool;
import com.beyondzy.demo.mcp.McpGrant;
import com.beyondzy.demo.mcp.mantianxing.MeetingVerification;
import com.beyondzy.demo.service.agent.SpecialistCatalog.Access;
import com.beyondzy.demo.service.session.AgentSessionService;
import com.beyondzy.demo.service.skill.SkillVisibilityService;
import com.beyondzy.demo.session.SessionAccess;
import com.beyondzy.demo.config.skill.SkillJdbc;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.*;
import io.agentscope.core.middleware.*;
import io.agentscope.core.session.*;
import java.util.*;
import java.util.function.Function;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** 实例仅持有岗位标识。员工、版本和权限在执行时从服务端重新解析。 */
final class SpecialistPolicy implements MiddlewareBase, McpGrant.Factory {
    static final String REVISION = "specialist_revision";
    private static final Set<String> LOCAL = Set.of("get_current_time", "request_user_choice", "load_skill_through_path");
    private final String id;
    private final SpecialistCatalog catalog;
    private final SpecialistMapper mapper;
    private final AgentSessionService directory;
    private final PermissionStateMapper permissions;
    private final SkillVisibilityService visibility;
    private final Map<String, Map<String, String>> identities = new HashMap<>();
    private final Set<String> writes = new HashSet<>();
    private final McpBoundTool verifier;
    private final Function<RuntimeContext, SessionLog> logs;

    SpecialistPolicy(String id, SpecialistCatalog catalog, SpecialistMapper mapper,
                     AgentSessionService directory, PermissionStateMapper permissions,
                     SkillVisibilityService visibility, List<McpBoundTool> tools,
                     Function<RuntimeContext, SessionLog> logs) {
        this.id = id;
        this.catalog = catalog;
        this.mapper = mapper;
        this.directory = directory;
        this.permissions = permissions;
        this.visibility = visibility;
        this.logs = logs;
        var checks = tools.stream().filter(t -> !t.writes() && "calendar.verify".equals(t.sourceName())
                && "mantianxing".equals(t.approvalIdentity().get("serviceKey"))).toList();
        verifier = checks.size() == 1 ? checks.getFirst() : null;
        for (var tool : tools) {
            if (tool.writes()) writes.add(tool.getName());
            if (LOCAL.contains(tool.getName()) || identities.putIfAbsent(tool.getName(), tool.approvalIdentity()) != null)
                throw new IllegalStateException("岗位工具注册名冲突");
        }
    }

    Map<String, Object> metadata(RuntimeContext context) {
        var inbox = logs.apply(context).inbox();
        String turn = context.get(SessionRecorder.TURN_ID_KEY);
        for (var e : inbox.scan(0, inbox.head().seq())) {
            if (!"inbox/accepted".equals(e.type())) continue;
            var command = e.payload(SessionInbox.Command.class);
            if ("submit".equals(command.kind()) && command.turnId().equals(turn))
                return command.messages().getFirst().getMetadata();
        }
        throw SpecialistCatalog.denied();
    }

    List<SessionEvent> facts(RuntimeContext context) {
        var log = logs.apply(context);
        String turn = context.get(SessionRecorder.TURN_ID_KEY);
        var facts = new ArrayList<SessionEvent>();
        for (var e : log.scan(0, log.head().seq())) if (e.turnId() != null && e.turnId().equals(turn)) facts.add(e);
        return facts;
    }

    private record Turn(Work work, long revision, Assignment assignment) {}

    private Access current(RuntimeContext ctx) {
        var turn = ctx.get(Turn.class);
        if (turn == null || !turn.work.workId().equals(ctx.getSessionId())
                || !Long.toString(turn.work.userId()).equals(ctx.getUserId())
                || !turn.work.agentId().equals(id)) throw SpecialistCatalog.denied();
        SessionAccess.requireRegistered(directory, SkillJdbc.SESSION_AGENT, turn.work.rootId(), ctx.getUserId());
        var access = catalog.require(turn.work.userId(), id);
        if (access.version().revision() != turn.revision) throw SpecialistCatalog.denied();
        return access;
    }

    @Override public Set<ExtensionPoint> activePoints() {
        return Set.of(ExtensionPoint.ON_AGENT, ExtensionPoint.ON_SYSTEM_PROMPT,
                ExtensionPoint.ON_REASONING, ExtensionPoint.ON_ACTING);
    }

    @Override public Flux<AgentEvent> onAgent(Agent agent, RuntimeContext ctx, AgentInput input,
            Function<AgentInput, Flux<AgentEvent>> next) {
        return Flux.defer(() -> {
            var work = mapper.work(ctx.getSessionId());
            var meta = metadata(ctx);
            if (work == null || !(meta.get(REVISION) instanceof Number revision)
                    || !(meta.get(VersionedSkillRepository.TURN_PINS) instanceof String))
                throw SpecialistCatalog.denied();
            ctx.put(Turn.class, new Turn(work, revision.longValue(), Assignment.read(meta)));
            current(ctx);
            return next.apply(input);
        });
    }

    @Override public Mono<String> onSystemPrompt(Agent agent, RuntimeContext ctx, String prompt) {
        return Mono.fromSupplier(() -> prompt + "\n" + current(ctx).version().definition().prompt()
                + (ctx.get(Turn.class).assignment() == null ? "" :
                "\n以本次委派为准。缺普通信息时用【待补充】开头说明已办事项、所缺资料及原因，交主助手统一询问。外部效果不明时用【待核实】开头，不要再次发送。"
                + "会议预约返回 CREATED 后以本轮系统核验记录为准。若需人工审批核验，仅可对原会议编号申请一次 calendar.verify。无法核验时保留待核实，不重复预约。"));
    }

    @Override public Flux<AgentEvent> onReasoning(Agent agent, RuntimeContext ctx, ReasoningInput input,
            Function<ReasoningInput, Flux<AgentEvent>> next) {
        return Flux.defer(() -> reason(ctx,input,next)).subscribeOn(reactor.core.scheduler.Schedulers.boundedElastic());
    }

    private enum ReservationOutcome {
        UNKNOWN("本轮预约结果未知。只提示员工核实原记录，禁止重发，不得声称已创建或已失败。"),
        CREATED("本轮预约已创建，核验未确认。只提示员工核实原记录，禁止重发。"),
        VERIFIED("会议系统回执：本轮预约已核验。仅总结本轮结果，隐藏内部编号。");

        final String prompt;
        ReservationOutcome(String prompt) { this.prompt = prompt; }
    }
    private record ManualCheck(String tool) {}

    private Flux<AgentEvent> reason(RuntimeContext ctx, ReasoningInput input, Function<ReasoningInput, Flux<AgentEvent>> next) {
        var access = current(ctx);
        var assignment = ctx.get(Turn.class).assignment();
        if (assignment != null && assignment.operation()
                && input.messages().stream().flatMap(m -> m.getContentBlocks(ToolResultBlock.class).stream())
                .anyMatch(r -> r.getMetadata().containsKey(com.beyondzy.demo.mcp.mantianxing.MeetingReceipt.KEY)
                        || WorkReceipts.reservation(identities.get(r.getName())))) {
            var recorder = SessionRecorder.from(ctx);
            // SDK 默认在模型发送前才将上下文中的工具结果落盘，核验必须先读到这条原始事实。
            recorder.captureState(ctx.getAgentState(),"before_meeting_check");
            recorder.flushNow();
            var history = facts(ctx);
            var creation = WorkReceipts.pending(recorder.turnId(),history);
            if (creation != null && verifier != null) {
                if (MeetingVerification.arguments(verifier.approvalSchema(), creation.meeting(), creation.approved()).isEmpty()
                        || !allowed(ctx,access,verifier.getName())) ctx.put(ReservationOutcome.class,ReservationOutcome.CREATED);
                else if (automatic(ctx)) check(ctx,recorder,creation);
                else ctx.put(ManualCheck.class,new ManualCheck(verifier.getName()));
            } else if (WorkReceipts.hasCreation(history)) {
                var state = WorkReceipts.reconcile(recorder.turnId(),
                        List.copyOf(com.beyondzy.demo.session.HitlService.project(history,List.of()).values()),history);
                ctx.put(ReservationOutcome.class,"VERIFIED".equals(state)
                        ? ReservationOutcome.VERIFIED : ReservationOutcome.CREATED);
            } else if (WorkReceipts.approvedReservation(history,null)) {
                ctx.put(ReservationOutcome.class,ReservationOutcome.UNKNOWN);
            }
        }
        var outcome = ctx.get(ReservationOutcome.class);
        if (outcome != null) {
            var messages = new ArrayList<>(input.messages());
            messages.add(Msg.builder().role(MsgRole.USER).content(TextBlock.builder().text(outcome.prompt).build()).build());
            return next.apply(new ReasoningInput(List.copyOf(messages),List.of(),input.options()));
        }
        var manual = ctx.get(ManualCheck.class);
        var skills = ctx.get(VersionedSkillRepository.Snapshot.class);
        var tools = input.tools().stream().filter(t -> manual == null || manual.tool().equals(t.getName()))
                .filter(t -> !"load_skill_through_path".equals(t.getName())
                        || (skills != null && !skills.skills().isEmpty()))
                .filter(t -> LOCAL.contains(t.getName())
                || allowed(ctx, access, t.getName())).toList();
        return next.apply(new ReasoningInput(input.messages(), tools, input.options()));
    }

    private boolean automatic(RuntimeContext ctx) {
        return allowed(ctx,current(ctx),verifier.getName()) && !requireApproval("mantianxing","calendar.verify")
                && verifier.canCheckMeeting() && ownsLease(ctx);
    }

    private boolean ownsLease(RuntimeContext ctx) {
        var head = logs.apply(ctx).head();
        return head.leaseUntil() > System.currentTimeMillis()
                && SessionRecorder.from(ctx).runId().equals(head.owner());
    }

    private void check(RuntimeContext ctx, SessionRecorder recorder, WorkReceipts.Creation creation) {
        var data = new LinkedHashMap<String,Object>();
        data.put("meeting",creation.meeting());
        data.put("call",creation.call());
        data.put("identity",verifier.approvalIdentity());
        // 先持久化起点。恢复看见起点即停止自动调用，即使核验途中进程退出。
        recorder.append(WorkReceipts.START,data,false);
        recorder.flushNow();
        var grant = new McpGrant(ctx.getUserId(),id,"mantianxing","calendar.verify",Set.of(),()->automatic(ctx));
        boolean verified;
        try { verified = verifier.checkMeeting(creation.meeting(),creation.approved(),grant); }
        catch (RuntimeException unavailable) { verified = false; }
        data.put("verified",verified);
        recorder.append(WorkReceipts.END,data,false);
        recorder.flushNow();
        ctx.put(ReservationOutcome.class,verified ? ReservationOutcome.VERIFIED : ReservationOutcome.CREATED);
        current(ctx);
    }

    @Override public Flux<AgentEvent> onActing(Agent agent, RuntimeContext ctx, ActingInput input,
            Function<ActingInput, Flux<AgentEvent>> next) {
        if (ctx.get(ReservationOutcome.class)!=null && !input.toolCalls().isEmpty())
            return Flux.error(new IllegalStateException("核验结束后仅允许交回结果"));
        if (input.toolCalls().size()>1 && input.toolCalls().stream()
                .anyMatch(c -> WorkReceipts.reservation(identities.get(c.getName()))))
            return Flux.error(new IllegalStateException("一次预约需要单独申请，不能与其他调用并行"));
        var manual = ctx.get(ManualCheck.class);
        if (manual != null && (input.toolCalls().size()>1
                || input.toolCalls().stream().anyMatch(c -> !manual.tool().equals(c.getName()))))
            return Flux.error(new IllegalStateException("已创建预约，只允许申请一次核验"));
        var access = current(ctx);
        for (var call : input.toolCalls()) {
            if (!LOCAL.contains(call.getName())
                    && !allowed(ctx, access, call.getName())) throw SpecialistCatalog.denied();
        }
        return next.apply(input);
    }

    private static Specialist.Tool rule(Specialist role, String provider, String name) {
        return role.tools().stream().filter(t -> t.provider().equals(provider) && t.name().equals(name))
                .findFirst().orElse(null);
    }

    private boolean allowed(RuntimeContext ctx, Access access, String name) {
        var assignment = ctx.get(Turn.class).assignment();
        if (assignment != null && !assignment.operation() && writes.contains(name)) return false;
        var identity = identities.get(name);
        if (identity == null) return false;
        var rule = rule(access.version().definition(), identity.get("serviceKey"), identity.get("sourceToolKey"));
        if (rule == null) return false;
        if (rule.direct() != null) {
            if (rule.direct().deniedUsers().contains(access.user())) return false;
            if (rule.direct().allows(access.user(), access.departments())) return true;
        }
        var loaded = SkillTurn.loadedIds(ctx);
        if (loaded.isEmpty()) return false;
        var snapshot = ctx.get(VersionedSkillRepository.Snapshot.class);
        var visible = visibility.namesFor(id, ctx.getUserId());
        // 同名 Skill 换版不能把新版本依赖借给原来等待审批的命令。
        return permissions.forTool(rule.provider(), rule.name(), id).stream()
                .anyMatch(skill -> loaded.contains(skill.getId()) && visible.contains(skill.getName())
                        && visibility.visibleTo(skill, access.user())
                        && snapshot.skills().stream().anyMatch(pin -> pin.getName().equals(skill.getName())
                        && skill.getVersionId() != null && skill.getVersionId().toString().equals(
                                String.valueOf(pin.getMetadataValue("chat_bound_version")))));
    }

    @Override public McpGrant authorize(RuntimeContext ctx, ToolUseBlock call) {
        var access = current(ctx);
        var identity = identities.get(call.getName());
        if (identity == null || !allowed(ctx, access, call.getName())) return null;
        if (WorkReceipts.reservation(identity) && WorkReceipts.approvedReservation(facts(ctx),call.getId()))
            return null;
        // 需人工审批的核验也只能使用原预约范围。审批恢复后重新从本轮事实计算。
        if (verifier != null && verifier.getName().equals(call.getName())) {
            var history = facts(ctx);
            var creation = WorkReceipts.pending(ctx.get(SessionRecorder.TURN_ID_KEY),history,call.getId());
            if (creation == null && WorkReceipts.hasCreation(history)) return null;
            if (creation != null) {
                var expected = MeetingVerification.arguments(verifier.approvalSchema(),creation.meeting(),creation.approved());
                if (expected.isEmpty() || !sameRange(expected,call.getInput())) return null;
            }
        }
        // 批准可能早于进程重启。恢复已接收的答复时也要核对原始工具，不能只在点击批准时校验。
        if (call.getState() == io.agentscope.core.message.ToolCallState.ALLOWED) {
            var original = com.beyondzy.demo.session.ApprovalPresentations.read(
                    call, ctx.get(SessionRecorder.TURN_ID_KEY), List.of());
            if (!identity.equals(original.toolIdentity())) return null;
        }
        return new McpGrant(ctx.getUserId(), id, identity.get("serviceKey"), identity.get("sourceToolKey"),
                access.version().definition().knowledgeBases(),
                () -> allowed(ctx, current(ctx), call.getName()) && ownsLease(ctx));
    }

    private static boolean sameRange(Map<String,Object> expected, Map<String,Object> actual) {
        if (actual == null || !expected.keySet().equals(actual.keySet())) return false;
        return expected.entrySet().stream().allMatch(e -> {
            var value = actual.get(e.getKey());
            return value instanceof Number && e.getValue() instanceof Number
                    ? value.toString().equals(e.getValue().toString()) : e.getValue().equals(value);
        });
    }

    @Override public boolean requireApproval(String provider, String tool) {
        var rule = rule(catalog.definition(id), provider, tool);
        return rule == null || rule.requireApproval();
    }
}
