package com.beyondzy.demo.mcp;

import java.util.*;

/** 普通工具直接使用发现的 Schema 与 MCP 回执。仅由提供方声明额外的业务约束。 */
public interface McpOperationPolicy {
    McpOperationPolicy STANDARD=new McpOperationPolicy() {};

    record Check(String name,Map<String,Object> args,String title,String impact) {}
    record Dependency(String source,String receiptKey,String argument) {}

    default Map<String,Object> prepare(String name,Map<String,Object> args,String origin) { return args; }
    default Set<String> protectedFields(String name) { return Set.of(); }
    default Set<String> objectFields(String name) { return Set.of(); }
    default String generatedKey(String name) { return null; }
    default Check check(String name,Map<String,Object> args) { return null; }
    default boolean accepts(String name,Map<String,Object> args,Object response) { return false; }
    default Dependency dependency(String name) { return null; }
    default McpCallResult receipt(String name,Map<String,Object> args,McpCallResult result) {
        return result.success() && result.body()==null ? McpCallResult.failure("UNCONFIRMED","缺少工具回执",null) : result;
    }
}
