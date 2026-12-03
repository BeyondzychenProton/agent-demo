package com.beyondzy.demo.web.auth.req;


import io.swagger.v3.oas.annotations.media.Schema;

/** 登录请求。 */
@Schema(description = "登录请求。")
public record LoginRequest(
        @Schema(description = "手机号") String phone,
        @Schema(description = "密码") String password,
        @Schema(description = "验证码编号") String captchaId,
        @Schema(description = "图形验证码，不区分大小写") String captchaCode,
        @Schema(description = "是否保留登录状态，默认否") Boolean rememberMe) {}
