package com.beyondzy.demo.config.chat;
import org.junit.jupiter.api.Test;
import io.agentscope.core.message.*;
import io.agentscope.core.util.JsonUtils;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class HtmlArtifactContextTest {
 @Test void completedSuccessAndFailureCompressCopiesButPendingRemains(){
  String secret="UNIQUE_HTML_SOURCE";
  var call=ToolUseBlock.builder().id("c").name(HtmlUiPolicy.TOOL_NAME).input(Map.of("html",secret)).content(secret).build();
  var original=Msg.builder().role(MsgRole.ASSISTANT).content(List.of(call)).build();
  var result=Msg.builder().role(MsgRole.TOOL).content(List.of(ToolResultBlock.builder().state(ToolResultState.SUCCESS).id("c").name(HtmlUiPolicy.TOOL_NAME)
   .output(List.of(TextBlock.builder().text(secret).build())).build())).build();
  assertTrue(JsonUtils.getJsonCodec().toJson(HtmlUiTurnMiddleware.compress(List.of(original))).contains(secret));
  assertFalse(JsonUtils.getJsonCodec().toJson(HtmlUiTurnMiddleware.compress(List.of(original,result))).contains(secret));
  assertTrue(JsonUtils.getJsonCodec().toJson(original).contains(secret));
 }
 @Test void duplicateIdsDoNotCrossToolsOrRemoveUnfinishedCall(){
  var first=ToolUseBlock.builder().id("same").name(HtmlUiPolicy.TOOL_NAME).input(Map.of("html","OLD_SOURCE")).build();
  var done=ToolResultBlock.builder().state(ToolResultState.SUCCESS).id("same").name(HtmlUiPolicy.TOOL_NAME).output(TextBlock.builder().text("OLD_SOURCE").build()).build();
  var business=ToolUseBlock.builder().id("same").name("business").input(Map.of("value","BUSINESS")).build();
  var receipt=ToolResultBlock.builder().state(ToolResultState.SUCCESS).id("same").name("business").output(TextBlock.builder().text("BUSINESS_RESULT").build()).build();
  var pending=ToolUseBlock.builder().id("same").name(HtmlUiPolicy.TOOL_NAME).input(Map.of("html","PENDING_SOURCE")).build();
  var messages=List.of(Msg.builder().role(MsgRole.ASSISTANT).content(List.of(first)).build(),
   Msg.builder().role(MsgRole.TOOL).content(List.of(done)).build(),
   Msg.builder().role(MsgRole.ASSISTANT).content(List.of(business)).build(),
   Msg.builder().role(MsgRole.TOOL).content(List.of(receipt)).build(),
   Msg.builder().role(MsgRole.ASSISTANT).content(List.of(pending)).build());
  String result=JsonUtils.getJsonCodec().toJson(HtmlUiTurnMiddleware.compress(messages));
  assertFalse(result.contains("OLD_SOURCE"));assertTrue(result.contains("BUSINESS_RESULT"));assertTrue(result.contains("PENDING_SOURCE"));
 }

 @Test void runningResultDoesNotRemoveRecoveryParameters(){
  var call=ToolUseBlock.builder().id("c").name(HtmlUiPolicy.TOOL_NAME).input(Map.of("html","PENDING_SOURCE")).build();
  var progress=ToolResultBlock.builder().id("c").name(HtmlUiPolicy.TOOL_NAME).state(ToolResultState.RUNNING)
   .output(TextBlock.builder().text("working").build()).build();
  var messages=List.of(Msg.builder().role(MsgRole.ASSISTANT).content(List.of(call)).build(),
   Msg.builder().role(MsgRole.TOOL).content(List.of(progress)).build());
  assertTrue(JsonUtils.getJsonCodec().toJson(HtmlUiTurnMiddleware.compress(messages)).contains("PENDING_SOURCE"));
 }

}
