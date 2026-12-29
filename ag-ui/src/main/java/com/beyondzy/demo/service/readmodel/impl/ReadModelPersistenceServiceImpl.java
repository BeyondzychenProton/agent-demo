package com.beyondzy.demo.service.readmodel.impl;

import com.beyondzy.demo.readmodel.ReadModelChangeRowBean;
import com.beyondzy.demo.readmodel.ReadModelContentBlockBean;
import com.beyondzy.demo.readmodel.ReadModelStore.ViewItem;
import com.beyondzy.demo.domain.readmodel.ReadModelHeadBean;
import com.beyondzy.demo.domain.readmodel.ReadModelItemPayloadBean;
import com.beyondzy.demo.domain.readmodel.ReadModelStaleItemBean;
import com.beyondzy.demo.mapper.readmodel.ReadModelMapper;
import com.beyondzy.demo.readmodel.CommitBatch;
import com.beyondzy.demo.service.readmodel.ReadModelPersistenceService;
import com.beyondzy.demo.support.DbTimes;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** ReadModelPersistenceService 实现：委托 ReadModelMapper，并保证 commit/invalidate/cleanup 同事务。 */
@Service
public class ReadModelPersistenceServiceImpl implements ReadModelPersistenceService {
    private final ReadModelMapper mapper;

    public ReadModelPersistenceServiceImpl(ReadModelMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    @Transactional(readOnly = true)
    public ReadModelHeadBean state(String thread) {
        return mapper.findHead(thread);
    }

    @Override
    @Transactional(readOnly = true)
    public String raw(String thread, String id) {
        return mapper.findRaw(thread, id);
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> raws(String thread, List<String> ids) {
        if (ids.size() > 40) throw new IllegalArgumentException("一次最多读取40条原始条目");
        return ids.isEmpty() ? List.of() : mapper.findRaws(thread, ids);
    }

    @Override
    @Transactional(readOnly = true)
    public Long order(String thread, String id) {
        return mapper.findCurrentOrder(thread, id);
    }

    @Override
    @Transactional(readOnly = true)
    public long maxOrder(String thread) {
        return mapper.findMaxOrder(thread);
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> pending(String thread, long after, int limit) {
        return mapper.findPendingPayloads(thread, after, Math.max(1, Math.min(limit, 50)));
    }

    @Override
    @Transactional(readOnly = true)
    public int pendingCount(String thread) {
        return mapper.countPending(thread);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void invalidate(String thread) {
        mapper.deleteContent(thread);
        mapper.deleteChanges(thread);
        mapper.deletePending(thread);
        mapper.deleteItems(thread);
        mapper.deleteRaw(thread);
        mapper.deleteHead(thread);
    }

    @Override
    @Transactional(readOnly = true)
    public String findCurrentPayload(String thread, String id) {
        ReadModelItemPayloadBean row = mapper.findCurrentPayload(thread, id);
        return row == null ? null : row.getPayload();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void commit(CommitBatch batch) {
        CommitBatch.HeadWrite head = batch.head();
        String thread = head.thread();
        // 新代次已经完整生成。删除旧索引与写入新页面、检查点共用当前事务，失败整体回滚。
        if (batch.replace()) invalidate(thread);
        LocalDateTime now = DbTimes.ofEpochMilli(head.updatedAt());
        for (CommitBatch.RawWrite raw : batch.raws()) {
            mapper.upsertRaw(thread, raw.id(), raw.payload(), now);
        }
        for (CommitBatch.ItemWrite item : batch.items()) {
            mapper.closeItemVersion(thread, item.id(), item.revision(), now);
            mapper.insertItem(thread, item.id(), item.revision(), item.orderKey(), item.payload(), now);
            mapper.insertChange(thread, item.revision(), item.id(), now);
            mapper.deletePendingItem(thread, item.id());
            if (item.pendingOrderKeyOrNull() != null) {
                mapper.insertPending(thread, item.id(), item.pendingOrderKeyOrNull(), now);
            }
            for (CommitBatch.BlockWrite block : item.blocks()) {
                mapper.insertBlockIgnore(block.hash(), block.body(), now);
                mapper.insertContent(thread, item.id(), item.revision(), block.field(),
                        block.blockNo(), block.hash(), block.encoding(), now);
            }
        }
        mapper.upsertHead(thread, head.generation(), head.revision(), head.execSeq(), head.inboxSeq(),
                now, head.leaseTag(), head.checkpoint(), head.control());
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> findPagePayloads(String thread, long revision, long before, int limit, boolean currentRevision) {
        return currentRevision
                ? mapper.findPageCurrent(thread, revision, before, limit)
                : mapper.findPageAtRevision(thread, revision, before, limit);
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> findNewer(String thread, long after, int limit) {
        return mapper.findNewer(thread, after, limit);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ReadModelContentBlockBean> findMessageBlocks(String thread, List<ViewItem> items) {
        return mapper.findMessageBlocks(thread, items);
    }

    @Override
    @Transactional(readOnly = true)
    public long findMinChangeRevision(String thread) {
        Long minimum = mapper.findMinChangeRevision(thread);
        return minimum == null ? 0L : minimum;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ReadModelChangeRowBean> findChangesAfter(String thread, long after, int limit) {
        return mapper.findChangesAfter(thread, after, limit);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ReadModelContentBlockBean> findContentBlocks(
            String thread, String id, long revision, String field, int after, int limit) {
        return mapper.findContentBlocks(thread, id, revision, field, after, limit);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cleanup(long changeTtlCutoff, long snapshotTtlCutoff) {
        LocalDateTime changeCutoff = DbTimes.ofEpochMilli(changeTtlCutoff);
        LocalDateTime snapshotCutoff = DbTimes.ofEpochMilli(snapshotTtlCutoff);
        mapper.deleteChangesBefore(changeCutoff);
        List<ReadModelStaleItemBean> stale = mapper.findStaleItems(changeCutoff, snapshotCutoff);
        if (!stale.isEmpty()) mapper.deleteItemVersions(stale);
        mapper.deleteOrphanContent();
        mapper.deleteOrphanBlocks();
    }
}
