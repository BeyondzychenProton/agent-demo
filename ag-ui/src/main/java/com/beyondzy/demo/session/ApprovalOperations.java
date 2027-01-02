package com.beyondzy.demo.session;

import static com.beyondzy.demo.readmodel.ReadModelStore.*;
import com.beyondzy.demo.contract.*;
import com.beyondzy.demo.mcp.McpBoundTool;
import com.beyondzy.demo.mcp.McpOperationPolicy;
import com.beyondzy.demo.support.Payloads;
import io.agentscope.core.message.*;
import io.agentscope.core.session.*;
import java.time.Clock;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;

/** 独立操作不占用 AgentSession。所有变更先锁会话行，和输入受理共用顺序。 */
public final class ApprovalOperations {
    private final ChatSessions sessions;
    private final InputQueue queue;
    private final JdbcTemplate db;
    private final Clock clock;
    private ChatAttachments attachments;
    public ChatAttachments attachments() {
        if (attachments==null) throw new IllegalStateException("附件功能未开启");
        return attachments;
    }
    public void enableAttachments() { attachments=new ChatAttachments(queue,clock); }
    boolean hasAttachments() { return attachments!=null; }
    private long nextCleanup;
    private final Set<String> threads,names;
    private final boolean claiming;
    private final Map<String,McpBoundTool> tools;
    private static final String TABLE="chat_approval_operation";
    private static final String ACTIVE="(decision='pending' OR execution_state IN ('ready','running','rechecking','unknown'))";

    ApprovalOperations(ChatSessions sessions,InputQueue queue,Clock clock,Set<String> threads,Set<String> names,
                       Map<String,McpBoundTool> tools,boolean claiming) {
        this.claiming=claiming;
        this.sessions=sessions;
        this.queue=Objects.requireNonNull(queue);
        this.clock=clock;
        this.threads=Set.copyOf(threads);
        this.names=Set.copyOf(names);
        this.tools=Map.copyOf(tools);
        db=queue.db;
        db.queryForList("SELECT approval_review FROM chat_input WHERE 1=0");
        db.queryForList("SELECT operation_id,decision,version,execution_state,snapshot_hash,feedback_request_id,review_id,review_at,review_version,decision_version,decision_reviewed FROM "+TABLE+" WHERE 1=0");
        // 仓库仅支持单写实例。重启时旧领取可能已经出站，只能记为未知，绝不重发。
        var abandoned=db.query("SELECT s.user_id,s.session_id,o.* FROM "+TABLE+" o JOIN agent_session s ON s.id=o.session_pk "+
                "WHERE execution_state='running' AND decision='approved'",(r,i)->new String[]{r.getString(1),r.getString(2),
                r.getString("operation_id"),r.getString("attempt_id")});
        for (var row:abandoned) UserContext.run(row[0],()->finish(new Job(row[0],row[1],row[2],null,null,"running",0),row[3],"unknown",row[3]));
    }

    long now() { return clock.millis(); }
    McpBoundTool tool(String name) { return tools.get(name); }
    boolean visible(String thread) {
        if (enabled(thread)) return true;
        var s=queue.scope(thread,false);
        return s!=null && !s.hidden() && !db.queryForList("SELECT 1 FROM "+TABLE+" WHERE session_pk=? LIMIT 1",s.pk()).isEmpty();
    }
    public boolean enabled(String thread) { return sessions.acceptingInputs() && threads.contains(thread); }
    boolean includes(McpBoundTool tool) {
        return tool!=null && names.contains(tool.approvalIdentity().get("serviceKey")+"/"+tool.sourceName());
    }
    private boolean duplicatePending(InputQueue.Scope s,McpBoundTool tool,Map<String,Object> args) {
        return db.queryForList("SELECT snapshot FROM "+TABLE+" WHERE session_pk=? AND decision='pending' AND binding=?",
                String.class,s.pk(),json(new TreeMap<>(tool.approvalIdentity()))).stream()
                .anyMatch(snapshot->sameObject(tool,args,decode(snapshot,Map.class)));
    }

    boolean active(String thread) {
        var s=queue.scope(thread,false);
        return s!=null && db.queryForObject("SELECT COUNT(*) FROM "+TABLE+" WHERE session_pk=? AND "+ACTIVE,Integer.class,s.pk())>0;
    }
    private void bump(long pk) {
        db.update("UPDATE agent_session SET interaction_revision=interaction_revision+1 WHERE id=?",pk);
    }

    String register(String user,String thread,String turn,ToolUseBlock call,McpBoundTool tool,String request,OperationReview.Original replaced,OperationReview.Relation relation) {
        var presentation=decode(json(call.getMetadata().get(ApprovalPresentation.METADATA_KEY)),ApprovalPresentation.class);
        if (!enabled(thread) || !includes(tool) || !tool.supportsOperation(user,call.getInput())
                || !presentation.toolIdentity().equals(tool.approvalIdentity()) || !turn.equals(presentation.turnId())
                || !call.getId().equals(presentation.toolCallId())) throw queue.conflict("INVALID_OPERATION");
        String snapshot=json(new TreeMap<>(call.getInput()));
        String binding=json(new TreeMap<>(tool.approvalIdentity()));
        String hash=InputQueue.sha256(binding+"|"+snapshot);
        return queue.tx.execute(tx->{
            var s=queue.scope(thread,true,user);
            if (s.hidden() || s.protocol()<2) throw queue.conflict("SESSION_UNAVAILABLE");
            var prior=db.query("SELECT operation_id,snapshot_hash,origin_request_id FROM "+TABLE+
                    " WHERE session_pk=? AND origin_turn_id=? AND tool_call_id=?",
                    (r,i)->new String[]{r.getString(1),r.getString(2),r.getString(3)},s.pk(),turn,call.getId());
            if (!prior.isEmpty()) {
                var row=prior.getFirst();
                if (!hash.equals(row[1]) || !request.equals(row[2])) throw queue.conflict("SOURCE_CONFLICT");
                return row[0];
            }
            var context=new LinkedHashMap<String,Object>();
            context.put("request",request);
            if (request.startsWith("event-op-")) {
                var event=feedback(s.pk(),request);
                if (!event.allows(tool,call.getInput()) || !db.queryForList("SELECT 1 FROM "+TABLE+
                        " WHERE session_pk=? AND origin_request_id=? AND binding=?",s.pk(),request,binding).isEmpty())
                    throw queue.conflict("INVALID_FOLLOWUP");
                context.put("task",event.task());
                context.put("event",request);
            } else if (replaced==null && (tool.dependency()!=null || !mayPropose(s,request,tool,call.getInput(),relation)))
                throw queue.conflict("NEW_REQUEST_REQUIRED");
            if (replaced==null && duplicatePending(s,tool,call.getInput())) throw queue.conflict("REVIEW_REQUIRED");
            if (!request.startsWith("event-op-") && replaced==null) {
                // 按原卡所属轮回溯目标。选择是补充信息，不能恢复撤销的后续动作。
                var sources=db.queryForList("SELECT i.request_id FROM chat_input a JOIN chat_business_card c "+
                        "ON a.session_pk=c.session_pk AND a.card_id=c.card_id JOIN chat_input i "+
                        "ON i.session_pk=c.session_pk AND i.target_turn_id=c.origin_turn_id "+
                        "WHERE a.session_pk=? AND a.request_id=? AND a.kind IN ('choice','openui') "+
                        "AND i.kind IN ('text','skill','operation_result') AND i.state<>'withdrawn' ORDER BY i.seq",
                        String.class,s.pk(),request);
                if (!sources.isEmpty()) {
                    if (sources.size()!=1) throw queue.conflict("AMBIGUOUS_TARGET");
                    var source=sources.getFirst();
                    if (source.startsWith("event-op-")) {
                        var event=feedback(s.pk(),source);
                        if (!event.allows(tool,call.getInput())) throw queue.conflict("INVALID_FOLLOWUP");
                        context.put("task",event.task());
                        context.put("choiceEvent",source);
                    } else context.put("goalRequest",source);
                }
            }
            if (relation!=null) context.put("related",relation.id());
            String id="op-"+UUID.randomUUID();
            long seq=db.queryForObject("SELECT COALESCE(MAX(request_seq),0)+1 FROM "+TABLE+" WHERE session_pk=?",Long.class,s.pk());
            long now=clock.millis();
            db.update("INSERT INTO "+TABLE+" (session_pk,operation_id,origin_turn_id,tool_call_id,origin_request_id,request_seq,"+
                    "binding,snapshot,snapshot_hash,presentation,context_ref,family_id,created_at,deadline_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    s.pk(),id,turn,call.getId(),request,seq,binding,snapshot,hash,json(presentation),json(context),id,now,now+300000);
            if (replaced!=null) {
                if (db.queryForList("SELECT 1 FROM "+TABLE+" WHERE session_pk=? AND operation_id=? AND family_id=? "+
                        "AND decision='superseded' AND binding=?",s.pk(),replaced.id(),replaced.family(),binding).isEmpty())
                    throw queue.conflict("PREDECESSOR_CHANGED");
                db.update("UPDATE "+TABLE+" SET family_id=?,replaces_id=? WHERE session_pk=? AND operation_id=?",
                        replaced.family(),replaced.id(),s.pk(),id);
                followReplacement(s,request,replaced.id(),id);
            }
            bump(s.pk());
            return id;
        });
    }

    record Stopped(long seq,long version,long cutoff,String state,Map<?,?> binding,Map<?,?> args,String family,String id) {
        String ref() { return "P"+seq; }
        boolean matches(McpBoundTool tool) {
            return tool.approvalIdentity().get("serviceKey").equals(binding.get("serviceKey"))
                    && tool.sourceName().equals(binding.get("sourceToolKey"));
        }
        Map<String,Object> summary() {
            return Map.of("operationId",ref(),"version",version,"tool",binding.get("registeredName"),"state",state);
        }
    }

    List<Stopped> stopped(InputQueue.Scope scope) {
        if (scope==null || scope.hidden()) return List.of();
        return db.query("SELECT o.request_seq,o.version,COALESCE(o.cutoff_seq,i.seq),o.execution_state,o.binding,o.snapshot,"+
                "o.family_id,o.operation_id FROM "+TABLE+" o JOIN chat_input i ON i.session_pk=o.session_pk AND i.request_id=o.origin_request_id "+
                "WHERE o.session_pk=? AND (o.decision IN ('rejected','expired','cancelled') OR o.execution_state IN ('unknown','failed')) "+
                "ORDER BY o.request_seq DESC",(r,n)->new Stopped(r.getLong(1),r.getLong(2),r.getLong(3),r.getString(4),
                decode(r.getString(5),Map.class),decode(r.getString(6),Map.class),r.getString(7),r.getString(8)),scope.pk());
    }

    // 模型只说明本轮请求与历史操作的关系。真实输入、终态、目标及新审批资格由服务端重新核验。
    boolean mayPropose(InputQueue.Scope scope,String request,McpBoundTool tool,Map<String,Object> args,OperationReview.Relation relation) {
        if (scope==null || scope.hidden() || request==null) return false;
        var identity=tool.approvalIdentity();
        var history=stopped(scope).stream().filter(old->old.matches(tool)).toList();
        if (history.isEmpty()) return relation==null;
        return Boolean.TRUE.equals(db.queryForObject("SELECT seq,kind,payload,state FROM chat_input WHERE session_pk=? AND request_id=?",
                (r,n)->{
            if (!"text".equals(r.getString(2)) || "withdrawn".equals(r.getString(4))) return false;
            long seq=r.getLong(1);
            String text=decode(r.getString(3),com.beyondzy.demo.web.chat.req.SubmitTurnRequest.class).message();
            if (text==null || text.isBlank() || seq<=history.getFirst().cutoff) return false;
            var same=history.stream().filter(old->sameObject(tool,args,old.args)).toList();
            if (same.stream().anyMatch(old->"unknown".equals(old.state))) return false;
            if (relation!=null) {
                var prior=history.stream().filter(old->old.id.equals(relation.id()) && old.family.equals(relation.family())
                        && old.version==relation.version()).findFirst().orElse(null);
                if (prior==null || !request.equals(relation.request()) || seq<=prior.cutoff || !identity.equals(prior.binding)
                        || !text.contains(relation.evidence())) return false;
                if (relation.retry()) {
                    // 原操作重试须准确指向当前对象的最新终态，不能在重试时悄悄更换参数。
                    return !same.isEmpty() && same.getFirst().id.equals(prior.id) && prior.ref().equals(relation.evidence())
                            && OperationReview.references(text).equals(List.of(prior.ref())) && sameParameters(tool,prior.args,args);
                }
                if (!same.isEmpty() || relation.target().isBlank() || relation.evidence().equals(text.strip())) return false;
                return tool.objectFields().stream().anyMatch(k->relation.target().equals(Objects.toString(args.get(k),"")));
            }
            if (!same.isEmpty()) return false;
            return args.entrySet().stream().anyMatch(e->!e.getKey().equals(tool.policy().generatedKey(tool.sourceName()))
                    && e.getValue() instanceof String target && !target.isBlank() && text.contains(target)
                    && history.stream().noneMatch(old->target.equals(old.args.get(e.getKey()))));
        },scope.pk(),request));
    }

    private static boolean sameParameters(McpBoundTool tool,Map<?,?> a,Map<?,?> b) {
        var previous=new LinkedHashMap<>(a);
        var current=new LinkedHashMap<>(b);
        String generated=tool.policy().generatedKey(tool.sourceName());
        if (generated!=null) { previous.remove(generated); current.remove(generated); }
        return current.equals(previous);
    }

    private static boolean sameObject(McpBoundTool tool,Map<String,Object> current,Map<?,?> previous) {
        var keys=tool.objectFields();
        if (keys.isEmpty()) return sameParameters(tool,current,previous);
        return keys.stream().allMatch(k->{
            var a=current.get(k);
            var b=previous.get(k);
            if (a instanceof List<?> one && b instanceof List<?> two) return !Collections.disjoint(one,two);
            return Objects.toString(a).equalsIgnoreCase(Objects.toString(b));
        });
    }

    // 旧项失效与后继登记之间也可能有输入到达。只转移本次改参之后尚待处理的消息，不复制任何按钮决定。
    private void followReplacement(InputQueue.Scope s,String request,String previous,String next) {
        var rows=db.query("SELECT i.request_id,i.approval_review FROM chat_input i JOIN chat_input origin "+
                "ON i.session_pk=origin.session_pk WHERE i.session_pk=? AND origin.request_id=? AND i.seq>origin.seq "+
                "AND i.kind IN ('text','skill','attachment') AND i.state NOT IN ('withdrawn','failed')",
                (r,n)->new String[]{r.getString(1),r.getString(2)},s.pk(),request);
        for (var row:rows) {
            var targets=new ArrayList<OperationReview.Target>();
            if (row[1]!=null) for (var target:decode(row[1],OperationReview.Target[].class))
                if (!previous.equals(target.operationId())) targets.add(target);
            targets.add(new OperationReview.Target(next,1));
            db.update("UPDATE chat_input SET approval_review=? WHERE session_pk=? AND request_id=?",json(targets),s.pk(),row[0]);
        }
        if (!rows.isEmpty()) db.update("UPDATE "+TABLE+" SET source='review' WHERE session_pk=? AND operation_id=?",s.pk(),next);
    }

    // 队列可能在后台扫描前开始下一轮。仅核对同一会话已经落日志的登记，不在这里领取或执行。
    void verifyRegistrations(InputQueue.Scope s,String user) {
        if (s==null || s.hidden()) return;
        var jobs=db.query("SELECT operation_id,origin_turn_id,tool_call_id,deadline_at FROM "+TABLE+
                " WHERE session_pk=? AND decision='pending' AND execution_state='verifying'",
                (r,n)->new Job(user,s.thread(),r.getString(1),r.getString(2),r.getString(3),"verifying",r.getLong(4)),s.pk());
        for (var job:jobs) advance(job);
    }

    private Map<String,Object> context(long pk,String id) {
        return new LinkedHashMap<>(decode(db.queryForObject("SELECT context_ref FROM "+TABLE+
                " WHERE session_pk=? AND operation_id=?",String.class,pk,id),Map.class));
    }

    // 只收窄同一原始目标的后续动作，既不撤销当前操作，也不把撤销解释为授权。
    void cancelFollowup(InputQueue.Scope s,OperationReview.Original target,String request,String registeredName) {
        var next=tools.get(registeredName);
        if (next==null || !includes(next)) throw queue.conflict("UNKNOWN_FOLLOWUP");
        String family=target.family();
        var ctx=context(s.pk(),target.id());
        if (parentId(ctx)!=null)
            family=checkParent(s.pk(),target.id(),ctx,target.tool(),target.args()).family();
        var root=context(s.pk(),family);
        String task=(String)root.getOrDefault("task",family);
        var taskContext=context(s.pk(),task);
        var revoked=new LinkedHashMap<String,Object>();
        if (taskContext.get("withdrawn") instanceof Map<?,?> prior) prior.forEach((k,v)->revoked.put(k.toString(),v));
        revoked.put(next.bindingKey(),request);
        taskContext.put("withdrawn",revoked);
        db.update("UPDATE "+TABLE+" SET context_ref=? WHERE session_pk=? AND operation_id=?",json(taskContext),s.pk(),task);
    }

    record Feedback(String task,String goal,List<String> updates,Set<String> withdrawn,String decision,String state,
                    String service,String source,Map<?,?> snapshot,String result,Set<String> attempted,
                    @com.fasterxml.jackson.annotation.JsonIgnore Map<String,List<Map<?,?>>> stoppedObjects) {
        private static boolean identified(Set<String> keys,Map<?,?> args) {
            return !keys.isEmpty() && keys.stream().allMatch(k->{
                var value=args.get(k);
                return value instanceof Number || value instanceof String s && !s.isBlank()
                        || value instanceof List<?> list && !list.isEmpty() && list.stream().allMatch(item->
                            item instanceof Number || item instanceof String text && !text.isBlank());
            });
        }

        boolean canPropose(McpBoundTool tool) {
            if (withdrawn.contains(tool.bindingKey()) || attempted.contains(tool.bindingKey())) return false;
            var dependency=tool.dependency();
            if (dependency==null) return true;
            return "approved".equals(decision) && "succeeded".equals(state) && dependency.source().equals(source)
                    && service.equals(tool.approvalIdentity().get("serviceKey")) && result!=null && result.startsWith("{");
        }

        boolean allows(McpBoundTool tool,Map<String,Object> args) {
            if (!canPropose(tool)) return false;
            var prior=stoppedObjects.get(tool.bindingKey());
            if (prior!=null && (!identified(tool.objectFields(),args)
                    || prior.stream().anyMatch(old->sameObject(tool,args,old)))) return false;
            var dependency=tool.dependency();
            if (dependency==null) return true;
            var proof=decode(result,Map.class).get(dependency.receiptKey());
            return proof!=null && args.keySet().equals(Set.of(dependency.argument())) && proof.equals(args.get(dependency.argument()));
        }
    }

    private String message(long pk,String request) {
        String payload=db.queryForObject("SELECT payload FROM chat_input WHERE session_pk=? AND request_id=? "+
                "AND kind IN ('text','skill','choice','openui') AND state<>'withdrawn'",String.class,pk,request);
        return decode(payload,com.beyondzy.demo.web.chat.req.SubmitTurnRequest.class).message();
    }

    // 按反馈事件恢复任务根、当前调用及用户修订。跨越多次独立授权时仍指向同一用户目标。
    Feedback feedback(long pk,String request) {
        return db.queryForObject("SELECT o.decision,o.execution_state,o.result_ref,o.binding,o.operation_id,o.result_version,"+
                "o.snapshot,root.context_ref,root.operation_id,o.request_seq FROM "+TABLE+" o JOIN "+TABLE+
                " root ON root.session_pk=o.session_pk AND root.operation_id=o.family_id "+
                "WHERE o.session_pk=? AND o.feedback_request_id=? AND o.result_version>0",(r,n)->{
            if (!InputQueue.eventRequest(r.getString(5),r.getLong(6)).equals(request)) throw queue.conflict("RESULT_CHANGED");
            var binding=decode(r.getString(4),Map.class);
            var root=decode(r.getString(8),Map.class);
            String task=(String)root.getOrDefault("task",r.getString(9));
            // 旧记录没有 task，旧版最多只有一次后续调用，可由原反馈号还原来源。
            if (!root.containsKey("task") && root.get("request") instanceof String event && event.startsWith("event-op-"))
                task=db.queryForObject("SELECT family_id FROM "+TABLE+" WHERE session_pk=? AND feedback_request_id=?",String.class,pk,event);
            final String goalId=task;
            var origin=context(pk,task);
            var withdrawn=new LinkedHashSet<String>();
            var changes=new LinkedHashSet<String>();
            if (origin.get("withdrawn") instanceof Map<?,?> map) map.forEach((k,v)->{
                withdrawn.add(k.toString());
                changes.add(v.toString());
            });
            // 兼容旧版已写入的收窄决定，不能因升级而恢复依赖写入。
            if (origin.get("noticeRevokedBy") instanceof String legacy) {
                changes.add(legacy);
                tools.values().stream().filter(t->t.dependency()!=null).forEach(t->withdrawn.add(t.bindingKey()));
            }
            var attempted=new LinkedHashSet<String>();
            // 同一任务不自动重提。其他任务仅在新旧对象均可识别且不相同时允许独立提案。
            var stoppedObjects=new HashMap<String,List<Map<?,?>>>();
            db.query("SELECT o.binding,o.replaces_id,o.origin_request_id,root.operation_id,root.context_ref,"+
                    "o.snapshot,o.decision,o.execution_state FROM "+TABLE+
                    " o JOIN "+TABLE+" root ON root.session_pk=o.session_pk AND root.operation_id=o.family_id "+
                    "WHERE o.session_pk=? AND (o.request_seq<=? OR o.decision IN ('rejected','expired','cancelled') "+
                    "OR o.execution_state IN ('unknown','failed')) ORDER BY o.request_seq",row->{
                var ctx=decode(row.getString(5),Map.class);
                boolean sameTask=goalId.equals(ctx.getOrDefault("task",row.getString(4)));
                if (!sameTask && !Set.of("rejected","expired","cancelled").contains(row.getString(7))
                        && !Set.of("unknown","failed").contains(row.getString(8))) return;
                var identity=decode(row.getString(1),Map.class);
                String key=identity.get("serviceKey")+"/"+identity.get("sourceToolKey");
                if (!sameTask) {
                    var tool=tools.get(identity.get("registeredName"));
                    var args=decode(row.getString(6),Map.class);
                    if (tool==null || !tool.approvalIdentity().equals(identity) || !Feedback.identified(tool.objectFields(),args))
                        attempted.add(key);
                    else stoppedObjects.computeIfAbsent(key,k->new ArrayList<>()).add(args);
                    return;
                }
                attempted.add(key);
                if (row.getString(2)!=null || ctx.containsKey("goalRequest")
                        || ctx.containsKey("task") && !ctx.containsKey("event")) changes.add(row.getString(3));
            },pk,r.getLong(10));
            var updates=new ArrayList<String>();
            if (!changes.isEmpty()) db.query("SELECT request_id,payload FROM chat_input WHERE session_pk=? AND kind IN ('text','choice','openui') "+
                    "AND state<>'withdrawn' ORDER BY seq",row->{
                if (changes.contains(row.getString(1))) updates.add(decode(row.getString(2),
                        com.beyondzy.demo.web.chat.req.SubmitTurnRequest.class).message());
            },pk);
            return new Feedback(task,message(pk,(String)origin.getOrDefault("goalRequest",origin.get("request"))),updates,withdrawn,r.getString(1),r.getString(2),
                    (String)binding.get("serviceKey"),(String)binding.get("sourceToolKey"),decode(r.getString(7),Map.class),r.getString(3),attempted,stoppedObjects);
        },pk,request);
    }

    private static boolean blocked(ApprovalPresentation p) {
        return p.approvalBlocked() || p.fields().stream().anyMatch(field->field.displayValue().contains("摘要已截断"));
    }

    public record Card(String operationId,long version,long createdAt,long deadlineAt,String decision,String executionState,
                       ApprovalPresentation presentation,boolean canDecide,boolean reviewRequired,long seq,String replacesId) {}
    public record Page(List<Card> items,long serverNow,long interactionRevision,int total) {}
    public Page page(String thread,long after,int limit) {
        if (after<0 || limit<1 || limit>50) throw new IllegalArgumentException("分页参数无效");
        var s=queue.scope(thread,false);
        long now=clock.millis();
        if (s==null || s.hidden()) return new Page(List.of(),now,0,0);
        var items=db.query("SELECT * FROM "+TABLE+" WHERE session_pk=? AND request_seq>? ORDER BY request_seq LIMIT ?",(r,i)->{
            var p=decode(r.getString("presentation"),ApprovalPresentation.class);
            String state=r.getString("execution_state");
            return new Card(r.getString("operation_id"),r.getLong("version"),r.getLong("created_at"),r.getLong("deadline_at"),
                    r.getString("decision"),state,p,"waiting".equals(state) && now<r.getLong("deadline_at") && !blocked(p),"review".equals(r.getString("source")),r.getLong("request_seq"),r.getString("replaces_id"));
        },s.pk(),after,limit);
        return new Page(items,now,s.rev(),db.queryForObject("SELECT COUNT(*) FROM "+TABLE+" WHERE session_pk=? AND decision='pending'",Integer.class,s.pk()));
    }

    private record Job(String user,String thread,String id,String turn,String call,String state,long deadline) {}
    void tick() {
        if (attachments!=null && clock.millis()>=nextCleanup) {
            nextCleanup=clock.millis()+60000;
            attachments.clean();
        }
        var jobs=db.query("SELECT s.user_id,s.session_id,o.* FROM "+TABLE+" o JOIN agent_session s ON s.id=o.session_pk "+
                "WHERE execution_state IN ('verifying','ready') OR (decision='pending' AND deadline_at<=?)",
                (r,i)->new Job(r.getString(1),r.getString(2),r.getString("operation_id"),r.getString("origin_turn_id"),
                        r.getString("tool_call_id"),r.getString("execution_state"),r.getLong("deadline_at")),clock.millis());
        for (var job:jobs) {
            try { UserContext.run(job.user,()->advance(job)); }
            catch (RuntimeException e) { queue.recoveryFailures.increment(); }
        }
    }

    private boolean paired(Job job) {
        var log=sessions.log(job.thread);
        boolean result=false;
        for (var e:log.scan(0,log.head().seq())) {
            if (!job.turn.equals(e.turnId())) continue;
            if ("tool/result".equals(e.type())) {
                for (var block:Payloads.message(e.data().get("message")).getContentBlocks(ToolResultBlock.class))
                    if (job.call.equals(block.getId()) && OperationMiddleware.NAME.equals(block.getName())
                            && block.getState()==ToolResultState.SUCCESS) result=true;
            }
            if (result && "turn/output".equals(e.type()) && "completed".equals(e.data().get("status"))) {
                var msg=Payloads.message(e.data().get("message"));
                return Boolean.TRUE.equals(msg.getMetadata().get(MessageMetadataKeys.TOOL_RETURN_DIRECT))
                        && msg.getTextContent().contains(job.id);
            }
        }
        return false;
    }

    private void advance(Job job) {
        if ("ready".equals(job.state)) {
            if (claiming && scheduled.add(job.id)) workers.execute(()->{
                try { UserContext.run(job.user,()->execute(job)); }
                finally { scheduled.remove(job.id); }
            });
            return;
        }
        boolean verified="verifying".equals(job.state) && clock.millis()<job.deadline && paired(job);
        queue.tx.executeWithoutResult(tx->{
            var s=queue.scope(job.thread,true);
            long now=clock.millis();
            int changed=0;
            if (now>=job.deadline) changed=db.update("UPDATE "+TABLE+" SET decision='expired',execution_state='skipped',"+
                    "version=version+1,source='timeout',decided_at=?,cutoff_seq=? WHERE session_pk=? AND operation_id=? AND decision='pending'",now,s.seq(),s.pk(),job.id);
            else if (verified) changed=db.update("UPDATE "+TABLE+" SET execution_state='waiting',version=version+1 "+
                    "WHERE session_pk=? AND operation_id=? AND execution_state='verifying' AND decision='pending'",s.pk(),job.id);
            if (changed>0) {
                if (now>=job.deadline && !closeCheck(s,job.id,"skipped",now)) queue.feedback(s,job.id,1,"expired","skipped",now);
                bump(s.pk());
            }
        });
    }

    public boolean exists(String thread,String id) {
        if (!id.startsWith("op-")) return false;
        var s=queue.scope(thread,false);
        return s!=null && !s.hidden() && db.queryForObject("SELECT COUNT(*) FROM "+TABLE+
                " WHERE session_pk=? AND operation_id=?",Integer.class,s.pk(),id)==1;
    }

    void releaseReview(InputQueue.Scope s,String request,String only) {
        // 与受理、按钮共用会话锁。每条输入只消除自己的影响，不能替其他输入作判断。
        var rows=db.queryForList("SELECT approval_review FROM chat_input WHERE session_pk=? AND request_id=? AND approval_review IS NOT NULL",
                String.class,s.pk(),request);
        if (rows.isEmpty()) return;
        var targets=Arrays.asList(decode(rows.getFirst(),OperationReview.Target[].class));
        var remaining=targets.stream().filter(t->only!=null && !only.equals(t.operationId())).toList();
        db.update("UPDATE chat_input SET approval_review=? WHERE session_pk=? AND request_id=?",
                remaining.isEmpty()?null:json(remaining),s.pk(),request);
        for (var target:targets) {
            if (remaining.contains(target)) continue;
            var id=target.operationId();
            var unresolved=db.queryForList("SELECT i.approval_review FROM chat_input i JOIN "+TABLE+" o ON o.session_pk=i.session_pk "+
                    "JOIN chat_input origin ON origin.session_pk=o.session_pk AND origin.request_id=o.origin_request_id "+
                    "WHERE i.session_pk=? AND o.operation_id=? AND i.seq>origin.seq AND i.approval_review IS NOT NULL AND i.state<>'withdrawn'",
                    String.class,s.pk(),id);
            if (unresolved.stream().flatMap(r->Arrays.stream(decode(r,OperationReview.Target[].class))).anyMatch(t->id.equals(t.operationId()))) continue;
            // 只解除复核，不替用户提交决定，也不续期。
            if (db.update("UPDATE "+TABLE+" SET source=NULL WHERE session_pk=? AND operation_id=? AND decision='pending' AND source='review'",
                    s.pk(),id)>0) bump(s.pk());
        }
    }

    void review(InputQueue.Scope s,String request) {
        var targets=db.query("SELECT operation_id,version FROM "+TABLE+" WHERE session_pk=? AND decision='pending'",
                (r,i)->Map.of("operationId",r.getString(1),"version",r.getLong(2)),s.pk());
        if (targets.isEmpty()) return;
        db.update("UPDATE chat_input SET approval_review=? WHERE session_pk=? AND request_id=?",json(targets),s.pk(),request);
        db.update("UPDATE "+TABLE+" SET source='review',version=version+1 WHERE session_pk=? AND decision='pending'",s.pk());
    }

    public record Answer(int status,String decision,String executionState,long version) {}
    public Answer answer(String thread,String id,com.beyondzy.demo.web.chat.req.ApprovalAnswerRequest body) {
        if (body.expectedVersion()==null || body.decisionId()==null || !body.decisionId().matches("[a-zA-Z0-9_-]{1,80}")
                || !("approved".equals(body.decision()) || "rejected".equals(body.decision()))
                || body.reason()!=null || body.action()!=null) throw new IllegalArgumentException("请核对审批版本及决定");
        return queue.tx.execute(tx->{
            var s=queue.scope(thread,true);
            if (s.hidden()) throw queue.conflict("SESSION_UNAVAILABLE");
            var current=db.queryForObject("SELECT * FROM "+TABLE+" WHERE session_pk=? AND operation_id=?",
                    (r,i)->new Answer(409,r.getString("decision"),r.getString("execution_state"),r.getLong("version")),s.pk(),id);
            var duplicate=db.query("SELECT operation_id,decision,decision_version,decision_reviewed,review_id,review_version FROM "+TABLE+
                    " WHERE session_pk=? AND (decision_id=? OR review_id=?)",(r,i)->{
                if (!id.equals(r.getString(1))) return current;
                if (body.decisionId().equals(r.getString(5))) {
                    if (!"pending".equals(current.decision) || !"approved".equals(body.decision())
                            || Boolean.TRUE.equals(body.reviewed()) || body.expectedVersion()!=r.getLong(6)) return current;
                    return new Answer(202,"pending","review",current.version);
                }
                if (!body.decision().equals(r.getString(2)) || body.expectedVersion()!=r.getLong(3)
                        || Boolean.TRUE.equals(body.reviewed())!=r.getBoolean(4)) return current;
                return new Answer(200,current.decision,current.executionState,current.version);
            },s.pk(),body.decisionId(),body.decisionId());
            if (!duplicate.isEmpty() && !"pending".equals(current.decision)) return duplicate.getFirst();
            if (!"pending".equals(current.decision)) return current;
            long now=clock.millis();
            long deadline=db.queryForObject("SELECT deadline_at FROM "+TABLE+" WHERE session_pk=? AND operation_id=?",Long.class,s.pk(),id);
            boolean late=now>=deadline;
            boolean approve=!late && "approved".equals(body.decision());
            if (!late && !duplicate.isEmpty()) return duplicate.getFirst();
            if (!late && (body.expectedVersion()!=current.version || !"waiting".equals(current.executionState))) return current;
            if (approve) {
                var flags=db.queryForObject("SELECT presentation,source,review_id FROM "+TABLE+" WHERE session_pk=? AND operation_id=?",
                        (r,i)->new boolean[]{blocked(decode(r.getString(1),ApprovalPresentation.class)),
                                "review".equals(r.getString(2)),r.getString(3)!=null},s.pk(),id);
                if (flags[0]) return current;
                if (flags[1] && !Boolean.TRUE.equals(body.reviewed())) {
                    if (flags[2]) return current;
                    // 不把尚未核对的点击当作批准。隔离试点采用显式二次复核，不根据模型沉默放行。
                    db.update("UPDATE "+TABLE+" SET review_id=?,review_at=?,review_version=?,cutoff_seq=? WHERE session_pk=? AND operation_id=?",
                            body.decisionId(),now,current.version,s.seq(),s.pk(),id);
                    bump(s.pk());
                    return new Answer(202,"pending","review",current.version);
                }
            }
            String decision=late?"expired":body.decision();
            String state=approve?"ready":"skipped";
            db.update("UPDATE "+TABLE+" SET version=version+1,decision=?,source=?,decided_at=?,decision_id=?,decision_version=?,decision_reviewed=?,cutoff_seq=?,execution_state=? "+
                    "WHERE session_pk=? AND operation_id=?",decision,late?"timeout":"button",now,late?null:body.decisionId(),current.version,Boolean.TRUE.equals(body.reviewed()),s.seq(),state,s.pk(),id);
            if (!approve && !closeCheck(s,id,state,now)) queue.feedback(s,id,1,decision,state,now);
            bump(s.pk());
            return new Answer(late?409:200,decision,state,current.version+1);
        });
    }

    private final java.util.concurrent.ExecutorService workers=java.util.concurrent.Executors.newFixedThreadPool(2,
            Thread.ofPlatform().daemon().name("approval-execution-",0).factory());
    private final Set<String> scheduled=java.util.concurrent.ConcurrentHashMap.newKeySet();
    void close() { workers.shutdown(); }

    public static final class Claim {
        private final String user;
        private final McpBoundTool tool;
        private Map<String,Object> args;
        private final boolean checked;
        public boolean checked() { return checked; }
        private Claim(String user,McpBoundTool tool,Map<String,Object> args,boolean checked) {
            this.checked=checked;
            this.user=user;
            this.tool=tool;
            this.args=args;
        }
        public String user() { return user; }
        public synchronized Map<String,Object> consume(McpBoundTool target) {
            if (tool!=target || args==null) throw new IllegalStateException("领取无效");
            var value=args;
            args=null;
            return value;
        }
    }

    // 复查是服务端从已批准操作派生的单独读操作，不接受模型指定父项、查询参数或回执。
    private boolean permitted(Job job,McpBoundTool tool,Map<String,Object> args) {
        if (!includes(tool) || !tool.supportsOperation(job.user,args)) return false;
        var d=new io.agentscope.core.permission.PermissionEngine(sessions.operationPermissions(job.thread))
                .checkPermission(tool,args).block(java.time.Duration.ofSeconds(5));
        return d!=null && d.getBehavior()==io.agentscope.core.permission.PermissionBehavior.ASK && d.getUpdatedInput()==null;
    }

    private void requestCheck(Job job,Frozen parent,String attempt,McpBoundTool parentTool,McpOperationPolicy.Check check) {
        var query=check.args();
        var search=tools.values().stream().filter(t->check.name().equals(t.sourceName()) && !t.writes()
                && parentTool.approvalIdentity().get("serviceKey").equals(t.approvalIdentity().get("serviceKey")))
                .findFirst().orElseThrow();
        if (!permitted(job,search,query)) throw queue.conflict("ROOM_CHECK_BLOCKED");
        String id="op-"+UUID.randomUUID();
        var call=ToolUseBlock.builder().id("check-"+id).name(search.getName()).input(query).build();
        var display=ApprovalPresentations.create(call,job.turn,List.of(),search.approvalIdentity(),
                search.approvalSchema(),search.approvalSettings(),false);
        if (blocked(display)) throw queue.conflict("ROOM_CHECK_INCOMPLETE");
        String binding=json(new TreeMap<>(search.approvalIdentity()));
        String snapshot=json(new TreeMap<>(query));
        queue.tx.executeWithoutResult(tx->{
            var s=queue.scope(job.thread,true,job.user);
            var context=new LinkedHashMap<Object,Object>(parent.context);
            context.put("check",id);
            if (s.hidden() || db.update("UPDATE "+TABLE+" SET execution_state='rechecking',context_ref=?,attempt_id=NULL "+
                    "WHERE session_pk=? AND operation_id=? AND execution_state='running' AND attempt_id=? AND snapshot_hash=?",
                    json(context),s.pk(),job.id,attempt,parent.hash)!=1)
                throw queue.conflict("BOOKING_CHANGED");
            var original=decode(db.queryForObject("SELECT presentation FROM "+TABLE+" WHERE session_pk=? AND operation_id=?",
                    String.class,s.pk(),job.id),ApprovalPresentation.class);
            var fields=new ArrayList<>(display.fields());
            original.fields().stream().limit(5).forEach(field->fields.add(new ApprovalPresentation.Field(
                    "parent:"+field.key(),"原操作 · "+field.label(),field.displayValue(),List.of(),field.sourceRefs())));
            var card=new ApprovalPresentation(1,"snapshot",display.generatedAt(),call.getId(),job.turn,display.toolIdentity(),
                    display.configVersion(),check.title(),check.impact(),fields,false,List.of(),display.actions());
            long seq=db.queryForObject("SELECT COALESCE(MAX(request_seq),0)+1 FROM "+TABLE+" WHERE session_pk=?",Long.class,s.pk());
            long now=clock.millis();
            db.update("INSERT INTO "+TABLE+" (session_pk,operation_id,origin_turn_id,tool_call_id,origin_request_id,request_seq,"+
                    "binding,snapshot,snapshot_hash,presentation,context_ref,family_id,created_at,deadline_at,execution_state) "+
                    "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,'waiting')",s.pk(),id,job.turn,call.getId(),parent.request,seq,binding,snapshot,
                    InputQueue.sha256(binding+"|"+snapshot),json(card),json(Map.of("parent",job.id,"hash",parent.hash)),id,now,now+300000);
            bump(s.pk());
        });
    }

    private record ParentSource(String id,String family,String turn,String call) {}

    static Object parentId(Map<?,?> context) {
        return context.containsKey("parent")?context.get("parent"):context.get("booking");
    }

    // 仅由系统派生的复查卡可以回溯原操作。取消后续步骤与执行共用双向核验。
    @SuppressWarnings("unchecked")
    private ParentSource checkParent(long pk,String child,Map<?,?> context,McpBoundTool tool,Map<String,Object> args) {
        if (!(parentId(context) instanceof String parentOperation) || tool.writes())
            throw queue.conflict("NOT_RESERVATION_CHECK");
        return db.queryForObject("SELECT origin_turn_id,tool_call_id,binding,snapshot,snapshot_hash,context_ref,family_id FROM "+TABLE+
                " WHERE session_pk=? AND operation_id=? AND decision='approved' AND execution_state='rechecking'",(r,i)->{
            String binding=r.getString(3), snapshot=r.getString(4);
            var identity=decode(binding,Map.class);
            var parent=tools.get(identity.get("registeredName"));
            if (!includes(parent) || !identity.equals(parent.approvalIdentity())) throw queue.conflict("BINDING_CHANGED");
            var check=parent.policy().check(parent.sourceName(),decode(snapshot,Map.class));
            if (!child.equals(decode(r.getString(6),Map.class).get("check"))
                    || !r.getString(5).equals(context.get("hash"))
                    || !r.getString(5).equals(InputQueue.sha256(binding+"|"+snapshot))
                    || check==null || !tool.sourceName().equals(check.name())
                    || !tool.approvalIdentity().get("serviceKey").equals(identity.get("serviceKey"))
                    || !check.args().equals(args))
                throw queue.conflict("ROOM_CHECK_CHANGED");
            return new ParentSource(parentOperation,r.getString(7),r.getString(1),r.getString(2));
        },pk,parentOperation);
    }

    private boolean pairedSource(Job job,Frozen frozen,McpBoundTool tool,Map<String,Object> args) {
        if (parentId(frozen.context)==null) return paired(job);
        var parent=checkParent(frozen.pk,job.id,frozen.context,tool,args);
        return paired(new Job(job.user,job.thread,parent.id,parent.turn,parent.call,"rechecking",0));
    }

    // 子操作终态与父操作接续同一事务提交。只反馈原操作一次，避免把复查结果当作独立任务。
    boolean closeCheck(InputQueue.Scope s,String id,String state,long now) {
        var child=db.queryForObject("SELECT context_ref,decision FROM "+TABLE+" WHERE session_pk=? AND operation_id=?",
                (r,i)->new String[]{r.getString(1),r.getString(2)},s.pk(),id);
        var ctx=decode(child[0],Map.class);
        if (!(parentId(ctx) instanceof String parentOperation)) return false;
        var parent=decode(db.queryForObject("SELECT context_ref FROM "+TABLE+" WHERE session_pk=? AND operation_id=?",
                String.class,s.pk(),parentOperation),Map.class);
        if (!id.equals(parent.get("check"))) throw queue.conflict("ROOM_CHECK_CHANGED");
        boolean ready="succeeded".equals(state);
        var link=new LinkedHashMap<>(parent);
        link.put("checkedAt",now);
        var reason=ready?null:json(Map.of("checkDecision",child[1],"checkState",state,"operationSent",false));
        if (db.update("UPDATE "+TABLE+" SET execution_state=?,context_ref=?,result_ref=? WHERE session_pk=? AND operation_id=? "+
                "AND decision='approved' AND execution_state='rechecking' AND snapshot_hash=?",
                ready?"ready":"failed",json(link),reason,s.pk(),parentOperation,ctx.get("hash"))!=1) throw queue.conflict("BOOKING_CHANGED");
        if (!ready) queue.feedback(s,parentOperation,1,"approved","failed",now);
        return true;
    }

    @SuppressWarnings("unchecked")
    private boolean checkReceipt(Job job,Frozen frozen,McpBoundTool tool,Map<String,Object> args) {
        var check=tool.requiredCheck(args);
        if (check==null || !(frozen.context.get("checkedAt") instanceof Number at)) return false;
        var expected=check.args();
        return db.queryForObject("SELECT binding,snapshot,snapshot_hash,result_ref,context_ref FROM "+TABLE+
                " WHERE session_pk=? AND operation_id=? AND decision='approved' AND execution_state='succeeded'",(r,i)->{
            var identity=decode(r.getString(1),Map.class);
            var search=tools.get(identity.get("registeredName"));
            var ctx=decode(r.getString(5),Map.class);
            long age=clock.millis()-at.longValue();
            return age>=0 && age<=30000 && job.id.equals(parentId(ctx)) && frozen.hash.equals(ctx.get("hash"))
                    && includes(search) && check.name().equals(search.sourceName()) && !search.writes()
                    && identity.equals(search.approvalIdentity()) && identity.get("serviceKey").equals(tool.approvalIdentity().get("serviceKey"))
                    && r.getString(3).equals(InputQueue.sha256(r.getString(1)+"|"+r.getString(2)))
                    && expected.equals(decode(r.getString(2),Map.class)) && permitted(job,search,expected)
                    && tool.policy().accepts(tool.sourceName(),args,decode(r.getString(4),Map.class));
        },frozen.pk,frozen.context.get("check"));
    }

    private record Frozen(String binding,String snapshot,String hash,long pk,String request,String sourceRequest,Map<?,?> context) {}
    @SuppressWarnings("unchecked")
    private void execute(Job job) {
        String attempt=UUID.randomUUID().toString();
        var frozen=queue.tx.execute(tx->{
            var s=queue.scope(job.thread,true);
            if (s.hidden() || db.update("UPDATE "+TABLE+" SET execution_state='running',attempt_id=? WHERE session_pk=? "+
                    "AND operation_id=? AND decision='approved' AND execution_state='ready'",attempt,s.pk(),job.id)!=1) return null;
            bump(s.pk());
            return db.queryForObject("SELECT o.binding,o.snapshot,o.snapshot_hash,root.origin_request_id,o.context_ref,root.context_ref FROM "+TABLE+
                    " o JOIN "+TABLE+" root ON root.session_pk=o.session_pk AND root.operation_id=o.family_id WHERE o.session_pk=? AND o.operation_id=?",
                    (r,i)->new Frozen(r.getString(1),r.getString(2),r.getString(3),s.pk(),
                            r.getString(4),(String)decode(r.getString(6),Map.class).getOrDefault("choiceEvent",r.getString(4)),
                            decode(r.getString(5),Map.class)),s.pk(),job.id);
        });
        if (frozen==null) return;
        String result="failed";
        String reference=attempt;
        try {
            var binding=decode(frozen.binding,Map.class);
            var tool=tools.get(binding.get("registeredName"));
            Map<String,Object> args=decode(frozen.snapshot,Map.class);
            if (includes(tool) && tool.approvalIdentity().equals(binding)
                    && InputQueue.sha256(frozen.binding+"|"+frozen.snapshot).equals(frozen.hash)
                    && (frozen.sourceRequest.startsWith("event-op-") && parentId(frozen.context)==null
                        ? feedback(frozen.pk,frozen.sourceRequest).allows(tool,args) : tool.dependency()==null)
                    && permitted(job,tool,args) && pairedSource(job,frozen,tool,args)) {
                boolean checked=frozen.context.containsKey("check");
                var check=tool.requiredCheck(args);
                if (!checked && check!=null) {
                    requestCheck(job,frozen,attempt,tool,check);
                    return;
                }
                if (!checked || checkReceipt(job,frozen,tool,args)) {
                    // 从出站边界起异常均保留未知，不允许重新领取。
                    result="unknown";
                    var receipt=tool.execute(new Claim(job.user,tool,args,checked));
                    if (receipt.success()) {
                        reference=json(receipt.body());
                        result="succeeded";
                    }
                    else if ("BLOCKED".equals(receipt.code())) result="failed";
                } else reference=json(Map.of("check","unavailable_or_stale","operationSent",false));
            }
        } catch (RuntimeException failure) { queue.recoveryFailures.increment(); }
        finish(job,attempt,result,reference);
    }

    private void finish(Job job,String attempt,String result,String reference) {
        queue.tx.executeWithoutResult(tx->{
            var s=queue.scope(job.thread,true);
            if (db.update("UPDATE "+TABLE+" SET execution_state=?,result_ref=? WHERE session_pk=? AND operation_id=? "+
                    "AND execution_state='running' AND attempt_id=?",result,reference,s.pk(),job.id,attempt)!=1) return;
            if (!closeCheck(s,job.id,result,clock.millis())) queue.feedback(s,job.id,1,"approved",result,clock.millis());
            bump(s.pk());
        });
    }
}
