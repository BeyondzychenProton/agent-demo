package com.beyondzy.demo.support;

import com.beyondzy.demo.contract.AuthPrincipal;
import com.beyondzy.demo.mapper.display.DisplayMapper;
import com.beyondzy.demo.mapper.readmodel.ReadModelMapper;
import com.beyondzy.demo.mcp.*;
import com.beyondzy.demo.service.display.DisplayIndexService;
import com.beyondzy.demo.service.display.impl.DisplayIndexServiceImpl;
import com.beyondzy.demo.service.readmodel.ReadModelPersistenceService;
import com.beyondzy.demo.service.readmodel.impl.ReadModelPersistenceServiceImpl;
import com.beyondzy.demo.session.ChatSessions;
import io.agentscope.core.model.Model;
import io.agentscope.harness.agent.filesystem.local.LocalFilesystem;
import io.agentscope.harness.agent.session.WorkspaceSessionLogStore;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.h2.jdbcx.JdbcDataSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import reactor.util.context.Context;

/** 独立 H2 数据库运行真实展示 Mapper 和事务；日志与模拟写工具仅访问 JUnit 临时目录。 */
public final class ChatTestDatabase implements AutoCloseable {
    public final JdbcTemplate jdbc;
    public final DisplayIndexService display;
    public final ReadModelPersistenceService readModels;

    public ChatTestDatabase() {
        var source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:chat_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(source);
        try (var input = getClass().getResourceAsStream("/db/mysql/V4__session_read_models.sql")) {
            String ddl = new String(java.util.Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8)
                    .replaceAll("(?m)^--[^\\r\\n]*", "")
                    .replaceAll("(?i)\\) ENGINE=InnoDB[^;]*", ")")
                    .replaceAll("(?i)UNIQUE KEY \\w+\\s*\\(", "UNIQUE (")
                    .replaceAll(",\\s*KEY \\w+ \\([^)]*\\)", "");
            for (String statement : ddl.split(";")) if (!statement.isBlank()) jdbc.execute(statement);
        } catch (java.io.IOException error) { throw new java.io.UncheckedIOException(error); }
        var configuration = new Configuration(new Environment("chat-test", new SpringManagedTransactionFactory(), source));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(DisplayMapper.class);
        configuration.addMapper(ReadModelMapper.class);
        var session = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(configuration));
        var tx = new DataSourceTransactionManager(source);
        display = proxy(new DisplayIndexServiceImpl(session.getMapper(DisplayMapper.class)), tx);
        readModels = proxy(new ReadModelPersistenceServiceImpl(session.getMapper(ReadModelMapper.class)), tx);
    }

    public ChatSessions sessions(Path workspace, Model model) {
        var logs = new WorkspaceSessionLogStore(new LocalFilesystem(workspace));
        return new ChatSessions(workspace, model, logs, "1", display, readModels, null, List.of(noteTool(workspace)));
    }

    private static McpServer noteTool(Path workspace) {
        return new McpServer() {
            public String id() { return "test-notes"; }
            public List<McpToolDefinition> listTools() {
                return List.of(new McpToolDefinition("write_note", "写入测试笔记",
                        Map.of("type", "object", "properties", Map.of("path", Map.of("type", "string"),
                                "content", Map.of("type", "string")), "required", List.of("path", "content")), true));
            }
            public McpCallResult callTool(String name, Map<String, Object> args, String userId) {
                Path root = workspace.toAbsolutePath().normalize();
                Path target = root.resolve(String.valueOf(args.get("path"))).normalize();
                if (!target.startsWith(root)) return McpCallResult.failure("INVALID_PATH", "路径越界", null);
                try {
                    Files.createDirectories(target.getParent());
                    Files.writeString(target, String.valueOf(args.get("content")));
                    return McpCallResult.success(Map.of("path", target.toString()));
                } catch (java.io.IOException error) { throw new java.io.UncheckedIOException(error); }
            }
        };
    }

    public static Context security() {
        return ReactiveSecurityContextHolder.withAuthentication(new UsernamePasswordAuthenticationToken(
                new AuthPrincipal(1, 1, "", "测试用户"), "", List.of()));
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(T target, DataSourceTransactionManager tx) {
        var factory = new ProxyFactory(target);
        factory.addAdvice(new TransactionInterceptor(tx, new AnnotationTransactionAttributeSource()));
        return (T) factory.getProxy();
    }

    @Override public void close() { jdbc.execute("SHUTDOWN"); }
}
