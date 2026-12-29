-- V29 手动执行，MySQL 8.0.16+。仅新增空表，不导入源库，不回填权限。
-- 重跑前先核对四表实际结构，CREATE IF NOT EXISTS 不修复不一致的结构。
-- 主记录取消纳管后保留。授权和绑定按配置差异物理增删，操作表只追加。
CREATE TABLE IF NOT EXISTS ai_knowledge_base (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '平台知识库主键',
    kb_key VARCHAR(64) COLLATE utf8mb4_bin NOT NULL COMMENT '平台不可变标识',
    source_key VARCHAR(64) COLLATE utf8mb4_bin NOT NULL COMMENT '目录地址规范化摘要，区分服务实例',
    tenant_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL COMMENT 'RAGFlow 源租户标识',
    dataset_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL COMMENT 'RAGFlow 源库标识',
    name VARCHAR(512) NOT NULL COMMENT '最近成功读取的源库名',
    description TEXT NULL COMMENT '源库描述快照',
    document_count BIGINT UNSIGNED NULL COMMENT '源文档数，未知为空',
    source_updated_at DATETIME(3) NULL COMMENT '源库更新时间',
    refreshed_at DATETIME(3) NOT NULL COMMENT '最近成功读取源元数据时间',
    source_status VARCHAR(16) NOT NULL COMMENT 'AVAILABLE 可用，UNAVAILABLE 确认不可见',
    is_refresh_failed TINYINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '最近一次刷新是否失败',
    snapshot_version BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '来源快照并发校验版本',
    is_adopted TINYINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '是否仍纳管',
    is_enabled TINYINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '本地开关，仍需允许规则才可访问',
    revision BIGINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '本地配置版本，刷新来源不递增',
    gmt_create DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '首次纳管时间',
    gmt_modified DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最近更新时间',
    created_by BIGINT UNSIGNED NOT NULL COMMENT '首次纳管人',
    updated_by BIGINT UNSIGNED NOT NULL COMMENT '最后配置人',
    PRIMARY KEY (id),
    UNIQUE KEY uk_kb_key (kb_key),
    UNIQUE KEY uk_source_dataset (source_key, tenant_id, dataset_id),
    KEY idx_adopted_id (is_adopted, id),
    CONSTRAINT ck_knowledge_source CHECK (source_status IN ('AVAILABLE','UNAVAILABLE')),
    CONSTRAINT ck_knowledge_flags CHECK (is_adopted IN (0,1) AND is_enabled IN (0,1) AND is_refresh_failed IN (0,1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='平台知识库纳管身份及来源快照';

CREATE TABLE IF NOT EXISTS ai_knowledge_rule (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '授权规则主键',
    knowledge_base_id BIGINT UNSIGNED NOT NULL COMMENT '平台知识库主键',
    effect VARCHAR(8) COLLATE utf8mb4_bin NOT NULL COMMENT 'ALLOW 允许，EXCLUDE 排除',
    subject_type VARCHAR(16) COLLATE utf8mb4_bin NOT NULL COMMENT 'ALL 全员，DEPARTMENT 部门，USER 人员，ROLE 角色',
    subject_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL DEFAULT '' COMMENT '全员固定空串，其余为部门来源 ID、平台用户 ID 或角色编码',
    is_include_children TINYINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '部门是否含下级，排除部门固定包含',
    gmt_create DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    gmt_modified DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_kb_rule (knowledge_base_id, effect, subject_type, subject_id),
    CONSTRAINT ck_knowledge_effect CHECK (effect IN ('ALLOW','EXCLUDE')
        AND (effect='ALLOW' OR subject_type IN ('DEPARTMENT','USER'))),
    CONSTRAINT ck_knowledge_subject CHECK ((subject_type='ALL' AND subject_id='')
        OR (subject_type IN ('USER','DEPARTMENT','ROLE') AND CHAR_LENGTH(TRIM(subject_id))>0)),
    CONSTRAINT ck_knowledge_children CHECK (
        (subject_type='DEPARTMENT' AND is_include_children IN (0,1) AND (effect='ALLOW' OR is_include_children=1))
        OR (subject_type<>'DEPARTMENT' AND is_include_children=0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识库员工允许和排除规则';

CREATE TABLE IF NOT EXISTS ai_knowledge_skill (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '绑定主键',
    knowledge_base_id BIGINT UNSIGNED NOT NULL COMMENT '平台知识库主键',
    skill_id BIGINT UNSIGNED NOT NULL COMMENT '稳定的 agentscope_skills.id',
    gmt_create DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '绑定时间',
    gmt_modified DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_kb_skill (knowledge_base_id, skill_id),
    KEY idx_skill_kb (skill_id, knowledge_base_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识库与 Skill 关联';

CREATE TABLE IF NOT EXISTS ai_knowledge_operation (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '操作流水主键',
    knowledge_base_id BIGINT UNSIGNED NOT NULL COMMENT '平台知识库主键',
    actor_id BIGINT UNSIGNED NOT NULL COMMENT '操作人平台账号',
    operation_type VARCHAR(32) NOT NULL COMMENT '操作类型',
    revision BIGINT UNSIGNED NOT NULL COMMENT '操作后配置版本',
    changes_json JSON NOT NULL COMMENT '配置前后差异和受影响的 Skill ID，禁止原文和凭据',
    gmt_create DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '操作时间',
    gmt_modified DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '与创建时间相同',
    PRIMARY KEY (id),
    UNIQUE KEY uk_kb_revision (knowledge_base_id, revision)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识库配置操作审计';
