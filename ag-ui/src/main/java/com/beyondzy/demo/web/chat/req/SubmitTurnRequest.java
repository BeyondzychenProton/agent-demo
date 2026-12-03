package com.beyondzy.demo.web.chat.req;

import com.beyondzy.demo.contract.SelectedChatSkill;
import io.swagger.v3.oas.annotations.media.Schema;

/** 一次幂等用户提交。 */
@Schema(description = "提交聊天消息")
public record SubmitTurnRequest(
        @Schema(description = "重试保持不变的请求编号") String request_id,
        @Schema(description = "用户消息正文") String message,
        @Schema(description = "本次指定技能，可空") SelectedChatSkill selected_skill) {}
