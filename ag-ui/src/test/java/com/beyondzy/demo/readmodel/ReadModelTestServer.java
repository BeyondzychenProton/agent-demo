package com.beyondzy.demo.readmodel;

import com.beyondzy.demo.session.ChatSessions;
import com.beyondzy.demo.web.chat.ChatController;
import com.beyondzy.demo.web.readmodel.ReadModelController;
import com.beyondzy.demo.web.agui.AguiController;
import com.beyondzy.demo.agui.impl.AguiServiceImpl;
import com.beyondzy.demo.support.ChatTestDatabase;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import io.agentscope.core.session.SessionEvent;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.*;
import reactor.core.publisher.Flux;

/** 独立联调服务使用临时工作区和脚本模型，绝不连接用户的真实模型或运行目录。 */
public final class ReadModelTestServer {
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @Import({ChatController.class, com.beyondzy.demo.web.chat.OpenUiCapabilitiesController.class, ReadModelController.class, AguiController.class, AguiServiceImpl.class, TestAuth.class,
            com.beyondzy.demo.web.chat.ChatAnswerController.class, com.beyondzy.demo.handler.chat.ChatAnswerExceptionHandler.class,
            com.beyondzy.demo.web.chat.ChatShareController.class, com.beyondzy.demo.web.chat.SharedPageController.class})
    static class Config {
        @Bean(destroyMethod = "close") ChatTestDatabase testDatabase() { return new ChatTestDatabase(); }
        @Bean javax.sql.DataSource dataSource(ChatTestDatabase database) { return database.jdbc.getDataSource(); }
        @Bean com.beyondzy.demo.service.chat.ChatShareService shareService(ChatTestDatabase database, ChatSessions sessions) {
            return new com.beyondzy.demo.service.chat.impl.ChatShareServiceImpl(sessions, database.shares, database.agentSessions);
        }
        @Bean(destroyMethod = "close") com.beyondzy.demo.service.chat.impl.AnswerActionServiceImpl answerActions(ChatTestDatabase database, ChatSessions sessions) {
            return new com.beyondzy.demo.service.chat.impl.AnswerActionServiceImpl(sessions, database.answerVersions, database.answerFeedback);
        }
        @Bean org.springframework.security.web.server.SecurityWebFilterChain testSecurity(
                org.springframework.security.config.web.server.ServerHttpSecurity http) {
            return http.csrf(spec -> spec.disable()).authorizeExchange(spec -> spec.anyExchange().permitAll()).build();
        }
        @Bean org.springframework.web.server.WebFilter testIdentity() {
            return (exchange, chain) -> chain.filter(exchange).contextWrite(ChatTestDatabase.security());
        }
        @Bean(destroyMethod = "close") ChatSessions sessions(ChatTestDatabase database) throws Exception {
            Path workspace = System.getProperty("demo.test.workspace") == null ? Files.createTempDirectory("展示联调-")
                    : Path.of(System.getProperty("demo.test.workspace"));
            var policy = "on-demand".equals(System.getenv("READ_MODEL_TEST_OPENUI_MODE"))
                    ? new com.beyondzy.demo.config.chat.OpenUiPolicy(true, com.beyondzy.demo.enums.chat.OpenUiGenerationMode.ON_DEMAND,
                            true, true, true, true, Set.of("1"), "isolated-on-demand") : ChatTestDatabase.openUiPolicy();
            // 仅显式启动的回环验收服务可连接配置模型，工具固定为临时工作区测试笔记。
            boolean live="true".equals(System.getenv("READ_MODEL_TEST_OPERATIONS_LIVE"));
            if (live && System.getProperty("demo.test.workspace")!=null) throw new IllegalStateException("真实模型验收必须使用临时目录");
            var sessions = database.sessionsWithDirectory(workspace, live ? operationModel() : new ScriptModel(),
                    live ? List.of(new InvitationFixture()) : List.of(meetingTool()), policy);
            if ("true".equals(System.getenv("READ_MODEL_TEST_INPUTS"))) sessions.enableInputs(database.jdbc.getDataSource());
            if ("true".equals(System.getenv("READ_MODEL_TEST_OPERATIONS")))
                sessions.enableOperations(java.time.Clock.systemUTC(),Set.of("isolated-pc","isolated-h5"),Set.of("test-notes/write_note","test-invitations/invite_candidates"));
            if (sessions.operations()!=null) sessions.operations().enableAttachments();
            if (live) return sessions;
            seed(sessions, 120, 20);
            sessions.projection().sync("long-history");
            return sessions;
        }
    }

    /** 仅独立测试服务使用固定身份，不扫描生产登录或安全配置。 */
    @org.springframework.web.bind.annotation.RestController
    static class TestAuth {
        @org.springframework.web.bind.annotation.GetMapping("/api/auth/me")
        Map<String, Object> me() { return Map.of("userId", 1, "name", "测试用户", "admin", true, "mustChangePassword", false); }
    }

    public static final String CARD_SAMPLE="""
            ~~~openui-lang
            root=Stack([left,right])
            left=Form("same",Buttons([Button("提交分析",Action([@ToAssistant("分析周期")])),Button("保存条件",Action([@ToAssistant("保留条件")]))]),[FormControl("统计周期",Input("period","左侧","text",{required:true})),FormControl("内部备注",TextArea("note","只在原卡显示"))])
            right=Form("same",Buttons([Button("右提交",Action([@ToAssistant("右侧")] ))]),[FormControl("统计周期",Input("period","右侧","text")),FormControl("时长",Select("duration",[SelectItem("60","一小时")],"请选择"))])
            ~~~

            ~~~openui-lang
            root = Stack([quantity, total, increment, submit])
            $qty = 5
            quantity = TextContent("采购数量：" + $qty)
            total = TextContent("预算合计：" + ($qty * 10))
            increment = Button("增加数量", Action([@Set($qty, $qty + 1)]))
            submit = Button("继续采购", Action([@ToAssistant("请按已选数量继续采购计划", {quantity: $qty, total: $qty * 10})]))
            ~~~

            ~~~openui-lang
            root=MeetingForm({subject:"项目讨论",participants:"测试参会人",startTime:"2040-01-02T09:30",endTime:"2040-01-02T11:30"})
            ~~~
            """;

    static class ScriptModel implements Model {
        public String getModelName() { return "本地展示联调模型"; }
        public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            String title = ChatTestDatabase.titleInput(messages, tools);
            if (title != null) return Flux.just(ChatResponse.builder().id("title")
                    .content(List.of(TextBlock.builder().text(title).build())).finishReason("stop").build());
            if (tools.isEmpty()) return Flux.just(ChatResponse.builder().id("rewrite")
                    .content(List.of(TextBlock.builder().text("这是重新组织后的回答，操作结果保持不变。").build())).finishReason("stop").build());
            String text = messages.stream().filter(message -> message.getRole() == MsgRole.USER)
                    .reduce((a, b) -> b).map(Msg::getTextContent).orElse("");
            if (text.equals("表单验证")) return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString())
                    .content(List.of(TextBlock.builder().text(CARD_SAMPLE).build())).finishReason("stop").build());
            if (text.equals("选择会议室验证") || text.startsWith("原业务问题：") && text.contains("选择会议室验证")) {
                boolean retry=text.startsWith("原业务问题：");
                if (retry && !text.contains("蒲公英")) return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString())
                        .content(List.of(TextBlock.builder().text("已核对原问题，本次没有执行预约。").build())).finishReason("stop").build());
                Map<String,Object> args=Map.of("question",retry?"原房间已占用，请重新选择":"选择会议室验证，明天14:00，3人",
                        "options",List.of(Map.of("id",retry?"2":"1","label",retry?"海棠":"蒲公英"),Map.of("id","other","label","其他")));
                return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString()).content(List.of(
                        ToolUseBlock.builder().id("pick-"+UUID.randomUUID()).name("show_business_choice").input(args)
                                .content(io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(args)).build())).finishReason("tool_calls").build());
            }
            if (text.equals("日报验证")) return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString())
                    .content(List.of(TextBlock.builder().text("日报已整理").build())).finishReason("stop").build());
            if (text.startsWith("普通性能样本")) return Flux.range(0, 5).delayElements(Duration.ofMillis(100))
                    .map(index -> ChatResponse.builder().id("latency-" + text).content(List.of(TextBlock.builder()
                            .text(index == 0 ? "首段::" + text : index == 4 ? "完成" : "片段").build()))
                            .finishReason(index == 4 ? "stop" : null).build());
            boolean loader = tools.stream().anyMatch(t -> "load_ui_catalog".equals(t.getName()));
            if (text.contains("OpenUI会议条件验证") && loader) return Flux.just(ChatResponse.builder().id("catalog-request")
                    .content(List.of(ToolUseBlock.builder().id("isolated-catalog-" + UUID.randomUUID()).name("load_ui_catalog")
                            .input(Map.of()).content("{}").build())).finishReason("tool_calls").build());
            if (text.contains("OpenUI会议条件验证")) return Flux.just(ChatResponse.builder().id("meeting-form")
                    .content(List.of(TextBlock.builder().text("受控测试：请填写条件，不执行真实会议。\n\n```openui-lang\n" + meetingProgram() + "\n```").build()))
                    .finishReason("stop").build());
            if (text.startsWith("请按以下已填写条件继续安排会议")) {
                boolean queried = messages.stream().flatMap(m -> m.getContentBlocks(ToolResultBlock.class).stream()).anyMatch(b -> "openui-rooms".equals(b.getId()));
                if (queried) return Flux.just(ChatResponse.builder().id("meeting-results")
                        .content(List.of(TextBlock.builder().text("受控测试查询完成，房间未锁定。\n\n```openui-lang\nroot = ToolResult(\"openui-rooms\", \"/result/rooms\", [{label: \"会议室\", path: \"/chamberName\"}, {label: \"容量\", path: \"/maxPeople\"}], \"table\")\n```").build())).finishReason("stop").build());
                Map<String, Object> args = Map.of("startTime", "2040-01-02 09:30:00", "endTime", "2040-01-02 10:00:00", "attendeeCount", 1);
                return Flux.just(ChatResponse.builder().id("meeting-query").content(List.of(ToolUseBlock.builder().id("openui-rooms").name("room_search")
                        .input(args).content(io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(args)).build())).finishReason("tool_calls").build());
            }
            if (text.contains("长文排版验证")) {
                return Flux.just(
                        ChatResponse.builder().id("long-markdown").content(List.of(TextBlock.builder()
                                .text("## 完整回答\n\n| 项目 | 说明 |\n|---|---|\n| 一 | **保留格式** |\n\n" + "正文段落。".repeat(350)).build())).build(),
                        ChatResponse.builder().id("long-markdown").content(List.of(TextBlock.builder()
                                .text("\n\n长文结束标识").build())).finishReason("stop").build())
                        .delayElements(Duration.ofMillis(1400));
            }
            if (text.contains("思考流验证")) {
                return Flux.just(
                        ChatResponse.builder().id("thought-answer").content(List.of(ThinkingBlock.builder()
                                .thinking("先核对日期和时区。").build())).build(),
                        ChatResponse.builder().id("thought-answer").content(List.of(ThinkingBlock.builder()
                                .thinking("再查看当天的会议安排。").build())).build(),
                        ChatResponse.builder().id("thought-answer").content(List.of(TextBlock.builder()
                                .text("明天上午有一场会议。").build())).finishReason("stop").build())
                        .delayElements(Duration.ofMillis(1200));
            }
            if (text.contains("过程说明验证")) {
                boolean checked = messages.stream().flatMap(message -> message.getContentBlocks(ToolResultBlock.class).stream())
                        .anyMatch(result -> "check-time".equals(result.getId()));
                return Flux.just(ChatResponse.builder().id(checked ? "narration-final" : "narration-preamble")
                        .content(checked ? List.of(TextBlock.builder().text("查到参会人了，请补充会议时长。").build())
                                : List.of(TextBlock.builder().text("我先看下预约流程和当前时间。").build(),
                                        ToolUseBlock.builder().id("check-time").name("get_current_time").input(Map.of("timezone", "Asia/Shanghai"))
                                                .content("{\"timezone\":\"Asia/Shanghai\"}").build()))
                        .finishReason(checked ? "stop" : "tool_calls").build());
            }
            if (text.matches("独立笔记[123]")) {
                var args=Map.<String,Object>of("path","sample-"+text.charAt(text.length()-1)+".txt","content",text);
                return Flux.just(ChatResponse.builder().id(UUID.randomUUID().toString()).content(List.of(ToolUseBlock.builder()
                        .id(UUID.randomUUID().toString()).name("write_note").input(args)
                        .content(ReadModelStore.json(args)).build())).finishReason("tool_calls").build());
            }
            if (text.contains("三项审批") && messages.stream().noneMatch(message -> message.hasContentBlocks(ToolUseBlock.class))) {
                var calls = new java.util.ArrayList<io.agentscope.core.message.ContentBlock>();
                for (String id : List.of("a","b","c")) {
                    var args = Map.<String,Object>of("path","notes/"+id+".md","content","原始预约 "+id+" 14:00");
                    calls.add(ToolUseBlock.builder().id("test-"+id).name("write_note").input(args)
                            .content(io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(args)).build());
                }
                return Flux.just(ChatResponse.builder().id("three").content(calls).finishReason("tool_calls").build());
            }
            if (text.contains("审批") && messages.stream().noneMatch(message -> message.hasContentBlocks(ToolUseBlock.class)))
                return Flux.just(ChatResponse.builder().id("approval-response").content(List.of(ToolUseBlock.builder()
                        .id("test-write").name("write_note").input(Map.of("path", "notes/联调.md", "content", "联调记录"))
                        .content("{\"path\":\"notes/联调.md\",\"content\":\"联调记录\"}").build())).finishReason("tool_calls").build());
            if (text.contains("选择方案") && messages.stream().noneMatch(message -> message.getContentBlocks(ToolResultBlock.class).stream()
                    .anyMatch(result -> "choose-room".equals(result.getId())))) {
                var choice = Map.<String, Object>of("question", "选择会议室", "options", List.of(
                        Map.of("id", "room-a", "label", "A会议室"), Map.of("id", "room-b", "label", "B会议室"),
                        Map.of("id", "room-c", "label", "选其他会议室")));
                return Flux.just(ChatResponse.builder().id("choice-response").content(List.of(ToolUseBlock.builder()
                        .id("choose-room").name("request_user_choice").input(choice)
                        .content(io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(choice))
                        .build())).finishReason("tool_calls").build());
            }
            // 压缩后上下文条数会回退。一次回答的分片共享 ID，不同回答不能覆盖历史条目。
            String replyId = "reply-" + UUID.randomUUID();
            return Flux.range(0, 5).delayElements(Duration.ofMillis(text.contains("慢速验证") ? 600 : 100)).map(index -> ChatResponse.builder()
                    .id(replyId).content(List.of(TextBlock.builder().text(index == 4 ? "完成。" : "流式测试片段，").build()))
                    .finishReason(index == 4 ? "stop" : null).build());
        }
    }

    private static String meetingProgram() {
        try (var stream = ReadModelTestServer.class.getResourceAsStream("/openui/meeting.openui")) {
            if (stream == null) throw new IllegalStateException("缺少会议通用组件样例");
            return new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException error) { throw new IllegalStateException(error); }
    }

    /** 受控返回沿用真实字段结构，独立服务不接触 OA。 */
    private static com.beyondzy.demo.mcp.McpServer meetingTool() {
        return new com.beyondzy.demo.mcp.McpServer() {
            public String id() { return "meeting-fixture"; }
            public List<com.beyondzy.demo.mcp.McpToolDefinition> listTools() {
                return List.of(new com.beyondzy.demo.mcp.McpToolDefinition("room.search", "查询测试会议室",
                        Map.of("type", "object", "properties", Map.of("startTime", Map.of("type", "string"), "endTime", Map.of("type", "string"), "attendeeCount", Map.of("type", "integer"))), false));
            }
            public com.beyondzy.demo.enums.mcp.McpApprovalPolicy approvalPolicy(String name) { return com.beyondzy.demo.enums.mcp.McpApprovalPolicy.AUTO; }
            public com.beyondzy.demo.mcp.McpCallResult callTool(String name, Map<String, Object> args, String userId) {
                return com.beyondzy.demo.mcp.McpCallResult.success(Map.of("status", "SUCCESS", "padding", "受控长结果".repeat(2000), "rooms", List.of(Map.of(
                        "chamberId", 1, "chamberName", "脚本模型测试会议室", "chamberNumber", "1601", "place", "测试区域", "maxPeople", 8, "facility", "测试设施"))));
            }
        };
    }

    public static Model operationModel() throws java.io.IOException {
        var props=new java.util.Properties();
        try (var in=ReadModelTestServer.class.getResourceAsStream("/application.properties")) { props.load(in); }
        return io.agentscope.extensions.model.openai.OpenAIChatModel.builder()
                .apiKey(props.getProperty("chat.api-key")).baseUrl(props.getProperty("chat.base-url"))
                .endpointPath(props.getProperty("chat.endpoint-path","/chat/completions"))
                .modelName(props.getProperty("chat.model")).stream(true).build();
    }

    public static ConfigurableApplicationContext start(int port) {
        return new SpringApplication(Config.class).run("--server.port=" + port, "--server.address=127.0.0.1",
                "--spring.main.web-application-type=reactive", "--spring.main.banner-mode=off");
    }

    public static void seed(ChatSessions sessions, int count, int chunks) {
        var log = sessions.log("long-history");
        if (log.head().seq() > 0) return;
        var writer = log.acquire("fixture", Duration.ofMinutes(5));
        try {
            List<SessionEvent> events = new ArrayList<>(); long seq = 0;
            for (int i = 1; i <= count; i++) {
                String id = "history-" + i;
                String text = i == count ? "超长正文🙂\n```java\n代码\n```\n".repeat(60000) : "历史消息 " + i;
                for (int j = 0; j < chunks; j++) events.add(new SessionEvent(1, UUID.randomUUID().toString(), ++seq,
                        System.currentTimeMillis(), "model/chunk", "fixture", "turn-" + i, true,
                        ReadModelStore.json(Map.of("modelCallId", id, "chunk", Map.of("id", id, "content", List.of(Map.of("type", "text", "text", "片段")))))));
                var message = Msg.builder().id(id).role(MsgRole.ASSISTANT).content(TextBlock.builder().text(text).build()).build();
                events.add(new SessionEvent(1, UUID.randomUUID().toString(), ++seq, System.currentTimeMillis(),
                        "message/assistant", "fixture", "turn-" + i, true, ReadModelStore.json(Map.of("message", message))));
                // 历史最终回答必须有明确的输出事实，run/end不能把过程消息升级为最终回答。
                events.add(new SessionEvent(1, UUID.randomUUID().toString(), ++seq, System.currentTimeMillis(),
                        "turn/output", "fixture", "turn-" + i, true,
                        ReadModelStore.json(Map.of("message", message, "status", "completed"))));
                events.add(new SessionEvent(1, UUID.randomUUID().toString(), ++seq, System.currentTimeMillis(),
                        "run/end", "fixture", "turn-" + i, true, "{\"status\":\"completed\"}"));
                // 以多个提交模拟真实日志链，避免只有一个大批次的样本掩盖链遍历成本。
                if (events.size() >= 256) {
                    log.commit(writer, UUID.randomUUID().toString(), log.head().seq(), List.copyOf(events)); events.clear();
                }
            }
            if (!events.isEmpty()) log.commit(writer, UUID.randomUUID().toString(), log.head().seq(), events);
        } finally { log.release(writer); }
    }

    public static void main(String[] args) {
        int port = Integer.parseInt(System.getenv().getOrDefault("READ_MODEL_TEST_PORT", "18087"));
        var context = start(port);
        System.out.println("展示联调服务已就绪：" + port);
    }
}
