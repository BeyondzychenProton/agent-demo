package com.beyondzy.demo.session;

import com.beyondzy.demo.contract.ThreadView;
import com.beyondzy.demo.contract.UserContext;
import io.agentscope.core.session.*;
import io.agentscope.harness.agent.session.AgentSession;
import io.agentscope.harness.agent.session.SessionAnswer;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.JdbcTemplate;

/** 决定与 SDK 交付分开。所有写操作先进入同一会话的 HitlService.coordinated。 */
public final class ApprovalDecisions {
    static final String EXPIRED = "审批已超时，本次操作未执行";
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(ApprovalDecisions.class);
    private final Clock clock;
    private final ChatSessions sessions;
    private final HitlService hitl;
    private final InputQueue inputs;
    private final JdbcTemplate db;
    private final String agent;
    private record Key(String user,String thread) {}
    private final Set<Key> discovery = ConcurrentHashMap.newKeySet();
    private record Row(String id,String turn,long requested,long deadline,String source,String action,
                       String reason,Long decided,String state,String command,boolean reminder) {
        boolean pending() { return "pending".equals(state); }
    }

    ApprovalDecisions(ChatSessions sessions,HitlService hitl,InputQueue inputs,String agent,Clock clock) {
        this.sessions=sessions;
        this.hitl=hitl;
        this.inputs=inputs;
        this.agent=agent;
        this.clock=clock;
        db=inputs.db;
    }

    public long now() { return clock.millis(); }

    void watch(String thread) { discovery.add(new Key(sessions.activeUserId(),thread)); }

    record Inventory(long pending,long alreadyExpired,long unreadable) {}

    // 只从已登记归属读取原始请求。已有 SDK 答复或已持久决定不再计入待决。
    Inventory inventory() {
        long[] totals=new long[3];
        long at=now();
        for (var key:discovery) {
            try {
                UserContext.run(key.user,()->{
                    var log=sessions.log(key.thread);
                    var pending=SessionInteractions.pending(log);
                    if (pending.isEmpty()) return;
                    var saved=rows(inputs.scope(key.thread,false).pk());
                    var answered=new HashSet<String>();
                    for (var command:new SessionInbox(log).snapshot().commands())
                        if ("respond".equals(command.kind())) answered.addAll(command.requestIds());
                    pending.forEach((id,event)->{
                        if (!"confirmation".equals(event.data().get("kind")) || answered.contains(id)
                                || saved.containsKey(id) && !saved.get(id).pending()) return;
                        totals[0]++;
                        if (event.occurredAt()<=at-180000L) totals[1]++;
                    });
                });
            } catch (RuntimeException unavailable) { totals[2]++; }
        }
        return new Inventory(totals[0],totals[1],totals[2]);
    }

    void startup() {
        // 在 startStored 恢复后按真实归属补登记。未归属的日志不能凭读取创建目录。
        discovery.addAll(db.query("SELECT user_id,session_id FROM agent_session WHERE agent_id=? AND is_hidden=0",
                (rs,i)->new Key(rs.getString(1),rs.getString(2)),agent));
        LOG.info("启动前审批盘点 {}",inventory());
    }

    private Map<String,Row> rows(long pk) {
        var result = new LinkedHashMap<String,Row>();
        db.query("SELECT interaction_id,turn_id,requested_at,deadline_at,decision_source,action,reason,decided_at,"+
                "delivery_state,command_id,reminder FROM chat_approval_decision WHERE session_pk=? ORDER BY request_seq",
                rs->{
                    String id=rs.getString(1);
                    result.put(id,new Row(id,rs.getString(2),rs.getLong(3),rs.getLong(4),rs.getString(5),
                            rs.getString(6),rs.getString(7),rs.getObject(8,Long.class),rs.getString(9),
                            rs.getString(10),rs.getBoolean(11)));
                },pk);
        return result;
    }

    private void bump(long pk) {
        db.update("UPDATE agent_session SET interaction_revision=interaction_revision+1 WHERE id=?",pk);
    }

    private void win(long pk,String id,String source,String action,String reason,long time) {
        int n=db.update("UPDATE chat_approval_decision SET decision_source=?,action=?,reason=?,decided_at=?,delivery_state='ready' "+
                "WHERE session_pk=? AND interaction_id=? AND delivery_state='pending'",source,action,reason,time,pk,id);
        if (n!=1) throw new IllegalStateException("APPROVAL_CONFLICT");
        bump(pk);
    }

    private void progress(long pk,Row row,String state,String command) {
        if (row.state.equals(state) && Objects.equals(row.command,command)) return;
        db.update("UPDATE chat_approval_decision SET delivery_state=?,command_id=? WHERE session_pk=? AND interaction_id=?",
                state,command,pk,row.id);
        bump(pk);
    }

    // 迟登记也按原始事件时间查找普通输入，撤回不消除提醒。与输入受理共用目录行锁。
    private void register(long pk,String id,SessionEvent event) {
        long requested=event.occurredAt();
        long deadline=Math.addExact(requested,180000L);
        boolean reminder=db.query("SELECT payload FROM chat_input WHERE session_pk=? AND card_id IS NULL AND accepted_at>=? ORDER BY seq",
                (rs,i)->com.beyondzy.demo.readmodel.ReadModelStore.decode(rs.getString(1),
                        com.beyondzy.demo.web.chat.req.SubmitTurnRequest.class).ui_submission()==null,pk,requested)
                .contains(true);
        db.update("INSERT INTO chat_approval_decision(session_pk,interaction_id,turn_id,tool_call_id,request_seq,requested_at,"+
                "deadline_at,delivery_state,reminder) VALUES(?,?,?,?,?,?,?,?,?)",pk,id,event.turnId(),
                ((Map<?,?>)event.data().get("call")).get("id"),event.seq(),
                requested,deadline,requested>0?"pending":"reconciling",reminder);
        bump(pk);
    }

    /** 先核对原请求集合、拒收记录和 resolution，再允许到期判定。不得拆开重投已有批次。 */
    private Map<String,Row> refresh(AgentSession session) {
        String thread=session.sessionId();
        var pending=session.pending();
        var view=hitl.interactions(session);
        var inbox=new SessionInbox(session.log()).snapshot();
        var dispatched=new HashSet<String>();
        var log=session.log();
        for (var fact:log.scan(0,log.head().seq())) if ("tool/dispatch".equals(fact.type()))
            dispatched.add(fact.turnId()+":"+fact.data().get("toolCallId"));
        var answers=new HashMap<String,SessionInbox.Command>();
        for (var command:inbox.commands()) if ("respond".equals(command.kind()))
            for (String id:command.requestIds()) answers.putIfAbsent(id,command);
        return inputs.tx.execute(tx->{
            long pk=inputs.scope(thread,true).pk();
            var saved=rows(pk);
            for (var entry:pending.entrySet()) {
                var event=entry.getValue();
                if ("confirmation".equals(event.data().get("kind")) && !saved.containsKey(entry.getKey()))
                    register(pk,entry.getKey(),event);
            }
            for (var row:rows(pk).values()) {
                var item=view.get(row.id);
                var command=answers.get(row.id);
                if (item==null || !row.turn.equals(item.turnId())
                        || (dispatched.contains(row.turn+":"+item.call().getId()) && !"approve".equals(row.action)
                            && !"approved".equals(item.hitl().decision()))
                        || (command!=null &&
                        (inbox.rejected().containsKey(command.id()) || !row.turn.equals(command.turnId())))) {
                    progress(pk,row,"reconciling",command==null?row.command:command.id());
                    continue;
                }
                var h=item.hitl();
                if ("cancelled".equals(h.interactionStatus())) {
                    if (row.source==null) cancelRows(pk,row.turn);
                    else if (!"CANCEL".equals(row.source)) progress(pk,row,"reconciling",row.command);
                } else if (command!=null || !"pending".equals(h.interactionStatus())) {
                    boolean resolved=Set.of("approved","rejected").contains(h.interactionStatus());
                    boolean conflict=row.source!=null && (h.decision()==null ||
                            "approve".equals(row.action)!= "approved".equals(h.decision())
                            || !Objects.equals(row.reason,Objects.toString(h.reason(),"")));
                    String state=conflict || "reconciling".equals(h.interactionStatus()) ? "reconciling"
                            : resolved?"resolved":"delivered";
                    progress(pk,row,state,h.commandId());
                } else if (!pending.containsKey(row.id) || row.command!=null) {
                    progress(pk,row,"reconciling",row.command);
                } else if (row.pending()) {
                    long time=now();
                    if (time>=row.deadline) win(pk,row.id,"TIMEOUT","reject",EXPIRED,time);
                }
            }
            return rows(pk);
        });
    }

    HitlService.AnswerReceipt decide(AgentSession session,HitlService.Interaction current,String action,String reason) {
        String thread=session.sessionId(), id=current.requestId();
        var original=refresh(session).get(id);
        if (original==null || original.source==null && !original.pending()) {
            if (current.hitl().commandId()!=null) return null; // 兼容已有 SDK 回执
            throw new IllegalStateException("APPROVAL_CONFLICT");
        }
        var receipt=inputs.tx.execute(tx->{
            var scope=inputs.scope(thread,true);
            Row row=rows(scope.pk()).get(id);
            long time=now();
            boolean created=row.pending();
            if (created) {
                if (time>=row.deadline) {
                    win(scope.pk(),id,"TIMEOUT","reject",EXPIRED,time);
                    return null;
                }
                if ("approve".equals(action) && (current.hitl().presentation()==null ||
                        current.hitl().presentation().approvalBlocked()))
                    throw new IllegalStateException("关键资料不足或审批快照不可读，请补齐后重新申请");
                win(scope.pk(),id,"USER",action,reason,time);
                row=rows(scope.pk()).get(id);
            }
            if ("TIMEOUT".equals(row.source)) return null;
            if (!"USER".equals(row.source) || !action.equals(row.action) || !reason.equals(row.reason))
                throw new IllegalStateException("APPROVAL_CONFLICT");
            return new HitlService.AnswerReceipt(created,id,row.command,row.turn,current.hitl().continuationRunId(),
                    row.state,row.source,row.action,row.decided,row.state,inputs.scope(thread,false).rev());
        });
        if (receipt==null) throw new IllegalStateException("APPROVAL_EXPIRED");
        return receipt;
    }

    void checkCancel(AgentSession session,String turn) {
        var all=refresh(session);
        for (var row:all.values()) if (turn.equals(row.turn) && (!row.pending() || now()>=row.deadline))
            throw new IllegalStateException("APPROVAL_CONFLICT");
    }

    private void cancelRows(long pk,String turn) {
        if (db.update("UPDATE chat_approval_decision SET delivery_state='resolved',decision_source='CANCEL',"+
                "action='cancel',decided_at=? WHERE session_pk=? AND turn_id=? AND delivery_state='pending'",
                now(),pk,turn)>0) bump(pk);
    }
    void cancelled(String thread,String turn) {
        inputs.tx.executeWithoutResult(tx->cancelRows(inputs.scope(thread,true).pk(),turn));
        inputs.wake(thread);
    }

    private volatile boolean stopped;
    void stop() {
        stopped=true;
        synchronized (this) { discovery.clear(); }
    }

    synchronized void tick() {
        if (stopped) return;
        try {
            var keys=new LinkedHashSet<>(db.query("SELECT DISTINCT s.user_id,s.session_id FROM chat_approval_decision d "+
                    "JOIN agent_session s ON d.session_pk=s.id WHERE s.agent_id=? AND s.is_hidden=0 AND "+
                    "((delivery_state='pending' AND deadline_at<=?) OR delivery_state IN ('ready','delivered'))",
                    (rs,i)->new Key(rs.getString(1),rs.getString(2)),agent,now()));
            keys.addAll(discovery);
            for (Key key:keys) {
                if (stopped) return;
                try {
                    UserContext.run(key.user,()->hitl.coordinated(key.thread,()->{
                        process(key);
                        return null;
                    }));
                } catch (RuntimeException e) {
                    discovery.add(key);
                    inputs.recoveryFailures.increment();
                    LOG.warn("审批状态等待核对 {}",e.getClass().getSimpleName());
                }
            }
        } catch (RuntimeException e) { LOG.warn("审批扫描失败 {}",e.getClass().getSimpleName()); }
    }

    private void process(Key key) {
        discovery.remove(key);
        var log=sessions.log(key.thread);
        long before=log.head().seq();
        var pending=SessionInteractions.pending(log);
        if (log.head().leaseUntil()>System.currentTimeMillis() || sessions.executionPending(key.thread)!=null
                || log.head().seq()!=before) discovery.add(key);
        else {
            try { sessions.cards().register(key.thread,log,before); }
            catch (RuntimeException error) {
                discovery.add(key);
                inputs.recoveryFailures.increment();
                LOG.warn("业务卡待补登记 {}",error.getClass().getSimpleName());
            }
        }
        if (pending.isEmpty() && db.queryForObject("SELECT COUNT(*) FROM chat_approval_decision WHERE session_pk=? "+
                "AND delivery_state IN ('pending','ready','delivered')",Integer.class,inputs.scope(key.thread,false).pk())==0) return;
        var session=sessions.session(key.thread);
        var rows=refresh(session);
        if (log.head().leaseUntil()>System.currentTimeMillis() || sessions.executionPending(key.thread)!=null
                || rows.values().stream().anyMatch(r->"delivered".equals(r.state))
                || !SessionProjection.read(log).uncertainToolCalls().isEmpty()) return;
        for (Row row:rows.values()) {
            if (!"ready".equals(row.state)) continue;
            var request=session.pending().get(row.id);
            if (request==null || !row.turn.equals(request.turnId()) || !row.turn.equals(SessionTurns.read(log).latest().turnId())) return;
            // 每次仅交付一项。回写前中断由 refresh 按原 requestIds 查证，不能重发工具。
            AgentSession.Task task;
            try {
                task=session.respond(row.id,new SessionAnswer.Approval("approve".equals(row.action),row.reason));
            } catch (RuntimeException unknown) {
                // 先查是否已入 Inbox；没有可证实结果时保留原决定，禁止盲目重投。
                var found=refresh(session).get(row.id);
                if (found!=null && "ready".equals(found.state))
                    inputs.tx.executeWithoutResult(tx->progress(inputs.scope(key.thread,true).pk(),found,"reconciling",null));
                return;
            }
            inputs.tx.executeWithoutResult(tx->progress(inputs.scope(key.thread,true).pk(),row,"delivered",task.commandId()));
            discovery.add(key);
            inputs.wake(key.thread);
            return;
        }
    }

    public record Pending(long seq,String itemId) {}
    public List<Pending> page(String thread,long after,int limit) {
        var scope=inputs.scope(thread,false);
        if (scope==null) return List.of();
        return db.query("SELECT request_seq,turn_id,tool_call_id FROM chat_approval_decision "+
                "WHERE session_pk=? AND delivery_state='pending' AND request_seq>? ORDER BY request_seq LIMIT ?",
                (rs,i)->new Pending(rs.getLong(1),"tool:"+rs.getString(2)+":"+rs.getString(3)),scope.pk(),after,limit);
    }

    public int count(String thread) {
        var scope=inputs.scope(thread,false);
        if (scope==null) return 0;
        return db.queryForObject("SELECT COUNT(*) FROM chat_approval_decision WHERE session_pk=? AND delivery_state='pending'",
                Integer.class,scope.pk());
    }

    public Map<String,HitlService.Interaction> overlay(String thread,Map<String,HitlService.Interaction> raw) {
        if (raw.isEmpty()) return raw;
        var scope=inputs.scope(thread,false);
        if (scope==null) return raw;
        var saved=rows(scope.pk());
        var result=new LinkedHashMap<>(raw);
        raw.forEach((id,item)->{
            var row=saved.get(id);
            var h=item.hitl();
            if (row==null || !row.turn.equals(item.turnId())) return;
            boolean can=row.pending() && now()<row.deadline && "pending".equals(h.interactionStatus());
            boolean uncertain="reconciling".equals(row.state);
            boolean expired="TIMEOUT".equals(row.source) && !uncertain && !"approved".equals(h.decision());
            boolean decided=row.source!=null && !"CANCEL".equals(row.source);
            String state=uncertain?"reconciling":expired?"expired":
                    decided && "pending".equals(h.interactionStatus())?"processing":h.interactionStatus();
            String label=expired?EXPIRED:uncertain?"审批交付需要核对":can?h.unavailableReason():null;
            var block=new ThreadView.HitlBlock(id,h.askPrompt(),h.payload(),
                    decided?("approve".equals(row.action)?"approved":"rejected"):h.decision(),
                    row.decided==null?h.decideAt():Instant.ofEpochMilli(row.decided).toString(),h.auditRef(),state,
                    decided?row.reason:h.reason(),h.commandId()==null?row.command:h.commandId(),h.continuationRunId(),
                    can && h.canRespond(),label,h.presentation(),h.outcomeLabel(),row.requested,row.deadline,can,
                    row.reminder,row.source,row.action,row.state);
            result.put(id,new HitlService.Interaction(id,item.turnId(),item.call(),block,item.otherText()));
        });
        return result;
    }
}
