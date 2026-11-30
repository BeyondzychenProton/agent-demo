package com.beyondzy.demo.mapper.permission;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.beyondzy.demo.domain.permission.PermissionChangeBean;
import com.beyondzy.demo.domain.permission.PermissionHistoryRow;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 权限变更审计访问。 */
@Mapper
public interface PermissionChangeMapper extends BaseMapper<PermissionChangeBean> {
    // 先合并两类主记录再分页，避免分别截断后导致总数或跨页顺序不一致。
    @Select(
            """
SELECT h.id, h.change_type, h.action, h.target, h.actor_name, h.gmt_create,
       h.reason, h.before_json, h.after_json
FROM (
    SELECT CONCAT('p-', c.id) AS id, c.id AS source_id, 'p' AS origin,
           c.change_type, c.action, c.target, c.actor_name, c.gmt_create,
           c.reason, c.before_json, c.after_json
    FROM app_permission_change c
    WHERE #{type}='ALL' OR c.change_type=#{type}
    UNION ALL
    SELECT CONCAT('d-', d.id), d.id, 'd', 'DIRECTORY', '通讯录更新', '组织与成员',
           '满天星 OA', d.gmt_create,
           CONCAT('部门 ',d.department_count,' 条，用户 ',d.user_count,' 条；',d.status), NULL, NULL
    FROM app_directory_push_history d
    WHERE #{type}='ALL' OR #{type}='DIRECTORY'
) h
ORDER BY h.gmt_create DESC, h.origin ASC, h.source_id DESC
""")
    IPage<PermissionHistoryRow> historyPage(
            IPage<PermissionHistoryRow> page, @Param("type") String type);
}
