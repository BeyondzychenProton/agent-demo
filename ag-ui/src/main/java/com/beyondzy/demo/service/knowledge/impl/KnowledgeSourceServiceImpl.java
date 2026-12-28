package com.beyondzy.demo.service.knowledge.impl;

import com.beyondzy.demo.domain.knowledge.KnowledgeBaseBean;
import com.beyondzy.demo.domain.knowledge.KnowledgeSnapshot;
import com.beyondzy.demo.domain.knowledge.KnowledgeSnapshot.Status;
import com.beyondzy.demo.mapper.knowledge.KnowledgeBaseMapper;
import com.beyondzy.demo.mcp.ragflow.RagflowDatasetCatalog;
import com.beyondzy.demo.mcp.ragflow.RagflowDatasetCatalog.CatalogException;
import com.beyondzy.demo.mcp.ragflow.RagflowDatasetCatalog.Dataset;
import com.beyondzy.demo.service.knowledge.KnowledgeSourceService;
import com.beyondzy.demo.support.DbTimes;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(propagation = Propagation.NEVER)
public class KnowledgeSourceServiceImpl implements KnowledgeSourceService {
    private final RagflowDatasetCatalog catalog;
    private final KnowledgeBaseMapper bases;

    public KnowledgeSourceServiceImpl(RagflowDatasetCatalog catalog, KnowledgeBaseMapper bases) {
        this.catalog = catalog;
        this.bases = bases;
    }

    @Override
    public List<Dataset> page(String keyword, int page, int size) {
        return catalog.page(keyword, page, size);
    }

    @Override
    public List<Dataset> verifySelection(Collection<String> datasetIds) {
        var ids = new LinkedHashSet<>(datasetIds);
        if (ids.isEmpty() || ids.contains(null)) throw new IllegalArgumentException("请选择知识库");
        Map<String, Dataset> found = catalog.lookup(ids);
        if (found.size() != ids.size()) throw new IllegalArgumentException("部分知识库已不可用，请刷新目录");
        return ids.stream().map(found::get).toList();
    }

    @Override
    public List<KnowledgeBaseBean> refresh(Collection<Long> ids) {
        if (ids.isEmpty()) return List.of();
        if (ids.size() > 100) throw new IllegalArgumentException("每次最多刷新 100 个知识库");
        var current = bases.adoptedByIds(ids);
        if (current.isEmpty()) return current;
        List<KnowledgeSnapshot> changes;
        try {
            String source = catalog.sourceKey();
            var targets = new LinkedHashSet<String>();
            for (var base : current) {
                if (source.equals(base.getSourceKey())) targets.add(base.getDatasetId());
            }
            var data = catalog.lookup(targets);
            changes = current.stream().map(base -> {
                Dataset row = data.get(base.getDatasetId());
                if (!source.equals(base.getSourceKey()) || row == null || !row.tenantId().equals(base.getTenantId()))
                    return snapshot(base, Status.UNAVAILABLE, null);
                return snapshot(base, Status.AVAILABLE, row);
            }).toList();
        } catch (CatalogException failure) {
            // 未配置、超时、鉴权失败均保留上次快照，不可将之前已失效的库重新标为可用。
            changes = current.stream().map(base -> snapshot(base, Status.FAILED, null)).toList();
        }
        bases.refreshSnapshots(changes, DbTimes.now());
        // 可能被并发写入抢先更新，返回数据库最终状态，不能拿远端响应覆盖本地授权。
        return bases.adoptedByIds(ids);
    }

    private static KnowledgeSnapshot snapshot(KnowledgeBaseBean base, Status status, Dataset row) {
        return new KnowledgeSnapshot(base.getId(), base.getSnapshotVersion(), base.getRevision(), status,
                row == null ? null : row.name(), row == null ? null : row.description(),
                row == null ? null : row.documentCount(), row == null ? null : row.sourceUpdatedAt());
    }
}
