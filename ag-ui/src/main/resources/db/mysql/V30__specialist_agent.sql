-- MySQL 8.0.16+，V29 后手动执行。未预置岗位、员工授权或工具授权。
CREATE TABLE IF NOT EXISTS ai_specialist_release (
    agent_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    revision BIGINT NOT NULL,
    definition JSON NOT NULL COMMENT '不可变岗位说明、资源边界及授权',
    published_by BIGINT NOT NULL,
    published_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (agent_id, revision),
    CHECK (revision > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='专业岗位发布历史，最大修订号生效';

CREATE TABLE IF NOT EXISTS ai_specialist_session (
    work_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id BIGINT NOT NULL,
    root_id VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    agent_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (work_id),
    UNIQUE KEY uk_specialist_owner (user_id,root_id,agent_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='内部工作会话，不登记到员工聊天目录';
