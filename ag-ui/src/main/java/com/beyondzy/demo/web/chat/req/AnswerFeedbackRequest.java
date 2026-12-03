package com.beyondzy.demo.web.chat.req;
import io.swagger.v3.oas.annotations.media.Schema;
/** 对当前展示版本的评价。 */
@Schema(description = "保存回答评价")
public record AnswerFeedbackRequest(@Schema(description = "original或版本ID") String version_key,
        @Schema(description = "up/down/null") String rating, @Schema(description = "点踩原因，可空") String reason,
        @Schema(description = "已读取的修订号") long expected_revision) {}
