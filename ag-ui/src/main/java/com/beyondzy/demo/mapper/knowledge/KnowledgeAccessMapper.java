package com.beyondzy.demo.mapper.knowledge;

import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 只读取授权需要的身份、有效组织和库标识，不加载账号隐私字段或知识库内容。 */
@Mapper
public interface KnowledgeAccessMapper {
    record Employee(long userId, int role, long departmentId) {}
    record Department(long sourceId, Long parentId, String name) {}
    record Candidate(long id, String sourceKey, String tenantId, String datasetId) {}

    /** 满天星使用来源账号状态判断有效性。employment_status 是可空展示字段。 */
    @Select("""
            <script>
            SELECT u.id AS user_id, u.is_admin AS role, d.department_id
            FROM app_user u JOIN app_directory_user d ON d.source_id=u.mantianxing_user_id
            WHERE u.is_deleted=0 AND u.local_disabled='0' AND u.must_change_password=0
              AND u.is_admin IN (0,1) AND d.is_deleted=0 AND d.status='0' AND d.department_id IS NOT NULL
            <if test="userId != null">AND u.id=#{userId}</if>
            </script>
            """)
    List<Employee> employees(@Param("userId") Long userId);

    @Select("""
            SELECT source_id, parent_id, name FROM app_directory_department
            WHERE is_deleted=0 AND status='0'
            """)
    List<Department> departments();

    @Select("""
            <script>
            SELECT id, source_key, tenant_id, dataset_id FROM ai_knowledge_base
            WHERE is_adopted=1 AND is_enabled=1 AND source_status='AVAILABLE' AND is_refresh_failed=0
              AND source_key=#{source}
            <if test="baseId != null">AND id=#{baseId}</if>
            ORDER BY id
            </script>
            """)
    List<Candidate> candidates(@Param("source") String source, @Param("baseId") Long baseId);
}
