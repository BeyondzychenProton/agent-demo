package com.beyondzy.demo.session;

import static com.beyondzy.demo.readmodel.ReadModelStore.*;
import com.beyondzy.demo.contract.UserContext;
import com.beyondzy.demo.web.chat.req.SubmitTurnRequest;
import io.agentscope.core.session.*;
import io.agentscope.harness.agent.session.AgentSession;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 普通输入受理及按序分流。队首只投递到原生 Inbox，不在应用运行 Agent。 */
public final class InputQueue implements AutoCloseable {
    private final ChatSessions sessions;
    final JdbcTemplate db;
    final TransactionTemplate tx;
    private final String agent;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("chat-input").factory());
    private final ExecutorService workers = Executors.newFixedThreadPool(4,
            Thread.ofPlatform().daemon().name("chat-dispatch-",0).factory());
    private final Set<String> scheduled = ConcurrentHashMap.newKeySet();
    private static final String ACTIVE = "state IN ('queued','dispatching','reconciling')";
    private static final String SELECT = "SELECT id,user_id,session_id,input_seq,interaction_revision,protocol_version,is_hidden FROM agent_session WHERE agent_id=? AND session_id=?";
    record Scope(long pk, long user, String thread, long seq, long rev, int protocol, boolean hidden) {}
    private record Entry(String request, long seq, String state, String kind, String hash, String payload,
                         long time, String command, String turn, String message, long version, String route) {}
    public record Status(long interactionRevision, int protocolVersion, int queuedCount, boolean pending, boolean accepting, boolean operations, boolean attachments) {
        public Status(long rev,int protocol,int count,boolean pending,boolean accepting) {
            this(rev,protocol,count,pending,accepting,false,false);
        }
    }
    private final java.util.concurrent.atomic.LongAdder conflicts=new java.util.concurrent.atomic.LongAdder();
    final java.util.concurrent.atomic.LongAdder recoveryFailures=new java.util.concurrent.atomic.LongAdder();
    IllegalStateException conflict(String code) {
        conflicts.increment();
        return new IllegalStateException(code);
    }
    // 回退只拒绝新的受理，存量决定、队列投递、撤回和原请求查询仍可用。
    void requireAdmission() {
        if (!sessions.acceptingInputs()) throw new IllegalStateException("新输入已暂停，请稍后重试");
    }
    record Health(long oldestWaitMs,long reconciling,long overdueMs,long conflicts,long recoveryFailures) {}
    Health health(long now) {
        var queue=db.queryForObject("SELECT MIN(CASE WHEN state='queued' THEN accepted_at END),"+
                "COUNT(CASE WHEN state='reconciling' THEN 1 END) FROM chat_input WHERE "+ACTIVE,
                (rs,i)->new long[]{rs.getObject(1)==null?0:Math.max(0,now-rs.getLong(1)),rs.getLong(2)});
        var decisions=db.queryForObject("SELECT MIN(CASE WHEN delivery_state='pending' THEN deadline_at END),"+
                "COUNT(CASE WHEN delivery_state='reconciling' THEN 1 END) FROM chat_approval_decision "+
                "WHERE delivery_state IN ('pending','reconciling')",
                (rs,i)->new long[]{rs.getObject(1)==null?0:Math.max(0,now-rs.getLong(1)),rs.getLong(2)});
        return new Health(queue[0],queue[1]+decisions[1],decisions[0],conflicts.sum(),recoveryFailures.sum());
    }
    public record Receipt(String requestId, long seq, String kind, String state, boolean canWithdraw,
                          String commandId, String turnId, String messageId, long interactionRevision,
                          long acceptedAt, long lastMessageTime, long version, String summary) {}
    public record Page(List<Receipt> items, long interactionRevision, int total, Long nextCursor) {}

    InputQueue(ChatSessions sessions, DataSource source, String agent) {
        this.sessions = sessions;
        db = new JdbcTemplate(source);
        tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        this.agent = agent;
    }

    Scope scope(String thread, boolean lock) {
        return scope(thread,lock,sessions.activeUserId());
    }

    Scope scope(String thread, boolean lock, String user) {
        var rows = db.query(SELECT + (lock ? " FOR UPDATE" : ""), (rs,i)->new Scope(rs.getLong(1),
                rs.getLong(2),rs.getString(3),rs.getLong(4),rs.getLong(5),rs.getInt(6),rs.getBoolean(7)),
                agent, ChatSessions.id(thread));
        if (rows.isEmpty() && !lock) return null;
        if (rows.size()!=1 || !rows.getFirst().thread.equals(thread)
                || rows.getFirst().user!=Long.parseLong(user))
            throw new com.beyondzy.demo.exception.session.SessionNotFoundException("会话不存在");
        return rows.getFirst();
    }

    /** 误关总开关时不能把已升级的会话交给旧写路径。未迁移库无需访问新表。 */
    public static boolean needsDrain(DataSource source) {
        try (var connection=source.getConnection()) {
            var meta=connection.getMetaData();
            var tables=new HashSet<String>();
            try (var rs=meta.getTables(connection.getCatalog(),connection.getSchema(),"%",new String[]{"TABLE","BASE TABLE"})) {
                while (rs.next()) tables.add(rs.getString("TABLE_NAME").toLowerCase(Locale.ROOT));
            }
            for (String table:List.of("chat_input","chat_approval_decision","chat_business_card")) {
                if (!tables.contains(table)) continue;
                try (var query=connection.prepareStatement("SELECT 1 FROM "+table+" LIMIT 1");var result=query.executeQuery()) {
                    if (result.next()) return true;
                }
            }
            return false;
        } catch (java.sql.SQLException error) { throw new IllegalStateException("无法确认会话协议迁移状态",error); }
    }

    boolean hasOperations() {
        return Boolean.TRUE.equals(db.execute((org.springframework.jdbc.core.ConnectionCallback<Boolean>) connection->{
            try (var rs=connection.getMetaData().getTables(connection.getCatalog(),connection.getSchema(),"%",new String[]{"TABLE","BASE TABLE"})) {
                while (rs.next()) if ("chat_approval_operation".equalsIgnoreCase(rs.getString("TABLE_NAME")))
                    return !db.queryForList("SELECT 1 FROM chat_approval_operation LIMIT 1").isEmpty();
            }
            return false;
        }));
    }

    boolean upgraded(String thread) {
        Scope s = scope(thread,false);
        return s!=null && s.protocol>=2;
    }

    public Status status(String thread) {
        Scope s = scope(thread,false);
        if (s==null) return new Status(0,1,0,false,sessions.acceptingInputs(),sessions.operations()!=null && sessions.operations().enabled(thread),false);
        boolean visible=sessions.operations()!=null && sessions.operations().visible(thread);
        return db.queryForObject("SELECT COUNT(*), COUNT(CASE WHEN state='queued' AND kind<>'operation_result' THEN 1 END) FROM chat_input WHERE session_pk=? AND "+ACTIVE,
                (rs,i)->new Status(s.rev,s.protocol,rs.getInt(2),rs.getInt(1)>0,sessions.acceptingInputs(),visible,
                        sessions.operations()!=null && sessions.operations().hasAttachments() && sessions.operations().enabled(thread)),s.pk);
    }

    private List<Entry> entries(Scope s, String where, Object... args) {
        if (s==null) return List.of();
        var params = new ArrayList<Object>();
        params.add(s.pk);
        params.addAll(Arrays.asList(args));
        return db.query("SELECT request_id,seq,state,kind,payload_hash,payload,accepted_at,command_id,target_turn_id,message_id,version,route FROM chat_input WHERE session_pk=? AND "+where,
                (rs,i)->new Entry(rs.getString(1),rs.getLong(2),rs.getString(3),rs.getString(4),
                        rs.getString(5),rs.getString(6),rs.getLong(7),rs.getString(8),rs.getString(9),
                        rs.getString(10),rs.getLong(11),rs.getString(12)), params.toArray());
    }
    private Entry find(Scope s, String request) {
        return entries(s,"request_id=?",ChatSessions.id(request)).stream().findFirst().orElse(null);
    }
    private Receipt receipt(Scope s, Entry e) {
        if (e==null) throw new com.beyondzy.demo.exception.session.SessionNotFoundException("输入不存在");
        var body = decode(e.payload,SubmitTurnRequest.class);
        var text = "operation_result".equals(e.kind) ? "审批结果待反馈" : Set.of("choice","openui").contains(e.kind) ? "已提交业务答复" : body.message();
        if (body.ui_submission()!=null) text = text.split("\\n",2)[0];
        return new Receipt(e.request,e.seq,e.kind,e.state,!Set.of("choice","openui","operation_result").contains(e.kind) && "queued".equals(e.state),e.command,e.turn,e.message,
                s.rev,e.time,e.time,e.version,text.substring(0,text.offsetByCodePoints(0,Math.min(80,text.codePointCount(0,text.length())))));
    }
    public Receipt get(String thread, String request) {
        return tx.execute(t->{
            Scope s = scope(thread,false);
            return receipt(s,find(s,request));
        });
    }
    public Page page(String thread, long after, int limit) {
        if (after<0 || limit<1 || limit>100) throw new IllegalArgumentException("分页参数无效");
        return tx.execute(t->{
            Scope s = scope(thread,false);
            var rows = entries(s,"kind<>'operation_result' AND ("+ACTIVE+" OR state='failed') AND seq>? ORDER BY seq LIMIT ?",after,limit+1);
            var items = rows.stream().limit(limit).map(e->receipt(s,e)).toList();
            var st = status(thread);
            return new Page(items,st.interactionRevision,st.queuedCount,rows.size()>limit ? items.getLast().seq : null);
        });
    }
    private Entry head(Scope s) {
        return entries(s,ACTIVE+" ORDER BY seq LIMIT 1").stream().findFirst().orElse(null);
    }
    AgentSession.Task pending(String thread) {
        Scope owner=scope(thread,false);
        if (owner==null) return null;
        Entry e = head(owner);
        if (e!=null) return new AgentSession.Task(e.request,e.turn,null,"queued",null);
        return db.query("SELECT interaction_id,turn_id,delivery_state FROM chat_approval_decision WHERE session_pk=? "+
                "AND delivery_state IN ('pending','ready','delivered','reconciling') ORDER BY request_seq LIMIT 1",
                (rs,i)->new AgentSession.Task(rs.getString(1),rs.getString(2),null,rs.getString(3),null),owner.pk)
                .stream().findFirst().orElse(null);
    }
    private Receipt replay(Scope s, Entry e, String payload) {
        if (!e.hash.equals(sha256(payload)) || !e.payload.equals(payload)) throw conflict("REQUEST_CONFLICT");
        return receipt(s,e);
    }
    static String eventRequest(String id,long version) { return "event-"+id+"-"+version; }

    void feedback(Scope s,String id,long version,String decision,String state,long now) {
        String request=eventRequest(id,version);
        String text="平台操作事件 "+id+"，决定 "+decision+"，执行状态 "+state+
                "。仅按确定事实告知结果，unknown 表示需要人工核实。不要重提或自动重试，继续独立工作。";
        var payload=json(new SubmitTurnRequest(request,text,null));
        var hash=sha256(payload);
        var metadata=Map.of("chat_input_hash",hash,"chat_input_accepted_at",now,"chat_operation_result",id,
                "chat_result_version",version);
        db.update("INSERT INTO chat_input(session_pk,request_id,seq,kind,payload_hash,payload,snapshot,state,accepted_at) "+
                "VALUES(?,?,?,'operation_result',?,?,?,'queued',?)",s.pk,request,s.seq+1,hash,payload,json(metadata),now);
        db.update("UPDATE agent_session SET input_seq=input_seq+1 WHERE id=?",s.pk);
        db.update("UPDATE chat_approval_operation SET feedback_request_id=?,result_version=? WHERE session_pk=? AND operation_id=?",
                request,version,s.pk,id);
    }

    public Receipt accept(String thread, SubmitTurnRequest body) {
        return accept(thread,body,true);
    }
    public Receipt accept(String thread, SubmitTurnRequest body,boolean operationsSupported) {
        if (body.request_id()!=null && body.request_id().startsWith("event-op-")) throw new IllegalArgumentException("保留请求号");
        String request = ChatSessions.id(body.request_id());
        String payload = json(body);
        synchronized (sessions) {
            var existing = scope(thread,false);
            Entry old = find(existing,request);
            if (old!=null) return replay(existing,old,payload);
            requireAdmission();
            if (body.ui_submission()!=null) throw new IllegalArgumentException("请通过原卡提交表单");
            sessions.prepareInput(thread,request,body.message());
            if (command(thread,request)!=null) throw conflict("REQUEST_CONFLICT");
            var metadata = sessions.freezeInput(body.message(),body.selected_skill(),body.ui_version(),
                    body.ui_channel(),body.ui_submission(),body.html_ui_version());
            var result = tx.execute(t->{
                Scope s = scope(thread,true);
                Entry duplicate = find(s,request);
                if (duplicate!=null) return replay(s,duplicate,payload);
                if (s.hidden) throw new IllegalStateException("会话已隐藏");
                long now = System.currentTimeMillis();
                metadata.put("chat_input_accepted_at",now);
                if (operationsSupported && sessions.operations()!=null && sessions.operations().enabled(thread))
                    metadata.put("chat_input_request_id",request);
                if (body.attachmentIds()!=null) {
                    if (!operationsSupported || sessions.operations()==null || !sessions.operations().enabled(thread)) throw new IllegalArgumentException("当前会话不支持附件");
                    sessions.operations().attachments().bind(s,request,body.attachmentIds(),metadata);
                }
                var hash = sha256(payload);
                metadata.put("chat_input_hash",hash);
                if (body.ui_version()!=null) metadata.put("chat_card_channel",Objects.requireNonNullElse(body.ui_channel(),"web-pc"));
                db.update("INSERT INTO chat_input(session_pk,request_id,seq,kind,payload_hash,payload,snapshot,state,accepted_at) VALUES(?,?,?,?,?,?,?,'queued',?)",
                        s.pk,request,s.seq+1,body.attachmentIds()!=null?"attachment":body.selected_skill()==null?"text":"skill",hash,payload,json(metadata),now);
                db.update("UPDATE agent_session SET input_seq=input_seq+1,interaction_revision=interaction_revision+1,protocol_version=2 WHERE id=?",s.pk);
                if (body.ui_submission()==null)
                    db.update("UPDATE chat_approval_decision SET reminder=TRUE WHERE session_pk=? AND delivery_state='pending' AND requested_at<=?",s.pk,now);
                if (sessions.operations()!=null) sessions.operations().review(s,request);
                var preview = com.beyondzy.demo.contract.UiSubmissionReceipt.read(metadata);
                sessions.inputActivity(thread,preview==null ? body.message() : preview.action(),now);
                return receipt(scope(thread,true),find(s,request));
            });
            wake(thread);
            return result;
        }
    }

    // 调用方已依次锁定会话和原卡，答复和队列共用唯一一行。
    void enqueueCard(Scope s,String card,String request,BusinessCardHandler.Answer value,String text) {
        boolean ui=value.values()!=null;
        String answer=json(value);
        if (find(s,request)!=null || command(s.thread,request)!=null) throw conflict("REQUEST_CONFLICT");
        var metadata=sessions.freezeInput(text,null,null,null,null,null);
        long now=System.currentTimeMillis();
        String payload=json(new SubmitTurnRequest(request,text,null));
        String hash=sha256(card+"|"+answer+"|"+payload);
        metadata.put("chat_input_accepted_at",now);
        metadata.put("chat_input_hash",hash);
        metadata.put("chat_card_id",card);
        // 业务答复有自己的请求号。只继承原轮的独立审批能力，不复制原轮的决定。
        if (sessions.operations()!=null && sessions.operations().enabled(s.thread)) {
            var origins=db.query("SELECT i.snapshot FROM chat_business_card c JOIN chat_input i "+
                    "ON i.session_pk=c.session_pk AND i.target_turn_id=c.origin_turn_id "+
                    "WHERE c.session_pk=? AND c.card_id=? AND i.state<>'withdrawn' ORDER BY i.seq",
                    (r,n)->decode(r.getString(1),Map.class),s.pk,card);
            if (origins.stream().anyMatch(o->o.containsKey("chat_input_request_id") || o.containsKey("chat_operation_result")))
                metadata.put("chat_input_request_id",request);
        }
        metadata.put("chat_card_declined",value.optionId().equals("__decline"));
        metadata.put(com.beyondzy.demo.contract.UiSubmissionReceipt.METADATA_KEY,
                ui ? com.beyondzy.demo.contract.UiSubmissionReceipt.card(value.values().size()) : new com.beyondzy.demo.contract.UiSubmissionReceipt(1,"已提交业务答复",1,List.of()));
        db.update("INSERT INTO chat_input(session_pk,request_id,seq,kind,payload_hash,payload,snapshot,state,accepted_at,card_id,card_response) "+
                "VALUES(?,?,?,?,?,?,?,'queued',?,?,?)",s.pk,request,s.seq+1,ui?"openui":"choice",hash,payload,json(metadata),now,card,answer);
        db.update("UPDATE agent_session SET input_seq=input_seq+1,interaction_revision=interaction_revision+1,protocol_version=2 WHERE id=?",s.pk);
        sessions.inputActivity(s.thread,"已提交业务答复",now);
    }

    public Receipt withdraw(String thread, String request) {
        var result = tx.execute(t->{
            Scope s = scope(thread,true);
            Entry e = find(s,request);
            if (e==null || e.state.equals("withdrawn")) return receipt(s,e);
            if (Set.of("choice","openui","operation_result").contains(e.kind) || !e.state.equals("queued")) throw new IllegalStateException("ALREADY_CLAIMED");
            change(s,e,"withdrawn",null,null);
            if (sessions.operations()!=null) sessions.operations().releaseReview(s,request,null);
            if ("attachment".equals(e.kind)) db.update("DELETE FROM chat_attachment WHERE session_pk=? AND request_id=?",s.pk,request);
            return receipt(scope(thread,true),find(s,request));
        });
        wake(thread);
        return result;
    }

    private void change(Scope s, Entry e, String state, String target, SessionInbox.Command c) {
        if (db.update("UPDATE chat_input SET state=?,version=version+1,route=?,command_id=?,target_turn_id=?,message_id=? WHERE session_pk=? AND request_id=? AND state=? AND version=? AND kind IN ('text','skill','choice','openui','operation_result','attachment')",
                state,Set.of("withdrawn","queued").contains(state)?null:target==null?"submit":"steer",
                c==null?null:c.id(),c==null?target:c.turnId(),
                c==null?null:c.messages().getFirst().getId(),s.pk,e.request,e.state,e.version)!=1)
            throw new IllegalStateException("ALREADY_CLAIMED");
        db.update("UPDATE agent_session SET interaction_revision=interaction_revision+1 WHERE id=?",s.pk);
    }
    private SessionInbox.Command command(String thread,String id) {
        return new SessionInbox(sessions.log(thread)).snapshot().commands().stream()
                .filter(c->id.equals(c.id())).findFirst().orElse(null);
    }

    private void reconcile(Scope s, Entry e) {
        tx.executeWithoutResult(t->{
            var current = head(scope(s.thread,true));
            if (current!=null && current.request.equals(e.request) && current.state.equals("dispatching"))
                change(s,current,"reconciling",current.turn,null);
        });
    }

    static String sha256(String payload) {
        try {
            return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    void standaloneApprovals(Runnable scan) {
        timer.scheduleWithFixedDelay(scan,200,500,TimeUnit.MILLISECONDS);
    }

    void start() {
        timer.scheduleWithFixedDelay(()->{
            try { LOG.info("输入与审批运行统计 {}",health(System.currentTimeMillis())); }
            catch (RuntimeException unavailable) { LOG.warn("输入与审批统计不可用"); }
        },60,60,TimeUnit.SECONDS);
        timer.scheduleWithFixedDelay(this::scan,200,350,TimeUnit.MILLISECONDS);
    }
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(InputQueue.class);
    private void scan() {
        try {
            var threads = db.query("SELECT DISTINCT s.user_id,s.session_id FROM agent_session s JOIN chat_input i ON s.id=i.session_pk WHERE s.agent_id=? AND "+ACTIVE,
                    (rs,i)->new String[]{rs.getString(1),rs.getString(2)},agent);
            for (var row : threads) schedule(row[0],row[1]);
        } catch (RuntimeException error) { LOG.warn("输入扫描失败：{}",error.getClass().getSimpleName()); }
    }
    void wake(String thread) {
        // 受理和撤回后立即唤醒。正在投递时由当前批次或后续补扫继续。
        schedule(sessions.activeUserId(),thread);
    }

    private void schedule(String user,String thread) {
        if (timer.isShutdown() || !scheduled.add(thread)) return;
        try {
            workers.execute(()->{
                try { UserContext.run(user,()->advance(thread)); }
                catch (RuntimeException error) { recoveryFailures.increment(); LOG.warn("输入投递等待核对：{}",error.getClass().getSimpleName()); }
                finally { scheduled.remove(thread); }
            });
        } catch (RejectedExecutionException stopped) {
            scheduled.remove(thread);
            if (!workers.isShutdown()) throw stopped;
        }
    }

    // 同一进程的补扫和推理回调串行。SDK 的轮次切换仍由 SessionInbox.locked 仲裁。
    private final Map<String,SteerAdmission.Window> windows = new ConcurrentHashMap<>();
    private final Object[] locks = java.util.stream.Stream.generate(Object::new).limit(64).toArray();
    private Object lock(String thread) { return locks[Math.floorMod(thread.hashCode(),locks.length)]; }

    // 只信任当前会话、当前轮次的服务端裁决，不能用用户输入或工具返回的文案判定超时。
    boolean timeoutCloseout(String thread,String turn) {
        var s=scope(thread,false);
        return s!=null && db.queryForObject("SELECT COUNT(*) FROM chat_approval_decision " +
                "WHERE session_pk=? AND turn_id=? AND decision_source='TIMEOUT' AND action='reject'",
                Integer.class,s.pk,turn)>0;
    }

    void open(String thread, SteerAdmission.Window window) {
        synchronized (lock(thread)) {
            if (timer.isShutdown() || windows.putIfAbsent(thread,window)!=null) return;
            try { drain(thread,window); }
            catch (RuntimeException error) { LOG.warn("补充输入等待核对：{}",error.getClass().getSimpleName()); }
        }
    }
    void close(String thread, SteerAdmission.Window window) {
        synchronized (lock(thread)) { windows.remove(thread,window); }
    }
    void advance(String thread) {
        synchronized (lock(thread)) { drain(thread,windows.get(thread)); }
    }
    private void drain(String thread, SteerAdmission.Window window) {
        // 只处理进入本批时已有的输入，避免持续发送使本次推理无法开始。
        Scope s = scope(thread,false);
        if (s==null || s.hidden) return;
        // 无可核验的审批结果时，不用后续输入开启新轮覆盖原问题。
        if (db.queryForObject("SELECT COUNT(*) FROM chat_approval_decision WHERE session_pk=? AND delivery_state='reconciling'",
                Integer.class,s.pk)>0) return;
        while (true) {
            Entry e = head(s);
            if (e==null || e.seq>s.seq || !dispatch(s,e,window)) return;
        }
    }

    private boolean update(Scope s, Entry e, String state, String target, SessionInbox.Command command) {
        return Boolean.TRUE.equals(tx.execute(t->{
            Scope locked = scope(s.thread,true);
            if (locked.hidden || e==null || !e.equals(head(locked))) return false;
            change(locked,e,state,target,command);
            return true;
        }));
    }

    private boolean dispatch(Scope s, Entry e, SteerAdmission.Window window) {
        String thread = s.thread;
        var log = sessions.log(thread);
        var body = decode(e.payload,SubmitTurnRequest.class);
        var inbox = new SessionInbox(log);
        var view = inbox.snapshot();
        var c = view.commands().stream().filter(item->e.request.equals(item.id())).findFirst().orElse(null);
        boolean steering = "steer".equals(e.route);
        if (c==null) {
            var turns = SessionTurns.read(log);
            // 已接收的补充不能在取消、异常重启后无证据改投，也不能让新轮越过它。
            for (var prior : view.commands()) {
                if ("steer".equals(prior.kind()) && !turns.applied().contains(prior.id())
                        && (window==null || !window.turn().equals(prior.turnId()))) return false;
            }
            if (steering && (window==null || !window.turn().equals(e.turn))) {
                // 当前单写实例已串行退出旧回调。再在原生接收锁内确认原命令从未落盘。
                boolean absent = inbox.locked(tx->tx.snapshot().commands().stream().noneMatch(x->x.id().equals(e.request)));
                return absent && update(s,e,"queued",null,null);
            }
            if (window!=null) {
                // 直接返回后没有下一推理步，独立审批会话的补充保留到下一轮。
                if (sessions.operations()!=null && (sessions.operations().enabled(thread) || sessions.operations().active(thread))) return false;
                if (!"text".equals(e.kind) || body.ui_submission()!=null || (!steering && !"queued".equals(e.state)))
                    return false;
                if (!steering && !update(s,e,"dispatching",window.turn(),null)) return false;
                try {
                    c = window.steer(log,e.request,body.message(),e.hash,e.time);
                } catch (RuntimeException error) {
                    reconcile(s,e);
                    throw error;
                }
                if (c==null) {
                    update(s,head(s),"queued",null,null);
                    return false;
                }
            } else {
                if (log.head().leaseUntil()>System.currentTimeMillis() || sessions.executionPending(thread)!=null
                        || (turns.latest()!=null && !turns.latest().ended())
                        || !SessionInteractions.pending(log).isEmpty()) return false;
                var execution = SessionProjection.read(log);
                if (!execution.uncertainToolCalls().isEmpty() || !execution.activeRuns().isEmpty()) return false;
                if ("queued".equals(e.state) && !update(s,e,"dispatching",null,null)) return false;
                var snapshot = db.queryForObject("SELECT snapshot FROM chat_input WHERE session_pk=? AND request_id=?",String.class,s.pk,e.request);
                try {
                    var skill = body.selected_skill();
                    if (skill!=null && sessions.skillOptions().stream().noneMatch(option->
                            option.name().equals(skill.name()) && option.contentHash().equals(skill.contentHash())))
                        return update(s,head(s),"failed",null,null);
                    if ("attachment".equals(e.kind)) {
                        if (sessions.operations()==null || !sessions.operations().hasAttachments()) return update(s,head(s),"failed",null,null);
                        try { sessions.operations().attachments().read(s,e.request,body.attachmentIds().getFirst()); }
                        catch (IllegalArgumentException expired) { return update(s,head(s),"failed",null,null); }
                    }
                    sessions.deliver(thread,e.request,body.message(),decode(snapshot,Map.class));
                } catch (RuntimeException error) {
                    reconcile(s,e);
                    throw error;
                }
                c = command(thread,e.request);
            }
        }
        Entry claimed = head(s);
        if (claimed==null || !claimed.request.equals(e.request) || "queued".equals(claimed.state)) return false;
        if (c==null || !e.request.equals(c.id()) || !c.kind().equals(claimed.route) || c.messages().size()!=1
                || ("steer".equals(claimed.route) && (!Objects.equals(c.turnId(),claimed.turn)
                    || !Objects.equals(claimed.turn,c.messages().getFirst().getMetadata().get("chat_input_turn"))
                    || !("input-"+e.request+"-0").equals(c.messages().getFirst().getId())
                    || !e.request.equals(c.messages().getFirst().getMetadata().get("chat_input_request"))))
                || !(c.messages().getFirst().getMetadata().get("chat_input_accepted_at") instanceof Number n)
                || n.longValue()!=e.time || !e.hash.equals(c.messages().getFirst().getMetadata().get("chat_input_hash"))
                || !body.message().equals(c.messages().getFirst().getTextContent())) {
            reconcile(s,e);
            return false;
        }
        if ("submit".equals(c.kind()) && !SessionTurns.read(log).started().contains(e.request)) {
            sessions.session(thread).start();
            return false;
        }
        return update(s,claimed,"delivered",claimed.turn,c);
    }
    @Override public void close() {
        // 等待正在核对原命令的回调退出，再关闭其依赖的 SessionLog 和数据库。
        timer.shutdown();
        workers.shutdown();
        try {
            if (!timer.awaitTermination(5,TimeUnit.SECONDS)) timer.shutdownNow();
            if (!workers.awaitTermination(5,TimeUnit.SECONDS)) workers.shutdownNow();
        } catch (InterruptedException interrupted) {
            timer.shutdownNow();
            workers.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
