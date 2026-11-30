package com.beyondzy.demo.mapper.skill;

import com.beyondzy.demo.domain.skill.SkillToolRow;

import org.apache.ibatis.annotations.*;

import java.util.List;

/** 使用管理端已经持久化的 MCP 目录，不触发远端发现或工具调用。 */
@Mapper
public interface SkillToolMapper {
    @Select(
            "SELECT s.provider_key, s.display_name AS provider_name, t.tool_key, t.description,"
                + " t.write_flag, CASE WHEN s.enabled=1 AND t.enabled=1 AND t.present=1 THEN TRUE"
                + " ELSE FALSE END AS available FROM ai_mcp_service s JOIN ai_mcp_tool t ON"
                + " t.service_id=s.id ORDER BY s.provider_key,t.tool_key")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    List<SkillToolRow> directory();
}
