package com.beyondzy.demo.enums.agent;

/** 智能体的稳定运行标识，展示名称与此标识分离。 */
public enum AgentIdentifier {
    SESSION_CHAT(Code.SESSION_CHAT);
    private final String code;

    AgentIdentifier(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    public static final class Code {
        public static final String SESSION_CHAT = "session-chat";

        private Code() {}
    }
}
