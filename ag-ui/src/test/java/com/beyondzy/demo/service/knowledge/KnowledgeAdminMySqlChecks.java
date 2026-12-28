package com.beyondzy.demo.service.knowledge;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.beyondzy.demo.contract.knowledge.KnowledgeView.*;
import com.beyondzy.demo.exception.knowledge.KnowledgeException;
import com.beyondzy.demo.mapper.knowledge.*;
import com.beyondzy.demo.mcp.ragflow.RagflowDatasetCatalog;
import com.beyondzy.demo.mcp.ragflow.RagflowDatasetCatalog.Dataset;
import com.beyondzy.demo.service.knowledge.KnowledgeAdminService.Draft;
import com.beyondzy.demo.service.knowledge.impl.KnowledgeAdminServiceImpl;
import com.beyondzy.demo.service.knowledge.impl.KnowledgeSettings;
import com.beyondzy.demo.service.knowledge.impl.KnowledgeSourceServiceImpl;
import com.beyondzy.demo.service.permission.PermissionPolicyService;
import java.util.*;
import java.util.concurrent.*;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 在 V29 同一个隔离库中复用员工样本，真实 Mapper、事务与并发连接，目录使用合成数据。 */
final class KnowledgeAdminMySqlChecks {
    private static final Allow ALL = new Allow(true, List.of(), true, List.of(), List.of());
    private static final Allow NONE = new Allow(false, List.of(), true, List.of(), List.of());
    private static final Exclude EMPTY = new Exclude(List.of(), List.of());
    private static final List<String> SKILL = List.of("66");

    static void run(JdbcTemplate jdbc, SqlSessionTemplate session, PermissionPolicyService policy,
                    KnowledgeAccessService access) throws Exception {
        var catalog = mock(RagflowDatasetCatalog.class);
        var a = dataset("alpha");
        var b = dataset("beta");
        when(catalog.sourceKey()).thenReturn("admin-test");
        when(catalog.page("", 1, 20)).thenReturn(List.of(a, b));
        when(catalog.lookup(anySet())).thenAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            Set<String> ids = call.getArgument(0);
            var data = new HashMap<String, Dataset>();
            for (String id : ids) if (!id.equals("missing")) data.put(id, dataset(id));
            return data;
        });
        var admin = session.getMapper(KnowledgeAdminMapper.class);
        var audit = session.getMapper(KnowledgeOperationMapper.class);
        var bases = session.getMapper(KnowledgeBaseMapper.class);
        var settings = new KnowledgeSettings(session.getMapper(KnowledgeRuleMapper.class),
                session.getMapper(KnowledgeSkillMapper.class), admin, policy);
        var service = new KnowledgeAdminServiceImpl(bases, admin, audit, settings,
                new KnowledgeSourceServiceImpl(catalog, bases), access,
                new DataSourceTransactionManager(jdbc.getDataSource()));
        jdbc.update("""
                INSERT INTO app_user(id,name,phone,password_hash,gmt_create,gmt_modified,is_admin,must_change_password)
                VALUES (101,'管理员甲','admin-a','unused',NOW(),NOW(),1,0),
                       (102,'管理员乙','admin-b','unused',NOW(),NOW(),1,0)
                """);
        jdbc.update("""
                INSERT INTO agentscope_skills(id,name,description,skill_content,source,status,visible_scope)
                VALUES (66,'pricing','test','test','test','0','0')
                """);
        error(403, () -> service.adopt(1, List.of("alpha")));
        verify(catalog, never()).lookup(anySet());
        error(409, () -> service.adopt(101, List.of("alpha", "missing")));
        assertTrue(service.sources(101, "", 1, 20).items().stream().noneMatch(Source::adopted));

        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return service.adopt(101, List.of("beta", "alpha", "alpha"));
            });
            var second = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return service.adopt(102, List.of("alpha", "beta"));
            });
            var left = first.get(10, TimeUnit.SECONDS);
            var right = second.get(10, TimeUnit.SECONDS);
            assertEquals(2, left.size());
            assertEquals(2, right.size());
            for (int i = 0; i < 2; i++) {
                assertEquals(left.get(i).id(), right.get(i).id());
                assertEquals(Set.of("EXISTING", "CREATED"), Set.of(left.get(i).outcome(), right.get(i).outcome()));
            }
        }
        var result = service.list(101, "T4_", "PENDING", 1, 1);
        assertEquals(2, result.total());
        assertEquals(1, result.items().size());
        var beta = result.items().getFirst();
        var alpha = service.list(101, "T4_", "PENDING", 2, 1).items().getFirst();
        long id = Long.parseLong(alpha.id());
        long other = Long.parseLong(beta.id());
        assertEquals("alpha", alpha.datasetId());
        assertEquals(1, alpha.revision());
        assertTrue(alpha.skillIds().isEmpty());
        assertEquals(0, service.list(101, "%", "ALL", 1, 20).total());
        assertEquals(0, service.preview(101, id, draft(1, NONE, List.of())).total());
        error(400, () -> service.configure(101, id, new Draft(1L, ALL, EMPTY, null, null)));
        error(400, () -> service.configure(101, id, new Draft(1L, ALL, new Exclude(null, List.of()), SKILL, null)));
        error(400, () -> service.configure(101, id, new Draft(null, ALL, EMPTY, SKILL, null)));
        error(400, () -> service.configure(101, id, draft(1, ALL, List.of("777"))));
        error(400, () -> service.configure(101, id, new Draft(1L, ALL,
                new Exclude(List.of("999"), List.of("999")), List.of(), null)));
        assertEquals(1, audit.recent(id, 10).size());
        var grant = new Draft(1L, new Allow(false, List.of("20"), true, List.of("1"), List.of()),
                new Exclude(List.of(), List.of("3")), SKILL, null);
        var preview = service.preview(101, id, grant);
        assertEquals(2, preview.total());
        assertTrue(preview.invalidTargets().isEmpty());
        assertEquals(1, service.detail(101, id).item().revision());
        var configured = service.configure(101, id, grant).item();
        assertEquals(2, configured.revision());
        assertEquals("ENABLED", configured.status());
        assertEquals(grant.allow(), configured.allow());
        assertEquals(grant.exclude(), configured.exclude());
        assertEquals(1, service.list(101, alpha.kbKey(), "ENABLED", 1, 20).total());
        assertEquals("EXISTING", service.adopt(102, List.of("alpha")).getFirst().outcome());
        error(409, () -> service.configure(102, id, grant));
        assertEquals(2, service.enabled(101, id, 2L, true).item().revision());
        assertEquals(3, service.enabled(101, id, 2L, false).item().revision());
        assertEquals(3, service.enabled(101, id, 3L, false).item().revision());
        error(409, () -> service.enabled(101, id, 2L, true));
        assertEquals(3, audit.recent(id, 10).size());
        assertEquals(SKILL, service.list(101, "T4_", "DISABLED", 1, 20).items().getFirst().skillIds());
        assertTrue(service.sources(101, "", 1, 20).items().stream().allMatch(Source::adopted));
        assertEquals(grant.allow(), service.enabled(101, id, 3L, true).item().allow());

        // 已有的失效对象仍可见，修改其他规则时不能把原有排除项静默丢弃。
        jdbc.update("UPDATE app_user SET local_disabled='1' WHERE id=3");
        jdbc.update("UPDATE agentscope_skills SET status='1' WHERE id=66");
        assertEquals(2, service.detail(101, id).invalidTargets().size());
        error(400, () -> service.configure(101, other, draft(1, ALL, SKILL)));
        var updated = service.configure(101, id, new Draft(4L, ALL, grant.exclude(), SKILL, null));
        assertEquals(grant.exclude(), updated.item().exclude());
        assertEquals(5, updated.item().revision());
        jdbc.update("UPDATE app_user SET local_disabled='0' WHERE id=3");
        jdbc.update("UPDATE agentscope_skills SET status='0' WHERE id=66");
        service.configure(101, other, draft(1, ALL, SKILL));
        assertTrue(service.preview(101, id, draft(5, NONE, List.of())).lastUnbindSkillIds().isEmpty());

        // 强制在主记录和关系写入后触发审计 SQL 失败，检查原子性。
        jdbc.execute("""
                CREATE TRIGGER fail_audit BEFORE INSERT ON ai_knowledge_operation FOR EACH ROW
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='synthetic audit rejection'
                """);
        try {
            var failure = assertThrows(DataAccessException.class, () -> service.configure(101, id, draft(5, NONE, List.of())));
            assertTrue(failure.getMostSpecificCause().getMessage().contains("synthetic audit rejection"));
            assertThrows(DataAccessException.class, () -> service.adopt(101, List.of("gamma", "delta")));
        } finally {
            jdbc.execute("DROP TRIGGER fail_audit");
        }
        assertEquals(updated.item(), service.detail(101, id).item());
        assertEquals(2, service.list(101, "T4_", "ALL", 1, 20).total());

        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var left = pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return attempt(() -> service.configure(101, id, draft(5, NONE, List.of())));
            });
            var right = pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return attempt(() -> service.withdraw(102, other, 2L, List.of()));
            });
            assertEquals(Set.of(200, 409), Set.of(left.get(10, TimeUnit.SECONDS), right.get(10, TimeUnit.SECONDS)));
        }
        var remaining = session.getMapper(KnowledgeSkillMapper.class).bySkills(List.of(66L));
        assertEquals(1, remaining.size());
        long last = remaining.getFirst().getKnowledgeBaseId();
        var prior = service.detail(101, last).item();
        assertEquals(SKILL, service.preview(101, last, draft(prior.revision(), NONE, List.of())).lastUnbindSkillIds());
        error(409, () -> service.withdraw(101, last, prior.revision(), List.of("123")));
        var removed = service.withdraw(101, last, prior.revision(), SKILL);
        assertEquals(SKILL, removed.removedSkillIds());
        assertEquals(SKILL, removed.lastUnbindSkillIds());
        assertTrue(removed.removedRules() > 0);
        error(404, () -> service.detail(101, last));
        var operation = audit.recent(last, 1).getFirst();
        assertEquals("WITHDRAW", operation.getOperationType());
        assertTrue(operation.getChangesJson().contains("lastUnbindSkillIds"));
        assertTrue(operation.getChangesJson().contains("66"));
        assertFalse(operation.getChangesJson().contains("T4_"));
        assertFalse(operation.getChangesJson().contains("private-description"));
        assertTrue(service.sources(101, "", 1, 20).items().stream()
                .anyMatch(s -> prior.datasetId().equals(s.datasetId()) && !s.adopted()));
        var reused = service.adopt(102, List.of(prior.datasetId())).getFirst();
        assertEquals("REUSED", reused.outcome());
        assertEquals(prior.id(), reused.id());
        assertEquals(prior.kbKey(), reused.kbKey());
        var clean = service.detail(102, last).item();
        assertEquals(prior.revision() + 2, clean.revision());
        assertEquals("PENDING", clean.status());
        assertEquals(NONE, clean.allow());
        assertEquals(EMPTY, clean.exclude());
        assertTrue(clean.skillIds().isEmpty());
        assertEquals(clean.revision(), audit.recent(last, 100).size());
        assertEquals("READOPT", audit.recent(last, 1).getFirst().getOperationType());

        var rebound = service.configure(102, last, draft(clean.revision(), ALL, SKILL)).item();
        var offline = new KnowledgeAdminServiceImpl(bases, admin, audit, settings,
                new KnowledgeSourceServiceImpl(RagflowDatasetCatalog.unconfigured(), bases), access,
                new DataSourceTransactionManager(jdbc.getDataSource()));
        var stale = offline.list(102, clean.kbKey(), "ALL", 1, 10).items().getFirst();
        assertTrue(stale.refreshFailed());
        assertEquals(rebound.name(), stale.name());
        assertEquals(rebound.refreshedAt(), stale.refreshedAt());
        assertEquals(rebound.revision(), stale.revision());
        assertEquals(SKILL, stale.skillIds());
        assertEquals(ALL, stale.allow());
        assertFalse(service.list(102, clean.kbKey(), "ALL", 1, 10).items().getFirst().refreshFailed());
        error(409, () -> service.configure(102, last, draft(rebound.revision(), NONE, List.of())));
        var cleared = service.configure(102, last,
                new Draft(rebound.revision(), NONE, EMPTY, List.of(), SKILL)).item();
        assertEquals("PENDING", cleared.status());
        assertEquals(NONE, cleared.allow());
        assertTrue(cleared.skillIds().isEmpty());
        assertEquals(cleared, service.detail(102, last).item());
        assertEquals(cleared, service.configure(102, last, draft(cleared.revision(), NONE, List.of())).item());
        assertEquals(cleared.revision(), audit.recent(last, 100).size());
    }

    private static Dataset dataset(String id) {
        return new Dataset("admin-test", "test-org", id, "T4_" + id, "private-description", 3L, null);
    }

    private static Draft draft(long revision, Allow allow, List<String> skills) {
        return new Draft(revision, allow, EMPTY, skills, List.of());
    }

    private static int attempt(Runnable action) {
        try {
            action.run();
            return 200;
        } catch (KnowledgeException failure) {
            return failure.status();
        }
    }

    private static void error(int expected, Runnable action) {
        assertEquals(expected, assertThrows(KnowledgeException.class, action::run).status());
    }
}
