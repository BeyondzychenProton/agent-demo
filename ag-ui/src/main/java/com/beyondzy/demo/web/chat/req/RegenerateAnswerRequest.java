package com.beyondzy.demo.web.chat.req;
import io.swagger.v3.oas.annotations.media.Schema;
/** 重写幂等输入。 */
@Schema(description = "重新生成回答")
public record RegenerateAnswerRequest(@Schema(description = "重试不变的请求编号") String request_id,
        @Schema(description = "原回答指纹") String source_content_hash) {}
