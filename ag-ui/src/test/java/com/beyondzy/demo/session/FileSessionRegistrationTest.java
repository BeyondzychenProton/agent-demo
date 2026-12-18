package com.beyondzy.demo.session;

import com.beyondzy.demo.exception.session.SessionNotFoundException;
import com.beyondzy.demo.mapper.session.AgentSessionMapper;
import com.beyondzy.demo.service.session.SessionObjectService;
import com.beyondzy.demo.service.session.impl.AgentSessionServiceImpl;
import com.beyondzy.demo.service.user.UserService;
import com.beyondzy.demo.domain.session.AgentSessionBean;
import java.util.List;
import com.beyondzy.demo.support.ChatTestDatabase;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FileSessionRegistrationTest {
    @Test void disabledAccountCannotClaim(@org.junit.jupiter.api.io.TempDir java.nio.file.Path workspace) {
        var model = mock(io.agentscope.core.model.Model.class);
        when(model.getModelName()).thenReturn("local");
        var users = mock(UserService.class);
        try (var db = new ChatTestDatabase();
             var sessions = new ChatSessions(workspace, model, null, "1", db.display,
                     db.readModels, db.agentSessions, List.of(), null, users)) {
            com.beyondzy.demo.contract.UserContext.run("1", () -> assertThrows(SessionNotFoundException.class,
                    () -> sessions.submit("unclaimed", "key", "test")));
            assertNull(db.agentSessions.findUserId("session-chat", "unclaimed"));
        }
    }
    @Test void missingConflictingAndFailedReadbackBlockSubmission() {
        for (int count : new int[]{0, 1}) {
            var mapper = mock(AgentSessionMapper.class);
            var directory = new AgentSessionServiceImpl(mapper, mock(SessionObjectService.class));
            var foreign = new AgentSessionBean();
            foreign.setUserId(2L);
            foreign.setAgentId("a");
            foreign.setSessionId("id");
            when(mapper.insertIfAbsent(eq(1L), eq("a"), eq("id"), any())).thenReturn(count);
            when(mapper.findOwners("id")).thenReturn(List.of()).thenReturn(List.of())
                    .thenReturn(List.of()).thenReturn(List.of(foreign))
                    .thenReturn(List.of()).thenThrow(new IllegalStateException("读取失败"));
            assertThrows(SessionNotFoundException.class, () -> directory.register(1, "a", "id"));
            assertThrows(SessionNotFoundException.class, () -> directory.register(1, "a", "id"));
            assertThrows(IllegalStateException.class, () -> directory.register(1, "a", "id"));
            verify(mapper, times(3)).insertIfAbsent(eq(1L), eq("a"), eq("id"), any());
        }
    }

    @Test void strictReadsNeverClaimAndLegacyIdsRemainValid() {
        assertThrows(SessionNotFoundException.class, () -> SessionAccess.requireRegistered(null, "a", "id", "1"));
        assertThrows(SessionNotFoundException.class, () -> SessionAccess.requireActiveUser(mock(UserService.class), 1));
        try (var db = new ChatTestDatabase()) {
            var directory = db.agentSessions;
            for (String bad : List.of("../id", "a/b", "..", "", "a".repeat(81)))
                assertThrows(SessionNotFoundException.class, () -> directory.register(1, "a", bad));
            for (String id : List.of("legacy_1", java.util.UUID.randomUUID().toString(),
                    "thread" + java.util.UUID.randomUUID().toString().replace("-", ""))) {
                assertThrows(SessionNotFoundException.class, () -> SessionAccess.requireRegistered(directory, "a", id, "1"));
                assertNull(directory.findUserId("a", id));
                directory.register(1, "a", id);
                SessionAccess.requireRegistered(directory, "a", id, "1");
                for (String user : List.of("0", "01", "2", "-1", "9999999999999999999"))
                    assertThrows(SessionNotFoundException.class, () -> SessionAccess.requireRegistered(directory, "a", id, user));
            }
        }
    }

    @Test void ignoredInsertMustNotAuthorizeAnotherOwnerOrAgent() {
        try (var db = new ChatTestDatabase()) {
            db.jdbc.execute("ALTER TABLE agent_session ADD UNIQUE (session_id)");
            var directory = db.agentSessions;
            directory.register(1, "agent", "shared");
            directory.register(1, "agent", "shared");
            assertThrows(SessionNotFoundException.class, () -> directory.register(2, "agent", "shared"));
            assertThrows(SessionNotFoundException.class, () -> directory.register(1, "other", "shared"));
            directory.hide(1, "agent", "shared");
            assertThrows(SessionNotFoundException.class, () -> directory.register(1, "agent", "shared"));
        }
    }
}
