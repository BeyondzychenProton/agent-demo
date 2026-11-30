package com.beyondzy.demo.enums.skill;

import io.swagger.v3.oas.annotations.media.Schema;

/** 管理变更类型，与工具调用事件独立。 */
@Schema(description = "技能管理动作")
public enum SkillOperationAction {
    @Schema(description = "导入技能包")
    IMPORTED("导入技能包"),
    @Schema(description = "发布技能版本")
    PUBLISHED("发布技能版本"),
    @Schema(description = "启用技能")
    ENABLED("启用技能"),
    @Schema(description = "停用技能")
    DISABLED("停用技能"),
    @Schema(description = "归档技能")
    ARCHIVED("归档技能"),
    @Schema(description = "恢复归档技能")
    RESTORED("恢复归档技能");
    private final String description;

    SkillOperationAction(String description) {
        this.description = description;
    }

    public String description() {
        return description;
    }
}
