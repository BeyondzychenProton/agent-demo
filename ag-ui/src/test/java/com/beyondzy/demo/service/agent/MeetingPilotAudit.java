package com.beyondzy.demo.service.agent;

import com.beyondzy.demo.mapper.agent.JournalObjects;
import com.beyondzy.demo.session.HitlService;
import com.beyondzy.demo.support.Payloads;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.message.*;
import io.agentscope.core.session.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/** 只读核对本机单人试点的指定请求。输入不经命令行，不输出身份、参数、会议编号或正文。 */
public final class MeetingPilotAudit {
    public static void main(String[] args) {
        try (var input=new BufferedReader(new InputStreamReader(System.in,StandardCharsets.UTF_8));
                var c=SpecialistPilotProbe.local(SpecialistPilotProbe.configuration())) {
            c.setReadOnly(true);
            c.setAutoCommit(false);
            var jdbc=new JdbcTemplate(new SingleConnectionDataSource(c,true));
            String phone=input.readLine(), name=input.readLine(), requestId=input.readLine();
            var expected=Map.of("attendeePhones",List.of(phone),"meetingTheme",input.readLine(),
                    "startTime",input.readLine(),"durationMinutes",Integer.parseInt(input.readLine()),
                    "roomId",Long.parseLong(input.readLine()),"requestId",requestId);
            long user=jdbc.queryForObject("""
                    SELECT u.id FROM app_user u JOIN app_directory_user d ON u.mantianxing_user_id=d.source_id
                    WHERE u.phone_active=? AND u.name=? AND u.local_disabled='0' AND u.is_deleted=0
                      AND u.must_change_password=0 AND d.is_deleted=0 AND d.status='0'
                    """,Long.class,phone,name);
            if (!"SINGLE_EMPLOYEE".equals(SpecialistPilotProbe.scope(c,user))) throw new IllegalStateException();
            var works=jdbc.queryForList("""
                    SELECT work_id FROM ai_specialist_session WHERE user_id=? AND agent_id='meeting-pilot'
                    AND journal_store='mysql' AND created_at>=NOW()-INTERVAL 1 DAY
                    """,String.class,user);
            int matches=0;
            for (String work:works) {
                var log=new JournalSessionLog(new JournalObjects(jdbc,work),
                        new SessionKey(Long.toString(user),"meeting-pilot",work).storagePath());
                var events=new ArrayList<SessionEvent>();
                var inbox=new ArrayList<SessionEvent>();
                var head=log.head();
                log.scan(0,head.seq()).forEach(events::add);
                log.inbox().scan(0,log.inbox().head().seq()).forEach(inbox::add);
                var requests=HitlService.projectForDisplay(events,inbox,head).values();
                for(var item:requests) {
                    if (item.call()==null || item.hitl().presentation()==null
                            || !WorkReceipts.reservation(item.hitl().presentation().toolIdentity())) continue;
                    var actual=item.call().getInput();
                    if (!requestId.equals(actual.get("requestId")) && !expected.get("meetingTheme").equals(actual.get("meetingTheme"))) continue;
                    var facts=events.stream().filter(e->item.turnId().equals(e.turnId())).toList();
                    var sameTurn=requests.stream().filter(i->item.turnId().equals(i.turnId())).toList();
                    boolean exact=expected.keySet().equals(actual.keySet()) && expected.entrySet().stream().allMatch(e->{
                        Object value=actual.get(e.getKey());
                        return e.getValue() instanceof Number ? value instanceof Number && value.toString().equals(e.getValue().toString())
                                : e.getValue().equals(value);
                    });
                    System.out.println("exactScope="+exact+" selfOnly="+List.of(phone).equals(actual.get("attendeePhones"))
                            +" requestMatches="+requestId.equals(actual.get("requestId"))+" decision="+item.hitl().interactionStatus()
                            +" blocked="+WorkReceipts.approval(item).approvalBlocked()+" interactions="+sameTurn.size());
                    if (!exact) throw new IllegalArgumentException();
                    matches++;
                    for(String type:List.of("tool/dispatch",WorkReceipts.START,WorkReceipts.END))
                        System.out.println(type+"="+facts.stream().filter(e->type.equals(e.type())).count());
                    System.out.println("receipt="+WorkReceipts.reconcile(item.turnId(),sameTurn,facts));
                    System.out.println(WorkUsage.read(facts));
                    for(var e:facts) if ("tool/result".equals(e.type()) && e.data().get("message")!=null)
                        for(var result:Payloads.message(e.data().get("message")).getContentBlocks(ToolResultBlock.class))
                            if(item.call().getId().equals(result.getId())) summarize(result,requestId);
                }
            }
            c.rollback();
            if(matches!=1) throw new IllegalStateException();
            System.out.println("matchedReservations=1");
        } catch(Exception unavailable) {
            System.out.println("audit=STOP "+unavailable.getClass().getSimpleName());
            System.exit(2);
        }
    }

    private static void summarize(ToolResultBlock result,String request) throws Exception {
        System.out.println("toolResult="+result.getState());
        for (var content:result.getOutput()) if (content instanceof TextBlock text) {
            var body=new ObjectMapper().readTree(text.getText()).path("result");
            var status=body.path("status").asText("");
            System.out.println("businessStatus="+(status.matches("[A-Z_]{2,28}")?status:"UNRECOGNIZED")
                    +" meetingIdPresent="+body.path("meetingId").asText("").matches("[1-9][0-9]*")
                    +" requestIdEcho="+request.equals(body.path("requestId").asText("")));
            var fields=new TreeSet<String>();
            body.fieldNames().forEachRemaining(k->{if(k.matches("[a-zA-Z_]{1,36}")) fields.add(k);});
            System.out.println("responseFields="+fields);
        }
    }
}
