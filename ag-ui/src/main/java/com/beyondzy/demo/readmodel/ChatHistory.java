package com.beyondzy.demo.readmodel;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.session.SessionInteractions;
import io.agentscope.core.session.SessionLog;
import io.agentscope.core.session.SessionViews;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;

/**
 * 快照与游标：快照和它的 cursor 都来自同一个已提交前缀，保证不漏、不重（大纲 5.4.1）。
 *
 * <p>诊断类字段（执行错误、不确定工具、工作消息数、原始 trace 尾窗）已按最小闭环砍掉。
 */
public final class ChatHistory {

    /** 一轮 turn 的归并视图：turnId、本次执行 runId、终态。 */
    public record Turn(String turnId, String runId, String status) {}

    /** 一条原始已提交事件的轻量帧（只取展示需要的字段，大载荷按需读取）。 */
    public record Frame(
            long seq,
            String eventId,
            String type,
            String turnId,
            String runId,
            Map<String, Object> data) {}

    /**
     * 快照响应：
     * messages=完整消息历史，items=聚合后的消息项/工具卡片，turns=按 turnId 归并的轮次，
     * pending=执行日志尚未解决的交互（完整答复进度还需联合 Inbox），checkpointSeq=最近检查点序号。
     */
    public record Snapshot(
            String sessionId,
            String cursor,
            List<Msg> messages,
            List<ChatItems.Item> items,
            List<Turn> turns,
            List<Frame> pending,
            long checkpointSeq,
            String activeRun,
            boolean hasInteractions) {}

    /** 来源状态仅供服务端接续，不放入发给浏览器的 Snapshot。每个订阅独立推进自己的游标。 */
    public record Replay(Snapshot snapshot, UserMessageOrigin.State origin) {
        public UserMessageOrigin originAt(SessionLog log, long after) {
            long seq = position(snapshot.sessionId(), snapshot.cursor());
            if (after > seq) throw new IllegalArgumentException("游标已超过历史水位，请重新加载快照");
            if (after != seq) return UserMessageOrigin.at(log, after);
            var restored = new UserMessageOrigin();
            restored.restore(origin);
            return restored;
        }
    }

    public static Snapshot snapshot(String sessionId, SessionLog log) {
        return replay(sessionId, log).snapshot();
    }

    /** 一次顺序读取同时生成消息、卡片和恢复状态。审批仍使用未经展示过滤的执行事实。 */
    public static Replay replay(String sessionId, SessionLog log) {
        var head = log.head();
        // 活跃 run 必须与下方事实扫描读自同一个 head，避免跨越 run 写入租约造成误标
        String activeRun = head.leaseUntil() > System.currentTimeMillis() ? head.owner() : null;
        var facts = new ArrayList<SessionEvent>();
        var visible = new ArrayList<SessionEvent>();
        var items = new ChatItems();

        // 按 turnId 归并轮次：run/start 标 running/interrupted，run/end 用终态覆盖
        var turns = new LinkedHashMap<String, Turn>();
        long checkpoint = 0;
        boolean hasInteractions = false;
        for (var fact : log.scan(0, head.seq())) {
            facts.add(fact);
            if (items.apply(fact)) visible.add(fact);
            if (fact.type().equals("state/checkpoint")) checkpoint = fact.seq();
            // 页面读取只在存在审批事实时才需要联合查询 Inbox；普通会话可跳过整段交互重扫。
            if (fact.type().startsWith("interaction/")) hasInteractions = true;
            if (fact.turnId() == null) continue;
            if (fact.type().equals("run/start"))
                turns.put(
                        fact.turnId(),
                        new Turn(
                                fact.turnId(),
                                fact.executionRunId(),
                                fact.executionRunId().equals(activeRun)
                                        ? "running"
                                        : "interrupted"));
            if (fact.type().equals("run/end"))
                turns.put(
                        fact.turnId(),
                        new Turn(
                                fact.turnId(),
                                fact.executionRunId(),
                                String.valueOf(fact.data().get("status"))));
        }

        var snapshot = new Snapshot(
                sessionId,
                cursor(sessionId, head.seq()),
                transcript(head, visible),
                items.items(),
                List.copyOf(turns.values()),
                hasInteractions ? SessionInteractions.pending(new Prefix(head, facts)).values().stream()
                        .map(ChatHistory::frame)
                        .toList() : List.of(),
                checkpoint,
                activeRun,
                hasInteractions);
        return new Replay(snapshot, items.originState());
    }

    /** 从日志起点顺序读取。调用方自行选择首问、最终回答等业务事件，无需管理输入来源。 */
    public static Iterable<SessionEvent> visibleEvents(SessionLog log, long through) {
        return () -> StreamSupport.stream(log.scan(0, through).spliterator(), false)
                .filter(new UserMessageOrigin()::accept).iterator();
    }

    /** 利用框架的消息视图，只整理指定范围内新增的已提交事实。 */
    public static List<Msg> messagesFrom(SessionLog.Head head, List<SessionEvent> facts) {
        return transcript(head, facts.stream().filter(new UserMessageOrigin()::accept).toList());
    }

    // 原卡答复正文只供执行使用，旧版历史和事件流也只暴露摘要。
    private static Msg publicMessage(Msg msg) {
        if (msg.getRole()!=MsgRole.USER || !msg.getMetadata().containsKey("chat_card_id")) return msg;
        return Msg.builder().id(msg.getId()).role(MsgRole.USER)
                .content(io.agentscope.core.message.TextBlock.builder().text("已提交业务答复").build()).build();
    }

    private static List<Msg> transcript(SessionLog.Head head, List<SessionEvent> visible) {
        // transcript 还会从 migration/baseline 直接读取历史上下文。
        return SessionViews.transcript(new Prefix(head, visible)).messages().stream()
                .filter(msg -> msg.getRole() != MsgRole.USER || UserMessageOrigin.chatInput(msg))
                .map(ChatHistory::publicMessage)
                .toList();
    }

    /** 拼装游标字符串 session:seq。 */
    public static String cursor(String session, long seq) {
        return session + ":" + seq;
    }

    /** 解析游标：校验归属本会话并返回 seq；空游标返回 0。 */
    public static long position(String session, String cursor) {
        if (cursor == null || cursor.isBlank()) return 0;
        if (!cursor.startsWith(session + ":"))
            throw new IllegalArgumentException("游标属于其他会话");
        long seq = Long.parseLong(cursor.substring(session.length() + 1));
        if (seq < 0) throw new IllegalArgumentException("非法游标");
        return seq;
    }

    /** 把原始事件压成轻量帧（只取展示需要的字段）。 */
    public static Frame frame(SessionEvent fact) {
        var data = new LinkedHashMap<String, Object>();
        var payload = fact.data();
        for (String key :
                List.of(
                        "message", "requestId", "kind", "call", "status",
                        "reason", "modelCallId", "toolCallId"))
            if (payload.get(key) != null) data.put(key, payload.get(key));
        if ("message/user".equals(fact.type()) && data.get("message")!=null) {
            var raw=com.beyondzy.demo.support.Payloads.message(data.get("message"));
            var safe=publicMessage(raw);
            if (safe!=raw) data.put("message",safe);
        }
        return new Frame(
                fact.seq(), fact.eventId(), fact.type(),
                fact.turnId(), fact.executionRunId(), data);
    }

    /** 只读视图：SessionViews 不得越过本快照的 head 推进。 */
    private record Prefix(SessionLog.Head head, List<SessionEvent> facts) implements SessionLog {
        public List<SessionEvent> readAfter(long seq, int limit) {
            return facts.stream().filter(e -> e.seq() > seq).limit(limit).toList();
        }

        public Iterable<SessionEvent> scan(long after, long through) {
            return facts.stream().filter(e -> e.seq() > after && e.seq() <= through).toList();
        }

        public Writer acquire(String owner, Duration lease) {
            throw new UnsupportedOperationException();
        }

        public void renew(Writer writer, Duration lease) {
            throw new UnsupportedOperationException();
        }

        public void release(Writer writer) {
            throw new UnsupportedOperationException();
        }

        public Head commit(Writer writer, String batch, long seq, List<SessionEvent> events) {
            throw new UnsupportedOperationException();
        }
    }
}
