package com.beyondzy.demo.config.chat;

import com.beyondzy.demo.mcp.ragflow.RagflowDatasetCatalog;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.util.StringUtils;

/** 目录只供后台使用，不注册 MCP 工具。关闭聊天检索仍能进行上线前配置。 */
@Configuration(proxyBeanMethods = false)
public class RagflowCatalogConfiguration {
    static class Configured implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return configured(context.getEnvironment());
        }
    }

    private static boolean configured(Environment env) {
        return StringUtils.hasText(env.getProperty("ragflow.endpoint"))
                && StringUtils.hasText(env.getProperty("ragflow.api-key"));
    }

    @Bean
    RagflowDatasetCatalog ragflowDatasetCatalog(Environment env) {
        if (!configured(env)) return RagflowDatasetCatalog.unconfigured();
        var settings = Binder.get(env).bind("ragflow", RagflowProperties.class).get();
        return new RagflowDatasetCatalog(settings);
    }
}
