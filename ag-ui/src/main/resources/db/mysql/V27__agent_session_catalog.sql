-- 前置 V3。停写后执行一次，再运行会话目录回填程序。旧对象表保留。
ALTER TABLE agent_session ADD COLUMN title VARCHAR(255) NULL COMMENT '当前显示标题';
ALTER TABLE agent_session ADD COLUMN title_source TINYINT NOT NULL DEFAULT 0 COMMENT '0首问 1自动 2手动 3历史保护';
ALTER TABLE agent_session ADD COLUMN title_version BIGINT NOT NULL DEFAULT 0 COMMENT '标题事件版本';
ALTER TABLE agent_session ADD COLUMN title_generation_attempted TINYINT NOT NULL DEFAULT 0 COMMENT '已领取自动命名';
ALTER TABLE agent_session ADD COLUMN last_message_time DATETIME(3) NULL COMMENT '最后一次接收用户提交的北京时间';
ALTER TABLE agent_session ADD COLUMN is_pinned TINYINT NOT NULL DEFAULT 0 COMMENT '置顶';
ALTER TABLE agent_session ADD COLUMN is_hidden TINYINT NOT NULL DEFAULT 0 COMMENT '从列表隐藏';
CREATE INDEX idx_session_list ON agent_session(user_id, agent_id, is_hidden, is_pinned DESC, last_message_time DESC, session_id DESC);
CREATE INDEX idx_session_owner ON agent_session(agent_id, session_id, user_id);
