package com.beyondzy.demo.tools;
import com.beyondzy.demo.config.chat.*;
import com.beyondzy.demo.service.chat.HtmlArtifactService;
import io.agentscope.core.tool.*;
import io.agentscope.core.message.*;
import io.agentscope.core.permission.*;
import io.agentscope.core.util.JsonUtils;
import java.util.*;
import reactor.core.publisher.Mono;
/** 仅保存本轮不可变HTML；模型不能指定身份、路径或覆盖已有产物。 */
public final class HtmlArtifactTool extends ToolBase {
 private final HtmlArtifactService service; private final HtmlUiPolicy policy;
 public HtmlArtifactTool(HtmlArtifactService service,HtmlUiPolicy policy){
  super(ToolBase.builder().name(HtmlUiPolicy.TOOL_NAME).description("保存自包含HTML可视化；成功后仅引用收据reference，不输出源码。")
   .inputSchema(Map.of("type","object","additionalProperties",false,"required",List.of("title","summary","html"),"properties",Map.of(
    "title",Map.of("type","string","minLength",1,"maxLength",80),"summary",Map.of("type","string","minLength",1,"maxLength",500),
    "html",Map.of("type","string","minLength",1,"maxLength",262144)))).readOnly(false).concurrencySafe(true));
  this.service=service;this.policy=policy;
 }
 @Override public Mono<PermissionDecision> checkPermissions(Map<String,Object> input,PermissionContextState context){
  return Mono.deferContextual(ctx->Mono.just(ctx.hasKey(HtmlUiTurnMiddleware.State.class) && ctx.<HtmlUiTurnMiddleware.State>get(HtmlUiTurnMiddleware.State.class).permitted(policy) && valid(input)
   ? PermissionDecision.allow(getName()):PermissionDecision.deny("HTML能力上下文不可用")));
 }
 private static boolean valid(Map<String,Object> input){return input!=null && input.keySet().equals(Set.of("title","summary","html"))
  && input.values().stream().allMatch(v->v instanceof String);}
 @Override public Mono<ToolResultBlock> callAsync(ToolCallParam param){return Mono.fromSupplier(()->{
  var c=param==null?null:param.getRuntimeContext();var state=c==null?null:c.get(HtmlUiTurnMiddleware.State.class);
  try{
   if(state==null || !state.allowed(c,policy) || !valid(param.getInput()) || param.getToolUseBlock()==null)
    return unavailable("disabled");
   var i=param.getInput();var receipt=service.save(c.getUserId(),c.getSessionId(),c.getRunId(),param.getToolUseBlock().getId(),
    (String)i.get("title"),(String)i.get("summary"),(String)i.get("html"));
   return ToolResultBlock.text(JsonUtils.getJsonCodec().toJson(receipt)).withState(ToolResultState.SUCCESS);
  }catch(com.beyondzy.demo.exception.chat.HtmlArtifactException failure){return unavailable(failure.reasonCode());}
   catch(RuntimeException failure){return unavailable("storage_unavailable");}
 });}
 private static ToolResultBlock unavailable(String reason){return ToolResultBlock.text(JsonUtils.getJsonCodec().toJson(Map.of("status","unavailable","reasonCode",reason,"fallback","markdown"))).withState(ToolResultState.ERROR);}
}
