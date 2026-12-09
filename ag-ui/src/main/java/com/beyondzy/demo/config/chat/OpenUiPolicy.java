package com.beyondzy.demo.config.chat;

import com.beyondzy.demo.enums.chat.OpenUiGenerationMode;
import java.util.Map;
import java.util.Set;
import java.nio.charset.StandardCharsets;
import io.agentscope.core.util.JsonUtils;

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
        // 通配符只覆盖已认证用户；UI 能力不替代控制器的身份与业务权限校验。
        return user != null && !user.isBlank() && (users.contains("*") || users.contains(user))
                && ("web-pc".equals(channel) && pcEnabled || "web-h5".equals(channel) && h5Enabled);
    }
    public Map<String, Object> capabilities(String user, String channel) {
        boolean render = channelEnabled(user, channel) && renderEnabled;
        boolean generation = render && generationEnabled && mode != OpenUiGenerationMode.DISABLED;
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
        boolean enabled = channelEnabled(user, actualChannel) && renderEnabled && generationEnabled && mode != OpenUiGenerationMode.DISABLED;
        if (enabled && (mode == OpenUiGenerationMode.INLINE || OpenUiTurnMiddleware.LEGACY_VERSION.equals(version))) return legacy;
        if (enabled) try {
            var catalog = catalogManifest();
            String bootstrap = resource("/openui/chat-ui-bootstrap-v1.txt");
            if (!sha256(bootstrap).equals(manifest().get("bootstrapSha256"))) throw new IllegalStateException("UI引导摘要不匹配");
            return Map.of(OpenUiTurnMiddleware.VERSION_KEY, version, POLICY_KEY, Map.of("format", 1,
                    "mode", OpenUiGenerationMode.ON_DEMAND.code(), "channel", actualChannel,
                    "catalogRevision", catalog.get("catalogRevision"), "catalogSha256", catalog.get("sha256"),
                    "bootstrap", bootstrap, "policyRevision", revision));
        } catch (RuntimeException unavailable) {
            return Map.of(OpenUiTurnMiddleware.VERSION_KEY, version, POLICY_KEY, Map.of("format", 1,
                    "mode", OpenUiGenerationMode.DISABLED.code(), "channel", actualChannel, "policyRevision", revision,
                    "reasonCode", "catalog_unavailable"));
        }
        return Map.of(OpenUiTurnMiddleware.VERSION_KEY, version, POLICY_KEY,
                Map.of("format", 1, "mode", OpenUiGenerationMode.DISABLED.code(), "channel", actualChannel, "policyRevision", revision));
    }
    @SuppressWarnings("unchecked")
    private static Map<String, Object> manifest() {
        return JsonUtils.getJsonCodec().fromJson(resource("/openui/catalog-manifest.json"), Map.class);
    }
    @SuppressWarnings("unchecked")
    public static Map<String, Object> catalogManifest() {
        return (Map<String, Object>) ((java.util.List<?>) manifest().get("catalogs")).getFirst();
    }
    public static String catalog(String revision, String hash) {
        for (Object entry : (java.util.List<?>) manifest().get("catalogs")) {
            var item = (Map<?, ?>) entry;
            if (!revision.equals(item.get("catalogRevision")) || !hash.equals(item.get("sha256"))) continue;
            String path = String.valueOf(item.get("resource"));
            if (!path.matches("/openui/catalogs/chat-ui-v1/r[0-9]+\\.txt")) throw new IllegalStateException("目录路径不受支持");
            String body = resource(path);
            if (!sha256(body).equals(hash)) throw new IllegalStateException("目录摘要不匹配");
            return body;
        }
        throw new IllegalStateException("固定目录不可用");
    }
    public static String sha256(String text) {
        try { return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    private static String resource(String path) {
        try (var input = OpenUiPolicy.class.getResourceAsStream(path)) {
            if (input == null) throw new IllegalStateException("缺少固定UI资产");
            return new String(input.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        } catch (java.io.IOException error) { throw new IllegalStateException("固定UI资产不可读", error); }
    }
}
