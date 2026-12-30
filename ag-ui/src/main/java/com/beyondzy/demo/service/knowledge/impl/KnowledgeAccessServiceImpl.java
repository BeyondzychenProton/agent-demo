package com.beyondzy.demo.service.knowledge.impl;

import com.beyondzy.demo.domain.knowledge.KnowledgeRuleBean;
import com.beyondzy.demo.domain.knowledge.KnowledgeSkillBean;
import com.beyondzy.demo.domain.skill.SkillBean;
import com.beyondzy.demo.enums.agent.AgentIdentifier;
import com.beyondzy.demo.mapper.knowledge.KnowledgeAccessMapper;
import com.beyondzy.demo.mapper.knowledge.KnowledgeAccessMapper.Candidate;
import com.beyondzy.demo.mapper.knowledge.KnowledgeAccessMapper.Department;
import com.beyondzy.demo.mapper.knowledge.KnowledgeRuleMapper;
import com.beyondzy.demo.mapper.knowledge.KnowledgeSkillMapper;
import com.beyondzy.demo.mapper.skill.AgentSkillMapper;
import com.beyondzy.demo.mcp.ragflow.RagflowDatasetCatalog;
import com.beyondzy.demo.service.knowledge.KnowledgeAccessService;
import com.beyondzy.demo.service.permission.PermissionPolicyService;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** 每次调用从主库取一致的权限快照，结束读事务后再核实源库身份。 */
@Service
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class KnowledgeAccessServiceImpl implements KnowledgeAccessService {
    private final KnowledgeAccessMapper access;
    private final KnowledgeRuleMapper rules;
    private final KnowledgeSkillMapper bindings;
    private final AgentSkillMapper agentSkills;
    private final PermissionPolicyService permissions;
    private final RagflowDatasetCatalog catalog;
    private final TransactionTemplate read;

    public KnowledgeAccessServiceImpl(KnowledgeAccessMapper access, KnowledgeRuleMapper rules,
            KnowledgeSkillMapper bindings, AgentSkillMapper agentSkills, PermissionPolicyService permissions,
            RagflowDatasetCatalog catalog, PlatformTransactionManager transactions) {
        this.access = access;
        this.rules = rules;
        this.bindings = bindings;
        this.agentSkills = agentSkills;
        this.permissions = permissions;
        this.catalog = catalog;
        read = new TransactionTemplate(transactions);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Preview preview(Collection<KnowledgeRuleBean> draft) {
        var audience = new KnowledgeAudience(draft);
        return read.execute(tx -> {
            var departments = departments();
            var paths = new HashMap<Long, KnowledgeAudience.DepartmentPath>();
            var counts = new TreeMap<Long, Integer>();
            for (var employee : access.employees(null)) {
                long id = employee.departmentId();
                var path = paths.computeIfAbsent(id, key -> KnowledgeAudience.ancestry(key, departments));
                if (audience.allows(employee, path)) counts.merge(departments.containsKey(id) ? id : 0L, 1, Integer::sum);
            }
            var distribution = counts.entrySet().stream().map(entry -> new DepartmentCount(
                    entry.getKey(), entry.getKey() == 0 ? "未关联部门" : departments.get(entry.getKey()).name(),
                    entry.getValue())).toList();
            return new Preview(audience.hasAllow(), counts.values().stream().mapToInt(Integer::intValue).sum(),
                    distribution);
        });
    }

    private Map<Long, Department> departments() {
        return access.departments().stream().collect(Collectors.toMap(Department::sourceId, Function.identity()));
    }

    @Override
    public List<Target> accessible(long userId) {
        return resolve(userId, null, null);
    }

    @Override
    public boolean canRead(long userId, long baseId) {
        return baseId > 0 && !resolve(userId, null, baseId).isEmpty();
    }

    @Override
    public List<Target> forSkill(long userId, long skillId) {
        if (skillId <= 0) throw new IllegalArgumentException("无效的 Skill 标识");
        return resolve(userId, skillId, null);
    }

    private List<Target> resolve(long userId, Long skillId, Long baseId) {
        return resolve(userId, skillId, baseId, AgentIdentifier.SESSION_CHAT.code(), Set.of());
    }

    @Override
    public List<Target> forAgent(long userId, String agentId, Long skillId, Set<Long> defaults) {
        return resolve(userId, skillId, null, agentId, defaults);
    }

    private List<Target> resolve(long userId, Long skillId, Long baseId, String agentId, Set<Long> defaults) {
        if (userId <= 0) return List.of();
        var local = read.execute(tx -> candidates(userId, skillId, baseId, agentId, defaults));
        if (local.isEmpty()) return List.of();

        // 更换凭据后同一目录可能属于不同租户。只核验已授权的候选，目录异常直接中止。
        var ids = local.stream().map(Candidate::datasetId).collect(Collectors.toSet());
        var current = catalog.lookup(ids);
        var verified = new HashSet<Candidate>();
        for (var row : local) {
            var remote = current.get(row.datasetId());
            if (remote != null && row.sourceKey().equals(remote.sourceKey())
                    && row.tenantId().equals(remote.tenantId()) && row.datasetId().equals(remote.datasetId())) {
                verified.add(row);
            }
        }
        if (verified.isEmpty()) return List.of();

        // 目录请求可能耗时。按完整库身份取前后交集，既去掉期间撤权的库，也不引入未经核验的新库。
        var latest = read.execute(tx -> candidates(userId, skillId, baseId, agentId, defaults));
        return latest.stream().filter(verified::contains)
                .map(row -> new Target(row.id(), row.sourceKey(), row.tenantId(), row.datasetId())).toList();
    }

    private List<Candidate> candidates(long userId, Long skillId, Long baseId, String agentId, Set<Long> defaults) {
        var employees = access.employees(userId);
        if (employees.isEmpty()) return List.of();
        var employee = employees.getFirst();
        var path = KnowledgeAudience.ancestry(employee.departmentId(), departments());

        // 先读全量绑定，再过滤停用、未授权和无效来源。仅原始绑定为空时允许普通范围。
        Set<Long> explicit = skillId == null ? Set.of() : boundBases(userId, skillId, agentId);
        Set<Long> bound = explicit.isEmpty() ? defaults : explicit;
        var bases = access.candidates(catalog.sourceKey(), baseId).stream()
                .filter(row -> bound.isEmpty() || bound.contains(row.id())).toList();
        if (bases.isEmpty()) return List.of();
        var byBase = rules.byBases(bases.stream().map(Candidate::id).toList()).stream()
                .collect(Collectors.groupingBy(KnowledgeRuleBean::getKnowledgeBaseId));
        return bases.stream().filter(row -> new KnowledgeAudience(byBase.getOrDefault(row.id(), List.of()))
                .allows(employee, path)).toList();
    }

    @Override
    public Set<Long> availableSkills(long userId, Collection<Long> candidates) {
        return availableSkills(userId, AgentIdentifier.SESSION_CHAT.code(), candidates);
    }

    @Override
    public Set<Long> availableSkills(long userId, String agentId, Collection<Long> candidates) {
        if (userId <= 0 || candidates.isEmpty()) return Set.of();
        return read.execute(tx -> allowedSkills(userId, Set.copyOf(candidates), agentId));
    }

    private Set<Long> allowedSkills(long userId, Set<Long> candidates, String agentId) {
        var policy = permissions.readView(userId);
        return agentSkills.listBound(agentId).stream()
                .filter(row -> candidates.contains(row.getId()) && SkillBean.STATUS_ENABLED.equals(row.getStatus()))
                .filter(row -> policy.visibleTo(userId, row) && policy.granted(userId, row))
                .map(SkillBean::getId).collect(Collectors.toUnmodifiableSet());
    }

    private Set<Long> boundBases(long userId, long skillId, String agentId) {
        if (!allowedSkills(userId, Set.of(skillId), agentId).contains(skillId))
            throw new IllegalStateException("当前账号无权使用此 Skill");
        return bindings.bySkills(List.of(skillId)).stream()
                .map(KnowledgeSkillBean::getKnowledgeBaseId).collect(Collectors.toUnmodifiableSet());
    }
}
