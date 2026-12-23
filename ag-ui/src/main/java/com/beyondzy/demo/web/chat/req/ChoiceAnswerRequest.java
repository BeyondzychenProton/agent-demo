package com.beyondzy.demo.web.chat.req;
import io.swagger.v3.oas.annotations.media.Schema;
/** 从服务端保存的业务方案中选择。 */
@Schema(description = "业务选择答复")
public record ChoiceAnswerRequest(
        @Schema(description = "原始选项ID；__decline表示拒绝所有方案") String option_id,
        @Schema(description = "用户为自填选项补充的内容", maxLength = 1000) String other_text) {}
