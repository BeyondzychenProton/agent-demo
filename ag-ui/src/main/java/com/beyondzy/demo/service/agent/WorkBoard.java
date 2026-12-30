package com.beyondzy.demo.service.agent;

import com.beyondzy.demo.config.skill.SkillJdbc;
import com.beyondzy.demo.contract.ApprovalPresentation;
import com.beyondzy.demo.exception.skill.SkillException;
import com.beyondzy.demo.mapper.agent.SpecialistMapper;
import com.beyondzy.demo.mapper.agent.SpecialistMapper.Work;
import com.beyondzy.demo.readmodel.CommandProjection;
import com.beyondzy.demo.service.agent.SpecialistRuntime.*;
import com.beyondzy.demo.service.session.AgentSessionService;
import com.beyondzy.demo.session.HitlService;
import com.beyondzy.demo.session.SessionAccess;
import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.session.SessionInbox;
import io.agentscope.core.session.SessionLog;
import io.agentscope.harness.agent.session.AgentSession;
import java.util.*;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** 每个岗位只读取本员工、本主会话的日志。状态是可重建视图，不参与接收或重试命令。 */
public final class WorkBoard {
    public record Todo(String requestId, String question, Object options, ApprovalPresentation presentation,
                       boolean canRespond, boolean canCancel, String warning) {}
    public record Entry(String id, String agentId, String role, String goal, long createdAt,
                        String workId, String turnId, String follows, String status, String result,
                        List<Evidence> evidence, List<Todo> todos, String receipt, String reference, WorkUsage usage) {
        String referenceBody() { return safeBody(status,receipt,result); }
    }

    /** 跨会话只转交已核验的历史状态，不转交会议参数或可能夹带其他信息的模型回复。 */
    private static String safeBody(String status, String receipt, String result) {
        if ("returned".equals(status)) return result;
        if (!"confirmed".equals(status)) return null;
        return switch(receipt) {
            case "VERIFIED" -> "历史会议回执：该次预约当时已核验。当前是否仍有效需另行查询。";
            case "CANCELLED" -> "历史会议回执：该次预约当时已取消。";
            default -> null;
        };
    }
    public record Task(String taskId, String title, String status, List<Entry> entries) {}
    public record View(List<Task> tasks, int unavailable) {}
    private record Row(Assignment assignment, Entry entry) {}

    private final SpecialistMapper mapper;
    private final SpecialistCatalog catalog;
    private final AgentSessionService directory;
    private final Supplier<SpecialistRuntime> runtime;

    public WorkBoard(SpecialistMapper mapper, SpecialistCatalog catalog,
                     AgentSessionService directory, Supplier<SpecialistRuntime> runtime) {
        this.mapper = mapper;
        this.catalog = catalog;
        this.directory = directory;
        this.runtime = runtime;
    }

    public View read(long user, String root) {
        SessionAccess.requireRegistered(directory, SkillJdbc.SESSION_AGENT, root, Long.toString(user));
        List<Row> rows = new ArrayList<>();
        int unavailable = 0;
        for (var work : mapper.byRoot(user, root)) {
            var key = new Key(user, root, work.agentId());
            try {
                var role = catalog.require(user, work.agentId()).version();
                var session = runtime.get().owned(key, work.workId());
                var snapshot = readWork(work, role, session);
                if (catalog.require(user, work.agentId()).version().revision() == role.revision())
                    rows.addAll(snapshot);
                else unavailable++;
            } catch (SkillException denied) {
                if (denied.status() != 403) throw denied;
                unavailable++; // 岗位撤权时不暴露名称、资料或历史交付，其他岗位仍然可读。
            }
        }
        rows.sort(Comparator.comparingLong((Row r) -> r.entry.createdAt()).reversed());
        var groups = rows.stream().collect(Collectors.groupingBy(r -> r.assignment.taskId(),
                LinkedHashMap::new, Collectors.toList()));
        List<Task> tasks = new ArrayList<>();
        groups.forEach((id, group) -> {
            var entries = group.stream().map(Row::entry).toList();
            tasks.add(new Task(id, group.getFirst().assignment.title(), aggregate(entries), entries));
        });
        return new View(List.copyOf(tasks), unavailable);
    }

    /** 取执行日志头的前后两次 Inbox 序号一致，即可确定同一时刻的两段已提交前缀。
     * 后续流式片段只会追加，无需等到整段投影期间都没有写入。实际答复仍须在接收时复核。 */
    private List<Row> readWork(Work work, SpecialistCatalog.Version role, AgentSession session) {
        var log = session.log();
        var inbox = log.inbox();
        for (int attempt=0; attempt<4; attempt++) {
            long accepted = inbox.head().seq();
            var head = log.head();
            if (accepted == inbox.head().seq())
                return project(work,role,head,log.scan(0,head.seq()),inbox.scan(0,accepted));
        }
        throw new IllegalStateException("岗位进度正在变化，请重新读取");
    }

    private List<Row> project(Work work, SpecialistCatalog.Version role, SessionLog.Head head,
                              Iterable<SessionEvent> execution, Iterable<SessionEvent> received) {
        var commands = new CommandProjection();
        var history = new ArrayList<SessionEvent>();
        var inputs = new ArrayList<SessionEvent>();
        Map<String, List<SessionEvent>> events = new HashMap<>();
        for (var event : execution) {
            history.add(event);
            commands.execution(event);
            if (event.turnId()!=null) events.computeIfAbsent(event.turnId(), k -> new ArrayList<>()).add(event);
        }
        for (var event : received) {
            commands.inbox(event);
            inputs.add(event);
        }
        var interactions = HitlService.projectForDisplay(history,inputs,head).values().stream()
                .collect(Collectors.groupingBy(HitlService.Interaction::turnId));
        var latest = new HashMap<String, CommandProjection.Command>();
        for (var task : commands.allCommands()) if (!"rejected".equals(task.status()))
            latest.put(task.turnId(),task);
        var rows = new ArrayList<Row>();
        // 岗位历史会延续。没有可重验的外部资料授权链时，只允许引用纯文本分析的会话前缀。
        boolean plain = role.definition().knowledgeBases().isEmpty();
        for (var event : inputs) {
            if (!"inbox/accepted".equals(event.type())) continue;
            var command = event.payload(SessionInbox.Command.class);
            if (!"submit".equals(command.kind())) continue;
            var message = command.messages().getFirst();
            var job = Assignment.read(message);
            if (job == null) { plain = false; continue; }
            String turn = command.turnId();
            var facts = events.getOrDefault(turn,List.of());
            var result = SpecialistRuntime.output(turn, facts);
            var requests = interactions.getOrDefault(turn,List.of());
            boolean current = message.getMetadata().get(SpecialistPolicy.REVISION) instanceof Number n
                    && n.longValue() == role.revision();
            plain &= current && !job.operation() && result.evidence().isEmpty() && requests.isEmpty();
            var todos = requests.stream().filter(i -> "pending".equals(i.hitl().interactionStatus()))
                    .map(i -> todo(i,current)).toList();
            var last = latest.get(turn);
            String receipt = job.operation() ? WorkReceipts.reconcile(turn,requests,facts) : "";
            String status = state(last,job,result,requests,facts,receipt);
            // 答复已入队、尚未取得执行租约属于正常等待。只有已启动而丢失租约才待核实。
            if ("running".equals(status) && last!=null && last.runId()!=null
                    && (head.owner()==null || head.leaseUntil()<=System.currentTimeMillis())) status = "verify";
            String body = safeBody(status,receipt,result.text());
            String reference = current && body != null && body.length() <= 8000
                    && (plain || "confirmed".equals(status)) ? reference(work,role.revision(),command,body) : null;
            rows.add(new Row(job,new Entry(command.id(),work.agentId(),role.definition().title(),job.goal(),
                      event.occurredAt(),work.workId(),turn,job.follows(),status,result.text(),result.evidence(),todos,
                      receipt,reference,WorkUsage.read(facts))));
        }
        return rows;
    }

    private static String reference(Work work, long revision, SessionInbox.Command command, String text) {
        String pin = com.beyondzy.demo.service.skill.support.SkillJson.write(List.of(
                work.workId(), revision, command.id(), command.turnId(), text));
        return work.workId() + "." + com.beyondzy.demo.service.skill.support.SkillSupport.sha256(
                pin.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static Todo todo(HitlService.Interaction request, boolean current) {
        var h = request.hitl();
        Object options = h.payload() instanceof Map<?,?> data
                && "choice".equals(data.get("interactionType")) && h.presentation()==null ? data.get("options") : null;
        return new Todo(request.requestId(), h.askPrompt(), options, WorkReceipts.approval(request),
                current && h.canRespond(), h.canRespond(), current ? h.unavailableReason() : "岗位已换版，请取消旧请求后重新核对");
    }

    private static String state(CommandProjection.Command task, Assignment job, Output output,
                                List<HitlService.Interaction> requests, List<SessionEvent> facts, String receipt) {
        var states = requests.stream().map(i -> i.hitl().interactionStatus()).toList();
        if (states.contains("reconciling")) return "verify";
        if (facts.stream().anyMatch(e -> "turn/cancelled".equals(e.type()))) return "cancelled";
        if (states.contains("pending")) return "waiting";
        if (states.contains("processing")) return "running";
        if (task == null) return "verify";
        return switch (task.status()) {
            case "queued" -> "queued";
            case "running", "finishing" -> "running";
            case "cancelled" -> "cancelled";
            case "failed", "rejected" -> job.operation() ? "verify" : "failed";
            case "completed" -> {
                if (Set.of("VERIFIED","CANCELLED").contains(receipt)) yield "confirmed";
                var text = output.text();
                if (text == null || text.isBlank() || text.stripLeading().startsWith("【待核实】")) yield "verify";
                if (text.stripLeading().startsWith("【待补充】") && !states.contains("approved")) yield "needs_input";
                if (states.contains("rejected") && !states.contains("approved")) yield "declined";
                // 预订等业务结果须由业务方核对，模型文字和 MCP 成功状态不能签发回执。
                yield job.operation() || output.evidence().stream().anyMatch(e ->
                        !com.beyondzy.demo.tools.UserChoiceTools.NAME.equals(e.tool())
                        && e.state() != io.agentscope.core.message.ToolResultState.SUCCESS) ? "verify" : "returned";
            }
            default -> "verify";
        };
    }

    static String aggregate(List<Entry> entries) {
        Set<String> continued = entries.stream().map(Entry::follows).filter(Objects::nonNull).collect(Collectors.toSet());
        var states = entries.stream().filter(e -> !continued.contains(e.id())).map(Entry::status).toList();
        if (states.contains("running")) return "running";
        if (states.stream().anyMatch(s -> Set.of("waiting","needs_input","verify").contains(s))) return "waiting";
        if (states.contains("queued")) return "queued";
        if (states.stream().allMatch("confirmed"::equals)) return "confirmed";
        if (states.stream().allMatch(s -> s.equals("returned") || s.equals("confirmed"))) return "returned";
        if (states.contains("returned") || states.contains("confirmed")) return "partial";
        if (states.stream().allMatch("cancelled"::equals)) return "cancelled";
        return "stopped";
    }
}
