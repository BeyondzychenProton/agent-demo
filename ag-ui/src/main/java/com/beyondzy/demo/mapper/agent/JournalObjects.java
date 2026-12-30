package com.beyondzy.demo.mapper.agent;

import io.agentscope.core.session.AtomicSessionStorage;
import java.nio.charset.StandardCharsets;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/** 每个工作会话独立的 SDK 对象空间。版本冲突只能由 SDK 重新读头处理。 */
public record JournalObjects(JdbcTemplate jdbc, String workId) implements AtomicSessionStorage {
    private static byte[] key(String path) {
        var bytes = path.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > 512) throw new IllegalArgumentException("岗位日志对象路径超过上限");
        return bytes;
    }

    @Override public Value read(String path) {
        return jdbc.query("""
                SELECT object_version,payload FROM ai_specialist_journal
                WHERE work_id=? AND object_path=?
                """, rs -> rs.next() ? new Value(rs.getLong(1), rs.getBytes(2)) : null, workId, key(path));
    }

    @Override public boolean compareAndSet(String path, long expectedVersion, byte[] bytes) {
        if (expectedVersion == 0) {
            try {
                return jdbc.update("""
                        INSERT INTO ai_specialist_journal(work_id,object_path,object_version,payload)
                        VALUES (?,?,1,?)
                        """, workId, key(path), bytes) == 1;
            } catch (DuplicateKeyException occupied) {
                return false;
            }
        }
        return jdbc.update("""
                UPDATE ai_specialist_journal SET object_version=object_version+1,payload=?
                WHERE work_id=? AND object_path=? AND object_version=?
                """, bytes, workId, key(path), expectedVersion) == 1;
    }
}
