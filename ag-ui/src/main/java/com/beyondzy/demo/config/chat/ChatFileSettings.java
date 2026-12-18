package com.beyondzy.demo.config.chat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/** 启动时验证文件试用环境。普通模式不访问文件目录、Docker 或数据库元信息。 */
public record ChatFileSettings(boolean enabled, boolean downloadEnabled, Path root, String image) {
    public static ChatFileSettings validate(boolean enabled, boolean download, String root, String image,
                                     String workspace, String stateHome, DataSource source) throws IOException {
        if (!enabled && !download) return new ChatFileSettings(false, false, null, "");
        Path files = directory(root, enabled);
        Path logs = directory(workspace, enabled);
        separate(files, logs);
        var jdbc = new JdbcTemplate(source);
        requireUniqueSessionId(jdbc);
        String database = jdbc.queryForObject("SELECT SHA2(CONCAT(@@server_uuid, '/', DATABASE()), 256)", String.class);
        if (database == null || database.isBlank()) throw new IllegalStateException("无法确认登记库");
        String identity = database + "\n" + logs + "\n" + files;
        if (enabled) {
            if (image == null || !image.matches("[a-z0-9][a-z0-9./:_-]*@sha256:[0-9a-f]{64}"))
                throw new IllegalStateException("chat.files.image 需要固定镜像摘要");
            Path state = directory(stateHome, true);
            separate(state, files);
            separate(state, logs);
            checkAtomicMove(files);
            // 同一实例切换库或业务目录时不能沿用旧状态。重建同名库仍需运维更换状态根。
            bindState(state, identity);
        }
        // 只读回退也要确认原登记库，不能接管空目录或其他实例的成品。
        bindRoot(files, identity, enabled);
        if (enabled) {
            Path marker = logs.resolve(".chat-files-instance");
            if (Files.notExists(marker)) Files.writeString(marker, identity, StandardOpenOption.CREATE_NEW);
            else if (Files.isSymbolicLink(marker) || !identity.equals(Files.readString(marker)))
                throw new IllegalStateException("历史工作区与登记库或文件根不匹配");
        }
        return new ChatFileSettings(enabled, download, files, image);
    }

    public static void requireUniqueSessionId(JdbcTemplate jdbc) {
        // 不按索引名称猜测。复合键、前缀键和包含表达式的多列键都不能代替完整单列约束。
        var keys = jdbc.queryForList("""
                SELECT INDEX_NAME FROM information_schema.STATISTICS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'agent_session' AND NON_UNIQUE = 0
                GROUP BY INDEX_NAME
                HAVING COUNT(*) = 1 AND MAX(COLUMN_NAME) = 'session_id' AND COUNT(SUB_PART) = 0
                """, String.class);
        if (keys.isEmpty()) throw new IllegalStateException("缺少 agent_session(session_id) 单列唯一约束，请核对 V26");
    }

    private static Path directory(String value, boolean writable) throws IOException {
        if (value == null || value.isBlank() || !Path.of(value).isAbsolute())
            throw new IllegalStateException("请显式配置独立的绝对目录");
        Path path = Path.of(value).toRealPath();
        if (path.getParent() == null || !Files.isDirectory(path) || !Files.isReadable(path)
                || !Files.isExecutable(path) || (writable && !Files.isWritable(path)))
            throw new IllegalStateException("试用目录不可用");
        return path;
    }

    private static void separate(Path a, Path b) throws IOException {
        if (a.startsWith(b) || b.startsWith(a) || Files.isSameFile(a, b))
            throw new IllegalStateException("文件、工作区和沙箱状态目录必须互相独立");
    }

    private static void checkAtomicMove(Path files) throws IOException {
        Path temp = Files.createTempFile(files, ".probe-", ".tmp");
        Path moved = temp.resolveSibling(temp.getFileName() + ".moved");
        try {
            Files.move(temp, moved, StandardCopyOption.ATOMIC_MOVE);
            Files.delete(moved);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    static void bindState(Path state, String identity) throws IOException {
        bindRoot(state, identity, true);
    }

    private static void bindRoot(Path state, String identity, boolean initialize) throws IOException {
        Path marker = state.resolve(".chat-files-binding");
        if (Files.notExists(marker)) {
            if (!initialize) throw new IllegalStateException("历史文件根缺少登记库绑定");
            try (var entries = Files.list(state)) {
                if (entries.findAny().isPresent()) throw new IllegalStateException("禁止接管未登记的旧目录");
            }
            Files.writeString(marker, identity, StandardOpenOption.CREATE_NEW);
        } else if (Files.isSymbolicLink(marker) || !Files.isRegularFile(marker)
                || !identity.equals(Files.readString(marker))) {
            throw new IllegalStateException("试用目录与登记库或业务目录不匹配");
        }
    }
}
