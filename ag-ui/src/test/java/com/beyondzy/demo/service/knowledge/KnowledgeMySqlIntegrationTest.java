package com.beyondzy.demo.service.knowledge;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.baomidou.mybatisplus.core.*;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.beyondzy.demo.config.mybatis.MybatisPlusMetaObjectHandler;
import com.beyondzy.demo.domain.knowledge.*;
import com.beyondzy.demo.domain.knowledge.KnowledgeSnapshot.Status;
import com.beyondzy.demo.mapper.knowledge.*;
import com.beyondzy.demo.mapper.directory.DirectoryDepartmentMapper;
import com.beyondzy.demo.mapper.directory.DirectoryUserMapper;
import com.beyondzy.demo.mapper.permission.PermissionRuleMapper;
import com.beyondzy.demo.mapper.permission.PermissionUserMapper;
import com.beyondzy.demo.mapper.skill.AgentSkillMapper;
import com.beyondzy.demo.mapper.user.UserMapper;
import com.beyondzy.demo.mcp.ragflow.RagflowDatasetCatalog;
import com.beyondzy.demo.service.knowledge.impl.KnowledgeAccessServiceImpl;
import com.beyondzy.demo.service.permission.impl.PermissionPolicyServiceImpl;
import com.beyondzy.demo.support.DbTimes;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.plugin.*;
import org.apache.ibatis.session.LocalCacheScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

/** 只接受显式指定的 knowledge_test_* 空库，禁止从应用配置取连接，禁止清库。 */
@EnabledIfEnvironmentVariable(named = "KNOWLEDGE_TEST_MYSQL_URL", matches = ".+")
class KnowledgeMySqlIntegrationTest {
    @Test
    void upgradeDeduplicationAndConcurrentSnapshots() throws Exception {
        var ds = new DriverManagerDataSource(System.getenv("KNOWLEDGE_TEST_MYSQL_URL"),
                System.getenv("KNOWLEDGE_TEST_MYSQL_USER"), System.getenv("KNOWLEDGE_TEST_MYSQL_PASSWORD"));
        var jdbc = new JdbcTemplate(ds);
        assertTrue(jdbc.queryForObject("SELECT DATABASE()", String.class).matches("knowledge_test_[a-zA-Z0-9_]+"));
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()", Integer.class));
        var scripts = new TreeMap<Integer, Path>();
        try (var paths = Files.list(Path.of("src/main/resources/db/mysql"))) {
            paths.filter(p -> p.getFileName().toString().matches("V[0-9]+__.*[.]sql")).forEach(p -> {
                int version = Integer.parseInt(p.getFileName().toString().split("__")[0].substring(1));
                assertNull(scripts.put(version, p));
            });
        }
        for (var script : scripts.headMap(29).values()) migrate(ds, script);
        jdbc.update("INSERT INTO auth_login_attempt VALUES (?, '[]', NULL, NOW())", "a".repeat(64));
        migrate(ds, scripts.get(29));
        for (var suffix : List.of("base", "rule", "skill", "operation"))
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ai_knowledge_" + suffix, Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM auth_login_attempt", Integer.class));
        assertEquals("skill_id,knowledge_base_id", jdbc.queryForObject("""
                SELECT GROUP_CONCAT(column_name ORDER BY seq_in_index)
                FROM information_schema.statistics WHERE table_schema=DATABASE()
                AND table_name='ai_knowledge_skill' AND index_name='idx_skill_kb'
                """, String.class));

        var config = new MybatisConfiguration(new Environment("knowledge", new SpringManagedTransactionFactory(), ds));
        var global = new GlobalConfig();
        global.setBanner(false);
        global.setDbConfig(new GlobalConfig.DbConfig());
        global.setMetaObjectHandler(new MybatisPlusMetaObjectHandler());
        GlobalConfigUtils.setGlobalConfig(config, global);
        config.setMapUnderscoreToCamelCase(true);
        config.setLocalCacheScope(LocalCacheScope.STATEMENT);
        config.addMappers("com.beyondzy.demo.mapper.knowledge");
        for (var type : List.of(AgentSkillMapper.class, PermissionUserMapper.class, PermissionRuleMapper.class,
                UserMapper.class, DirectoryUserMapper.class, DirectoryDepartmentMapper.class)) config.addMapper(type);
        var queries = new QueryCount();
        config.addInterceptor(queries);
        config.addInterceptor(com.beyondzy.demo.config.mybatis.MybatisPages.interceptor());
        var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
        var bases = session.getMapper(KnowledgeBaseMapper.class);
        var rules = session.getMapper(KnowledgeRuleMapper.class);
        var bindings = session.getMapper(KnowledgeSkillMapper.class);
        var audit = session.getMapper(KnowledgeOperationMapper.class);

        var a = base("a", "source", "tenant", "A");
        var b = base("b", "source", "tenant", "B");
        bases.insert(a);
        bases.insert(b);
        assertThrows(DuplicateKeyException.class, () -> bases.insert(base("other", "source", "tenant", "A")));
        assertThrows(DuplicateKeyException.class, () -> bases.insert(base("a", "other", "tenant", "C")));
        bases.insert(base("c", "other", "tenant", "A"));
        bases.insert(base("d", "source", "other", "A"));
        assertEquals(2, bases.bySource("source", "tenant", List.of("A", "B")).size());
        assertTrue(bases.adoptedByIds(List.of()).isEmpty());
        assertTrue(bases.selectById(a.getId()).getAdopted());

        var all = new KnowledgeRuleBean();
        all.setKnowledgeBaseId(a.getId());
        all.setEffect("ALLOW");
        all.setSubjectType("ALL");
        rules.insert(all);
        all.setId(null);
        assertThrows(DuplicateKeyException.class, () -> rules.insert(all));
        var invalid = assertThrows(UncategorizedSQLException.class, () -> jdbc.update("""
                INSERT INTO ai_knowledge_rule(knowledge_base_id,effect,subject_type,subject_id)
                VALUES (?,'EXCLUDE','DEPARTMENT','123')
                """, a.getId()));
        assertEquals(3819, invalid.getSQLException().getErrorCode());
        assertTrue(invalid.getSQLException().getMessage().contains("ck_knowledge_children"));
        assertFalse(rules.byBases(List.of(a.getId())).getFirst().getIncludeChildren());
        var binding = new KnowledgeSkillBean();
        binding.setKnowledgeBaseId(a.getId());
        binding.setSkillId(7L);
        bindings.insert(binding);
        binding.setId(null);
        assertThrows(DuplicateKeyException.class, () -> bindings.insert(binding));
        jdbc.update("UPDATE ai_knowledge_base SET is_enabled=0,revision=2 WHERE id=?", a.getId());
        assertEquals(1, bindings.bySkills(List.of(7L)).size());
        assertEquals(1, bindings.byBases(List.of(a.getId(), b.getId())).size());
        var operation = new KnowledgeOperationBean();
        operation.setActorId(1L);
        operation.setKnowledgeBaseId(a.getId());
        operation.setOperationType("DISABLE");
        operation.setRevision(2L);
        operation.setChangesJson("{}");
        audit.append(operation);
        assertThrows(DuplicateKeyException.class, () -> audit.append(operation));
        assertEquals("DISABLE", audit.recent(a.getId(), 1).getFirst().getOperationType());

        var at = DbTimes.ofEpochMilli(1798000000123L);
        assertEquals(0, bases.refreshSnapshots(List.of(snapshot(a, 0, 1, Status.AVAILABLE, "过期", at)), at));
        assertEquals(2, bases.refreshSnapshots(List.of(snapshot(a, 0, 2, Status.AVAILABLE, "新名字", at),
                snapshot(b, 0, 1, Status.UNAVAILABLE, null, null)), at));
        var actual = bases.selectById(a.getId());
        assertEquals("新名字", actual.getName());
        assertEquals(8L, actual.getDocumentCount());
        assertEquals(at, actual.getSourceUpdatedAt());
        assertEquals(2L, actual.getRevision());
        assertFalse(actual.getEnabled());
        assertEquals("UNAVAILABLE", bases.selectById(b.getId()).getSourceStatus());
        assertEquals(2, bases.refreshSnapshots(List.of(snapshot(a, 1, 2, Status.FAILED, null, null),
                snapshot(b, 1, 1, Status.FAILED, null, null)), at.plusSeconds(1)));
        assertTrue(bases.selectById(a.getId()).getRefreshFailed());
        assertEquals(at, bases.selectById(a.getId()).getRefreshedAt());
        assertEquals("UNAVAILABLE", bases.selectById(b.getId()).getSourceStatus());

        // 两个独立连接从同一个快照版本刷新，仅一个请求可写入。
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> update = () -> {
                barrier.await(5, TimeUnit.SECONDS);
                return bases.refreshSnapshots(List.of(snapshot(a, 2, 2, Status.AVAILABLE, "并发", at)), at);
            };
            var first = pool.submit(update);
            var second = pool.submit(update);
            assertEquals(1, first.get(10, TimeUnit.SECONDS) + second.get(10, TimeUnit.SECONDS));
        }
        migrate(ds, scripts.get(29));
        var after = bases.selectById(a.getId());
        assertEquals(3L, after.getSnapshotVersion());
        assertFalse(after.getRefreshFailed());
        assertFalse(after.getEnabled());
        assertEquals(1, rules.byBases(List.of(a.getId())).size());
        assertEquals(1, audit.recent(a.getId(), 10).size());
        checkEmployeeAccess(ds, jdbc, session, queries);
    }

    @Intercepts(@Signature(type = StatementHandler.class, method = "prepare",
            args = {java.sql.Connection.class, Integer.class}))
    static class QueryCount implements Interceptor {
        int count;

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            if (TransactionSynchronizationManager.isCurrentTransactionReadOnly()) count++;
            return invocation.proceed();
        }
    }

    private static void checkEmployeeAccess(DriverManagerDataSource ds, JdbcTemplate jdbc,
            SqlSessionTemplate session, QueryCount queries) throws Exception {
        var policy = new PermissionPolicyServiceImpl(session.getMapper(PermissionUserMapper.class),
                session.getMapper(PermissionRuleMapper.class), session.getMapper(UserMapper.class),
                session.getMapper(DirectoryUserMapper.class), session.getMapper(DirectoryDepartmentMapper.class));
        var catalog = mock(RagflowDatasetCatalog.class);
        when(catalog.sourceKey()).thenReturn("acl");
        when(catalog.lookup(anySet())).thenAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            Set<String> ids = call.getArgument(0);
            var rows = new HashMap<String, RagflowDatasetCatalog.Dataset>();
            for (String id : ids) rows.put(id,
                    new RagflowDatasetCatalog.Dataset("acl", "tenant", id, id, null, 1L, null));
            return rows;
        });
        var bases = session.getMapper(KnowledgeBaseMapper.class);
        var rules = session.getMapper(KnowledgeRuleMapper.class);
        var service = new KnowledgeAccessServiceImpl(session.getMapper(KnowledgeAccessMapper.class),
                rules, session.getMapper(KnowledgeSkillMapper.class), session.getMapper(AgentSkillMapper.class),
                policy, catalog, new DataSourceTransactionManager(ds));
        jdbc.update("""
                INSERT INTO app_directory_department(source_id,source_version,parent_id,name,status)
                VALUES (10,1,NULL,'总部','0'),(20,1,10,'市场','0'),(30,1,20,'推广','0'),(40,1,10,'交付','0')
                """);
        for (int i = 1; i <= 10; i++) {
            jdbc.update("""
                    INSERT INTO app_user(id,name,phone,password_hash,gmt_create,gmt_modified,
                        mantianxing_user_id,is_admin,must_change_password,local_disabled,is_deleted)
                    VALUES (?,'测试',?,'unused',NOW(),NOW(),?,?,?,?,?)
                    """, i, "test-" + i, i == 5 ? null : 100 + i, i == 4 ? 1 : 0,
                    i == 6 ? 1 : 0, i == 7 ? "1" : "0", i == 8 ? 1 : 0);
            jdbc.update("""
                    INSERT INTO app_directory_user(source_id,source_version,department_id,status,is_deleted)
                    VALUES (?,1,?,?,?)
                    """, 100 + i, i == 2 ? 30 : i == 4 ? 40 : 20, i == 9 ? "1" : "0", i == 10 ? 1 : 0);
        }
        var product = base("product", "acl", "tenant", "product");
        bases.insert(product);
        long id = product.getId();
        jdbc.update("""
                INSERT INTO ai_knowledge_rule(knowledge_base_id,effect,subject_type,subject_id,is_include_children)
                VALUES (?,'ALLOW','DEPARTMENT','20',1),(?,'ALLOW','DEPARTMENT','30',0),
                       (?,'ALLOW','USER','2',0),(?,'ALLOW','ROLE','0',0),
                       (?,'EXCLUDE','DEPARTMENT','30',1),(?,'EXCLUDE','USER','3',0)
                """, id, id, id, id, id, id);
        var draft = rules.byBases(List.of(id));
        var preview = service.preview(draft);
        assertEquals(List.of(new KnowledgeAccessService.DepartmentCount(20, "市场", 2)), preview.departments());
        var readers = new ArrayList<Long>();
        for (long user = 1; user <= 10; user++) if (service.canRead(user, id)) readers.add(user);
        assertEquals(List.of(1L, 6L), readers); // 账号 6 仍需首次改密，不影响知识库授权。
        assertEquals(readers.size(), preview.total());
        jdbc.update("UPDATE app_directory_user SET department_id=30 WHERE source_id=101");
        assertFalse(service.canRead(1, id));
        assertEquals(1, service.preview(draft).total());
        jdbc.update("UPDATE app_directory_user SET department_id=20 WHERE source_id=101");
        assertTrue(service.canRead(1, id));
        jdbc.update("UPDATE app_user SET is_admin=0 WHERE id=4");
        assertTrue(service.canRead(4, id));
        jdbc.update("UPDATE app_user SET local_disabled='1' WHERE id=4");
        assertFalse(service.canRead(4, id));

        queries.count = 0;
        assertEquals(1, service.accessible(1).size());
        int one = queries.count;
        assertEquals(8, one); // 目录请求前后各四条，批量读取员工、部门、候选库和规则。
        for (int i = 0; i < 20; i++) {
            var row = base("policy-" + i, "acl", "tenant", "policy-" + i);
            bases.insert(row);
            jdbc.update("INSERT INTO ai_knowledge_rule(knowledge_base_id,effect,subject_type) VALUES (?,'ALLOW','ALL')",
                    row.getId());
        }
        queries.count = 0;
        assertEquals(21, service.accessible(1).size());
        assertEquals(one, queries.count);

        jdbc.update("""
                INSERT INTO agentscope_skills(id,name,description,skill_content,source,status,visible_scope)
                VALUES (55,'quote','test','test','test','0','0')
                """);
        jdbc.update("""
                INSERT INTO ai_agent_skill(agent_id,skill_id,created_by,gmt_create,gmt_modified)
                VALUES ('session-chat',55,1,NOW(),NOW())
                """);
        jdbc.update("INSERT INTO app_permission_user(user_id,overrides_json) VALUES (1,JSON_OBJECT('55','GRANT'))");
        assertEquals(21, service.forSkill(1, 55).size());
        jdbc.update("INSERT INTO ai_knowledge_skill(knowledge_base_id,skill_id) VALUES (?,55)", id);
        assertEquals(List.of(new KnowledgeAccessService.Target(id, "acl", "tenant", "product")),
                service.forSkill(1, 55));
        jdbc.update("UPDATE ai_knowledge_base SET is_enabled=0 WHERE id=?", id);
        assertTrue(service.forSkill(1, 55).isEmpty());
        jdbc.update("UPDATE ai_knowledge_base SET is_enabled=1,is_refresh_failed=1 WHERE id=?", id);
        assertTrue(service.forSkill(1, 55).isEmpty());
        jdbc.update("UPDATE ai_knowledge_base SET is_refresh_failed=0,source_status='UNAVAILABLE' WHERE id=?", id);
        assertTrue(service.forSkill(1, 55).isEmpty());
        jdbc.update("UPDATE ai_knowledge_base SET source_status='AVAILABLE' WHERE id=?", id);
        jdbc.update("DELETE FROM ai_knowledge_rule WHERE knowledge_base_id=?", id);
        assertTrue(service.forSkill(1, 55).isEmpty());
        assertFalse(service.canRead(1, id));
        jdbc.update("DELETE FROM ai_knowledge_skill WHERE knowledge_base_id=?", id);
        jdbc.update("UPDATE ai_knowledge_base SET is_adopted=0 WHERE id=?", id);
        assertEquals(20, service.forSkill(1, 55).size());
        jdbc.update("UPDATE app_permission_user SET overrides_json=JSON_OBJECT('55','DENY') WHERE user_id=1");
        assertThrows(IllegalStateException.class, () -> service.forSkill(1, 55));
        KnowledgeAdminMySqlChecks.run(jdbc, session, policy, service);
    }

    private static void migrate(DriverManagerDataSource ds, Path script) {
        var runner = new ResourceDatabasePopulator(new FileSystemResource(script));
        runner.setSqlScriptEncoding("UTF-8");
        runner.execute(ds);
    }

    private static KnowledgeBaseBean base(String key, String source, String tenant, String dataset) {
        var row = new KnowledgeBaseBean();
        row.setKbKey(key);
        row.setSourceKey(source);
        row.setTenantId(tenant);
        row.setDatasetId(dataset);
        row.setName("同名");
        row.setSourceStatus("AVAILABLE");
        row.setRefreshedAt(DbTimes.now());
        row.setCreatedBy(1L);
        row.setUpdatedBy(1L);
        return row;
    }

    private static KnowledgeSnapshot snapshot(KnowledgeBaseBean row, long version, long revision,
            Status status, String name, LocalDateTime updated) {
        return new KnowledgeSnapshot(row.getId(), version, revision, status, name, null,
                name == null ? null : 8L, updated);
    }
}
