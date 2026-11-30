package com.beyondzy.demo.domain.skill;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;

/** MCP 数据库目录的只读展示投影。 */
@Data
@Schema(description = "技能引用的 MCP 工具信息")
public class SkillToolRow {
    @Schema(description = "MCP 稳定键")
    private String providerKey;

    @Schema(description = "MCP 展示名称")
    private String providerName;

    @Schema(description = "工具原始名称")
    private String toolKey;

    @Schema(description = "数据库保存的工具描述")
    private String description;

    @Schema(description = "1 写入，0 只读")
    private Integer writeFlag;

    @Schema(description = "服务、工具启用且目录仍存在")
    private boolean available;
}
