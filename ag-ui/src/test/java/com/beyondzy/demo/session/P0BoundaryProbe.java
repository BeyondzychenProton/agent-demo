package com.beyondzy.demo.session;

import io.agentscope.core.agent.*;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.*;
import io.agentscope.core.middleware.*;
import io.agentscope.core.model.*;
import io.agentscope.core.permission.*;
import io.agentscope.core.session.*;
import io.agentscope.core.tool.*;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.session.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import reactor.core.publisher.Flux;

/** 手动运行的版本探针。只用 SDK 的读写协议，故障点复制已提交的存储字节。 */
public class P0BoundaryProbe implements Model, MiddlewareBase, AutoCloseable {
    static class Disk implements AtomicSessionStorage {
        final Map<String, Value> data = new HashMap<>();
        public synchronized Value read(String path) { return data.get(path); }
        public synchronized boolean compareAndSet(String path, long version, byte[] bytes) {
            if ((data.containsKey(path) ? data.get(path).version() : 0) != version) return false;
            data.put(path, new Value(version + 1, bytes));
            return true;
        }
        synchronized Disk copy() {
            Disk other = new Disk();
            other.data.putAll(data);
            return other;
        }
    }

    final Disk disk;
    final AgentSession s;
    final SessionLog log;
    final String script;
    final CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
    final List<List<String>> seen = new CopyOnWriteArrayList<>();
    final List<String> writes = new CopyOnWriteArrayList<>();
    final Map<String, Disk> cuts = new ConcurrentHashMap<>();
    int cards;
    static Path root;
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    static void out(Object x) { System.out.println("P0 " + x); }
    static void waitFor(BooleanSupplier ok) throws Exception {
        for (int i=0; i<500; i++) {
            if (ok.getAsBoolean()) return;
            Thread.sleep(20);
        }
        throw new AssertionError("timeout");
    }
    P0BoundaryProbe(String script) throws Exception { this(script, new Disk(), 0); }
    P0BoundaryProbe(String script, Disk disk, long offset) throws Exception {
        this.script = script;
        this.disk = disk;
        var journal = new JournalSessionLog(disk, "p0", Clock.offset(Clock.systemUTC(), Duration.ofHours(offset)));
        log = observe(journal);
        var kit = new Toolkit();
        kit.registerTool(this);

        var rules = PermissionContextState.builder();
        for (String tool : List.of("card", "write")) {
            if (script.startsWith("approval") && tool.equals("write"))
                rules.addAskRule(tool, new PermissionRule(tool,null,PermissionBehavior.ASK,"p0"));
            else rules.addAllowRule(tool,new PermissionRule(tool,null,PermissionBehavior.ALLOW,"p0"));
        }
        var agent = HarnessAgent.builder().agentId("probe").name("probe").model(this).workspace(root)
            .sessionLogStore((key, ctx) -> log).toolkit(kit).permissionContext(rules.build()).middleware(this)
            .disableShellTool().disableFilesystemTools().disableWebTools().disableSubagents()
            .disableDynamicSubagents().disableDefaultWorkspaceSkills().disableMemoryTools().disableMemoryHooks()
            .disableToolsConfig().build();
        s = agent.session(RuntimeContext.builder().userId("p0").sessionId("p0").build());
    }
    SessionLog observe(SessionLog journal) {
        return (SessionLog) Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{SessionLog.class},
            (proxy, method, args) -> {
                try {
                    Object result = method.invoke(journal, args);
                    if (method.getName().equals("inbox")) return observe((SessionLog)result);
                    if (method.getName().equals("commit")) {
                        for (Object item : (List<?>) args[3]) {
                            SessionEvent e = (SessionEvent) item;
                            if (script.equals("closing") && e.type().equals("inbox/closed")) gate();
                            if (e.type().equals("inbox/accepted")) cuts.put("command",disk.copy());
                            if (e.type().equals("inbox/applied") || e.payloadJson().contains("session_input"))
                                cuts.put(e.type(), disk.copy());
                        }
                    }
                    return result;
                } catch (InvocationTargetException e) { throw e.getCause(); }
            });
    }
    public void close() { release.countDown(); s.close(); }
    public String getModelName() { return "probe"; }
    static ToolUseBlock call(String name, String id) {
        return ToolUseBlock.builder().name(name).id(id).input(Map.of("key",id))
            .content("{\"key\":\""+id+"\"}").build();
    }
    void gate() {
        entered.countDown();
        try { check(release.await(20,TimeUnit.SECONDS)); }
        catch (InterruptedException e) { throw new IllegalStateException(e); }
    }
    public Flux<ChatResponse> stream(List<Msg> msgs, List<ToolSchema> tools, GenerateOptions options) {
        seen.add(msgs.stream().filter(m -> m.getRole()==MsgRole.USER).map(Msg::getId).toList());
        List<ContentBlock> blocks = new ArrayList<>();
        if (seen.size()==2 && script.equals("switch")) gate();
        if (seen.size()==1) {
            if (script.equals("hold") || script.equals("jsonHold") || script.equals("approvalResumeHold")) gate();
            if (script.equals("approval")) for (String id : List.of("a","b","c")) blocks.add(call("write",id));
            if (script.startsWith("card")) blocks.add(call("card","q"));
            if (script.equals("jsonmixed")) blocks.add(TextBlock.builder().text(CARD).build());
            if (script.contains("mixed")) blocks.add(call("write","w"));
        }
        boolean text = blocks.isEmpty();
        if (text) blocks.add(TextBlock.builder().text(script.equals("jsonFail") ? "{bad" : script.startsWith("json") && seen.size()==1 ? CARD : "done").build());
        return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString()).content(blocks)
            .finishReason(text ? "stop":"tool_calls").build());
    }
    static final String CARD = "{\"question\":\"pick\",\"options\":[{\"id\":\"x\",\"label\":\"X\"}]}";
    @Tool(description="p0", returnDirect=true, readOnly=true)
    public ToolResultBlock card(@ToolParam(name="key",description="key") String key) {
        cards++;
        if (script.equals("cardHold")) gate();
        if (script.equals("cardFail")) return ToolResultBlock.error("failure");
        return ToolResultBlock.text(CARD);
    }
    @Tool(description="p0")
    public String write(@ToolParam(name="key",description="key") String key) {
        writes.add(key);
        return "ok";
    }
    public Flux<AgentEvent> onActing(Agent agent, RuntimeContext ctx, ActingInput in,
                                     Function<ActingInput, Flux<AgentEvent>> next) {
        out("batch "+in.toolCalls().stream().map(ToolUseBlock::getId).toList());
        if (!script.endsWith("Unsafe") && (script.startsWith("json") ||
                (in.toolCalls().size()>1 && in.toolCalls().stream().anyMatch(t->t.getName().equals("card")))))
            return Flux.error(new IllegalStateException("mixed blocked"));
        return next.apply(in);
    }
    void idle() throws Exception {
        waitFor(() -> log.head().owner()==null && SessionTurns.read(log).latest()!=null);
    }
    void report() {
        out(script+" "+SessionTurns.read(log).turns().stream().map(SessionTurns.Turn::status).toList()
            +" seen="+seen+" writes="+writes+" cards="+cards+" pending="+s.pending().size()+" error="+s.executionError());
        out(log.readAfter(0,999).stream().map(SessionEvent::type)
            .filter(t -> t.startsWith("message/") || t.startsWith("inbox/") || t.contains("checkpoint") || t.startsWith("turn/")).toList());
    }
    SessionInbox.Snapshot inbox() { return new SessionInbox(log).snapshot(); }
    static void denied(Runnable action) {
        try { action.run(); throw new AssertionError("unexpected acceptance"); }
        catch (IllegalArgumentException | IllegalStateException expected) { out(expected.getMessage()); }
    }
    static Msg input(String id) {
        return Msg.builder().id("original-"+id).role(MsgRole.USER).name("user").textContent("same")
            .metadata(Map.of("requestId", id)).build();
    }
    // 仅实验模拟 SDK 内部扩展。仍走原生 freeze 和 Transaction.accept，不写日志。
    SessionInbox.Command adapted(String turn, String id) throws Exception {
        Method freeze = AgentSession.class.getDeclaredMethod("freeze", String.class, List.class);
        freeze.setAccessible(true);
        var frozen = ((List<?>)freeze.invoke(null,id,List.of(input(id)))).stream().map(Msg.class::cast).toList();
        return new SessionInbox(log).locked(tx -> {
            var snap = tx.snapshot();
            var head = log.head();
            if (!turn.equals(snap.turnId()) || !Objects.equals(snap.runId(),head.owner())
                || head.leaseUntil()<=System.currentTimeMillis()) throw new IllegalStateException("stale");
            return tx.accept(new SessionInbox.Command(id,"steer",turn,frozen,List.of()));
        });
    }
    static void steering() throws Exception {
        Map<String,Disk> copies;
        try (var p = new P0BoundaryProbe("hold")) {
            var a = p.s.submit("A","first");
            check(p.entered.await(10,TimeUnit.SECONDS));
            for (String id : List.of("r1","r2","r1")) p.s.steer(List.of(input(id)));
            for (int i=0;i<2;i++) p.s.steer(a,"same");
            for (int i=0;i<2;i++) p.adapted(a.turnId(),"p0-stable");
            var cmds = p.inbox().commands();
            check(cmds.size()==7);
            for (var cmd:cmds) {
                var msg = cmd.messages().getFirst();
                out(cmd.id()+" "+cmd.turnId()+" "+msg.getId()+" "+msg.getMetadata());
            }
            p.cuts.put("accepted",p.disk.copy());
            p.release.countDown();
            p.idle();
            p.report();
            check(p.seen.get(1).equals(cmds.stream().map(x->x.messages().getFirst().getId()).toList()));
            check(SessionTurns.read(p.log).applied().containsAll(cmds.subList(1,7).stream().map(SessionInbox.Command::id).toList()));
            denied(()->p.s.steer(a,"late"));
            copies = p.cuts;
        }
        for (String cut : List.of("accepted","state/checkpoint","inbox/applied")) {
            out("restart "+cut);
            try (var r = new P0BoundaryProbe("restore",Objects.requireNonNull(copies.get(cut)),1)) {
                var last = SessionTurns.read(r.log).latest();
                out("before "+last+" applied="+SessionTurns.read(r.log).applied().size()+" context="+
                    r.s.inspect().restore().getContext().stream().map(Msg::getId).toList());
                var recovery = r.log.acquire("recovery",Duration.ofSeconds(1));
                r.log.release(recovery);
                r.s.start();
                if (!last.ended()) r.s.resume(last.turnId());
                waitFor(()->!r.seen.isEmpty());
                r.idle();
                r.report();
                check(r.seen.equals(List.of(r.inbox().commands().stream().flatMap(c->c.messages().stream()).map(Msg::getId).toList())));
            }
        }
    }
    static void queue() throws Exception {
        Disk saved;
        try (var p = new P0BoundaryProbe("approval")) {
            var a = p.s.submit("A","first");
            p.idle();
            denied(()->p.s.steer(a,"late"));
            try (var before = new P0BoundaryProbe("restore",p.disk.copy(),0)) {
                before.s.start();
                SessionRecovery.cancelPending(before.log,a.turnId());
                before.s.start();
                check(before.inbox().commands().size()==1 && before.seen.isEmpty());
            }
            p.s.submit("B","second");
            saved = p.disk.copy();
            check(p.seen.size()==1);
        }
        try (var r = new P0BoundaryProbe("approvalResume",saved.copy(),0)) {
            r.s.start();
            r.s.submit("C","third");
            var decisions = new LinkedHashMap<String,SessionAnswer>();
            r.s.pending().keySet().forEach(id->decisions.put(id,SessionAnswer.reject("manual")));
            r.s.respond(decisions);
            waitFor(()->SessionTurns.read(r.log).turns().size()==3);
            r.idle();
            r.report();
            check(r.seen.equals(List.of(List.of("input-A-0"),List.of("input-A-0","input-B-0"),
                List.of("input-A-0","input-B-0","input-C-0"))));
        }
        try (var r = new P0BoundaryProbe("restore",saved,0)) {
            r.s.start();
            r.s.submit("B","second");
            denied(()->r.s.submit("B","different"));
            check(r.seen.isEmpty());
            SessionRecovery.cancelPending(r.log,SessionTurns.read(r.log).latest().turnId());
            r.s.start();
            waitFor(()->SessionTurns.read(r.log).turns().size()==2);
            r.idle();
            r.s.submit("B","second");
            r.report();
            check(r.seen.equals(List.of(List.of("input-A-0","input-B-0"))) && r.inbox().commands().size()==2);
            try (var again = new P0BoundaryProbe("restore",r.disk.copy(),0)) {
                again.s.start();
                again.s.submit("B","second");
                check(again.seen.isEmpty() && again.inbox().commands().size()==2);
                check(SessionTurns.read(again.log).latest().ended());
            }
        }
    }
    static void approvals(boolean batch) throws Exception {
        Disk saved;
        Map<String,SessionAnswer> answers = new LinkedHashMap<>();
        try (var p = new P0BoundaryProbe("approval")) {
            p.s.submit("A","first");
            p.idle();
            var ids = new TreeMap<String,String>();
            p.s.pending().forEach((id,event)->ids.put((String)((Map<?,?>)event.data().get("call")).get("id"),id));
            check(ids.size()==3);
            var deadline = Instant.EPOCH.plusSeconds(180);
            answers.put(ids.get("c"),SessionAnswer.approve());
            answers.put(ids.get("a"),SessionAnswer.reject("manual"));
            var now = Clock.fixed(deadline,ZoneOffset.UTC);
            if (!now.instant().isBefore(deadline)) answers.put(ids.get("b"),SessionAnswer.reject("timeout"));
            var lease = p.log.acquire("busy", Duration.ofMinutes(1));
            try { denied(()->p.s.respond(answers)); } finally { p.log.release(lease); }
            saved = p.disk.copy();
        }
        try (var p = new P0BoundaryProbe("approvalResume",saved,0)) {
            p.s.start();
            if (batch) {
                p.s.respond(answers);
                waitFor(()->p.s.pending().isEmpty());
                try (var r = new P0BoundaryProbe("approvalResumeHold",p.cuts.get("command"),1)) {
                    r.s.start();
                    check(r.entered.await(10,TimeUnit.SECONDS));
                    check(SessionTurns.read(r.log).latest().turnId().equals(p.inbox().commands().getFirst().turnId()));
                    r.s.steer(r.s.task("A"), "resume-input");
                    r.release.countDown();
                    r.idle();
                    r.report();
                    check(r.writes.equals(List.of("c")) && r.seen.size()==2);
                }
            }
            else for (var entry : answers.entrySet()) {
                long seq = p.log.head().seq();
                p.s.respond(entry.getKey(),entry.getValue());
                waitFor(()->p.log.head().seq()>seq);
                p.idle();
                p.report();
                if (p.s.pending().size()==2) {
                    try (var partial = new P0BoundaryProbe("approvalResume",p.disk.copy(),0)) {
                        partial.s.start();
                        denied(()->partial.s.respond(answers));
                        check(partial.s.pending().size()==2 && partial.writes.isEmpty());
                    }
                }
            }
            p.idle();
            p.report();
            check(p.writes.equals(List.of("c")) && p.s.pending().isEmpty());
            check(p.writes.equals(List.of("c")) && p.s.pending().isEmpty());
            out("respond commands "+p.inbox().commands().stream().map(c->c.requestIds().size()).toList());
            saved = p.disk.copy();
        }
        try (var p = new P0BoundaryProbe("restore",saved,0)) {
            p.s.start();
            out("reopened pending "+p.s.pending().size());
            try { out("replay "+p.s.respond(answers)); }
            catch (RuntimeException e) { out("replay rejected "+e.getMessage()); }
            p.report();
        }
    }
    static void closing() throws Exception {
        try (var p = new P0BoundaryProbe("closing")) {
            var task = p.s.submit("A","first");
            check(p.entered.await(10,TimeUnit.SECONDS));
            var started = new CountDownLatch(1);
            var late = CompletableFuture.runAsync(()->{
                started.countDown();
                denied(()->p.s.steer(task,"too late"));
            });
            check(started.await(5,TimeUnit.SECONDS));
            p.release.countDown();
            late.get(5,TimeUnit.SECONDS);
            p.idle();
            check(p.inbox().commands().size()==1 && p.seen.size()==1);
        }
    }
    static void switchTurn() throws Exception {
        try (var p = new P0BoundaryProbe("switch")) {
            var a = p.s.submit("A","first");
            p.idle();
            var b = p.s.submit("B","second");
            check(p.entered.await(10,TimeUnit.SECONDS));
            denied(()->p.s.steer(a,"late"));
            p.s.steer(List.of(input("for-A")));
            check(p.inbox().commands().getLast().turnId().equals(b.turnId()));
            p.release.countDown();
            p.idle();
            p.report();
            check(p.seen.getLast().size()==3);
        }
    }
    static void data() throws Exception {
        var model = new OpenUiCatalogTest.Script();
        var policy = OpenUiCatalogTest.policy(com.beyondzy.demo.enums.chat.OpenUiGenerationMode.ON_DEMAND,true);
        String marker = "P0_SYNTH_ONLY";
        String text = "submit\n\n{\"form\":{\"duration\":\"30\",\"count\":\""+marker+"\"}}";
        try (var db = new com.beyondzy.demo.support.ChatTestDatabase();
             var sessions = db.sessionsWithDirectory(root, model, List.of(), policy)) {
            sessions.submit("receipt","request",text,null,
                com.beyondzy.demo.config.chat.OpenUiTurnMiddleware.VERSION,"web-pc",UiSubmissionReceiptTest.spec());
            OpenUiCatalogTest.settled(sessions,"receipt","request");
            var log = sessions.log("receipt");
            var msgs = sessions.snapshot("receipt").messages();
            var method = com.beyondzy.demo.config.langfuse.LangfuseSpanEnricher.class.getDeclaredMethod("messagesJson",List.class);
            method.setAccessible(true);
            sessions.projection().sync("receipt");
            var store = sessions.projection().store();
            out("marker model="+model.seen.toString().contains(marker)
                +" inbox="+log.inbox().readAfter(0,999).toString().contains(marker)
                +" events="+log.readAfter(0,999).stream().filter(e->e.payloadJson().contains(marker)).map(SessionEvent::type).toList()
                +" traceSerializer="+method.invoke(null,msgs).toString().contains(marker)
                +" page="+com.beyondzy.demo.readmodel.ReadModelStore.json(store.page("receipt",20,null)).contains(marker)
                +" share="+sessions.shareSnapshot("receipt").toString().contains(marker));
        }
    }
    static void race() throws Exception {
        try (var p = new P0BoundaryProbe("approval"); var pool = Executors.newFixedThreadPool(2)) {
            var task = p.s.submit("A","first");
            p.idle();
            var answers = new HashMap<String,SessionAnswer>();
            p.s.pending().keySet().forEach(id->answers.put(id,SessionAnswer.approve()));
            var gate = new CyclicBarrier(2);
            var cancel = pool.submit(()->{gate.await(); SessionRecovery.cancelPending(p.log,task.turnId()); return "cancel";});
            var answer = pool.submit(()->{gate.await(); return p.s.respond(answers).commandId();});
            for (var f:List.of(cancel,answer)) {
                try { out(f.get(5,TimeUnit.SECONDS)); }
                catch (ExecutionException e) { out(e.getCause().getClass().getSimpleName()); }
            }
            waitFor(()->SessionTurns.read(p.log).latest().ended());
            p.idle();
            p.report();
            out("rejected="+p.inbox().rejected());
            check(new HashSet<>(p.writes).size()==p.writes.size());
            if ("cancelled".equals(SessionTurns.read(p.log).latest().status())) check(p.writes.isEmpty());
        }
    }
    static void run(String script) throws Exception {
        try (var p = new P0BoundaryProbe(script)) {
            var a = p.s.submit("A","first");
            if (script.equals("hold") || script.endsWith("Hold")) {
                check(p.entered.await(10,TimeUnit.SECONDS));
                p.s.steer(a,"same");
                p.release.countDown();
            }
            p.idle();
            p.report();
            var transcript = p.s.transcript().messages();
            out("pair="+transcript.stream().flatMap(m->m.getContentBlocks(ToolResultBlock.class).stream())
                .map(t->t.getId()+":"+t.getState()).toList()+" users="+transcript.stream().filter(m->m.getRole()==MsgRole.USER).count()
                +" cardInOutput="+p.log.readAfter(0,999).stream().anyMatch(e->e.type().equals("turn/output") && e.payloadJson().contains("question"))
                +" assistant="+transcript.stream().filter(m->m.getRole()==MsgRole.ASSISTANT).map(Msg::getTextContent).toList());
            if (!script.endsWith("Unsafe")) check(p.writes.isEmpty());
            if (script.startsWith("json") || script.startsWith("card")) {
                boolean valid = false;
                if ("completed".equals(SessionTurns.read(p.log).latest().status()) && p.s.pending().isEmpty()) {
                    try {
                        var codec = io.agentscope.core.util.JsonUtils.getJsonCodec();
                        valid = codec.fromJson(CARD,Map.class).equals(codec.fromJson(transcript.getLast().getTextContent(),Map.class));
                    } catch (RuntimeException ignored) { /* 非法结构不能登记 */ }
                }
                check(valid == Set.of("json","card").contains(script));
                check(transcript.stream().filter(m->m.getRole()==MsgRole.USER).count()==(script.endsWith("Hold") ? 2 : 1));
            }
        }
    }
    public static void main(String[] args) throws Exception {
        root = Files.createTempDirectory("p0-only");
        if (args.length==0) args = "queue steer closing switch batch serial race card cardFail cardmixedUnsafe cardmixed cardHold json jsonFail jsonmixed jsonHold data".split(" ");
        for (String script : args) switch(script) {
            case "closing" -> closing();
            case "switch" -> switchTurn();
            case "data" -> data();
            case "race" -> race();
            case "steer" -> steering();
            case "queue" -> queue();
            case "batch","serial" -> approvals(script.equals("batch"));
            default -> run(script);
        }
    }
}
