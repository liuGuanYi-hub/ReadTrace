package com.readtrace.server.auth;

/**
 * 邮箱验证码投递通道抽象。
 * 生产环境实现可接入 SMTP / 阿里云邮件推送 / SES；
 * 默认实现仅记录脱敏日志，绝不向 HTTP 响应或日志泄露明文验证码。
 */
public interface OtpMailSender {
    void sendOtp(String email, String code, long expiresInSeconds);
}
