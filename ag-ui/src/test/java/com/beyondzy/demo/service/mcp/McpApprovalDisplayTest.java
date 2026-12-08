package com.beyondzy.demo.service.mcp;

import static org.junit.jupiter.api.Assertions.*;
import com.beyondzy.demo.exception.mcp.McpManagementException;
import com.beyondzy.demo.mcp.McpToolDefinition;
import java.util.*;
import org.junit.jupiter.api.Test;

class McpApprovalDisplayTest {
    private static Map<String,Object> config() {
        return Map.of("schemaVersion",1,"operationName","发送邮件","impactText","收件人将收到邮件",
                "fields",List.of(Map.of("path","/to","label","收件人","hideWhenEmpty",true)));
    }
    @Test void configurationIsSharedBySourceIdentitySurvivesDiscoveryAndHasVersionedTransactionalAudit()throws Exception{
        var h=McpHarness.open();var server=new McpHarness.Server();
        server.definitions=List.of(new McpToolDefinition("mail.send","邮件",Map.of("type","object","properties",Map.of("to",Map.of("type","string"))),true));
        h.mount(server);long id=h.id(),tool=h.toolId("mail.send");
        String hash=h.jdbc.queryForObject("SELECT definition_hash FROM ai_mcp_tool WHERE id=?",String.class,tool);
        h.service.approvalDisplay(id,tool,config(),0,McpHarness.ADMIN);
        assertEquals("发送邮件",h.service.approvalDisplay(server.id(),"mail.send").config().operationName());
        assertEquals(1,h.service.approvalDisplay(server.id(),"mail.send").version());
        h.service.approvalDisplay(id,tool,config(),1,McpHarness.ADMIN);
        assertEquals(1,h.toolVersion(id,tool));
        assertEquals("ASK",h.service.toolDetail(id,tool).get("approvalPolicy"));
        assertEquals(hash,h.jdbc.queryForObject("SELECT definition_hash FROM ai_mcp_tool WHERE id=?",String.class,tool));
        assertThrows(McpManagementException.class,()->h.service.approvalDisplay(id,tool,null,0,McpHarness.ADMIN));
        server.definitions=List.of();h.service.verify(id,McpHarness.ADMIN);
        server.definitions=List.of(new McpToolDefinition("mail.send","新说明",Map.of("type","object","properties",Map.of("recipients",Map.of("type","array"))),true));
        h.service.verify(id,McpHarness.ADMIN);
        assertEquals("发送邮件",h.service.approvalDisplay(server.id(),"mail.send").config().operationName());
        assertTrue(h.service.history(id,1,20).toString().contains("TOOL_APPROVAL_DISPLAY_CHANGED"));
        h.jdbc.execute("DROP TABLE ai_mcp_operation");
        assertThrows(RuntimeException.class,()->h.service.approvalDisplay(id,tool,null,1,McpHarness.ADMIN));
        assertEquals("发送邮件",h.service.approvalDisplay(server.id(),"mail.send").config().operationName());
        assertEquals(1,h.toolVersion(id,tool));
    }
    @Test void invalidExpressionsAndUnrecognizedConfigurationCannotChangeDisplayOrVersion()throws Exception{
        var h=McpHarness.open();var server=new McpHarness.Server();h.mount(server);long id=h.id(),tool=h.toolId("meeting.list_mine");
        var c=new HashMap<>(config());c.put("fields",List.of(Map.of("path","/to","label","目标","hideWhenEmpty",true,"hidden",true)));
        var error=assertThrows(McpManagementException.class,()->h.service.approvalDisplay(id,tool,c,0,McpHarness.ADMIN));
        assertEquals(400,error.status());assertEquals(0,h.toolVersion(id,tool));
        assertNull(h.service.toolDetail(id,tool).get("approvalDisplay"));
    }
}
