package com.beyondzy.demo.session;

import io.agentscope.core.message.Msg;
import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.session.SessionInbox;
import io.agentscope.core.session.SessionLog;
import com.beyondzy.demo.service.display.DisplayIndexService;
import com.beyondzy.demo.readmodel.UserMessageOrigin;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.List;

/** 从 SessionLog 和 Inbox 派生会话目录；已完成会话的展示快照仍保存在 MySQL。 */
public final class ThreadCatalog {
    public record Summary(String id, String title, long createdAt, long updatedAt, long seq, boolean named, boolean pinned) {
        public Summary(String id, String title, long createdAt, long updatedAt, long seq, boolean named) {
            this(id, title, createdAt, updatedAt, seq, named, false);
        }
    }
    public record Page(List<Summary> threads, String nextCursor) {}
    public record DisplayMessage(String id, String role, String text) {}
    public record DisplayTurn(String runId, String status) {}
    public record DisplaySnapshot(long seq, List<DisplayMessage> messages, List<DisplayTurn> turns) {}
    private record Position(long updatedAt, String id, long expires, boolean pinned) {}

    private record Cached(Summary summary, long inboxSeq) {}

    private final Supplier<List<String>> ids;
    private final Function<String, SessionLog> logs;
    private final Map<String, Cached> summaries = new HashMap<>();
    // display_head 没有格式列。进程首次访问按日志重建，以后只增量复用本版确认过的水位。
    private final Map<String, Long> verifiedDisplays = new HashMap<>();
    private final DisplayIndexService displayIndex;

    ThreadCatalog(Supplier<List<String>> ids, Function<String, SessionLog> logs, DisplayIndexService displayIndex) {
        this.ids = ids;
        this.logs = logs;
        this.displayIndex = displayIndex;
    }

    synchronized Summary get(String id) {
        if (!ids.get().contains(id)) return null;
        return sync(id, logs.apply(id));
    }

    /** 只扫描新增事实；标题取自已提交 Inbox 中的首条用户消息。 */
    synchronized Summary sync(String id, SessionLog log) {
        long head = log.head().seq(), inboxHead = log.inbox().head().seq();
        Cached cached = summaries.get(id);
        if (cached != null && cached.summary().seq() == head && cached.inboxSeq() == inboxHead)
            return cached.summary();
        if (head == 0 && inboxHead == 0) {
            summaries.remove(id);
            return null;
        }
        Summary old = cached == null ? null : cached.summary();
        long createdAt = old == null ? Long.MAX_VALUE : old.createdAt();
        long updatedAt = old == null ? 0 : old.updatedAt();
        String name = old == null ? fallback(id) : old.title();
        boolean named = old != null && old.named();
        for (SessionEvent event : log.inbox().scan(cached == null ? 0 : cached.inboxSeq(), inboxHead)) {
            if (event.occurredAt() > 0) {
                createdAt = Math.min(createdAt, event.occurredAt());
                updatedAt = Math.max(updatedAt, event.occurredAt());
            }
            if (!named && event.type().equals("inbox/accepted")) {
                SessionInbox.Command command = event.payload(SessionInbox.Command.class);
                if (!command.kind().equals("submit")) continue;
                for (Msg message : command.messages()) {
                    if (!UserMessageOrigin.chatInput(message)) continue;
                    String value = message.getTextContent();
                    if (value == null || value.isBlank()) continue;
                    name = title(value); named = true; break;
                }
            }
        }
        if (head > 0) {
            SessionEvent latest = log.readAfter(head - 1, 1).getFirst();
            if (latest.occurredAt() > 0) {
                if (old == null && inboxHead == 0) createdAt = Math.min(createdAt, latest.occurredAt());
                updatedAt = Math.max(updatedAt, latest.occurredAt());
            }
        }
        // 兼容早期只有执行日志、没有 Inbox 的会话；正常新会话无需扫描执行前缀。
        if (!named && head > 0) {
            var origin = new UserMessageOrigin();
            for (SessionEvent event : log.scan(0, head)) {
                if (event.occurredAt() > 0) createdAt = Math.min(createdAt, event.occurredAt());
                try {
                    Msg message = origin.observe(event);
                    if (message == null) continue;
                    String value = message.getTextContent();
                    if (value != null && !value.isBlank()) {
                        name = title(value);
                        named = true;
                        break;
                    }
                } catch (RuntimeException ignored) {
                    // 旧格式中无法解码的消息不影响其余会话的列表。
                }
            }
        }
        if (createdAt == Long.MAX_VALUE) createdAt = System.currentTimeMillis();
        Summary value = new Summary(id, name, createdAt, Math.max(createdAt, updatedAt), head, named);
        summaries.put(id, new Cached(value, inboxHead));
        return value;
    }

    synchronized Page page(int requestedLimit, String cursor) {
        return page(requestedLimit, cursor, com.beyondzy.demo.service.session.AgentSessionService.Sidebar.empty());
    }

    synchronized Page page(int requestedLimit, String cursor, com.beyondzy.demo.service.session.AgentSessionService.Sidebar sidebar) {
        int limit = requestedLimit <= 0 ? 20 : Math.min(requestedLimit, 100);
        Position after = decode(cursor);
        List<Summary> rows = ids.get().stream().filter(id -> !sidebar.hidden().contains(id)).map(id -> sync(id, logs.apply(id)))
                .filter(java.util.Objects::nonNull)
                .map(value -> new Summary(value.id(), value.title(), value.createdAt(), value.updatedAt(), value.seq(), value.named(), sidebar.pinned().contains(value.id())))
                .filter(value -> after == null || after.pinned() && !value.pinned()
                        || value.pinned() == after.pinned() && (value.updatedAt() < after.updatedAt()
                        || value.updatedAt() == after.updatedAt() && value.id().compareTo(after.id()) < 0))
                .sorted(Comparator.comparing(Summary::pinned).reversed().thenComparing(Comparator.comparingLong(Summary::updatedAt).reversed())
                        .thenComparing(Summary::id, Comparator.reverseOrder()))
                .limit(limit + 1L).toList();
        boolean more = rows.size() > limit;
        List<Summary> result = more ? rows.subList(0, limit) : rows;
        long expires = after == null ? System.currentTimeMillis() + 30 * 60_000L : after.expires();
        String next = more ? encode(result.getLast(), expires) : null;
        return new Page(List.copyOf(result), next);
    }

    synchronized DisplaySnapshot display(String id, long seq) { return readDisplay(id, seq, false); }
    synchronized DisplaySnapshot previousDisplay(String id, long seq) { return readDisplay(id, seq, true); }

    private DisplaySnapshot readDisplay(String id, long seq, boolean previous) {
        Long verified = verifiedDisplays.get(id);
        if (verified == null) return null;
        var snapshot = displayIndex.readSnapshot(id, seq, previous);
        if (snapshot == null || snapshot.seq() != verified.longValue()) return null;
        List<DisplayMessage> messages = snapshot.messages().stream()
                .map(item -> new DisplayMessage(item.getMessageId(), item.getRole(), item.getContent())).toList();
        List<DisplayTurn> turns = snapshot.turns().stream()
                .map(item -> new DisplayTurn(item.getRunId(), item.getStatus())).toList();
        return new DisplaySnapshot(snapshot.seq(), messages, turns);
    }

    /** 消息、轮次和水位在同一事务中更新。 */
    synchronized void saveDisplay(String id, DisplaySnapshot value) {
        displayIndex.saveSnapshot(id, value.seq(),
                value.messages().stream().map(item -> new DisplayIndexService.Message(item.id(), item.role(), item.text())).toList(),
                value.turns().stream().map(item -> new DisplayIndexService.Turn(item.runId(), item.status())).toList());
        verifiedDisplays.put(id, value.seq());
    }

    public static String title(String text) {
        String trimmed = text.strip();
        return trimmed.length() > 24 ? trimmed.substring(0, 24) + "…" : trimmed;
    }
    public static String fallback(String id) { return "会话 " + (id.length() > 12 ? id.substring(0, 8) : id); }
    public static String iso(long epochMillis) { return Instant.ofEpochMilli(epochMillis).toString(); }

    private static String encode(Summary value, long expires) {
        String plain = expires + ":" + value.updatedAt() + ":" + value.id() + ":" + (value.pinned() ? "1" : "0");
        return Base64.getUrlEncoder().withoutPadding().encodeToString(plain.getBytes(StandardCharsets.UTF_8));
    }

    private static Position decode(String cursor) {
        if (cursor == null || cursor.isBlank()) return null;
        try {
            String plain = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            String[] parts = plain.split(":", -1);
            if (parts.length != 3 && parts.length != 4) throw new IllegalArgumentException();
            if (parts.length == 4 && !parts[3].matches("[01]")) throw new IllegalArgumentException();
            long expires = Long.parseLong(parts[0]), time = Long.parseLong(parts[1]);
            String id = parts[2];
            if (expires < System.currentTimeMillis() || time < 0 || !id.matches("[A-Za-z0-9_-]{1,80}"))
                throw new IllegalArgumentException();
            return new Position(time, id, expires, parts.length == 4 && "1".equals(parts[3]));
        } catch (RuntimeException error) { throw new IllegalArgumentException("非法的会话列表游标", error); }
    }
}
