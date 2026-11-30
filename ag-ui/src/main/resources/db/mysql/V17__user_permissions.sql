-- 手工执行一次。依赖 V7/V11/V13/V16，不由应用启动执行。
ALTER TABLE app_user ADD COLUMN local_disabled CHAR(1) NOT NULL DEFAULT '0' COMMENT '平台账号状态：0启用 1停用；来源同步不覆盖';
CREATE TABLE app_permission_state (
    id INT NOT NULL PRIMARY KEY COMMENT '固定为1，串行化权限配置写入',
    revision BIGINT NOT NULL DEFAULT 0 COMMENT '配置版本，用于拒绝过期保存'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='权限配置版本';
INSERT INTO app_permission_state (id, revision) VALUES (1, 0);

CREATE TABLE app_permission_user (
    user_id BIGINT UNSIGNED NOT NULL PRIMARY KEY COMMENT 'app_user主键',
    overrides_json JSON NOT NULL COMMENT 'Skill ID到GRANT或DENY的映射，缺省为跟随部门',
    gmt_create DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    gmt_modified DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='个人Skill授权与排除';

CREATE TABLE app_permission_rule (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,
    skill_id BIGINT NOT NULL COMMENT '已发布agentscope_skills主键',
    department_ids_json JSON NOT NULL COMMENT '授权部门来源ID字符串数组，包含有效下级部门',
    reason VARCHAR(500) NOT NULL DEFAULT '' COMMENT '变更原因',
    gmt_create DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    gmt_modified DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    KEY idx_permission_rule_skill (skill_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='部门Skill授权规则';

CREATE TABLE app_permission_change (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,
    actor_id BIGINT UNSIGNED NULL COMMENT '操作者本地主键，系统迁移为空',
    actor_name VARCHAR(100) NOT NULL COMMENT '操作者姓名快照',
    change_type VARCHAR(16) NOT NULL COMMENT 'USER个人权限 DEPARTMENT部门授权',
    action VARCHAR(32) NOT NULL COMMENT '操作名称',
    target VARCHAR(200) NOT NULL COMMENT '变更对象',
    reason VARCHAR(500) NOT NULL COMMENT '变更原因',
    before_json JSON NULL,
    after_json JSON NULL,
    gmt_create DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    gmt_modified DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    KEY idx_permission_change_type_time (change_type, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户与权限变更记录';

-- 只保留切换前实际能使用的已绑定、启用技能，不赋予额外权限。
INSERT INTO app_permission_user (user_id, overrides_json)
SELECT u.id, JSON_OBJECTAGG(CAST(s.id AS CHAR), 'GRANT')
FROM app_user u
JOIN ai_agent_skill b ON b.agent_id = 'session-chat'
JOIN agentscope_skills s ON s.id = b.skill_id AND s.status = '0'
LEFT JOIN app_directory_user du ON du.source_id = u.mantianxing_user_id
LEFT JOIN app_directory_department d ON d.source_id = du.department_id
WHERE u.is_deleted = 0 AND (
    s.visible_scope IS NULL OR s.visible_scope = '0' OR s.visible_scope = ''
    OR (s.visible_scope = '2' AND s.create_by = u.id)
    OR (s.visible_scope = '1' AND du.is_deleted = 0 AND du.status = '0'
        AND d.is_deleted = 0 AND d.status = '0' AND s.owner_dept_id = du.department_id)
)
GROUP BY u.id;
INSERT INTO app_permission_change (actor_name, change_type, action, target, reason, after_json)
SELECT '系统迁移', 'USER', '保留既有授权', '现有活跃用户', '上线真实权限控制，保留原先可使用的已绑定启用Skill',
    JSON_OBJECT('users', COUNT(*)) FROM app_permission_user;
