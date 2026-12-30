package com.beyondzy.demo.readmodel;

import static org.mockito.Mockito.*;

import com.beyondzy.demo.config.skill.VersionedSkillRepository;
import com.beyondzy.demo.domain.agent.Specialist;
import com.beyondzy.demo.domain.user.UserBean;
import com.beyondzy.demo.mapper.agent.SpecialistMapper;
import com.beyondzy.demo.mapper.knowledge.KnowledgeAccessMapper;
import com.beyondzy.demo.mapper.permission.PermissionStateMapper;
import com.beyondzy.demo.mapper.skill.*;
import com.beyondzy.demo.mcp.*;
import com.beyondzy.demo.service.agent.*;
import com.beyondzy.demo.service.skill.SkillVisibilityService;
import com.beyondzy.demo.service.skill.support.SkillJson;
import com.beyondzy.demo.service.user.UserService;
import com.beyondzy.demo.session.ChatSessions;
import com.beyondzy.demo.support.ChatTestDatabase;
import io.agentscope.core.message.*;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.skill.repository.AgentSkillRepository;
import java.nio.file.Files;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import reactor.core.publisher.Flux;

/** 桌面联调使用 H2、临时日志和确定性模型，预订工具没有网络或外部写入。 */
@Configuration(proxyBeanMethods=false)
@ConditionalOnProperty(name="chat.specialists.enabled",havingValue="true")
@Import({com.beyondzy.demo.web.agent.WorkController.class,com.beyondzy.demo.handler.skill.SkillExceptionHandler.class})
class WorkFixture {
    @Bean SpecialistMapper specialistMapper(ChatTestDatabase db) {
        db.jdbc.execute("CREATE TABLE ai_specialist_session(work_id VARCHAR(36) PRIMARY KEY,user_id BIGINT,"
                +"root_id VARCHAR(128),agent_id VARCHAR(64),UNIQUE(user_id,root_id,agent_id))");
        db.jdbc.execute("CREATE TABLE ai_specialist_release(agent_id VARCHAR(64),revision BIGINT,definition VARCHAR,"
                +"published_by BIGINT,PRIMARY KEY(agent_id,revision))");
        var env = new org.apache.ibatis.mapping.Environment("work",new org.mybatis.spring.transaction.SpringManagedTransactionFactory(),
                db.jdbc.getDataSource());
        var config=new org.apache.ibatis.session.Configuration(env);
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(SpecialistMapper.class);
        var mapper=new org.mybatis.spring.SqlSessionTemplate(new org.apache.ibatis.session.SqlSessionFactoryBuilder()
                .build(config)).getMapper(SpecialistMapper.class);
        var staff=new Specialist.Audience(Set.of(1L),Set.of(),Set.of());
        var role=new Specialist("会议服务","预约会议","不得发送报告","交回编号","先选时段再审批",true,staff,
                List.of(new Specialist.Tool("mantianxing","book",staff,false),
                        new Specialist.Tool("mantianxing","room.reserve",staff,false),
                        new Specialist.Tool("mantianxing","calendar.verify",staff,false)),Set.of());
        mapper.publish(new SpecialistMapper.Release("meeting",1,SkillJson.write(role),1));
        var analyst=new Specialist("经营分析","复盘数据","不办理会议","交回结论","按已给材料分析",true,staff,
                List.of(),Set.of());
        mapper.publish(new SpecialistMapper.Release("analysis",1,SkillJson.write(analyst),1));
        return mapper;
    }

    @Bean SpecialistCatalog catalog(SpecialistMapper mapper) {
        var users=mock(UserService.class);
        var user=new UserBean();
        user.setId(1L);
        when(users.findById(1L)).thenReturn(user);
        var org=mock(KnowledgeAccessMapper.class);
        when(org.employees(1L)).thenReturn(List.of(new KnowledgeAccessMapper.Employee(1,0,0)));
        return new SpecialistCatalog(mapper,org,users);
    }

    @Bean WorkCoordinator coordinator(SpecialistMapper mapper,SpecialistCatalog catalog,ChatTestDatabase db,
                                       ObjectProvider<SpecialistRuntime> runtime) {
        return new WorkCoordinator(mapper,catalog,db.agentSessions,runtime::getObject);
    }

    @Bean(destroyMethod="close") SpecialistRuntime runtime(SpecialistMapper mapper,SpecialistCatalog catalog,
                                                            ChatTestDatabase db,ChatSessions chat) throws Exception {
        var visibility=mock(SkillVisibilityService.class);
        var skills=new VersionedSkillRepository(mock(AgentSkillRepository.class),mock(AgentSkillMapper.class),
                mock(SkillVersionMapper.class),mock(SkillVersionFileMapper.class),visibility);
        return new SpecialistRuntime(mapper,catalog,db.agentSessions,mock(PermissionStateMapper.class),visibility,skills,
                chat,Files.createTempDirectory("work-browser-").toString(),null,"local");
    }

    static McpServer booking() {
        return new McpServer() {
            public String id() {return "mantianxing";}
            public List<McpToolDefinition> listTools() {
                return List.of(new McpToolDefinition("book","提交模拟会议",Map.of("type","object"),true),
                        new McpToolDefinition("room.reserve","模拟会议预约",Map.of("type","object"),true),
                        new McpToolDefinition("calendar.verify","模拟预约核验",Map.of("type","object",
                                "required",List.of("meetingId","phones","startTime","endTime"),
                                "properties",Map.of("meetingId",Map.of("type","integer"),
                                        "phones",Map.of("type","array","items",Map.of("type","string")),
                                        "startTime",Map.of("type","string"),"endTime",Map.of("type","string"))),false));
            }
            public com.beyondzy.demo.enums.mcp.McpApprovalPolicy approvalPolicy(String name) {
                return com.beyondzy.demo.enums.mcp.McpApprovalPolicy.AUTO;
            }
            public McpCallResult callTool(String name,Map<String,Object> args,String id) {
                throw new AssertionError("不允许主会话代办");
            }
            public McpCallResult callScoped(String name,Map<String,Object> args,String user,
                    com.beyondzy.demo.config.skill.SkillTurn.Call call,McpGrant grant) {
                if (!grant.allows(id(),name,user)) throw new AssertionError("审批后必须复查授权");
                if (name.equals("room.reserve")) return McpCallResult.success(Map.of("status","CREATED","meetingId",7182));
                if (name.equals("calendar.verify")) {
                    if (!"2040-01-02 10:00:00".equals(args.get("endTime"))
                            || !List.of("00000000001").equals(args.get("phones"))) throw new AssertionError("核验范围错误");
                    return McpCallResult.success(Map.of("status","VERIFIED","verified",true,"meetingId",7182));
                }
                return McpCallResult.success("DEMO-7182");
            }
        };
    }

    static Flux<ChatResponse> respond(String text,List<Msg> messages) {
        var results=messages.stream().flatMap(m->m.getContentBlocks(ToolResultBlock.class).stream()).toList();
        var ids=results.stream().map(ToolResultBlock::getId).toList();
        if (text.contains("引用样例")) {
            if (text.startsWith("受托目标")) return reply("甲组达成率 90%，按确认收入统计。");
            if (ids.contains("analysis-job")) return reply("请查看分析结果。");
            return call("analysis-job","delegate_work",Map.of("title","华东销售复盘","agentId","analysis",
                    "goal","协作联调引用样例","constraints","仅分析","materials","达成 90%","operation",false,"delivery","分析结论"));
        }
        if (text.startsWith("受托目标") && text.contains("回执对账")) {
            if (!ids.contains("create")) return call("create","room_reserve",Map.of("meetingTheme","模拟回执对账",
                    "roomId",6,"attendeePhones",List.of("00000000001"),"requestId","fixture-1",
                    "startTime","2040-01-02 09:30:00","durationMinutes",30));
            return reply("等待服务端核验");
        }
        if (text.startsWith("受托目标")) {
            if (!ids.contains("slot")) return call("slot","request_user_choice",
                    Map.of("question","选择联调时段","options",List.of(Map.of("id","am","label","周二上午"))));
            if (!ids.contains("book-1")) return call("book-1","book",Map.of("时段","周二上午"));
            return reply(SkillJson.write(results).contains("DEMO-7182") ? "模拟回执 DEMO-7182" : "没有回执");
        }
        if (text.startsWith("请汇总协作任务（")) {
            if (!ids.contains("check-job")) return call("check-job","review_work",Map.of());
            if (results.stream().filter(r -> "check-job".equals(r.getId())).flatMap(r -> r.getOutput().stream())
                    .anyMatch(b -> b instanceof TextBlock t && t.getText().contains("\"receipt\":\"VERIFIED\"")))
                return reply("主助手已取回核验回执。");
            return reply(SkillJson.write(results).contains("DEMO-7182") ? "汇总已取回模拟编号，业务效果待核实。" : "待查");
        }
        if (!ids.contains("send-job")) return call("send-job","delegate_work",Map.of(
                "title","协作联调","agentId","meeting","goal",text.contains("回执对账") ? "协作联调回执对账" : "协作联调订会","constraints","不发报告",
                "materials","周二","operation",true,"delivery","返回编号"));
        return reply("请查看岗位进度。");
    }

    private static Flux<ChatResponse> call(String id,String name,Map<String,Object> args) {
        return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString()).content(List.of(
                ToolUseBlock.builder().id(id).name(name).input(args).content(SkillJson.write(args)).build()))
                .usage(new io.agentscope.core.model.ChatUsage(100,20,0)).finishReason("tool_calls").build());
    }
    private static Flux<ChatResponse> reply(String text) {
        return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString())
                .content(List.of(TextBlock.builder().text(text).build()))
                .usage(new io.agentscope.core.model.ChatUsage(160,10,0)).finishReason("stop").build());
    }
}
