package com.beyondzy.demo.readmodel;

import com.beyondzy.demo.domain.readmodel.ReadModelHeadBean;
import com.beyondzy.demo.service.readmodel.ReadModelPersistenceService;
import com.beyondzy.demo.support.DbTimes;
import io.agentscope.core.util.JsonUtils;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;

/** 展示读模型编排：截断、指纹、游标与 HITL 判定；SQL 与事务委托 PersistenceService。 */
public final class ReadModelStore implements AutoCloseable {
    public static final long SNAPSHOT_TTL = 30 * 60_000L;
    public static final long CHANGE_TTL = 24 * 60 * 60_000L;
    public record State(String generation, long revision, long execSeq, long inboxSeq,
                        long updatedAt, String leaseTag, String checkpoint, String control) {}
    /** 同一批事件的双日志水位与检查点，换代时从空索引开始计算版本。 */
    public record Progress(long execSeq, long inboxSeq, String leaseTag, String checkpoint,
                           String control, boolean replace) {}
    public record Detail(int bytes, String encoding) {}
    public record ViewItem(String itemId, long orderKey, long contentVersion,
                           Map<String, Object> item, Map<String, Detail> details) {}
    public record Change(String cursor, long revision, ViewItem item) {}
    public record Page(List<ViewItem> items, String snapshotToken, String nextCursor,
                       boolean hasMore, String eventCursor, Map<String, Long> sourceWatermark,
                       long projectionUpdatedAt) {
        /** 应用水位独立于执行投影，不能据此推进历史游标或重写检查点。 */
        public Page withInteractionRevision(long revision) {
            var watermarks = new java.util.LinkedHashMap<>(sourceWatermark);
            watermarks.put("interactionRevision",revision);
            return new Page(items,snapshotToken,nextCursor,hasMore,eventCursor,Map.copyOf(watermarks),projectionUpdatedAt);
        }
    }
    public record Content(List<String> blocks, String nextCursor, String encoding) {}
    private record Cursor(String thread, String generation, long revision, long before, long expires) {}
    private record PreviewResult(ViewItem item, List<CommitBatch.BlockWrite> blocks) {}

    private final ReadModelPersistenceService persistence;

    public ReadModelStore(ReadModelPersistenceService persistence) {
        this.persistence = Objects.requireNonNull(persistence, "读模型持久化服务不能为空");
    }

    @Deprecated(forRemoval = true)
    public ReadModelStore(DataSource dataSource) {
        throw new UnsupportedOperationException("请注入 ReadModelPersistenceService，不再直接使用 DataSource");
    }

    @Deprecated(forRemoval = true)
    public ReadModelStore(Path workspace) {
        throw new UnsupportedOperationException("旧文件型读模型存储已移除，请注入 ReadModelPersistenceService");
    }

    public synchronized State state(String thread) {
        ReadModelHeadBean row = persistence.state(thread);
        return row == null ? null : new State(row.getGeneration(), row.getRevision(), row.getExecSeq(),
                row.getInboxSeq(), DbTimes.toEpochMilli(row.getGmtModified()), row.getLeaseTag(),
                row.getCheckpoint(), row.getControl());
    }

    /** 仅清理单个会话的过期派生格式，权威 SessionLog 与 Inbox 完全不受影响。 */
    public synchronized void invalidate(String thread) {
        persistence.invalidate(thread);
    }

    public synchronized ChatItems.Item raw(String thread, String id) {
        String payload = persistence.raw(thread, id);
        return payload == null ? null : decode(payload, ChatItems.Item.class);
    }

    public synchronized List<ChatItems.Item> raws(String thread, List<String> ids) {
        return persistence.raws(thread, ids).stream().map(payload -> decode(payload, ChatItems.Item.class)).toList();
    }

    public synchronized Long order(String thread, String id) {
        return persistence.order(thread, id);
    }

    public synchronized long maxOrder(String thread) {
        return persistence.maxOrder(thread);
    }

    public synchronized List<ViewItem> pending(String thread) { return pending(thread, 0, 20); }

    /** 未解决审批独立于历史窗口，较早的请求不会因为只加载尾页而消失。 */
    public synchronized List<ViewItem> pending(String thread, long after, int limit) {
        return persistence.pending(thread, after, limit).stream()
                .map(payload -> safe(decode(payload, ViewItem.class))).toList();
    }

    public synchronized ViewItem current(String thread,String id) {
        String payload=persistence.findCurrentPayload(thread,id);
        return payload==null?null:safe(decode(payload,ViewItem.class));
    }

    public synchronized int pendingCount(String thread) {
        return persistence.pendingCount(thread);
    }

    /** 原始聚合项、页面版本、变更记录和双水位同时提交，不发布半批状态。 */
    public synchronized State commit(String thread, State previous, Progress progress,
                                     List<ChatItems.Item> rawItems, Map<String, Object> views,
                                     Map<String, Long> orders) {
        if (progress.replace()) previous = null;
        long revision = previous == null ? 0 : previous.revision();
        String generation = previous == null ? UUID.randomUUID().toString() : previous.generation();
        long now = System.currentTimeMillis();
        try {
            List<CommitBatch.RawWrite> raws = new ArrayList<>();
            for (var item : rawItems) {
                raws.add(new CommitBatch.RawWrite(item.id(), json(item)));
            }
            List<CommitBatch.ItemWrite> items = new ArrayList<>();
            for (var entry : views.entrySet()) {
                String id = entry.getKey();
                long orderKey = orders.get(id);
                var dryRun = preview(id, orderKey, revision + 1, entry.getValue(), false);
                String fingerprint = json(new ViewItem(id, dryRun.item().orderKey(), 0, dryRun.item().item(), dryRun.item().details()));
                String old = previous == null ? null : currentFingerprint(thread, id);
                if (fingerprint.equals(old)) {
                    // 内容引用大小相同时仍可能改变；完整聚合项由调用方保证只把真正变动项送入。
                    // 对存在分块的项不能仅用预览判断，必须产生新版本。
                    if (dryRun.item().details().isEmpty()) continue;
                }
                revision++;
                var written = preview(id, orderKey, revision, entry.getValue(), true);
                Long pendingOrderKey = null;
                if (written.item().item().get("hitl") instanceof Map<?, ?> h
                        && Set.of("pending", "processing", "reconciling").contains(h.get("interactionStatus"))) {
                    pendingOrderKey = written.item().orderKey();
                }
                items.add(new CommitBatch.ItemWrite(
                        id, revision, written.item().orderKey(), json(written.item()),
                        pendingOrderKey, written.blocks()));
            }
            var head = new CommitBatch.HeadWrite(thread, generation, revision, progress.execSeq(), progress.inboxSeq(),
                    now, progress.leaseTag(), progress.checkpoint(), progress.control());
            persistence.commit(new CommitBatch(List.copyOf(raws), List.copyOf(items), head, progress.replace()));
            return new State(generation, revision, head.execSeq(), head.inboxSeq(), now,
                    head.leaseTag(), head.checkpoint(), head.control());
        } catch (RuntimeException error) {
            throw new IllegalStateException("提交展示投影失败", error);
        }
    }

    private String currentFingerprint(String thread, String id) {
        String payload = persistence.findCurrentPayload(thread, id);
        if (payload == null) return null;
        var old = decode(payload, ViewItem.class);
        return json(new ViewItem(old.itemId(), old.orderKey(), 0, old.item(), old.details()));
    }

    /** 截断发生在写入指令组装时；读页不会先加载整条大消息再截取。 */
    @SuppressWarnings("unchecked")
    private PreviewResult preview(String id, long order, long version, Object value, boolean write) {
        Map<String, Object> fields = new LinkedHashMap<>((Map<String, Object>) new HtmlArtifactExposure().copy(value));
        for (String label : List.of("displayTitle", "name")) {
            if (fields.get(label) instanceof String text && text.codePointCount(0, text.length()) > 256)
                fields.put(label, prefix(text, 256) + "…");
        }
        Map<String, Detail> details = new LinkedHashMap<>();
        List<CommitBatch.BlockWrite> blocks = new ArrayList<>();
        for (String field : List.of("text", "arguments", "result", "error", "progress", "hitl")) {
            Object content = fields.get(field);
            if (content == null) continue;
            String encoding = content instanceof String ? "text" : "json";
            String text = content instanceof String str ? str : json(content);
            int bytes = text.getBytes(StandardCharsets.UTF_8).length;
            if (bytes <= 4096) continue;
            details.put(field, new Detail(bytes, encoding));
            // 审批权限和请求编号保留，仅移走可能很大的参数字段。
            if (field.equals("hitl") && content instanceof Map<?, ?> map) {
                var small = new LinkedHashMap<String, Object>((Map<String, Object>) map);
                small.put("payload", "参数较长，请展开查看"); fields.put(field, small);
            } else fields.put(field, prefix(text, 1024) + "…");
            if (!write) continue;
            List<String> parts = blocks(text);
            for (int index = 0; index < parts.size(); index++) {
                String block = parts.get(index);
                blocks.add(new CommitBatch.BlockWrite(field, index, hash(block), block, encoding));
            }
        }
        return new PreviewResult(new ViewItem(id, order, version, fields, details), List.copyOf(blocks));
    }

    public Page page(String thread, int requested, String before) {
        return page(thread, requested, before, null, null);
    }

    /** 普通历史翻页沿用固定快照。已回收的窗口按当前可见边界重读，避免复用过期的旧页位置。 */
    public synchronized Page page(String thread, int requested, String before, Long beforeOrder, Long afterOrder) {
        boolean newer = afterOrder != null;
        if ((beforeOrder != null && newer) || (before != null && (beforeOrder != null || newer))
                || (beforeOrder != null && beforeOrder <= 0) || (newer && afterOrder <= 0))
            throw new IllegalArgumentException("只能指定一个有效的历史边界");
        State state = state(thread);
        if (state == null) throw new IllegalStateException("展示投影尚未建立");
        int limit = Math.max(1, Math.min(requested, 50));
        Cursor cursor = before == null || before.isBlank() ? new Cursor(thread, state.generation(), state.revision(),
                beforeOrder == null ? Long.MAX_VALUE : beforeOrder, System.currentTimeMillis() + SNAPSHOT_TTL) : parse(before, thread, state);
        if (cursor.before() <= 0) throw new IllegalArgumentException("事件游标不能作为历史页游标");
        List<String> payloads = newer ? persistence.findNewer(thread, afterOrder, limit + 1)
                : persistence.findPagePayloads(thread, cursor.revision(), cursor.before(), limit + 1,
                        cursor.revision() == state.revision());
        List<ViewItem> items = displayWindow(thread, payloads, limit);
        boolean more = items.size() < payloads.size();
        // 正向续读使用最后一项的 orderKey，不将它当作向前翻页的快照游标。
        String next = more && !newer ? token(new Cursor(thread, cursor.generation(), cursor.revision(),
                items.getLast().orderKey(), cursor.expires())) : null;
        if (!newer) Collections.reverse(items);
        return new Page(List.copyOf(items), token(cursor), next, more,
                eventCursor(thread, state.generation(), cursor.revision()),
                Map.of("execSeq", state.execSeq(), "inboxSeq", state.inboxSeq()), state.updatedAt());
    }

    public synchronized List<Change> changes(String thread, String after) {
        State state = state(thread);
        if (state == null) return List.of();
        Cursor cursor = parse(after, thread, state);
        if (cursor.before() != 0) throw new IllegalArgumentException("历史页游标不能作为事件游标");
        long minimum = persistence.findMinChangeRevision(thread);
        if (cursor.revision() < state.revision() && (minimum == 0 || cursor.revision() < minimum - 1))
            throw new Gone("补读记录已过期，请重新加载");
        var rows = persistence.findChangesAfter(thread, cursor.revision(), 50);
        List<Change> result = new ArrayList<>();
        for (var item : displayWindow(thread, rows.stream().map(ReadModelChangeRowBean::getPayload).toList(), 50)) {
            long revision = rows.get(result.size()).getRevision();
            result.add(new Change(eventCursor(thread, state.generation(), revision), revision, item));
        }
        return result;
    }

    // 给状态、游标和待答摘要保留空间。4 KiB 仅决定分块存储，展示按整页实际大小取连续前缀。
    private static final int WINDOW_BYTES = 192 * 1024 - 2048;

    private List<ViewItem> displayWindow(String thread, List<String> payloads, int limit) {
        var candidates = new ArrayList<ViewItem>();
        var messages = new ArrayList<ViewItem>();
        int requestedBytes = 0;
        for (String payload : payloads) {
            if (candidates.size() == limit) break;
            var item = safe(decode(payload, ViewItem.class));
            var text = item.details().get("text");
            if (text != null && text.bytes() <= WINDOW_BYTES && "message".equals(item.item().get("kind"))
                    && ("assistant".equals(item.item().get("role")) || "user".equals(item.item().get("role")))) {
                if (requestedBytes + text.bytes() > WINDOW_BYTES) break;
                requestedBytes += text.bytes();
                messages.add(item);
            }
            candidates.add(item);
        }
        // revision 在会话内唯一。一次补齐同批消息，也适用于升级前已落库的分块。
        var bodies = new LinkedHashMap<Long, StringBuilder>();
        if (!messages.isEmpty()) {
            for (var block : persistence.findMessageBlocks(thread, messages))
                bodies.computeIfAbsent(block.getRevision(), ignored -> new StringBuilder()).append(block.getBody());
        }
        var result = new ArrayList<ViewItem>();
        int remaining = WINDOW_BYTES;
        for (var item : candidates) {
            var body = bodies.get(item.contentVersion());
            var displayed = body == null ? item : completeMessage(item, body.toString());
            int size = json(displayed).getBytes(StandardCharsets.UTF_8).length;
            // 单条序列化后超出整页时仍可通过内容块读取，确保游标总能前进。
            if (size > WINDOW_BYTES) {
                displayed = item;
                size = json(item).getBytes(StandardCharsets.UTF_8).length;
            }
            if (size > remaining && !result.isEmpty()) break;
            result.add(displayed);
            remaining -= size;
        }
        return result;
    }

    private static ViewItem completeMessage(ViewItem item, String body) {
        if (body.getBytes(StandardCharsets.UTF_8).length != item.details().get("text").bytes()) return item;
        // 长交互回答沿用显式加载，不能因普通聊天优化悄悄激活表单、结果读取或 HTML 产物。
        if ("assistant".equals(item.item().get("role"))
                && (body.contains("::html-artifact{") || body.contains("```openui-lang") || body.contains("~~~openui-lang")))
            return item;
        var fields = new LinkedHashMap<>(item.item());
        fields.put("text", body);
        var details = new LinkedHashMap<>(item.details());
        details.remove("text");
        return new ViewItem(item.itemId(), item.orderKey(), item.contentVersion(), fields, details);
    }

    private static ViewItem safe(ViewItem item) {
        String name = Objects.toString(item.item().get("name"), "");
        if (!HtmlArtifactExposure.internal(name) && !("tool-card".equals(item.item().get("kind")) && HtmlArtifactExposure.unknown(name))) return item;
        @SuppressWarnings("unchecked") var fields = (Map<String, Object>) new HtmlArtifactExposure().copy(item.item());
        return new ViewItem(item.itemId(), item.orderKey(), item.contentVersion(), fields, Map.of());
    }

    public synchronized Content content(String thread, String id, long version, String field, int after) {
        var source = raw(thread, id);
        if (source != null && source.call() != null && (HtmlArtifactExposure.internal(source.call().getName()) || HtmlArtifactExposure.unknown(source.call().getName())))
            throw new Gone("可视化工具仅提供展示摘要");
        if (source == null && id.startsWith("tool:")) throw new Gone("工具身份暂不可核对");
        if (version < 1 || after < 0) throw new IllegalArgumentException("非法内容位置");
        var blocks = new ArrayList<String>(); String encoding = "text"; boolean more = false; int bytes = 256;
        for (ReadModelContentBlockBean row : persistence.findContentBlocks(thread, id, version, field, after, 17)) {
            String body = row.getBody();
            int size = json(body).getBytes(StandardCharsets.UTF_8).length;
            if (blocks.size() == 16 || bytes + size > 120 * 1024) { more = true; break; }
            blocks.add(body); bytes += size; encoding = row.getEncoding();
        }
        if (blocks.isEmpty()) throw new Gone("内容版本不存在或已过期");
        return new Content(List.copyOf(blocks), more ? Integer.toString(after + blocks.size()) : null, encoding);
    }

    /** 清理仅影响过期派生版本；当前版本以及补读窗口内的版本一直保留。 */
    public synchronized void cleanup() {
        long now = System.currentTimeMillis();
        persistence.cleanup(now - CHANGE_TTL, now - SNAPSHOT_TTL);
    }

    public static String eventCursor(String thread, String generation, long revision) {
        return token(new Cursor(thread, generation, revision, 0, Long.MAX_VALUE));
    }

    private static Cursor parse(String token, String thread, State state) {
        try {
            Cursor cursor = decode(new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8), Cursor.class);
            if (!thread.equals(cursor.thread()) || cursor.revision() < 0 || cursor.revision() > state.revision())
                throw new IllegalArgumentException("游标不属于当前会话或超出水位");
            if (!state.generation().equals(cursor.generation()) || cursor.expires() < System.currentTimeMillis())
                throw new Gone("历史版本已过期，请重新加载");
            return cursor;
        } catch (Gone error) { throw error; }
        catch (RuntimeException error) { throw new IllegalArgumentException("非法展示游标", error); }
    }

    public static class Gone extends RuntimeException { public Gone(String message) { super(message); } }
    private static String token(Cursor value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json(value).getBytes(StandardCharsets.UTF_8));
    }
    public static String json(Object value) { return JsonUtils.getJsonCodec().toJson(value); }
    public static <T> T decode(String text, Class<T> type) { return JsonUtils.getJsonCodec().fromJson(text, type); }
    private static String hash(String text) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception error) { throw new IllegalStateException(error); }
    }
    public static List<String> blocks(String text) {
        var result = new ArrayList<String>(); var current = new StringBuilder(); int bytes = 0;
        for (int index = 0; index < text.length();) {
            int cp = text.codePointAt(index), size = cp <= 0x7f ? 1 : cp <= 0x7ff ? 2 : cp <= 0xffff ? 3 : 4;
            if (bytes + size > 8192) { result.add(current.toString()); current.setLength(0); bytes = 0; }
            current.appendCodePoint(cp); bytes += size; index += Character.charCount(cp);
        }
        if (!current.isEmpty()) result.add(current.toString());
        return result;
    }
    private static String prefix(String text, int codePoints) {
        return text.substring(0, text.offsetByCodePoints(0, Math.min(codePoints, text.codePointCount(0, text.length()))));
    }

    @Override
    public synchronized void close() {
        // 无本地 JDBC 连接可关闭；持久化由 Spring 管理的 PersistenceService 负责。
    }
}
