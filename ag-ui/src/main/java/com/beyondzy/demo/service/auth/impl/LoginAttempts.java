package com.beyondzy.demo.service.auth.impl;

import com.beyondzy.demo.handler.admin.TokenHasher;
import com.beyondzy.demo.mapper.auth.LoginAttemptMapper;
import com.beyondzy.demo.support.DbTimes;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** 与登录共用事务，持有手机号行锁直到失败记录或新会话提交。 */
@Component
public class LoginAttempts {
    private final LoginAttemptMapper mapper;
    private final int limit;
    private final Duration window;
    private final Duration lockDuration;

    public LoginAttempts(LoginAttemptMapper mapper,
                         @Value("${chat.auth.login.max-failures}") int limit,
                         @Value("${chat.auth.login.window}") Duration window,
                         @Value("${chat.auth.login.lock-duration}") Duration lockDuration) {
        if (limit < 1 || window.toMillis() < 1 || lockDuration.toMillis() < 1)
            throw new IllegalArgumentException("登录限制次数和时间必须大于零");
        this.mapper = mapper;
        this.limit = limit;
        this.window = window;
        this.lockDuration = lockDuration;
    }

    record Attempt(String key, String failures) {}

    Attempt begin(String phone) {
        String key = TokenHasher.sha256(phone);
        mapper.acquire(key, DbTimes.now());
        var state = mapper.read(key);
        LocalDateTime now = DbTimes.now();
        if (state.lockedUntil() != null && state.lockedUntil().isAfter(now))
            throw locked(Duration.between(now, state.lockedUntil()));
        return new Attempt(key, state.failures());
    }

    Rejected failed(Attempt attempt) {
        LocalDateTime now = DbTimes.now();
        long cutoff = DbTimes.toEpochMilli(now.minus(window));
        var recent = new ArrayList<String>();
        for (String time : attempt.failures().split(",")) {
            if (!time.isEmpty() && Long.parseLong(time) > cutoff) recent.add(time);
        }
        recent.add(Long.toString(DbTimes.toEpochMilli(now)));
        if (recent.size() >= limit) {
            // 锁定时清空历史，确保锁定期短于统计窗口时，到期也能重新计数。
            LocalDateTime until = now.plus(lockDuration);
            mapper.save(attempt.key(), "", until, until);
            return locked(lockDuration);
        }
        mapper.save(attempt.key(), String.join(",", recent), null, now.plus(window));
        return new Rejected(HttpStatus.UNAUTHORIZED, "手机号或密码错误，还可尝试 " + (limit - recent.size()) + " 次");
    }

    void succeeded(Attempt attempt) {
        mapper.clear(attempt.key());
    }

    private Rejected locked(Duration remaining) {
        long minutes = Math.max(1, Math.ceilDiv(remaining.toMillis(), 60_000L));
        return new Rejected(HttpStatus.TOO_MANY_REQUESTS, "登录失败次数过多，请于 " + minutes + " 分钟后重试");
    }

    static final class Rejected extends ResponseStatusException {
        Rejected(HttpStatus status, String reason) { super(status, reason); }
    }
}
