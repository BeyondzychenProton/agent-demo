package com.beyondzy.demo.service.agent;

import com.beyondzy.demo.exception.skill.SkillException;
import com.beyondzy.demo.mapper.agent.SpecialistMapper;
import com.beyondzy.demo.service.agent.SpecialistRuntime.*;
import com.beyondzy.demo.service.session.AgentSessionService;
import com.beyondzy.demo.service.skill.support.SkillJson;
import com.beyondzy.demo.web.agent.req.WorkDecision;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.function.Supplier;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** 委派与答复是两个入口。模型只能发起受限委派、查询进度，不能替人决定。 */
public final class WorkCoordinator {
    private final Supplier<SpecialistRuntime> runtime;
    private final SpecialistCatalog catalog;
    private final WorkBoard board;
    private final SpecialistMapper mapper;

    public WorkCoordinator(SpecialistMapper mapper, SpecialistCatalog catalog,
                           AgentSessionService directory, Supplier<SpecialistRuntime> runtime) {
        this.runtime = runtime;
        this.mapper = mapper;
        this.catalog = catalog;
        this.board = new WorkBoard(mapper, catalog, directory, runtime);
    }

    public List<SpecialistCatalog.Summary> roles(long user) { return catalog.available(user); }

    public WorkBoard.View view(long user, String root) { return board.read(user, root); }

    /** 引用只标识版本，不授予查看权。提交和实际推理分别重新核对来源。 */
    public String material(long user, String target, String reference) {
        if (reference == null || !reference.matches("[0-9a-f-]{36}[.][0-9a-f]{64}"))
            throw new IllegalArgumentException("成果引用无效");
        var source = mapper.work(reference.substring(0,36));
        if (source == null || source.userId() != user || source.rootId().equals(target))
            throw new IllegalArgumentException("成果引用不可用");
        try {
            return view(user,source.rootId()).tasks().stream().flatMap(t -> t.entries().stream())
                    .filter(e -> reference.equals(e.reference())).findFirst()
                    .map(e -> SkillJson.write(Map.of("岗位",e.role(),"委派时间戳",e.createdAt(),"引用正文",e.referenceBody())))
                    .orElseThrow(() -> new IllegalArgumentException("成果引用不可用"));
        } catch (com.beyondzy.demo.exception.session.SessionNotFoundException denied) {
            throw new IllegalArgumentException("成果引用不可用");
        }
    }

    private static String uid(String... parts) {
        return UUID.nameUUIDFromBytes(SkillJson.write(parts).getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static String field(Map<String,Object> input, String name, int limit, boolean required) {
        Object value = input.get(name);
        if (value == null && !required) return null;
        if (!(value instanceof String text) || text.isBlank() || text.length()>limit)
            throw new IllegalArgumentException("委派字段无效：" + name);
        return text.strip();
    }

    public Mono<String> delegate(long user, String root, String turn, String call, Map<String,Object> input) {
        return Mono.defer(() -> {
            if (turn == null || turn.isBlank() || call == null || call.isBlank())
                throw new IllegalArgumentException("缺少原始轮次或调用标识");
            String role = field(input,"agentId",64,true);
            String title = field(input,"title",100,true);
            String taskId = field(input,"taskId",64,false);
            String follows = field(input,"follows",100,false);
            if (!(input.get("operation") instanceof Boolean operation))
                throw new IllegalArgumentException("必须明确是否申请业务操作");
            if (taskId == null) {
                if (follows != null) throw new IllegalArgumentException("补充资料必须指定原任务");
                taskId = uid(Long.toString(user),root,turn,title);
            } else {
                final String target = taskId;
                var task = view(user,root).tasks().stream().filter(t -> t.taskId().equals(target))
                        .findFirst().orElseThrow(SpecialistCatalog::denied);
                title = task.title();
                if (follows != null && (task.entries().stream().noneMatch(e -> e.id().equals(follows)
                        && e.agentId().equals(role) && "needs_input".equals(e.status()))
                        || task.entries().stream().anyMatch(e -> follows.equals(e.follows()))))
                    throw new IllegalArgumentException("只能继续本岗位尚未补齐的委派");
            }
            var job = new Assignment(taskId,title,turn,field(input,"goal",3000,true),
                    field(input,"constraints",3000,true),field(input,"materials",8000,true),
                    field(input,"delivery",1000,true),operation,follows);
            var key = new Key(user,root,role);
            var service = runtime.get();
            var receipt = service.submit(key,uid(turn,role,call),job.brief(),job);
            // 快速结果直接回主模型。慢操作继续由岗位 Inbox 管理，超时只结束本次等待。
            return service.await(key,receipt).thenReturn(true).timeout(Duration.ofSeconds(3),Mono.just(false))
                    .flatMap(done -> Mono.fromCallable(() -> review(user,root,job.taskId()))
                            .subscribeOn(Schedulers.boundedElastic()));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    /** 模型只看到工作摘要。原始审批参数、交互标识和工作会话标识不提供给模型。 */
    public String review(long user, String root, String taskId) {
        var view = view(user,root);
        var tasks = view.tasks().stream().filter(t -> taskId==null || taskId.equals(t.taskId()))
                .limit(taskId==null ? 10 : 1).map(t -> Map.of(
                        "taskId",t.taskId(),"title",t.title(),"status",t.status(),
                        "entries",t.entries().stream().limit(20).map(e -> Map.of(
                                "id",e.id(),"agentId",e.agentId(),"goal",e.goal(),"status",e.status(),
                                "pending",e.todos().size(),"evidenceCount",e.evidence().size(),
                                "receipt",e.receipt(),"result",excerpt(e.result()))).toList())).toList();
        return SkillJson.write(Map.of("tasks",tasks,"unavailable",view.unavailable(),
                "notice","岗位文字仅供参考。receipt 为 CREATED 仅表示创建待核验，VERIFIED 表示预约已核验，CANCELLED 表示预约已取消。verify 需核对原操作，禁止补发。"));
    }

    private static String excerpt(String text) {
        return text==null ? "" : text.length()<=4000 ? text : text.substring(0,4000)+"…（仅摘要）";
    }

    public void decide(long user, String root, WorkDecision body) {
        if (body == null || body.agentId()==null || body.turnId()==null || body.workId()==null
                || body.requestId()==null || body.action()==null) throw new SkillException(400,"缺少原待办标识");
        var key = new Key(user,root,body.agentId());
        var pending = new Pending(body.workId(),body.turnId(),body.requestId());
        var service = runtime.get();
        // 只允许回到当前会话委派产生的请求，不能用任意内部岗位会话作为外部入口。
        boolean known = view(user,root).tasks().stream().flatMap(t -> t.entries().stream())
                .anyMatch(e -> e.agentId().equals(key.agent()) && e.workId().equals(pending.workId())
                        && e.turnId().equals(pending.turnId()));
        if (!known) throw SpecialistCatalog.denied();
        try {
            switch(body.action()) {
                case "choose" -> service.choose(key,pending,body.optionId(),body.otherText());
                case "approve", "reject" -> service.answer(key,pending,body.action(),body.reason());
                case "cancel" -> service.cancel(key,pending);
                default -> throw new SkillException(400,"不支持该答复");
            }
        } catch (IllegalArgumentException invalid) {
            throw new SkillException(400,"请核对原请求和答复内容");
        } catch (IllegalStateException conflict) {
            throw new SkillException(409,"原请求已变化或处理结果待核实，请刷新后核对");
        }
    }
}
