package com.beyondzy.demo.service.permission;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.beyondzy.demo.mcp.*;
import com.beyondzy.demo.service.mcp.*;

import org.junit.jupiter.api.Test;

import java.util.Map;

class ManagedPermissionGuardTest {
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
