-- 一次性保留升级前未登记依赖的固定版本所能使用的已启用MCP工具。
-- 依赖V13/V14/V17。不是根据Skill正文推断依赖，不改写已发布版本或原包。
CREATE TABLE app_permission_tool_baseline (
    skill_id BIGINT NOT NULL COMMENT '原先已绑定且启用的Skill',
    version_id BIGINT UNSIGNED NOT NULL COMMENT '升级时绑定的固定发布版本，只适用此版本',
    provider_key VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '升级时已启用MCP服务稳定键',
    tool_key VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '升级时已启用且存在的工具稳定键',
    gmt_create DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (skill_id, version_id, provider_key, tool_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='权限切换时的存量工具范围，仅保留旧版本';

INSERT INTO app_permission_tool_baseline (skill_id, version_id, provider_key, tool_key)
SELECT DISTINCT s.id, b.version_id, ms.provider_key, mt.tool_key
FROM ai_agent_skill b
JOIN agentscope_skills s ON s.id=b.skill_id AND s.status='0'
JOIN ai_skill_version v ON v.id=b.version_id AND v.skill_id=s.id AND v.state='PUBLISHED'
CROSS JOIN ai_mcp_service ms
JOIN ai_mcp_tool mt ON mt.service_id=ms.id AND mt.enabled=1 AND mt.present=1
WHERE b.agent_id='session-chat' AND ms.enabled=1
  AND NOT EXISTS (SELECT 1 FROM ai_skill_version_dependency d WHERE d.version_id=b.version_id);

INSERT INTO app_permission_change (actor_name,change_type,action,target,reason,after_json)
SELECT '系统迁移','DEPARTMENT','保留存量工具范围','已绑定的存量固定版本',
       '以当前已启用工具目录显式留存原有范围；后续工具和新版本不自动获得此范围',
       JSON_OBJECT('toolMappings',COUNT(*)) FROM app_permission_tool_baseline;
