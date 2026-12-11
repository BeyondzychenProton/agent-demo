package com.beyondzy.demo.tools;
import com.beyondzy.demo.config.chat.HtmlUiPolicy;
import com.beyondzy.demo.service.chat.HtmlArtifactService;
import io.agentscope.core.permission.*;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.util.JsonUtils;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class HtmlArtifactToolTest {
 @Test void missingRuntimeIsDeniedAndDoesNotWrite() {
  var service=mock(HtmlArtifactService.class);var tool=new HtmlArtifactTool(service,HtmlUiPolicy.disabled());
  assertEquals(PermissionBehavior.DENY,tool.checkPermissions(Map.of("html","SOURCE"),PermissionContextState.builder().build()).block().getBehavior());
  var result=tool.callAsync(null).block();assertEquals(ToolResultState.ERROR,result.getState());
  assertFalse(JsonUtils.getJsonCodec().toJson(result).contains("SOURCE"));verifyNoInteractions(service);
 }
}
