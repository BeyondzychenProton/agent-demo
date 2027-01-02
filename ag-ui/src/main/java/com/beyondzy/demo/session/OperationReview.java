package com.beyondzy.demo.session;

import static com.beyondzy.demo.readmodel.ReadModelStore.*;
import com.beyondzy.demo.contract.ApprovalPresentation;
import com.beyondzy.demo.mcp.McpBoundTool;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.*;
import io.agentscope.core.session.SessionRecorder;
import io.agentscope.core.tool.*;
import java.util.*;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** 模型只能处理本次输入受理时捕获的目标。核对动作没有同意或拒绝权限。 */
final class OperationReview extends ToolBase {
    static final String NAME="review_pending_operation";
    private final ChatSessions sessions;
    OperationReview(ChatSessions sessions) {
        super(ToolBase.builder().name(NAME).readOnly(false).description(
                "按本轮原话核对操作，单独调用。keep 仅保留，clarify 澄清，replace 用 changes 填要修改的 Schema 字段及最终值。"+
                "cancel 默认取消当前待办；仅撤销未来一步时用 scope=followup 并指定 followupTool 注册名，保留当前操作。"+
                "引用、否定、假设、歧义不得取消。聊天不能批准。new_request 和 retry 只关联已结束操作，不授予执行权限。")
                .inputSchema(Map.of("type","object","properties",Map.of(
                        "operationId",Map.of("type","string","description","本轮摘要里的 P 编号"),
                        "version",Map.of("type","integer"),
                        "action",Map.of("type","string","enum",List.of("keep","clarify","cancel","replace","new_request","retry")),
                        "scope",Map.of("type","string","enum",List.of("current","followup")),
                        "followupTool",Map.of("type","string","description","要撤销的后续工具注册名"),
                        "evidence",Map.of("type","string","description","用户本轮原话中的新目标片段或明确重试的 P 编号"),
                        "target",Map.of("type","string","description","工具 Schema 中对应的新对象值"),
                        "changes",Map.of("type","object","additionalProperties",true,"description","只填原工具 Schema 声明的修改字段。名单只能按原顺序删减，正文只写纯文本。")),
                        "required",List.of("operationId","version","action"),"additionalProperties",false)));
        this.sessions=sessions;
    }

    record Relation(String request,String id,String family,long version,boolean retry,String evidence,String target) {}
    record Target(String operationId,long version) {}
    record Pending(String operationId,long version,String name,String registeredName,long deadline,List<String> fields,long seq,long currentVersion) {
        String ref() { return "P"+seq; }
        Map<String,Object> summary() {
            return Map.of("operationId",ref(),"version",version,"name",name,"tool",registeredName,"deadline",deadline,"fields",fields);
        }
    }
    record Original(String id,String family,McpBoundTool tool,Map<String,Object> args) {}

    static List<Pending> pending(InputQueue q,InputQueue.Scope scope,String request) {
        if (scope==null || scope.hidden() || request==null) return List.of();
        var rows=q.db.queryForList("SELECT approval_review FROM chat_input WHERE session_pk=? AND request_id=? "+
                "AND kind='text' AND state<>'withdrawn' AND approval_review IS NOT NULL",String.class,scope.pk(),request);
        if (rows.isEmpty()) return List.of();
        var result=new ArrayList<Pending>();
        // 参数变更会生成新操作号。后来输入只改变卡片版本，不能抹去本条消息看到的原操作。
        for (var t:decode(rows.getFirst(),Target[].class)) {
            result.addAll(q.db.query("SELECT presentation,deadline_at,request_seq,version FROM chat_approval_operation WHERE session_pk=? "+
                    "AND operation_id=? AND version>=? AND decision='pending' AND execution_state='waiting'",(r,i)->{
                var p=decode(r.getString(1),ApprovalPresentation.class);
                return new Pending(t.operationId,t.version+1,p.operationName(),p.toolIdentity().get("registeredName"),r.getLong(2),p.fields().stream()
                        .limit(4).map(f->f.label()+"="+f.displayValue().substring(0,Math.min(120,f.displayValue().length()))).toList(),r.getLong(3),r.getLong(4));
            },scope.pk(),t.operationId,t.version+1));
        }
        return result;
    }

    private record Candidate(String id,String ref,String name,Map<?,?> args) {}

    static List<String> references(String text) {
        return java.util.regex.Pattern.compile("(?i)(?<![a-z0-9_])P[0-9]+(?![a-z0-9_])").matcher(text)
                .results().map(m->m.group().toUpperCase(Locale.ROOT)).distinct().toList();
    }

    private static void requireTarget(InputQueue q,InputQueue.Scope scope,String request,Pending selected,String action) {
        String payload=q.db.queryForObject("SELECT payload FROM chat_input WHERE session_pk=? AND request_id=? AND kind='text'",
                String.class,scope.pk(),request);
        String text=decode(payload,com.beyondzy.demo.web.chat.req.SubmitTurnRequest.class).message().strip();
        var candidates=q.db.query("SELECT operation_id,request_seq,presentation,snapshot FROM chat_approval_operation "+
                "WHERE session_pk=? AND decision='pending'",(r,i)->new Candidate(r.getString(1),"P"+r.getLong(2),
                decode(r.getString(3),ApprovalPresentation.class).operationName(),decode(r.getString(4),Map.class)),scope.pk());
        var refs=references(text);
        if (text.matches("(?s).*(?:不要取消|不要撤销|不用取消|不取消|别取消|别撤销|不修改|不要修改|[“「‘\"].*(?:取消|撤销|改成)).*"))
            throw q.conflict("AMBIGUOUS_TARGET");
        if (refs.isEmpty() && candidates.stream().filter(c->c.name.equals(selected.name)).count()==1) return;
        if (!refs.isEmpty() && !refs.equals(List.of(selected.ref()))) throw q.conflict("AMBIGUOUS_TARGET");
        var matched=new HashSet<String>();
        for (var candidate:candidates) {
            if (!candidate.name.equals(selected.name)) continue;
            var keys=new ArrayList<String>();
            keys.add(candidate.ref);
            for (Object value:candidate.args.values())
                if (value instanceof String key && !key.isBlank()) keys.add(key);
            if (!refs.isEmpty()?refs.contains(candidate.ref):keys.stream().anyMatch(text::contains)) matched.add(candidate.id);
        }
        if (!matched.equals(Set.of(selected.operationId))) throw q.conflict("AMBIGUOUS_TARGET");
    }

    @Override public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        return Mono.fromCallable(()->{
            var ctx=param.getRuntimeContext();
            String action=Objects.toString(param.getInput().get("action"),"");
            if (Set.of("new_request","retry").contains(action)) {
                var ops=sessions.operations();
                var scope=sessions.inputs().scope(ctx.getSessionId(),false,ctx.getUserId());
                String request=(String)sessions.turnUiMetadata(ctx).get("chat_input_request_id");
                var input=param.getInput();
                if (request==null || !ops.enabled(ctx.getSessionId()) || !(input.get("evidence") instanceof String evidence)
                        || evidence.isBlank()) return ToolResultBlock.error("请澄清本次用户请求");
                var old=ops.stopped(scope).stream().filter(o->o.ref().equals(input.get("operationId"))
                        && Long.toString(o.version()).equals(String.valueOf(input.get("version")))).findFirst().orElseThrow();
                ctx.put(Relation.class,new Relation(request,old.id(),old.family(),old.version(),"retry".equals(action),
                        evidence,Objects.toString(input.get("target"),"")));
                return ToolResultBlock.text("仅记录本轮与历史操作的关系，请单独提出待审批工具调用，未执行。");
            }
            if (!Set.of("cancel","keep","clarify").contains(action)) return ToolResultBlock.error("请单独修改待办");
            verify(sessions,ctx,param.getInput(),action);
            return ToolResultBlock.text(switch(action) {
                case "cancel" -> "followup".equals(param.getInput().get("scope"))?"已撤销指定后续步骤，保留当前操作":"已取消该待办，未执行，保留其他工作";
                case "clarify" -> "请澄清具体目标，原审批仍需复核";
                default -> "本条消息不改变该待办，继续回答用户。审批仍由用户决定。";
            });
        }).subscribeOn(Schedulers.boundedElastic())
                .onErrorResume(StaleCard.class,e->Mono.just(ToolResultBlock.error(e.getMessage())))
                .onErrorReturn(ToolResultBlock.error("未变更待办。请澄清具体目标，提供卡片 P 编号或唯一对象。"));
    }

    private static final class StaleCard extends RuntimeException {
        StaleCard(List<Pending> cards) {
            super("未变更，编号或版本不匹配。本轮待办："+cards.stream().map(c->c.ref()+" version="+c.version()).toList()
                    +"。仅在原话目标唯一且明确时核对后再调用，用户指定其他编号或存在歧义时先澄清。");
        }
    }

    @SuppressWarnings("unchecked")
    static Original verify(ChatSessions sessions,RuntimeContext ctx,Map<String,Object> input,String action) {
        var ops=Objects.requireNonNull(sessions.operations());
        String thread=ctx.getSessionId();
        if (!ops.enabled(thread) || SessionRecorder.from(ctx)==null) throw new IllegalStateException();
        String request=(String)sessions.turnUiMetadata(ctx).get("chat_input_request_id");
        var q=sessions.inputs();
        return q.tx.execute(tx->{
            var scope=q.scope(thread,true,ctx.getUserId());
            var targets=pending(q,scope,request);
            long now=ops.now();
            var target=targets.stream().filter(t->(t.ref().equals(input.get("operationId")) || t.operationId.equals(input.get("operationId")))
                    && Long.toString(t.version).equals(String.valueOf(input.get("version"))) && t.deadline>now).findFirst().orElseThrow(()->new StaleCard(targets));
            if ("clarify".equals(action)) return null;
            if ("keep".equals(action)) {
                ops.releaseReview(scope,request,target.operationId);
                return null;
            }
            // 同名时用原始用户消息作证，不能由模型先 keep 其他项来消除歧义。
            requireTarget(q,scope,request,target,action);
            var original=q.db.queryForObject("SELECT family_id,binding,snapshot,snapshot_hash,context_ref FROM chat_approval_operation "+
                    "WHERE session_pk=? AND operation_id=?",(r,i)->{
                if ("replace".equals(action) && ApprovalOperations.parentId(decode(r.getString(5),Map.class))!=null)
                    throw q.conflict("DERIVED_CHECK_IMMUTABLE");
                String binding=r.getString(2), snapshot=r.getString(3);
                var identity=decode(binding,Map.class);
                var tool=ops.tool((String)identity.get("registeredName"));
                if (!ops.includes(tool) || !tool.approvalIdentity().equals(identity)
                        || !InputQueue.sha256(binding+"|"+snapshot).equals(r.getString(4))) throw q.conflict("BINDING_CHANGED");
                return new Original(target.operationId,r.getString(1),tool,new LinkedHashMap<>(decode(snapshot,Map.class)));
            },scope.pk(),target.operationId);
            if ("followup".equals(input.get("scope"))) {
                if (!"cancel".equals(action) || !(input.get("followupTool") instanceof String name))
                    throw q.conflict("INVALID_FOLLOWUP");
                ops.cancelFollowup(scope,original,request,name);
                ops.releaseReview(scope,request,target.operationId);
                return null;
            }
            if (input.containsKey("followupTool") || !"current".equals(input.getOrDefault("scope","current")))
                throw q.conflict("INVALID_SCOPE");
            if ("replace".equals(action)) {
                if (!(input.get("changes") instanceof Map<?,?> changes) || changes.isEmpty()
                        || !original.tool.applyChanges(original.args,changes,ctx.getUserId())) throw q.conflict("INVALID_CHANGE");
            } else if (!"cancel".equals(action)) throw q.conflict("INVALID_CHANGE");
            if (q.db.update("UPDATE chat_approval_operation SET decision=?,source='chat',execution_state='skipped',decided_at=?,cutoff_seq=?,version=version+1 "+
                    "WHERE session_pk=? AND operation_id=? AND version=? AND decision='pending' AND execution_state='waiting' AND deadline_at>?",
                    "cancel".equals(action)?"cancelled":"superseded",now,scope.seq(),scope.pk(),target.operationId,target.currentVersion,now)!=1)
                throw q.conflict("VERSION_CHANGED");
            if ("cancel".equals(action)) ops.closeCheck(scope,target.operationId,"skipped",now);
            q.db.update("UPDATE agent_session SET interaction_revision=interaction_revision+1 WHERE id=?",scope.pk());
            return original;
        });
    }
}
