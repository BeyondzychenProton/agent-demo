package com.beyondzy.demo.service.chat.impl;

import com.beyondzy.demo.config.chat.ChatFileSettings;
import com.beyondzy.demo.config.skill.SkillJdbc;
import com.beyondzy.demo.exception.session.SessionNotFoundException;
import com.beyondzy.demo.service.chat.ChatFileService;
import com.beyondzy.demo.service.session.AgentSessionService;
import com.beyondzy.demo.service.user.UserService;
import com.beyondzy.demo.session.SessionAccess;
import io.agentscope.core.util.JsonUtils;
import java.io.IOException;
import java.nio.file.*;
import java.security.MessageDigest;
import com.beyondzy.demo.config.chat.ChatFileFormats;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;

/** 单实例每用户串行核额与落盘。锁内不调模型、Docker 或提交命令。 */
public final class LocalChatFiles implements ChatFileService {
    private static final long DAY = Duration.ofDays(1).toMillis();
    private static final String AGENT = SkillJdbc.SESSION_AGENT;
    private final ChatFileSettings settings;
    private final AgentSessionService directory;
    private final UserService users;
    private final Clock clock;
    private final Limits limits;
    private final ChatFileFormats formats;
    private final Object[] locks = new Object[64];
    private final Map<Scope, Run> active = new ConcurrentHashMap<>();
    private final Map<Scope, String> turns = new ConcurrentHashMap<>();

    public record Limits(int count, long bytes, long reserve, long expanded, int entries) {
        public Limits {
            if (count < 1 || bytes < 1 || reserve < 0 || expanded < 1 || entries < 1)
                throw new IllegalArgumentException("文件额度配置无效");
        }
    }

    public LocalChatFiles(ChatFileSettings settings, AgentSessionService directory, UserService users,
                          Clock clock, Limits limits) {
        this(settings, directory, users, clock, limits, ChatFileFormats.XLSX);
    }

    public LocalChatFiles(ChatFileSettings settings, AgentSessionService directory, UserService users,
                          Clock clock, Limits limits, ChatFileFormats formats) {
        this.formats = formats;
        this.settings = settings;
        this.directory = directory;
        this.users = users;
        this.clock = clock;
        this.limits = limits;
        Arrays.setAll(locks, i -> new Object());
    }

    /** JSON 只记录文件事实。原件的 24 小时或 7 天资格还要由 Inbox 判断。 */
    public record Stored(String id, long owner, String agent, String session, String name, String format,
                         long size, String sha256, long created, long expires, boolean output, String turn) {
        Stored published(String turnId) {
            return new Stored(id, owner, agent, session, name, format, size, sha256, created,
                    created + 7 * DAY, false, turnId);
        }
        Artifact artifact() {
            return new Artifact(id, turn, name, size, Instant.ofEpochMilli(expires).toString());
        }
    }

    @Override public boolean downloadEnabled() { return settings.downloadEnabled(); }
    @Override public ChatFileFormats formats() { return formats; }
    @Override public boolean enabled() { return settings.enabled(); }

    private void authorize(Scope scope, boolean allowNew) {
        SessionAccess.requireActiveUser(users, scope.user());
        boolean registered = directory.registeredAndVisible(scope.user(), AGENT, scope.session());
        if (!allowNew && !registered) throw missing();
    }

    @Override public Upload stage(Scope scope, String name, byte[] bytes) {
        if (!enabled()) throw missing();
        String safe = WorkbookValidation.name(name);
        formats.require(safe, false);
        return locked(scope, () -> {
            authorize(scope, true);
            Stored file = save(scope, safe, bytes, null);
            return new Upload(file.id(), safe, file.size());
        });
    }

    @Override public void validateBatch(Scope scope, List<String> ids, Set<String> occupied) {
        if (!enabled()) throw missing();
        checkIds(ids);
        locked(scope, () -> {
            authorize(scope, true);
            long total = 0;
            for (String id : ids) {
                Stored file = load(scope, id);
                formats.require(file.name(), false);
                if (file.output() || file.turn() != null || occupied.contains(id))
                    throw new IllegalStateException("ATTACHMENT_IN_USE");
                if (clock.millis() >= file.expires()) throw new IllegalArgumentException("ATTACHMENT_EXPIRED");
                verified(staged(scope, file), file);
                if ((total += file.size()) > 2L * MAX_BYTES) throw new IllegalArgumentException("ATTACHMENTS_TOO_LARGE");
            }
            return null;
        });
    }

    @Override public Run acquire(Scope scope) {
        if (!enabled()) throw missing();
        return locked(scope, () -> {
            authorize(scope, false);
            if (active.containsKey(scope)) throw new IllegalStateException("FILES_BUSY");
            Path files = folder(scope, "files", true);
            long now = clock.millis();
            reconcile(scope, now);
            // 降级时移出已关闭的格式，保留原记录与期限。重新启用后核验摘要再移回。
            for (Stored file : records(scope, false)) {
                if (file.turn() == null || file.expires() <= now) continue;
                Path visible = formal(scope, file);
                Path parked = folder(scope, "staging", false).resolve("disabled-" + file.id());
                if (!formats.enabled().contains(file.format())) {
                    if (Files.exists(visible, NOFOLLOW_LINKS)) moveNew(visible, parked);
                } else if (Files.exists(parked, NOFOLLOW_LINKS)) {
                    verified(parked, file);
                    moveNew(parked, visible);
                }
            }
            var run = new Run(scope, files, now);
            active.put(scope, run);
            return run;
        });
    }

    @Override public void release(Run run) {
        locked(run.scope(), () -> {
            if (active.get(run.scope()) != run) throw missing();
            turns.remove(run.scope());
            active.remove(run.scope());
            return null;
        });
    }

    private void requireRun(Run run, String turn) {
        if (active.get(run.scope()) != run || turn == null || turn.isBlank()) throw missing();
        authorize(run.scope(), false);
        String original = turns.get(run.scope());
        if (original != null && !turn.equals(original)) throw missing();
    }

    @Override public List<Input> publishInputs(Run run, String turn, List<String> ids) {
        Scope scope = run.scope();
        checkIds(ids);
        return locked(scope, () -> {
            requireRun(run, turn);
            var batch = new ArrayList<Stored>();
            long total = 0;
            // 先复核整批，再逐件原子发布。崩溃时允许同轮按原 ID 从暂存继续。
            for (String id : ids) {
                Stored file = load(scope, id);
                formats.require(file.name(), false);
                if (file.output() || (file.turn() != null && !turn.equals(file.turn()))) throw missing();
                if (file.created() + 7 * DAY <= run.admittedAt())
                    throw new IllegalArgumentException("ATTACHMENT_EXPIRED");
                if ((total += file.size()) > 2L * MAX_BYTES) throw new IllegalArgumentException("ATTACHMENTS_TOO_LARGE");
                boolean published = file.turn() != null && Files.exists(formal(scope, file), NOFOLLOW_LINKS);
                verified(published ? formal(scope, file) : staged(scope, file), file);
                batch.add(file);
            }
            var inputs = new ArrayList<Input>();
            for (Stored file : batch) {
                Path target = formal(scope, file);
                if (file.turn() == null) writeRecord(scope, file.published(turn), true);
                if (Files.notExists(target, NOFOLLOW_LINKS)) moveNew(staged(scope, file), target);
                verified(target, load(scope, file.id()));
                inputs.add(new Input(file.id(), file.name(), "files/" + file.id() + "." + file.format(), file.sha256()));
            }
            turns.put(scope, turn);
            return List.copyOf(inputs);
        });
    }

    @Override public Artifact deliver(Run run, String turn, String name, byte[] bytes, boolean force) {
        if (force) throw new IllegalArgumentException("FORCE_NOT_ALLOWED");
        String safe = WorkbookValidation.name(name);
        formats.require(safe, true);
        Scope scope = run.scope();
        return locked(scope, () -> {
            requireRun(run, turn);
            if (!turn.equals(turns.get(scope))) throw missing();
            validateSize(bytes);
            for (Stored file : records(scope, true)) {
                if (!file.output() || !turn.equals(file.turn()) || !safe.equalsIgnoreCase(file.name())) continue;
                if (!file.sha256().equals(digest(bytes))) throw new IllegalStateException("本轮已使用该名称，请换名另存");
                if (file.expires() <= clock.millis()) throw missing();
                verified(formal(scope, file), file);
                return file.artifact();
            }
            return save(scope, safe, bytes, turn).artifact();
        });
    }

    @Override public List<Artifact> list(Scope scope) {
        if (!settings.downloadEnabled()) throw missing();
        return locked(scope, () -> {
            authorize(scope, false);
            var result = new ArrayList<Artifact>();
            for (Stored file : records(scope, false)) {
                if (!file.output() || !formats.enabled().contains(file.format()) || file.expires() <= clock.millis()) continue;
                try {
                    verified(formal(scope, file), file);
                    result.add(file.artifact());
                } catch (SessionNotFoundException ignored) {
                    // 摘要异常或实体缺失只隐藏这一项，执行前再隔离。
                }
            }
            return List.copyOf(result);
        });
    }

    @Override public Download download(Scope scope, String fileId) {
        if (!settings.downloadEnabled()) throw missing();
        return locked(scope, () -> {
            authorize(scope, false);
            Stored file = load(scope, fileId);
            if (!file.output() || !formats.enabled().contains(file.format()) || file.expires() <= clock.millis()) throw missing();
            return new Download(file.name(), verified(formal(scope, file), file));
        });
    }

    private Stored save(Scope scope, String name, byte[] bytes, String turn) throws IOException {
        validateSize(bytes);
        Path staging = folder(scope, "staging", true);
        folder(scope, "metadata", true);
        checkQuota(staging.getParent().getParent(), bytes.length);
        String id = UUID.randomUUID().toString();
        Path temp = Files.createTempFile(staging, "upload-", ".tmp");
        try {
            Files.write(temp, bytes);
            String format = formats.require(name, turn != null);
            WorkbookValidation.check(temp, format, limits.expanded(), limits.entries(), settings.image());
            long now = clock.millis();
            boolean output = turn != null;
            var file = new Stored(id, scope.user(), AGENT, scope.session(), name, format,
                    bytes.length, digest(bytes), now, now + (output ? 7 : 1) * DAY, output, turn);
            Path destination = output ? formal(scope, file) : staged(scope, file);
            writeRecord(scope, file, false);
            moveNew(temp, destination);
            Stored persisted = load(scope, id);
            verified(destination, persisted);
            return persisted;
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private void checkQuota(Path user, int size) throws IOException {
        long total = size;
        int count = 1;
        try (var paths = Files.walk(user, 3)) {
            for (Path path : (Iterable<Path>) paths::iterator) {
                if (Files.isSymbolicLink(path)) throw missing();
                if (Files.isDirectory(path, NOFOLLOW_LINKS) || path.getParent().endsWith("metadata")) continue;
                total = Math.addExact(total, Files.size(path));
                count++;
            }
        }
        if (count > limits.count() || total > limits.bytes()
                || Files.getFileStore(user).getUsableSpace() - size < limits.reserve())
            throw new IllegalStateException("FILE_QUOTA_EXCEEDED");
    }

    /** 仅在无运行容器时核对整个挂载目录。无记录、错误类型、错配实体一律移出。 */
    private void reconcile(Scope scope, long now) throws IOException {
        Path files = folder(scope, "files", false);
        if (Files.notExists(files, NOFOLLOW_LINKS)) return;
        try (var paths = Files.newDirectoryStream(files)) {
            for (Path path : paths) {
                String name = path.getFileName().toString();
                try {
                    int dot = name.lastIndexOf('.');
                    if (dot < 1) throw missing();
                    Stored file = load(scope, name.substring(0, dot));
                    if (!path.equals(formal(scope, file))) throw missing();
                    if (file.turn() == null) throw missing();
                    verified(path, file);
                    if (file.expires() <= now) Files.delete(path);
                } catch (SessionNotFoundException bad) {
                    moveNew(path, folder(scope, "staging", true).resolve("quarantine-" + UUID.randomUUID()));
                }
            }
        }
    }

    @Override public List<Scope> scopes() {
        if (!enabled()) return List.of();
        var result = new ArrayList<Scope>();
        try (var users = Files.newDirectoryStream(settings.root())) {
            for (Path user : users) {
                String id = user.getFileName().toString();
                if (!id.matches("[1-9][0-9]{0,18}") || !Files.isDirectory(user, NOFOLLOW_LINKS)) continue;
                try (var sessions = Files.newDirectoryStream(user)) {
                    for (Path session : sessions) {
                        if (Files.isDirectory(session, NOFOLLOW_LINKS))
                            result.add(new Scope(Long.parseLong(id), session.getFileName().toString()));
                    }
                }
            }
        } catch (IOException e) {
            throw unavailable(e);
        }
        return result;
    }

    @Override public void cleanup(Scope scope, Set<String> occupied) {
        if (!enabled()) return;
        locked(scope, () -> {
            if (active.containsKey(scope)) return null;
            long now = clock.millis();
            reconcile(scope, now);
            for (Stored file : records(scope, false)) {
                if (file.turn() == null) {
                    long deadline = file.created() + (occupied.contains(file.id()) ? 7 : 1) * DAY;
                    if (deadline > now) continue;
                } else if (file.expires() > now) continue;
                Files.deleteIfExists(staged(scope, file));
                Files.deleteIfExists(folder(scope, "staging", false).resolve("disabled-" + file.id()));
                // 成品保留最小版本依据，迟到的同轮交付不能重新生成并延长下载期。
                if (!file.output()) Files.deleteIfExists(recordPath(scope, file.id()));
            }
            Path staging = folder(scope, "staging", false);
            if (Files.isDirectory(staging, NOFOLLOW_LINKS)) {
                try (var temps = Files.newDirectoryStream(staging, "*.tmp")) {
                    for (Path temp : temps) Files.deleteIfExists(temp);
                }
            }
            return null;
        });
    }

    private List<Stored> records(Scope scope, boolean requireComplete) throws IOException {
        Path metadata = folder(scope, "metadata", false);
        if (Files.notExists(metadata, NOFOLLOW_LINKS)) return List.of();
        var records = new ArrayList<Stored>();
        try (var entries = Files.newDirectoryStream(metadata, "*.json")) {
            for (Path entry : entries) {
                String name = entry.getFileName().toString();
                try {
                    records.add(load(scope, name.substring(0, name.length() - 5)));
                } catch (SessionNotFoundException invalid) {
                    // 已损坏的交付记录可能占用了同轮名称，不能绕过同名检查再交付。
                    if (requireComplete) throw new IllegalStateException("FILE_RECORD_DAMAGED");
                }
            }
        }
        records.sort(Comparator.comparingLong(Stored::created).thenComparing(Stored::id));
        return records;
    }

    private Stored load(Scope scope, String id) throws IOException {
        if (!validId(id)) throw missing();
        Path path = recordPath(scope, id);
        if (!regular(path) || Files.size(path) > 8192) throw missing();
        String json = Files.readString(path);
        try {
            var file = JsonUtils.getJsonCodec().fromJson(json, Stored.class);
            if (file.owner() != scope.user() || !scope.session().equals(file.session()) || !AGENT.equals(file.agent())
                    || !id.equals(file.id()) || !ChatFileFormats.extension(file.name()).equals(file.format())
                    || !(file.output() ? ChatFileFormats.OUTPUT : ChatFileFormats.INPUT).contains(file.format()) || file.size() < 1 || file.size() > MAX_BYTES
                    || !file.sha256().matches("[0-9a-f]{64}") || !file.name().equals(WorkbookValidation.name(file.name()))
                    || (file.output() && file.turn() == null) || (file.turn() != null && file.turn().isBlank())
                    || file.expires() != file.created() + (file.turn() == null ? 1 : 7) * DAY)
                throw missing();
            return file;
        } catch (RuntimeException invalid) {
            throw missing();
        }
    }

    private void writeRecord(Scope scope, Stored file, boolean publishing) throws IOException {
        Path temp = Files.createTempFile(folder(scope, "staging", false), "record-", ".tmp");
        try {
            Files.writeString(temp, JsonUtils.getJsonCodec().toJson(file));
            Path dest = recordPath(scope, file.id());
            if (publishing) Files.move(temp, dest, ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            else moveNew(temp, dest);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void moveNew(Path from, Path to) throws IOException {
        if (!Files.notExists(to, NOFOLLOW_LINKS)) throw new IllegalStateException("FILE_ALREADY_EXISTS");
        Files.move(from, to, ATOMIC_MOVE);
    }

    private static boolean regular(Path path) throws IOException {
        return Files.isRegularFile(path, NOFOLLOW_LINKS) && path.toRealPath().equals(path)
                && (!path.getFileSystem().supportedFileAttributeViews().contains("unix")
                    || Integer.valueOf(1).equals(Files.getAttribute(path, "unix:nlink", NOFOLLOW_LINKS)));
    }

    private byte[] verified(Path path, Stored file) throws IOException {
        if (!regular(path) || Files.size(path) != file.size()) throw missing();
        try (var input = Files.newInputStream(path, NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(Math.toIntExact(file.size()) + 1);
            if (bytes.length != file.size() || !digest(bytes).equals(file.sha256())) throw missing();
            return bytes;
        }
    }

    private Path folder(Scope scope, String name, boolean create) throws IOException {
        Path current = settings.root();
        for (String part : List.of(Long.toString(scope.user()), scope.session(), name)) {
            current = current.resolve(part);
            if (Files.notExists(current, NOFOLLOW_LINKS)) {
                if (!create) continue;
                Files.createDirectory(current);
            }
            if (!Files.isDirectory(current, NOFOLLOW_LINKS) || !current.toRealPath().toString().equals(current.toString()))
                throw missing();
        }
        return current;
    }

    private Path formal(Scope scope, Stored file) throws IOException {
        return folder(scope, "files", false).resolve(file.id() + "." + file.format());
    }

    private Path staged(Scope scope, Stored file) throws IOException {
        return folder(scope, "staging", false).resolve(file.id() + "." + file.format());
    }

    private Path recordPath(Scope scope, String id) throws IOException {
        return folder(scope, "metadata", false).resolve(id + ".json");
    }

    private static boolean validId(String id) {
        return id != null && id.matches("[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}");
    }

    private static void checkIds(List<String> ids) {
        if (ids.size() > 5 || ids.stream().anyMatch(id -> !validId(id)) || new HashSet<>(ids).size() != ids.size())
            throw new IllegalArgumentException("INVALID_ATTACHMENTS");
    }

    private static void validateSize(byte[] bytes) {
        if (bytes == null || bytes.length < 1 || bytes.length > MAX_BYTES)
            throw new IllegalArgumentException("INVALID_FILE_SIZE");
    }

    private static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    @FunctionalInterface private interface Operation<T> { T apply() throws IOException; }

    private <T> T locked(Scope scope, Operation<T> operation) {
        synchronized (locks[Math.floorMod(scope.user(), locks.length)]) {
            try {
                return operation.apply();
            } catch (IOException e) {
                throw unavailable(e);
            }
        }
    }

    private static IllegalStateException unavailable(IOException e) {
        return new IllegalStateException("FILE_STORAGE_UNAVAILABLE", e);
    }

    private static SessionNotFoundException missing() {
        return new SessionNotFoundException("文件不存在");
    }
}
