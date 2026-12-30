package com.beyondzy.demo.domain.agent;

import java.util.List;
import java.util.Set;

/** 一次发布的完整岗位定义。工具必须同时指定服务标识和远端工具原名。 */
public record Specialist(String title, String responsibility, String limits, String delivery,
                         String instructions, boolean enabled, Audience audience,
                         List<Tool> tools, Set<Long> knowledgeBases) {
    public record Audience(Set<Long> users, Set<Long> departments, Set<Long> deniedUsers) {
        public Audience {
            users = ids(users);
            departments = ids(departments);
            deniedUsers = ids(deniedUsers);
        }

        public boolean allows(long user, Set<Long> departmentPath) {
            return !deniedUsers.contains(user) && (users.contains(user)
                    || departments.stream().anyMatch(departmentPath::contains));
        }
    }

    /** direct 为空时只允许由本轮成功加载且当前仍获授权的 Skill 引入。 */
    public record Tool(String provider, String name, Audience direct, boolean requireApproval) {
        public Tool {
            checked(provider, 128);
            checked(name, 256);
        }
    }

    public Specialist {
        checked(title, 80);
        checked(responsibility, 1000);
        checked(limits, 1000);
        checked(delivery, 1000);
        checked(instructions, 8000);
        if (audience == null || tools == null || tools.size() > 128)
            throw new IllegalArgumentException("请填写岗位授权及工具清单");
        tools = List.copyOf(tools);
        if (tools.stream().map(t -> List.of(t.provider(), t.name())).distinct().count() != tools.size())
            throw new IllegalArgumentException("重复的工具配置");
        knowledgeBases = ids(knowledgeBases);
    }

    private static Set<Long> ids(Set<Long> values) {
        if (values == null || values.size() > 5000 || values.stream().anyMatch(id -> id == null || id <= 0))
            throw new IllegalArgumentException("请显式指定有效的 ID 列表");
        return Set.copyOf(values);
    }

    private static void checked(String s, int max) {
        if (s == null || s.isBlank() || s.length() > max || !s.equals(s.strip()))
            throw new IllegalArgumentException("岗位字段为空、包含首尾空格或超过长度限制");
    }

    public String prompt() {
        return "岗位：" + title + "\n职责：" + responsibility + "\n边界：" + limits
                + "\n交付：" + delivery + "\n" + instructions
                + "\n只处理本次委派，不自行转派。说明结论、证据和缺口。未经业务回执不得宣称成功，结果不明时禁止重发写操作。";
    }
}
