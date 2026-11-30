package com.beyondzy.demo.web.skill.req;

import io.swagger.v3.oas.annotations.media.Schema;

/** 提交包预览，归档版本用于防止误恢复其他操作刚刚删除的技能。 */
@Schema(description = "提交技能包预览")
public record CommitSkillPackageRequest(
        @Schema(description = "导入批次版本") String revision,
        @Schema(description = "已明确确认恢复归档技能") boolean restoreArchived,
        @Schema(description = "预览时的归档版本") String archiveRevision,
        @Schema(description = "保存草稿后同时发布") boolean publish) {}
