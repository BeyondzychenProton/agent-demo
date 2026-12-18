package com.beyondzy.demo.config.chat;

import com.beyondzy.demo.config.skill.SkillJdbc;
import com.beyondzy.demo.service.chat.ChatFileService;
import com.beyondzy.demo.service.chat.ChatFileService.Scope;
import com.beyondzy.demo.service.session.AgentSessionService;
import com.beyondzy.demo.service.user.UserService;
import com.beyondzy.demo.session.SessionAccess;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.harness.agent.IsolationScope;
import io.agentscope.harness.agent.sandbox.*;
import io.agentscope.harness.agent.sandbox.impl.docker.DockerFilesystemSpec;
import io.agentscope.harness.agent.sandbox.layout.BindMountEntry;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

import static com.beyondzy.demo.config.chat.OfficeContainer.denied;

/** 共享客户端按 SDK 的 SESSION 键取得已核实归属，每次调用独占一个文件目录。 */
public final class OfficeSandboxFactory {
    private final ChatFileSettings settings;
    private final ChatFileService files;
    private final AgentSessionService directory;
    private final UserService users;
    private final Map<String, String> skillHashes;
    private final BoundedSandboxClient client;
    private final Map<String, Scope> owners = new ConcurrentHashMap<>();
    private final Map<Scope, OfficeContainer> active = new ConcurrentHashMap<>();
    private final Semaphore permits = new Semaphore(2, true);

    public OfficeSandboxFactory(ChatFileSettings settings, ChatFileService files,
                                AgentSessionService directory, UserService users) {
        this(settings, files, directory, users, Map.of());
    }

    public OfficeSandboxFactory(ChatFileSettings settings, ChatFileService files,
                                AgentSessionService directory, UserService users, Map<String, String> skillHashes) {
        if (!settings.enabled() || !files.enabled() || !settings.image().matches("[a-z0-9][a-z0-9./:_-]*@sha256:[a-f0-9]{64}"))
            throw denied();
        this.skillHashes = Map.copyOf(skillHashes);
        this.settings = settings;
        this.files = files;
        this.directory = directory;
        this.users = users;
        this.client = new BoundedSandboxClient(this, settings.image());
    }

    /** 仅接受审核过的说明型版本，动态绑定更新不会自动取得沙箱执行资格。 */
    public boolean approved(io.agentscope.core.skill.AgentSkill skill) {
        boolean enabled = switch (skill.getName()) {
            case "spreadsheet" -> true;
            case "document" -> files.formats().enabled().contains("docx");
            case "pdf" -> files.formats().enabled().contains("pdf");
            default -> false;
        };
        return enabled && skill.getResources().isEmpty()
                && skill.getMetadataValue("chat_bound_version") != null
                && com.beyondzy.demo.config.skill.VersionedSkillRepository.fingerprint(skill).equals(skillHashes.get(skill.getName()));
    }

    public DockerFilesystemSpec spec() {
        var spec = new DockerFilesystemSpec().client(client).image(settings.image()).workspaceRoot("/workspace")
                .network("none").cpuCount(1L).memorySizeBytes(2147483648L);
        spec.isolationScope(IsolationScope.SESSION).workspaceProjectionEnabled(false).executionGuard(this::enter);
        return spec;
    }

    public RuntimeContext bind(String user, String session) {
        Scope scope = new Scope(Long.parseLong(user), session);
        if (!Long.toString(scope.user()).equals(user)) throw denied();
        verify(scope);
        Scope existing = owners.putIfAbsent(session, scope);
        if (existing != null && !existing.equals(scope)) throw denied();
        var mount = new BindMountEntry();
        mount.setHostPath(settings.root().resolve(user).resolve(session).resolve("files").toString());
        mount.setReadOnly(true);
        var workspace = new WorkspaceSpec();
        workspace.setRoot("/workspace");
        workspace.setEntries(Map.of("files", mount));
        return RuntimeContext.builder().userId(user).sessionId(session)
                .put(SandboxContext.class, spec().workspaceSpec(workspace).toSandboxContext()).build();
    }

    private void verify(Scope scope) {
        SessionAccess.requireRegistered(directory, SkillJdbc.SESSION_AGENT, scope.session(), Long.toString(scope.user()));
        SessionAccess.requireActiveUser(users, scope.user());
    }

    private String label(Scope scope) {
        String path = settings.root().resolve(Long.toString(scope.user())).resolve(scope.session()).toString();
        return "chat.files=" + UUID.nameUUIDFromBytes(path.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    public void requireVacant(Scope scope) {
        if (active.containsKey(scope) || !OfficeDocker.checked("ps", "-aq", "--filter", "label=" + label(scope)).isEmpty())
            throw new IllegalStateException("上次文件容器尚未确认回收");
    }

    private SandboxLease enter(SandboxIsolationKey key) throws InterruptedException {
        Scope scope = owners.get(key.getValue());
        if (key.getScope() != IsolationScope.SESSION || scope == null) throw denied();
        if (!permits.tryAcquire()) throw new IllegalStateException("文件试用并发已满");
        try {
            verify(scope);
            requireVacant(scope);
            var run = files.acquire(scope);
            var attempt = client.begin(run, label(scope));
            return () -> {
                try {
                    client.finish(attempt);
                    if (attempt.container != null) active.remove(scope, attempt.container);
                    // SDK 的 stop/shutdown 可能只记录异常。无法证明回收时保留文件占用，禁止复用。
                    requireVacant(scope);
                    files.release(run);
                } finally {
                    permits.release();
                }
            };
        } catch (RuntimeException error) {
            permits.release();
            throw error;
        }
    }

    void track(OfficeContainer container) {
        if (active.putIfAbsent(container.run.scope(), container) != null) throw denied();
    }

    OfficeContainer require(RuntimeContext context) {
        var acquired = context == null ? null : context.get(SandboxAcquireResult.class);
        if (acquired == null || acquired.isReleased() || !acquired.isSelfManaged()
                || !(acquired.getSandbox() instanceof OfficeContainer container) || !container.isRunning()) throw denied();
        Scope scope = container.run.scope();
        if (!Long.toString(scope.user()).equals(context.getUserId()) || !scope.session().equals(context.getSessionId())
                || active.get(scope) != container) throw denied();
        try {
            verify(scope);
            container.inspect(true);
            return container;
        } catch (RuntimeException revoked) {
            container.shutdown();
            throw revoked;
        }
    }

    public ChatFileService.Run currentRun(RuntimeContext context) { return require(context).run; }

    public byte[] download(RuntimeContext context, String path) {
        if (path == null || !path.startsWith("outputs/")) throw denied();
        try { files.formats().require(path, true); }
        catch (IllegalArgumentException invalid) { throw denied(); }
        return require(context).download(context, path);
    }
}
