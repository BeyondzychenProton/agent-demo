package com.beyondzy.demo.service.permission;

import static org.junit.jupiter.api.Assertions.*;

import com.baomidou.mybatisplus.core.*;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.beyondzy.demo.config.mybatis.MybatisPlusMetaObjectHandler;
import com.beyondzy.demo.contract.directory.DirectoryPush;
import com.beyondzy.demo.exception.permission.PermissionException;
import com.beyondzy.demo.mapper.auth.AuthSessionMapper;
import com.beyondzy.demo.mapper.directory.*;
import com.beyondzy.demo.mapper.permission.*;
import com.beyondzy.demo.mapper.skill.*;
import com.beyondzy.demo.mapper.user.UserMapper;
import com.beyondzy.demo.service.directory.impl.DirectoryServiceImpl;
import com.beyondzy.demo.service.permission.impl.*;
import com.beyondzy.demo.service.skill.impl.SkillVisibilityServiceImpl;
import com.beyondzy.demo.service.user.impl.UserServiceImpl;
import com.beyondzy.demo.service.permission.PermissionCommands.*;

import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.LocalCacheScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;
import java.util.concurrent.*;

/** 只在显式指定的 permissions_test_* 空MySQL库运行，不读取业务库配置。 */
@EnabledIfEnvironmentVariable(named = "PERMISSION_TEST_MYSQL_URL", matches = ".+")
class PermissionMySqlIntegrationTest {
    @Test
    void realMigrationRuntimeAuthorizationStatusAuditAndConcurrency() throws Exception {
        var h = new Harness();
        assertEquals(Map.of("1", "GRANT"), h.policy.overrides(2));
        assertEquals(List.of("meeting"), h.visibility.namesFor("session-chat", "2"));
        h.user(3, 103, 201);
        h.user(4, 104, 202);
        assertTrue(h.visibility.namesFor("session-chat", "3").isEmpty());
        assertEquals(
                403, assertThrows(PermissionException.class, () -> h.admin.snapshot(3)).status());
        var revision = h.revision();
        assertEquals(
                409,
                assertThrows(
                                PermissionException.class,
                                () ->
                                        h.tx(
                                                () ->
                                                        h.admin.saveUser(
                                                                1,
                                                                1,
                                                                new SaveUser(
                                                                        revision,
                                                                        "0",
                                                                        "0",
                                                                        Map.of(),
                                                                        "self demotion"))))
                        .status());
        assertEquals(revision, h.revision());

        h.jdbc.update(
                "INSERT INTO auth_session"
                    + " (user_id,token_hash,expires_at,renewed_at,gmt_create,gmt_modified) VALUES"
                    + " (2,?,DATE_ADD(NOW(),INTERVAL 1 DAY),NOW(),NOW(),NOW())",
                "a".repeat(64));
        h.saveUser(2, "0", "1", Map.of("1", "DENY"));
        assertNull(h.users.findById(2));
        assertNull(h.users.findByPhone("19900000302"));
        assertTrue(h.visibility.namesFor("session-chat", "2").isEmpty());
        assertEquals(
                0,
                h.jdbc.queryForObject(
                        "SELECT COUNT(*) FROM auth_session WHERE user_id=2", Integer.class));
        h.tx(() -> h.users.syncDirectoryAccount(102, "来源改名", "19900000302", true));
        assertNull(h.users.findById(2), "OA恢复不得解除平台停用");
        h.saveUser(2, "0", "0", Map.of());
        assertNotNull(h.users.findById(2));
        assertTrue(h.visibility.namesFor("session-chat", "2").isEmpty());

        var request =
                new SaveDepartment(h.revision(), "1", List.of("200"), "研发开通");
        var preview = h.admin.preview(1, null, request);
        assertEquals(2, preview.added());
        h.tx(() -> h.admin.saveRule(1, null, request));
        long ruleId = h.jdbc.queryForObject("SELECT id FROM app_permission_rule", Long.class);
        assertEquals(List.of("meeting"), h.visibility.namesFor("session-chat", "2"));
        assertEquals(List.of("meeting"), h.visibility.namesFor("session-chat", "3"));
        assertTrue(h.visibility.namesFor("session-chat", "4").isEmpty());
        assertEquals(
                409,
                assertThrows(
                                PermissionException.class,
                                () -> h.tx(() -> h.admin.saveRule(1, null, request)))
                        .status());
        var duplicate = new SaveDepartment(h.revision(), "1", List.of("200"), "");
        assertEquals(
                409,
                assertThrows(
                                PermissionException.class,
                                () -> h.tx(() -> h.admin.saveRule(1, null, duplicate)))
                        .status());

        // 同一个规则命中父子部门也只给一份技能，来源部门迁移在下一次判断生效。
        h.tx(
                () ->
                        h.admin.saveRule(
                                1,
                                ruleId,
                                new SaveDepartment(
                                        h.revision(), "1", List.of("200", "201"), "覆盖父子")));
        assertEquals(1, h.visibility.namesFor("session-chat", "3").size());
        h.sync(103, 2, 202);
        assertTrue(h.visibility.namesFor("session-chat", "3").isEmpty());
        h.sync(103, 3, 201);
        assertEquals(List.of("meeting"), h.visibility.namesFor("session-chat", "3"));
        h.saveUser(3, "0", "0", Map.of("1", "DENY", "2", "GRANT"));
        assertTrue(h.visibility.namesFor("session-chat", "3").isEmpty(), "排除优先，个人授权也不能突破仅本人可见范围");

        var guard =
                new PermissionToolAccessServiceImpl(
                        h.mapper(PermissionStateMapper.class), h.visibility, h.mapper(UserMapper.class));
        assertTrue(guard.allowed("ragflow", "ragflow_retrieval", "4"), "无 Skill 的有效账号可检索");
        assertTrue(guard.allowed("mantianxing", "room.query", "2"));
        assertFalse(guard.allowed("another-provider", "room.query", "2"));
        assertFalse(guard.allowed("mantianxing", "unknown", "2"));
        assertFalse(guard.allowed("mantianxing", "room.query", "3"));
        assertEquals(
                1,
                h.jdbc.queryForObject(
                        "SELECT COUNT(*) FROM app_permission_tool_baseline WHERE skill_id=5",
                        Integer.class));
        h.saveUser(2, "0", "0", Map.of("5", "GRANT"));
        assertTrue(guard.allowed("mantianxing", "legacy.query", "2"), "显式存量基线保留原有工具范围");
        assertFalse(guard.allowed("mantianxing", "new.tool", "2"), "后续工具不能借用旧范围");
        h.jdbc.update(
                "INSERT INTO ai_skill_version"
                    + " (id,skill_name,skill_id,version_no,state,description,skill_content,visible_scope,created_by,gmt_create,gmt_modified)"
                    + " VALUES (6,'legacy',5,2,'PUBLISHED','legacy','body','0',1,NOW(),NOW())");
        h.jdbc.update("UPDATE ai_agent_skill SET version_id=6 WHERE skill_id=5");
        assertFalse(guard.allowed("mantianxing", "legacy.query", "2"), "新版本不能借用旧版本的兼容范围");
        h.jdbc.update("UPDATE ai_agent_skill SET version_id=5 WHERE skill_id=5");
        h.saveUser(2, "0", "1", Map.of());
        assertFalse(guard.allowed("mantianxing", "room.query", "2"), "执行前重验账号状态");
        assertFalse(guard.allowed("ragflow", "ragflow_retrieval", "2"), "停用账号不可检索");
        h.saveUser(2, "0", "0", Map.of());

        // 固定版本的可见范围比运行行更窄时，工具准入也不能放行。
        h.jdbc.update("UPDATE ai_skill_version SET visible_scope='2' WHERE id=1");
        assertFalse(guard.allowed("mantianxing", "room.query", "2"));
        assertFalse(
                h.admin.snapshot(1).accounts().stream()
                        .filter(a -> a.userId().equals("2"))
                        .findFirst()
                        .orElseThrow()
                        .skills()
                        .stream()
                        .filter(s -> s.skillId().equals("1"))
                        .findFirst()
                        .orElseThrow()
                        .effective());
        h.jdbc.update("UPDATE ai_skill_version SET visible_scope='0' WHERE id=1");

        var count = h.jdbc.queryForObject("SELECT COUNT(*) FROM app_permission_change", Long.class);
        var beforeRevision = h.revision();
        h.jdbc.execute(
                "CREATE TRIGGER reject_permission_audit BEFORE INSERT ON app_permission_change FOR"
                    + " EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='audit failure fixture'");
        assertThrows(RuntimeException.class, () -> h.saveUser(2, "1", "1", Map.of("1", "DENY")));
        assertEquals(0, h.mapper(UserMapper.class).findPermissionAccount(2).getIsAdmin());
        assertFalse(h.mapper(UserMapper.class).findPermissionAccount(2).isLocallyDisabled());
        assertEquals(beforeRevision, h.revision());
        assertEquals(
                count,
                h.jdbc.queryForObject("SELECT COUNT(*) FROM app_permission_change", Long.class));
        h.jdbc.execute("DROP TRIGGER reject_permission_audit");

        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var ready = new CountDownLatch(2);
            var go = new CountDownLatch(1);
            String expected = h.revision();
            var futures = new ArrayList<Future<Boolean>>();
            for (long id : List.of(2L, 3L))
                futures.add(
                        pool.submit(
                                () -> {
                                    ready.countDown();
                                    go.await();
                                    try {
                                        h.tx(
                                                () ->
                                                        h.admin.saveUser(
                                                                1,
                                                                id,
                                                                new SaveUser(
                                                                        expected, "0", "0",
                                                                        Map.of(), "并发更新")));
                                        return true;
                                    } catch (PermissionException error) {
                                        assertEquals(409, error.status());
                                        return false;
                                    }
                                }));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            go.countDown();
            int successes = 0;
            for (var future : futures) if (future.get(10, TimeUnit.SECONDS)) successes++;
            assertEquals(1, successes);
        }
        h.tx(() -> h.admin.saveUser(1, 2, new SaveUser(h.revision(), "1", "0", Map.of(), null)));
        assertEquals("", h.admin.history(1, "USER", 1, 1).items().getFirst().reason());
        assertNotNull(h.admin.snapshot(2));
        h.saveUser(2, "0", "0", Map.of());
        assertEquals(
                403, assertThrows(PermissionException.class, () -> h.admin.snapshot(2)).status());
        h.tx(() -> h.admin.revoke(1, ruleId, h.revision(), "  "));
        assertEquals("", h.admin.history(1, "DEPARTMENT", 1, 1).items().getFirst().reason());
        assertTrue(h.visibility.namesFor("session-chat", "2").isEmpty());
        assertFalse(guard.allowed("mantianxing", "room.query", "2"));
        h.saveUser(2, "0", "0", Map.of("1", "GRANT"));
        assertEquals(List.of("meeting"), h.visibility.namesFor("session-chat", "2"));
        h.jdbc.update("UPDATE agentscope_skills SET status='1' WHERE id=1");
        assertTrue(h.visibility.namesFor("session-chat", "2").isEmpty());
        assertFalse(guard.allowed("mantianxing", "room.query", "2"));
        assertTrue(
                h.admin.history(1, "USER", 1, 20).items().stream()
                        .allMatch(row -> row.type().equals("USER")));
        // 同一时间的记录必须跨页稳定，且合并通讯录历史后的总数仍准确。
        for (int i = 0; i < 25; i++)
            h.jdbc.update(
                    "INSERT INTO app_permission_change"
                        + " (change_type,action,target,actor_id,actor_name,reason,before_json,after_json,gmt_create)"
                        + " VALUES ('USER','分页验证',?,1,'管理员','分页夹具','{}','{}','2026-01-01"
                        + " 00:00:00')",
                    "成员 " + i);
        var firstPage = h.admin.history(1, "ALL", 1, 20);
        var secondPage = h.admin.history(1, "ALL", 2, 20);
        long total =
                h.jdbc.queryForObject(
                        "SELECT (SELECT COUNT(*) FROM app_permission_change)+(SELECT COUNT(*) FROM"
                            + " app_directory_push_history)",
                        Long.class);
        assertEquals(total, firstPage.total());
        assertEquals(20, firstPage.items().size());
        assertEquals(Math.min(20, total - 20), secondPage.items().size());
        Set<String> firstIds =
                new HashSet<>(firstPage.items().stream().map(row -> row.id()).toList());
        assertTrue(secondPage.items().stream().noneMatch(row -> firstIds.contains(row.id())));
        assertEquals(firstPage.items(), h.admin.history(1, "ALL", 1, 20).items());
        assertEquals(
                400,
                assertThrows(PermissionException.class, () -> h.admin.history(1, "ALL", 0, 20))
                        .status());
        var snapshot = h.admin.snapshot(1);
        assertEquals(4, snapshot.accounts().size());
        assertEquals(
                "岗位测试",
                snapshot.directory().users().stream()
                        .filter(u -> u.id().equals("103"))
                        .findFirst()
                        .orElseThrow()
                        .posts()
                        .getFirst()
                        .postName());
    }

    private static class Harness {
        final DriverManagerDataSource ds;
        final JdbcTemplate jdbc;
        final SqlSessionTemplate session;
        final TransactionTemplate transactions;
        final UserServiceImpl users;
        final DirectoryServiceImpl directory;
        final PermissionPolicyServiceImpl policy;
        final SkillVisibilityServiceImpl visibility;
        final PermissionAdminServiceImpl admin;

        Harness() {
            ds =
                    new DriverManagerDataSource(
                            System.getenv("PERMISSION_TEST_MYSQL_URL"),
                            System.getenv("PERMISSION_TEST_MYSQL_USER"),
                            System.getenv("PERMISSION_TEST_MYSQL_PASSWORD"));
            jdbc = new JdbcTemplate(ds);
            assertTrue(
                    jdbc.queryForObject("SELECT DATABASE()", String.class)
                            .startsWith("permissions_test_"));
            for (String file :
                    List.of(
                            "V2__app_user.sql",
                            "V5__auth_session.sql",
                            "V6__agent_skill.sql",
                            "V7__app_directory.sql",
                            "V8__app_user_mantianxing.sql",
                            "V9__app_user_password_change.sql",
                            "V10__app_user_admin.sql",
                            "V11__skill_governance.sql",
                            "V12__skill_import_version.sql",
                            "V13__skill_release_binding.sql",
                            "V14__mcp_management.sql",
                            "V15__skill_operations_archive.sql",
                            "V16__app_directory_user_posts.sql",
                            "V22__login_captcha_remember.sql",
                            "V23__mcp_approval_policy.sql", "V24__agent_skill_revision.sql"))
                new ResourceDatabasePopulator(new ClassPathResource("db/mysql/" + file))
                        .execute(ds);
            jdbc.update(
                    "INSERT INTO app_directory_department"
                        + " (source_id,source_version,parent_id,name,status) VALUES"
                        + " (200,1,NULL,'总公司','0'),(201,1,200,'研发部','0'),(202,1,NULL,'市场部','0')");
            seedUser(1, 101, 200, 1);
            seedUser(2, 102, 201, 0);
            jdbc.update(
                    "INSERT INTO agentscope_skills"
                        + " (id,name,description,skill_content,source,status,visible_scope,create_by)"
                        + " VALUES"
                        + " (1,'meeting','会议预订','body','test','0','0',1),(2,'private','私人技能','body','test','0','2',1)");
            jdbc.update(
                    "INSERT INTO ai_skill_version"
                        + " (id,skill_name,skill_id,version_no,state,description,skill_content,visible_scope,created_by,gmt_create,gmt_modified)"
                        + " VALUES"
                        + " (1,'meeting',1,1,'PUBLISHED','会议','body','0',1,NOW(),NOW()),(2,'private',2,1,'PUBLISHED','私有','body','2',1,NOW(),NOW())");
            jdbc.update(
                    "INSERT INTO ai_agent_skill"
                        + " (agent_id,skill_id,version_id,created_by,gmt_create,gmt_modified)"
                        + " VALUES"
                        + " ('session-chat',1,1,1,NOW(),NOW()),('session-chat',2,2,1,NOW(),NOW())");
            jdbc.update(
                    "INSERT INTO ai_skill_version_dependency"
                        + " (version_id,source_key,target_kind,target_provider_key,target_tool_key,mapping_state,gmt_create,gmt_modified)"
                        + " VALUES"
                        + " (1,'room.query','MCP_TOOL','mantianxing','room.query','CONFIRMED',NOW(),NOW())");
            for (String file :
                    List.of("V17__user_permissions.sql", "V18__directory_profile_fields.sql"))
                new ResourceDatabasePopulator(new ClassPathResource("db/mysql/" + file))
                        .execute(ds);
            jdbc.update(
                    "INSERT INTO agentscope_skills"
                        + " (id,name,description,skill_content,source,status,visible_scope,create_by)"
                        + " VALUES (5,'legacy','存量技能','body','test','0','0',1)");
            jdbc.update(
                    "INSERT INTO ai_skill_version"
                        + " (id,skill_name,skill_id,version_no,state,description,skill_content,visible_scope,created_by,gmt_create,gmt_modified)"
                        + " VALUES (5,'legacy',5,1,'PUBLISHED','legacy','body','0',1,NOW(),NOW())");
            jdbc.update(
                    "INSERT INTO ai_agent_skill"
                        + " (agent_id,skill_id,version_id,created_by,gmt_create,gmt_modified)"
                        + " VALUES ('session-chat',5,5,1,NOW(),NOW())");
            jdbc.update(
                    "INSERT INTO ai_mcp_service"
                        + " (id,provider_key,display_name,enabled,gmt_create,gmt_modified) VALUES"
                        + " (1,'mantianxing','来源服务',1,NOW(),NOW())");
            jdbc.update(
                    "INSERT INTO ai_mcp_tool"
                        + " (service_id,tool_key,write_flag,definition_hash,enabled,present,first_discovered_at,last_seen_at,gmt_create,gmt_modified)"
                        + " VALUES"
                        + " (1,'legacy.query',0,?,1,1,NOW(),NOW(),NOW(),NOW()),(1,'new.tool',0,?,0,1,NOW(),NOW(),NOW(),NOW())",
                    "a".repeat(64),
                    "b".repeat(64));
            new ResourceDatabasePopulator(
                            new ClassPathResource(
                                    "db/mysql/V19__permission_legacy_tool_baseline.sql"))
                    .execute(ds);
            var config =
                    new MybatisConfiguration(
                            new Environment(
                                    "permissions", new SpringManagedTransactionFactory(), ds));
            var global = new GlobalConfig();
            global.setBanner(false);
            global.setDbConfig(new GlobalConfig.DbConfig());
            global.setMetaObjectHandler(new MybatisPlusMetaObjectHandler());
            GlobalConfigUtils.setGlobalConfig(config, global);
            config.setMapUnderscoreToCamelCase(true);
            config.setLocalCacheScope(LocalCacheScope.STATEMENT);
            config.addInterceptor(com.beyondzy.demo.config.mybatis.MybatisPages.interceptor());
            config.addMappers("com.beyondzy.demo.mapper");
            session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
            transactions = new TransactionTemplate(new DataSourceTransactionManager(ds));
            users = new UserServiceImpl(mapper(UserMapper.class), mapper(AuthSessionMapper.class));
            directory =
                    new DirectoryServiceImpl(
                            mapper(DirectoryDepartmentMapper.class),
                            mapper(DirectoryUserMapper.class),
                            mapper(DirectoryPushHistoryMapper.class),
                            users);
            policy =
                    new PermissionPolicyServiceImpl(
                            mapper(PermissionUserMapper.class),
                            mapper(PermissionRuleMapper.class),
                            mapper(UserMapper.class),
                            mapper(DirectoryUserMapper.class),
                            mapper(DirectoryDepartmentMapper.class));
            visibility =
                    new SkillVisibilityServiceImpl(
                            mapper(UserMapper.class),
                            mapper(DirectoryUserMapper.class),
                            mapper(DirectoryDepartmentMapper.class),
                            mapper(AgentSkillMapper.class),
                            policy);
            admin =
                    new PermissionAdminServiceImpl(
                            mapper(PermissionStateMapper.class),
                            mapper(PermissionUserMapper.class),
                            mapper(PermissionRuleMapper.class),
                            mapper(PermissionChangeMapper.class),
                            mapper(UserMapper.class),
                            mapper(SkillMapper.class),
                            mapper(AuthSessionMapper.class),
                            mapper(DirectoryPushHistoryMapper.class),
                            directory,
                            policy);
        }

        <T> T mapper(Class<T> type) {
            return session.getMapper(type);
        }

        String revision() {
            return Long.toString(mapper(PermissionStateMapper.class).revision());
        }

        void tx(Runnable work) {
            transactions.executeWithoutResult(s -> work.run());
        }

        void user(long id, long source, long dept) {
            seedUser(id, source, dept, 0);
        }

        void seedUser(long id, long source, long dept, int admin) {
            jdbc.update(
                    "INSERT INTO app_user"
                        + " (id,name,phone,password_hash,is_deleted,is_admin,must_change_password,mantianxing_user_id,gmt_create,gmt_modified)"
                        + " VALUES (?,?,?,?,0,?,0,?,NOW(),NOW())",
                    id,
                    "测试用户" + id,
                    "1990000030" + id,
                    new BCryptPasswordEncoder().encode("test-fixture-password"),
                    admin,
                    source);
            jdbc.update(
                    "INSERT INTO app_directory_user"
                        + " (source_id,source_version,department_id,name,account,status) VALUES"
                        + " (?,1,?,?,?,'0')",
                    source,
                    dept,
                    "测试用户" + id,
                    "user" + id);
        }

        void saveUser(long id, String role, String status, Map<String, String> overrides) {
            tx(
                    () ->
                            admin.saveUser(
                                    1,
                                    id,
                                    new SaveUser(
                                            revision(), role, status, overrides, "测试变更")));
        }

        void sync(long source, long version, long dept) {
            tx(
                    () ->
                            directory.apply(
                                    new DirectoryPush(
                                            List.of(),
                                            List.of(
                                                    new DirectoryPush.Member(
                                                            source,
                                                            version,
                                                            "0",
                                                            dept,
                                                            "user3",
                                                            "测试用户3",
                                                            null,
                                                            "0",
                                                            "19900000303",
                                                            List.of(
                                                                    new DirectoryPush.Post(
                                                                            301L, "DEV", "岗位测试")),
                                                            "HZ-003",
                                                            "在职",
                                                            List.of("项目组"))))));
        }
    }
}
