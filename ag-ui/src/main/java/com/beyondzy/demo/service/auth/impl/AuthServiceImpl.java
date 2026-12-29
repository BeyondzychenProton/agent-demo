package com.beyondzy.demo.service.auth.impl;

import com.beyondzy.demo.domain.user.UserBean;
import com.beyondzy.demo.service.auth.AuthService;
import com.beyondzy.demo.service.auth.AuthService.LoginResult;
import com.beyondzy.demo.service.auth.AuthSessionService;
import com.beyondzy.demo.service.user.UserService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** 登录、注销与当前用户查询。 */
@Service
public class AuthServiceImpl implements AuthService {
    private final UserService users;
    private final AuthSessionService sessions;

    private final LoginAttempts attempts;

    public AuthServiceImpl(UserService users, AuthSessionService sessions, LoginAttempts attempts) {
        this.attempts = attempts;
        this.users = users;
        this.sessions = sessions;
    }

    @Override
    // 仅预期的登录拒绝需要提交计数，系统异常仍回滚。
    @Transactional(rollbackFor = Exception.class, noRollbackFor = LoginAttempts.Rejected.class)
    public LoginResult login(String phone, String password, boolean rememberMe) {
        if (phone == null || phone.isBlank() || password == null || password.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "手机号和密码不能为空");
        String normalized = phone.strip();
        UserBean user = users.findByPhone(normalized);
        var attempt = attempts.begin(user == null ? normalized : user.getPhone());
        if (user == null || !users.matchesPassword(user, password)) throw attempts.failed(attempt);
        var session = sessions.create(user.getId(), rememberMe);
        attempts.succeeded(attempt);
        return new LoginResult(user, session);
    }

    @Override
    public void logout(String rawToken) {
        sessions.deleteByRawToken(rawToken);
    }

    @Override
    public UserBean requireUser(long userId) {
        UserBean user = users.findById(userId);
        if (user == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "用户不存在");
        return user;
    }
}
