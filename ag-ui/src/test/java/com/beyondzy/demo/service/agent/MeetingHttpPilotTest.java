package com.beyondzy.demo.service.agent;

import static org.junit.jupiter.api.Assertions.*;

import com.beyondzy.demo.service.auth.AuthService;
import com.beyondzy.demo.contract.UserContext;
import com.beyondzy.demo.mcp.McpDefinitions;
import com.beyondzy.demo.session.ChatSessions;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.*;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** 从空库启动 WebFlux 组件。目录、模型分别显式开启，业务调用始终只发往本机。 */
@EnabledIfEnvironmentVariable(named="SPECIALIST_HTTP_TEST_MYSQL_URL", matches=".+")
class MeetingHttpPilotTest {
    // 测试类路径还包含其他独立服务的配置，不能让它们覆盖正式的鉴权和聊天组件。
    @EnableAutoConfiguration
    @ComponentScan(basePackages="com.beyondzy.demo",excludeFilters=@ComponentScan.Filter(type=FilterType.REGEX,
            pattern=".*(Test.*|WorkFixture.*|OfficeDesktopServer.*|ChatApplication)"))
    static class Boot {}

    @TempDir Path workspace;
    private final SpecialistProtocolTest remote = new SpecialistProtocolTest();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private static final String ROLE="/api/admin/specialists/meeting-pilot";
    private static final String ROOT="/api/sessions/http-pilot";
    private final boolean live = "true".equals(System.getenv("SPECIALIST_HTTP_LIVE_MODEL"));
    private final boolean incomplete = "true".equals(System.getenv("SPECIALIST_HTTP_MISSING_SCOPE"));
    private final Map<String,String> submit = Map.of("request_id","pilot-submit","message",incomplete ?
            "请把一次预约任务委派给会议服务岗位，由岗位先列出需要我补充的资料。只知道主题为联调，会议室、时间、时长、参会人均未确定，禁止猜测和提交预约。"
            : live ?
            "请委派会议服务岗位办理一次预约并核验。会议主题为联调，已选会议室编号 6，"
            +"北京时间 2040-01-02 23:45:00 开始，时长 30 分钟，参会人仅为 00000000001 和 00000000002，"
            +"预约请求标识为 stable。请将以上材料原样交给岗位，只提交一次，等待我审批。"
            : "请按已选范围预约一次联调会议并核验");
    private String endpoint;

    @Test void authenticatedDelegation() throws Exception {
        assertFalse(incomplete && !live,"缺资料场景仅用于显式启用的真实模型试点");
        String url = System.getenv("SPECIALIST_HTTP_TEST_MYSQL_URL");
        assertTrue(url.matches("jdbc:mysql://127[.]0[.]0[.]1:[0-9]+/specialist_http_test_[a-zA-Z0-9_]+([?]useSSL=false&allowPublicKeyRetrieval=true)?"));
        var ds = new DriverManagerDataSource(url,System.getenv("SPECIALIST_TEST_MYSQL_USER"),
                System.getenv("SPECIALIST_TEST_MYSQL_PASSWORD"));
        var jdbc = new JdbcTemplate(ds);
        assertTrue(jdbc.queryForObject("SELECT DATABASE()",String.class).startsWith("specialist_http_test_"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()",Integer.class));
        for (var path : SpecialistMySqlTest.scripts().values()) SpecialistMySqlTest.migrate(ds,path);
        String password = UUID.randomUUID().toString();
        MeetingPilot.seed(jdbc,new BCryptPasswordEncoder().encode(password));
        remote.withMainAgent=true;
        // 外部客户端只做目录发现。仅把两个定义传给回环服务，不转交发现凭证、地址或客户端。
        if ("true".equals(System.getenv("SPECIALIST_HTTP_LIVE_SCHEMA"))) {
            var discovered=SpecialistPilotProbe.discover(SpecialistPilotProbe.configuration());
            remote.catalog=discovered.stream().filter(t -> Set.of("room.reserve","calendar.verify").contains(t.name())).toList();
            assertEquals(2,remote.catalog.size());
            assertEquals(1,remote.catalog.stream().filter(t -> "room.reserve".equals(t.name()) && t.write()).count());
            assertEquals(1,remote.catalog.stream().filter(t -> "calendar.verify".equals(t.name()) && !t.write()).count());
            System.out.println("HTTP-CATALOG discovered="+discovered.size()+" selected=2");
        }
        Map<String,Object> model=new HashMap<>();
        if (live) {
            assertEquals(2,remote.catalog.size(),"真实模型试点须同时开启目录发现");
            var config=SpecialistPilotProbe.configuration();
            for (String key : List.of("chat.base-url","chat.api-key","chat.endpoint-path","chat.model")) {
                String value=SpecialistPilotProbe.setting(config,key);
                assertFalse(value.isBlank(),"缺少 "+key);
                model.put(key,value);
            }
            assertTrue(model.get("chat.base-url").toString().startsWith("https://"));
        }
        String local = remote.startServer();
        var boot = new SpringApplication(Boot.class);
        // 密钥仅在测试进程内装配。模型配置不能覆盖回环 MCP 地址及合成登录身份。
        boot.addInitializers(c -> c.getEnvironment().getPropertySources().addFirst(new MapPropertySource("pilotModel",model)));
        boot.addInitializers(c -> c.getEnvironment().getPropertySources().addFirst(
                new MapPropertySource("isolated",Map.of("spring.datasource.url",url,
                        "spring.datasource.username",ds.getUsername(),"spring.datasource.password",ds.getPassword(),
                        "chat.auth.cookie-secret",UUID.randomUUID().toString()))));
        String[] settings={"--spring.config.location=optional:classpath:/pilot/isolated.properties",
                "--server.address=127.0.0.1","--server.port=0","--spring.main.banner-mode=off",
                "--chat.base-url="+local,"--chat.endpoint-path=/chat/completions","--chat.model=pilot","--chat.api-key=test",
                "--chat.specialists.enabled=true","--chat.specialists.journal=mysql","--chat.workspace="+workspace,
                "--chat.auth.login.max-failures=5","--chat.auth.login.window=15m","--chat.auth.login.lock-duration=10m",
                "--chat.files.enabled=false","--ragflow.enabled=false","--langfuse.enabled=false",
                "--springdoc.api-docs.enabled=false","--springdoc.swagger-ui.enabled=false",
                "--mcp.endpoint="+local+"/mcp","--mcp.app-key=test","--mcp.secret=test","--mcp.discovery-phone=discovery"};
        try (http) {
            String admin,employee,denied;
            JsonNode original,pending,confirmed;
            try (var app=start(boot,settings)) {
                var auth = app.getBean(AuthService.class);
                admin = auth.login("pilot-201",password,false).session().rawToken();
                employee = auth.login("pilot-202",password,false).session().rawToken();
                denied = auth.login("pilot-203",password,false).session().rawToken();
                assertEquals(1,jdbc.update("UPDATE ai_mcp_tool SET approval_policy='AUTO' WHERE tool_key='calendar.verify'"));
                checkPublication(admin,employee,denied);
                checkPreflight(ds,Set.of());
                original = request(employee,"POST",ROOT+"/turns",submit,200);
                assertFalse(original.path("turnId").asText().isBlank());
                if (incomplete) {
                    var main=awaitMain(app.getBean(ChatSessions.class),original.path("turnId").asText());
                    System.out.println("MODEL-MAIN "+main);
                    var missing=await(employee,"needs_input");
                    var usage=remote.json.treeToValue(missing.path("usage"),WorkUsage.class);
                    assertTrue(main.modelCalls()>0 && usage.modelCalls()>0 && remote.prompts.isEmpty());
                    assertTrue(missing.path("todos").isEmpty() && missing.path("receipt").asText().isBlank());
                    assertTrue(remote.calls.isEmpty());
                    System.out.println("MODEL-SPECIALIST "+usage);
                    System.out.println("MODEL-INCOMPLETE status=needs_input approvals=0 simulatedBusinessCalls=0");
                    return;
                }
                pending = await(employee,"waiting");
                if (live) {
                    var main=awaitMain(app.getBean(ChatSessions.class),original.path("turnId").asText());
                    assertTrue(main.modelCalls()>0 && remote.prompts.isEmpty());
                    System.out.println("MODEL-MAIN "+main);
                }
                var approval=pending.path("todos").path(0).path("presentation");
                assertFalse(approval.path("approvalBlocked").asBoolean(true));
                assertFalse(approval.toString().contains("00000000001"));
                assertFalse(approval.toString().contains("stable"));
                for (var definition : remote.catalog) if (definition.write())
                    assertEquals(McpDefinitions.hash(definition),approval.path("toolIdentity").path("definitionHash").asText());
                assertTrue(remote.calls.isEmpty());
            }
            // 只保留原工作区、数据库和登录态，丢弃旧容器中的服务、模型与运行实例。
            try (var app=start(boot,settings)) {
                assertEquals(pending,await(employee,"waiting"));
                assertScope(app.getBean(SpecialistRuntime.class),pending);
                confirmed=exercise(employee,denied,pending,original);
            }
            int before = remote.prompts.size();
            try (var app=start(boot,settings)) {
                assertEquals(confirmed,await(employee,"confirmed"));
                var disabled = (ObjectNode) remote.json.readTree(new ClassPathResource("pilot/会议服务试点.json").getContentAsByteArray());
                disabled.put("expectedRevision",2);
                assertEquals(3,request(admin,"PUT",ROLE,disabled,200).path("revision").asLong());
                checkPreflight(ds,Set.of("ROLE_DISABLED"));
                var hidden=request(employee,"GET",ROOT+"/work",null,200);
                assertEquals(1,hidden.path("unavailable").asInt());
                assertTrue(hidden.path("tasks").isArray() && hidden.path("tasks").isEmpty());
                request(employee,"POST","/api/auth/logout",null,204);
                request(employee,"GET",ROOT+"/work",null,401);
                assertEquals(before,remote.prompts.size());
                assertEquals(2,remote.calls.size());
            }
            if (live) {
                assertTrue(remote.prompts.isEmpty());
                System.out.println("MODEL-PILOT authenticated=true restarts=2 disabledRevision=3 simulatedReservations=1 simulatedVerifications=1 receipt=VERIFIED");
                System.out.println("MODEL-SPECIALIST "+remote.json.treeToValue(confirmed.path("usage"),WorkUsage.class));
            } else System.out.println("HTTP-PILOT authenticated=true restarts=2 disabledRevision=3 reservations=1 verifications=1 modelCalls=2 inputTokens=260 outputTokens=30");
        } finally {
            remote.stop();
        }
    }

    private WorkUsage awaitMain(ChatSessions chat,String turn) throws Exception {
        long until=System.nanoTime()+Duration.ofSeconds(60).toNanos();
        var log=UserContext.call("202",()->chat.log("http-pilot"));
        do {
            var facts=new ArrayList<io.agentscope.core.session.SessionEvent>();
            for (var event : log.scan(0,log.head().seq())) if (turn.equals(event.turnId())) facts.add(event);
            var usage=WorkUsage.read(facts);
            if (usage.activeMillis()!=null) return usage;
            Thread.sleep(200);
        } while(System.nanoTime()<until);
        throw new AssertionError("主会话未结束，停止审批");
    }

    /** 只允许测试程序批准完整匹配的合成样本，比较服务端保存的原请求，不依赖模型摘要。 */
    private void assertScope(SpecialistRuntime runtime,JsonNode pending) {
        assertEquals(1,pending.path("todos").size());
        var request=runtime.interactions(new SpecialistRuntime.Key(202,"http-pilot","meeting-pilot"))
                .get(pending.path("todos").get(0).path("requestId").asText());
        assertNotNull(request);
        assertTrue(WorkReceipts.reservation(request.hitl().presentation().toolIdentity()));
        var expected=Map.of("requestId","stable","meetingTheme","联调",
                "attendeePhones",List.of("00000000001","00000000002"),"startTime","2040-01-02 23:45:00",
                "roomId",6,"durationMinutes",30);
        assertTrue(remote.json.valueToTree(expected).equals(remote.json.valueToTree(request.call().getInput())),
                "原预约与受控样本不一致，未批准");
    }

    private void checkPreflight(DriverManagerDataSource ds,Set<String> expected) throws Exception {
        if (remote.catalog.isEmpty()) return;
        try (var connection=ds.getConnection()) {
            connection.setReadOnly(true);
            assertEquals(expected,SpecialistPilotProbe.inspect(connection,remote.catalog,true));
            assertEquals(!expected.isEmpty() ? "ROLE_DISABLED" : live ? "SINGLE_EMPLOYEE" : "SCOPE_MISMATCH",
                    SpecialistPilotProbe.scope(connection,202));
            assertNotEquals("SINGLE_EMPLOYEE",SpecialistPilotProbe.scope(connection,203));
            if (expected.isEmpty()) {
                var drift=remote.catalog.stream().map(tool -> tool.write()
                        ? new com.beyondzy.demo.mcp.McpToolDefinition(tool.name(),tool.description()+" changed",tool.inputSchema(),true)
                        : tool).toList();
                assertEquals(Set.of("room.reserve:DEFINITION_CHANGED"),SpecialistPilotProbe.inspect(connection,drift,true));
            }
        }
    }

    private org.springframework.context.ConfigurableApplicationContext start(SpringApplication boot,String[] settings) {
        var context=boot.run(settings);
        try {
            for (var definition : remote.catalog) {
                var mounted=context.getBean(ChatSessions.class).mountedTools().stream()
                        .filter(t -> t.sourceName().equals(definition.name())).findFirst().orElseThrow();
                assertEquals(McpDefinitions.hash(definition),mounted.approvalIdentity().get("definitionHash"));
            }
            endpoint="http://127.0.0.1:"+context.getEnvironment().getRequiredProperty("local.server.port");
            return context;
        } catch (RuntimeException | Error failure) {
            context.close();
            throw failure;
        }
    }

    private void checkPublication(String admin,String employee,String denied) throws Exception {
        var draft = (ObjectNode) remote.json.readTree(new ClassPathResource("pilot/会议服务试点.json").getContentAsByteArray());
        request(null,"GET","/api/specialists",null,401);
        request(employee,"PUT",ROLE,draft,403);
        assertEquals(1,request(admin,"PUT",ROLE,draft,200).path("revision").asLong());
        assertTrue(request(employee,"GET","/api/specialists",null,200).isEmpty());
        request(admin,"PUT",ROLE,draft,409);
        draft.put("expectedRevision",1);
        if (live) draft.set("definition",remote.json.valueToTree(SpecialistPilotProbe.singleEmployee(202)));
        else {
            var definition = (ObjectNode)draft.path("definition");
            definition.put("enabled",true);
            var audience = definition.withObject("/audience");
            audience.withArray("departments").add(310);
            audience.withArray("deniedUsers").add(203);
            definition.path("tools").forEach(tool -> ((ObjectNode)tool).set("direct",audience));
        }
        assertEquals(2,request(admin,"PUT",ROLE,draft,200).path("revision").asLong());
        assertTrue(request(denied,"GET","/api/specialists",null,200).isEmpty());
        assertEquals("meeting-pilot",request(employee,"GET","/api/specialists",null,200).path(0).path("agentId").asText());
    }

    private JsonNode exercise(String employee,String denied,JsonNode pending,JsonNode original) throws Exception {
        assertTrue(remote.calls.isEmpty());
        var decision = Map.of("agentId","meeting-pilot","workId",pending.path("workId").asText(),
                "turnId",pending.path("turnId").asText(),"action","approve",
                "requestId",pending.path("todos").path(0).path("requestId").asText());
        request(denied,"GET",ROOT+"/work",null,404);
        request(denied,"POST",ROOT+"/work/decision",decision,404);
        assertTrue(remote.calls.isEmpty());
        request(employee,"POST",ROOT+"/work/decision",decision,202);
        var confirmed = await(employee,"confirmed");
        assertEquals("VERIFIED",confirmed.path("receipt").asText());
        var usage=confirmed.path("usage");
        if (live) assertTrue(usage.path("modelCalls").asInt()>=2);
        else {
            assertEquals(2,usage.path("modelCalls").asInt());
            assertEquals(260,usage.path("inputTokens").asInt());
            assertEquals(30,usage.path("outputTokens").asInt());
        }
        request(employee,"POST",ROOT+"/work/decision",decision,202);
        assertEquals(original.path("turnId"),request(employee,"POST",ROOT+"/turns",submit,200).path("turnId"));
        assertEquals(confirmed,await(employee,"confirmed"));
        assertEquals(List.of("room.reserve","calendar.verify"),remote.calls.stream().map(c -> c.path("name").asText()).toList());
        assertTrue(remote.json.valueToTree(Map.of("meetingId",44,"phones",List.of("00000000001","00000000002"),
                "startTime","2040-01-02 23:45:00","endTime","2040-01-03 00:15:00"))
                .equals(remote.calls.getLast().path("arguments")));
        return confirmed;
    }

    private JsonNode await(String user,String status) throws Exception {
        long until=System.nanoTime()+Duration.ofSeconds(live ? 100 : 15).toNanos();
        String last="";
        do {
            var entry=request(user,"GET",ROOT+"/work",null,200).path("tasks").path(0).path("entries").path(0);
            String current=entry.path("status").asText();
            if (live && !last.equals(current)) System.out.println("MODEL-STEP status="+current
                    +" calls="+remote.calls.size()+" approvals="+entry.path("todos").size());
            last=current;
            // 审批请求写入时模型执行可能仍在收尾。只有可答复且计时结束才是可重启的稳定待办。
            if (status.equals(last) && (!"waiting".equals(status)
                    || (entry.path("todos").path(0).path("canRespond").asBoolean()
                    && entry.path("usage").path("activeMillis").isNumber()))) return entry;
            Thread.sleep(100);
        } while(System.nanoTime()<until);
        throw new AssertionError("岗位状态期望 "+status+"，实际 "+last);
    }

    private JsonNode request(String token,String method,String path,Object body,int expected) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create(endpoint+path)).timeout(Duration.ofSeconds(12))
                .header("Content-Type","application/json");
        if(token!=null) builder.header("Authorization","Bearer "+token);
        var response=http.send(builder.method(method,body==null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofByteArray(remote.json.writeValueAsBytes(body))).build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(expected,response.statusCode(),method+" "+path);
        return expected==200 ? remote.json.readTree(response.body()) : null;
    }
}
