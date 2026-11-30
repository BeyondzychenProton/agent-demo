package com.beyondzy.demo.service.skill.impl;

import com.beyondzy.demo.domain.directory.DirectoryDepartmentBean;
import com.beyondzy.demo.domain.directory.DirectoryUserBean;
import com.beyondzy.demo.domain.skill.SkillBean;
import com.beyondzy.demo.domain.user.UserBean;
import com.beyondzy.demo.enums.skill.SkillVisibleScope;
import com.beyondzy.demo.mapper.directory.DirectoryDepartmentMapper;
import com.beyondzy.demo.mapper.directory.DirectoryUserMapper;
import com.beyondzy.demo.mapper.skill.AgentSkillMapper;
import com.beyondzy.demo.mapper.user.UserMapper;
import com.beyondzy.demo.service.skill.SkillVisibilityService;
import com.beyondzy.demo.service.permission.PermissionPolicyService;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;

/** 内容可见范围与业务授权分开计算，运行名单取两者交集。 */
@Service
public class SkillVisibilityServiceImpl implements SkillVisibilityService {
    private final UserMapper users;
    private final DirectoryUserMapper directoryUsers;
    private final DirectoryDepartmentMapper departments;
    private final AgentSkillMapper bindings;
    private final PermissionPolicyService permissions;

    public SkillVisibilityServiceImpl(
            UserMapper users,
            DirectoryUserMapper directoryUsers,
            DirectoryDepartmentMapper departments,
            AgentSkillMapper bindings, PermissionPolicyService permissions) {
        this.users = users;
        this.directoryUsers = directoryUsers;
        this.departments = departments;
        this.bindings = bindings;
        this.permissions = permissions;
    }

    @Override
    public List<String> namesFor(String agentId, String appUserId) {
        Long userId = positiveUserId(appUserId);
        if (userId == null) return List.of();
        Viewer viewer = viewer(userId);
        if (viewer == null) return List.of();
        var boundSkills = bindings.listBound(agentId);
        if (boundSkills.isEmpty()) return List.of();
        // 整批技能复用本次请求的账号与授权索引，避免逐技能重复查询组织和个人配置。
        var policy = permissions.readView(userId);
        List<String> names = new ArrayList<>();
        for (SkillBean skill : boundSkills) {
            if (!SkillBean.STATUS_ENABLED.equals(skill.getStatus())) continue;
            if (SkillVisibleScope.allows(skill.getVisibleScope(), skill.getOwnerDeptId(), skill.getCreateBy(),
                    viewer.userId(), viewer.departmentId()) && policy.granted(userId, skill)) names.add(skill.getName());
        }
        return List.copyOf(names);
    }

    @Override
    public Long departmentIdOf(long appUserId) {
        Viewer viewer = viewer(appUserId);
        return viewer == null ? null : viewer.departmentId();
    }

    @Override
    public boolean departmentActive(long departmentId) {
        return activeDepartment(departmentId);
    }

    @Override
    public boolean visibleTo(SkillBean skill, long appUserId) {
        Viewer viewer = viewer(appUserId);
        if (viewer == null || skill == null) return false;
        return SkillVisibleScope.allows(skill.getVisibleScope(),skill.getOwnerDeptId(),skill.getCreateBy(),
                viewer.userId(),viewer.departmentId());
    }

    /** 不是正整数就当认不出，调用方得到空名单，而不是退回全表。 */
    private static Long positiveUserId(String raw) {
        if (raw == null || raw.isBlank() || !raw.chars().allMatch(Character::isDigit)) return null;
        try {
            long parsed = Long.parseLong(raw);
            return parsed > 0 ? parsed : null;
        } catch (NumberFormatException error) {
            return null;
        }
    }

    private Viewer viewer(long appUserId) {
        UserBean user = users.findSkillViewer(appUserId);
        if (user == null || !Objects.equals(user.getIsDeleted(), UserBean.NOT_DELETED)) return null;
        return new Viewer(user.getId(), departmentOf(user.getMantianxingUserId()));
    }

    private Long departmentOf(Long mantianxingUserId) {
        if (mantianxingUserId == null) return null;
        DirectoryUserBean member = directoryUsers.findSkillViewer(mantianxingUserId);
        if (member == null || !Objects.equals(member.getIsDeleted(), DirectoryUserBean.NOT_DELETED)) return null;
        if (!DirectoryUserBean.STATUS_ENABLED.equals(member.getStatus()) || member.getDepartmentId() == null) return null;
        if (!activeDepartment(member.getDepartmentId())) return null;
        return member.getDepartmentId();
    }

    private boolean activeDepartment(long departmentId) {
        DirectoryDepartmentBean department = departments.findSkillViewer(departmentId);
        return department != null
                && Objects.equals(department.getIsDeleted(), DirectoryDepartmentBean.NOT_DELETED)
                && DirectoryDepartmentBean.STATUS_ENABLED.equals(department.getStatus());
    }

    private record Viewer(long userId, Long departmentId) {}
}
