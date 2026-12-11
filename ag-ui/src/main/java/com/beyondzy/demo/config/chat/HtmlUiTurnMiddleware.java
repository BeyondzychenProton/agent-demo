package com.beyondzy.demo.config.chat;

import io.agentscope.core.agent.*;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.*;
import io.agentscope.core.middleware.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import reactor.core.publisher.*;

/** HTML 轮次资格、历史参数副本压缩及流式资源边界。 */
public final class HtmlUiTurnMiddleware implements MiddlewareBase {
    private final HtmlUiPolicy policy;
    private final Function<RuntimeContext,Map<String,Object>> metadata;
    public HtmlUiTurnMiddleware(HtmlUiPolicy policy,Function<RuntimeContext,Map<String,Object>> metadata) {
        this.policy=policy; this.metadata=metadata;
    }
    public static final class State {
        private final String user,session;
        private final boolean accepted;
        public final AtomicLong bytes=new AtomicLong();
        State(RuntimeContext c,boolean accepted){user=c.getUserId();session=c.getSessionId();this.accepted=accepted;}
        public boolean permitted(HtmlUiPolicy p){return accepted && p.canGenerate(user);}
        public boolean allowed(RuntimeContext c,HtmlUiPolicy p){return accepted && Objects.equals(user,c.getUserId())
            && Objects.equals(session,c.getSessionId()) && p.canGenerate(user);}
    }
    @Override public Set<ExtensionPoint> activePoints(){return Set.of(ExtensionPoint.ON_AGENT,ExtensionPoint.ON_SYSTEM_PROMPT,ExtensionPoint.ON_MODEL_CALL);}
    @Override public Flux<AgentEvent> onAgent(Agent agent,RuntimeContext c,AgentInput input,Function<AgentInput,Flux<AgentEvent>> next){
        return Flux.defer(()->{
            boolean continuation=input.msgs().isEmpty() || input.msgs().stream().anyMatch(m->!m.getContentBlocks(ToolResultBlock.class).isEmpty()
                || m.getMetadata().containsKey(Msg.METADATA_CONFIRM_RESULTS));
            var m=input.msgs().stream().map(Msg::getMetadata).filter(v->v.containsKey(HtmlUiPolicy.METADATA_KEY)).findFirst()
                .orElseGet(()->continuation?metadata.apply(c):Map.of());
            var value=m.get(HtmlUiPolicy.METADATA_KEY) instanceof Map<?,?> map?map:Map.of();
            var state=new State(c,HtmlUiPolicy.VERSION.equals(value.get("version")) && Boolean.TRUE.equals(value.get("generationEnabled")));
            c.put(State.class,state);
            return next.apply(input).contextWrite(ctx->ctx.put(State.class,state));
        });
    }
    @Override public Mono<String> onSystemPrompt(Agent agent,RuntimeContext c,String prompt){
        var state=c.get(State.class);
        if(state==null || !state.allowed(c,policy)) return Mono.just(prompt);
        try(var in=HtmlUiTurnMiddleware.class.getResourceAsStream("/htmlui/html-ui-v1.txt")){
            if(in==null) return Mono.error(new IllegalStateException("HTML说明不可用"));
            return Mono.just(prompt+"\n\n"+new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
        }catch(java.io.IOException error){return Mono.error(new IllegalStateException("HTML说明不可用"));}
    }
    @Override public Flux<AgentEvent> onModelCall(Agent agent,RuntimeContext c,ModelCallInput input,Function<ModelCallInput,Flux<AgentEvent>> next){
        var state=c.get(State.class); boolean allowed=state!=null && state.allowed(c,policy);
        var tools=input.tools().stream().filter(t->!HtmlUiPolicy.TOOL_NAME.equals(t.getName()) || allowed).toList();
        var model=allowed?new HtmlUiBudgetModel(input.model(),state.bytes):input.model();
        return next.apply(new ModelCallInput(compress(input.messages()),tools,input.options(),model));
    }
    private static String receipt(ToolResultBlock result) {
        var safe = new LinkedHashMap<String,Object>(com.beyondzy.demo.readmodel.HtmlArtifactExposure.summary(
                com.beyondzy.demo.support.ContentValues.resultText(result)));
        if (safe.get("artifactId") instanceof String id) safe.put("reference", "::html-artifact{id=\""+id+"\"}");
        else safe = new LinkedHashMap<>(Map.of("status","unavailable","fallback","markdown"));
        return io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(safe);
    }
    /** 只处理有真实终结结果配对的调用；不改原Msg和SessionLog。 */
    public static List<Msg> compress(List<Msg> messages){
        var active=new HashMap<String,ToolUseBlock>();
        Set<ContentBlock> paired=Collections.newSetFromMap(new IdentityHashMap<>());
        for(var m:messages)for(var block:m.getContent()) {
            if(block instanceof ToolUseBlock call) active.put(call.getId(),call);
            else if(block instanceof ToolResultBlock result && result.getState()!=ToolResultState.RUNNING) {
                var call=active.remove(result.getId());
                if(call!=null && HtmlUiPolicy.TOOL_NAME.equals(call.getName())
                    && (result.getName()==null || result.getName().isBlank() || HtmlUiPolicy.TOOL_NAME.equals(result.getName()))) {
                    paired.add(call);paired.add(result);
                }
            }
        }
        var view=new ArrayList<Msg>();
        for(var m:messages){var blocks=new ArrayList<ContentBlock>();boolean changed=false;
            for(var b:m.getContent()){
                if(b instanceof ToolUseBlock call && paired.contains(call)){
                    blocks.add(new ToolUseBlock(call.getId(),call.getName(),Map.of("notice","HTML生成参数已归档"),"{}",Map.of(),call.getState()));changed=true;
                }else if(b instanceof ToolResultBlock result && paired.contains(result)){
                    blocks.add(new ToolResultBlock(result.getId(),result.getName(),List.of(TextBlock.builder().text(receipt(result)).build()),Map.of(),result.getState(),null));changed=true;
                }else blocks.add(b);
            }
            view.add(changed?m.withContent(blocks):m);
        }return List.copyOf(view);
    }
}
