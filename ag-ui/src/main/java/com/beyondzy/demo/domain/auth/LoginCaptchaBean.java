package com.beyondzy.demo.domain.auth;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import lombok.Data;
import lombok.ToString;

/** 短期一次性验证码，只保存带随机编号的答案摘要。 */
@Data
@TableName("auth_login_captcha")
@Schema(description = "短期登录验证码")
public class LoginCaptchaBean {
    @TableId(type = IdType.INPUT)
    @Schema(description = "不可预测的验证码编号")
    private String id;
    @ToString.Exclude
    @Schema(hidden = true)
    private String answerHash;
    @Schema(description = "验证码过期时间")
    private LocalDateTime expiresAt;
}
