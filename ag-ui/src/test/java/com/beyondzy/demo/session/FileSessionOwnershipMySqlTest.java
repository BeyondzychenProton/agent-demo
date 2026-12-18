package com.beyondzy.demo.session;

import com.beyondzy.demo.config.chat.ChatFileSettings;
import com.beyondzy.demo.exception.session.SessionNotFoundException;
import com.beyondzy.demo.mapper.session.AgentSessionMapper;
import com.beyondzy.demo.mapper.session.SessionObjectMapper;
import com.beyondzy.demo.service.session.AgentSessionService;
import com.beyondzy.demo.service.session.impl.AgentSessionServiceImpl;
import com.beyondzy.demo.service.session.impl.SessionObjectServiceImpl;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import static org.junit.jupiter.api.Assertions.*;

/** 仅在显式提供的本机一次性空库中执行，禁止读取业务连接配置。 */
@EnabledIfEnvironmentVariable(named = "FILE_SESSION_TEST_PORT", matches = "[1-9][0-9]{3,4}")
class FileSessionOwnershipMySqlTest {
    @Test void migrationAndTwoConnections(@org.junit.jupiter.api.io.TempDir java.nio.file.Path temp) throws Exception {
        var source = new DriverManagerDataSource("jdbc:mysql://127.0.0.1:" + System.getenv("FILE_SESSION_TEST_PORT")
                + "/file_session_isolated?useSSL=false&allowPublicKeyRetrieval=true",
                "root", System.getenv("FILE_SESSION_TEST_PASSWORD"));
        var jdbc = new JdbcTemplate(source);
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()", Integer.class));
        new ResourceDatabasePopulator(new ClassPathResource("db/mysql/V3__agent_session.sql")).execute(source);
        var configuration = new Configuration(new Environment("file-test", new SpringManagedTransactionFactory(), source));
        configuration.addMapper(AgentSessionMapper.class);
        configuration.addMapper(SessionObjectMapper.class);
        var sql = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(configuration));
        AgentSessionService directory = new AgentSessionServiceImpl(sql.getMapper(AgentSessionMapper.class),
                new SessionObjectServiceImpl(sql.getMapper(SessionObjectMapper.class)));
        jdbc.update("INSERT INTO agent_session(user_id,agent_id,session_id,gmt_create,gmt_modified) VALUES "
                + "(1,'a','legacy',NOW(),NOW()),(2,'b','LEGACY',NOW(),NOW())");
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM agent_session WHERE session_id='legacy'", Integer.class));
        assertThrows(SessionNotFoundException.class, () -> directory.register(1, "a", "legacy"));
        assertThrows(IllegalStateException.class, () -> ChatFileSettings.requireUniqueSessionId(jdbc));
        var migration = new ResourceDatabasePopulator(new ClassPathResource("db/mysql/V26__agent_session_unique_session_id.sql"));
        assertThrows(org.springframework.jdbc.datasource.init.ScriptException.class, () -> migration.execute(source));
        // 仅移除本测试插入的冲突样本，实际存量必须由业务方核对。
        assertEquals(1, jdbc.update("DELETE FROM agent_session WHERE user_id=2 AND agent_id='b' AND session_id='LEGACY'"));
        migration.execute(source);
        ChatFileSettings.requireUniqueSessionId(jdbc);
        String logs = java.nio.file.Files.createDirectory(temp.resolve("logs")).toString();
        String files = java.nio.file.Files.createDirectory(temp.resolve("files")).toString();
        String state = java.nio.file.Files.createDirectory(temp.resolve("state")).toString();
        String image = "office@sha256:" + "a".repeat(64);
        assertThrows(IllegalStateException.class, () -> ChatFileSettings.validate(false, true, files, "", logs, null, source));
        assertTrue(ChatFileSettings.validate(true, false, files, image, logs, state, source).enabled());
        assertTrue(ChatFileSettings.validate(false, true, files, "", logs, null, source).downloadEnabled());
        var other = java.nio.file.Files.createDirectory(temp.resolve("another"));
        java.nio.file.Files.writeString(other.resolve(".chat-files-binding"), "different database");
        assertThrows(IllegalStateException.class, () -> ChatFileSettings.validate(false, true, other.toString(), "", logs, null, source));
        assertThrows(IllegalStateException.class, () -> ChatFileSettings.validate(true, false, files, image, logs, logs, source));
        assertThrows(IllegalStateException.class, () -> ChatFileSettings.validate(true, false, files, "latest", logs, state, source));
        assertTrue(jdbc.queryForMap("SHOW CREATE TABLE agent_session").get("Create Table").toString().contains("uk_user_agent_session"));
        assertEquals(1, jdbc.queryForList("SHOW INDEX FROM agent_session WHERE Key_name='uk_agent_session_id'").size());
        assertThrows(SessionNotFoundException.class, () -> directory.register(1, "a", "LEGACY"));
        assertThrows(SessionNotFoundException.class, () -> directory.register(1, "A", "legacy"));
        assertEquals(1, race(directory, "two-users", 2, "a"));
        assertEquals(1, race(directory, "two-agents", 1, "b"));
        assertEquals(2, race(directory, "same", 1, "a"));
        assertEquals(4, jdbc.queryForObject("SELECT COUNT(*) FROM agent_session", Integer.class));
    }

    private static int race(AgentSessionService directory, String id, long user, String agent) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var left = pool.submit(() -> claim(directory, barrier, id, 1, "a"));
            var right = pool.submit(() -> claim(directory, barrier, id, user, agent));
            return left.get(15, TimeUnit.SECONDS) + right.get(15, TimeUnit.SECONDS);
        }
    }

    private static int claim(AgentSessionService directory, CyclicBarrier barrier, String id, long user, String agent)
            throws Exception {
        barrier.await(5, TimeUnit.SECONDS);
        try {
            directory.register(user, agent, id);
            return 1;
        } catch (SessionNotFoundException rejected) {
            return 0;
        }
    }
}
