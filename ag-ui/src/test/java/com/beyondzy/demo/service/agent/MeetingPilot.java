package com.beyondzy.demo.service.agent;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.baomidou.mybatisplus.core.*;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.beyondzy.demo.config.mybatis.MybatisPlusMetaObjectHandler;
import com.beyondzy.demo.config.skill.*;
import com.beyondzy.demo.domain.agent.Specialist;
import com.beyondzy.demo.exception.session.SessionNotFoundException;
import com.beyondzy.demo.exception.skill.SkillException;
import com.beyondzy.demo.mapper.agent.SpecialistMapper;
import com.beyondzy.demo.mapper.auth.AuthSessionMapper;
import com.beyondzy.demo.mapper.knowledge.KnowledgeAccessMapper;
import com.beyondzy.demo.mapper.mcp.*;
import com.beyondzy.demo.mapper.permission.PermissionStateMapper;
import com.beyondzy.demo.mapper.session.AgentSessionMapper;
import com.beyondzy.demo.mapper.skill.*;
import com.beyondzy.demo.mapper.user.UserMapper;
import com.beyondzy.demo.mcp.*;
import com.beyondzy.demo.mcp.mantianxing.MantianxingMcpClient;
import com.beyondzy.demo.service.mcp.*;
import com.beyondzy.demo.service.mcp.impl.McpApprovalPolicyServiceImpl;
import com.beyondzy.demo.service.session.impl.AgentSessionServiceImpl;
import com.beyondzy.demo.service.user.impl.UserServiceImpl;
import com.beyondzy.demo.web.agent.req.WorkDecision;
import io.agentscope.core.skill.repository.AgentSkillRepository;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import javax.sql.DataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.LocalCacheScope;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

/** 仅由空库迁移测试调用。业务服务和模型只监听回环地址，数据库只使用合成账号。 */
final class MeetingPilot {
    private static final String ROLE = "meeting-pilot";

    static void seed(JdbcTemplate jdbc, String passwordHash) {
        jdbc.update("""
                INSERT INTO app_directory_department(source_id,source_version,parent_id,name,status)
                VALUES (310,1,NULL,'试点部门','0'),(311,1,310,'试点小组','0')
                """);
        for (int i=201; i<=203; i++) {
            jdbc.update("""
                    INSERT INTO app_user(id,name,phone,password_hash,gmt_create,gmt_modified,
                        mantianxing_user_id,is_admin,must_change_password,local_disabled,is_deleted)
                    VALUES (?,'隔离测试',?,?,NOW(),NOW(),?,?,0,'0',0)
                    """,i,"pilot-"+i,passwordHash,100+i,i==201 ? 1 : 0);
            jdbc.update("INSERT INTO app_directory_user(source_id,source_version,department_id,status,is_deleted) VALUES (?,1,311,'0',0)",100+i);
        }
    }

    static void run(DataSource ds, Path workspace) throws Exception {
        var jdbc = new JdbcTemplate(ds);
        assertTrue(jdbc.queryForObject("SELECT DATABASE()",String.class).matches("specialist_test_[a-zA-Z0-9_]+"));
        seed(jdbc,"unused");
        var config = new MybatisConfiguration(new Environment("pilot",new SpringManagedTransactionFactory(),ds));
        var global = new GlobalConfig();
        global.setBanner(false);
        global.setDbConfig(new GlobalConfig.DbConfig());
        global.setMetaObjectHandler(new MybatisPlusMetaObjectHandler());
        GlobalConfigUtils.setGlobalConfig(config,global);
        config.setMapUnderscoreToCamelCase(true);
        config.setLocalCacheScope(LocalCacheScope.STATEMENT);
        for (var type : List.of(SpecialistMapper.class, KnowledgeAccessMapper.class, UserMapper.class,
                AuthSessionMapper.class,AgentSessionMapper.class,AgentSkillMapper.class,
                McpServiceMapper.class,McpToolMapper.class,McpOperationMapper.class)) config.addMapper(type);
        var factory = new MybatisSqlSessionFactoryBuilder().build(config);
        var sql = new SqlSessionTemplate(factory);
        var tx = new DataSourceTransactionManager(ds);
        var users = new UserServiceImpl(sql.getMapper(UserMapper.class),sql.getMapper(AuthSessionMapper.class));
        var directory = new AgentSessionServiceImpl(sql.getMapper(AgentSessionMapper.class));
        var mapper = sql.getMapper(SpecialistMapper.class);
        var catalog = new SpecialistCatalog(mapper,sql.getMapper(KnowledgeAccessMapper.class),users);
        var staff = new Specialist.Audience(Set.of(),Set.of(310L),Set.of(203L));
        var resource = new org.springframework.core.io.ClassPathResource("pilot/会议服务试点.json");
        var template = com.beyondzy.demo.service.skill.support.SkillJson.read(
                resource.getContentAsString(java.nio.charset.StandardCharsets.UTF_8),
                com.beyondzy.demo.web.agent.req.PublishSpecialistRequest.class);
        var draft = template.definition();
        assertFalse(draft.enabled());
        assertEquals(0L,template.expectedRevision());
        var publish = new TransactionTemplate(tx);
        assertThrows(SkillException.class,() -> catalog.publish(202,ROLE,0,draft));
        publish.executeWithoutResult(status -> catalog.publish(201,ROLE,template.expectedRevision(),draft));
        assertTrue(catalog.available(202).isEmpty());
        var role = new Specialist(draft.title(),draft.responsibility(),draft.limits(),draft.delivery(),
                draft.instructions(),true,staff,draft.tools().stream()
                .map(tool -> new Specialist.Tool(tool.provider(),tool.name(),staff,tool.requireApproval())).toList(),
                draft.knowledgeBases());
        publish.executeWithoutResult(status -> catalog.publish(201,ROLE,1,role));
        assertEquals(ROLE,catalog.available(202).getFirst().agentId());
        assertTrue(catalog.available(203).isEmpty());
        directory.register(202,SkillJdbc.SESSION_AGENT,"pilot-root");
        var protocol = new SpecialistProtocolTest();
        try {
            var url = protocol.startServer();
            var registry = new McpRegistry();
            var services = sql.getMapper(McpServiceMapper.class);
            var raw = new McpManagementService(services,sql.getMapper(McpToolMapper.class),
                    sql.getMapper(McpOperationMapper.class),registry,factory);
            var interceptor = new TransactionInterceptor();
            interceptor.setTransactionManager(tx);
            interceptor.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
            interceptor.afterPropertiesSet();
            var proxy = new ProxyFactory(raw);
            proxy.addAdvice(interceptor);
            var management = (McpManagementService)proxy.getProxy();
            raw.bindSelf(management);
            // 岗位必须通过自身授权，主会话权限固定拒绝。
            com.beyondzy.demo.service.permission.PermissionToolAccessService main = (p,t,u) -> false;
            var guard = new McpInvocationGuard(services,registry,tx,main);
            var remote = new MantianxingMcpClient(url+"/mcp","test","test",Duration.ofSeconds(5),"discovery",
                    id -> "202".equals(id) ? "employee" : null,guard);
            registry.register(remote,new McpRegistry.Descriptor("隔离测试",url+"/mcp","HTTP","应用签名","隔离"));
            var managed = new ManagedMcpServer(remote,management,registry,main,new McpApprovalPolicyServiceImpl(services,tx));
            var mounted = McpToolMount.install(new Toolkit(),managed);
            assertEquals(2,mounted.size());
            assertEquals(1,jdbc.update("UPDATE ai_mcp_tool SET approval_policy='AUTO' WHERE tool_key='calendar.verify'"));
            var f = new SpecialistRuntimeTest();
            when(f.chat.model()).thenReturn(OpenAIChatModel.builder().baseUrl(url).endpointPath("/chat/completions")
                    .modelName("pilot").apiKey("test").stream(true).build());
            when(f.chat.mountedTools()).thenReturn(mounted);
            var skills = new VersionedSkillRepository(mock(AgentSkillRepository.class),sql.getMapper(AgentSkillMapper.class),
                    f.versions,mock(SkillVersionFileMapper.class),f.visibility);
            try (var runtime = new SpecialistRuntime(mapper,catalog,directory,mock(PermissionStateMapper.class),
                    f.visibility,skills,f.chat,workspace.toString(),ds,"mysql")) {
                var work = new WorkCoordinator(mapper,catalog,directory,()->runtime);
                assertThrows(SessionNotFoundException.class,()->work.view(203,"pilot-root"));
                execute(work,protocol,jdbc,"pilot-root",true);
                directory.register(202,SkillJdbc.SESSION_AGENT,"pilot-revoked");
                protocol.prompts.clear();
                protocol.calls.clear();
                execute(work,protocol,jdbc,"pilot-revoked",false);
            }
        } finally {
            protocol.stop();
        }
    }

    private static void execute(WorkCoordinator work, SpecialistProtocolTest protocol, JdbcTemplate jdbc,
                                String root, boolean success) throws Exception {
        work.delegate(202,root,"turn","delegate",Map.of("agentId",ROLE,"title","会议","goal","预约",
                "materials","隔离样本","constraints","只办理一次","delivery","核验状态","operation",true))
                .block(Duration.ofSeconds(20));
        var waiting = await(work,root,"waiting");
        assertEquals(0,protocol.calls.size());
        var decision = new WorkDecision(ROLE,waiting.workId(),waiting.turnId(),
                waiting.todos().getFirst().requestId(),"approve",null,null,null);
        jdbc.update("UPDATE app_directory_user SET status='1' WHERE source_id=302");
        assertTrue(work.view(202,root).tasks().isEmpty());
        assertThrows(SkillException.class,() -> work.decide(202,root,decision));
        jdbc.update("UPDATE app_directory_user SET status='0' WHERE source_id=302");
        assertEquals(0,protocol.calls.size());
        if (!success) protocol.handshake = () ->
                jdbc.update("UPDATE ai_mcp_tool SET enabled=0 WHERE tool_key='room.reserve'");
        work.decide(202,root,decision);
        var done = await(work,root,success?"confirmed":"verify");
        work.decide(202,root,decision);
        assertEquals(success?2:0,protocol.calls.size());
        assertEquals(2,done.usage().modelCalls());
        if (success) {
            assertEquals("VERIFIED",done.receipt());
            assertEquals(260L,done.usage().inputTokens());
            assertEquals(30L,done.usage().outputTokens());
            var material = work.material(202,"other-root",done.reference());
            assertTrue(material.contains("当时已核验"));
            assertFalse(material.contains("00000000001"));
            assertThrows(IllegalArgumentException.class,() -> work.material(203,"other-root",done.reference()));
        } else {
            assertNull(done.reference());
            assertEquals(0,jdbc.queryForObject("SELECT enabled FROM ai_mcp_tool WHERE tool_key='room.reserve'",Integer.class));
        }
        System.out.printf("PILOT status=%s businessCalls=%d modelCalls=%d activeMillis=%s%n",
                done.status(),protocol.calls.size(),done.usage().modelCalls(),done.usage().activeMillis());
    }

    private static WorkBoard.Entry await(WorkCoordinator work,String root,String state) throws Exception {
        long until = System.nanoTime()+Duration.ofSeconds(20).toNanos();
        String last = "";
        do {
            var entry = work.view(202,root).tasks().getFirst().entries().getFirst();
            last = entry.status();
            if (state.equals(last)) return entry;
            Thread.sleep(100);
        } while (System.nanoTime()<until);
        throw new AssertionError("期望 "+state+"，实际 "+last);
    }
}
