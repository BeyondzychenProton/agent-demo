package com.beyondzy.demo.service.knowledge.impl;

import com.beyondzy.demo.domain.knowledge.KnowledgeRuleBean;
import com.beyondzy.demo.domain.user.UserBean;
import com.beyondzy.demo.mapper.knowledge.KnowledgeAccessMapper.Department;
import com.beyondzy.demo.mapper.knowledge.KnowledgeAccessMapper.Employee;
import java.util.*;

/** 同一套规则用于草稿预览和持久化授权。每次读取独立构建，不缓存人员名单。 */
final class KnowledgeAudience {
    private final Set<Long> users = new HashSet<>();
    private final Set<Integer> roles = new HashSet<>();
    private final Set<Long> direct = new HashSet<>();
    private final Set<Long> subtrees = new HashSet<>();
    private final Set<Long> excludedUsers = new HashSet<>();
    private final Set<Long> excludedSubtrees = new HashSet<>();
    private boolean all;

    KnowledgeAudience(Collection<KnowledgeRuleBean> rules) {
        for (var rule : rules) {
            boolean allow = "ALLOW".equals(rule.getEffect());
            boolean children = Boolean.TRUE.equals(rule.getIncludeChildren());
            String id = rule.getSubjectId();
            if ((!allow && !"EXCLUDE".equals(rule.getEffect())) || id == null || rule.getSubjectType() == null
                    || rule.getIncludeChildren() == null || (children && !"DEPARTMENT".equals(rule.getSubjectType())))
                throw invalid();
            switch (rule.getSubjectType()) {
                case "ALL" -> {
                    if (!allow || !id.isEmpty()) throw invalid();
                    all = true;
                }
                case "ROLE" -> {
                    if (!allow || !("0".equals(id) || "1".equals(id))) throw invalid();
                    roles.add("1".equals(id) ? UserBean.ADMINISTRATOR : UserBean.REGULAR_USER);
                }
                case "USER" -> (allow ? users : excludedUsers).add(positiveId(id));
                case "DEPARTMENT" -> {
                    if (!allow && !children) throw invalid();
                    var targets = allow ? (children ? subtrees : direct) : excludedSubtrees;
                    targets.add(positiveId(id));
                }
                default -> throw invalid();
            }
        }
    }

    private static long positiveId(String id) {
        try {
            long value = Long.parseLong(id);
            if (value > 0 && id.equals(Long.toString(value))) return value;
        } catch (NumberFormatException ignored) {
            // 不接受无法解析的排除对象，防止漏掉拒绝规则。
        }
        throw invalid();
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("知识库授权规则无效");
    }

    boolean hasAllow() {
        return all || !users.isEmpty() || !roles.isEmpty() || !direct.isEmpty() || !subtrees.isEmpty();
    }

    /** 缺失上级、停用节点或环都无法证明没有命中排除部门，整条路径拒绝。 */
    static Set<Long> ancestry(long departmentId, Map<Long, Department> departments) {
        Set<Long> path = new HashSet<>();
        Long current = departmentId;
        while (current != null && current != 0) {
            Department department = departments.get(current);
            if (department == null || !path.add(current)) return Set.of();
            current = department.parentId();
        }
        return path;
    }

    boolean allows(Employee employee, Set<Long> path) {
        if (path.isEmpty() || excludedUsers.contains(employee.userId())
                || !Collections.disjoint(path, excludedSubtrees)) return false;
        return all || users.contains(employee.userId()) || roles.contains(employee.role())
                || direct.contains(employee.departmentId()) || !Collections.disjoint(path, subtrees);
    }
}
