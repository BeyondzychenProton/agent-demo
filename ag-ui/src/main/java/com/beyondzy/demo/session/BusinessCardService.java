package com.beyondzy.demo.session;

import static com.beyondzy.demo.readmodel.ReadModelStore.*;
import static com.beyondzy.demo.tools.UserChoiceTools.*;
import com.beyondzy.demo.exception.session.SessionNotFoundException;
import com.beyondzy.demo.support.Payloads;
import com.beyondzy.demo.web.chat.req.CardResponseRequest;
import com.beyondzy.demo.session.BusinessCardHandler.*;
import io.agentscope.core.message.*;
import io.agentscope.core.session.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class BusinessCardService {
    private final ChatSessions sessions;
    private final InputQueue queue;
    private final BusinessCardHandler choice=new ChoiceHandler();
    private final BusinessCardHandler openUi=new OpenUiCardHandler();
    private final Map<Long,Long> scanned=new ConcurrentHashMap<>();

    BusinessCardService(ChatSessions sessions,InputQueue queue) {
        this.sessions=sessions;
        this.queue=queue;
    }

    private record Source(String turn,String message,String block,long seq,Schema schema) {
        String node() { return schema.ui()==null?"choice":schema.ui().node().node(); }
        String kind() { return schema.ui()==null?"choice":"openui"; }
        String version() {
            if (schema.ui()!=null) return InputQueue.sha256(json(this));
            // 保持 P4 已登记来源的序列化形状。
            record LegacySchema(String question,List<HitlService.ChoiceOption> options) {}
            record Legacy(String turn,String message,String block,long seq,LegacySchema schema) {}
            return InputQueue.sha256(json(new Legacy(turn,message,block,seq,new LegacySchema(schema.question(),schema.options()))));
        }
    }
    public record Card(String cardId,String messageId,String sourceVersion,Schema schema,
                       String requestId,Long acceptedAt,String state,Answer answer) {}
    public record Window(long interactionRevision,List<Card> items) {}

    // 只认框架直接返回、同轮成功配对、正常结束的原消息。普通正文、工具中间输出都不能登记。
    private List<Source> sources(SessionLog log,long from,long end,Card expected) {
        Map<String,Object> metadata=Map.of();
        var results=new ArrayList<ToolResultBlock>();
        List<Source> ui=List.of();
        var found=new ArrayList<Source>();
        ToolUseBlock call=null;
        boolean paired=false;
        Source candidate=null;
        String turn=null;
        for (var e:log.scan(from,end)) {
            if ("run/start".equals(e.type())) {
                turn=e.turnId();
                metadata=Map.of();
                results.clear();
                ui=List.of();
                call=null;
                paired=false;
                candidate=null;
            }
            if (turn==null || !turn.equals(e.turnId())) continue;
            switch (e.type()) {
                case "message/user" -> {
                    var msg=Payloads.message(e.data().get("message"));
                    if (msg.getMetadata().containsKey("chat_card_channel")) metadata=msg.getMetadata();
                }
                case "message/assistant" -> {
                    var msg=Payloads.message(e.data().get("message"));
                    var calls=msg.getContentBlocks(ToolUseBlock.class);
                    if (!calls.isEmpty()) {
                        call=calls.size()==1 && CARD.equals(calls.getFirst().getName()) ? calls.getFirst() : null;
                        paired=false;
                    }
                }
                case "tool/result" -> {
                    var msg=Payloads.message(e.data().get("message"));
                    results.addAll(msg.getContentBlocks(ToolResultBlock.class));
                    if (call==null) continue;
                    for (var result:msg.getContentBlocks(ToolResultBlock.class))
                        if (call.getId().equals(result.getId()) && CARD.equals(result.getName()) && result.getState()==ToolResultState.SUCCESS) paired=true;
                }
                case "turn/output" -> {
                    candidate=null;
                    ui=List.of();
                    if (!"completed".equals(e.data().get("status"))) continue;
                    var msg=Payloads.message(e.data().get("message"));
                    if (msg.getRole()==MsgRole.ASSISTANT && !msg.hasContentBlocks(ToolUseBlock.class)
                            && !Boolean.TRUE.equals(msg.getMetadata().get(MessageMetadataKeys.TOOL_RETURN_DIRECT))
                            && msg.getTextContent().contains("openui-lang") && metadata.get("chat_card_channel") instanceof String channel
                            && (expected==null || msg.getId().equals(expected.messageId) && expected.schema.ui()!=null)) {
                        String catalog=com.beyondzy.demo.config.chat.OpenUiTurnMiddleware.cardCatalog(metadata,results,sessions.openUiPolicy());
                        if (catalog!=null) ui=uiSources(turn,msg,e.seq(),channel,catalog,expected);
                    }
                    if (!paired || call==null) continue;
                    if (!Boolean.TRUE.equals(msg.getMetadata().get(MessageMetadataKeys.TOOL_RETURN_DIRECT))
                            || !(call.getInput().get("question") instanceof String question)
                            || !(call.getInput().get("options") instanceof List<?> options)
                            || !valid(question,options) || !(PREFIX+question).equals(msg.getTextContent())) continue;
                    var schema=new Schema(question,HitlService.choiceOptions(call));
                    if (ChoiceHandler.unsafe(json(schema))) continue;
                    candidate=new Source(turn,msg.getId(),call.getId(),e.seq(),schema);
                }
                case "run/end" -> {
                    if (candidate!=null && "completed".equals(e.data().get("status"))) found.add(candidate);
                    if ("completed".equals(e.data().get("status"))) found.addAll(ui);
                    turn=null;
                }
                default -> {}
            }
        }
        return found;
    }

    private List<Source> uiSources(String turn,Msg msg,long seq,String channel,String catalog,Card expected) {
        String text=msg.getTextContent(), hash=InputQueue.sha256(text);
        // 受理事务只复核原文摘要、目录及冻结结构，不在行锁期间启动解析进程。
        var nodes=expected==null?OpenUiCardHandler.parse(text,catalog):List.of(expected.schema.ui().node());
        var sources=new ArrayList<Source>();
        for (var node:nodes) {
            if (ChoiceHandler.unsafe(json(node.actions()))) continue;
            var schema=new Schema(null,List.of(),new OpenUiCardHandler.Ui(channel,catalog,hash,node));
            sources.add(new Source(turn,msg.getId(),node.start()+"-"+node.digest(),seq,schema));
        }
        return sources;
    }

    private boolean allowed(Card card) {
        var ui=card.schema.ui();
        return ui==null || Boolean.TRUE.equals(sessions.openUiPolicy().capabilities(sessions.activeUserId(),ui.channel()).get("interactionEnabled"));
    }

    void register(String thread,SessionLog log,long end) {
        var scope=queue.scope(thread,false);
        if (scope==null || scope.hidden()) return;
        long from=scanned.getOrDefault(scope.pk(),0L);
        if (from==end) return;
        for (var source:sources(log,from<end?from:0,end,null)) {
            queue.tx.executeWithoutResult(tx->{
                var s=queue.scope(thread,true);
                if (s.hidden() || queue.db.queryForObject("SELECT COUNT(*) FROM chat_business_card WHERE session_pk=? AND message_id=? AND origin_turn_id=? AND block_key=? AND node_key=?",
                        Integer.class,s.pk(),source.message,source.turn,source.block,source.node())>0) return;
                queue.db.update("INSERT INTO chat_business_card(session_pk,card_id,origin_turn_id,message_id,source_version,"+
                        "block_key,node_key,kind,schema_snapshot,context_ref) VALUES(?,?,?,?,?,?,?,?,?,?)",
                        s.pk(),UUID.randomUUID().toString(),source.turn,source.message,source.version(),
                        source.block,source.node(),source.kind(),json(source.schema),source.seq);
                queue.db.update("UPDATE agent_session SET interaction_revision=interaction_revision+1 WHERE id=?",s.pk());
            });
        }
        // 仅在轮次已结束时推进内存游标。进程重启按稳定来源去重补偿。
        var latest=SessionTurns.read(log).latest();
        if (latest!=null && latest.ended() && log.head().seq()==end) scanned.put(scope.pk(),end);
    }

    private List<Card> query(long pk,String filter,List<String> params,boolean detail) {
        var args=new ArrayList<Object>();
        args.add(pk);
        args.addAll(params);
        return queue.db.query("SELECT c.card_id,c.message_id,c.source_version,c.schema_snapshot,i.request_id,i.accepted_at,i.state,"+
                (detail?"i.card_response":"NULL")+" FROM chat_business_card c LEFT JOIN chat_input i "+
                "ON c.session_pk=i.session_pk AND c.card_id=i.card_id WHERE c.session_pk=? AND c.kind IN ('choice','openui') AND "+filter,
                (r,n)->new Card(r.getString(1),r.getString(2),r.getString(3),decode(r.getString(4),Schema.class),
                        r.getString(5),r.getObject(6,Long.class),r.getString(7),
                        r.getString(8)==null?null:decode(r.getString(8),Answer.class)),args.toArray());
    }

    private InputQueue.Scope scope(String thread,boolean lock) {
        sessions.assertAccessible(thread);
        var s=queue.scope(thread,lock);
        if (s==null || s.hidden()) throw new SessionNotFoundException("会话不存在");
        return s;
    }

    public Window window(String thread,List<String> messages) {
        if (messages.isEmpty() || messages.size()>100) throw new IllegalArgumentException("窗口大小超限");
        var s=scope(thread,false);
        return new Window(s.rev(),query(s.pk(),"c.message_id IN ("+String.join(",",Collections.nCopies(messages.size(),"?"))+")",messages,false).stream().filter(this::allowed).toList());
    }

    private Card get(long pk,String id) {
        return query(pk,"c.card_id=?",List.of(id),true).stream().filter(this::allowed).findFirst()
                .orElseThrow(()->new SessionNotFoundException("业务卡不存在"));
    }

    public Card detail(String thread,String id) { return get(scope(thread,false).pk(),id); }

    public Card respond(String thread,String id,CardResponseRequest body) {
        String request=ChatSessions.id(body.request_id());
        synchronized (sessions) {
            var result=queue.tx.execute(tx->{
                var s=scope(thread,true);
                var refs=queue.db.query("SELECT context_ref FROM chat_business_card WHERE session_pk=? AND card_id=? FOR UPDATE",
                        (r,i)->r.getLong(1),s.pk(),id);
                if (refs.isEmpty()) throw new SessionNotFoundException("业务卡不存在");
                var card=get(s.pk(),id);
                if (!card.sourceVersion.equals(body.source_version())) throw new IllegalStateException("CARD_SOURCE_CONFLICT");
                var handler=card.schema.ui()==null?choice:openUi;
                var answer=handler.validate(card.schema,body);
                if (card.requestId!=null) {
                    if (request.equals(card.requestId) && answer.equals(card.answer)) return card;
                    throw queue.conflict("CARD_ALREADY_SUBMITTED");
                }
                queue.requireAdmission();
                var log=sessions.log(thread);
                if (sources(log,0,log.head().seq(),card).stream().noneMatch(src->src.seq==refs.getFirst()
                        && src.message.equals(card.messageId) && src.version().equals(card.sourceVersion)
                        && src.schema.equals(card.schema))) throw new IllegalStateException("CARD_SOURCE_CONFLICT");
                var message=handler.continuation(card.schema,answer);
                sessions.prepareInput(thread,request,message);
                queue.enqueueCard(s,id,request,answer,message);
                return get(s.pk(),id);
            });
            queue.wake(thread);
            return result;
        }
    }
}
