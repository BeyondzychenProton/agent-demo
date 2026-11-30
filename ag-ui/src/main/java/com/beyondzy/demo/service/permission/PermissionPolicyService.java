package com.beyondzy.demo.service.permission;

import com.beyondzy.demo.domain.skill.SkillBean;

import java.util.List;
import java.util.Map;

/** 业务授权策略，供管理端说明与运行期准入共用；不替代Skill可见范围及来源数据权限。 */
public interface PermissionPolicyService {
    boolean granted(long userId, SkillBean skill);

    Map<String, String> overrides(long userId);

    List<String> departmentIds(String json);

    /** 仅当前请求使用的批量读视图，避免管理端按成员和Skill产生大量SQL。 */
    View readView();

    /** 运行期仅加载当前账号的配置，供整批已绑定 Skill 共用。 */
    View readView(long userId);

    /** 批量核验授权目标部门，避免按部门逐条查询。 */
    java.util.Set<Long> activeDepartmentIds(java.util.Collection<Long> ids);

    interface View {
        boolean granted(long userId, SkillBean skill);

        boolean visibleTo(long userId, SkillBean skill);

        Map<String, String> overrides(long userId);
    }
}
