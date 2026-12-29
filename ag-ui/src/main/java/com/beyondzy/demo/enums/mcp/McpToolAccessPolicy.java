package com.beyondzy.demo.enums.mcp;

/** 按服务和远端工具原名决定访问条件，与审批策略、模型侧注册别名无关。 */
public enum McpToolAccessPolicy {
    BUILT_IN("当前账号无法使用知识检索"),
    SKILL_REQUIRED("当前账号没有可使用此工具的Skill授权");

    public static final String RAGFLOW_RETRIEVAL = "ragflow_retrieval";
    private final String denialMessage;

    McpToolAccessPolicy(String denialMessage) {
        this.denialMessage = denialMessage;
    }

    public String denialMessage() {
        return denialMessage;
    }

    public static McpToolAccessPolicy resolve(String provider, String tool) {
        return McpProvider.RAGFLOW.code().equals(provider) && RAGFLOW_RETRIEVAL.equals(tool)
                ? BUILT_IN
                : SKILL_REQUIRED;
    }
}
