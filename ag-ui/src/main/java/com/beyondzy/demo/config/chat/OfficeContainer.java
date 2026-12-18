package com.beyondzy.demo.config.chat;

import com.beyondzy.demo.service.chat.ChatFileService;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.util.JsonUtils;
import io.agentscope.harness.agent.sandbox.*;
import io.agentscope.harness.agent.sandbox.impl.docker.DockerSandboxState;
import java.io.InputStream;
import java.util.*;

import static com.beyondzy.demo.config.chat.OfficeDocker.checked;

/** 只接受本次受控创建的容器。恢复仅复用会话绑定，工作盘和进程每次重建。 */
final class OfficeContainer implements Sandbox, SandboxFileTransfer {
    private static final String USER = "10001:10001";
    private static final String WORK = "rw,size=256m,uid=10001,gid=10001";
    private static final String OUTPUT = "rw,size=128m,uid=10001,gid=10001";
    private static final String TEMP = "rw,size=128m";
    private final OfficeSandboxFactory factory;
    final ChatFileService.Run run;
    private final DockerSandboxState state;
    private final String label;
    private volatile String id;
    private volatile boolean running;
    private volatile boolean closed;
    private record WritePermit(RuntimeContext context, String path) {}
    private final ThreadLocal<WritePermit> writing = new ThreadLocal<>();
    private final ThreadLocal<RuntimeContext> reading = new ThreadLocal<>();

    OfficeContainer(OfficeSandboxFactory factory, ChatFileService.Run run, DockerSandboxState state, String label) {
        this.factory = factory;
        this.run = run;
        this.state = state;
        this.label = label;
    }

    @Override public synchronized void start() {
        if (closed || id != null) throw denied();
        String source = run.files().toString();
        if (source.contains(",")) throw denied();
        String created = checked("create", "--pull=never", "--network=none", "--read-only",
                "--user", USER, "--cap-drop=ALL", "--security-opt=no-new-privileges",
                "--pids-limit=128", "--cpus=1", "--memory=2g", "--memory-swap=2g",
                "--tmpfs", "/tmp:" + TEMP, "--tmpfs", "/workspace/work:" + WORK,
                "--tmpfs", "/workspace/outputs:" + OUTPUT, "--label", label,
                "--mount", "type=bind,source=" + source + ",target=/workspace/files,readonly",
                "--workdir", "/workspace", state.getImage(), "sleep", "infinity");
        if (!created.matches("[a-f0-9]{64}")) throw denied();
        id = created;
        state.setContainerId(id);
        inspect(false);
        checked("start", id);
        inspect(true);
        running = true;
    }

    /** 每次检查 Docker 的实际配置，禁止额外挂载或端口。 */
    void inspect(boolean expectedRunning) {
        if (closed || id == null) throw denied();
        var raw = checked("inspect", "--type=container", "--format", "{{json .}}", id);
        var info = JsonUtils.getJsonCodec().fromJson(raw, Map.class);
        var host = (Map<?, ?>) info.get("HostConfig");
        var config = (Map<?, ?>) info.get("Config");
        var mounts = (List<?>) info.get("Mounts");
        var labels = (Map<?, ?>) config.get("Labels");
        if (!id.equals(info.get("Id")) || !state.getImage().equals(config.get("Image"))
                || !USER.equals(config.get("User")) || !"/workspace".equals(config.get("WorkingDir"))
                || !label.equals("chat.files=" + labels.get("chat.files"))
                || !Boolean.valueOf(expectedRunning).equals(((Map<?, ?>) info.get("State")).get("Running"))
                || !"none".equals(host.get("NetworkMode")) || !Boolean.TRUE.equals(host.get("ReadonlyRootfs"))
                || !Boolean.FALSE.equals(host.get("Privileged")) || !List.of("ALL").equals(host.get("CapDrop"))
                || !List.of("no-new-privileges").equals(host.get("SecurityOpt"))
                || !empty(host.get("PortBindings")) || !empty(host.get("CapAdd")) || !empty(host.get("Devices"))
                || !number(host, "PidsLimit", 128) || !number(host, "NanoCpus", 1_000_000_000L)
                || !number(host, "Memory", 2147483648L) || !number(host, "MemorySwap", 2147483648L)
                || !Map.of("/tmp", TEMP, "/workspace/work", WORK, "/workspace/outputs", OUTPUT).equals(host.get("Tmpfs"))
                || mounts.size() != 1) throw denied();
        var mount = (Map<?, ?>) mounts.getFirst();
        if (!"bind".equals(mount.get("Type")) || !Boolean.FALSE.equals(mount.get("RW"))
                || !"/workspace/files".equals(mount.get("Destination"))
                || !run.files().toString().equals(mount.get("Source"))) throw denied();
    }

    private static boolean empty(Object v) {
        return v == null || v instanceof Map<?, ?> m && m.isEmpty() || v instanceof List<?> l && l.isEmpty();
    }

    private static boolean number(Map<?, ?> m, String key, long value) {
        return m.get(key) instanceof Number n && n.longValue() == value;
    }

    @Override public ExecResult exec(RuntimeContext context, String command, Integer timeout) {
        writing.remove();
        try {
            if (factory.require(context) != this) throw denied();
        } catch (RuntimeException invalid) {
            // SandboxBackedFilesystem 的普通异常分支会打印命令全文。
            throw new SandboxException.ExecException(-1, "", "文件沙箱绑定不可用");
        }
        int seconds = timeout == null || timeout < 1 ? 30 : Math.min(60, timeout);
        // SDK 在 Windows JVM 上会为 working_directory 生成 cmd 语法，实际容器只用 sh。
        if (command.startsWith("cd /d \"")) command = "cd " + command.substring(6);
        try {
            // 多行命令经标准输入送进容器，避免 Windows 参数引号重写或脚本出现在进程参数里。
            var result = OfficeDocker.run(command.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    seconds + 2, 256 * 1024, "exec", "-i", id, "timeout", "-k", "1",
                    Integer.toString(seconds), "sh", "-s");
            if (result.exit() == 0 && command.startsWith("if [ -e '")) {
                int end = command.indexOf('\'', 9);
                if (end > 9) {
                    String path = command.substring(9, end);
                    String expected = "if [ -e '" + path + "' ]; then echo 'EXISTS'; exit 1; fi; "
                            + "mkdir -p \"$(dirname '" + path + "')\" 2>&1";
                    if (command.equals(expected))
                        writing.set(new WritePermit(context, path.startsWith("/") ? path : "/workspace/" + path));
                }
            }
            if (result.exit() == 124 || result.exit() == 137) throw new IllegalStateException("命令超时");
            return new ExecResult(result.exit(), result.text(), result.error(), false);
        } catch (RuntimeException failure) {
            try { shutdown(); } catch (RuntimeException ignored) { /* 租约回收再查 Docker */ }
            throw new SandboxException.ExecException(-1, "", "容器命令失败或超时");
        }
    }

    // 通过固定目录描述符打开单个文件。只读同一描述符，拒绝链接、FIFO、增长和并发替换。
    private static final String READ = """
            import os,sys,stat
            d=os.open('/workspace/outputs',os.O_DIRECTORY|os.O_NOFOLLOW)
            fd=os.open(sys.argv[1],os.O_RDONLY|os.O_NOFOLLOW|os.O_NONBLOCK,dir_fd=d)
            a=os.fstat(fd)
            limit=int(sys.argv[2])
            if not stat.S_ISREG(a.st_mode) or a.st_nlink!=1 or not 0<a.st_size<=limit: sys.exit(2)
            with os.fdopen(fd,'rb',buffering=0) as f:
                n=0
                while n<=limit:
                    data=f.read(min(65536,limit+1-n))
                    if not data: break
                    n+=len(data)
                    sys.stdout.buffer.write(data)
                b=os.stat(sys.argv[1],dir_fd=d,follow_symlinks=False)
                if n!=a.st_size or not os.path.samestat(a,b) or a.st_ctime_ns!=b.st_ctime_ns: sys.exit(3)
            """;

    @Override public boolean supportsFileTransfer(String path) { return true; }
    byte[] download(RuntimeContext context, String path) {
        reading.set(context);
        try { return downloadFile(path); }
        finally { reading.remove(); }
    }

    @Override public byte[] downloadFile(String path) {
        if (factory.require(reading.get()) != this) throw denied();
        if (!running || !path.startsWith("outputs/")) throw denied();
        String name = path.substring("outputs/".length());
        if (name.isBlank() || name.startsWith(".") || name.contains("/") || name.contains("\\")
                || !ChatFileFormats.OUTPUT.contains(ChatFileFormats.extension(name))) throw denied();
        return OfficeDocker.run(30, ChatFileService.MAX_BYTES, "exec", id, "python3", "-I", "-S",
                "-c", READ, name, Integer.toString(ChatFileService.MAX_BYTES)).checked();
    }

    @Override public void uploadFile(String path, byte[] bytes) {
        // SDK write_file 在同一线程先 exec 检查再 uploadFile，后者本身没有 RuntimeContext 参数。
        var permit = writing.get();
        writing.remove();
        if (permit == null || !path.equals(permit.path()) || factory.require(permit.context()) != this
                || !path.matches("/workspace/work/[a-zA-Z0-9_-][a-zA-Z0-9_.-]{0,127}")
                || bytes.length > 1024 * 1024) throw denied();
        OfficeDocker.run(bytes, 20, 1024, "exec", "-i", id, "python3", "-I", "-S", "-c",
                "import sys;open(sys.argv[1],'xb').write(sys.stdin.buffer.read())", path).checked();
    }
    @Override public InputStream persistWorkspace() { throw denied(); }
    @Override public void hydrateWorkspace(InputStream stream) { throw denied(); }
    @Override public boolean isRunning() { return running; }
    @Override public DockerSandboxState getState() { return state; }
    @Override public void stop() { shutdown(); }
    @Override public void close() { shutdown(); }

    @Override public synchronized void shutdown() {
        running = false;
        if (closed) return;
        if (id != null) checked("rm", "-f", id);
        closed = true;
    }

    static IllegalStateException denied() { return new IllegalStateException("文件沙箱绑定或运行限制校验失败"); }
}
