package com.beyondzy.demo.config.chat;

import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;

/** HTML 能力独立于 OpenUI；生产准入在专项认可前始终拒绝。 */
public final class HtmlUiPolicy {
    public static final String VERSION = "html-ui-v1";
    public static final String TOOL_NAME = "save_html_artifact";
    public static final String METADATA_KEY = "chat_html_ui";
    private final boolean generation, render, pc, h5;
    private final Set<String> users;
    private final String revision;
    private final BiPredicate<String,String> admission;
    public HtmlUiPolicy(boolean generation, boolean render, boolean pc, boolean h5, Set<String> users, String revision) {
        this(generation, render, pc, h5, users, revision, (user, channel) -> false);
    }
    // 包内测试装配；生产没有可配置的准入绕过入口。
    HtmlUiPolicy(boolean generation, boolean render, boolean pc, boolean h5, Set<String> users, String revision,
            BiPredicate<String,String> admission) {
        this.generation=generation; this.render=render; this.pc=pc; this.h5=h5;
        this.users=Set.copyOf(users); this.revision=revision; this.admission=admission;
    }
    public static HtmlUiPolicy disabled() { return new HtmlUiPolicy(false,false,false,false,Set.of(),"disabled"); }
    public boolean generationEnabled() { return generation; }
    public boolean renderEnabled() { return render; }
    public String revision() { return revision; }
    public boolean canRender(String user) { return canRender(user,"web-pc"); }
    public boolean canGenerate(String user) { return generation && canRender(user); }
    public boolean canRender(String user,String channel) {
        if (!render || user == null || !users.contains(user) || !("web-pc".equals(channel) && pc)) return false;
        // H5 在 V1 保持关闭；未知、异常或无认可证据都拒绝。
        try { return admission.test(user,channel); } catch (RuntimeException unavailable) { return false; }
    }
    public Map<String,Object> capabilities(String user,String channel) {
        boolean allowed=canRender(user,channel);
        return Map.of("version",VERSION,"generationEnabled",allowed && generation,"renderEnabled",allowed,"policyRevision",revision);
    }
    public Map<String,Object> metadata(String user,String version,String channel) {
        if (version == null) return Map.of();
        return Map.of(METADATA_KEY,Map.of("version",VERSION,"generationEnabled",VERSION.equals(version) && generation && canRender(user,channel),
                "channel",channel == null ? "unknown" : channel,"policyRevision",revision));
    }
    public void validateTracing(boolean tracing) {
        if (generation && tracing) throw new IllegalStateException("HTML生成与Langfuse追踪不能同时启用");
    }
}
