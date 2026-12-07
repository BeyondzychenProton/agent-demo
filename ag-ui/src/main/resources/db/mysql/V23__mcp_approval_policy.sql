-- 手工执行一次。配置型工具记录复用现有主键、审计人、时间和唯一索引。
-- 存量按原读写策略回填；后续新发现工具始终默认 ASK。
ALTER TABLE ai_mcp_tool ADD COLUMN approval_policy VARCHAR(16) NULL
 COMMENT '调用审批策略：ASK 需要用户审批，AUTO 无需审批，与读写属性独立';
UPDATE ai_mcp_tool SET approval_policy = CASE WHEN write_flag = 0 THEN 'AUTO' ELSE 'ASK' END,
 gmt_modified = CURRENT_TIMESTAMP(3);
ALTER TABLE ai_mcp_tool MODIFY COLUMN approval_policy VARCHAR(16) NOT NULL DEFAULT 'ASK'
 COMMENT '调用审批策略：ASK 需要用户审批，AUTO 无需审批，与读写属性独立';
ALTER TABLE ai_mcp_tool MODIFY COLUMN control_version BIGINT UNSIGNED NOT NULL DEFAULT 0
 COMMENT '人工修改工具开放或审批策略时的乐观锁版本，发现刷新不更新';
