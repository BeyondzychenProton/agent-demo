package com.beyondzy.demo.web.auth.res;

import io.swagger.v3.oas.annotations.media.Schema;

/** 登录验证码展示数据，不包含答案。 */
@Schema(description = "登录验证码")
public record LoginCaptchaResponse(
        @Schema(description = "验证码编号") String id,
        @Schema(description = "PNG 图片 Data URL") String image,
        @Schema(description = "有效秒数") int expiresInSeconds) {}
