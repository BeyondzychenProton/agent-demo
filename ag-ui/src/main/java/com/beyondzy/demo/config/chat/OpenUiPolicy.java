package com.beyondzy.demo.config.chat;

import com.beyondzy.demo.enums.chat.OpenUiGenerationMode;
import java.util.Map;
import java.util.Set;

/** UI表达策略；不授予会话数据、Skill、MCP或审批权限。 */
public record OpenUiPolicy(boolean generationEnabled, OpenUiGenerationMode mode, boolean renderEnabled,
        boolean interactionEnabled, boolean pcEnabled, boolean h5Enabled, Set<String> users, String revision) {
    public static final String TOOL_NAME = "load_ui_catalog";
    public static final String POLICY_KEY = "chat_ui_policy";
    public OpenUiPolicy { users = Set.copyOf(users); }
    public static OpenUiPolicy disabled() {
        return new OpenUiPolicy(false, OpenUiGenerationMode.INLINE, false, false, false, false, Set.of(), "disabled");
    }
    public boolean channelEnabled(String user, String channel) {
        return users.contains(user) && ("web-pc".equals(channel) && pcEnabled || "web-h5".equals(channel) && h5Enabled);
    }
    public Map<String, Object> capabilities(String user, String channel) {
        boolean render = channelEnabled(user, channel) && renderEnabled;
        boolean generation = render && generationEnabled && mode == OpenUiGenerationMode.INLINE;
        var value = new java.util.LinkedHashMap<String, Object>();
        if (generation) value.put("uiVersion", OpenUiTurnMiddleware.VERSION);
        value.put("generationEnabled", generation); value.put("generationMode", mode.code());
        value.put("renderEnabled", render); value.put("interactionEnabled", render && interactionEnabled);
        value.put("openUrlEnabled", false); value.put("policyRevision", revision);
        return Map.copyOf(value);
    }
    public Map<String, Object> metadata(String user, String version, String channel) {
        if (version == null) return Map.of();
        var legacy = OpenUiTurnMiddleware.metadata(version); // Unknown versions still reject new requests.
        String actualChannel = channel == null ? "web-pc" : channel;
        // C0 never accepts new on-demand format; C1 adds its full execution path separately.
        boolean enabled = channelEnabled(user, actualChannel) && renderEnabled && generationEnabled && mode == OpenUiGenerationMode.INLINE;
        if (enabled) return legacy;
        return Map.of(OpenUiTurnMiddleware.VERSION_KEY, version, POLICY_KEY,
                Map.of("format", 1, "mode", OpenUiGenerationMode.DISABLED.code(), "channel", actualChannel, "policyRevision", revision));
    }
}
