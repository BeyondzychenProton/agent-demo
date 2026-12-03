package com.beyondzy.demo.service.auth;

/** 签发及一次性消费登录验证码；消费不参与密码登录事务。 */
public interface LoginCaptchaService {
    record Challenge(String id, String image, int expiresInSeconds) {}
    Challenge issue(String previousId);
    void verifyAndConsume(String id, String code);
}
