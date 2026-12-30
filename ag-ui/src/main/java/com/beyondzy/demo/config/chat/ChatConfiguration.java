package com.beyondzy.demo.config.chat;

import com.beyondzy.demo.config.langfuse.LangfuseTracing;
import com.beyondzy.demo.config.skill.SkillJdbc;
import com.beyondzy.demo.config.skill.VersionedSkillRepository;
import com.beyondzy.demo.mapper.skill.AgentSkillMapper;
import com.beyondzy.demo.mapper.skill.SkillVersionMapper;
import com.beyondzy.demo.mapper.skill.SkillVersionFileMapper;
import com.beyondzy.demo.domain.user.UserBean;
import com.beyondzy.demo.mcp.McpServer;
import com.beyondzy.demo.service.agent.WorkspaceOwner;
import com.beyondzy.demo.mcp.mantianxing.MantianxingMcpClient;
import com.beyondzy.demo.service.mcp.*;
import java.time.Duration;
import com.beyondzy.demo.service.session.AgentSessionService;
import com.beyondzy.demo.service.chat.ChatFileService;
import com.beyondzy.demo.service.chat.impl.LocalChatFiles;
import com.beyondzy.demo.session.ChatSessions;
import io.agentscope.core.skill.repository.AgentSkillRepository;
import io.agentscope.extensions.jdbc.dialect.AbstractJdbcDialect;
import io.agentscope.extensions.jdbc.skill.JdbcAgentSkillRepository;
import javax.sql.DataSource;
import com.beyondzy.demo.service.display.DisplayIndexService;
import com.beyondzy.demo.service.readmodel.ReadModelPersistenceService;
import com.beyondzy.demo.service.skill.SkillVisibilityService;
import com.beyondzy.demo.service.user.UserService;
import io.agentscope.core.model.Model;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import java.nio.file.Path;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 运行时装配：模型客户端 + 会话管理器。
 *
 * <p>SessionLog 使用官方 {@code WorkspaceSessionLogStore}，按 {@code IsolationScope.USER}
 * 写到 {@code chat.workspace/<userId>/.agentscope-runtime/}。
 * 模型走 DashScope 的 OpenAI 兼容端点，由 baseUrl + endpointPath 拼成 /chat/completions。
 */
@Configuration(proxyBeanMethods = false)
public class ChatConfiguration {

    /** 在会话管理器初始化后启动，关闭时先停清理。单个会话事实异常时留存原件。 */
    @Bean(destroyMethod = "shutdownNow")
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "chat.files.enabled", havingValue = "true")
    java.util.concurrent.ScheduledExecutorService chatFileCleanup(ChatSessions sessions, ChatFileService files) {
        var logger = org.slf4j.LoggerFactory.getLogger(LocalChatFiles.class);
        var worker = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().daemon().name("chat-file-cleanup").factory());
        worker.scheduleWithFixedDelay(() -> {
            try {
                for (var scope : files.scopes()) {
                    if (Thread.currentThread().isInterrupted()) break;
                    try {
                        sessions.cleanupFiles(scope);
                    } catch (RuntimeException error) {
                        logger.warn("文件清理跳过异常会话，原因 {}", error.getClass().getSimpleName());
                    }
                }
            } catch (RuntimeException error) {
                logger.warn("文件目录扫描失败，原因 {}", error.getClass().getSimpleName());
            }
        }, 1, 15, java.util.concurrent.TimeUnit.MINUTES);
        return worker;
    }

    @Bean
    ChatFileFormats chatFileFormats(@Value("${chat.files.csv-enabled:false}") boolean csv,
            @Value("${chat.files.docx-enabled:false}") boolean docx,
            @Value("${chat.files.pdf-enabled:false}") boolean pdf,
            @Value("${chat.files.txt-enabled:false}") boolean txt,
            @Value("${chat.files.md-enabled:false}") boolean md,
            @Value("${chat.files.html-enabled:false}") boolean html) {
        var enabled = new java.util.HashSet<String>();
        enabled.add("xlsx");
        java.util.Map.of("csv", csv, "docx", docx, "pdf", pdf, "txt", txt, "md", md, "html", html)
                .forEach((format, on) -> { if (on) enabled.add(format); });
        return new ChatFileFormats(enabled);
    }

    @Bean
    ChatFileService chatFiles(ChatFileFormats formats, ChatFileSettings settings, AgentSessionService directory, UserService users,
            @Value("${chat.files.max-count:100}") int count,
            @Value("${chat.files.max-user-bytes:524288000}") long bytes,
            @Value("${chat.files.reserve-bytes:1073741824}") long reserve,
            @Value("${chat.files.max-expanded-bytes:104857600}") long expanded,
            @Value("${chat.files.max-entries:2048}") int entries) {
        return new LocalChatFiles(settings, directory, users, java.time.Clock.systemUTC(),
                new LocalChatFiles.Limits(count, bytes, reserve, expanded, entries), formats);
    }

    @Bean
    ChatFileSettings chatFileSettings(@Value("${chat.files.enabled:false}") boolean enabled,
            @Value("${chat.files.download-enabled:false}") boolean download,
            @Value("${chat.files.root:}") String root, @Value("${chat.files.image:}") String image,
            @Value("${chat.workspace}") String workspace, DataSource source) throws java.io.IOException {
        return ChatFileSettings.validate(enabled, download, root, image, workspace,
                System.getProperty("agentscope.state.home"), source);
    }

    @Bean
    HtmlUiPolicy htmlUiPolicy(@Value("${chat.html-ui.generation-enabled:false}") boolean generation,
            @Value("${chat.html-ui.render-enabled:false}") boolean render,
            @Value("${chat.html-ui.pc-enabled:false}") boolean pc,
            @Value("${chat.html-ui.h5-enabled:false}") boolean h5,
            @Value("${chat.html-ui.rollout-user-ids:}") String ids,
            @Value("${chat.html-ui.policy-revision:html-ui-disabled-v1}") String revision,
            @Value("${langfuse.enabled:false}") boolean tracing) {
        var policy = new HtmlUiPolicy(generation, render, pc, h5,
                java.util.Arrays.stream(ids.split(",")).map(String::strip).filter(v -> !v.isEmpty())
                        .collect(java.util.stream.Collectors.toUnmodifiableSet()), revision);
        policy.validateTracing(tracing);
        return policy;
    }

    @Bean
    OpenUiPolicy openUiPolicy(@Value("${chat.openui.generation-enabled:true}") boolean generation,
            @Value("${chat.openui.generation-mode:on-demand}") String mode,
            @Value("${chat.openui.render-enabled:true}") boolean render,
            @Value("${chat.openui.interaction-enabled:true}") boolean interaction,
            @Value("${chat.openui.pc-enabled:true}") boolean pc,
            @Value("${chat.openui.h5-enabled:true}") boolean h5,
            @Value("${chat.openui.rollout-user-ids:*}") String ids,
            @Value("${chat.openui.policy-revision:default-all-authenticated-v1}") String revision) {
        return new OpenUiPolicy(generation, com.beyondzy.demo.enums.chat.OpenUiGenerationMode.fromCode(mode), render,
                interaction, pc, h5, java.util.Arrays.stream(ids.split(",")).map(String::strip).filter(v -> !v.isEmpty())
                    .collect(java.util.stream.Collectors.toUnmodifiableSet()), revision);
    }

    @Bean
    com.beyondzy.demo.service.chat.HtmlArtifactService htmlArtifactService(
            @Value("${chat.workspace}") String workspace, AgentSessionService sessions, HtmlUiPolicy policy) {
        return new com.beyondzy.demo.service.chat.impl.HtmlArtifactServiceImpl(Path.of(workspace), sessions,
                SkillJdbc.SESSION_AGENT, policy::canGenerate, policy::canRender);
    }

    @Bean
    AbstractJdbcDialect skillDialect(DataSource dataSource) {
        return SkillJdbc.dialect(dataSource);
    }

    /** 只读。管理端用自己的 SQL 写技能，这里的 save 不会改行。 */
    @Bean(destroyMethod = "close")
    AgentSkillRepository skillRepository(DataSource dataSource, AbstractJdbcDialect skillDialect,
            AgentSkillMapper bindings, SkillVersionMapper versions , SkillVersionFileMapper files,
            SkillVisibilityService visibility) {
        return new VersionedSkillRepository(new JdbcAgentSkillRepository(dataSource, skillDialect, false),
                bindings, versions, files, visibility);
    }

    @Bean(destroyMethod = "close")
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="chat.specialists.enabled",havingValue="true")
    WorkspaceOwner workspaceOwner(@Value("${chat.workspace}") String workspace,
            @Value("${chat.specialists.takeover-wait-seconds:0}") int waitSeconds) throws java.io.IOException, InterruptedException {
        return WorkspaceOwner.acquire(Path.of(workspace),waitSeconds);
    }

    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="chat.specialists.enabled",havingValue="true")
    com.beyondzy.demo.service.agent.WorkCoordinator workCoordinator(
            WorkspaceOwner owner,
            com.beyondzy.demo.mapper.agent.SpecialistMapper mapper,
            com.beyondzy.demo.service.agent.SpecialistCatalog catalog, AgentSessionService directory,
            ObjectProvider<com.beyondzy.demo.service.agent.SpecialistRuntime> runtime) {
        // 协调器先取得工作区所有权，之后才能构造主会话和岗位调度器。Spring 按反向依赖释放。
        return new com.beyondzy.demo.service.agent.WorkCoordinator(mapper,catalog,directory,runtime::getObject);
    }

    @Bean(destroyMethod = "close")
    ChatSessions sessions(
            ChatFileSettings files,
            ChatFileService fileService,
            @Value("${chat.files.spreadsheet-sha256:}") String spreadsheetHash,
            @Value("${chat.files.document-sha256:}") String documentHash,
            @Value("${chat.files.pdf-sha256:}") String pdfHash,
            DisplayIndexService displayIndex,
            ReadModelPersistenceService readModelPersistence,
            AgentSessionService agentSessionService,
            @Value("${chat.base-url}") String baseUrl,
            @Value("${chat.endpoint-path:/chat/completions}") String endpointPath,
            @Value("${chat.model}") String modelName,
            @Value("${chat.api-key}") String key,
            @Value("${chat.workspace}") String workspace,
            UserService users,
            ObjectProvider<McpServer> mcpServers,
            ObjectProvider<com.beyondzy.demo.service.agent.WorkCoordinator> coordinator,
            AgentSkillRepository skillRepository,
            SkillVisibilityService skillVisibility,
            LangfuseTracing langfuseTracing,
            @Value("${chat.projection-poll-millis:100}") long pollMillis, OpenUiPolicy openUiPolicy, HtmlUiPolicy htmlUiPolicy,
            com.beyondzy.demo.service.chat.HtmlArtifactService htmlArtifacts) {
        var office = files.enabled() ? new OfficeSandboxFactory(files, fileService, agentSessionService, users,
                java.util.Map.of("spreadsheet", spreadsheetHash, "document", documentHash, "pdf", pdfHash)) : null;
        // 真实模型必须提供 API key，缺失直接报错，不静默降级
        if (key.isBlank()) {
            throw new IllegalArgumentException("未配置 chat.api-key，无法连接模型");
        }
        Model model =
                OpenAIChatModel.builder()
                        .apiKey(key)
                        .baseUrl(baseUrl)
                        .endpointPath(endpointPath)
                        .modelName(modelName)
                        .stream(true) // 开启流式，产生 committed 的 model/chunk 事件供增量重放
                        .build();
        // sessionLogStore 传 null：由 ChatSessions 按官方 USER 工作区创建日志后端。
        // 启动时会扫描已有用户目录并恢复调度；请求期 userId 仍由 UserContext 覆盖。
        var middleware = new java.util.ArrayList<io.agentscope.core.middleware.MiddlewareBase>(langfuseTracing.middlewares());
        coordinator.ifAvailable(c -> middleware.add(new DelegationTools(c)));
        return new ChatSessions(Path.of(workspace), model,
                null, "1", displayIndex, readModelPersistence, agentSessionService, mcpServers.orderedStream().toList(),
                skillRepository, users, middleware, skillVisibility, pollMillis, openUiPolicy,
                htmlUiPolicy, htmlArtifacts, fileService, office);
    }

    /** 同一个实例同时给聊天和技能目录用，避免目录再造一套发现结果。 */
    @Bean
    McpServer mantianxingMcp(
            UserService users,
            McpRegistry registry,
            McpManagementService management,
            McpInvocationGuard guard,
            com.beyondzy.demo.service.permission.PermissionToolAccessService permissions,
            com.beyondzy.demo.service.mcp.McpApprovalPolicyService approvalPolicies,
            @Value("${mcp.environment:未配置}") String environment,
            @Value("${mcp.endpoint:}") String mcpEndpoint,
            @Value("${mcp.app-key:}") String mcpAppKey,
            @Value("${mcp.secret:}") String mcpSecret,
            @Value("${mcp.discovery-phone:}") String mcpDiscoveryPhone) {
        if (!hasText(mcpEndpoint) || !hasText(mcpAppKey) || !hasText(mcpSecret)) return null;
        MantianxingMcpClient client = new MantianxingMcpClient(mcpEndpoint, mcpAppKey, mcpSecret,
                Duration.ofSeconds(15), mcpDiscoveryPhone, userId -> phoneOf(users,userId),guard);
        registry.register(client,new McpRegistry.Descriptor("满天星 OA · 会议服务",mcpEndpoint,
                "Streamable HTTP","应用签名 · 凭证已配置",environment));
        return new ManagedMcpServer(client,management,registry,permissions,approvalPolicies);
    }

    private static String phoneOf(UserService users, String userId) {
        if (userId == null || userId.isBlank() || !userId.chars().allMatch(Character::isDigit)) return null;
        UserBean user = users.findById(Long.parseLong(userId));
        if (user == null || user.getPhone() == null || user.getPhone().isBlank()) return null;
        return user.getPhone().strip();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
