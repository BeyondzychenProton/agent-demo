package com.beyondzy.demo.service.knowledge.impl;

import static com.beyondzy.demo.exception.knowledge.KnowledgeException.require;
import static com.beyondzy.demo.service.knowledge.impl.KnowledgeConfiguration.*;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.beyondzy.demo.contract.knowledge.KnowledgeView.*;
import com.beyondzy.demo.domain.knowledge.*;
import com.beyondzy.demo.mapper.knowledge.*;
import com.beyondzy.demo.service.permission.PermissionPolicyService;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** 在管理服务的事务内按库批量读取和变更关系。 */
@Component
public class KnowledgeSettings {
    private final KnowledgeRuleMapper rules;
    private final KnowledgeSkillMapper bindings;
    private final KnowledgeAdminMapper admin;
    private final PermissionPolicyService permissions;

    public KnowledgeSettings(KnowledgeRuleMapper rules, KnowledgeSkillMapper bindings,
            KnowledgeAdminMapper admin, PermissionPolicyService permissions) {
        this.rules = rules;
        this.bindings = bindings;
        this.admin = admin;
        this.permissions = permissions;
    }

    List<Item> items(List<KnowledgeBaseBean> rows) {
        var ids = rows.stream().map(KnowledgeBaseBean::getId).toList();
        var byRule = rules.byBases(ids).stream().collect(Collectors.groupingBy(KnowledgeRuleBean::getKnowledgeBaseId));
        var bySkill = bindings.byBases(ids).stream().collect(Collectors.groupingBy(KnowledgeSkillBean::getKnowledgeBaseId));
        return rows.stream().map(row -> persisted(byRule.getOrDefault(row.getId(), List.of()),
                bySkill.getOrDefault(row.getId(), List.of())).item(row)).toList();
    }

    KnowledgeConfiguration current(long id) {
        return persisted(rules.byBases(List.of(id)), bindings.byBases(List.of(id)));
    }

    void ensureCleared(List<Long> ids) {
        require(rules.byBases(ids).isEmpty() && bindings.byBases(ids).isEmpty(),
                409, "旧记录存在残留关系，请先核查");
    }

    List<Invalid> invalid(KnowledgeConfiguration config) {
        var users = new HashSet<Long>();
        var departments = new HashSet<Long>();
        for (var rule : config.rules()) {
            if ("USER".equals(rule.type())) users.add(Long.valueOf(rule.id()));
            if ("DEPARTMENT".equals(rule.type())) departments.add(Long.valueOf(rule.id()));
        }
        if (!users.isEmpty()) users.removeAll(admin.activeUsers(users));
        if (!departments.isEmpty()) departments.removeAll(permissions.activeDepartmentIds(departments));
        var skills = new TreeSet<>(config.skills());
        if (!skills.isEmpty()) skills.removeAll(admin.activeSkills(skills));
        var result = new ArrayList<Invalid>();
        for (var rule : config.rules()) {
            if (("USER".equals(rule.type()) && users.contains(Long.valueOf(rule.id())))
                    || ("DEPARTMENT".equals(rule.type()) && departments.contains(Long.valueOf(rule.id()))))
                result.add(new Invalid(rule.effect(), rule.type(), rule.id()));
        }
        skills.forEach(id -> result.add(new Invalid("BIND", "SKILL", id.toString())));
        return List.copyOf(result);
    }

    List<String> previewImpact(long id, KnowledgeConfiguration before, KnowledgeConfiguration after) {
        var removed = before.minus(after).skills();
        return lastUnbound(id, removed, bindings.bySkills(removed));
    }

    private static List<String> lastUnbound(long id, Set<Long> removed, List<KnowledgeSkillBean> rows) {
        var last = new TreeSet<>(removed);
        for (var row : rows) if (row.getKnowledgeBaseId() != id) last.remove(row.getSkillId());
        return strings(last);
    }

    /** 调用前必须已锁定库。先按稳定 ID 锁 Skill，再读取最新绑定，避免两次并发解绑都漏掉确认。 */
    List<String> replace(long id, KnowledgeConfiguration before, KnowledgeConfiguration after,
                         List<String> confirmed) {
        var removed = before.minus(after);
        var added = after.minus(before);
        var touched = new TreeSet<>(removed.skills());
        touched.addAll(added.skills());
        var confirmations = confirmed == null ? Set.<Long>of() : ids(confirmed);
        List<String> last = List.of();
        if (!touched.isEmpty()) {
            admin.lockSkills(touched);
            last = lastUnbound(id, removed.skills(), admin.lockBindings(touched));
            require(confirmations.containsAll(ids(last)), 409, "解绑后部分 Skill 将恢复普通检索范围，请重新预览并确认");
        }
        // 旧的失效排除项只能由管理员显式移除，编辑其他字段不要求删除它们。
        require(invalid(added).isEmpty(), 400, "不能新增已失效的人员、部门或 Skill，请检查配置");
        if (!removed.rules().isEmpty()) {
            var rowIds = rules.byBases(List.of(id)).stream().filter(r -> removed.rules().contains(Rule.from(r)))
                    .map(KnowledgeRuleBean::getId).toList();
            require(!rowIds.isEmpty() && rules.deleteByIds(rowIds) == removed.rules().size(),
                    409, "授权已变化，请重新加载");
        }
        if (!removed.skills().isEmpty()) {
            int count = bindings.delete(Wrappers.<KnowledgeSkillBean>lambdaQuery()
                    .eq(KnowledgeSkillBean::getKnowledgeBaseId, id)
                    .in(KnowledgeSkillBean::getSkillId, removed.skills()));
            require(count == removed.skills().size(), 409, "绑定已变化，请重新加载");
        }
        if (!added.rules().isEmpty()) admin.insertRules(id, added.beans());
        if (!added.skills().isEmpty()) admin.insertSkills(id, added.skills());
        return last;
    }
}
