package com.beyondzy.demo.service.agent;

import com.beyondzy.demo.exception.mcp.McpCallException;
import com.beyondzy.demo.domain.agent.Specialist;
import com.beyondzy.demo.service.skill.support.SkillJson;
import com.beyondzy.demo.web.agent.req.PublishSpecialistRequest;
import com.beyondzy.demo.mcp.McpToolDefinition;
import com.beyondzy.demo.mcp.McpDefinitions;
import com.beyondzy.demo.mcp.mantianxing.MantianxingMcpClient;
import com.beyondzy.demo.mcp.mantianxing.MeetingVerification;
import java.net.URI;
import java.sql.*;
import java.time.Duration;
import java.util.*;

/** 手工预检，不启动 Spring、迁移、目录同步或工具执行。不打印配置值、员工标识或远端响应正文。 */
public final class SpecialistPilotProbe {
    public static void main(String[] args) throws Exception {
        var config = configuration();
        if (Arrays.equals(args,new String[]{"--database"})) database(config);
        else if (Arrays.equals(args,new String[]{"--catalog"})) catalog(config);
        else if (Arrays.equals(args,new String[]{"--employee"})) System.exit(employee(config));
        else if (Arrays.equals(args,new String[]{"--preflight"})) System.exit(preflight(config));
        else throw new IllegalArgumentException("请选择 --database、--catalog、--employee 或 --preflight");
    }

    static Properties configuration() throws java.io.IOException {
        var config = new Properties();
        try (var input = SpecialistPilotProbe.class.getResourceAsStream("/application.properties")) {
            config.load(input);
        }
        return config;
    }

    static Connection local(Properties p) throws SQLException {
        var url = p.getProperty("spring.datasource.url");
        var uri = URI.create(url.substring("jdbc:".length()));
        if (!url.startsWith("jdbc:mysql://") || !Set.of("127.0.0.1","localhost").contains(uri.getHost()))
            throw new IllegalArgumentException("仅支持本机 MySQL 预检");
        return DriverManager.getConnection(url,p.getProperty("spring.datasource.username"),
                p.getProperty("spring.datasource.password"));
    }

    private static void database(Properties p) throws SQLException {
        try (var c = local(p)) {
            c.setReadOnly(true);
            try (var s = c.createStatement()) {
                s.setQueryTimeout(5);
                try (var rows = s.executeQuery("""
                    SELECT table_name FROM information_schema.tables WHERE table_schema=DATABASE()
                    AND table_name IN ('ai_specialist_session','ai_specialist_release','ai_specialist_journal',
                    'ai_mcp_service','ai_mcp_tool','app_directory_user','app_user')
                    """)) {
                    var tables = new TreeSet<String>();
                    while (rows.next()) tables.add(rows.getString(1));
                    System.out.println("tables="+tables);
                    if (!tables.containsAll(List.of("ai_mcp_service","ai_mcp_tool"))) return;
                }
                try (var rows = s.executeQuery("""
                    SELECT t.tool_key,s.enabled,t.enabled,t.present,t.write_flag,t.approval_policy
                    FROM ai_mcp_service s JOIN ai_mcp_tool t ON s.id=t.service_id
                    WHERE s.provider_key='mantianxing' AND t.tool_key IN
                    ('room.reserve','calendar.verify','room.search','calendar.find_slots','meeting.cancel')
                    ORDER BY t.tool_key
                    """)) {
                    while (rows.next()) System.out.printf("%s service=%s enabled=%s present=%s write=%s approval=%s%n",
                            rows.getString(1),rows.getBoolean(2),rows.getBoolean(3),rows.getBoolean(4),
                            rows.getBoolean(5),rows.getString(6));
                }
            }
        } catch (SQLException e) {
            System.out.printf("database unavailable sqlState=%s code=%d%n",e.getSQLState(),e.getErrorCode());
            System.exit(2);
        }
    }

    // 支持本项目的环境覆盖及简单占位符。未展开的模板不能当成密钥。
    static String setting(Properties p,String key) {
        String name=key.toUpperCase(Locale.ROOT).replace('.','_').replace('-','_');
        String value=System.getenv(name);
        if (value==null) value=p.getProperty(key,"").strip();
        if (value.startsWith("${") && value.endsWith("}")) {
            String[] parts=value.substring(2,value.length()-1).split(":",2);
            value=Objects.toString(System.getenv(parts[0]),parts.length==2 ? parts[1] : "");
        }
        return value.contains("${") ? "" : value.strip();
    }

    /** 仅确认指定员工的本机目录关联，不签发登录态或授予岗位。 */
    private static int employee(Properties p) {
        try (var in=new java.io.BufferedReader(new java.io.InputStreamReader(System.in,java.nio.charset.StandardCharsets.UTF_8));
                var c=local(p)) {
            c.setReadOnly(true);
            String phone=in.readLine(), name=in.readLine();
            if (phone==null || !phone.matches("[0-9]{11}") || name==null || name.isBlank()) return 2;
            try (var s=c.prepareStatement("""
                    SELECT u.name, u.local_disabled='0' AND u.is_admin IN (0,1) AND u.must_change_password=0,
                           d.status='0' AND d.is_deleted=0, u.id
                    FROM app_user u LEFT JOIN app_directory_user d ON d.source_id=u.mantianxing_user_id
                    WHERE u.phone_active=? AND u.is_deleted=0
                    """)) {
                s.setQueryTimeout(5);
                s.setString(1,phone);
                try (var row=s.executeQuery()) {
                    if (!row.next() || !name.equals(row.getString(1))) {
                        System.out.println("employee=NOT_MATCHED");
                        return 3;
                    }
                    boolean active=row.getBoolean(2), linked=row.getBoolean(3);
                    long id=row.getLong(4);
                    if (row.next()) return 3;
                    System.out.println("employee=MATCHED accountReady="+active+" directoryActive="+linked);
                    if (!active || !linked) return 3;
                    String scope=scope(c,id);
                    System.out.println("pilotScope="+scope);
                    return scope.equals("SINGLE_EMPLOYEE") ? 0 : 3;
                }
            }
        } catch (Exception unavailable) {
            System.out.println("employee=UNAVAILABLE cause="+unavailable.getClass().getSimpleName());
            return 2;
        }
    }

    /** 单人试点只接受岗位和两个工具均精确授权给同一人的标准模板。绝不发布到业务库。 */
    static Specialist singleEmployee(long user) throws java.io.IOException {
        var template=new org.springframework.core.io.ClassPathResource("pilot/会议服务试点.json");
        var role=SkillJson.read(template.getContentAsString(java.nio.charset.StandardCharsets.UTF_8),
                PublishSpecialistRequest.class).definition();
        var only=new Specialist.Audience(Set.of(user),Set.of(),Set.of());
        return new Specialist(role.title(),role.responsibility(),role.limits(),role.delivery(),
                role.instructions(),true,only,role.tools().stream().map(t ->
                    new Specialist.Tool(t.provider(),t.name(),only,t.requireApproval())).toList(),role.knowledgeBases());
    }

    static String scope(Connection c,long user) throws SQLException,java.io.IOException {
        try (var s=c.createStatement()) {
            s.setQueryTimeout(5);
            try (var rows=s.executeQuery("""
                    SELECT definition FROM ai_specialist_release
                    WHERE agent_id='meeting-pilot' ORDER BY revision DESC LIMIT 1
                    """)) {
                if (!rows.next()) return "ROLE_MISSING";
                var role=SkillJson.read(rows.getString(1),Specialist.class);
                if (!role.enabled()) return "ROLE_DISABLED";
                return singleEmployee(user).equals(role) ? "SINGLE_EMPLOYEE" : "SCOPE_MISMATCH";
            }
        }
    }

    /** 只校对配置前提，不验证员工身份、启用岗位、触发模型或执行工具。 */
    private static int preflight(Properties p) {
        try (var c = local(p)) {
            c.setReadOnly(true);
            var definitions = discover(p);
            var problems = new TreeSet<>(inspect(c,definitions,"mysql".equalsIgnoreCase(setting(p,"chat.specialists.journal"))));
            if (!Boolean.parseBoolean(setting(p,"chat.specialists.enabled"))) problems.add("SPECIALISTS_OFF");
            if (setting(p,"chat.api-key").isBlank()) problems.add("MODEL_KEY_MISSING");
            System.out.println("catalogSize="+definitions.size());
            System.out.println("blockers="+problems);
            System.out.println("preflight="+(problems.isEmpty() ? "PREREQUISITES_MATCH" : "BLOCKED"));
            return problems.isEmpty() ? 0 : 3;
        } catch (SQLException | RuntimeException unavailable) {
            System.out.println("preflight=UNAVAILABLE cause="+unavailable.getClass().getSimpleName());
            return 2;
        }
    }

    static Set<String> inspect(Connection c,List<McpToolDefinition> catalog,boolean shared) throws SQLException {
        var issues = new TreeSet<String>();
        try (var s=c.createStatement()) {
            s.setQueryTimeout(5);
            var columns = new HashSet<String>();
            try (var rs=s.executeQuery("""
                SELECT CONCAT(table_name,'.',column_name) FROM information_schema.columns
                WHERE table_schema=DATABASE() AND table_name IN
                    ('ai_specialist_session','ai_specialist_release','ai_specialist_journal','ai_mcp_service','ai_mcp_tool')
                """)) {
                while (rs.next()) columns.add(rs.getString(1));
            }
            if (!columns.containsAll(List.of("ai_specialist_release.agent_id","ai_specialist_release.revision",
                    "ai_specialist_release.definition","ai_specialist_session.work_id","ai_specialist_session.user_id",
                    "ai_specialist_session.agent_id","ai_specialist_session.root_id"))) issues.add("V30_INCOMPLETE");
            else try (var rs=s.executeQuery("""
                SELECT JSON_UNQUOTE(JSON_EXTRACT(definition,'$.enabled')) FROM ai_specialist_release
                WHERE agent_id='meeting-pilot' ORDER BY revision DESC LIMIT 1
                """)) {
                if (!rs.next()) issues.add("ROLE_MISSING");
                else if (!"true".equals(rs.getString(1))) issues.add("ROLE_DISABLED");
            }
            if (shared && !columns.containsAll(List.of("ai_specialist_session.journal_store",
                    "ai_specialist_journal.work_id","ai_specialist_journal.object_path",
                    "ai_specialist_journal.object_version","ai_specialist_journal.payload"))) issues.add("V31_INCOMPLETE");
            if (!columns.containsAll(List.of("ai_mcp_service.provider_key","ai_mcp_tool.definition_hash"))) {
                issues.add("MCP_SCHEMA_INCOMPLETE");
                return issues;
            }
            var remaining=new TreeSet<>(List.of("room.reserve","calendar.verify"));
            try (var rows=s.executeQuery("""
                SELECT t.tool_key,s.enabled,t.enabled,t.present,t.write_flag,t.approval_policy,t.definition_hash
                FROM ai_mcp_service s JOIN ai_mcp_tool t ON s.id=t.service_id
                WHERE s.provider_key='mantianxing' AND t.tool_key IN ('room.reserve','calendar.verify')
                """)) {
                while (rows.next()) {
                    var key=rows.getString(1);
                    var matches=catalog.stream().filter(d -> key.equals(d.name())).toList();
                    if (!remaining.remove(key) || matches.size()!=1) { issues.add(key+":AMBIGUOUS_OR_MISSING"); continue; }
                    var definition=matches.getFirst();
                    if (!rows.getBoolean(2) || !rows.getBoolean(3) || !rows.getBoolean(4)) issues.add(key+":DISABLED");
                    if (rows.getBoolean(5)!=definition.write() || definition.write()!=key.equals("room.reserve"))
                        issues.add(key+":WRITE_CLASSIFICATION");
                    if (!Set.of("AUTO","ASK").contains(Objects.toString(rows.getString(6),""))) issues.add(key+":POLICY");
                    if (!McpDefinitions.hash(definition).equals(rows.getString(7))) issues.add(key+":DEFINITION_CHANGED");
                }
            }
            remaining.forEach(key -> issues.add(key+":MISSING"));
        }
        return issues;
    }

    static List<McpToolDefinition> discover(Properties p) {
        var url = p.getProperty("mcp.endpoint");
        if (!url.startsWith("https://")) throw new IllegalArgumentException("远端发现仅支持 HTTPS");
        var client = new MantianxingMcpClient(url,p.getProperty("mcp.app-key"),p.getProperty("mcp.secret"),
                Duration.ofSeconds(10),p.getProperty("mcp.discovery-phone"),id -> null);
        return client.listTools();
    }

    private static void catalog(Properties p) {
        try {
            var tools = discover(p);
            System.out.println("discovered="+tools.size());
            for (var name : List.of("room.search","calendar.find_slots","room.reserve","calendar.verify","meeting.cancel")) {
                var matches = tools.stream().filter(t -> name.equals(t.name())).toList();
                if (matches.size()!=1) {
                    System.out.println(name+" matches="+matches.size());
                    continue;
                }
                var tool = matches.getFirst();
                var schema = tool.inputSchema();
                if ("calendar.verify".equals(name)) {
                    var sample = Map.<String,Object>of("attendeePhones",List.of("00000000001"),
                            "startTime","2040-01-02 23:45:00","durationMinutes",30);
                    var mapped = MeetingVerification.arguments(schema,"1",sample);
                    System.out.println("localMapping="+(mapped.isEmpty()?"unsupported":new TreeSet<>(mapped.keySet())));
                }
                var fields = schema.get("properties") instanceof Map<?,?> m ? m : Map.of();
                if (name.equals("calendar.verify") || name.equals("room.reserve")) {
                    for (String key : List.of("roomId","meetingTheme","requestId","phones","attendeePhones","startTime","endTime","durationMinutes","remark")) {
                        if (!(fields.get(key) instanceof Map<?,?> spec)) continue;
                        var items = spec.get("items") instanceof Map<?,?> item ? item.get("type") : null;
                        var types = Set.of("integer","number","array","string");
                        System.out.printf("  %s type=%s items=%s%n",key,
                                types.contains(String.valueOf(spec.get("type"))) ? spec.get("type") : "unknown",
                                types.contains(String.valueOf(items)) ? items : "-");
                        for (String limit : List.of("minimum","maximum","minItems","maxItems","minLength","maxLength"))
                            if (spec.get(limit) instanceof Number n) System.out.println("    "+limit+"="+n);
                    }
                }
                var idType = fields.get("meetingId") instanceof Map<?,?> id ? id.get("type") : null;
                var keys = schema.get("required") instanceof List<?> list ? list : List.of();
                System.out.printf("%s write=%s meetingId=%s required=%s%n",name,tool.write(),
                        Set.of("string","integer","number").contains(String.valueOf(idType)) ? idType : "unknown",
                        keys.stream().filter(k -> k instanceof String s && s.matches("[a-zA-Z0-9_]{1,48}")).toList());
            }
        } catch (McpCallException unavailable) {
            System.out.println("catalog unavailable code="+unavailable.code());
            System.exit(2);
        }
    }
}
