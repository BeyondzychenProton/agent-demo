package com.beyondzy.demo.contract.knowledge;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.List;

/** 管理端读写契约，平台与来源 ID 均以字符串传输。 */
public final class KnowledgeView {
    private KnowledgeView() {}

    @Schema(description = "允许规则，部门共用一个包含下级开关")
    public record Allow(
            @Schema(description = "是否允许全员") Boolean all,
            @Schema(description = "部门来源 ID 列表") List<String> departmentIds,
            @Schema(description = "是否包含下级部门") Boolean includeChildren,
            @Schema(description = "平台用户 ID 列表") List<String> userIds,
            @Schema(description = "角色编码列表") List<String> roles) {}
    @Schema(description = "排除规则，部门固定包含全部下级")
    public record Exclude(
            @Schema(description = "部门来源 ID 列表") List<String> departmentIds,
            @Schema(description = "平台用户 ID 列表") List<String> userIds) {}

    @Schema(description = "纳管记录，状态与最近一次来源刷新结果独立")
    public record Item(
            @Schema(description = "平台知识库 ID") String id,
            @Schema(description = "知识库唯一标识") String kbKey,
            @Schema(description = "RAGFlow 源库 ID") String datasetId,
            @Schema(description = "源库名称") String name,
            @Schema(description = "源库描述") String description,
            @Schema(description = "源文档数") Long documentCount,
            @Schema(description = "源库更新时间") LocalDateTime sourceUpdatedAt,
            @Schema(description = "来源快照刷新时间") LocalDateTime refreshedAt,
            @Schema(description = "来源可用状态") String sourceStatus,
            @Schema(description = "最近刷新是否失败") boolean refreshFailed,
            @Schema(description = "是否启用") boolean enabled,
            @Schema(description = "管理状态") String status,
            @Schema(description = "配置版本") long revision,
            @Schema(description = "允许规则") Allow allow,
            @Schema(description = "排除规则") Exclude exclude,
            @Schema(description = "绑定的 Skill 数据库主键列表") List<String> skillIds) {}
    @Schema(description = "已失效的授权或绑定对象")
    public record Invalid(
            @Schema(description = "规则作用") String effect,
            @Schema(description = "对象类型") String type,
            @Schema(description = "对象标识") String id) {}
    @Schema(description = "知识库配置详情")
    public record Detail(
            @Schema(description = "纳管记录") Item item,
            @Schema(description = "失效对象列表") List<Invalid> invalidTargets) {}

    @Schema(description = "来源目录中的知识库")
    public record Source(
            @Schema(description = "RAGFlow 源库 ID") String datasetId,
            @Schema(description = "源库名称") String name,
            @Schema(description = "源库描述") String description,
            @Schema(description = "源文档数") Long documentCount,
            @Schema(description = "源库更新时间") LocalDateTime sourceUpdatedAt,
            @Schema(description = "是否已纳管") boolean adopted) {}
    @Schema(description = "来源目录分页结果")
    public record Sources(
            @Schema(description = "源库列表") List<Source> items,
            @Schema(description = "页码") int page,
            @Schema(description = "每页条数") int size,
            @Schema(description = "是否可能还有下一页") boolean mayHaveMore) {}
    @Schema(description = "单个源库的纳管结果")
    public record Adoption(
            @Schema(description = "平台知识库 ID") String id,
            @Schema(description = "知识库唯一标识") String kbKey,
            @Schema(description = "RAGFlow 源库 ID") String datasetId,
            @Schema(description = "纳管结果") String outcome) {}
    @Schema(description = "部门授权人数")
    public record DepartmentCount(
            @Schema(description = "部门来源 ID") String departmentId,
            @Schema(description = "部门名称") String name,
            @Schema(description = "授权人数") int count) {}
    @Schema(description = "授权范围和解绑影响预览")
    public record Preview(
            @Schema(description = "配置版本") long revision,
            @Schema(description = "是否配置允许规则") boolean hasAllow,
            @Schema(description = "授权总人数") int total,
            @Schema(description = "按部门统计的授权人数") List<DepartmentCount> departments,
            @Schema(description = "失效对象列表") List<Invalid> invalidTargets,
            @Schema(description = "将解除最后一项绑定的 Skill 主键列表") List<String> lastUnbindSkillIds) {}
    @Schema(description = "取消纳管结果")
    public record Withdrawal(
            @Schema(description = "平台知识库 ID") String id,
            @Schema(description = "配置版本") long revision,
            @Schema(description = "已移除的规则数") int removedRules,
            @Schema(description = "已解绑的 Skill 主键列表") List<String> removedSkillIds,
            @Schema(description = "将解除最后一项绑定的 Skill 主键列表") List<String> lastUnbindSkillIds) {}
}
