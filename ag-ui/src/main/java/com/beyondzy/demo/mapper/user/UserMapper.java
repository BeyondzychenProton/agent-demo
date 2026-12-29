package com.beyondzy.demo.mapper.user;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.beyondzy.demo.domain.user.UserBean;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 用户表 MyBatis-Plus Mapper。对应表：app_user。 */
@Mapper
public interface UserMapper extends BaseMapper<UserBean> {
    /** 工具执行前只读复查账号，避免触发登录流程中的历史密码状态初始化。 */
    @Select("""
            SELECT id, is_deleted, local_disabled, must_change_password, mantianxing_user_id
            FROM app_user WHERE id = #{id}
            """)
    UserBean findToolAccount(@Param("id") long id);

    @Select("""
            SELECT d.name
            FROM app_directory_user u
            JOIN app_directory_department d ON d.source_id = u.department_id AND d.is_deleted = 0
            WHERE u.source_id = #{sourceId} AND u.is_deleted = 0
            """)
    String findDepartmentName(@Param("sourceId") long sourceId);

    /** 权限管理只取账号状态和来源标识，不加载手机号和密码哈希。 */
    default List<UserBean> permissionAccounts() {
        return selectList(permissionProjection());
    }

    default UserBean findPermissionAccount(long id) {
        return selectOne(permissionProjection().eq(UserBean::getId, id));
    }

    private static LambdaQueryWrapper<UserBean> permissionProjection() {
        return Wrappers.<UserBean>lambdaQuery()
                .select(
                        UserBean::getId,
                        UserBean::getName,
                        UserBean::getIsDeleted,
                        UserBean::getIsAdmin,
                        UserBean::getLocalDisabled,
                        UserBean::getMantianxingUserId);
    }

    default String displayName(long id) {
        var row =
                selectOne(
                        Wrappers.<UserBean>lambdaQuery()
                                .select(UserBean::getName)
                                .eq(UserBean::getId, id));
        return row == null ? null : row.getName();
    }

    /** 技能可见范围只需要账号是否还在，以及通讯录主键。 */
    @Select(
            """
            SELECT id, is_deleted, mantianxing_user_id
            FROM app_user
            WHERE id = #{id}
            """)
    UserBean findSkillViewer(@Param("id") long id);
}
