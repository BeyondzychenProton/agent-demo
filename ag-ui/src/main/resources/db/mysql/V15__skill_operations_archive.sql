-- Skills 管理 V2.9。前置 V12--V14；手工执行，应用不自动建表。
-- 归档保留运行行、版本、授权、Agent 引用；运行行同时停用。
CREATE TABLE IF NOT EXISTS ai_skill_lifecycle (
    skill_name VARCHAR(64) NOT NULL,
    archived_flag CHAR(1) NOT NULL DEFAULT '0',
    archived_by BIGINT UNSIGNED NULL,
    archived_at DATETIME(3) NULL,
    revision BIGINT UNSIGNED NOT NULL DEFAULT 0,
    gmt_create DATETIME(3) NOT NULL,
    gmt_modified DATETIME(3) NOT NULL,
    PRIMARY KEY (skill_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='技能归档状态与恢复并发控制';

CREATE TABLE IF NOT EXISTS ai_skill_operation (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    skill_name VARCHAR(64) NOT NULL,
    version_id BIGINT UNSIGNED NULL,
    action VARCHAR(32) NOT NULL,
    actor_id BIGINT UNSIGNED NOT NULL,
    actor_name VARCHAR(128) NOT NULL,
    before_json JSON NULL,
    after_json JSON NULL,
    gmt_create DATETIME(3) NOT NULL,
    gmt_modified DATETIME(3) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_ai_skill_operation_time (gmt_create, id),
    KEY idx_ai_skill_operation_name (skill_name, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='技能管理变更记录，只追加';
