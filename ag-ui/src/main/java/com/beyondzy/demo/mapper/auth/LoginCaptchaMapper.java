package com.beyondzy.demo.mapper.auth;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.beyondzy.demo.domain.auth.LoginCaptchaBean;
import java.time.LocalDateTime;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.apache.ibatis.annotations.Mapper;

/** 验证码持久存储，支持多实例之间一次性消费。 */
@Mapper
public interface LoginCaptchaMapper extends BaseMapper<LoginCaptchaBean> {
    default int deleteExpired(LocalDateTime now) {
        return delete(Wrappers.<LoginCaptchaBean>lambdaQuery().le(LoginCaptchaBean::getExpiresAt, now));
    }
}
