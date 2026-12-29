package com.beyondzy.demo.mapper.knowledge;

import com.beyondzy.demo.domain.knowledge.KnowledgeBaseBean;
import com.beyondzy.demo.domain.knowledge.KnowledgeRuleBean;
import com.beyondzy.demo.domain.knowledge.KnowledgeSkillBean;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.*;

/** 纳管事务的批量写入与锁定。空集合由调用方短路，避免无条件更新。 */
@Mapper
public interface KnowledgeAdminMapper {
    @Select("""
            <script>
            SELECT id FROM app_user WHERE id=#{actor} AND is_deleted=0 AND local_disabled='0'
              AND is_admin=1 AND (must_change_password=0 OR (must_change_password IS NULL AND mantianxing_user_id IS NULL))
            <if test="lock">FOR SHARE</if>
            </script>
            """)
    Long administrator(@Param("actor") long actor, @Param("lock") boolean lock);

    /** 唯一键竞争时只锁住已有行，不覆盖开关、版本、授权或来源字段。 */
    @Insert("""
            <script>
            INSERT INTO ai_knowledge_base
              (kb_key,source_key,tenant_id,dataset_id,name,description,document_count,source_updated_at,
               refreshed_at,source_status,created_by,updated_by)
            VALUES
            <foreach collection="rows" item="r" separator=",">
              (#{r.kbKey},#{r.sourceKey},#{r.tenantId},#{r.datasetId},#{r.name},#{r.description},
               #{r.documentCount},#{r.sourceUpdatedAt},#{r.refreshedAt},'AVAILABLE',#{r.createdBy},#{r.updatedBy})
            </foreach>
            ON DUPLICATE KEY UPDATE id=id
            </script>
            """)
    void reserve(@Param("rows") List<KnowledgeBaseBean> rows);

    @Update("""
            UPDATE ai_knowledge_base SET is_adopted=1,is_enabled=1,source_status='AVAILABLE',
                is_refresh_failed=0,name=#{r.name},description=#{r.description},document_count=#{r.documentCount},
                source_updated_at=#{r.sourceUpdatedAt},refreshed_at=#{r.refreshedAt},updated_by=#{r.updatedBy},
                revision=revision+1,snapshot_version=snapshot_version+1
            WHERE id=#{id} AND is_adopted=0
            """)
    int readopt(@Param("id") long id, @Param("r") KnowledgeBaseBean row);

    @Update("""
            UPDATE ai_knowledge_base SET is_adopted=#{adopted},is_enabled=#{enabled},
                updated_by=#{actor},revision=revision+1
            WHERE id=#{id} AND is_adopted=1 AND revision=#{revision}
            """)
    int advance(@Param("id") long id, @Param("revision") long revision, @Param("actor") long actor,
                @Param("adopted") boolean adopted, @Param("enabled") boolean enabled);

    @Select("""
            <script>
            SELECT id FROM agentscope_skills FORCE INDEX (PRIMARY) WHERE id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            ORDER BY id FOR UPDATE
            </script>
            """)
    List<Long> lockSkills(@Param("ids") Collection<Long> ids);

    /** 即使原 Skill 行已经缺失，仍按索引顺序锁定存量绑定后再判断最后解绑。 */
    @Select("""
            <script>
            SELECT id,knowledge_base_id,skill_id FROM ai_knowledge_skill FORCE INDEX (idx_skill_kb)
            WHERE skill_id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            ORDER BY skill_id,knowledge_base_id FOR UPDATE
            </script>
            """)
    List<KnowledgeSkillBean> lockBindings(@Param("ids") Collection<Long> ids);

    @Insert("""
            <script>
            INSERT INTO ai_knowledge_rule(knowledge_base_id,effect,subject_type,subject_id,is_include_children)
            VALUES <foreach collection="rows" item="r" separator=",">
              (#{id},#{r.effect},#{r.subjectType},#{r.subjectId},#{r.includeChildren})
            </foreach>
            </script>
            """)
    void insertRules(@Param("id") long id, @Param("rows") List<KnowledgeRuleBean> rows);

    @Insert("""
            <script>
            INSERT INTO ai_knowledge_skill(knowledge_base_id,skill_id) VALUES
            <foreach collection="ids" item="skill" separator=",">(#{id},#{skill})</foreach>
            </script>
            """)
    void insertSkills(@Param("id") long id, @Param("ids") Collection<Long> ids);

    @Select("""
            <script>
            SELECT u.id FROM app_user u JOIN app_directory_user d ON d.source_id=u.mantianxing_user_id
            JOIN app_directory_department p ON p.source_id=d.department_id
            WHERE u.is_deleted=0 AND u.local_disabled='0' AND d.is_deleted=0 AND d.status='0'
              AND p.is_deleted=0 AND p.status='0' AND u.id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<Long> activeUsers(@Param("ids") Collection<Long> ids);

    @Select("""
            <script>
            SELECT s.id FROM agentscope_skills s WHERE s.status='0'
              AND NOT EXISTS (SELECT 1 FROM ai_skill_lifecycle l WHERE l.skill_name=s.name AND l.archived_flag='1')
              AND s.id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<Long> activeSkills(@Param("ids") Collection<Long> ids);
}
