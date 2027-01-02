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
    public final com.beyondzy.demo.mapper.chat.ChatAnswerVariantMapper answerVersions;
    public final com.beyondzy.demo.mapper.chat.ChatAnswerFeedbackMapper answerFeedback;
    public final com.beyondzy.demo.mapper.chat.ChatShareMapper shares;
    public final com.beyondzy.demo.service.session.AgentSessionService agentSessions;

    private final boolean isolatedMysql;
    public ChatTestDatabase() { this(null); }

    /** 标题请求共用模型，不能混入脚本模型的业务请求计数或回答重写分支。 */
    public static String titleInput(List<io.agentscope.core.message.Msg> messages,
                                    List<io.agentscope.core.model.ToolSchema> tools) {
        if (!tools.isEmpty() || messages.size() != 2) return null;
        String prompt = messages.getLast().getTextContent();
        String prefix = "Generate the session title from this JSON array of human messages:\n";
        if (prompt == null || !prompt.startsWith(prefix)) return null;
        var rows = io.agentscope.core.util.JsonUtils.getJsonCodec().fromJson(prompt.substring(prefix.length()), List.class);
        return com.beyondzy.demo.session.ThreadCatalog.title((String) ((java.util.Map<?, ?>) rows.getFirst()).get("text"));
    }
    /** Only the separately initialized acceptance database is allowed; never reads business configuration. */
    public ChatTestDatabase(String isolatedMysqlUrl) {
        isolatedMysql = isolatedMysqlUrl != null;
        javax.sql.DataSource source;
        if (isolatedMysql) {
            if (!isolatedMysqlUrl.equals("jdbc:mysql://127.0.0.1:13389/openui_acceptance?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai"))
                throw new IllegalArgumentException("只能连接显式隔离验收数据库");
            source = new org.springframework.jdbc.datasource.DriverManagerDataSource(isolatedMysqlUrl, "root", "");
        } else {
            var h2 = new JdbcDataSource(); h2.setURL("jdbc:h2:mem:chat_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1"); source = h2;
        }
        jdbc = new JdbcTemplate(source);
        if (!isolatedMysql) {
        try (var input = getClass().getResourceAsStream("/db/mysql/V3__agent_session.sql")) {
            String ddl = new String(java.util.Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8)
                    .replaceAll("(?m)^--[^\\r\\n]*", "").replaceAll("(?i)\\) ENGINE=InnoDB[^;]*", ")")
                    .replaceAll("(?i)UNIQUE KEY \\w+\\s*\\(", "UNIQUE (").replaceAll(",\\s*KEY \\w+ \\([^)]*\\)", "");
            for (String statement : ddl.split(";")) if (!statement.isBlank()) jdbc.execute(statement);
        } catch (java.io.IOException error) { throw new java.io.UncheckedIOException(error); }
        try (var input = getClass().getResourceAsStream("/db/mysql/V27__agent_session_catalog.sql")) {
            String ddl = new String(java.util.Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8);
            for (String statement : ddl.split(";")) if (!statement.isBlank()) jdbc.execute(statement);
        } catch (java.io.IOException error) { throw new java.io.UncheckedIOException(error); }
        try (var input = getClass().getResourceAsStream("/db/mysql/V30__chat_input.sql")) {
            String ddl = new String(java.util.Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8)
                    .replace(" CHARACTER SET ascii COLLATE ascii_bin", "");
            for (String statement : ddl.split(";")) if (!statement.isBlank()) jdbc.execute(statement);
        } catch (java.io.IOException error) { throw new java.io.UncheckedIOException(error); }
        try (var input = getClass().getResourceAsStream("/db/mysql/V31__chat_approval_decision.sql")) {
            String ddl = new String(java.util.Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8)
                    .replace(" CHARACTER SET utf8mb4 COLLATE utf8mb4_bin", "");
            for (String statement : ddl.split(";")) if (!statement.isBlank()) jdbc.execute(statement);
        } catch (java.io.IOException error) { throw new java.io.UncheckedIOException(error); }
        try (var input = getClass().getResourceAsStream("/db/mysql/V32__chat_business_card.sql")) {
            String ddl = new String(java.util.Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8)
                    .replace(" CHARACTER SET ascii COLLATE ascii_bin","").replace(" CHARACTER SET utf8mb4 COLLATE utf8mb4_bin", "");
            for (String statement : ddl.split(";")) if (!statement.isBlank()) jdbc.execute(statement);
        } catch (java.io.IOException error) { throw new java.io.UncheckedIOException(error); }
        try (var input = getClass().getResourceAsStream("/db/mysql/V33__chat_approval_operation.sql")) {
            String ddl = new String(java.util.Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8)
                    .replace(" CHARACTER SET ascii COLLATE ascii_bin","").replace(" CHARACTER SET utf8mb4 COLLATE utf8mb4_bin", "");
            for (String statement : ddl.split(";")) if (!statement.isBlank()) jdbc.execute(statement);
        } catch (java.io.IOException error) { throw new java.io.UncheckedIOException(error); }
        try (var input = getClass().getResourceAsStream("/db/mysql/V34__chat_attachment.sql")) {
            String ddl = new String(java.util.Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8)
                    .replace(" CHARACTER SET ascii COLLATE ascii_bin","").replace(" CHARACTER SET utf8mb4 COLLATE utf8mb4_bin", "");
            for (String statement : ddl.split(";")) if (!statement.isBlank()) jdbc.execute(statement);
        } catch (java.io.IOException error) { throw new java.io.UncheckedIOException(error); }
        try (var input = getClass().getResourceAsStream("/db/mysql/V4__session_read_models.sql")) {
            String ddl = new String(java.util.Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8)
                    .replaceAll("(?m)^--[^\\r\\n]*", "")
                    .replaceAll("(?i)\\) ENGINE=InnoDB[^;]*", ")")
                    .replaceAll("(?i)UNIQUE KEY \\w+\\s*\\(", "UNIQUE (")
                    .replaceAll(",\\s*KEY \\w+ \\([^)]*\\)", "");
            for (String statement : ddl.split(";")) if (!statement.isBlank()) jdbc.execute(statement);
        } catch (java.io.IOException error) { throw new java.io.UncheckedIOException(error); }
        try (var input = getClass().getResourceAsStream("/db/mysql/V20__chat_answer_actions.sql")) {
            String ddl = new String(java.util.Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8)
                    .replaceAll("(?m)^--[^\\r\\n]*", "").replaceAll("(?i)\\) ENGINE=InnoDB[^;]*", ")")
                    .replaceAll("(?i)UNIQUE KEY \\w+\\s*\\(", "UNIQUE (").replaceAll(",\\s*KEY \\w+ \\([^)]*\\)", "");
            for (String statement : ddl.split(";")) if (!statement.isBlank()) jdbc.execute(statement);
        } catch (java.io.IOException error) { throw new java.io.UncheckedIOException(error); }
        try (var input = getClass().getResourceAsStream("/db/mysql/V21__chat_share.sql")) {
            String ddl = new String(java.util.Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8)
                    .replace(" CHARACTER SET ascii COLLATE ascii_bin", "")
                    .replaceAll("(?m)^--[^\\r\\n]*", "").replaceAll("(?i)\\) ENGINE=InnoDB[^;]*", ")")
                    .replaceAll("(?i)UNIQUE KEY \\w+\\s*\\(", "UNIQUE (");
            for (String statement : ddl.split(";")) if (!statement.isBlank()) jdbc.execute(statement);
        } catch (java.io.IOException error) { throw new java.io.UncheckedIOException(error); }
        }
        var configuration = new com.baomidou.mybatisplus.core.MybatisConfiguration(new Environment("chat-test", new SpringManagedTransactionFactory(), source));
        var global = new com.baomidou.mybatisplus.core.config.GlobalConfig();
        global.setBanner(false); global.setDbConfig(new com.baomidou.mybatisplus.core.config.GlobalConfig.DbConfig());
        global.setMetaObjectHandler(new com.beyondzy.demo.config.mybatis.MybatisPlusMetaObjectHandler());
        com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils.setGlobalConfig(configuration, global);
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(DisplayMapper.class);
        configuration.addMapper(ReadModelMapper.class);
        configuration.addMapper(com.beyondzy.demo.mapper.chat.ChatAnswerVariantMapper.class);
        configuration.addMapper(com.beyondzy.demo.mapper.chat.ChatAnswerFeedbackMapper.class);
        configuration.addMapper(com.beyondzy.demo.mapper.chat.ChatShareMapper.class);
        configuration.addMapper(com.beyondzy.demo.mapper.session.AgentSessionMapper.class);
        var session = new SqlSessionTemplate(new com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder().build(configuration));
        answerVersions = session.getMapper(com.beyondzy.demo.mapper.chat.ChatAnswerVariantMapper.class);
        answerFeedback = session.getMapper(com.beyondzy.demo.mapper.chat.ChatAnswerFeedbackMapper.class);
        shares = session.getMapper(com.beyondzy.demo.mapper.chat.ChatShareMapper.class);
        var tx = new DataSourceTransactionManager(source);
        agentSessions = new com.beyondzy.demo.service.session.impl.AgentSessionServiceImpl(
                session.getMapper(com.beyondzy.demo.mapper.session.AgentSessionMapper.class));
        display = proxy(new DisplayIndexServiceImpl(session.getMapper(DisplayMapper.class)), tx);
        readModels = proxy(new ReadModelPersistenceServiceImpl(session.getMapper(ReadModelMapper.class)), tx);
    }

    public static com.beyondzy.demo.config.chat.OpenUiPolicy openUiPolicy() {
        return new com.beyondzy.demo.config.chat.OpenUiPolicy(true, com.beyondzy.demo.enums.chat.OpenUiGenerationMode.INLINE,
                true, true, true, true, java.util.Set.of("1"), "isolated-test");
    }

    public ChatSessions sessions(Path workspace, Model model) {
        var logs = new WorkspaceSessionLogStore(new LocalFilesystem(workspace));
        return new ChatSessions(workspace, model, logs, "1", display, readModels, null, List.of(noteTool(workspace)), null, null, null, null, 100, openUiPolicy());
    }

    public ChatSessions sessionsWithDirectory(Path workspace, Model model) {
        return sessionsWithDirectory(workspace, model, List.of());
    }

    public ChatSessions sessionsWithDirectory(Path workspace, Model model, List<McpServer> additional) {
        return sessionsWithDirectory(workspace, model, additional, openUiPolicy());
    }
    public ChatSessions sessionsWithDirectory(Path workspace, Model model, List<McpServer> additional, com.beyondzy.demo.config.chat.OpenUiPolicy policy) {
        return sessionsWithDirectory(workspace, model, additional, policy, List.of());
    }
    public ChatSessions sessionsWithDirectory(Path workspace, Model model, List<McpServer> additional, com.beyondzy.demo.config.chat.OpenUiPolicy policy,
            List<io.agentscope.core.middleware.MiddlewareBase> middleware) {
        var servers = new java.util.ArrayList<McpServer>(); servers.add(noteTool(workspace)); servers.addAll(additional);
        return new ChatSessions(workspace, model, new WorkspaceSessionLogStore(new LocalFilesystem(workspace)),
                "1", display, readModels, agentSessions, servers, null, null, middleware, null, 100, policy);
    }

    public static McpServer noteTool(Path workspace) {
        return new McpServer() {
            public String id() { return "test-notes"; }
            public boolean supportsOperation(String name,String user,Map<String,Object> args) {
                return "1".equals(user) && "write_note".equals(name) && args.keySet().equals(java.util.Set.of("path","content"))
                        && args.get("path") instanceof String path && path.matches("[a-zA-Z0-9_-]+[.]txt")
                        && args.get("content") instanceof String text && text.length()<=1000;
            }
            public List<McpToolDefinition> listTools() {
                return List.of(new McpToolDefinition("write_note", "写入测试笔记",
                        Map.of("type", "object", "properties", Map.of("path", Map.of("type", "string","readOnly",true),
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

    @Override public void close() { if (!isolatedMysql) jdbc.execute("SHUTDOWN"); }
}
