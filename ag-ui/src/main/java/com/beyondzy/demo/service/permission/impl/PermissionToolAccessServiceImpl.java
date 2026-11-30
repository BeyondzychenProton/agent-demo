package com.beyondzy.demo.service.permission.impl;

import com.beyondzy.demo.enums.agent.AgentIdentifier;
import com.beyondzy.demo.mapper.permission.PermissionStateMapper;
import com.beyondzy.demo.service.permission.PermissionToolAccessService;
import com.beyondzy.demo.service.skill.SkillVisibilityService;

import org.springframework.stereotype.Service;

import java.util.Set;

/** 只有当前可用Skill已确认映射的工具才可调用，直接猜工具名不会绕过授权。 */
@Service
public class PermissionToolAccessServiceImpl implements PermissionToolAccessService {
    private final PermissionStateMapper state;
    private final SkillVisibilityService visibility;

    public PermissionToolAccessServiceImpl(
            PermissionStateMapper state, SkillVisibilityService visibility) {
        this.state = state;
        this.visibility = visibility;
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
        Set<String> names =
                Set.copyOf(visibility.namesFor(AgentIdentifier.SESSION_CHAT.code(), userId));
        return state.forTool(provider, tool, AgentIdentifier.SESSION_CHAT.code()).stream()
                .anyMatch(
                        skill ->
                                names.contains(skill.getName()) && visibility.visibleTo(skill, id));
    }
}
