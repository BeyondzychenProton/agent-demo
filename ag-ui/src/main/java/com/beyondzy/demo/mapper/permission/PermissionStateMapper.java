package com.beyondzy.demo.mapper.permission;

import com.beyondzy.demo.domain.skill.SkillBean;

import org.apache.ibatis.annotations.*;

import java.util.List;

/** 配置版本锁和当前绑定版本的工具依赖查询。 */
@Mapper
public interface PermissionStateMapper {
    @Select("SELECT revision FROM app_permission_state WHERE id=1")
    long revision();

    @Select("SELECT revision FROM app_permission_state WHERE id=1 FOR UPDATE")
    long lock();

    @Update("UPDATE app_permission_state SET revision=revision+1 WHERE id=1")
    int advance();

    @Select(
            """
SELECT s.id, s.name, s.status, COALESCE(v.visible_scope,s.visible_scope) AS visible_scope,
  CASE WHEN b.version_id IS NULL THEN s.owner_dept_id ELSE v.owner_dept_id END AS owner_dept_id,
  CASE WHEN b.version_id IS NULL THEN s.create_by ELSE v.created_by END AS create_by
FROM ai_agent_skill b JOIN agentscope_skills s ON s.id=b.skill_id
LEFT JOIN ai_skill_version v ON v.id=b.version_id AND v.skill_id=s.id AND v.skill_name=s.name
WHERE b.agent_id=#{agentId} AND (b.version_id IS NULL OR v.state='PUBLISHED')
""")
    List<SkillBean> placements(@Param("agentId") String agentId);

    @Select(
            """
SELECT DISTINCT s.id, s.name, s.status, b.version_id, v.visible_scope, v.owner_dept_id, v.created_by AS create_by
FROM ai_agent_skill b JOIN agentscope_skills s ON s.id=b.skill_id
JOIN ai_skill_version v ON v.id=b.version_id AND v.skill_id=s.id AND v.state='PUBLISHED'
JOIN ai_skill_version_dependency d ON d.version_id=v.id
WHERE b.agent_id=#{agentId} AND d.mapping_state='CONFIRMED'
  AND d.target_kind='MCP_TOOL' AND d.target_provider_key=#{provider} AND d.target_tool_key=#{tool}
UNION
SELECT DISTINCT s.id, s.name, s.status, b.version_id, v.visible_scope, v.owner_dept_id, v.created_by AS create_by
FROM app_permission_tool_baseline baseline
JOIN ai_agent_skill b ON b.skill_id=baseline.skill_id AND b.version_id=baseline.version_id
JOIN agentscope_skills s ON s.id=b.skill_id
JOIN ai_skill_version v ON v.id=b.version_id AND v.skill_id=s.id AND v.state='PUBLISHED'
WHERE b.agent_id=#{agentId} AND baseline.provider_key=#{provider} AND baseline.tool_key=#{tool}
""")
    List<SkillBean> forTool(
            @Param("provider") String provider,
            @Param("tool") String tool,
            @Param("agentId") String agentId);
}
