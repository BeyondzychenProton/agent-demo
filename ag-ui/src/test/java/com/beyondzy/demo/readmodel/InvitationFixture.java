package com.beyondzy.demo.readmodel;

import com.beyondzy.demo.mcp.*;
import java.util.*;
import java.util.stream.IntStream;

/** 隔离候选人顺序是确定的。工具没有网络或通知能力，只保存调用计数。 */
final class InvitationFixture implements McpServer {
    private static final String TOOL="invite_candidates";
    private static final List<String> PEOPLE=IntStream.rangeClosed(1,20).mapToObj(i->"候选人"+i).toList();
    private final java.util.concurrent.atomic.AtomicInteger attempts=new java.util.concurrent.atomic.AtomicInteger();
    public String id() { return "test-invitations"; }
    public McpOperationPolicy operationPolicy() { return new McpOperationPolicy() {
        public Set<String> objectFields(String name) { return Set.of("recipients"); }
    }; }
    public List<McpToolDefinition> listTools() {
        return List.of(new McpToolDefinition(TOOL,"虚构候选人邀请。已筛选的20人按顺序为"+PEOPLE+"。逐一传入名字，content 填邀请原文。已有审批的修改只能使用 review_pending_operation。",
                Map.of("type","object","properties",Map.of("recipients",Map.of("type","array","items",Map.of("type","string"),"title","邀请对象"),
                        "content",Map.of("type","string","title","邀请正文")),"required",List.of("recipients","content")),true));
    }
    public boolean supportsOperation(String name,String user,Map<String,Object> args) {
        return TOOL.equals(name) && "1".equals(user) && args.keySet().equals(Set.of("recipients","content"))
                && args.get("content") instanceof String text && !text.isBlank() && text.length()<=1000 && !text.contains("recipients") && !text.contains("```") && !text.stripLeading().startsWith("{") && !text.stripLeading().startsWith("[")
                && args.get("recipients") instanceof List<?> list && !list.isEmpty() && list.size()<=PEOPLE.size()
                && PEOPLE.subList(0,list.size()).equals(list);
    }
    public McpCallResult callTool(String name,Map<String,Object> args,String user) {
        if (!supportsOperation(name,user,args)) return McpCallResult.failure("BLOCKED","对象错误",null);
        return McpCallResult.success(Map.of("attempts",attempts.incrementAndGet(),"simulated",true));
    }
}
