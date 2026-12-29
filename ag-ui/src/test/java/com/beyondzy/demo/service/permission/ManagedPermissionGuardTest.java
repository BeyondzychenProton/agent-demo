package com.beyondzy.demo.service.permission;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.beyondzy.demo.domain.user.UserBean;
import com.beyondzy.demo.mapper.permission.PermissionStateMapper;
import com.beyondzy.demo.mapper.user.UserMapper;
import com.beyondzy.demo.mcp.*;
import com.beyondzy.demo.service.mcp.*;
import com.beyondzy.demo.service.permission.impl.PermissionToolAccessServiceImpl;
import com.beyondzy.demo.service.skill.SkillVisibilityService;

import org.junit.jupiter.api.Test;

import java.util.Map;

class ManagedPermissionGuardTest {
    @Test
    void retrievalDoesNotRequireAnySkillForActiveAccount() {
        var state = mock(PermissionStateMapper.class);
        var visibility = mock(SkillVisibilityService.class);
        var users = mock(UserMapper.class);
        var account = new UserBean();
        account.setIsDeleted(UserBean.NOT_DELETED);
        account.setLocalDisabled(UserBean.LOCAL_ENABLED);
        account.setIsAdmin(UserBean.REGULAR_USER);
        when(users.findToolAccount(2)).thenReturn(account);
        var access = new PermissionToolAccessServiceImpl(state, visibility, users);
        assertTrue(access.allowed("ragflow", "ragflow_retrieval", "2"));
        account.setLocalDisabled(UserBean.LOCAL_DISABLED);
        assertFalse(access.allowed("ragflow", "ragflow_retrieval", "2"));
        account.setLocalDisabled(UserBean.LOCAL_ENABLED);
        account.setIsDeleted(UserBean.DELETED);
        assertFalse(access.allowed("ragflow", "ragflow_retrieval", "2"));
        account.setIsDeleted(UserBean.NOT_DELETED);
        account.setMantianxingUserId(12L);
        assertFalse(access.allowed("ragflow", "ragflow_retrieval", "2"));
        account.setMustChangePassword(UserBean.PASSWORD_MUST_CHANGE);
        assertFalse(access.allowed("ragflow", "ragflow_retrieval", "2"));
        account.setMustChangePassword(UserBean.PASSWORD_CURRENT);
        assertTrue(access.allowed("ragflow", "ragflow_retrieval", "2"));
        assertFalse(access.allowed("ragflow", "ragflow_retrieval", "3"));
        verifyNoInteractions(state, visibility);
    }

    @Test
    void builtInAccessRequiresExactSourceIdentityAndValidRuntimeUser() {
        var users = mock(UserMapper.class);
        var state = mock(PermissionStateMapper.class);
        var access = new PermissionToolAccessServiceImpl(state, mock(SkillVisibilityService.class), users);
        for (String id : new String[] {null, "", "0", "-1", "1.2", "9223372036854775808"}) {
            assertFalse(access.allowed("ragflow", "ragflow_retrieval", id));
        }
        assertFalse(access.allowed("mantianxing", "ragflow_retrieval", "2"));
        assertFalse(access.allowed("ragflow", "ragflow_list_datasets", "2"));
        verify(state).forTool("mantianxing", "ragflow_retrieval", "session-chat");
        verify(state).forTool("ragflow", "ragflow_list_datasets", "session-chat");
        verifyNoInteractions(users);
    }

    @Test
    void revokedPermissionAndDatabaseFailureNeverReachProvider() {
        var delegate = mock(McpServer.class);
        when(delegate.id()).thenReturn("mantianxing");
        var permissions = mock(PermissionToolAccessService.class);
        var server =
                new ManagedMcpServer(
                        delegate,
                        mock(McpManagementService.class),
                        mock(McpRegistry.class),
                        permissions, (provider, tool) -> com.beyondzy.demo.enums.mcp.McpApprovalPolicy.ASK);
        assertEquals("FORBIDDEN", server.callTool("room.query", Map.of(), "2").code());
        when(permissions.allowed("mantianxing", "room.query", "2"))
                .thenThrow(new IllegalStateException("db unavailable"));
        assertEquals(
                "AUTHORIZATION_UNAVAILABLE", server.callTool("room.query", Map.of(), "2").code());
        verify(delegate, never()).callTool(any(), any(), any());
    }

    @Test
    void authorizedCallKeepsAuthenticatedIdentity() {
        var delegate = mock(McpServer.class);
        when(delegate.id()).thenReturn("mantianxing");
        var arguments = Map.<String, Object>of("userId", "spoofed");
        when(delegate.callTool("room.query", arguments, "2"))
                .thenReturn(McpCallResult.success("ok"));
        var server =
                new ManagedMcpServer(
                        delegate,
                        mock(McpManagementService.class),
                        mock(McpRegistry.class),
                        (provider, tool, user) -> "2".equals(user),
                        (provider, tool) -> com.beyondzy.demo.enums.mcp.McpApprovalPolicy.ASK);
        assertTrue(server.callTool("room.query", arguments, "2").success());
        verify(delegate).callTool("room.query", arguments, "2");
    }
}
