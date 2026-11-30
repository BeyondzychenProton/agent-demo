package com.beyondzy.demo.service.permission.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.beyondzy.demo.domain.directory.DirectoryDepartmentBean;
import com.beyondzy.demo.domain.directory.DirectoryUserBean;
import com.beyondzy.demo.domain.permission.PermissionUserBean;
import com.beyondzy.demo.domain.skill.SkillBean;
import com.beyondzy.demo.domain.user.UserBean;
import com.beyondzy.demo.enums.permission.SkillPermissionMode;
import com.beyondzy.demo.enums.skill.SkillVisibleScope;
import com.beyondzy.demo.mapper.directory.DirectoryDepartmentMapper;
import com.beyondzy.demo.mapper.directory.DirectoryUserMapper;
import com.beyondzy.demo.mapper.permission.PermissionRuleMapper;
import com.beyondzy.demo.mapper.permission.PermissionUserMapper;
import com.beyondzy.demo.mapper.user.UserMapper;
import com.beyondzy.demo.service.permission.PermissionPolicyService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.stereotype.Service;

import java.util.*;

/** 个人排除 > 个人授权 > 有效部门及下级授权；每次读取主库，不缓存用户名单。 */
@Service
public class PermissionPolicyServiceImpl implements PermissionPolicyService {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final PermissionUserMapper personal;
    private final PermissionRuleMapper rules;
    private final UserMapper users;
    private final DirectoryUserMapper members;
    private final DirectoryDepartmentMapper departments;

    public PermissionPolicyServiceImpl(
            PermissionUserMapper personal,
            PermissionRuleMapper rules,
            UserMapper users,
            DirectoryUserMapper members,
            DirectoryDepartmentMapper departments) {
        this.personal = personal;
        this.rules = rules;
        this.users = users;
        this.members = members;
        this.departments = departments;
    }

    @Override
    public boolean granted(long userId, SkillBean skill) {
        return readView(userId).granted(userId, skill);
    }

    @Override
    public Map<String, String> overrides(long userId) {
        var row = personal.selectById(userId);
        if (row == null) return Map.of();
        try {
            return JSON.readValue(
                    row.getOverridesJson(), new TypeReference<Map<String, String>>() {});
        } catch (Exception error) {
            throw new IllegalStateException("个人权限数据无法读取", error);
        }
    }

    @Override
    public List<String> departmentIds(String json) {
        try {
            return JSON.readValue(json, new TypeReference<List<String>>() {});
        } catch (Exception error) {
            throw new IllegalStateException("部门授权数据无法读取", error);
        }
    }

    @Override
    public Set<Long> activeDepartmentIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) return Set.of();
        return departments
                .selectList(
                        Wrappers.<DirectoryDepartmentBean>lambdaQuery()
                                .select(DirectoryDepartmentBean::getSourceId)
                                .in(DirectoryDepartmentBean::getSourceId, new HashSet<>(ids))
                                .eq(
                                        DirectoryDepartmentBean::getIsDeleted,
                                        DirectoryDepartmentBean.NOT_DELETED)
                                .eq(
                                        DirectoryDepartmentBean::getStatus,
                                        DirectoryDepartmentBean.STATUS_ENABLED))
                .stream()
                .map(DirectoryDepartmentBean::getSourceId)
                .collect(java.util.stream.Collectors.toSet());
    }

    /** 一次请求内批量加载授权索引；视图不跨请求缓存，撤销后下一次读取即生效。 */
    @Override
    public View readView() {
        return buildView(null);
    }

    @Override
    public View readView(long userId) {
        return buildView(userId);
    }

    private View buildView(Long userId) {
        Map<Long, UserBean> accountById = new HashMap<>();
        if (userId == null) users.permissionAccounts().forEach(u -> accountById.put(u.getId(), u));
        else {
            var account = users.findPermissionAccount(userId);
            if (account != null) accountById.put(userId, account);
        }
        Map<Long, DirectoryUserBean> memberById = new HashMap<>();
        var sourceIds =
                accountById.values().stream()
                        .map(UserBean::getMantianxingUserId)
                        .filter(Objects::nonNull)
                        .toList();
        if (userId == null || !sourceIds.isEmpty())
            members.selectList(
                            Wrappers.<DirectoryUserBean>lambdaQuery()
                                    .in(userId != null, DirectoryUserBean::getSourceId, sourceIds)
                                    .select(
                                            DirectoryUserBean::getSourceId,
                                            DirectoryUserBean::getDepartmentId,
                                            DirectoryUserBean::getStatus,
                                            DirectoryUserBean::getIsDeleted))
                    .forEach(m -> memberById.put(m.getSourceId(), m));
        Map<Long, DirectoryDepartmentBean> departmentById = new HashMap<>();
        departments
                .selectList(
                        Wrappers.<DirectoryDepartmentBean>lambdaQuery()
                                .select(
                                        DirectoryDepartmentBean::getSourceId,
                                        DirectoryDepartmentBean::getParentId,
                                        DirectoryDepartmentBean::getStatus,
                                        DirectoryDepartmentBean::getIsDeleted))
                .forEach(d -> departmentById.put(d.getSourceId(), d));
        Map<Long, Map<String, String>> modes = new HashMap<>();
        for (var row :
                personal.selectList(
                        Wrappers.<PermissionUserBean>lambdaQuery()
                                .eq(userId != null, PermissionUserBean::getUserId, userId))) {
            try {
                modes.put(
                        row.getUserId(),
                        JSON.readValue(
                                row.getOverridesJson(),
                                new TypeReference<Map<String, String>>() {}));
            } catch (Exception error) {
                throw new IllegalStateException("个人权限数据无法读取", error);
            }
        }
        Map<Long, List<String>> roots = new HashMap<>();
        for (var rule : rules.selectList(Wrappers.emptyWrapper()))
            roots.computeIfAbsent(rule.getSkillId(), ignored -> new ArrayList<>())
                    .addAll(departmentIds(rule.getDepartmentIdsJson()));
        return new View() {
            private UserBean active(long id) {
                var u = accountById.get(id);
                return u != null
                                && Objects.equals(u.getIsDeleted(), UserBean.NOT_DELETED)
                                && !u.isLocallyDisabled()
                        ? u
                        : null;
            }

            private Long department(long id) {
                var u = active(id);
                var m =
                        u == null || u.getMantianxingUserId() == null
                                ? null
                                : memberById.get(u.getMantianxingUserId());
                if (m == null
                        || !Objects.equals(m.getIsDeleted(), DirectoryUserBean.NOT_DELETED)
                        || !DirectoryUserBean.STATUS_ENABLED.equals(m.getStatus())) return null;
                var d = departmentById.get(m.getDepartmentId());
                return d != null
                                && Objects.equals(
                                        d.getIsDeleted(), DirectoryDepartmentBean.NOT_DELETED)
                                && DirectoryDepartmentBean.STATUS_ENABLED.equals(d.getStatus())
                        ? d.getSourceId()
                        : null;
            }

            @Override
            public Map<String, String> overrides(long id) {
                return modes.getOrDefault(id, Map.of());
            }

            @Override
            public boolean visibleTo(long id, SkillBean skill) {
                return skill != null
                        && active(id) != null
                        && SkillVisibleScope.allows(
                                skill.getVisibleScope(),
                                skill.getOwnerDeptId(),
                                skill.getCreateBy(),
                                id,
                                department(id));
            }

            @Override
            public boolean granted(long id, SkillBean skill) {
                if (active(id) == null || skill == null || skill.getId() == null) return false;
                String mode = overrides(id).get(skill.getId().toString());
                if (SkillPermissionMode.DENY.name().equals(mode)) return false;
                if (SkillPermissionMode.GRANT.name().equals(mode)) return true;
                Long current = department(id);
                Set<Long> seen = new HashSet<>();
                while (current != null && seen.add(current)) {
                    var d = departmentById.get(current);
                    if (d == null
                            || !Objects.equals(
                                    d.getIsDeleted(), DirectoryDepartmentBean.NOT_DELETED)
                            || !DirectoryDepartmentBean.STATUS_ENABLED.equals(d.getStatus())) break;
                    if (roots.getOrDefault(skill.getId(), List.of()).contains(current.toString()))
                        return true;
                    current = d.getParentId();
                }
                return false;
            }
        };
    }
}
