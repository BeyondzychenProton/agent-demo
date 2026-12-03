package com.beyondzy.demo.web.chat.req;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
/** 有界批量读取可见回答附加数据。 */
@Schema(description = "回答元信息查询")
public record AnswerMetadataRequest(@Schema(description = "最多40个原回答ID") List<String> message_ids) {}
