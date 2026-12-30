package com.beyondzy.demo.service.agent;

import static org.junit.jupiter.api.Assertions.*;

import com.beyondzy.demo.contract.ApprovalPresentation;
import com.beyondzy.demo.contract.ThreadView.HitlBlock;
import com.beyondzy.demo.mcp.McpCallResult;
import com.beyondzy.demo.mcp.mantianxing.MeetingReceipt;
import com.beyondzy.demo.mcp.mantianxing.MeetingVerification;
import com.beyondzy.demo.session.HitlService.Interaction;
import io.agentscope.core.message.*;
import io.agentscope.core.session.SessionEvent;
import io.agentscope.core.util.JsonUtils;
import java.util.*;
import org.junit.jupiter.api.Test;

class WorkReceiptsTest {
    @Test void bookingAndVerificationShareTheSameRangeChecks() {
        var booking = Map.<String,Object>of("roomId",1,"meetingTheme","联调","requestId","test",
                "attendeePhones",List.of("00000000001"),"durationMinutes",30,"startTime","2028-02-29 23:45:00");
        var schema = Map.<String,Object>of("required",List.of("meetingId","phones","startTime","endTime"),
                "properties",Map.of("meetingId",Map.of("type","integer"),"startTime",Map.of("type","string"),
                        "endTime",Map.of("type","string"),"phones",Map.of("type","array","items",Map.of("type","string"))));
        assertTrue(MeetingVerification.bookingIssues(booking).isEmpty());
        assertEquals("2028-03-01 00:15:00",MeetingVerification.arguments(schema,"44",booking).get("endTime"));
        Map.of("roomId",List.of(0,"1"),"meetingTheme",List.of(" "),"requestId",List.of(""),
                "startTime",List.of("2027-02-29 10:00:00","0000-01-01 00:00:00","9999-12-31 23:55:00"),
                "durationMinutes",List.of(-1,1.5),"attendeePhones",List.of(List.of(1234567),List.of("0000001","0000001")))
                .forEach((key,values) -> values.forEach(value -> {
                    var invalid = new HashMap<>(booking);
                    invalid.put(key,value);
                    assertFalse(MeetingVerification.bookingIssues(invalid).isEmpty(),key);
                    if (Set.of("attendeePhones","startTime","durationMinutes").contains(key))
                        assertTrue(MeetingVerification.arguments(schema,"44",invalid).isEmpty(),key);
                }));
    }

    private static Map<String,String> identity(String tool) {
        return Map.of("serviceKey","mantianxing","sourceToolKey",tool,
                "registeredName",tool.replace('.','_'),"definitionHash","v1");
    }

    private static Interaction approved(String tool) {
        var presentation = new ApprovalPresentation(1,"snapshot",null,"write","t",identity(tool),0,
                "办理","",List.of(),false,List.of(),List.of());
        var h = new HitlBlock("write","",null,"approved",null,null,"approved",null,
                "answer","run",false,null,presentation,null);
        return new Interaction("write","t",null,h,null);
    }

    private static SessionEvent fact(String tool,String id,int target,Map<String,Object> body) {
        var identity = identity(tool);
        var metadata = MeetingReceipt.metadata(identity,!tool.equals("calendar.verify"),
                Map.of("meetingId",target,"requestId","original"),McpCallResult.success(body));
        var block = new ToolResultBlock(id,identity.get("registeredName"),List.of(),metadata,ToolResultState.SUCCESS);
        var message = Msg.builder().role(MsgRole.TOOL).content(block).build();
        return new SessionEvent(1,id,1,1,"tool/result","run","t",true,
                JsonUtils.getJsonCodec().toJson(Map.of("message",message)));
    }

    @Test void matchCreationAndVerificationInOrderAndRejectConflicts() {
        var requests = List.of(approved("room.reserve"));
        var create = fact("room.reserve","write",0,Map.of("status","CREATED","meetingId",9));
        var verified = Map.<String,Object>of("status","VERIFIED","verified",true);
        var verify = fact("calendar.verify","check",9,verified);
        assertEquals("CREATED",WorkReceipts.reconcile("t",requests,List.of(create)));
        assertEquals("VERIFIED",WorkReceipts.reconcile("t",requests,List.of(create,verify)));
        for (var invalid : List.of(List.of(verify,create),List.of(create,verify,verify),
                List.of(create,fact("calendar.verify","check",8,verified)),
                List.of(create,verify,fact("calendar.verify","second",9,Map.of("status","VERIFIED","verified",false))),
                List.of(fact("room.reserve","other",0,Map.of("status","CREATED","meetingId",9)),verify),
                List.of(fact("room.reserve","write",0,Map.of("status","CREATED","meetingId",9,"requestId","other")),verify),
                List.of(fact("room.reserve","write",0,Map.of("status","ERROR","nested",verified))))) {
            assertEquals("",WorkReceipts.reconcile("t",requests,invalid));
        }
        assertEquals("",WorkReceipts.reconcile("t",List.of(),List.of(create,verify)));
        assertEquals("",WorkReceipts.reconcile("other",requests,List.of(create,verify)));
        assertTrue(MeetingReceipt.metadata(Map.of("serviceKey","fixture","sourceToolKey","calendar.verify"),
                false,Map.of("meetingId",9),McpCallResult.success(verified)).isEmpty());
    }

    private static SessionEvent failed(String id,String name) {
        var block = new ToolResultBlock(id,name,List.of(),Map.of(),ToolResultState.ERROR);
        var message = Msg.builder().role(MsgRole.TOOL).content(block).build();
        return new SessionEvent(1,id,1,1,"tool/result","run","t",true,
                JsonUtils.getJsonCodec().toJson(Map.of("message",message)));
    }

    @Test void preliminarySkillLookupFailureDoesNotEraseTheApprovedReservation() {
        var requests = List.of(approved("room.reserve"));
        var load = failed("lookup","load_skill_through_path");
        var create = fact("room.reserve","write",0,Map.of("status","CREATED","meetingId",9));
        var check = fact("calendar.verify","check",9,Map.of("status","VERIFIED","verified",true));
        assertEquals("CREATED",WorkReceipts.reconcile("t",requests,List.of(load,create)));
        assertEquals("VERIFIED",WorkReceipts.reconcile("t",requests,List.of(load,create,check)));
        for (var conflict : List.of(failed("write","load_skill_through_path"),failed("other","room_reserve"),
                failed("other","calendar_verify"),failed("other","unknown"))) {
            assertEquals("",WorkReceipts.reconcile("t",requests,List.of(conflict,create,check)));
        }
    }

    @Test void interruptedCheckNeverTriggersAnotherReadOrConfirmsCreation() {
        var requests = List.of(approved("room.reserve"));
        var create = fact("room.reserve","write",0,Map.of("status","CREATED","meetingId",9));
        var data = Map.of("call","write","meeting","9","identity",identity("calendar.verify"));
        var start = new SessionEvent(1,"begin",2,1,WorkReceipts.START,"run","t",false,
                JsonUtils.getJsonCodec().toJson(data));
        var answer = new HashMap<String,Object>(data);
        answer.put("verified",true);
        var end = new SessionEvent(1,"end",3,1,WorkReceipts.END,"run","t",false,
                JsonUtils.getJsonCodec().toJson(answer));
        assertNull(WorkReceipts.pending("t",List.of(create,start)));
        assertEquals("CREATED",WorkReceipts.reconcile("t",requests,List.of(create,start)));
        assertEquals("VERIFIED",WorkReceipts.reconcile("t",requests,List.of(create,start,end)));
        assertEquals("",WorkReceipts.reconcile("t",requests,List.of(create,end)));
        assertEquals("",WorkReceipts.reconcile("t",requests,List.of(create,start,end,end)));
    }

    @Test void cancellationIsBoundToApprovedMeetingAndCannotCoverOtherWrites() {
        var cancel = approved("meeting.cancel");
        var body = Map.<String,Object>of("meetingId",9,"status","CANCELLED");
        var result = fact("meeting.cancel","write",9,body);
        assertEquals("CANCELLED",WorkReceipts.reconcile("t",List.of(cancel),List.of(result)));
        assertEquals("",WorkReceipts.reconcile("t",List.of(cancel),List.of(fact("meeting.cancel","write",8,body))));
        assertEquals("",WorkReceipts.reconcile("t",List.of(cancel,approved("room.reserve")),List.of(result)));
    }
}
