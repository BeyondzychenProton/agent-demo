package com.beyondzy.demo.service.chat;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/** 文件归属只来自服务端身份和固定 Agent。单机执行期间由调用方持有本次租约。 */
public interface ChatFileService {
    int MAX_BYTES = 10 * 1024 * 1024;
    record Scope(long user, String session) {
        public Scope {
            if (user <= 0 || session == null || !session.matches("[A-Za-z0-9_-]{1,80}"))
                throw new IllegalArgumentException("非法的文件归属");
        }
    }
    record Upload(String file_id, String name, long size) {}
    record Artifact(String file_id, String turn_id, String name, long size, String expires_at) {}
    record Download(String name, byte[] bytes) {}
    record Input(String id, String name, String relativePath, String sha256) {}
    record Run(Scope scope, Path files, long admittedAt) {}

    default com.beyondzy.demo.config.chat.ChatFileFormats formats() {
        return com.beyondzy.demo.config.chat.ChatFileFormats.XLSX;
    }
    boolean enabled();
    boolean downloadEnabled();
    Upload stage(Scope scope, String name, byte[] bytes);
    List<Artifact> list(Scope scope);
    Download download(Scope scope, String fileId);
    void validateBatch(Scope scope, List<String> ids, Set<String> occupied);
    /** A2 在确认旧容器退出后、获取新容器前调用。 */
    Run acquire(Scope scope);
    /** A5 按当前 turn 查原始命令，返回后仍需从容器实读全部引用才允许推理。 */
    List<Input> publishInputs(Run run, String turn, List<String> ids);
    Artifact deliver(Run run, String turn, String name, byte[] bytes, boolean force);
    /** A2 核实回收后释放。回收未知时保持占用。 */
    void release(Run run);
    List<Scope> scopes();
    void cleanup(Scope scope, Set<String> occupied);
}
