-- 前置 V13。手工执行；配置修订号独立于绑定行，空绑定也保留并发保护。
CREATE TABLE IF NOT EXISTS ai_agent_skill_config (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    agent_id VARCHAR(128) NOT NULL COMMENT '智能体标识',
    revision BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '绑定配置修订号',
    updated_by BIGINT UNSIGNED NULL COMMENT '最近保存人',
    gmt_create DATETIME(3) NOT NULL COMMENT '创建时间',
    gmt_modified DATETIME(3) NOT NULL COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ai_agent_skill_config_agent (agent_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci COMMENT='智能体技能绑定配置';

INSERT INTO ai_agent_skill_config (agent_id, revision, gmt_create, gmt_modified)
SELECT 'session-chat', 0, CURRENT_TIMESTAMP(3), CURRENT_TIMESTAMP(3)
WHERE NOT EXISTS (SELECT 1 FROM ai_agent_skill_config WHERE agent_id = 'session-chat');
