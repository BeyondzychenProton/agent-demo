package com.beyondzy.demo.mcp.mantianxing;

import com.beyondzy.demo.enums.mcp.McpProvider;
import com.beyondzy.demo.mcp.McpCallResult;
import java.util.Map;
import java.util.Set;

/** 在实际 MCP 调用边界提取最小业务事实。只读顶层协议字段，拒绝文本和嵌套的同名状态。 */
public final class MeetingReceipt {
    public static final String KEY = "app.meetingReceipt.v1";
    private MeetingReceipt() {}

    public static Map<String,Object> metadata(Map<String,String> identity, boolean write,
            Map<String,Object> arguments, McpCallResult response) {
        if (!McpProvider.MANTIANXING.code().equals(identity.get("serviceKey"))) return Map.of();
        String tool = identity.get("sourceToolKey");
        if (!Set.of("room.reserve","meeting.cancel","calendar.verify").contains(tool)) return Map.of();
        var facts = extract(identity,write,arguments,response,tool);
        // 不明或相互矛盾的后续核验不能被先前的成功掩盖。
        return facts.isEmpty() ? Map.of(KEY,Map.of("status","UNKNOWN")) : facts;
    }

    private static Map<String,Object> extract(Map<String,String> identity, boolean write,
            Map<String,Object> arguments, McpCallResult response, String tool) {
        if (!response.success() || !(response.body() instanceof Map<?,?> body)) return Map.of();
        String id = meeting(body.get("meetingId"));
        String requested = meeting(arguments.get("meetingId"));
        if (body.containsKey("meetingId") && id == null) return Map.of();
        if (body.containsKey("requestId") && (!(body.get("requestId") instanceof String key)
                || key.isBlank() || !key.equals(arguments.get("requestId")))) return Map.of();
        String status;
        switch (tool) {
            case "room.reserve" -> {
                if (!write || id == null) return Map.of();
                status = "CREATED";
            }
            case "meeting.cancel" -> {
                if (!write || requested == null || !requested.equals(id)) return Map.of();
                status = "CANCELLED";
            }
            default -> {
                if (write || requested == null || (id != null && !requested.equals(id))
                        || !Boolean.TRUE.equals(body.get("verified"))) return Map.of();
                id = requested;
                status = "VERIFIED";
            }
        }
        if (!status.equals(body.get("status"))) return Map.of();
        return Map.of(KEY, Map.of("identity",identity,"meeting",id,"status",status));
    }

    private static String meeting(Object value) {
        if (!(value instanceof Number || value instanceof String)) return null;
        String id = value.toString();
        return id.matches("[1-9][0-9]{0,18}") ? id : null;
    }
}
