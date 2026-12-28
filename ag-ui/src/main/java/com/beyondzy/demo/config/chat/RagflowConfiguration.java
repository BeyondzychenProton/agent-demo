package com.beyondzy.demo.config.chat;

import com.beyondzy.demo.mcp.McpServer;
import com.beyondzy.demo.mcp.ragflow.RagflowMcpClient;
import com.beyondzy.demo.service.mcp.ManagedMcpServer;
import com.beyondzy.demo.service.mcp.McpApprovalPolicyService;
import com.beyondzy.demo.service.mcp.McpInvocationGuard;
import com.beyondzy.demo.service.mcp.McpManagementService;
import com.beyondzy.demo.service.mcp.McpRegistry;
import com.beyondzy.demo.service.permission.PermissionToolAccessService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "ragflow.enabled", havingValue = "true")
@Conditional(RagflowCatalogConfiguration.Configured.class)
@EnableConfigurationProperties(RagflowProperties.class)
public class RagflowConfiguration {
    @Bean
    McpServer ragflowMcp(RagflowProperties config, McpRegistry registry, McpManagementService management,
            McpInvocationGuard guard, PermissionToolAccessService permissions, McpApprovalPolicyService policies,
            com.beyondzy.demo.service.knowledge.KnowledgeAccessService access) {
        var client = new RagflowMcpClient(config, guard, access);
        registry.register(client, new McpRegistry.Descriptor("RAGFlow 知识检索", config.endpoint().toString(),
                "Streamable HTTP", "Bearer · 凭证已配置", "未配置"));
        return new ManagedMcpServer(client, management, registry, permissions, policies);
    }
}
