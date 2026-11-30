package com.beyondzy.demo.service.directory;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.beyondzy.demo.contract.directory.DirectoryPush;
import com.beyondzy.demo.mapper.directory.DirectoryDepartmentMapper;
import com.beyondzy.demo.mapper.directory.DirectoryPushHistoryMapper;
import com.beyondzy.demo.mapper.directory.DirectoryUserMapper;
import com.beyondzy.demo.service.directory.impl.DirectoryServiceImpl;
import com.beyondzy.demo.service.user.UserService;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.LocalCacheScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

/** 只在显式指定且名为 mtx_directory_test_* 的隔离 MySQL 库执行，不读取业务库配置。 */
@EnabledIfEnvironmentVariable(named = "DIRECTORY_TEST_MYSQL_URL", matches = ".+")
class DirectoryMySqlIntegrationTest {
    @Test
    void migratesLegacyRowsAndAppliesVersionedPostSnapshotsAtomically() throws Exception {
        var ds =
                new DriverManagerDataSource(
                        System.getenv("DIRECTORY_TEST_MYSQL_URL"),
                        System.getenv("DIRECTORY_TEST_MYSQL_USER"),
                        System.getenv("DIRECTORY_TEST_MYSQL_PASSWORD"));
        var jdbc = new JdbcTemplate(ds);
        assertTrue(
                jdbc.queryForObject("SELECT DATABASE()", String.class)
                        .startsWith("mtx_directory_test_"));
        new ResourceDatabasePopulator(new ClassPathResource("db/mysql/V7__app_directory.sql"))
                .execute(ds);
        jdbc.update(
                """
                INSERT INTO app_directory_user (source_id, source_version, name, status)
                VALUES (99, 1, '历史成员', '0')
                """);
        new ResourceDatabasePopulator(
                        new ClassPathResource("db/mysql/V16__app_directory_user_posts.sql"))
                .execute(ds);
        new ResourceDatabasePopulator(
                        new ClassPathResource("db/mysql/V18__directory_profile_fields.sql"))
                .execute(ds);

        var config =
                new MybatisConfiguration(
                        new Environment(
                                "directory-test", new SpringManagedTransactionFactory(), ds));
        var global = new GlobalConfig();
        global.setBanner(false);
        global.setDbConfig(new GlobalConfig.DbConfig());
        GlobalConfigUtils.setGlobalConfig(config, global);
        config.setMapUnderscoreToCamelCase(true);
        config.setLocalCacheScope(LocalCacheScope.STATEMENT);
        config.addMapper(DirectoryUserMapper.class);
        config.addMapper(DirectoryDepartmentMapper.class);
        config.addMapper(DirectoryPushHistoryMapper.class);
        var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
        var users = mock(UserService.class);
        var service =
                new DirectoryServiceImpl(
                        session.getMapper(DirectoryDepartmentMapper.class),
                        session.getMapper(DirectoryUserMapper.class),
                        session.getMapper(DirectoryPushHistoryMapper.class),
                        users);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        var json = new ObjectMapper();

        assertEquals("历史成员", service.read().users().getFirst().name());
        assertTrue(service.read().users().getFirst().posts().isEmpty());
        var twoPosts =
                List.of(
                        new DirectoryPush.Post(9007199254740995L, "DEV", "研发工程师"),
                        new DirectoryPush.Post(302L, "LEAD", "项目负责人"));
        tx.executeWithoutResult(s -> service.apply(push(1L, 1L, twoPosts)));
        var result =
                service.read().users().stream()
                        .filter(u -> u.id().equals("1"))
                        .findFirst()
                        .orElseThrow();
        assertEquals(2, result.posts().size());
        assertEquals("9007199254740995", result.posts().getFirst().postId());
        assertTrue(
                json.readTree(json.writeValueAsString(result))
                        .path("posts")
                        .get(0)
                        .path("postId")
                        .isTextual());

        var renamed = List.of(new DirectoryPush.Post(9007199254740995L, "DEV2", "高级研发工程师"));
        tx.executeWithoutResult(s -> service.apply(push(1L, 2L, renamed)));
        tx.executeWithoutResult(s -> service.apply(push(1L, 2L, twoPosts)));
        tx.executeWithoutResult(s -> service.apply(push(1L, 1L, twoPosts)));
        assertEquals("高级研发工程师", json.readTree(posts(jdbc)).get(0).path("postName").asText());
        assertEquals(1, json.readTree(posts(jdbc)).size());

        // 第二个用户的账号冲突应撤销第一个用户已写入的岗位及整个成功历史。
        doThrow(new IllegalStateException("account conflict"))
                .when(users)
                .syncDirectoryAccount(eq(2L), anyString(), anyString(), anyBoolean());
        var batch =
                new DirectoryPush(
                        List.of(), List.of(member(1L, 3L, twoPosts), member(2L, 1L, twoPosts)));
        var historyCount =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM app_directory_push_history", Integer.class);
        assertThrows(
                IllegalStateException.class,
                () -> tx.executeWithoutResult(s -> service.apply(batch)));
        assertEquals("高级研发工程师", json.readTree(posts(jdbc)).get(0).path("postName").asText());
        assertEquals(
                historyCount,
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM app_directory_push_history", Integer.class));
        assertEquals(
                0,
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM app_directory_user WHERE source_id=2",
                        Integer.class));

        tx.executeWithoutResult(s -> service.apply(push(1L, 3L, List.of())));
        assertTrue(json.readTree(posts(jdbc)).isEmpty());
        tx.executeWithoutResult(s -> service.apply(push(1L, 2L, renamed)));
        assertTrue(json.readTree(posts(jdbc)).isEmpty());
        tx.executeWithoutResult(s -> service.apply(push(1L, 4L, twoPosts)));
        // 旧发送方省略岗位字段，也按完整快照清空。
        tx.executeWithoutResult(s -> service.apply(push(1L, 5L, null)));
        assertTrue(json.readTree(posts(jdbc)).isEmpty());

        var deleted =
                new DirectoryPush(
                        List.of(),
                        List.of(
                                new DirectoryPush.Member(
                                        1L, 6L, "2", null, null, null, null, null, null, null)));
        tx.executeWithoutResult(s -> service.apply(deleted));
        assertNull(posts(jdbc));
        assertFalse(service.read().users().stream().anyMatch(u -> u.id().equals("1")));
        tx.executeWithoutResult(s -> service.apply(push(1L, 5L, twoPosts)));
        assertNull(posts(jdbc));
        tx.executeWithoutResult(s -> service.apply(push(1L, 7L, renamed)));
        assertEquals(
                1,
                service.read().users().stream()
                        .filter(u -> u.id().equals("1"))
                        .findFirst()
                        .orElseThrow()
                        .posts()
                        .size());
        verify(users).disableDirectoryAccount(1L);

        var history =
                json.readTree(
                        jdbc.queryForObject(
                                "SELECT payload FROM app_directory_push_history ORDER BY id DESC"
                                    + " LIMIT 1",
                                String.class));
        assertEquals(
                "高级研发工程师",
                history.path("users").get(0).path("posts").get(0).path("postName").asText());
        assertFalse(history.path("users").get(0).has("phonenumber"));
    }

    private String posts(JdbcTemplate jdbc) {
        return jdbc.queryForObject(
                "SELECT posts_json FROM app_directory_user WHERE source_id=1", String.class);
    }

    private DirectoryPush push(long id, long version, List<DirectoryPush.Post> posts) {
        return new DirectoryPush(List.of(), List.of(member(id, version, posts)));
    }

    private DirectoryPush.Member member(long id, long version, List<DirectoryPush.Post> posts) {
        return new DirectoryPush.Member(
                id,
                version,
                "0",
                null,
                "tester" + id,
                "测试成员" + id,
                null,
                "0",
                "19900000301",
                posts);
    }
}
