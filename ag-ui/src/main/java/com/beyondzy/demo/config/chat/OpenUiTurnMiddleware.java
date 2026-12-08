package com.beyondzy.demo.config.chat;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** 按轮次固定 UI 目录；普通客户端与后续未声明能力的请求不继承 UI 说明。 */
public final class OpenUiTurnMiddleware implements MiddlewareBase {
    public static final String VERSION = "chat-ui-v1";
    public static final String LEGACY_VERSION = "meeting-v1";
    public static final String VERSION_KEY = "chat_ui_version";
    public static final String PROMPT_KEY = "chat_ui_prompt";
    private static final Map<String, String> PROMPTS = Map.of(VERSION, loadPrompt(VERSION), LEGACY_VERSION, loadPrompt(LEGACY_VERSION));
    private final Function<RuntimeContext, Map<String, Object>> turnMetadata;
    private final OpenUiPolicy policy;
    private record Instructions(String prompt) {}

    public OpenUiTurnMiddleware(Function<RuntimeContext, Map<String, Object>> turnMetadata) {
        this(turnMetadata, OpenUiPolicy.disabled());
    }
    public OpenUiTurnMiddleware(Function<RuntimeContext, Map<String, Object>> turnMetadata, OpenUiPolicy policy) {
        this.turnMetadata = turnMetadata; this.policy = policy;
    }

    public static Map<String, Object> metadata(String version) {
        if (version == null) return Map.of();
        String prompt = PROMPTS.get(version);
        if (prompt == null) throw new IllegalArgumentException("不支持的聊天 UI 版本，请刷新页面");
        return Map.of(VERSION_KEY, version, PROMPT_KEY, prompt);
    }

    @Override public Set<ExtensionPoint> activePoints() {
        return Set.of(ExtensionPoint.ON_AGENT, ExtensionPoint.ON_SYSTEM_PROMPT);
    }

    @Override public Flux<AgentEvent> onAgent(Agent agent, RuntimeContext context, AgentInput input,
                                             Function<AgentInput, Flux<AgentEvent>> next) {
        return Flux.defer(() -> {
            boolean continuation = input.msgs().isEmpty() || input.msgs().stream().anyMatch(message ->
                    message.getMetadata().containsKey(Msg.METADATA_CONFIRM_RESULTS)
                            || !message.getContentBlocks(ToolResultBlock.class).isEmpty());
            var metadata = input.msgs().stream().map(Msg::getMetadata)
                    .filter(m -> m.containsKey(VERSION_KEY)).findFirst()
                    .orElseGet(() -> continuation ? turnMetadata.apply(context) : Map.of());
            String prompt = PROMPTS.containsKey(metadata.getOrDefault(VERSION_KEY, "")) && metadata.get(PROMPT_KEY) instanceof String text ? text : "";
            context.put(Instructions.class, new Instructions(policy.generationEnabled() ? prompt : "本轮仅使用Markdown回答；业务工具和审批保持原规则。"));
            return next.apply(input);
        });
    }

    @Override public Mono<String> onSystemPrompt(Agent agent, RuntimeContext context, String prompt) {
        var ui = context.get(Instructions.class);
        return Mono.just(ui == null || ui.prompt().isEmpty() ? prompt : prompt + "\n\n" + ui.prompt());
    }

    private static String loadPrompt(String version) {
        try (var stream = OpenUiTurnMiddleware.class.getResourceAsStream("/openui/" + version + ".txt")) {
            if (stream == null) throw new IllegalStateException("缺少 OpenUI 目录说明，请运行前端 openui:prompt");
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException error) {
            throw new IllegalStateException("无法读取 OpenUI 目录说明", error);
        }
    }
}
