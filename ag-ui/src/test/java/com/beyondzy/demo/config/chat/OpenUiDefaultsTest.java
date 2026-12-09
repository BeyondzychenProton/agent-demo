package com.beyondzy.demo.config.chat;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

/** 只装配 UI 策略工厂，验证真实 @Value 默认值及覆盖；不启动数据库、模型或业务工具。 */
class OpenUiDefaultsTest {
    @Test void defaultsEnableEveryAuthenticatedUserOnBothChannels() {
        var policy = policy(Map.of());
        for (String user : new String[] { "6", "another-user", "new-user" }) {
            for (String channel : new String[] { "web-pc", "web-h5" }) {
                var caps = policy.capabilities(user, channel);
                assertEquals(true, caps.get("generationEnabled"));
                assertEquals(true, caps.get("renderEnabled"));
                assertEquals(true, caps.get("interactionEnabled"));
                assertEquals("on-demand", caps.get("generationMode"));
                assertEquals(false, caps.get("openUrlEnabled"));
                assertTrue(policy.metadata(user, OpenUiTurnMiddleware.VERSION, channel).containsKey(OpenUiPolicy.POLICY_KEY));
            }
        }
        for (String user : new String[] { null, "", " " }) assertFalse(policy.channelEnabled(user, "web-pc"));
        assertFalse(policy.channelEnabled("6", "unknown"));
    }

    @Test void explicitSwitchesAndUserListsOverrideDefaults() {
        var restricted = policy(Map.of("chat.openui.rollout-user-ids", " 6, 7 ", "chat.openui.h5-enabled", "false"));
        assertTrue(restricted.channelEnabled("6", "web-pc"));
        assertTrue(restricted.channelEnabled("7", "web-pc"));
        assertFalse(restricted.channelEnabled("another-user", "web-pc"));
        assertFalse(restricted.channelEnabled("6", "web-h5"));
        assertFalse(policy(Map.of("chat.openui.rollout-user-ids", "")).channelEnabled("6", "web-pc"));
        assertEquals(false, policy(Map.of("chat.openui.generation-enabled", "false")).capabilities("6", "web-pc").get("generationEnabled"));
        assertEquals(false, policy(Map.of("chat.openui.render-enabled", "false")).capabilities("6", "web-pc").get("renderEnabled"));
        assertEquals(false, policy(Map.of("chat.openui.interaction-enabled", "false")).capabilities("6", "web-pc").get("interactionEnabled"));
        assertEquals(false, policy(Map.of("chat.openui.generation-mode", "disabled")).capabilities("6", "web-pc").get("generationEnabled"));
    }

    private static OpenUiPolicy policy(Map<String, Object> overrides) {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test-overrides", overrides));
            context.getBeanFactory().registerSingleton("configuration", new ChatConfiguration());
            var definition = new RootBeanDefinition(OpenUiPolicy.class);
            definition.setFactoryBeanName("configuration");
            definition.setFactoryMethodName("openUiPolicy");
            definition.setAutowireMode(RootBeanDefinition.AUTOWIRE_CONSTRUCTOR);
            context.registerBeanDefinition("openUiPolicy", definition);
            context.refresh();
            return context.getBean(OpenUiPolicy.class);
        }
    }
}
