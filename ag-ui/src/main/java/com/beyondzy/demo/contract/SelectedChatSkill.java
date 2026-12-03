package com.beyondzy.demo.contract;

import io.swagger.v3.oas.annotations.media.Schema;

/** 单次提交选择的技能及内容指纹，不构成工具授权。 */
@Schema(description = "当前请求显式选择的技能")
public record SelectedChatSkill(
        @Schema(description = "技能标识") String name,
        @Schema(description = "候选目录返回的内容指纹") String contentHash) {
    public SelectedChatSkill {
        if (name == null || name.isBlank() || name.length() > 200
                || contentHash == null || !contentHash.matches("[a-f0-9]{64}"))
            throw new IllegalArgumentException("技能引用无效，请从候选列表重新选择");
    }
}
