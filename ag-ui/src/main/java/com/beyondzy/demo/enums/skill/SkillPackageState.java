package com.beyondzy.demo.enums.skill;

import io.swagger.v3.oas.annotations.media.Schema;

/** 技能包预览及版本详情的对外状态。 */
@Schema(description = "技能包预览及版本详情的对外状态")
public enum SkillPackageState {
    @Schema(description = "待确认导入")
    PREVIEW("待确认导入"),
    @Schema(description = "草稿")
    DRAFT("草稿"),
    @Schema(description = "已发布")
    PUBLISHED("已发布");

    private final String description;

    SkillPackageState(String description) {
        this.description = description;
    }

    public String description() {
        return description;
    }
}
