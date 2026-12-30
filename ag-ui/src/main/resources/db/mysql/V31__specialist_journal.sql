-- V30 后停写执行。旧会话保留 local，切换配置不会搬迁原有日志。
CREATE TABLE IF NOT EXISTS ai_specialist_journal (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    work_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    object_path VARBINARY(512) NOT NULL COMMENT 'SDK 日志对象路径，字节精确匹配',
    object_version BIGINT UNSIGNED NOT NULL COMMENT '独立对象的 CAS 版本，从 1 开始',
    payload LONGBLOB NOT NULL COMMENT 'SDK 序列化内容，含 Inbox、会话事件和租约',
    gmt_create DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    gmt_modified DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_work_object (work_id, object_path),
    CHECK (object_version > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='专业岗位 AgentScope 日志对象';

ALTER TABLE ai_specialist_session
    ADD COLUMN journal_store ENUM('local','mysql') NOT NULL DEFAULT 'local' COMMENT '登记时固定日志位置';
