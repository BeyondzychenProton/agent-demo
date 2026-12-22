package com.beyondzy.demo.session;

import io.agentscope.core.message.Msg;
import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.session.SessionInbox;
import io.agentscope.core.session.SessionLog;
import com.beyondzy.demo.service.display.DisplayIndexService;
import com.beyondzy.demo.service.session.AgentSessionService;
import com.beyondzy.demo.domain.session.AgentSessionBean;
import com.beyondzy.demo.support.DbTimes;
import com.beyondzy.demo.service.session.AgentSessionService.Sidebar;
import com.beyondzy.demo.contract.UserContext;
import com.beyondzy.demo.readmodel.UserMessageOrigin;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.List;

/** 正式目录走数据库分页；无目录服务的独立实例保留日志查询兼容。 */
public final class ThreadCatalog implements AutoCloseable {
    private static final int READERS = 4;
    private final ExecutorService readers = Executors.newFixedThreadPool(READERS,
            Thread.ofPlatform().daemon(true).name("thread-catalog-", 0).factory());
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
    private record UserThread(String user, String id) {}
    private record Continuation(String cursor, Sidebar sidebar, List<Summary> rows, int offset) {}

    private final Supplier<String> user;
    private final Supplier<List<String>> ids;
    private final Consumer<List<String>> checkAccess;
    private final Function<String, SessionLog> logs;
    private final Map<UserThread, Cached> summaries = new ConcurrentHashMap<>();
    // 每位用户仅保留最近一次分页的排序结果。重启、淘汰或切换实例后仍能按原游标续读。
    private final Map<String, Continuation> continuations = Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, Continuation> eldest) {
                    return size() > 64;
                }
            });
    // display_head 没有格式列。进程首次访问按日志重建，以后只增量复用本版确认过的水位。
    private final Map<String, Long> verifiedDisplays = new HashMap<>();
    private final DisplayIndexService displayIndex;

    ThreadCatalog(Supplier<String> user, Supplier<List<String>> ids, Consumer<List<String>> checkAccess,
                  Function<String, SessionLog> logs, DisplayIndexService displayIndex) {
        this.user = user;
        this.ids = ids;
        this.checkAccess = checkAccess;
        this.logs = logs;
        this.displayIndex = displayIndex;
    }

    Summary get(String id) {
        if (!ids.get().contains(id)) return null;
        checkAccess.accept(List.of(id));
        return sync(user.get(), id);
    }

    /** 同一用户同一会话的水位更新串行化，整个目录不持锁做 I/O。 */
    private Summary sync(String userId, String id) {
        var cached = summaries.compute(new UserThread(userId, id), (key, old) -> read(id, logs.apply(id), old));
        return cached == null ? null : cached.summary();
    }

    /** 只扫描新增事实；标题取自已提交 Inbox 中的首条用户消息。 */
    private Cached read(String id, SessionLog log, Cached cached) {
        long head = log.head().seq(), inboxHead = log.inbox().head().seq();
        if (cached != null && cached.summary().seq() == head && cached.inboxSeq() == inboxHead)
            return cached;
        if (head == 0 && inboxHead == 0) return null;
        if (cached != null && (cached.summary().seq() > head || cached.inboxSeq() > inboxHead)) cached = null;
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
        return new Cached(value, inboxHead);
    }

    /** 数据库目录按键集翻页。列表不访问日志，seq=0 表示未读取执行水位。 */
    static Page directory(AgentSessionService service,
                          long userId, String agent, int requestedLimit, String cursor) {
        int limit = requestedLimit <= 0 ? 20 : Math.min(requestedLimit, 100);
        Position after = decode(cursor);
        var rows = service.page(userId, agent, after != null && after.pinned(),
                after == null ? null : after.updatedAt(), after == null ? null : after.id(), limit + 1);
        var result = rows.stream().limit(limit).map(ThreadCatalog::summary).toList();
        long expires = after == null ? System.currentTimeMillis() + 30 * 60_000L : after.expires();
        return new Page(result, rows.size() > limit ? encode(result.getLast(), expires) : null);
    }

    static Summary summary(AgentSessionBean row) {
        return new Summary(row.getSessionId(), row.getTitle(),
                DbTimes.toEpochMilli(row.getGmtCreate()),
                DbTimes.toEpochMilli(row.getLastMessageTime()), 0, true, row.isPinned());
    }

    Page page(int requestedLimit, String cursor) {
        return page(requestedLimit, cursor, Sidebar.empty());
    }

    Page page(int requestedLimit, String cursor, Sidebar sidebar) {
        int limit = requestedLimit <= 0 ? 20 : Math.min(requestedLimit, 100);
        Position after = decode(cursor);
        String userId = user.get();
        var previous = after == null ? null : continuations.get(userId);
        boolean resume = previous != null && previous.cursor().equals(cursor) && previous.sidebar().equals(sidebar);
        List<Summary> rows = resume ? previous.rows() : sortedRows(userId, sidebar, after);
        int offset = resume ? previous.offset() : 0;
        int end = Math.min(rows.size(), offset + limit);
        var result = List.copyOf(rows.subList(offset, end));
        // 排序快照不能替代访问校验。首次排序已检查所有候选，续页只检查本页。
        if (resume) checkAccess.accept(result.stream().map(Summary::id).toList());
        long expires = after == null ? System.currentTimeMillis() + 30 * 60_000L : after.expires();
        String next = end < rows.size() ? encode(result.getLast(), expires) : null;
        if (next != null) continuations.put(userId, new Continuation(next, sidebar, rows, end));
        else if (resume) continuations.remove(userId, previous);
        return new Page(result, next);
    }

    private List<Summary> sortedRows(String userId, Sidebar sidebar, Position after) {
        var visible = ids.get().stream().filter(id -> !sidebar.hidden().contains(id)).toList();
        checkAccess.accept(visible);
        return summariesFor(userId, visible).stream()
                .filter(java.util.Objects::nonNull)
                .map(value -> new Summary(value.id(), value.title(), value.createdAt(), value.updatedAt(), value.seq(), value.named(), sidebar.pinned().contains(value.id())))
                .filter(value -> after == null || after.pinned() && !value.pinned()
                        || value.pinned() == after.pinned() && (value.updatedAt() < after.updatedAt()
                        || value.updatedAt() == after.updatedAt() && value.id().compareTo(after.id()) < 0))
                .sorted(Comparator.comparing(Summary::pinned).reversed().thenComparing(Comparator.comparingLong(Summary::updatedAt).reversed())
                        .thenComparing(Summary::id, Comparator.reverseOrder()))
                .toList();
    }

    /** 归属校验在请求线程完成。每次最多提交四组日志读取，所有用户共用四个读取线程。 */
    private List<Summary> summariesFor(String userId, List<String> visible) {
        if (visible.size() <= READERS) return visible.stream().map(id -> sync(userId, id)).toList();
        int size = Math.ceilDiv(visible.size(), READERS);
        var groups = new ArrayList<CompletableFuture<List<Summary>>>();
        for (int i = 0; i < visible.size(); i += size) {
            var batch = visible.subList(i, Math.min(i + size, visible.size()));
            groups.add(CompletableFuture.supplyAsync(() -> UserContext.call(userId,
                    () -> batch.stream().map(id -> sync(userId, id)).toList()), readers));
        }
        return groups.stream().flatMap(group -> group.join().stream()).toList();
    }

    @Override public void close() { readers.close(); }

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
        if (trimmed.length() <= 24) return trimmed;
        return trimmed.substring(0, Character.isHighSurrogate(trimmed.charAt(23)) ? 23 : 24) + "…";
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
