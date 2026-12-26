package com.readtrace.server.auth;

import com.readtrace.server.common.CryptoUtil;
import com.readtrace.server.config.AuthProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
@ConditionalOnExpression("!'http-relay'.equalsIgnoreCase('${readtrace.auth.mail-mode:log-masked}')")
public class DefaultOtpMailSender implements OtpMailSender {

    private static final Logger log = LoggerFactory.getLogger(DefaultOtpMailSender.class);

    private final AuthProperties authProperties;
    /** 仅当 mail-mode = capture-in-memory（测试环境）时记录最近验证码供集成测试断言 */
    private final Map<String, String> testInbox = new ConcurrentHashMap<>();

    public DefaultOtpMailSender(AuthProperties authProperties) {
        this.authProperties = authProperties;
    }

    @Override
    public void sendOtp(String email, String code, long expiresInSeconds) {
        if ("capture-in-memory".equalsIgnoreCase(authProperties.mailMode())) {
            testInbox.put(email, code);
            log.debug("OTP captured in memory for {} (ttl={}s)", CryptoUtil.maskEmail(email), expiresInSeconds);
            return;
        }
        // 默认安全模式：绝不把验证码写入日志或响应体；接入 SMTP 时替换本实现即可
        log.info("OTP dispatch placeholder triggered for {} (ttl={}s)", CryptoUtil.maskEmail(email), expiresInSeconds);
    }

    public String getCapturedOtpForTest(String email) {
        if (!"capture-in-memory".equalsIgnoreCase(authProperties.mailMode())) {
            throw new IllegalStateException("Test OTP inbox is disabled outside capture-in-memory mode");
        }
        return testInbox.get(email);
    }

    public void clearCapturedOtpForTest() {
        testInbox.clear();
    }
}
