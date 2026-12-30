package com.beyondzy.demo.session;

import com.beyondzy.demo.exception.session.SessionNotFoundException;

import com.beyondzy.demo.service.session.AgentSessionService;

import com.beyondzy.demo.contract.UserContext;
import com.beyondzy.demo.mcp.McpBoundTool;
import com.beyondzy.demo.mcp.McpServer;
import com.beyondzy.demo.mcp.McpToolMount;
import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionRule;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.model.Model;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.session.SessionInbox;
import io.agentscope.core.session.SessionLog;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.session.AgentSession;
import io.agentscope.core.session.SessionKey;
import io.agentscope.core.session.SessionLogStore;
import com.beyondzy.demo.service.display.DisplayIndexService;
import com.beyondzy.demo.display.DisplayViewStore;
import com.beyondzy.demo.readmodel.ChatHistory;
import com.beyondzy.demo.readmodel.ProjectionService;
import com.beyondzy.demo.service.readmodel.ReadModelPersistenceService;
import com.beyondzy.demo.contract.ThreadView;
import com.beyondzy.demo.readmodel.ThreadViewAssembler;
import com.beyondzy.demo.tools.ClockTools;
import com.beyondzy.demo.tools.CurrentUserTool;
import com.beyondzy.demo.service.user.UserService;
import com.beyondzy.demo.service.chat.ChatFileService;
import com.beyondzy.demo.config.chat.OfficeSandboxFactory;
import com.beyondzy.demo.config.chat.FileTurnMiddleware;
import com.beyondzy.demo.service.chat.impl.LocalArtifactDeliveryTarget;
import com.beyondzy.demo.service.chat.ChatFileService.Scope;
import com.beyondzy.demo.config.skill.SkillJdbc;
import com.beyondzy.demo.config.skill.VersionedSkillRepository;
import com.beyondzy.demo.config.skill.SkillTurnMiddleware;
import com.beyondzy.demo.config.skill.SkillTurn;
import com.beyondzy.demo.service.skill.SkillVisibilityService;
import io.agentscope.core.middleware.MiddlewareBase;
import com.beyondzy.demo.config.chat.DelegationTools;
import io.agentscope.core.skill.SkillFilter;
import io.agentscope.core.skill.repository.AgentSkillRepository;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 会话管理器：单个本地进程持有执行；HTTP 接收命令，SSE 只观察持久事实。
 *
 * <p>本类提供快照、提交、增量与首轮工具审批；steer、inject 与执行中取消不在本轮范围。
 */
public final class ChatSessions implements AutoCloseable {
    private static final Logger logger = LoggerFactory.getLogger(ChatSessions.class);
    private static final String AGENT = SkillJdbc.SESSION_AGENT;
    private final HitlService hitl = new HitlService();
    private final HarnessAgent agent;
    private final List<String> mcpToolNames;
    private final List<McpBoundTool> mountedTools;

    /** 岗位只复制已发现工具的定义，不能再次触发启动发现或覆盖进程注册表。 */
    public List<McpBoundTool> mountedTools() { return mountedTools; }
    private final java.util.Set<String> approvalUpgraded = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final SessionLogStore store;
    private final DelegationTools delegationTools;
    private final UserWorkspaceLog userLog;
    private final String defaultUserId;
    private final AgentSessionService agentSessions;
    private final UserService users;
    private final ChatFileService files;
    private final OfficeSandboxFactory office;
    private final boolean rollback;
    private final ThreadTitleGenerator titleGenerator;
    private final ThreadCatalog catalog;
    private final DisplayViewStore displayViews;
    private final ProjectionService projection;
    private final VersionedSkillRepository chatSkills;
    private final String retrievalTool;
    private final Model model;
    public Model model() { return model; }
    private final java.util.Set<String> rewriting = new java.util.HashSet<>();
    public record SkillOption(String name, String description, String contentHash) {}

    public ProjectionService projection() { return projection; }
    private final java.util.concurrent.atomic.LongAdder viewIndexHits = new java.util.concurrent.atomic.LongAdder();
    private final java.util.concurrent.atomic.LongAdder viewBuilds = new java.util.concurrent.atomic.LongAdder();

    /** 本进程基础视图读取计数，供性能诊断区分索引命中与日志重建。 */
    record ViewReadStats(long indexHits, long builds) {}

    ViewReadStats viewReadStats() {
        return new ViewReadStats(viewIndexHits.sum(), viewBuilds.sum());
    }
    private final String modelName;
    private record CachedSnapshot(long seq, ChatHistory.Replay value) {}
    private final Map<String, CachedSnapshot> snapshots = java.util.Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, CachedSnapshot> eldest) {
                    return size() > 16;
                }
            });

    /** 审批视图只依赖已提交水位；水位不变时不必重复扫描日志与 Inbox。 */
    private record CachedInteractions(long logSeq, long inboxSeq, boolean active, String owner,
                                      Map<String, HitlService.Interaction> value) {}
    private final Map<String, CachedInteractions> interactionViews = java.util.Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, CachedInteractions> eldest) {
                    return size() > 16;
                }
            });

    /** 已完成会话的最新建模任务可直接复用；未结束任务不缓存，避免租约过期后返回过期状态。 */
    private record CachedTask(long logSeq, long inboxSeq, AgentSession.Task value) {}
    private final Map<String, CachedTask> latestTasks = java.util.Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, CachedTask> eldest) {
                    return size() > 16;
                }
            });

    /** 只影响审批通知水位的事件；普通文本分片不参与比较。 */
    private static final java.util.Set<String> INTERACTION_EVENT_TYPES = java.util.Set.of(
            "interaction/requested", "interaction/resolved", "turn/cancelled",
            "inbox/started", "run/end");

    private static final class RevisionCursor {
        long seq;
        long interactionSeq;
    }
    private final Map<String, RevisionCursor> revisions = new java.util.concurrent.ConcurrentHashMap<>();

    private final com.beyondzy.demo.config.chat.OpenUiPolicy openUiPolicy;
    private final com.beyondzy.demo.config.chat.HtmlUiPolicy htmlUiPolicy;
    public com.beyondzy.demo.config.chat.HtmlUiPolicy htmlUiPolicy() { return htmlUiPolicy; }
    public Map<String, Object> fileCapabilities() {
        if (office != null && !files.formats().equals(com.beyondzy.demo.config.chat.ChatFileFormats.XLSX))
            return Map.of("uploadEnabled", files.enabled(), "downloadEnabled", files.downloadEnabled(),
                    "inputFormats", files.formats().allowed(false), "outputFormats", files.formats().allowed(true));
        return Map.of("uploadEnabled", office != null && files.enabled(),
                "downloadEnabled", files != null && files.downloadEnabled());
    }

    public com.beyondzy.demo.config.chat.OpenUiPolicy openUiPolicy() { return openUiPolicy; }

    public ChatSessions(Path workspace, Model model) {
        this(workspace, model, null, "local-user", null, null, null);
    }

    public ChatSessions(Path workspace, Model model,
            SessionLogStore sessionLogStore, String userId,
            DisplayIndexService displayIndex, ReadModelPersistenceService readModelPersistence) {
        this(workspace, model, sessionLogStore, userId, displayIndex, readModelPersistence, null);
    }

    public ChatSessions(Path workspace, Model model,
            SessionLogStore sessionLogStore, String userId,
            DisplayIndexService displayIndex, ReadModelPersistenceService readModelPersistence,
            AgentSessionService agentSessionService) {
        this(workspace, model, sessionLogStore, userId, displayIndex, readModelPersistence,
                agentSessionService, null);
    }

    public ChatSessions(Path workspace, Model model,
            SessionLogStore sessionLogStore, String userId,
            DisplayIndexService displayIndex, ReadModelPersistenceService readModelPersistence,
            AgentSessionService agentSessionService, List<McpServer> mcpServers) {
        this(workspace, model, sessionLogStore, userId, displayIndex, readModelPersistence,
                agentSessionService, mcpServers, null);
    }

    public ChatSessions(Path workspace, Model model,
            SessionLogStore sessionLogStore, String userId,
            DisplayIndexService displayIndex, ReadModelPersistenceService readModelPersistence,
            AgentSessionService agentSessionService, List<McpServer> mcpServers,
            AgentSkillRepository skillRepository) {
        this(workspace, model, sessionLogStore, userId, displayIndex, readModelPersistence,
                agentSessionService, mcpServers, skillRepository, null, null);
    }

    public ChatSessions(Path workspace, Model model,
            SessionLogStore sessionLogStore, String userId,
            DisplayIndexService displayIndex, ReadModelPersistenceService readModelPersistence,
            AgentSessionService agentSessionService, List<McpServer> mcpServers,
            AgentSkillRepository skillRepository, UserService users) {
        this(workspace, model, sessionLogStore, userId, displayIndex, readModelPersistence,
                agentSessionService, mcpServers, skillRepository, users, null, null);
    }

    public ChatSessions(Path workspace, Model model,
            SessionLogStore sessionLogStore, String userId,
            DisplayIndexService displayIndex, ReadModelPersistenceService readModelPersistence,
            AgentSessionService agentSessionService, List<McpServer> mcpServers,
            AgentSkillRepository skillRepository, UserService users,
            List<MiddlewareBase> tracingMiddlewares) {
        this(workspace, model, sessionLogStore, userId, displayIndex, readModelPersistence,
                agentSessionService, mcpServers, skillRepository, users, tracingMiddlewares, null);
    }

    public ChatSessions(Path workspace, Model model,
            SessionLogStore sessionLogStore, String userId,
            DisplayIndexService displayIndex, ReadModelPersistenceService readModelPersistence,
            AgentSessionService agentSessionService, List<McpServer> mcpServers,
            AgentSkillRepository skillRepository, UserService users,
            List<MiddlewareBase> tracingMiddlewares, SkillVisibilityService skillVisibility) {
        this(workspace, model, sessionLogStore, userId, displayIndex, readModelPersistence,
                agentSessionService, mcpServers, skillRepository, users, tracingMiddlewares, skillVisibility, 100);
    }

    public ChatSessions(Path workspace, Model model,
            SessionLogStore sessionLogStore, String userId,
            DisplayIndexService displayIndex, ReadModelPersistenceService readModelPersistence,
            AgentSessionService agentSessionService, List<McpServer> mcpServers,
            AgentSkillRepository skillRepository, UserService users,
            List<MiddlewareBase> tracingMiddlewares, SkillVisibilityService skillVisibility, long pollMillis) {
        this(workspace, model, sessionLogStore, userId, displayIndex, readModelPersistence, agentSessionService,
                mcpServers, skillRepository, users, tracingMiddlewares, skillVisibility, pollMillis,
                com.beyondzy.demo.config.chat.OpenUiPolicy.disabled());
    }

    public ChatSessions(Path workspace, Model model, SessionLogStore sessionLogStore, String userId,
            DisplayIndexService displayIndex, ReadModelPersistenceService readModelPersistence,
            AgentSessionService agentSessionService, List<McpServer> mcpServers, AgentSkillRepository skillRepository,
            UserService users, List<MiddlewareBase> tracingMiddlewares, SkillVisibilityService skillVisibility, long pollMillis,
            com.beyondzy.demo.config.chat.OpenUiPolicy openUiPolicy) {
        this(workspace, model, sessionLogStore, userId, displayIndex, readModelPersistence, agentSessionService,
                mcpServers, skillRepository, users, tracingMiddlewares, skillVisibility, pollMillis, openUiPolicy,
                com.beyondzy.demo.config.chat.HtmlUiPolicy.disabled());
    }

    public ChatSessions(Path workspace, Model model, SessionLogStore sessionLogStore, String userId,
            DisplayIndexService displayIndex, ReadModelPersistenceService readModelPersistence,
            AgentSessionService agentSessionService, List<McpServer> mcpServers, AgentSkillRepository skillRepository,
            UserService users, List<MiddlewareBase> tracingMiddlewares, SkillVisibilityService skillVisibility, long pollMillis,
            com.beyondzy.demo.config.chat.OpenUiPolicy openUiPolicy, com.beyondzy.demo.config.chat.HtmlUiPolicy htmlUiPolicy) {
        this(workspace, model, sessionLogStore, userId, displayIndex, readModelPersistence, agentSessionService,
                mcpServers, skillRepository, users, tracingMiddlewares, skillVisibility, pollMillis, openUiPolicy, htmlUiPolicy,
                agentSessionService == null ? null : new com.beyondzy.demo.service.chat.impl.HtmlArtifactServiceImpl(workspace, agentSessionService, AGENT,
                        htmlUiPolicy::canGenerate, htmlUiPolicy::canRender));
    }

    public ChatSessions(Path workspace, Model model, SessionLogStore sessionLogStore, String userId,
            DisplayIndexService displayIndex, ReadModelPersistenceService readModelPersistence,
            AgentSessionService agentSessionService, List<McpServer> mcpServers, AgentSkillRepository skillRepository,
            UserService users, List<MiddlewareBase> tracingMiddlewares, SkillVisibilityService skillVisibility, long pollMillis,
            com.beyondzy.demo.config.chat.OpenUiPolicy openUiPolicy, com.beyondzy.demo.config.chat.HtmlUiPolicy htmlUiPolicy,
            com.beyondzy.demo.service.chat.HtmlArtifactService htmlArtifacts) {
        this(workspace, model, sessionLogStore, userId, displayIndex, readModelPersistence, agentSessionService,
                mcpServers, skillRepository, users, tracingMiddlewares, skillVisibility, pollMillis, openUiPolicy,
                htmlUiPolicy, htmlArtifacts, null);
    }

    public ChatSessions(Path workspace, Model model, SessionLogStore sessionLogStore, String userId,
            DisplayIndexService displayIndex, ReadModelPersistenceService readModelPersistence,
            AgentSessionService agentSessionService, List<McpServer> mcpServers, AgentSkillRepository skillRepository,
            UserService users, List<MiddlewareBase> tracingMiddlewares, SkillVisibilityService skillVisibility, long pollMillis,
            com.beyondzy.demo.config.chat.OpenUiPolicy openUiPolicy, com.beyondzy.demo.config.chat.HtmlUiPolicy htmlUiPolicy,
            com.beyondzy.demo.service.chat.HtmlArtifactService htmlArtifacts, ChatFileService files) {
        this(workspace, model, sessionLogStore, userId, displayIndex, readModelPersistence, agentSessionService,
                mcpServers, skillRepository, users, tracingMiddlewares, skillVisibility, pollMillis, openUiPolicy,
                htmlUiPolicy, htmlArtifacts, files, null);
    }

    public ChatSessions(Path workspace, Model model, SessionLogStore sessionLogStore, String userId,
            DisplayIndexService displayIndex, ReadModelPersistenceService readModelPersistence,
            AgentSessionService agentSessionService, List<McpServer> mcpServers, AgentSkillRepository skillRepository,
            UserService users, List<MiddlewareBase> tracingMiddlewares, SkillVisibilityService skillVisibility, long pollMillis,
            com.beyondzy.demo.config.chat.OpenUiPolicy openUiPolicy, com.beyondzy.demo.config.chat.HtmlUiPolicy htmlUiPolicy,
            com.beyondzy.demo.service.chat.HtmlArtifactService htmlArtifacts, ChatFileService files, OfficeSandboxFactory office) {
        this.office = office;
        this.rollback = office == null && java.nio.file.Files.exists(workspace.resolve(".chat-files-instance"));
        this.files = files;
        this.htmlUiPolicy = htmlUiPolicy;
        this.openUiPolicy = openUiPolicy;
        if (readModelPersistence == null)
            throw new IllegalArgumentException("ChatSessions 需要读模型持久化服务");
        modelName = model.getModelName();
        this.model = model;
        chatSkills = skillRepository instanceof VersionedSkillRepository v ? v : null;
        this.defaultUserId = userId;
        this.agentSessions = agentSessionService;
        this.users = users;
        titleGenerator = new ThreadTitleGenerator(model, agentSessionService);
        // 未指定外部日志后端时，使用官方 WorkspaceSessionLogStore，并按用户分桶。
        if (sessionLogStore == null) {
            userLog = new UserWorkspaceLog(workspace);
            store = userLog.store();
        } else {
            userLog = null;
            store = sessionLogStore;
        }
        // 时钟用于将会议中的相对日期转换为绝对时间。
        Toolkit toolkit = office == null ? new Toolkit() :
                new Toolkit(io.agentscope.core.tool.ToolkitConfig.builder().parallel(false).build());
        delegationTools = tracingMiddlewares == null ? null : tracingMiddlewares.stream()
                .filter(DelegationTools.class::isInstance).map(DelegationTools.class::cast).findFirst().orElse(null);
        if (delegationTools != null) delegationTools.install(toolkit);
        toolkit.registerTool(new ClockTools());
        toolkit.registerTool(new com.beyondzy.demo.tools.UserChoiceTools());
        if (users != null) toolkit.registerAgentTool(new CurrentUserTool(users));
        if (office != null) {
            toolkit.registerTool(new LocalArtifactDeliveryTarget(office, files));
        }
        List<McpServer> servers = mcpServers == null ? List.of() : mcpServers;
        List<McpBoundTool> mcpTools = new ArrayList<>();
        for (McpServer server : servers) {
            try {
                mcpTools.addAll(McpToolMount.install(toolkit, server,
                        office == null ? java.util.Set.of() : FileTurnMiddleware.TOOLS));
            } catch (RuntimeException error) {
                logger.warn("MCP 服务 {} 工具发现失败，会话继续可用：{}", server.id(), error.toString());
            }
        }
        if (toolkit.getToolNames().contains(com.beyondzy.demo.config.chat.OpenUiPolicy.TOOL_NAME))
            throw new IllegalStateException("内部UI目录工具名称与已注册工具冲突");
        toolkit.registerAgentTool(new com.beyondzy.demo.tools.OpenUiCatalogTool());
        if (toolkit.getToolNames().contains(com.beyondzy.demo.config.chat.HtmlUiPolicy.TOOL_NAME))
            throw new IllegalStateException("内部HTML工具名称与已注册工具冲突");
        toolkit.registerAgentTool(new com.beyondzy.demo.tools.HtmlArtifactTool(htmlArtifacts, htmlUiPolicy));
        mountedTools = List.copyOf(mcpTools);
        boolean mcpToolsMounted = !mcpTools.isEmpty();
        if (!servers.isEmpty() && !mcpToolsMounted) {
            logger.warn("MCP 已配置，但没有挂上工具");
        } else if (mcpToolsMounted) {
            logger.info("本地 MCP 工具已挂载 {}", mcpTools.stream().map(McpBoundTool::getName).toList());
        }
        retrievalTool = mcpTools.stream().filter(McpBoundTool::isKnowledgeRetrieval)
                .map(McpBoundTool::getName).findFirst().orElse(null);
        var agentBuilder =
                HarnessAgent.builder()
                        .name("Session Chat")
                        .agentId(AGENT)
                        .model(model)
                        .middleware(new com.beyondzy.demo.config.chat.ThreadTitleMiddleware(context ->
                                titleGenerator.afterTurn(context.getUserId(), AGENT, context.getSessionId(),
                                        (String) context.get(io.agentscope.core.session.SessionRecorder.TURN_ID_KEY),
                                        () -> UserContext.call(context.getUserId(), () -> log(context.getSessionId())))))
                        .middleware(new SkillTurnMiddleware(AGENT, office == null ? skillVisibility : null,
                                chatSkills, this::turnSkillMetadata, retrievalTool, this::turnFacts,
                                skill -> office == null || office.approved(skill)))
                        .middleware(new com.beyondzy.demo.config.chat.OpenUiTurnMiddleware(this::turnUiMetadata, openUiPolicy, this::turnFacts))
                        .middleware(new com.beyondzy.demo.config.chat.HtmlUiTurnMiddleware(htmlUiPolicy, this::turnUiMetadata))
                        // 提示词只在真正挂上对应工具时启用，避免“有文案无工具”
                        .sysPrompt(systemPrompt(mcpToolsMounted))
                        .workspace(userLog == null ? workspace.toAbsolutePath() : userLog.root())
                        .sessionLogStore(store)
                        .toolkit(toolkit)
                        // MCP 的审批策略由工具权限检查动态读取；这里仅设置本地工具规则。
                        .permissionContext(office == null ? approvalPermissions() : approvalPermissions(true))
                        // 默认工作区技能仍然关闭，避免扫进工作目录里未登记的技能。
                        .disableWebTools()
                        .disableSubagents()
                        .disableDynamicSubagents()
                        .disableDefaultWorkspaceSkills()
                        .disableMemoryTools()
                        .disableMemoryHooks()
                        .disableToolsConfig()
                        .disableWorkspaceContext()
                        .disableAtPathExpansion()
                        .maxIters(mcpToolsMounted ? 16 : 8);
        // 仓库只读。装配期放空过滤器：这个实例被所有用户复用，可见范围要等每一轮再算。
        if (skillRepository != null) {
            agentBuilder.skillRepository(skillRepository).skillFilter(SkillFilter.none());
        }
        // 与日志后端共用同一份按用户分桶的 Filesystem，避免日志和工作区文件各写一处。
        if (office == null) {
            agentBuilder.disableShellTool().disableFilesystemTools();
            if (userLog != null) agentBuilder.abstractFilesystem(userLog.filesystem());
        } else {
            // SDK 内部消息总线使用空 RuntimeContext，不得进入沙箱文件系统的共享回退路径。
            var bus = new io.agentscope.harness.agent.filesystem.local.LocalFilesystem(
                    workspace.resolve(".office-bus").toAbsolutePath());
            agentBuilder.filesystem(office.spec()).maxIters(16).enableAgentTracingLog(false)
                    .messageBus(new io.agentscope.harness.agent.bus.WorkspaceMessageBus(bus, "messages"))
                    .asyncToolRegistry(new io.agentscope.harness.agent.bus.WorkspaceAsyncToolRegistry(bus, "async-tools"))
                    .instruction("office_files", FileTurnMiddleware.RULES + files.formats().instructions())
                    .compaction(io.agentscope.harness.agent.memory.compaction.CompactionConfig.builder()
                            .flushBeforeCompact(false).build())
                    .middleware(new FileTurnMiddleware(office, this::publishInputs));
        }
        // 先挂 OtelTracingMiddleware，再挂补属性的 middleware。列表前者在洋葱外层，后者才能写到已打开的 span。
        if (delegationTools == null) agentBuilder.middleware(DelegationTools.disabledGuard());
        if (tracingMiddlewares != null) {
            for (MiddlewareBase middleware : tracingMiddlewares) {
                if (middleware != null) {
                    agentBuilder.middleware(middleware);
                }
            }
        }
        agentBuilder.middleware(new com.beyondzy.demo.config.chat.ApprovalPresentationMiddleware(mcpTools, this::approvalFacts, context -> {
            if (users == null || context.getUserId() == null || !context.getUserId().matches("[0-9]{1,19}")) return Map.of();
            var user = users.findById(Long.parseLong(context.getUserId()));
            return user == null || user.getPhone() == null || user.getName() == null || user.getName().isBlank()
                    ? Map.of() : Map.of(user.getPhone(), user.getName());
        }));
        agent = agentBuilder.build();
        // 工具在 build 前装入 Toolkit，由 Harness 复制进运行时注册表；本轮不在运行中刷新或切换。
        mcpToolNames = mcpTools.stream().map(McpBoundTool::getName).toList();
        catalog = new ThreadCatalog(this::activeUserId, this::list, ids -> {
            if (agentSessions != null) agentSessions.assertAccessible(Long.parseLong(activeUserId()), AGENT, ids);
        }, id -> agent.sessionLog(identity(id)), displayIndex);
        displayViews = new DisplayViewStore(displayIndex);
        // 启动时恢复已落盘会话。用户工作区按目录逐个用户开启，不能只用种子用户去列。
        if (rollback) {
            logger.info("文件实例回退，跳过未完成任务自动调度");
        } else if (userLog != null) {
            userLog.userIds().forEach(this::startStored);
        } else {
            list().forEach(id -> startOne(activeUserId(), new SessionKey(activeUserId(), AGENT, id)));
        }
        projection = new ProjectionService(this::log, readModelPersistence, pollMillis);
    }

    /**
     * 本地工具规则。MCP 审批由管理员配置，不能固化到会话 checkpoint。
     */
    private static PermissionContextState approvalPermissions() {
        return approvalPermissions(false);
    }

    private static PermissionContextState approvalPermissions(boolean office) {
        var rules = PermissionContextState.builder()
                .addAllowRule(com.beyondzy.demo.tools.UserChoiceTools.NAME, new PermissionRule(
                        com.beyondzy.demo.tools.UserChoiceTools.NAME, null, PermissionBehavior.ALLOW, "用户业务选择"))
                .addAllowRule(com.beyondzy.demo.config.chat.OpenUiPolicy.TOOL_NAME, new PermissionRule(
                        com.beyondzy.demo.config.chat.OpenUiPolicy.TOOL_NAME, null, PermissionBehavior.ALLOW, "平台只读界面规范"))
                .addAllowRule("get_current_user", new PermissionRule(
                        "get_current_user", null, PermissionBehavior.ALLOW, "读取当前登录用户"))
                .addAllowRule("get_current_time", new PermissionRule(
                        "get_current_time", null, PermissionBehavior.ALLOW, "读取当前时间"));
        if (office) for (String name : FileTurnMiddleware.TOOLS)
            rules.addAllowRule(name, new PermissionRule(name, null, PermissionBehavior.ALLOW, "受控办公沙箱"));
        return rules.build();
    }

    public String modelName() {
        return modelName;
    }

    /**
     * 未挂上本地 MCP 时保持原提示词。工具真正挂上之后才补充确认和失败说明。
     */
    public static String systemPrompt(boolean mcpTools) {
        String base = "你是一个简洁的聊天助手，始终用与用户相同的语言回复。不要编造工具返回的数据。"
                + "调用工具只传该工具参数定义中的字段，不要混用其他工具的参数；无参数工具传 {}。"
                + "工具明确返回参数校验失败时，根据该工具定义修正参数后再调用；同样的校验错误不要原样重复调用。业务执行失败或结果未知不属于参数校验失败，不得据此盲目重试写操作。"
                + "缺少普通信息时直接聊天提问并结束本轮，用户补充后继续办理，不要重复询问已知信息。"
                + "需要用户选择有限方案或确认对象时，调用 request_user_choice；选项必须有唯一id和label。用户选择不替代平台要求的工具审批。"
                + "用户发来消息后，不要输出“任务已接收，正在等待回复”这类过渡状态，也不要把同样的话放进对话框、弹窗或提示条。有真实结果或必须补充的信息时再直接回复。";
        if (!mcpTools) return base;
        return base
                + "根据当前可用工具的描述和参数选择适合的能力，不要猜测工具名称或参数。"
                + "业务流程遵循当前可用技能和对应工具说明。工具调用是否需要页面审批由平台策略决定；需要审批时，聊天中的同意不能替代审批。"
                + "当前用户身份只来自登录账号。普通闲聊不要调用工具。";
    }

    /** 启动时挂上的本地 MCP 工具注册名。 */
    public List<String> mcpRegisteredTools() {
        return mcpToolNames;
    }

    public boolean mcpToolsMounted() {
        return !mcpToolNames.isEmpty();
    }

    /** 校验会话 id 合法：字母数字、下划线、连字符，1~80 位。 */
    static String id(String value) {
        if (value == null || !value.matches("[A-Za-z0-9_-]{1,80}"))
            throw new IllegalArgumentException("非法的会话 ID");
        return value;
    }

    private String activeUserId() {
        return UserContext.current().orElse(defaultUserId);
    }

    /** 身份上下文不读取技能库；执行快照由 SkillTurnMiddleware 在真正运行时准备。 */
    private RuntimeContext identity(String session) {
        return RuntimeContext.builder().userId(activeUserId()).sessionId(id(session)).build();
    }

    /**
     * 若会话已登记到其他用户则拒绝；未登记的新会话允许当前用户首次写入时认领。
     */
    /** 首次提交前只返回空态，既不登记也不探测日志、投影或 SDK 句柄。 */
    public boolean newFileThread(String sessionId) {
        if (office == null) return false;
        SessionAccess.requireActiveUser(users, SessionAccess.requireUserId(activeUserId()));
        return agentSessions.findUserId(AGENT, id(sessionId)) == null;
    }

    public void assertAccessible(String sessionId) {
        if (office != null) {
            SessionAccess.requireRegistered(agentSessions, AGENT, id(sessionId), activeUserId());
            return;
        }
        SessionAccess.assertOwnedOrNew(agentSessions, AGENT, id(sessionId), activeUserId());
    }

    public SessionLog log(String session) {
        assertAccessible(session);
        return agent.sessionLog(identity(session));
    }

    /** AG-UI 新会话尚无归属，不为获取提交前水位而打开未知日志。 */
    public long beforeSubmitSeq(String session) {
        if (office != null && !agentSessions.registeredAndVisible(
                SessionAccess.requireUserId(UserContext.require()), AGENT, id(session))) return 0;
        return log(session).head().seq();
    }

    AgentSession session(String id) {
        String checked = id(id);
        assertAccessible(checked);
        var context = office == null ? identity(checked) : office.bind(activeUserId(), checked);
        if (office == null && !rollback) upgradeApproval(context);
        return agent.session(context);
    }

    private AgentSession executionSession(String id) {
        var handle = session(id);
        // submit/respond 内部也会调用 start。回退后即使本轮无附件，也不能顺带唤醒旧任务。
        if (rollback && (!handle.pending().isEmpty() || hasUnfinishedTasks(handle)))
            throw new IllegalStateException("文件任务尚未收口，已暂停自动恢复");
        if (office != null) upgradeApproval(office.bind(activeUserId(), id));
        return handle;
    }

    private static boolean hasUnfinishedTasks(AgentSession handle) {
        // Task 取 run/end 的状态。取消待答只追加 turn/cancelled，不会重写已挂起的 run。
        // 仅豁免同一轮已明确取消的挂起记录，排队、运行中、异常中断及未知状态仍阻止恢复。
        var suspended = new java.util.HashSet<String>();
        for (var task : handle.tasks()) {
            if (Set.of("completed", "failed", "cancelled", "rejected").contains(task.status())) continue;
            if (!"suspended".equals(task.status())) return true;
            suspended.add(task.turnId());
        }
        if (suspended.isEmpty()) return false;
        for (var turn : io.agentscope.core.session.SessionTurns.read(handle.log()).turns()) {
            if ("cancelled".equals(turn.status())) suspended.remove(turn.turnId());
        }
        return !suspended.isEmpty();
    }

    private synchronized void upgradeApproval(RuntimeContext context) {
        String key = context.getUserId() + ":" + context.getSessionId();
        if (approvalUpgraded.contains(key)) return;
        McpPermissionUpgrade.normalize(agent, context);
        approvalUpgraded.add(key);
    }

    /** 提交时登记归属。消息接收后才更新目录时间并对列表可见。 */
    private void claim(String sessionId) {
        // 仅独立测试构造器允许没有持久目录。线上请求必须绑定真实用户。
        if (agentSessions == null && users == null) return;
        if (agentSessions == null) throw new SessionNotFoundException("会话不存在");
        long owner = SessionAccess.requireUserId(users == null ? activeUserId() : UserContext.require());
        if (users != null) SessionAccess.requireActiveUser(users, owner);
        agentSessions.register(owner, AGENT, sessionId);
        if (users != null) SessionAccess.requireActiveUser(users, owner);
    }

    private void startStored(String userId) {
        store.list(RuntimeContext.builder().userId(userId).build()).stream()
                .filter(key -> AGENT.equals(key.agentId()))
                .forEach(key -> startOne(userId, key));
    }

    private void startOne(String userId, SessionKey key) {
        try {
            var context = office == null ? storedContext(userId, key) : office.bind(userId, id(key.sessionId()));
            upgradeApproval(context);
            agent.session(context).start();
        } catch (RuntimeException failure) {
            if (office == null) throw failure;
            logger.warn("文件会话恢复被阻止，原因 {}", failure.getClass().getSimpleName());
        }
    }

    private static RuntimeContext storedContext(String userId, SessionKey key) {
        return RuntimeContext.builder().userId(userId).sessionId(key.sessionId()).build();
    }

    /** 列出本 agent 下所有已落盘的会话 id。 */
    public List<String> list() {
        return store.list(RuntimeContext.builder().userId(activeUserId()).build()).stream()
                .filter(key -> key.agentId().equals(AGENT))
                .map(key -> key.sessionId())
                .sorted()
                .toList();
    }

    public ThreadCatalog.Page threads(int limit, String cursor) {
        if (agentSessions == null) return catalog.page(limit, cursor);
        return ThreadCatalog.directory(agentSessions, Long.parseLong(activeUserId()), AGENT, limit, cursor);
    }

    public ThreadCatalog.Summary thread(String id) {
        if (agentSessions == null) return catalog.get(id);
        assertAccessible(id);
        var row = agentSessions.row(Long.parseLong(activeUserId()), AGENT, id);
        if (row != null && row.isHidden()) return null;
        if (row != null && row.getLastMessageTime() != null) return ThreadCatalog.summary(row);
        // 仅单会话读取兼容未回填的旧日志，不因查询自动认领。
        return withCustomTitle(catalog.get(id));
    }

    private AgentSessionService.Sidebar sidebar() {
        if (agentSessions == null) return AgentSessionService.Sidebar.empty();
        var value = agentSessions.sidebar(Long.parseLong(activeUserId()), AGENT);
        return value == null ? AgentSessionService.Sidebar.empty() : value;
    }

    public java.util.Set<String> pinnedThreads() { return sidebar().pinned(); }

    public record SharedMessage(String role, String text) {}
    public record ShareSnapshot(String title, long seq, List<SharedMessage> messages) {}

    /** 只导出已提交的用户问题和最终回答，禁止混入系统指令、工具结果或流式草稿。 */
    public synchronized ShareSnapshot shareSnapshot(String sessionId) {
        assertAccessible(sessionId);
        var summary = thread(sessionId);
        if (summary == null) throw new SessionNotFoundException("会话不存在");
        var log = log(sessionId); var head = log.head();
        if (pendingTask(sessionId) != null || head.leaseUntil() > System.currentTimeMillis()
                || !snapshot(sessionId).pending().isEmpty() || rewriting.contains(activeUserId() + ":" + sessionId))
            throw new IllegalStateException("请先完成当前对话中的任务，再分享");
        var messages = new java.util.LinkedHashMap<String, SharedMessage>();
        int size = 0;
        for (var event : ChatHistory.visibleEvents(log, head.seq())) {
            if (!java.util.Set.of("message/user", "turn/output").contains(event.type()) || event.data().get("message") == null) continue;
            var msg = io.agentscope.core.util.JsonUtils.getJsonCodec().convertValue(event.data().get("message"), Msg.class);
            if (!(event.type().equals("message/user") && msg.getRole() == MsgRole.USER
                    || com.beyondzy.demo.readmodel.ChatItems.isCompletedOutput(event) && msg.getRole() == MsgRole.ASSISTANT)) continue;
            String text = msg.getTextContent(); if (text.isBlank()) continue;
            size += text.length();
            if (size > 1000000 || messages.size() >= 2000) throw new IllegalArgumentException("对话过长，暂不支持完整分享");
            messages.put(msg.getId(), new SharedMessage(msg.getRole() == MsgRole.USER ? "user" : "assistant", text));
        }
        if (messages.isEmpty()) throw new IllegalArgumentException("暂无可分享的对话正文");
        if (head.seq() != log.head().seq()) throw new IllegalStateException("对话已变化，请重新预览");
        return new ShareSnapshot(summary.title(), head.seq(), List.copyOf(messages.values()));
    }

    public ThreadCatalog.Summary pinThread(String sessionId, boolean pinned) {
        assertAccessible(sessionId);
        if (thread(sessionId) == null || agentSessions == null) throw new SessionNotFoundException("会话不存在");
        agentSessions.pin(Long.parseLong(activeUserId()), AGENT, sessionId, pinned);
        return thread(sessionId);
    }

    /** 删除只隐藏用户目录，不清除执行日志；运行中的任务须先结束。 */
    public synchronized void hideThread(String sessionId) {
        assertAccessible(sessionId);
        if (sidebar().hidden().contains(sessionId)) return;
        if (thread(sessionId) == null || agentSessions == null) throw new SessionNotFoundException("会话不存在");
        var state = snapshot(sessionId);
        if (pendingTask(sessionId) != null || state.activeRun() != null || !state.pending().isEmpty()
                || rewriting.contains(activeUserId() + ":" + sessionId)) throw new IllegalStateException("请先结束当前任务，再删除对话");
        agentSessions.hide(Long.parseLong(activeUserId()), AGENT, sessionId);
    }

    public ThreadCatalog.Summary renameThread(String sessionId, String title) {
        String checkedId = id(sessionId);
        if (title == null || title.isBlank() || title.strip().length() > 100)
            throw new IllegalArgumentException("会话名称必须为 1 到 100 个字符");
        assertAccessible(checkedId);
        var summary = thread(checkedId);
        if (summary == null || agentSessions == null)
            throw new SessionNotFoundException("会话不存在");
        agentSessions.rename(Long.parseLong(activeUserId()), AGENT, checkedId, title.strip());
        return thread(checkedId);
    }

    private ThreadCatalog.Summary withCustomTitle(ThreadCatalog.Summary summary) {
        if (summary == null || agentSessions == null) return summary;
        return withCustomTitle(summary, agentSessions.title(Long.parseLong(activeUserId()), AGENT, summary.id()));
    }

    private static ThreadCatalog.Summary withCustomTitle(ThreadCatalog.Summary summary, String title) {
        if (title == null || title.isBlank()) return summary;
        return new ThreadCatalog.Summary(summary.id(), title, summary.createdAt(), summary.updatedAt(), summary.seq(), true, summary.pinned());
    }

    /** 事件通道读取单条持久标题，不重建整个目录。 */
    public String savedTitle(String sessionId) {
        var value = savedTitleState(sessionId);
        return value == null ? null : value.name();
    }

    public AgentSessionService.Title savedTitleState(String sessionId) {
        assertAccessible(sessionId);
        return agentSessions == null ? null : agentSessions.titleState(Long.parseLong(activeUserId()), AGENT, sessionId);
    }

    /** 现算快照：从已提交日志前缀重建消息/卡片视图（大纲 5.4.1，读日志现算，不另存状态）。 */
    public ChatHistory.Snapshot snapshot(String id) {
        return history(id).snapshot();
    }

    public ChatHistory.Replay history(String id) {
        SessionLog log = log(id);
        var head = log.head();
        boolean idle = head.leaseUntil() <= System.currentTimeMillis();
        CachedSnapshot cached = snapshots.get(id);
        if (idle && cached != null && cached.seq() == head.seq()) return cached.value();
        var value = ChatHistory.replay(id, log);
        if (idle && ChatHistory.position(id, value.snapshot().cursor()) == head.seq()
                && value.snapshot().turns().stream().noneMatch(turn -> "running".equals(turn.status()))) {
            snapshots.put(id, new CachedSnapshot(head.seq(), value));
        }
        return value;
    }

    /**
     * M4 页面契约：把已提交快照组装成 6.1.8 的 SnapshotResponse。
     *
     * <p>先恢复普通消息与工具卡片，再合并执行日志和 Inbox 的审批视图，不落独立视图表。
     * 两份日志各自有水位，发生变化时重读；这里不是执行恢复，不调用模型或续跑。
     * 读取时与本进程的审批提交互斥，但框架后台执行仍可能推进，因此返回后仍需提交侧重查。
     */
    public ThreadView.SnapshotResponse view(String id) {
        return hitl.coordinated(id, () -> {
            // 联合查询期间发生变化则重读；执行水位不代表 Inbox 水位。
            for (int attempt = 0; attempt < 4; attempt++) {
                var log = log(id);
                var head = log.head();
                long seq = head.seq(), inputSeq = log.inbox().head().seq();
                var base = baseView(id, log, head);
                var value = base.view();
                // 没有审批事实时跳过 Inbox 联合查询，普通会话读取成本只跟快照相关。
                if (!base.hasInteractions()) {
                    if (seq == log.head().seq() && inputSeq == log.inbox().head().seq()) return value;
                    continue;
                }
                var interactions = interactions(id, seq, inputSeq, head);
                if (seq == log.head().seq() && inputSeq == log.inbox().head().seq())
                    return hitl.decorate(value, interactions);
            }
            throw new IllegalStateException("交互状态正在更新，请稍后重新查询");
        });
    }

    /** 基础展示与实时审批分离；空闲且水位匹配时跨进程复用，无需重新扫描消息日志。 */
    private DisplayViewStore.Saved baseView(String id, SessionLog log, SessionLog.Head head) {
        boolean idle = head.leaseUntil() <= System.currentTimeMillis();
        if (idle) {
            try {
                var saved = displayViews.read(id, head.seq());
                if (saved != null) {
                    viewIndexHits.increment();
                    return saved;
                }
            } catch (RuntimeException error) {
                logger.warn("读取完整展示索引失败，改用现有快照", error);
            }
        }
        viewBuilds.increment();
        var snapshot = snapshot(id);
        var value = ThreadViewAssembler.assemble(id, snapshot);
        var latest = log.head();
        if (idle && latest.leaseUntil() <= System.currentTimeMillis()
                && latest.seq() == head.seq() && value.asOfSeq() == head.seq()
                && value.activeRun() == null
                && snapshot.turns().stream().noneMatch(turn -> "running".equals(turn.status()))) {
            try {
                displayViews.save(id, head.seq(), snapshot.hasInteractions(), value);
            } catch (RuntimeException error) {
                logger.warn("保存完整展示索引失败，本次仍返回已生成视图", error);
            }
        }
        return new DisplayViewStore.Saved(value.asOfSeq(), snapshot.hasInteractions(), value);
    }

    /** 审批事实是追加式日志，水位不变即可复用上次联合查询结果。 */
    private Map<String, HitlService.Interaction> interactions(
            String id, long logSeq, long inboxSeq, SessionLog.Head head) {
        boolean active = head.owner() != null && head.leaseUntil() > System.currentTimeMillis();
        var cached = interactionViews.get(id);
        if (cached != null && cached.logSeq() == logSeq && cached.inboxSeq() == inboxSeq
                && cached.active() == active && java.util.Objects.equals(cached.owner(), head.owner()))
            return cached.value();
        var value = hitl.interactions(session(id));
        interactionViews.put(id, new CachedInteractions(logSeq, inboxSeq, active, head.owner(), value));
        return value;
    }

    /** 审批入口只负责接入：持久接收由 HitlService 转交框架，工具仍由 Harness 调度。 */
    public HitlService.AnswerReceipt answer(String id, String requestId, String decision, String reason) {
        return hitl.answer(executionSession(id(id)), requestId, decision, reason);
    }

    public HitlService.AnswerReceipt answerAction(String id, String requestId, String decision, String reason, String action) {
        return hitl.answerAction(executionSession(id(id)), requestId, decision, reason, action);
    }

    private List<io.agentscope.core.session.SessionEvent> turnFacts(RuntimeContext context) {
        String turnId = context.get(io.agentscope.core.session.SessionRecorder.TURN_ID_KEY);
        if (turnId == null) return List.of();
        var log = store.open(new SessionKey(context.getUserId(), AGENT, context.getSessionId()), context);
        var facts = new ArrayList<io.agentscope.core.session.SessionEvent>();
        log.scan(0, log.head().seq()).forEach(event -> { if (turnId.equals(event.turnId())) facts.add(event); });
        return facts;
    }

    private List<io.agentscope.core.session.SessionEvent> approvalFacts(RuntimeContext context) {
        var recorder = io.agentscope.core.session.SessionRecorder.from(context);
        // 由当前 writer 提交先前查询事实，禁止另行申请日志租约。
        recorder.flushNow();
        var log = store.open(new io.agentscope.core.session.SessionKey(context.getUserId(), AGENT, context.getSessionId()), context);
        var facts = new ArrayList<io.agentscope.core.session.SessionEvent>();
        log.scan(0, log.head().seq()).forEach(event -> { if (recorder.turnId().equals(event.turnId())) facts.add(event); });
        return facts;
    }

    public HitlService.AnswerReceipt choose(String id, String requestId, String optionId) {
        return choose(id, requestId, optionId, null);
    }

    public HitlService.AnswerReceipt choose(String id, String requestId, String optionId, String otherText) {
        return hitl.choose(executionSession(id), requestId, optionId, otherText);
    }
    /** 等待阶段取消；仅作用于指定 turn，不删除会话历史。 */
    public Map<String, String> cancelPending(String id, String turnId) {
        return hitl.cancel(session(id(id)), turnId);
    }
    /**
     * HITL 变化标记：执行相关事实水位 + Inbox 水位 + 当前执行是否持有租约。
     *
     * <p>租约单独参与：最后一批日志提交后才释放租约，序号不变也可能允许操作。
     * 此字符串只比较是否变化，不是跨日志统一游标，不作为 Last-Event-ID 使用。
     */
    public String interactionRevision(String id) {
        var log = log(id);
        var head = log.head();
        long inboxSeq = log.inbox().head().seq();
        boolean active = head.owner() != null && head.leaseUntil() > System.currentTimeMillis();
        var cursor = revisions.computeIfAbsent(id, key -> initialRevision(id, log));
        synchronized (cursor) {
            // 只在新增事件上推进水位，避免 500ms 轮询反复重扫完整前缀。
            long from = cursor.seq;
            while (from < head.seq()) {
                var batch = log.readAfter(from, 256);
                if (batch.isEmpty()) break;
                long next = from;
                for (var event : batch) {
                    if (event.seq() <= from || event.seq() > head.seq()) continue;
                    next = event.seq();
                    if (INTERACTION_EVENT_TYPES.contains(event.type()))
                        cursor.interactionSeq = event.seq();
                }
                if (next == from) break;
                from = next;
            }
            cursor.seq = from;
            // 文本分片继续走原增量通道，不因每个 token 都让页面重建完整快照。
            return cursor.interactionSeq + ":" + inboxSeq + ":" + active;
        }
    }

    /** 首次通知通道从完整前缀建立一次水位；之后只做增量读取。 */
    private RevisionCursor initialRevision(String id, SessionLog log) {
        var cursor = new RevisionCursor();
        var head = log.head();
        try {
            var saved = displayViews.read(id, head.seq());
            if (saved != null) {
                cursor.seq = head.seq();
                // 通知水位只负责比较变化；首次订阅仍会通知，后续从该已核验位置增量推进。
                cursor.interactionSeq = saved.hasInteractions() ? head.seq() : 0;
                return cursor;
            }
        } catch (RuntimeException error) {
            logger.warn("审批通知读取展示水位失败，改用日志建立水位", error);
        }
        for (var event : log.scan(0, head.seq())) {
            if (INTERACTION_EVENT_TYPES.contains(event.type())) cursor.interactionSeq = event.seq();
        }
        cursor.seq = head.seq();
        return cursor;
    }

    /** 旧版展示索引不含来源版本，首次读取需按日志核实，运行中始终以最新日志视图为准。 */
    public ThreadCatalog.DisplaySnapshot display(String id) {
        SessionLog log = log(id);
        var head = log.head();
        boolean idle = head.leaseUntil() <= System.currentTimeMillis();
        if (idle) {
            ThreadCatalog.DisplaySnapshot saved = catalog.display(id, head.seq());
            var latest = log.head();
            if (saved != null && latest.seq() == head.seq()
                    && latest.leaseUntil() <= System.currentTimeMillis()) return saved;
            ThreadCatalog.DisplaySnapshot previous = catalog.previousDisplay(id, head.seq());
            if (previous != null) {
                ThreadCatalog.DisplaySnapshot updated = incrementalDisplay(log, head, previous);
                if (updated != null) {
                    try {
                        catalog.saveDisplay(id, updated);
                    } catch (RuntimeException error) {
                        // 索引写入失败不影响本次读取，下次仍可重新合并或重建。
                        logger.warn("会话展示快照增量写入失败", error);
                    }
                    return updated;
                }
            }
        }
        ChatHistory.Snapshot snapshot = snapshot(id);
        List<ThreadCatalog.DisplayMessage> messages = new ArrayList<>();
        for (Msg message : snapshot.messages()) {
            MsgRole role = message.getRole();
            if (role != MsgRole.USER && role != MsgRole.ASSISTANT) continue;
            String content = message.getTextContent();
            if (content == null || content.isBlank()) continue;
            messages.add(new ThreadCatalog.DisplayMessage(
                    message.getId(), role == MsgRole.USER ? "user" : "assistant", content));
        }
        List<ThreadCatalog.DisplayTurn> turns = snapshot.turns().stream()
                .map(turn -> new ThreadCatalog.DisplayTurn(turn.runId(), turn.status()))
                .toList();
        ThreadCatalog.DisplaySnapshot value = new ThreadCatalog.DisplaySnapshot(
                ChatHistory.position(id, snapshot.cursor()), List.copyOf(messages), turns);
        var latest = log.head();
        if (idle && latest.seq() == value.seq()
                && latest.leaseUntil() <= System.currentTimeMillis()
                && turns.stream().noneMatch(turn -> "running".equals(turn.status()))) {
            try {
                catalog.saveDisplay(id, value);
            } catch (RuntimeException error) {
                // 展示快照写入失败时继续使用已经从日志重建的结果。
                logger.warn("会话展示快照写入失败，下次将从日志重建", error);
            }
        }
        return value;
    }

    /** 只读取旧快照之后的事实；水位变化或事件无法连续读取时退回完整重建。 */
    static ThreadCatalog.DisplaySnapshot incrementalDisplay(
            SessionLog log, SessionLog.Head head, ThreadCatalog.DisplaySnapshot previous) {
        List<SessionEvent> added = new ArrayList<>();
        long cursor = previous.seq();
        while (cursor < head.seq()) {
            List<SessionEvent> batch = log.readAfter(cursor, 256);
            if (batch.isEmpty()) return null;
            long next = cursor;
            for (SessionEvent event : batch) {
                if (event.seq() <= cursor || event.seq() > head.seq()) continue;
                if (event.seq() != next + 1 || "migration/baseline".equals(event.type())) return null;
                added.add(event);
                next = event.seq();
            }
            if (next == cursor) return null;
            cursor = next;
        }
        var latest = log.head();
        if (latest.seq() != head.seq() || latest.leaseUntil() > System.currentTimeMillis()) return null;

        Map<String, ThreadCatalog.DisplayMessage> messages = new LinkedHashMap<>();
        for (ThreadCatalog.DisplayMessage message : previous.messages()) messages.put(message.id(), message);
        // 游标可能落在 submit 与 message/user 之间，不能把截断的当前执行误判成早期日志。
        for (var event : added) {
            if ("inbox/started".equals(event.type()) && "submit".equals(event.data().get("kind"))) break;
            if ("message/user".equals(event.type()) && event.executionRunId() != null) return null;
        }
        for (Msg message : ChatHistory.messagesFrom(head, added)) {
            MsgRole role = message.getRole();
            if (role != MsgRole.USER && role != MsgRole.ASSISTANT) continue;
            String content = message.getTextContent();
            if (content == null || content.isBlank()) continue;
            messages.put(message.getId(), new ThreadCatalog.DisplayMessage(
                    message.getId(), role == MsgRole.USER ? "user" : "assistant", content));
        }
        Map<String, ThreadCatalog.DisplayTurn> turns = new LinkedHashMap<>();
        for (ThreadCatalog.DisplayTurn turn : previous.turns()) turns.put(turn.runId(), turn);
        for (SessionEvent event : added) {
            String runId = event.executionRunId();
            if (runId == null) continue;
            if ("run/start".equals(event.type())) {
                turns.put(runId, new ThreadCatalog.DisplayTurn(runId, "interrupted"));
            } else if ("run/end".equals(event.type())) {
                turns.put(runId, new ThreadCatalog.DisplayTurn(
                        runId, String.valueOf(event.data().get("status"))));
            }
        }
        return new ThreadCatalog.DisplaySnapshot(head.seq(),
                List.copyOf(messages.values()), List.copyOf(turns.values()));
    }

    /** 提交一次新任务：一条用户消息触发一次 run。 */
    public AgentSession.Task submit(String session, String requestId, String text) {
        return submit(session, requestId, text, null);
    }

    public synchronized AgentSession.Task submit(String session, String requestId, String text,
                                                 com.beyondzy.demo.contract.SelectedChatSkill selected) {
        return submit(session, requestId, text, selected, null);
    }

    public synchronized AgentSession.Task submit(String session, String requestId, String text,
                                                 com.beyondzy.demo.contract.SelectedChatSkill selected, String uiVersion) {
        return submit(session, requestId, text, selected, uiVersion, null);
    }

    public synchronized AgentSession.Task submit(String session, String requestId, String text,
                                                 com.beyondzy.demo.contract.SelectedChatSkill selected, String uiVersion, String uiChannel) {
        return submit(session, requestId, text, selected, uiVersion, uiChannel, null);
    }

    public synchronized AgentSession.Task submit(String session, String requestId, String text,
                                                 com.beyondzy.demo.contract.SelectedChatSkill selected, String uiVersion, String uiChannel,
                                                 com.beyondzy.demo.contract.UiSubmissionReceipt.Spec uiSubmission) {
        return submit(session, requestId, text, selected, uiVersion, uiChannel, uiSubmission, null);
    }

    public synchronized AgentSession.Task submit(String session, String requestId, String text,
            com.beyondzy.demo.contract.SelectedChatSkill selected, String uiVersion, String uiChannel,
            com.beyondzy.demo.contract.UiSubmissionReceipt.Spec uiSubmission, String htmlUiVersion) {
        return submit(session, requestId, text, selected, uiVersion, uiChannel, uiSubmission, htmlUiVersion, null);
    }

    public synchronized AgentSession.Task submit(String session, String requestId, String text,
            com.beyondzy.demo.contract.SelectedChatSkill selected, String uiVersion, String uiChannel,
            com.beyondzy.demo.contract.UiSubmissionReceipt.Spec uiSubmission, String htmlUiVersion,
            List<String> attachmentIds) {
        return submitWithActivity(session, requestId, text, selected, uiVersion, uiChannel, uiSubmission, htmlUiVersion, attachmentIds).task();
    }

    public record Submission(AgentSession.Task task, long lastMessageTime) {}

    /** 将本次确认的服务端时间随 HTTP 回执返回，重试不得用浏览器当前时间重新排序。 */
    public synchronized Submission submitWithActivity(String session, String requestId, String text,
            com.beyondzy.demo.contract.SelectedChatSkill selected, String uiVersion, String uiChannel,
            com.beyondzy.demo.contract.UiSubmissionReceipt.Spec uiSubmission, String htmlUiVersion) {
        return submitWithActivity(session, requestId, text, selected, uiVersion, uiChannel, uiSubmission, htmlUiVersion, null);
    }

    public Submission submitWithActivity(String session, String requestId, String text,
            com.beyondzy.demo.contract.SelectedChatSkill selected, String uiVersion, String uiChannel,
            com.beyondzy.demo.contract.UiSubmissionReceipt.Spec uiSubmission, String htmlUiVersion,
            List<String> attachmentIds) {
        return submitWithActivity(session,requestId,text,selected,uiVersion,uiChannel,uiSubmission,htmlUiVersion,attachmentIds,null);
    }

    public synchronized Submission submitWithActivity(String session, String requestId, String text,
            com.beyondzy.demo.contract.SelectedChatSkill selected, String uiVersion, String uiChannel,
            com.beyondzy.demo.contract.UiSubmissionReceipt.Spec uiSubmission, String htmlUiVersion,
            List<String> attachmentIds, String workReference) {
        validateText(text);
        String checked = id(session);
        String request = id(requestId);
        if (attachmentIds != null && attachmentIds.stream().anyMatch(java.util.Objects::isNull))
            throw new IllegalArgumentException("INVALID_ATTACHMENTS");
        List<String> ids = attachmentIds == null ? List.of() : List.copyOf(attachmentIds);
        if (workReference != null && (delegationTools == null || !ids.isEmpty() || selected != null || uiSubmission != null))
            throw new IllegalArgumentException("成果引用仅支持单独的只读提问");
        boolean fileMode = files != null && files.enabled();
        if (!ids.isEmpty() && !fileMode) throw new IllegalArgumentException("FILES_DISABLED");
        if (!fileMode) assertAccessible(checked);
        if (rewriting.contains(activeUserId() + ":" + checked)) throw new IllegalStateException("正在重写回答，请稍候");
        Scope scope = null;
        if (fileMode) {
            scope = new Scope(SessionAccess.requireUserId(UserContext.require()), checked);
            SessionAccess.requireActiveUser(users, scope.user());
            boolean registered = agentSessions.registeredAndVisible(scope.user(), AGENT, checked);
            // 未登记前不得查日志。校验暂存后登记，随后在同一提交锁内回查原键和占用。
            if (!registered) {
                if (!ids.isEmpty()) files.validateBatch(scope, ids, Set.of());
                claim(checked);
            }
        } else {
            claim(checked);
        }
        // 轮次内容身份随官方 Inbox 的接收命令持久化，重启或审批恢复无需重新选择版本。
        // 同 requestId 必须复用原快照，否则一次管理员更新会破坏框架的输入幂等校验。
        Map<String, Object> metadata = new LinkedHashMap<>();
        SessionInbox.Command accepted = null;
        var sessionLog = log(checked);
        var inbox = sessionLog.inbox();
        long before = inbox.head().seq();
        var activity = new SessionActivity();
        for (var event : inbox.scan(0, before)) {
            if (!event.type().equals("inbox/accepted")) continue;
            var command = event.payload(SessionInbox.Command.class);
            activity.observe(command, event.occurredAt());
            if (request.equals(command.id())) accepted = command;
        }
        if (accepted != null) {
            if (!FileInbox.input(accepted).equals(ids)) throw new IllegalStateException("ATTACHMENT_MISMATCH");
            accepted.messages().stream().map(Msg::getMetadata)
                    .findFirst().ifPresent(metadata::putAll);
            if (!java.util.Objects.equals(workReference,metadata.get(DelegationTools.REFERENCE)))
                throw new IllegalStateException("同一请求不能更换引用成果");
        } else if (chatSkills != null) {
            var snapshot = visibleSkills();
            if (selected != null && snapshot.skills().stream().noneMatch(skill -> skill.getName().equals(selected.name())
                    && VersionedSkillRepository.fingerprint(skill).equals(selected.contentHash())))
                throw new IllegalArgumentException("选定技能已变化或不可用，请重新选择");
            metadata.put(VersionedSkillRepository.TURN_PINS, VersionedSkillRepository.freeze(snapshot));
            if (retrievalTool != null) metadata.put(SkillTurn.TOOL_NAME, retrievalTool);
        } else if (selected != null) {
            throw new IllegalArgumentException("选定技能已变化或不可用，请重新选择");
        }
        if (accepted == null) {
            if (workReference != null) {
                delegationTools.validateReference(activeUserId(),checked,workReference);
                metadata.put(DelegationTools.REFERENCE,workReference);
            }
            if (!ids.isEmpty()) {
                files.validateBatch(scope, ids, FileInbox.occupied(sessionLog));
                metadata.put(FileInbox.KEY, Map.of("attachment_ids", ids));
            }
            metadata.putAll(openUiPolicy.metadata(activeUserId(), uiVersion, uiChannel));
            metadata.putAll(htmlUiPolicy.metadata(activeUserId(), htmlUiVersion, uiChannel));
        }
        if (accepted == null && uiSubmission != null) {
            if (!com.beyondzy.demo.config.chat.OpenUiTurnMiddleware.VERSION.equals(uiVersion)) throw new IllegalArgumentException("表单展示说明缺少支持的UI版本");
            var receipt = com.beyondzy.demo.contract.UiSubmissionReceipt.create(uiSubmission, text);
            if (receipt != null) metadata.put(com.beyondzy.demo.contract.UiSubmissionReceipt.METADATA_KEY, receipt);
        }
        if (selected != null && (accepted == null || ids.isEmpty())) {
            metadata.put("selected_skill_name", selected.name());
            metadata.put("selected_skill_hash", selected.contentHash());
        }
        if (fileMode) {
            SessionAccess.requireRegistered(agentSessions, AGENT, checked, activeUserId());
            SessionAccess.requireActiveUser(users, scope.user());
        }
        AgentSession.Task task;
        if (metadata.isEmpty()) {
            task = executionSession(checked).submit(request, text);
        } else {
            var message = Msg.builder().id("request:" + request).role(MsgRole.USER)
                    .content(io.agentscope.core.message.TextBlock.builder().text(text).build()).metadata(metadata).build();
            task = executionSession(checked).submit(request, List.of(message));
        }
        // Inbox 已接收，目录失败不能让客户端误判发送失败。下次提交重算，离线工具也可补偿。
        try {
            for (var event : inbox.scan(before, inbox.head().seq())) activity.observe(event);
            if (activity.last > 0 && agentSessions != null)
                agentSessions.accepted(Long.parseLong(activeUserId()), AGENT, checked, activity.preview, activity.last);
        } catch (RuntimeException error) {
            logger.warn("会话目录更新失败，需要补偿：{}", error.getClass().getSimpleName());
        }
        return new Submission(task, activity.last);
    }

    /** 首次推理或执行工具时传入本次调用的轮次和租约，不依赖 HTTP 线程或 latest()。 */
    public List<ChatFileService.Input> publishInputs(ChatFileService.Run run, String turn) {
        Scope scope = run.scope();
        SessionAccess.requireRegistered(agentSessions, AGENT, scope.session(), Long.toString(scope.user()));
        var original = FileInbox.read(fileLog(scope)).original(turn);
        return files.publishInputs(run, turn, original);
    }

    private SessionLog fileLog(Scope scope) {
        String user = Long.toString(scope.user());
        var key = new SessionKey(user, AGENT, scope.session());
        return store.open(key, storedContext(user, key));
    }

    /** 与提交共用锁，避免暂存通过检查后、Inbox 接收前被清理。 */
    public synchronized void cleanupFiles(Scope scope) {
        if (files == null || !files.enabled()) return;
        if (office != null) office.requireVacant(scope);
        boolean registered = agentSessions.registeredForCleanup(scope.user(), AGENT, scope.session());
        files.cleanup(scope, registered ? FileInbox.occupied(fileLog(scope)) : Set.of());
    }

    private VersionedSkillRepository.Snapshot visibleSkills() {
        var captured = chatSkills.capture(AGENT, activeUserId());
        return office == null ? captured : captured.filter(office::approved);
    }

    public List<SkillOption> skillOptions() {
        return chatSkills == null ? List.of() : visibleSkills().skills().stream()
                .map(s -> new SkillOption(s.getName(), s.getDescription(), VersionedSkillRepository.fingerprint(s))).toList();
    }

    private Map<String, Object> turnSkillMetadata(RuntimeContext context) {
        var log = store.open(new SessionKey(context.getUserId(), AGENT, context.getSessionId()), context);
        String turnId = context.get(io.agentscope.core.session.SessionRecorder.TURN_ID_KEY);
        if (turnId == null) return Map.of(VersionedSkillRepository.UNPINNED_TURN, true);
        for (var event : log.inbox().scan(0, log.inbox().head().seq())) {
            if (!event.type().equals("inbox/accepted")) continue;
            var command = event.payload(SessionInbox.Command.class);
            if (command.kind().equals("submit") && command.turnId().equals(turnId)) {
                var metadata = command.messages().stream().map(Msg::getMetadata)
                        .filter(m -> m.containsKey(VersionedSkillRepository.TURN_PINS)).findFirst();
                // 旧日志没有足够信息证明使用的是哪份内容，不静默切到最新绑定继续写操作。
                return metadata.orElse(Map.of(VersionedSkillRepository.UNPINNED_TURN, true));
            }
        }
        return Map.of(VersionedSkillRepository.UNPINNED_TURN, true);
    }

    /** 恢复同轮执行时读取已接收输入中的 UI 目录，不改用当前页面或升级后的目录。 */
    private Map<String, Object> turnUiMetadata(RuntimeContext context) {
        var log = store.open(new SessionKey(context.getUserId(), AGENT, context.getSessionId()), context);
        String turnId = (String) context.get(io.agentscope.core.session.SessionRecorder.TURN_ID_KEY);
        if (turnId == null && office == null) {
            var latest = io.agentscope.core.session.SessionTurns.read(log).latest();
            if (latest != null) turnId = latest.turnId();
        }
        if (turnId == null) return Map.of();
        for (var event : log.inbox().scan(0, log.inbox().head().seq())) {
            if (!event.type().equals("inbox/accepted")) continue;
            var command = event.payload(SessionInbox.Command.class);
            if (command.kind().equals("submit") && command.turnId().equals(turnId))
                return command.messages().stream().map(Msg::getMetadata).findFirst().orElse(Map.of());
        }
        return Map.of();
    }

    /** 与正常提交串行取得本进程重写资格，调用方在 finally 中释放。 */
    public synchronized void beginRewrite(String id) {
        assertAccessible(id);
        if (pendingTask(id) != null || hitl.interactions(session(id)).values().stream().anyMatch(i -> i.hitl().canRespond()))
            throw new IllegalStateException("当前任务尚未结束");
        if (!rewriting.add(activeUserId() + ":" + id)) throw new IllegalStateException("正在重写回答");
    }
    public synchronized void endRewrite(String id) { rewriting.remove(activeUserId() + ":" + id); }

    /** 持久命令在接收时即有 commandId；runId 允许等调度启动后才生成。 */
    public AgentSession.Task task(String sessionId, String commandId) {
        return session(sessionId).task(commandId);
    }

    /**
     * 只读 Inbox 判断最后一个执行命令是否仍未收口。
     *
     * <p>框架的 {@link AgentSession#tasks()} 会为每个历史命令重扫完整执行日志，用在连接握手
     * 上会让空闲会话也按 token 数变慢。Inbox 已记录 accepted/opened/closed/rejected，
     * 按同一 turn 的最后状态即可判断 queued / running / 已结束，成本只跟命令数有关。
     */
    public AgentSession.Task pendingTask(String sessionId) {
        SessionLog inbox = log(sessionId).inbox();
        long inboxSeq = inbox.head().seq();
        if (inboxSeq == 0) return null;
        SessionInbox.Command last = null;
        Map<String, String> turnState = new HashMap<>();
        Map<String, String> openedRun = new HashMap<>();
        var rejected = new HashSet<String>();
        for (SessionEvent event : inbox.scan(0, inboxSeq)) {
            switch (event.type()) {
                case "inbox/accepted" -> {
                    var command = event.payload(SessionInbox.Command.class);
                    if (!command.execution()) break;
                    last = command;
                    turnState.put(command.turnId(), "queued");
                }
                case "inbox/opened" -> {
                    if (event.turnId() == null) break;
                    turnState.put(event.turnId(), "open");
                    openedRun.put(event.turnId(), event.executionRunId());
                }
                case "inbox/closed" -> {
                    if (event.turnId() != null) turnState.put(event.turnId(), "closed");
                }
                case "inbox/rejected" ->
                        rejected.add(String.valueOf(event.data().get("commandId")));
                default -> { }
            }
        }
        if (last == null || rejected.contains(last.id())) return null;
        String state = turnState.get(last.turnId());
        if ("queued".equals(state))
            return new AgentSession.Task(last.id(), last.turnId(), null, "queued", null);
        if ("open".equals(state)) {
            var head = log(sessionId).head();
            boolean active = head.owner() != null && head.leaseUntil() > System.currentTimeMillis();
            return new AgentSession.Task(last.id(), last.turnId(), openedRun.get(last.turnId()),
                    active ? "running" : "interrupted", null);
        }
        return null;
    }

    /** 重连从框架持久命令恢复最新进度，不依赖易失的执行编号映射。 */
    public AgentSession.Task latestTask(String sessionId) {
        var log = log(sessionId);
        long seq = log.head().seq(), inboxSeq = log.inbox().head().seq();
        var cached = latestTasks.get(sessionId);
        if (cached != null && cached.logSeq() == seq && cached.inboxSeq() == inboxSeq)
            return cached.value();
        var tasks = session(sessionId).tasks();
        var value = tasks.isEmpty() ? null : tasks.getLast();
        // 框架按每个持久命令重建 Task，未结束时会随租约变化；只缓存已经收口的结果。
        if (value == null || value.settled())
            latestTasks.put(sessionId, new CachedTask(seq, inboxSeq, value));
        return value;
    }

    /** 从 after 水位之后读取已提交事件（供 SSE 增量通道 readAfter，大纲 5.4.2 第 2 步）。 */
    public List<SessionEvent> events(String session, long after, int limit) {
        if (limit < 1 || limit > 256) throw new IllegalArgumentException("limit 必须在 1~256 之间");
        SessionLog log = log(session);
        if (after > log.head().seq())
            throw new IllegalArgumentException("游标已超过历史水位，请重新加载快照");
        return log.readAfter(after, limit);
    }

    private static void validateText(String text) {
        if (text == null || text.isBlank() || text.length() > 8000)
            throw new IllegalArgumentException("消息长度需在 1~8000 字符之间");
    }

    @Override
    public void close() {
        titleGenerator.close();
        projection.close();
        catalog.close();
        agent.close();
    }
}
