package com.beyondzy.demo.service.permission.impl;

import com.beyondzy.demo.domain.user.UserBean;
import com.beyondzy.demo.enums.agent.AgentIdentifier;
import com.beyondzy.demo.enums.mcp.McpToolAccessPolicy;
import com.beyondzy.demo.mapper.permission.PermissionStateMapper;
import com.beyondzy.demo.mapper.user.UserMapper;
import com.beyondzy.demo.service.permission.PermissionToolAccessService;
import com.beyondzy.demo.service.skill.SkillVisibilityService;

import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.Set;

/** 只有明确登记的内置检索使用平台账号资格，其他工具仍需当前可用的 Skill 授权。 */
@Service
public class PermissionToolAccessServiceImpl implements PermissionToolAccessService {
    private final PermissionStateMapper state;
    private final SkillVisibilityService visibility;
    private final UserMapper users;

    public PermissionToolAccessServiceImpl(
            PermissionStateMapper state, SkillVisibilityService visibility, UserMapper users) {
        this.state = state;
        this.visibility = visibility;
        this.users = users;
    }

    @Override
    public boolean allowed(String provider, String tool, String userId) {
        if (userId == null || !userId.matches("[1-9][0-9]*")) return false;
        long id;
        try {
            id = Long.parseLong(userId);
        } catch (NumberFormatException error) {
            return false;
        }
        return switch (McpToolAccessPolicy.resolve(provider, tool)) {
            case BUILT_IN -> activeAccount(id);
            case SKILL_REQUIRED -> allowedBySkill(provider, tool, userId, id);
        };
    }

    private boolean activeAccount(long id) {
        UserBean account = users.findToolAccount(id);
        return account != null
                && Objects.equals(account.getIsDeleted(), UserBean.NOT_DELETED)
                && UserBean.LOCAL_ENABLED.equals(account.getLocalDisabled())
                && !account.isPasswordChangeRequired();
    }

    private boolean allowedBySkill(String provider, String tool, String userId, long id) {
        Set<String> names =
                Set.copyOf(visibility.namesFor(AgentIdentifier.SESSION_CHAT.code(), userId));
        return state.forTool(provider, tool, AgentIdentifier.SESSION_CHAT.code()).stream()
                .anyMatch(
                        skill ->
                                names.contains(skill.getName()) && visibility.visibleTo(skill, id));
    }
}
