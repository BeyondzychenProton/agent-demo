package com.beyondzy.demo.service.auth;

import com.beyondzy.demo.service.auth.impl.AuthServiceImpl;
import com.beyondzy.demo.service.auth.impl.LoginAttempts;
import com.beyondzy.demo.mapper.auth.LoginAttemptMapper;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.beyondzy.demo.domain.auth.AuthSessionBean;
import com.beyondzy.demo.domain.user.UserBean;
import com.beyondzy.demo.support.DbTimes;
import com.beyondzy.demo.service.user.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class AuthServiceTest {
    private LoginAttempts attempts() {
        var mapper = mock(LoginAttemptMapper.class);
        when(mapper.read(org.mockito.ArgumentMatchers.anyString())).thenReturn(new LoginAttemptMapper.State("", null));
        return new LoginAttempts(mapper, 5, Duration.ofMinutes(15), Duration.ofMinutes(10));
    }

    @Test
    void rejectsBadPassword() {
        UserService users = mock(UserService.class);
        AuthSessionService sessions = mock(AuthSessionService.class);
        UserBean user = new UserBean();
        user.setId(1L);
        user.setPhone("13900000000");
        when(users.findByPhone("13900000000")).thenReturn(user);
        when(users.matchesPassword(user, "wrong")).thenReturn(false);
        AuthService auth = new AuthServiceImpl(users, sessions, attempts());
        assertThrows(ResponseStatusException.class, () -> auth.login("13900000000", "wrong", false));
    }

    @Test
    void loginReturnsCreatedSession() {
        UserService users = mock(UserService.class);
        AuthSessionService sessions = mock(AuthSessionService.class);
        UserBean user = new UserBean();
        user.setId(1L);
        user.setName("演示用户");
        user.setPhone("13900000000");
        when(users.findByPhone("13900000000")).thenReturn(user);
        when(users.matchesPassword(user, "test-fixture-password")).thenReturn(true);
        AuthSessionBean row = new AuthSessionBean();
        row.setId(8L);
        row.setExpiresAt(DbTimes.now().plusSeconds(1));
        when(sessions.create(1L, true)).thenReturn(new AuthSessionService.CreatedSession("raw-token", row));
        AuthService auth = new AuthServiceImpl(users, sessions, attempts());
        var result = auth.login("13900000000", "test-fixture-password", true);
        assertEquals("raw-token", result.session().rawToken());
        assertEquals(1L, result.user().getId());
    }
}
