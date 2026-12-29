package com.beyondzy.demo.config.chat;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** 目录与检索共用的连接配置。ragflow.enabled 只控制聊天工具挂载。 */
@ConfigurationProperties("ragflow")
public record RagflowProperties(
        URI endpoint, String apiKey, @DefaultValue("30s") Duration timeout,
        @DefaultValue("5") int pageSize, @DefaultValue("0.2") double similarityThreshold,
        String rerankId) {

    public RagflowProperties {
        rerankId = rerankId == null ? "" : rerankId.strip();
        if (endpoint == null || endpoint.getHost() == null || endpoint.getUserInfo() != null
                || endpoint.getQuery() != null || endpoint.getFragment() != null
                || !("https".equalsIgnoreCase(endpoint.getScheme()) || "http".equalsIgnoreCase(endpoint.getScheme()))) {
            throw new IllegalArgumentException("ragflow.endpoint 必须是无凭据、无查询参数的 HTTP(S) MCP 地址");
        }
        if (apiKey == null || apiKey.isBlank() || apiKey.chars().anyMatch(c -> c <= 32 || c >= 127)) {
            throw new IllegalArgumentException("请配置有效的 ragflow.api-key");
        }
        if (timeout == null || !timeout.isPositive() || timeout.compareTo(Duration.ofMinutes(5)) > 0) {
            throw new IllegalArgumentException("ragflow.timeout 应大于 0 且不超过 5 分钟");
        }
        if (pageSize < 1 || pageSize > 100 || !Double.isFinite(similarityThreshold)
                || similarityThreshold < 0 || similarityThreshold > 1) {
            throw new IllegalArgumentException("ragflow.page-size 应在 1~100，similarity-threshold 应在 0~1");
        }
    }

    @Override public String toString() {
        return "RagflowProperties[endpoint=" + endpoint + ", apiKey=***]";
    }
}
