package com.beyondzy.demo.service.chat.impl;

import com.beyondzy.demo.exception.chat.HtmlArtifactException;
import com.beyondzy.demo.enums.chat.HtmlArtifactReason;
import com.beyondzy.demo.service.chat.HtmlArtifactService;
import com.beyondzy.demo.service.session.AgentSessionService;
import io.agentscope.core.util.JsonUtils;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.function.Predicate;

/** 单实例用户锁内核对归属、幂等和配额；正文只在原子提交后可读取。 */
public final class HtmlArtifactServiceImpl implements HtmlArtifactService {
    public static final int MAX_HTML_BYTES = 256 * 1024;
    private static final long MAX_FILE_BYTES = 2 * 1024 * 1024;
    private static final Object[] LOCKS = new Object[64];
    static { Arrays.setAll(LOCKS, i -> new Object()); }
    private final Path workspace;
    private final AgentSessionService sessions;
    private final String agentId;
    private final Predicate<String> generationAllowed;
    private final Predicate<String> renderAllowed;

    public HtmlArtifactServiceImpl(Path workspace, AgentSessionService sessions, String agentId,
            Predicate<String> generationAllowed, Predicate<String> renderAllowed) {
        this.workspace = Objects.requireNonNull(workspace).toAbsolutePath().normalize();
        this.sessions = Objects.requireNonNull(sessions);
        this.agentId = Objects.requireNonNull(agentId);
        this.generationAllowed = Objects.requireNonNull(generationAllowed);
        this.renderAllowed = Objects.requireNonNull(renderAllowed);
    }

    /** 文件内执行键只能由服务端提供，不接受模型自行指定归属或路径。 */
    public record Stored(int schemaVersion, String artifactId, String owner, String session,
                         String runId, String toolCallId, String title, String summary, String html,
                         long bytes, String sha256, String createdAt) {}

    @Override public Receipt save(String owner, String session, String runId, String toolCallId,
            String title, String summary, String html) {
        validateText(title, 80); validateText(summary, 500);
        byte[] body = utf8(html);
        if (body.length < 1 || body.length > MAX_HTML_BYTES || !key(runId) || !key(toolCallId)) fail("invalid_input");
        validKeys(owner, session);
        synchronized (lock(owner)) {
            owned(owner, session);
            if (!generationAllowed.test(owner)) fail("disabled");
            Path temporary = null;
            try {
                Path user = directory(workspace.resolve(owner).resolve("artifacts"), true);
                Path targetDir = directory(user.resolve(session), true);
                String hash = hash(body);
                long userBytes = 0, sessionBytes = 0;
                int sessionCount = 0, runCount = 0;
                Receipt duplicate = null;
                try (var dirs = Files.newDirectoryStream(user)) {
                    for (Path dir : dirs) {
                        if (Files.isSymbolicLink(dir) || !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) fail("storage_unavailable");
                        try (var files = Files.newDirectoryStream(dir, "*.json")) {
                            for (Path file : files) {
                                Stored old = load(file, owner, dir.getFileName().toString(), idOf(file));
                                userBytes += old.bytes();
                                if (old.session().equals(session)) {
                                    sessionCount++; sessionBytes += old.bytes();
                                    if (old.runId().equals(runId)) {
                                        runCount++;
                                        if (old.toolCallId().equals(toolCallId)) {
                                            if (!old.sha256().equals(hash) || !old.title().equals(title)
                                                    || !old.summary().equals(summary)) fail("idempotency_conflict");
                                            duplicate = receipt(old);
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (duplicate != null) { owned(owner, session); return duplicate; }
                if (sessionCount >= 50 || runCount >= 4 || sessionBytes + body.length > 10L * 1024 * 1024
                        || userBytes + body.length > 100L * 1024 * 1024) fail("quota_exceeded");
                String id = UUID.randomUUID().toString().replace("-", "");
                Stored value = new Stored(1, id, owner, session, runId, toolCallId, title, summary,
                        html, body.length, hash, Instant.now().toString());
                byte[] serialized = JsonUtils.getJsonCodec().toJson(value).getBytes(StandardCharsets.UTF_8);
                temporary = Files.createTempFile(targetDir, ".artifact-", ".tmp");
                try (var channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                    ByteBuffer buffer = ByteBuffer.wrap(serialized);
                    while (buffer.hasRemaining()) channel.write(buffer);
                    channel.force(true);
                }
                owned(owner, session);
                if (!generationAllowed.test(owner)) fail("disabled");
                directory(targetDir, false);
                Files.move(temporary, targetDir.resolve(id + ".json"), StandardCopyOption.ATOMIC_MOVE);
                temporary = null;
                // hide 可与文件写入并发；已经提交的孤儿仍计配额，但不回成功收据。
                owned(owner, session);
                if (!generationAllowed.test(owner)) fail("disabled");
                return receipt(value);
            } catch (HtmlArtifactException error) { throw error;
            } catch (Exception error) { throw new HtmlArtifactException(HtmlArtifactReason.storage_unavailable);
            } finally {
                if (temporary != null) try { Files.deleteIfExists(temporary); } catch (IOException ignored) { /* 只清本次暂存文件。 */ }
            }
        }
    }

    @Override public Content read(String owner, String session, String artifactId) {
        validKeys(owner, session);
        if (artifactId == null || !artifactId.matches("[0-9a-f]{32}")) fail("session_unavailable");
        synchronized (lock(owner)) {
            owned(owner, session);
            if (!renderAllowed.test(owner)) fail("disabled");
            try {
                Path dir = directory(workspace.resolve(owner).resolve("artifacts").resolve(session), false);
                Stored value = load(dir.resolve(artifactId + ".json"), owner, session, artifactId);
                owned(owner, session);
                if (!renderAllowed.test(owner)) fail("disabled");
                return new Content(value.artifactId(), value.title(), value.summary(), value.html(), value.sha256(), value.bytes());
            } catch (NoSuchFileException error) { throw new HtmlArtifactException(HtmlArtifactReason.session_unavailable);
            } catch (HtmlArtifactException error) { throw error;
            } catch (Exception error) { throw new HtmlArtifactException(HtmlArtifactReason.storage_unavailable); }
        }
    }

    private Stored load(Path path, String owner, String session, String id) throws IOException {
        if (id == null || !id.matches("[0-9a-f]{32}") || Files.isSymbolicLink(path)
                || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) throw new NoSuchFileException("artifact");
            fail("storage_unavailable");
        }
        if (Files.size(path) > MAX_FILE_BYTES) fail("storage_unavailable");
        Stored value = JsonUtils.getJsonCodec().fromJson(Files.readString(path, StandardCharsets.UTF_8), Stored.class);
        if (value == null || value.schemaVersion() != 1 || !owner.equals(value.owner()) || !session.equals(value.session())
                || !id.equals(value.artifactId()) || !key(value.runId()) || !key(value.toolCallId())) fail("storage_unavailable");
        validateText(value.title(), 80); validateText(value.summary(), 500);
        byte[] body = utf8(value.html());
        if (body.length < 1 || body.length > MAX_HTML_BYTES || body.length != value.bytes()
                || !hash(body).equals(value.sha256())) fail("storage_unavailable");
        Instant.parse(value.createdAt());
        return value;
    }

    private Path directory(Path path, boolean create) throws IOException {
        Path normalized = path.toAbsolutePath().normalize();
        if (!normalized.startsWith(workspace)) fail("storage_unavailable");
        Path current = normalized.getRoot();
        // 检查根到目标的全部已有路径，不允许工作区祖先/用户/会话目录通过符号链接逃逸。
        for (Path part : normalized) {
            current = current.resolve(part);
            if (Files.isSymbolicLink(current)) fail("storage_unavailable");
            if (!Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                if (!create) throw new NoSuchFileException("artifact");
                Files.createDirectory(current);
            }
            if (!Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) fail("storage_unavailable");
        }
        if (!normalized.toRealPath().startsWith(workspace.toRealPath())) fail("storage_unavailable");
        return normalized;
    }

    private void owned(String owner, String session) {
        try {
            Long found = sessions.findUserId(agentId, session);
            if (found == null || !owner.equals(found.toString())
                    || sessions.sidebar(Long.parseLong(owner), agentId).hidden().contains(session)) fail("session_unavailable");
        } catch (HtmlArtifactException error) { throw error;
        } catch (RuntimeException error) { throw new HtmlArtifactException(HtmlArtifactReason.storage_unavailable); }
    }
    private static void validKeys(String owner, String session) {
        if (owner == null || !owner.matches("[1-9][0-9]{0,18}") || !key(session)) fail("session_unavailable");
        try { Long.parseLong(owner); }
        catch (NumberFormatException error) { fail("session_unavailable"); }
    }
    private static boolean key(String value) { return value != null && value.matches("[A-Za-z0-9_-]{1,128}"); }
    private static String idOf(Path path) { return path.getFileName().toString().replaceFirst("\\.json$", ""); }
    private static Object lock(String owner) { return LOCKS[(owner.hashCode() & Integer.MAX_VALUE) % LOCKS.length]; }
    private static void validateText(String value, int max) {
        if (value == null || value.isBlank() || value.codePointCount(0, value.length()) > max) fail("invalid_input");
        utf8(value);
    }
    private static byte[] utf8(String value) {
        if (value == null) { fail("invalid_input"); }
        try {
            var encoded = StandardCharsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).encode(java.nio.CharBuffer.wrap(value));
            byte[] bytes = new byte[encoded.remaining()]; encoded.get(bytes); return bytes;
        } catch (CharacterCodingException error) { throw new HtmlArtifactException(HtmlArtifactReason.invalid_input); }
    }
    private static String hash(byte[] body) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body)); }
        catch (java.security.NoSuchAlgorithmException error) { throw new IllegalStateException("SHA-256 unavailable"); }
    }
    private static Receipt receipt(Stored value) {
        return new Receipt("saved", value.artifactId(), value.title(), value.summary(), value.bytes(), value.sha256(),
                "::html-artifact{id=\"" + value.artifactId() + "\"}");
    }
    private static void fail(String code) { throw new HtmlArtifactException(HtmlArtifactReason.valueOf(code)); }
}
