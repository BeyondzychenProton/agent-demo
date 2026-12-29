package com.beyondzy.demo.mapper.knowledge;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.beyondzy.demo.domain.knowledge.KnowledgeBaseBean;
import com.beyondzy.demo.domain.knowledge.KnowledgeSnapshot;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface KnowledgeBaseMapper extends BaseMapper<KnowledgeBaseBean> {
    default List<KnowledgeBaseBean> bySource(String sourceKey, String tenantId, Collection<String> datasetIds) {
        if (datasetIds.isEmpty()) return List.of();
        return selectList(Wrappers.<KnowledgeBaseBean>lambdaQuery()
                .eq(KnowledgeBaseBean::getSourceKey, sourceKey)
                .eq(KnowledgeBaseBean::getTenantId, tenantId)
                .in(KnowledgeBaseBean::getDatasetId, datasetIds));
    }

    default List<KnowledgeBaseBean> adoptedByIds(Collection<Long> ids) {
        if (ids.isEmpty()) return List.of();
        return selectList(Wrappers.<KnowledgeBaseBean>lambdaQuery()
                .eq(KnowledgeBaseBean::getAdopted, true).in(KnowledgeBaseBean::getId, ids));
    }

    /** 仅写来源字段。并发刷新、取消后重选、管理员编辑期间到达的旧响应均不能覆盖新状态。 */
    @Update("""
            <script>
            UPDATE ai_knowledge_base b JOIN (
              <foreach collection="rows" item="r" separator=" UNION ALL ">
                SELECT #{r.id} AS id, #{r.snapshotVersion} AS ver, #{r.revision} AS rev,
                       #{r.status} AS status, #{r.name} AS name, #{r.description} AS description,
                       #{r.documentCount} AS docs, #{r.sourceUpdatedAt} AS updated
              </foreach>
            ) incoming ON incoming.id=b.id AND incoming.ver=b.snapshot_version AND incoming.rev=b.revision
            SET b.name=IF(incoming.status='AVAILABLE',incoming.name,b.name),
                b.description=IF(incoming.status='AVAILABLE',incoming.description,b.description),
                b.document_count=IF(incoming.status='AVAILABLE',incoming.docs,b.document_count),
                b.source_updated_at=IF(incoming.status='AVAILABLE',incoming.updated,b.source_updated_at),
                b.refreshed_at=IF(incoming.status='AVAILABLE',#{now},b.refreshed_at),
                b.is_refresh_failed=(incoming.status='FAILED'),
                b.source_status=IF(incoming.status='FAILED',b.source_status,incoming.status),
                b.snapshot_version=b.snapshot_version+1, b.gmt_modified=#{now}
            WHERE b.is_adopted=1
            </script>
            """)
    int refreshSnapshots(@Param("rows") List<KnowledgeSnapshot> rows, @Param("now") LocalDateTime now);
}
