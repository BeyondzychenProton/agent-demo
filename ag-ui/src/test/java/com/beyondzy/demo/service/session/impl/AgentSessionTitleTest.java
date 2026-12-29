package com.beyondzy.demo.service.session.impl;

import static org.junit.jupiter.api.Assertions.*;
import com.beyondzy.demo.support.ChatTestDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class AgentSessionTitleTest {
    private final ChatTestDatabase db = new ChatTestDatabase();
    private final com.beyondzy.demo.service.session.AgentSessionService service = db.agentSessions;

    AgentSessionTitleTest() {
        service.register(1, "agent", "session");
        // 模拟 V26 前的跨用户同名历史，当前登记接口禁止新增这种记录。
        db.jdbc.update("INSERT INTO agent_session(user_id,agent_id,session_id,gmt_create,gmt_modified) "
                + "VALUES (2,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", "agent", "session");
        service.register(1, "agent", "other");
    }

    @AfterEach void close() { db.close(); }

    @Test
    void generatedNameNeverOverwritesManualNameAndClaimSurvivesReopening() {
        assertTrue(service.claimTitleGeneration(1, "agent", "session"));
        service.rename(1, "agent", "session", "手动名称");
        assertFalse(service.nameIfAbsent(1, "agent", "session", "模型名称"));
        var reopened = db.agentSessions;
        assertFalse(reopened.claimTitleGeneration(1, "agent", "session"));
        assertEquals("手动名称", reopened.title(1, "agent", "session"));
        assertTrue(service.nameIfAbsent(2, "agent", "session", "另一用户的名称"));
        service.rename(2, "agent", "session", "生成后手动修改");
        assertEquals("生成后手动修改", reopened.title(2, "agent", "session"));
    }
    @Test
    void sidebarSurvivesReopeningAndHidingDoesNotChangeTitlesOrOtherUsers() {
        service.rename(1, "agent", "session", "原名称");
        service.pin(1, "agent", "session", true);
        service.pin(1, "agent", "other", true);
        var reopened = db.agentSessions;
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
        assertNull(service.title(1, "agent", "session"));
        service.rename(1, "agent", "session", "产品会议");
        service.rename(2, "agent", "session", "另一用户");
        service.rename(1, "agent", "session", "更新后的会议");
        var reopened = db.agentSessions;
        assertEquals("更新后的会议", reopened.title(1, "agent", "session"));
        assertEquals("另一用户", reopened.title(2, "agent", "session"));
        assertNull(reopened.title(1, "agent", "other"));
    }

}
