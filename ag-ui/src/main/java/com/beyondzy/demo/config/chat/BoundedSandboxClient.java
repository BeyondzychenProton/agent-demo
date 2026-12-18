package com.beyondzy.demo.config.chat;

import com.beyondzy.demo.service.chat.ChatFileService;
import io.agentscope.harness.agent.sandbox.*;
import io.agentscope.harness.agent.sandbox.impl.docker.*;
import io.agentscope.harness.agent.sandbox.layout.BindMountEntry;
import io.agentscope.harness.agent.sandbox.snapshot.*;
import static com.beyondzy.demo.config.chat.OfficeContainer.denied;

/** SDK 2.1 同步执行 guard → deserialize/resume 或 create。绑定只跨这一段，不靠线程传递运行身份。 */
final class BoundedSandboxClient extends DockerSandboxClient {
    private final OfficeSandboxFactory factory;
    private final String image;
    private final ThreadLocal<Attempt> entering = new ThreadLocal<>();

    static final class Attempt {
        final ChatFileService.Run run;
        final String label;
        boolean restoring;
        OfficeContainer container;
        Attempt(ChatFileService.Run run, String label) { this.run = run; this.label = label; }
    }

    BoundedSandboxClient(OfficeSandboxFactory factory, String image) {
        this.factory = factory;
        this.image = image;
    }

    Attempt begin(ChatFileService.Run run, String label) {
        var a = new Attempt(run, label);
        entering.set(a);
        return a;
    }

    void finish(Attempt a) {
        if (entering.get() == a) entering.remove();
    }

    private Attempt current() {
        var a = entering.get();
        if (a == null || a.container != null) throw denied();
        return a;
    }

    private void checkMount(Attempt a, WorkspaceSpec spec) {
        if (spec == null || spec.getEntries().size() != 1
                || !(spec.getEntries().get("files") instanceof BindMountEntry mount) || !mount.isReadOnly()
                || !a.run.files().toString().equals(mount.getHostPath())) throw denied();
    }

    @Override public SandboxState deserializeState(String json, SandboxSnapshotSpec snapshot) {
        var a = current();
        a.restoring = true;
        var state = super.deserializeState(json, snapshot);
        // SandboxManager 随后会覆盖旧 WorkspaceSpec，必须先校验持久化的原始挂载。
        checkMount(a, state.getWorkspaceSpec());
        return state;
    }

    @Override public Sandbox resume(SandboxState state) {
        var a = current();
        a.restoring = true;
        if (!(state instanceof DockerSandboxState docker) || !image.equals(docker.getImage())
                || !a.run.scope().session().equals(state.getSessionId())) throw denied();
        return build(a, state.getWorkspaceSpec());
    }

    @Override public Sandbox create(WorkspaceSpec spec, SandboxSnapshotSpec snapshot, DockerSandboxClientOptions options) {
        var a = current();
        if (a.restoring || options == null || !image.equals(options.getImage())) throw denied();
        return build(a, spec);
    }

    private Sandbox build(Attempt a, WorkspaceSpec spec) {
        checkMount(a, spec);
        var state = new DockerSandboxState();
        state.setSessionId(a.run.scope().session());
        state.setWorkspaceRoot("/workspace");
        state.setWorkspaceSpec(spec);
        state.setImage(image);
        state.setContainerOwned(true);
        a.container = new OfficeContainer(factory, a.run, state, a.label);
        factory.track(a.container);
        entering.remove();
        return a.container;
    }
}
