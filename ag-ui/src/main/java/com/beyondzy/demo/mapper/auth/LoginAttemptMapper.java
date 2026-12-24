package com.beyondzy.demo.mapper.auth;

import java.time.LocalDateTime;
import org.apache.ibatis.annotations.*;

/** 每个手机号一行，写入占位行先取得排他锁，包括首次并发登录。 */
@Mapper
public interface LoginAttemptMapper {
    record State(String failures, LocalDateTime lockedUntil) {}

    @Insert("""
            INSERT INTO auth_login_attempt (phone_hash, failures, expires_at)
            VALUES (#{key}, '', #{now})
            ON DUPLICATE KEY UPDATE phone_hash = #{key}
            """)
    void acquire(@Param("key") String key, @Param("now") LocalDateTime now);

    @Select("SELECT failures, locked_until FROM auth_login_attempt WHERE phone_hash = #{key} FOR UPDATE")
    State read(@Param("key") String key);

    @Update("""
            UPDATE auth_login_attempt SET failures = #{failures}, locked_until = #{lockedUntil},
                expires_at = #{expiresAt} WHERE phone_hash = #{key}
            """)
    void save(@Param("key") String key, @Param("failures") String failures,
              @Param("lockedUntil") LocalDateTime lockedUntil, @Param("expiresAt") LocalDateTime expiresAt);

    @Delete("DELETE FROM auth_login_attempt WHERE phone_hash = #{key}")
    void clear(@Param("key") String key);

    @Delete("DELETE FROM auth_login_attempt WHERE expires_at <= #{now} LIMIT 100")
    void deleteExpired(@Param("now") LocalDateTime now);
}
