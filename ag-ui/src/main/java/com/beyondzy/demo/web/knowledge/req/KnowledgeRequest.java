package com.beyondzy.demo.web.knowledge.req;

import com.beyondzy.demo.contract.knowledge.KnowledgeView.Allow;
import com.beyondzy.demo.contract.knowledge.KnowledgeView.Exclude;
import com.beyondzy.demo.service.knowledge.KnowledgeAdminService.Draft;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** 写请求仅允许白名单字段，不接受客户端指定管理员、来源地址或统计结果。 */
public interface KnowledgeRequest {
    @JsonAnySetter
    default void unexpected(String key, Object value) {
        throw new IllegalArgumentException("不支持的知识库请求字段");
    }

    @Schema(description = "纳管选择的源库")
    record Adopt(
            @Schema(description = "待纳管的源库 ID 列表") List<String> datasetIds) implements KnowledgeRequest {}

    @Schema(description = "完整授权草稿，预览可省略版本，保存必须提交版本")
    record Configuration(
            @Schema(description = "配置版本") Long revision,
            @Schema(description = "允许规则") Allow allow,
            @Schema(description = "排除规则") Exclude exclude,
            @Schema(description = "绑定的 Skill 数据库主键列表") List<String> skillIds,
            @Schema(description = "已确认解除最后一项绑定的 Skill 主键列表") List<String> confirmedLastUnbindSkillIds) implements KnowledgeRequest {
        public Draft command() {
            return new Draft(revision, allow, exclude, skillIds, confirmedLastUnbindSkillIds);
        }
    }

    @Schema(description = "设置开关目标值")
    record Enabled(
            @Schema(description = "配置版本") Long revision,
            @Schema(description = "是否启用") Boolean enabled) implements KnowledgeRequest {}

    @Schema(description = "取消纳管及恢复普通范围的影响确认")
    record Withdraw(
            @Schema(description = "配置版本") Long revision,
            @Schema(description = "已确认解除最后一项绑定的 Skill 主键列表") List<String> confirmedLastUnbindSkillIds) implements KnowledgeRequest {}
}
