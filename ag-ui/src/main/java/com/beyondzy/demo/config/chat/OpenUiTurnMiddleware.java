package com.beyondzy.demo.config.chat;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.middleware.ModelCallInput;
import io.agentscope.core.message.*;
import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.util.JsonUtils;
import com.beyondzy.demo.readmodel.ChatItems;
import com.beyondzy.demo.support.ContentValues;
import java.util.*;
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
    private final Function<RuntimeContext, List<SessionEvent>> facts;
    private record Instructions(String prompt) {}

    public OpenUiTurnMiddleware(Function<RuntimeContext, Map<String, Object>> turnMetadata) {
        this(turnMetadata, OpenUiPolicy.disabled());
    }
    public OpenUiTurnMiddleware(Function<RuntimeContext, Map<String, Object>> turnMetadata, OpenUiPolicy policy) {
        this(turnMetadata, policy, context -> List.of());
    }
    public OpenUiTurnMiddleware(Function<RuntimeContext, Map<String, Object>> turnMetadata, OpenUiPolicy policy,
            Function<RuntimeContext, List<SessionEvent>> facts) {
        this.turnMetadata = turnMetadata; this.policy = policy; this.facts = facts;
    }

    public static Map<String, Object> metadata(String version) {
        if (version == null) return Map.of();
        String prompt = PROMPTS.get(version);
        if (prompt == null) throw new IllegalArgumentException("不支持的聊天 UI 版本，请刷新页面");
        return Map.of(VERSION_KEY, version, PROMPT_KEY, prompt);
    }

    @Override public Set<ExtensionPoint> activePoints() {
        return Set.of(ExtensionPoint.ON_AGENT, ExtensionPoint.ON_SYSTEM_PROMPT, ExtensionPoint.ON_MODEL_CALL);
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
            var state = new CatalogState(context.getUserId(), context.getSessionId(), policy, metadata);
            context.put(CatalogState.class, state);
            if (state.onDemand) prompt = state.bootstrap;
            else if (metadata.containsKey(OpenUiPolicy.POLICY_KEY)) prompt = "本轮不使用OpenUI；其他平台能力、业务工具和审批按各自规则。";
            context.put(Instructions.class, new Instructions(policy.generationEnabled() ? prompt : "本轮不使用OpenUI；其他平台能力、业务工具和审批按各自规则。"));
            return next.apply(input);
        });
    }

    @Override public Mono<String> onSystemPrompt(Agent agent, RuntimeContext context, String prompt) {
        var ui = context.get(Instructions.class);
        return Mono.just(ui == null || ui.prompt().isEmpty() ? prompt : prompt + "\n\n" + ui.prompt()
                + "\n活动偏好表单如需汇总，活动主题使用 Input 字段 theme，标签活动主题，人数使用数字字段 attendeeCount，标签人数。"
                + "表单内 @ToAssistant 只传固定指令，不传第二个参数。只汇总实际收到的办理条件，禁止列出或猜测仅供原卡回看的字段。");
    }

    /** 仅改模型请求副本：旧目录压为收据，保留混合业务结果及调用配对。 */
    @Override public Flux<AgentEvent> onModelCall(Agent agent, RuntimeContext context, ModelCallInput input,
            Function<ModelCallInput, Flux<AgentEvent>> next) {
        return Flux.defer(() -> {
            var state = context.get(CatalogState.class);
            if (state == null) return next.apply(input);
            if (state.onDemand && !state.historyChecked) {
                state.historyChecked = true;
                var committed = new ChatItems();
                facts.apply(context).forEach(committed::apply);
                for (var item : committed.drainChanges()) {
                    if (item.call() != null && OpenUiPolicy.TOOL_NAME.equals(item.call().getName()) && item.result() != null) {
                        state.currentCalls.add(item.call().getId());
                        var receipt = receipt(item.result());
                        if (state.validFull(receipt)) state.everProvided = true;
                        else if ("unavailable".equals(receipt.get("status"))) state.failed = true;
                    }
                }
            }
            var messages = input.messages(); int keep = -1;
            var names = new HashMap<String, String>();
            for (int i = 0; i < messages.size(); i++) {
                var msg = messages.get(i);
                for (var call : msg.getContentBlocks(ToolUseBlock.class)) names.put(call.getId(), call.getName());
            }
            for (int i = 0; i < messages.size(); i++) {
                for (var result : messages.get(i).getContentBlocks(ToolResultBlock.class)) {
                    if (state.currentCalls.contains(result.getId()) && internal(result, names) && state.validFull(receipt(result))) keep = i;
                }
            }
            var view = new ArrayList<Msg>(); boolean kept = false;
            for (int i = 0; i < messages.size(); i++) {
                var msg = messages.get(i); var blocks = new ArrayList<ContentBlock>(); boolean changed = false;
                for (var block : msg.getContent()) {
                    if (block instanceof ToolResultBlock result && internal(result, names)) {
                        boolean full = state.validFull(receipt(result));
                        if (i == keep && !kept && full && state.enabled()) { kept = true; blocks.add(result); }
                        else { blocks.add(resultWithText(result, "界面规范历史收据；本轮自主判断是否需要UI。")); changed = true; }
                    } else blocks.add(block);
                }
                view.add(changed ? msg.withContent(blocks) : msg);
            }
            if (kept && state.enabled()) {
                var references = new LinkedHashMap<String, String>();
                for (var msg : messages) for (var result : msg.getContentBlocks(ToolResultBlock.class)) {
                    if (!internal(result, names) && result.getId() != null && result.getId().length() <= 200) {
                        String name = Objects.toString(result.getName(), names.getOrDefault(result.getId(), ""));
                        if (name.length() <= 200) { references.remove(result.getId()); references.put(result.getId(), name);
                            if (references.size() > 4) references.remove(references.keySet().iterator().next()); }
                    }
                }
                var latest = references.entrySet().stream().skip(Math.max(0, references.size() - 4L))
                        .map(e -> Map.of("toolCallId", e.getKey(), "toolName", e.getValue())).toList();
                if (!latest.isEmpty()) view.add(Msg.builder().role(MsgRole.SYSTEM).textContent(
                        "ToolResult第一参数是toolCallId，不能使用toolName。以下仅为上下文调用标识；仍只可引用本轮在前已完成的真实业务结果，资格由原服务校验，不确定时用Markdown："
                                + JsonUtils.getJsonCodec().toJson(latest)).build());
            }
            state.observe(kept);
            if (state.failed && state.onDemand) view.add(Msg.builder().role(MsgRole.SYSTEM)
                    .textContent("本次OpenUI规范不可用；其他平台能力、业务权限与审批按各自规则。").build());
            var tools = input.tools().stream().filter(t -> !OpenUiPolicy.TOOL_NAME.equals(t.getName()) || state.available()).toList();
            return next.apply(new ModelCallInput(List.copyOf(view), tools, input.options(), input.model()));
        });
    }
    /** 只识别原轮次的内联目录或已实际装载且摘要一致的历史目录。 */
    public static String cardCatalog(Map<String,Object> metadata,List<ToolResultBlock> results,OpenUiPolicy policy) {
        String version=Objects.toString(metadata.get(VERSION_KEY),"");
        if (!PROMPTS.containsKey(version)) return null;
        if (!metadata.containsKey(OpenUiPolicy.POLICY_KEY))
            return PROMPTS.get(version).equals(metadata.get(PROMPT_KEY)) ? (VERSION.equals(version)?"inline":"meeting-v1") : null;
        var state=new CatalogState(null,null,policy,metadata);
        if (state.enabled()) for (var result:results)
            if (OpenUiPolicy.TOOL_NAME.equals(result.getName()) && result.getState()==ToolResultState.SUCCESS
                    && state.validFull(receipt(result))) return state.revision;
        return null;
    }

    private static boolean internal(ToolResultBlock result, Map<String, String> names) {
        return OpenUiPolicy.TOOL_NAME.equals(result.getName()) || OpenUiPolicy.TOOL_NAME.equals(names.get(result.getId()));
    }
    private static ToolResultBlock resultWithText(ToolResultBlock result, String text) {
        return new ToolResultBlock(result.getId(), result.getName(), List.of(TextBlock.builder().text(text).build()),
                result.getMetadata(), result.getState(), result.getExecutionDetails());
    }
    @SuppressWarnings("unchecked")
    private static Map<String, Object> receipt(ToolResultBlock result) {
        try { return JsonUtils.getJsonCodec().fromJson(ContentValues.resultText(result), Map.class); }
        catch (RuntimeException unavailable) { return Map.of(); }
    }

    /** 单次执行的状态，不保存在共享Tool实例中；恢复依据来自已接受metadata与真实已提交结果。 */
    public static final class CatalogState {
        private final String user, session;
        private final OpenUiPolicy policy;
        private final boolean onDemand;
        private final String revision, hash, bootstrap;
        private final Set<String> currentCalls = java.util.concurrent.ConcurrentHashMap.newKeySet();
        private boolean provided, everProvided, refillUsed, failed, historyChecked;
        CatalogState(String user, String session, OpenUiPolicy policy, Map<String, Object> metadata) {
            this.user = user; this.session = session; this.policy = policy;
            var accepted = metadata.get(OpenUiPolicy.POLICY_KEY) instanceof Map<?, ?> map ? map : Map.of();
            onDemand = VERSION.equals(metadata.get(VERSION_KEY)) && accepted.get("format") instanceof Number n && n.doubleValue() == 1.0
                    && "on-demand".equals(accepted.get("mode"));
            revision = Objects.toString(accepted.get("catalogRevision"), ""); hash = Objects.toString(accepted.get("catalogSha256"), "");
            bootstrap = Objects.toString(accepted.get("bootstrap"), "");
            failed = onDemand && (!revision.matches("r[0-9]+") || !hash.matches("[a-f0-9]{64}") || bootstrap.isEmpty() || bootstrap.length() > 4000);
            if (onDemand && !failed && policy.generationEnabled()) try { OpenUiPolicy.catalog(revision, hash); }
            catch (RuntimeException unavailable) { failed = true; }
        }
        public boolean matches(String user, String session) { return this.user != null && this.user.equals(user) && this.session != null && this.session.equals(session); }
        boolean enabled() { return onDemand && policy.generationEnabled() && !failed; }
        synchronized boolean available() { return enabled() && !provided; }
        boolean validFull(Map<String, Object> result) {
            return onDemand && "loaded".equals(result.get("status")) && revision.equals(result.get("catalogRevision"))
                    && hash.equals(result.get("sha256")) && result.get("specification") instanceof String body && OpenUiPolicy.sha256(body).equals(hash);
        }
        synchronized void observe(boolean full) {
            if (!enabled()) return;
            if (full) { provided = true; everProvided = true; return; }
            if (everProvided && provided || everProvided && !refillUsed) {
                if (refillUsed) failed = true;
                else { provided = false; refillUsed = true; }
            }
        }
        public synchronized Map<String, Object> load(String callId) {
            if (callId == null || callId.isBlank()) return Map.of("status", "unavailable", "reasonCode", "missing_call", "fallback", "markdown");
            if (!enabled()) return Map.of("status", "unavailable", "reasonCode", "not_enabled", "fallback", "markdown");
            currentCalls.add(callId);
            var result = new LinkedHashMap<String, Object>();
            result.put("uiVersion", VERSION); result.put("catalogRevision", revision); result.put("sha256", hash);
            if (provided) { result.put("status", "already_loaded"); return result; }
            try {
                String body = OpenUiPolicy.catalog(revision, hash);
                provided = true; everProvided = true;
                result.put("status", "loaded"); result.put("specification", body); return result;
            } catch (RuntimeException unavailable) {
                failed = true;
                return Map.of("status", "unavailable", "reasonCode", "catalog_invalid", "fallback", "markdown");
            }
        }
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
