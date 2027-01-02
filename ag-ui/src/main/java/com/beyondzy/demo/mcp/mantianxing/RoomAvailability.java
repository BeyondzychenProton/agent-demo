package com.beyondzy.demo.mcp.mantianxing;

import com.beyondzy.demo.mcp.*;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** 在原审批参数上重新查可用性。不能以旧候选、查询失败或未经批准的查询授予预约权限。 */
public class RoomAvailability implements McpOperationPolicy {
    public static final RoomAvailability INSTANCE=new RoomAvailability();

    @Override public String generatedKey(String name) { return "room.reserve".equals(name)?"requestId":null; }
    @Override public Map<String,Object> prepare(String name,Map<String,Object> args,String origin) {
        if (generatedKey(name)==null) return args;
        var copy=new LinkedHashMap<>(args);
        copy.put("requestId",UUID.nameUUIDFromBytes(origin.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString());
        return copy;
    }
    @Override public Set<String> protectedFields(String name) {
        return "room.reserve".equals(name)?Set.of("requestId","roomId","attendeePhones"):Set.of();
    }
    @Override public Set<String> objectFields(String name) {
        return switch(name) {
            case "room.reserve" -> Set.of("roomId","startTime");
            case "room.search" -> Set.of("startTime","endTime");
            default -> Set.of();
        };
    }
    @Override public Check check(String name,Map<String,Object> args) {
        return "room.reserve".equals(name)?new Check("room.search",query(args),"预约前复查会议室",
                "同意查询后，若原会议室仍可用，将自动执行已批准的预约。拒绝或到期将停止预约。"):null;
    }
    @Override public boolean accepts(String name,Map<String,Object> args,Object response) {
        return "room.reserve".equals(name) && matches(args,response);
    }
    @Override public McpCallResult receipt(String name,Map<String,Object> args,McpCallResult result) {
        if (!result.success()) return result;
        if (name.equals("room.reserve") && (!(result.body() instanceof Map<?,?> m) || !validMeeting(m,args))
                || name.equals("room.search") && (!(result.body() instanceof Map<?,?> body)
                    || !"SUCCESS".equals(body.get("status")) || !(body.get("rooms") instanceof List<?>)))
            return McpCallResult.failure("UNCONFIRMED","待核实",null);
        return McpOperationPolicy.super.receipt(name,args,result);
    }

    private static final DateTimeFormatter FORMAT=DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
            .withResolverStyle(java.time.format.ResolverStyle.STRICT);

    /** 查询参数仅由已批准的预约推导，禁止把模型提供的另一个时段当作复查。 */
    public static Map<String,Object> query(Map<String,Object> args) {
        var start=LocalDateTime.parse((String)args.get("startTime"),FORMAT);
        int minutes=Integer.parseInt(args.get("durationMinutes").toString());
        if (args.get("roomId")==null || minutes<=0 || !start.isAfter(LocalDateTime.now(ZoneId.of("Asia/Shanghai"))))
            throw new IllegalArgumentException("预约参数不完整或时段已过");
        int count=args.get("attendeePhones") instanceof List<?> people?Math.max(1,people.size()):1;
        return Map.of("startTime",FORMAT.format(start),"endTime",FORMAT.format(start.plusMinutes(minutes)),"attendeeCount",count);
    }

    public static boolean validMeeting(Map<?,?> receipt,Map<String,Object> args) {
        if (!"CREATED".equals(receipt.get("status"))) return false;
        if (receipt.containsKey("requestId") && !Objects.equals(args.get("requestId"),receipt.get("requestId"))) return false;
        Object id=receipt.get("meetingId");
        return (id instanceof Integer || id instanceof Long) && ((Number)id).longValue()>0;
    }

    public static boolean matches(Map<String,Object> args,Object response) {
        if (!(response instanceof Map<?,?> body) || body.containsKey("status") && !"SUCCESS".equals(body.get("status"))
                || !(body.get("rooms") instanceof List<?> rooms)) return false;
        return rooms.stream().anyMatch(room->room instanceof Map<?,?> r && r.get("chamberId")!=null
                && r.get("chamberId").toString().equals(args.get("roomId").toString())
                && (!r.containsKey("available") || Boolean.TRUE.equals(r.get("available")))
                && (!r.containsKey("occupied") || Boolean.FALSE.equals(r.get("occupied"))));
    }
}
