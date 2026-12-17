package com.beyondzy.demo.service.session.impl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import com.beyondzy.demo.mapper.session.AgentSessionMapper;
import com.beyondzy.demo.service.session.SessionObjectService;
import io.agentscope.core.session.AtomicSessionStorage;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AgentSessionTitleTest {
    @Test
    void generatedNameNeverOverwritesManualNameAndClaimSurvivesReopening() {
        var objects = new MemoryObjects();
        var service = new AgentSessionServiceImpl(mock(AgentSessionMapper.class), objects);
        assertTrue(service.claimTitleGeneration(1, "agent", "session"));
        service.rename(1, "agent", "session", "手动名称");
        assertFalse(service.nameIfAbsent(1, "agent", "session", "模型名称"));
        var reopened = new AgentSessionServiceImpl(mock(AgentSessionMapper.class), objects);
        assertFalse(reopened.claimTitleGeneration(1, "agent", "session"));
        assertEquals("手动名称", reopened.title(1, "agent", "session"));
        assertTrue(service.nameIfAbsent(2, "agent", "session", "另一用户的名称"));
        service.rename(2, "agent", "session", "生成后手动修改");
        assertEquals("生成后手动修改", reopened.title(2, "agent", "session"));
    }
    @Test
    void sidebarSurvivesReopeningAndHidingDoesNotChangeTitlesOrOtherUsers() {
        var objects = new MemoryObjects();
        var service = new AgentSessionServiceImpl(mock(AgentSessionMapper.class), objects);
        service.rename(1, "agent", "session", "原名称");
        service.pin(1, "agent", "session", true);
        service.pin(1, "agent", "other", true);
        var reopened = new AgentSessionServiceImpl(mock(AgentSessionMapper.class), objects);
        assertEquals(java.util.Set.of("session", "other"), reopened.sidebar(1, "agent").pinned());
        reopened.pin(1, "agent", "other", false);
        reopened.hide(1, "agent", "session");
        reopened.hide(1, "agent", "session");
        assertTrue(service.sidebar(1, "agent").pinned().isEmpty());
        assertEquals(java.util.Set.of("session"), service.sidebar(1, "agent").hidden());
        assertEquals("原名称", service.title(1, "agent", "session"));
        assertEquals(com.beyondzy.demo.service.session.AgentSessionService.Sidebar.empty(), service.sidebar(2, "agent"));
        assertThrows(IllegalArgumentException.class, () -> reopened.pin(1, "agent", "session", true));
    }

    @Test
    void storesAndReplacesTitlesIndependentlyForEachUser() {
        var objects = new MemoryObjects();
        var service = new AgentSessionServiceImpl(mock(AgentSessionMapper.class), objects);
        assertNull(service.title(1, "agent", "session"));
        service.rename(1, "agent", "session", "产品会议");
        service.rename(2, "agent", "session", "另一用户");
        service.rename(1, "agent", "session", "更新后的会议");
        var reopened = new AgentSessionServiceImpl(mock(AgentSessionMapper.class), objects);
        assertEquals("更新后的会议", reopened.title(1, "agent", "session"));
        assertEquals("另一用户", reopened.title(2, "agent", "session"));
        assertNull(reopened.title(1, "agent", "other"));
    }

    private static final class MemoryObjects implements SessionObjectService {
        private final Map<String, AtomicSessionStorage.Value> values = new HashMap<>();
        public AtomicSessionStorage.Value read(long userId, String path) { return values.get(userId + ":" + path); }
        public Map<String, byte[]> readPayloads(long userId, java.util.List<String> paths) {
            Map<String, byte[]> result = new HashMap<>();
            for (String path : paths) {
                var value = read(userId, path);
                if (value != null) result.put(path, value.bytes());
            }
            return result;
        }
        public boolean compareAndSet(long userId, String path, long expected, byte[] bytes) {
            String key = userId + ":" + path;
            var current = values.get(key);
            if ((current == null ? 0 : current.version()) != expected) return false;
            values.put(key, new AtomicSessionStorage.Value(expected + 1, bytes));
            return true;
        }
    }
}
