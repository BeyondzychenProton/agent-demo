package com.beyondzy.demo.config.chat;

import com.beyondzy.demo.contract.ApprovalPresentation;
import com.beyondzy.demo.mcp.McpBoundTool;
import com.beyondzy.demo.session.ApprovalPresentations;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.ToolCallState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.session.SessionRecorder;
import java.util.*;
import java.util.function.Function;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

/** 权限 gate 之前生成快照，随原审批事实提交；不改变执行参数和已批准续跑状态。 */
public final class ApprovalPresentationMiddleware implements MiddlewareBase {
    private final Map<String, McpBoundTool> tools = new HashMap<>();
    private final Function<RuntimeContext, List<SessionEvent>> facts;
    private final Function<RuntimeContext, Map<String, String>> participantNames;
    public ApprovalPresentationMiddleware(List<McpBoundTool> tools, Function<RuntimeContext, List<SessionEvent>> facts) {
        this(tools, facts, context -> Map.of());
    }
    public ApprovalPresentationMiddleware(List<McpBoundTool> tools, Function<RuntimeContext, List<SessionEvent>> facts,
            Function<RuntimeContext, Map<String, String>> participantNames) {
        this.participantNames = participantNames;
        tools.forEach(t -> this.tools.put(t.getName(), t));
        this.facts = facts;
    }
    @Override public Set<ExtensionPoint> activePoints() { return Set.of(ExtensionPoint.ON_ACTING); }
    @Override public Flux<AgentEvent> onActing(Agent agent, RuntimeContext context, ActingInput input,
            Function<ActingInput, Flux<AgentEvent>> next) {
        return Flux.defer(() -> {
            var recorder = SessionRecorder.from(context);
            if (recorder == null) return Flux.error(new IllegalStateException("缺少审批事实记录器"));
            var prior = facts.apply(context);
            var calls = new ArrayList<ToolUseBlock>();
            for (var call : input.toolCalls()) {
                // ALLOWED 来自原确认结果，恢复时禁止用当前配置覆盖已核对的内容。
                if (call.getState() == ToolCallState.ALLOWED) { calls.add(call); continue; }
                var metadata = new LinkedHashMap<>(call.getMetadata());
                metadata.remove(ApprovalPresentation.METADATA_KEY);
                metadata.remove(ApprovalPresentation.METADATA_VERSION_KEY);
                if (!"request_user_choice".equals(call.getName()) && !com.beyondzy.demo.tools.UserChoiceTools.CARD.equals(call.getName())) {
                    var tool = tools.get(call.getName());
                    var identity = tool == null ? Map.of("registeredName", call.getName()) : tool.approvalIdentity();
                    var schema = tool == null ? Map.<String, Object>of() : tool.approvalSchema();
                    var settings = tool == null ? ApprovalPresentation.Settings.defaults() : tool.approvalSettings();
                    var presentation = ApprovalPresentations.create(call, recorder.turnId(), prior, identity, schema, settings, false, com.beyondzy.demo.enums.mcp.McpProvider.MANTIANXING.code().equals(identity.get("serviceKey"))
                            ? participantNames.apply(context) : Map.of());
                    metadata.put(ApprovalPresentation.METADATA_KEY, presentation);
                    metadata.put(ApprovalPresentation.METADATA_VERSION_KEY, 1);
                }
                calls.add(ToolUseBlock.builder().id(call.getId()).name(call.getName()).input(call.getInput())
                        .content(call.getContent()).state(call.getState()).metadata(metadata).build());
            }
            return next.apply(new ActingInput(List.copyOf(calls)));
        }).subscribeOn(Schedulers.boundedElastic());
    }
}
