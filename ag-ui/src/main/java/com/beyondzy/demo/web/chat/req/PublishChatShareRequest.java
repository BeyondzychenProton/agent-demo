package com.beyondzy.demo.web.chat.req;

import io.swagger.v3.oas.annotations.media.Schema;

/** 发布当前会话快照。 */
@Schema(description = "会话分享请求")
public record PublishChatShareRequest(@Schema(description = "幂等请求编号") String request_id) {}
