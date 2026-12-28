package com.beyondzy.demo.service.knowledge.impl;

import static com.beyondzy.demo.exception.knowledge.KnowledgeException.require;

import com.beyondzy.demo.contract.knowledge.KnowledgeView.*;
import com.beyondzy.demo.domain.knowledge.*;
import com.beyondzy.demo.exception.knowledge.KnowledgeException;
import com.beyondzy.demo.service.knowledge.KnowledgeAdminService.Draft;
import java.util.*;
import java.util.stream.Collectors;

/** 一份配置的业务值。不比较数据库行 ID 和时间，以便仅写入差异。 */
record KnowledgeConfiguration(Set<Rule> rules, Set<Long> skills) {
    static final KnowledgeConfiguration EMPTY = new KnowledgeConfiguration(Set.of(), Set.of());

    record Rule(String effect, String type, String id, boolean children) {
        static Rule from(KnowledgeRuleBean row) {
            return new Rule(row.getEffect(), row.getSubjectType(), row.getSubjectId(), row.getIncludeChildren());
        }

        KnowledgeRuleBean bean() {
            var row = new KnowledgeRuleBean();
            row.setEffect(effect);
            row.setSubjectType(type);
            row.setSubjectId(id);
            row.setIncludeChildren(children);
            return row;
        }
    }

    static KnowledgeConfiguration persisted(List<KnowledgeRuleBean> rules, List<KnowledgeSkillBean> skills) {
        return new KnowledgeConfiguration(rules.stream().map(Rule::from).collect(Collectors.toSet()),
                skills.stream().map(KnowledgeSkillBean::getSkillId).collect(Collectors.toSet()));
    }

    static KnowledgeConfiguration parse(Draft draft) {
        require(draft != null && draft.allow() != null && draft.exclude() != null, 400, "请提交完整的允许与排除规则");
        var allow = draft.allow();
        var exclude = draft.exclude();
        require(allow.all() != null && allow.includeChildren() != null && allow.roles() != null,
                400, "请提交完整的允许规则");
        var rules = new LinkedHashSet<Rule>();
        if (allow.all()) rules.add(new Rule("ALLOW", "ALL", "", false));
        for (var role : allow.roles()) {
            require("0".equals(role) || "1".equals(role), 400, "角色无效");
            rules.add(new Rule("ALLOW", "ROLE", role, false));
        }
        for (var id : ids(allow.departmentIds()))
            rules.add(new Rule("ALLOW", "DEPARTMENT", id.toString(), allow.includeChildren()));
        for (var id : ids(allow.userIds())) rules.add(new Rule("ALLOW", "USER", id.toString(), false));
        for (var id : ids(exclude.departmentIds())) rules.add(new Rule("EXCLUDE", "DEPARTMENT", id.toString(), true));
        for (var id : ids(exclude.userIds())) rules.add(new Rule("EXCLUDE", "USER", id.toString(), false));
        return new KnowledgeConfiguration(rules, ids(draft.skillIds()));
    }

    static Set<Long> ids(List<String> values) {
        require(values != null, 400, "缺少对象列表，清空请提交空数组");
        var ids = new TreeSet<Long>();
        for (String raw : values) {
            try {
                long id = Long.parseLong(raw);
                require(id > 0 && Long.toString(id).equals(raw), 400, "对象 ID 无效");
                ids.add(id);
            } catch (NumberFormatException error) {
                throw new KnowledgeException(400, "对象 ID 无效");
            }
        }
        return ids;
    }

    KnowledgeConfiguration minus(KnowledgeConfiguration other) {
        var remaining = new HashSet<>(rules);
        remaining.removeAll(other.rules);
        var unbound = new TreeSet<>(skills);
        unbound.removeAll(other.skills);
        return new KnowledgeConfiguration(remaining, unbound);
    }

    List<KnowledgeRuleBean> beans() {
        return rules.stream().map(Rule::bean).toList();
    }

    static List<String> strings(Collection<Long> ids) {
        return ids.stream().sorted().map(Object::toString).toList();
    }

    private List<String> subjects(String effect, String type) {
        return rules.stream().filter(r -> effect.equals(r.effect) && type.equals(r.type))
                .map(Rule::id).sorted().toList();
    }

    Item item(KnowledgeBaseBean row) {
        boolean allowed = rules.stream().anyMatch(r -> "ALLOW".equals(r.effect));
        String status = !row.getEnabled() ? "DISABLED" : allowed ? "ENABLED" : "PENDING";
        boolean children = rules.stream().filter(r -> "ALLOW".equals(r.effect) && "DEPARTMENT".equals(r.type))
                .allMatch(Rule::children);
        var allow = new Allow(!subjects("ALLOW", "ALL").isEmpty(), subjects("ALLOW", "DEPARTMENT"),
                children, subjects("ALLOW", "USER"), subjects("ALLOW", "ROLE"));
        var exclude = new Exclude(subjects("EXCLUDE", "DEPARTMENT"), subjects("EXCLUDE", "USER"));
        return new Item(row.getId().toString(), row.getKbKey(), row.getDatasetId(), row.getName(),
                row.getDescription(), row.getDocumentCount(), row.getSourceUpdatedAt(), row.getRefreshedAt(),
                row.getSourceStatus(), row.getRefreshFailed(), row.getEnabled(), status, row.getRevision(),
                allow, exclude, strings(skills));
    }
}
