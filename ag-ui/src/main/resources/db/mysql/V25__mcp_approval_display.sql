-- MCP 工具配置复用原实体、审计人与版本；不新增业务表或索引。
ALTER TABLE ai_mcp_tool ADD COLUMN approval_display_json JSON NULL COMMENT '本地审批展示配置，远端目录同步不覆盖';
