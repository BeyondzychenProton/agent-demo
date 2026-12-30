package com.beyondzy.demo.service.knowledge;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.beyondzy.demo.domain.knowledge.KnowledgeRuleBean;
import com.beyondzy.demo.domain.knowledge.KnowledgeSkillBean;
import com.beyondzy.demo.domain.skill.SkillBean;
import com.beyondzy.demo.mapper.knowledge.KnowledgeAccessMapper;
import com.beyondzy.demo.mapper.knowledge.KnowledgeAccessMapper.*;
import com.beyondzy.demo.mapper.knowledge.KnowledgeRuleMapper;
import com.beyondzy.demo.mapper.knowledge.KnowledgeSkillMapper;
import com.beyondzy.demo.mapper.skill.AgentSkillMapper;
import com.beyondzy.demo.mcp.ragflow.RagflowDatasetCatalog;
import com.beyondzy.demo.mcp.ragflow.RagflowDatasetCatalog.Dataset;
import com.beyondzy.demo.service.knowledge.KnowledgeAccessService.*;
import com.beyondzy.demo.service.knowledge.impl.KnowledgeAccessServiceImpl;
import com.beyondzy.demo.service.permission.PermissionPolicyService;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class KnowledgeAccessServiceTest {
    private final KnowledgeAccessMapper access = mock(KnowledgeAccessMapper.class);
    private final KnowledgeRuleMapper rules = mock(KnowledgeRuleMapper.class);
    private final KnowledgeSkillMapper bindings = mock(KnowledgeSkillMapper.class);
    private final AgentSkillMapper skills = mock(AgentSkillMapper.class);
    private final PermissionPolicyService permissions = mock(PermissionPolicyService.class);
    private final PermissionPolicyService.View policy = mock(PermissionPolicyService.View.class);
    private final RagflowDatasetCatalog catalog = mock(RagflowDatasetCatalog.class);
    private final KnowledgeAccessService service = new KnowledgeAccessServiceImpl(access, rules, bindings,
            skills, permissions, catalog, new DataSourceTransactionManager(new DriverManagerDataSource(
                    "jdbc:h2:mem:knowledge_access", "sa", "")));
    private final Employee employee = new Employee(11, 0, 2);
    private final Candidate product = new Candidate(1, "source", "tenant", "product");
    private final Candidate policyBase = new Candidate(2, "source", "tenant", "policy");

    @BeforeEach
    void prepare() {
        when(access.employees(11L)).thenReturn(List.of(employee));
        when(access.departments()).thenReturn(List.of(new Department(1, null, "总部"),
                new Department(2, 1L, "市场"), new Department(3, 2L, "推广")));
        when(access.candidates("source", null)).thenReturn(List.of(product, policyBase));
        when(rules.byBases(anyList())).thenReturn(List.of(rule(1, "ALLOW", "DEPARTMENT", "1", true),
                rule(2, "ALLOW", "ALL", "", false)));
        var skill = new SkillBean();
        skill.setId(9L);
        skill.setStatus(SkillBean.STATUS_ENABLED);
        when(skills.listBound("session-chat")).thenReturn(List.of(skill));
        when(permissions.readView(11)).thenReturn(policy);
        when(policy.visibleTo(11, skill)).thenReturn(true);
        when(policy.granted(11, skill)).thenReturn(true);
        when(catalog.sourceKey()).thenReturn("source");
        when(catalog.lookup(anySet())).thenAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            Set<String> ids = call.getArgument(0);
            var found = new HashMap<String, Dataset>();
            ids.forEach(id -> found.put(id, new Dataset("source", "tenant", id, id, null, 1L, null)));
            return found;
        });
    }

    @Test
    void previewDeduplicatesAndExclusionsOverrideDirectGrants() {
        when(access.employees(null)).thenReturn(List.of(employee, new Employee(12, 0, 3),
                new Employee(13, 1, 1), new Employee(14, 0, 1)));
        var draft = new ArrayList<>(List.of(rule(1, "ALLOW", "DEPARTMENT", "1", false),
                rule(1, "ALLOW", "USER", "12", false)));
        assertEquals(3, service.preview(draft).total());
        draft.add(rule(1, "ALLOW", "ROLE", "0", false));
        draft.add(rule(1, "ALLOW", "DEPARTMENT", "2", true));
        assertEquals(4, service.preview(draft).total());
        draft.add(rule(1, "EXCLUDE", "DEPARTMENT", "2", true));
        draft.add(rule(1, "EXCLUDE", "USER", "14", false));
        assertEquals(new Preview(true, 1, List.of(new DepartmentCount(1, "总部", 1))), service.preview(draft));
        assertEquals(new Preview(false, 0, List.of()), service.preview(List.of()));
        assertEquals(new Preview(true, 0, List.of()), service.preview(List.of(rule(1, "ALLOW", "USER", "99", false))));
        verifyNoInteractions(catalog, bindings);
    }

    @Test
    void specialistUsesOwnBindingsAndExplicitEmptyIntersectionNeverFallsBack() {
        assertEquals(List.of("product"), ids(service.forAgent(11,"meeting",null,Set.of(1L))));
        assertThrows(IllegalStateException.class, () -> service.forAgent(11,"meeting",9L,Set.of(1L)));
        var assigned = skills.listBound("session-chat");
        when(skills.listBound("meeting")).thenReturn(assigned);
        assertEquals(List.of("product"), ids(service.forAgent(11,"meeting",9L,Set.of(1L))));
        when(bindings.bySkills(List.of(9L))).thenReturn(List.of(binding(2)));
        assertEquals(List.of("policy"), ids(service.forAgent(11,"meeting",9L,Set.of(1L))));
        when(bindings.bySkills(List.of(9L))).thenReturn(List.of(binding(3)));
        assertTrue(service.forAgent(11,"meeting",9L,Set.of(1L)).isEmpty());
    }

    @Test
    void skillCanOnlyNarrowCurrentUserAccess() {
        assertEquals(List.of("product", "policy"), ids(service.accessible(11)));
        assertEquals(List.of("product", "policy"), ids(service.forSkill(11, 9)));
        when(bindings.bySkills(List.of(9L))).thenReturn(List.of(binding(1), binding(3)));
        assertEquals(List.of("product"), ids(service.forSkill(11, 9)));
        when(access.candidates("source", null)).thenReturn(List.of(policyBase));
        assertTrue(service.forSkill(11, 9).isEmpty());
        verify(catalog, times(3)).lookup(anySet());
        when(bindings.bySkills(List.of(9L))).thenReturn(List.of());
        assertEquals(List.of("policy"), ids(service.forSkill(11, 9)));
    }

    @Test
    void deniedOrUnconfiguredBindingNeverFallsBack() {
        when(bindings.bySkills(List.of(9L))).thenReturn(List.of(binding(1)));
        when(rules.byBases(List.of(1L))).thenReturn(List.of(rule(1, "ALLOW", "ROLE", "1", false)));
        assertTrue(service.forSkill(11, 9).isEmpty());
        when(rules.byBases(List.of(1L))).thenReturn(List.of());
        assertTrue(service.forSkill(11, 9).isEmpty());
        verify(catalog, never()).lookup(anySet());
    }

    @Test
    void revokedInvisibleOrUnknownSkillIsRejectedEvenIfUnbound() {
        assertEquals(java.util.Set.of(9L), service.availableSkills(11, List.of(7L, 9L)));
        assertThrows(IllegalStateException.class, () -> service.forSkill(11, 7));
        when(policy.granted(eq(11L), any())).thenReturn(false);
        assertTrue(service.availableSkills(11, List.of(9L)).isEmpty());
        assertThrows(IllegalStateException.class, () -> service.forSkill(11, 9));
        when(policy.granted(eq(11L), any())).thenReturn(true);
        when(policy.visibleTo(eq(11L), any())).thenReturn(false);
        assertThrows(IllegalStateException.class, () -> service.forSkill(11, 9));
        verifyNoInteractions(bindings, catalog);
    }

    @Test
    void missingDepartmentsDoNotBlockIndependentGrants() {
        when(access.employees(null)).thenReturn(List.of(employee, new Employee(12, 1, 0)));
        when(access.departments()).thenReturn(List.of(new Department(2, 99L, "市场")));
        assertEquals(List.of("policy"), ids(service.accessible(11)));
        assertEquals(2, service.preview(List.of(rule(1, "ALLOW", "ALL", "", false))).total());
        when(access.departments()).thenReturn(List.of());
        assertEquals(new Preview(true, 1, List.of(new DepartmentCount(0, "未关联部门", 1))),
                service.preview(List.of(rule(1, "ALLOW", "USER", "11", false))));
        assertEquals(List.of("policy"), ids(service.accessible(11)));
        assertEquals(1, service.preview(List.of(rule(1, "ALLOW", "ROLE", "1", false))).total());
        assertEquals(0, service.preview(List.of(rule(1, "ALLOW", "ALL", "", false),
                rule(1, "EXCLUDE", "USER", "11", false), rule(1, "EXCLUDE", "USER", "12", false))).total());
    }

    @Test
    void incompleteOrCyclicAncestryCannotBypassExclusion() {
        when(rules.byBases(anyList())).thenReturn(List.of(rule(1, "ALLOW", "ALL", "", false),
                rule(1, "EXCLUDE", "DEPARTMENT", "3", true)));
        when(access.departments()).thenReturn(List.of(new Department(2, 1L, "市场")));
        assertTrue(service.accessible(11).isEmpty());
        when(access.departments()).thenReturn(List.of(new Department(2, 2L, "市场")));
        assertTrue(service.accessible(11).isEmpty());
        // 读取本地来源标识以加载授权规则，但不能向 RAGFlow 查询被排除的库。
        verify(catalog, never()).lookup(anySet());
    }

    @Test
    void failuresAndMalformedExclusionsCannotBecomeEmptyRules() {
        when(bindings.bySkills(anyList())).thenThrow(new IllegalStateException());
        assertThrows(IllegalStateException.class, () -> service.forSkill(11, 9));
        when(rules.byBases(anyList())).thenReturn(List.of(rule(1, "ALLOW", "ALL", "", false),
                rule(1, "EXCLUDE", "USER", "broken", false)));
        assertThrows(IllegalArgumentException.class, () -> service.accessible(11));
        when(access.departments()).thenThrow(new IllegalStateException());
        assertThrows(IllegalStateException.class, () -> service.accessible(11));
        assertThrows(IllegalStateException.class, () -> service.preview(List.of()));
        verify(catalog, never()).lookup(anySet());
    }

    @Test
    void revocationDuringCatalogLookupCannotReturnOldTargetsOrAddNewOnes() {
        when(bindings.bySkills(List.of(9L))).thenReturn(List.of(binding(1)));
        doAnswer(call -> {
            // 模拟目录请求在途时管理员把报价 Skill 从产品库换绑到制度库。
            when(bindings.bySkills(List.of(9L))).thenReturn(List.of(binding(2)));
            return Map.of("product", new Dataset("source", "tenant", "product", "", null, 1L, null));
        }).when(catalog).lookup(Set.of("product"));
        assertTrue(service.forSkill(11, 9).isEmpty());
        assertEquals(List.of("policy"), ids(service.forSkill(11, 9)));
    }

    @Test
    void verifySourceAndTenantAfterTransactionAndNeverUseStaleMetadata() {
        when(access.candidates("source", 1L)).thenReturn(List.of(product));
        doReturn(Map.of("product", new Dataset("source", "other", "product", "", null, 1L, null)),
                Map.of(), Map.of("product", new Dataset("other", "tenant", "product", "", null, 1L, null)))
                .when(catalog).lookup(Set.of("product"));
        assertFalse(service.canRead(11, 1));
        assertFalse(service.canRead(11, 1));
        assertFalse(service.canRead(11, 1));
        doThrow(new IllegalStateException()).when(catalog).lookup(anySet());
        assertThrows(IllegalStateException.class, () -> service.accessible(11));
    }

    private static List<String> ids(List<Target> targets) {
        return targets.stream().map(Target::datasetId).toList();
    }

    private static KnowledgeSkillBean binding(long baseId) {
        var binding = new KnowledgeSkillBean();
        binding.setSkillId(9L);
        binding.setKnowledgeBaseId(baseId);
        return binding;
    }

    private static KnowledgeRuleBean rule(long baseId, String effect, String type, String id, boolean children) {
        var rule = new KnowledgeRuleBean();
        rule.setKnowledgeBaseId(baseId);
        rule.setEffect(effect);
        rule.setSubjectType(type);
        rule.setSubjectId(id);
        rule.setIncludeChildren(children);
        return rule;
    }
}
