package com.beyondzy.demo.session;

import com.beyondzy.demo.config.skill.SkillJdbc;
import com.beyondzy.demo.service.session.AgentSessionService.Sidebar;
import com.beyondzy.demo.support.DbTimes;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.util.JsonUtils;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/** 停写期间单独运行，读取原生工作区，不启动聊天服务或执行会话。 */
public final class SessionCatalogMigration {
    private static final String AGENT = SkillJdbc.SESSION_AGENT;
    private static final String TITLE = "thread-titles/" + AGENT + "/";
    private static final String ATTEMPT = "thread-title-attempts/" + AGENT + "/";
    private static final String SIDEBAR = "thread-sidebar/" + AGENT;
    private record Legacy(String title, long version) {}

    public static void main(String[] args) {
        try {
            if (args.length != 2 || !Set.of("check", "apply", "verify", "repair").contains(args[0]))
                throw new IllegalArgumentException("参数应为 check|apply|verify|repair 和工作区根目录");
            String mode = args[0];
            Path root = Path.of(args[1]);
            try (var connection = DriverManager.getConnection(System.getenv("CATALOG_JDBC_URL"),
                    System.getenv("CATALOG_DB_USER"), System.getenv("CATALOG_DB_PASSWORD"))) {
                connection.setReadOnly(mode.equals("check") || mode.equals("verify"));
                connection.setAutoCommit(false);
                try {
                    var db = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                    run(db, root, mode);
                    if (mode.equals("apply") || mode.equals("repair")) connection.commit();
                    else connection.rollback();
                } catch (Exception error) {
                    connection.rollback();
                    throw error;
                }
            }
        } catch (Exception error) {
            // JDBC 异常可能含连接信息或用户数据，仅输出故障类别。
            System.err.println("目录迁移失败：" + error.getClass().getSimpleName()
                    + (error instanceof Validation ? " " + error.getMessage() : ""));
            System.exit(1);
        }
    }

    private static final class Validation extends IllegalStateException {
        Validation(String message) { super(message); }
    }

    static void run(JdbcTemplate db, Path root, String mode) {
        if (!Files.isDirectory(root) || !Files.isReadable(root)) throw new Validation("工作区不可读");
        var workspace = new UserWorkspaceLog(root);
        var owners = new HashMap<String, Long>();
        int scanned = 0, empty = 0, visible = 0, changes = 0, missing = 0;
        boolean repair = mode.equals("repair");
        var registered = new HashSet<>(db.queryForList(
                "SELECT DISTINCT user_id FROM agent_session WHERE agent_id=?", Long.class, AGENT));
        if (!repair) registered.addAll(db.queryForList("""
                SELECT DISTINCT user_id FROM agent_session_object
                WHERE object_path=? OR object_path LIKE ? OR object_path LIKE ?
                """, Long.class, SIDEBAR, TITLE + "%", ATTEMPT + "%"));
        for (String user : workspace.userIds()) {
            if (!user.matches("[1-9][0-9]*") || Files.isSymbolicLink(root.resolve(user)))
                throw new Validation("工作区用户目录不合法");
            long uid = Long.parseLong(user);
            if (db.queryForObject("SELECT COUNT(*) FROM app_user WHERE id=?", Integer.class, uid) != 1)
                throw new Validation("工作区无对应用户");
            registered.remove(uid);
            var expected = new HashSet<>(db.queryForList(
                    "SELECT session_id FROM agent_session WHERE user_id=? AND agent_id=?", String.class, uid, AGENT));
            var titles = new HashMap<String, Legacy>();
            var attempts = new HashSet<String>();
            Sidebar sidebar = Sidebar.empty();
            if (!repair) {
                var objects = db.queryForList("""
                        SELECT object_path, version, payload FROM agent_session_object
                        WHERE user_id=? AND (object_path=? OR object_path LIKE ? OR object_path LIKE ?)
                        """, uid, SIDEBAR, TITLE + "%", ATTEMPT + "%");
                for (var object : objects) {
                    String path = (String) object.get("object_path");
                    byte[] bytes = (byte[]) object.get("payload");
                    if (path.equals(SIDEBAR)) {
                        sidebar = JsonUtils.getJsonCodec().fromJson(new String(bytes, StandardCharsets.UTF_8), Sidebar.class);
                        expected.addAll(sidebar.pinned());
                        expected.addAll(sidebar.hidden());
                    } else if (path.startsWith(TITLE)) {
                        String id = path.substring(TITLE.length());
                        titles.put(id, new Legacy(new String(bytes, StandardCharsets.UTF_8),
                                ((Number) object.get("version")).longValue()));
                        expected.add(id);
                    } else if (path.startsWith(ATTEMPT)) {
                        attempts.add(path.substring(ATTEMPT.length()));
                        expected.add(path.substring(ATTEMPT.length()));
                    } else throw new Validation("旧对象路径异常");
                }
            }
            var store = workspace.store();
            for (var key : store.list(RuntimeContext.builder().userId(user).build())) {
                if (!AGENT.equals(key.agentId())) continue;
                String id = key.sessionId();
                if (!user.equals(key.userId()) || !id.matches("[A-Za-z0-9_-]{1,80}")
                        || owners.putIfAbsent(id.toLowerCase(java.util.Locale.ROOT), uid) != null)
                    throw new Validation("会话身份冲突");
                scanned++;
                expected.remove(id);
                var rows = db.queryForList("""
                        SELECT user_id, session_id, last_message_time, title, title_source, title_version,
                               title_generation_attempted, is_pinned, is_hidden
                        FROM agent_session WHERE agent_id=? AND session_id=?
                        """, AGENT, id);
                if (rows.size() > 1 || !rows.isEmpty() && (((Number) rows.getFirst().get("user_id")).longValue() != uid
                        || !id.equals(rows.getFirst().get("session_id")))) throw new Validation("数据库归属冲突");
                var context = RuntimeContext.builder().userId(user).sessionId(id).build();
                var activity = SessionActivity.history(store.open(key, context));
                if (activity.last == 0) {
                    empty++;
                    if (titles.containsKey(id) || attempts.contains(id) || sidebar.hidden().contains(id)
                            || sidebar.pinned().contains(id) || !rows.isEmpty() && rows.getFirst().get("last_message_time") != null)
                        throw new Validation("有目录信息但未找到有效用户提交");
                    continue;
                }
                boolean hidden = sidebar.hidden().contains(id);
                boolean pinned = !hidden && sidebar.pinned().contains(id);
                if (repair ? !rows.isEmpty() && ((Number) rows.getFirst().get("is_hidden")).intValue() == 0 : !hidden)
                    visible++;
                var old = titles.get(id);
                String title = old == null ? activity.preview : old.title();
                long version = old == null ? 1 : old.version();
                int source = old == null ? 0 : 3;
                int attempted = attempts.contains(id) ? 1 : 0;
                var time = DbTimes.ofEpochMilli(activity.last);
                if (repair) {
                    if (rows.isEmpty()) throw new Validation("补偿仅适用于已登记的会话");
                    changes += db.update("""
                            UPDATE agent_session SET title=COALESCE(title,?), title_version=GREATEST(title_version,1),
                              last_message_time=?, gmt_modified=? WHERE user_id=? AND agent_id=? AND session_id=?
                              AND (last_message_time IS NULL OR last_message_time < ?)
                            """, activity.preview, time, DbTimes.now(), uid, AGENT, id, time);
                    continue;
                }
                if (!rows.isEmpty() && rows.getFirst().get("last_message_time") != null) {
                    int matches = db.queryForObject("""
                            SELECT COUNT(*) FROM agent_session WHERE user_id=? AND agent_id=? AND session_id=?
                              AND last_message_time=? AND title_source=? AND title_version=?
                              AND title_generation_attempted=? AND is_pinned=? AND is_hidden=?
                            """, Integer.class, uid, AGENT, id, time, source, version, attempted, pinned ? 1 : 0, hidden ? 1 : 0);
                    if (matches != 1 || !title.equals(rows.getFirst().get("title")))
                        throw new Validation("已有目录与迁移源不一致，拒绝覆盖");
                    continue;
                }
                changes++;
                if (!mode.equals("apply")) continue;
                if (rows.isEmpty()) db.update("""
                        INSERT INTO agent_session(user_id,agent_id,session_id,gmt_create,gmt_modified) VALUES(?,?,?,?,?)
                        """, uid, AGENT, id, DbTimes.ofEpochMilli(activity.first), DbTimes.now());
                int written = db.update("""
                        UPDATE agent_session SET title=?, title_source=?, title_version=?, title_generation_attempted=?,
                          is_pinned=?, is_hidden=?, last_message_time=?, gmt_modified=?
                        WHERE user_id=? AND agent_id=? AND session_id=? AND last_message_time IS NULL
                        """, title, source, version, attempted, pinned ? 1 : 0, hidden ? 1 : 0, time, DbTimes.now(), uid, AGENT, id);
                if (written != 1) throw new Validation("写入数量不符");
            }
            missing += expected.size();
        }
        System.out.printf("scanned=%d empty=%d visible=%d changes=%d missingSessions=%d missingUsers=%d%n",
                scanned, empty, visible, changes, missing, registered.size());
        if (!registered.isEmpty() || missing != 0) throw new Validation("工作区不完整，请核查挂载和无日志登记行");
        if (mode.equals("verify") && changes != 0) throw new Validation("仍有待迁移会话");
    }
}
