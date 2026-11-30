package com.beyondzy.demo.web.permission.res;

import com.beyondzy.demo.service.directory.DirectoryService;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** 管理端配置快照及后端计算的授权结果，所有业务ID均为字符串。 */
@Schema(description = "用户与权限管理视图")
public final class PermissionResponse {
    private PermissionResponse() {}

    @Schema(description = "权限候选技能")
    public record Skill(
            @Schema(description = "技能 ID") String id,
            @Schema(description = "技能标识") String name,
            @Schema(description = "技能名称") String label,
            @Schema(description = "0 启用，1 停用") String status,
            @Schema(description = "是否已绑定") boolean bound) {}

    @Schema(description = "个人技能授权结果")
    public record Access(
            @Schema(description = "技能 ID") String skillId,
            @Schema(description = "个人授权方式") String mode,
            @Schema(description = "当前是否生效") boolean effective,
            @Schema(description = "生效来源") String source) {}

    @Schema(description = "平台账号权限")
    public record Account(
            @Schema(description = "满天星用户 ID") String sourceId,
            @Schema(description = "平台用户 ID") String userId,
            @Schema(description = "0 普通员工，1 管理员") String role,
            @Schema(description = "0 启用，1 停用") String status,
            @Schema(description = "技能授权结果") List<Access> skills) {}

    @Schema(description = "部门授权规则")
    public record Rule(
            @Schema(description = "规则 ID") String id,
            @Schema(description = "技能 ID") String skillId,
            @Schema(description = "授权部门 ID") List<String> departmentIds,
            @Schema(description = "变更原因") String reason,
            @Schema(description = "覆盖成员数") int covered,
            @Schema(description = "生效成员数") int effective) {}

    @Schema(description = "权限配置快照")
    public record Snapshot(
            @Schema(description = "配置版本") String revision,
            @Schema(description = "组织通讯录") DirectoryService.Directory directory,
            @Schema(description = "平台账号") List<Account> accounts,
            @Schema(description = "技能目录") List<Skill> skills,
            @Schema(description = "部门授权规则") List<Rule> rules,
            @Schema(description = "最近同步时间") String lastSyncAt) {}

    @Schema(description = "预览成员授权变化")
    public record Affected(
            @Schema(description = "来源用户 ID") String id,
            @Schema(description = "成员姓名") String name,
            @Schema(description = "所属部门 ID") String departmentId,
            @Schema(description = "变更前是否生效") boolean before,
            @Schema(description = "变更后是否生效") boolean after,
            @Schema(description = "变化结果") String result) {}

    @Schema(description = "部门授权预览")
    public record Preview(
            @Schema(description = "新增成员数") int added,
            @Schema(description = "已有成员数") int existing,
            @Schema(description = "移除成员数") int removed,
            @Schema(description = "跳过成员数") int skipped,
            @Schema(description = "成员变化明细") List<Affected> members) {}

    @Schema(description = "权限变更记录")
    public record Change(
            @Schema(description = "记录 ID") String id,
            @Schema(description = "变更类型") String type,
            @Schema(description = "操作名称") String action,
            @Schema(description = "变更对象") String target,
            @Schema(description = "操作人") String actor,
            @Schema(description = "变更时间") String time,
            @Schema(description = "变更原因") String reason,
            @Schema(description = "变更前快照") Object before,
            @Schema(description = "变更后快照") Object after) {}
}
