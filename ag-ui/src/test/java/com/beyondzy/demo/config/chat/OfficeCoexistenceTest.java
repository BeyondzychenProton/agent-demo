package com.beyondzy.demo.config.chat;

import com.beyondzy.demo.config.langfuse.LangfuseSpanEnricher;
import com.beyondzy.demo.config.langfuse.LangfuseTracing;
import com.beyondzy.demo.mcp.McpServer;
import com.beyondzy.demo.mcp.McpToolDefinition;
import com.beyondzy.demo.support.ChatFileFixture;
import com.beyondzy.demo.support.ChatTestDatabase;
import io.agentscope.core.tracing.OtelTracingMiddleware;
import io.opentelemetry.api.OpenTelemetry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OfficeCoexistenceTest {
    @Test void mountsMcpAndTracingWithFileTools(@TempDir Path root) throws Exception {
        var server = mock(McpServer.class);
        when(server.id()).thenReturn("local");
        var schema = Map.<String, Object>of("type", "object");
        when(server.toolsForMount()).thenReturn(List.of(
                new McpToolDefinition("lookup", "查询", schema, false),
                new McpToolDefinition("execute", "同名工具", schema, true)));
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("local", server);
        var tracing = new LangfuseTracing(List.of(
                new OtelTracingMiddleware(OpenTelemetry.noop()), new LangfuseSpanEnricher()));
        try (var f = new ChatFileFixture(Files.createDirectory(root.resolve("files")));
             var sessions = new ChatConfiguration().sessions(
                     new ChatFileSettings(true, true, f.root, "test@sha256:" + "a".repeat(64)),
                     f.files, "", "", "", f.db.display, f.db.readModels, f.db.agentSessions,
                     "http://127.0.0.1:1", "/chat/completions", "isolated", "test", root.resolve("logs").toString(),
                     f.users, beans.getBeanProvider(McpServer.class),
                     beans.getBeanProvider(com.beyondzy.demo.service.agent.WorkCoordinator.class), null, null, tracing, 100,
                     ChatTestDatabase.openUiPolicy(), HtmlUiPolicy.disabled(), null)) {
            assertEquals(true, sessions.fileCapabilities().get("uploadEnabled"));
            assertEquals(true, sessions.fileCapabilities().get("downloadEnabled"));
            assertEquals(List.of("lookup", "execute_mcp"), sessions.mcpRegisteredTools());
        }
    }
}
