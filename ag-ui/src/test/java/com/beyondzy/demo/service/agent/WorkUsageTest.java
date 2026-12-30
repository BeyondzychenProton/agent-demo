package com.beyondzy.demo.service.agent;

import static org.junit.jupiter.api.Assertions.*;
import io.agentscope.core.session.SessionEvent;
import java.util.List;
import org.junit.jupiter.api.Test;

class WorkUsageTest {
    private static SessionEvent fact(String run,long time,String type,String data) {
        return new SessionEvent(1,"e"+time,time,time,type,run,"t",true,data);
    }

    @Test void countsEachModelCallOnceWithoutChargingApprovalWait() {
        var events = List.of(
                fact("a",100,"run/start","{}"),
                fact("a",101,"model/dispatch","{\"modelCallId\":\"m1\"}"),
                fact("a",102,"model/chunk","{\"usage\":{\"inputTokens\":999}}"),
                fact("a",103,"model/end","{\"modelCallId\":\"m1\",\"usage\":{\"inputTokens\":7,\"outputTokens\":1}}"),
                fact("a",120,"run/end","{}"),
                fact("b",50000,"run/start","{}"),
                fact("b",50001,"model/dispatch","{\"modelCallId\":\"m2\"}"),
                fact("b",50002,"model/end","{\"modelCallId\":\"m2\",\"usage\":null}"),
                fact("b",50030,"run/end","{}"));
        assertEquals(new WorkUsage(1,1,7L,1L,20L),WorkUsage.read(events.subList(0,5)));
        assertEquals(new WorkUsage(2,1,null,null,null),WorkUsage.read(events.subList(0,7)));
        assertEquals(new WorkUsage(2,1,null,null,50L),WorkUsage.read(events));
        assertEquals(new WorkUsage(0,0,null,null,null),WorkUsage.read(List.of()));
    }
}
