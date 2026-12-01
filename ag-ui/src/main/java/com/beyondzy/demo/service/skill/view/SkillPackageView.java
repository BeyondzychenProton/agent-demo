package com.beyondzy.demo.service.skill.view;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** 管理页的只读包预览和版本详情，不包含认证配置。 */
@Schema(name = "SkillPackageResponse", description = "技能包预览及详情")
public record SkillPackageView(
        @Schema(description = "导入批次 ID") String importId,
        @Schema(description = "版本 ID") String versionId,
        @Schema(description = "并发版本") String revision,
        @Schema(description = "技能标识") String name,
        @Schema(description = "技能名称") String displayName,
        @Schema(description = "技能描述") String description,
        @Schema(description = "源包版本") String packageVersion,
        @Schema(description = "当前平台版本") String currentPlatformVersion,
        @Schema(description = "下一平台版本") String nextPlatformVersion,
        @Schema(description = "0 启用，1 停用") String status,
        @Schema(description = "负责人姓名") String ownerName,
        @Schema(description = "包预览或版本状态") String state,
        @Schema(description = "包内文件") List<File> files,
        @Schema(description = "工具引用") List<Tool> tools,
        @Schema(description = "归档状态") Archive archive) {
    @Schema(description = "包内只读文件")
    public record File(
            @Schema(description = "相对路径") String path,
            @Schema(description = "文件字节数") int byteSize) {}

    @Schema(description = "工具引用信息")
    public record Tool(
            @Schema(description = "源引用标识") String sourceKey,
            @Schema(description = "服务稳定键") String providerKey,
            @Schema(description = "服务名称") String providerName,
            @Schema(description = "工具名称") String toolKey,
            @Schema(description = "工具描述") String description,
            @Schema(description = "是否写入操作") Boolean write,
            @Schema(description = "是否匹配目录") boolean matched,
            @Schema(description = "当前是否可用") boolean available,
            @Schema(description = "是否必需") boolean required) {}

    @Schema(description = "归档恢复确认信息")
    public record Archive(
            @Schema(description = "是否已归档") boolean archived,
            @Schema(description = "归档版本") String revision,
            @Schema(description = "最近归档时间") String archivedAt,
            @Schema(description = "归档操作人") String actorName) {}
}
