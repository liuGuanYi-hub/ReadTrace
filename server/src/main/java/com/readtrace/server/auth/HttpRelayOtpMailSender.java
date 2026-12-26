package com.readtrace.server.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.readtrace.server.common.ApiException;
import com.readtrace.server.common.CryptoUtil;
import com.readtrace.server.config.AuthProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 零额外依赖 HTTP Relay 邮件投递实现（基于 JDK 21 `java.net.http.HttpClient`）。
 *
 * 当 `readtrace.auth.mail-mode=http-relay` 时激活，可将验证码 JSON POST 至任意邮件网关：
 * - `resend` 格式（`https://api.resend.com/emails` 时自动识别）：发送 `{from, to: [email], subject, text}`，避免多余字段被拒；
 * - `generic` 格式（自建 SMTP 网关 / 云函数）：发送 `{from, to, subject, text, expiresInSeconds}`。
 * 所有凭据均由环境变量注入，日志严格脱敏邮箱与验证码。
 */
@Component
@ConditionalOnProperty(name = "readtrace.auth.mail-mode", havingValue = "http-relay")
public class HttpRelayOtpMailSender implements OtpMailSender {

    private static final Logger log = LoggerFactory.getLogger(HttpRelayOtpMailSender.class);

    private final ObjectMapper objectMapper;
    private final AuthProperties authProperties;
    private final String relayUrl;
    private final String relayApiKey;
    private final String fromAddress;
    private final String relayFormat;
    private final HttpClient httpClient;

    public HttpRelayOtpMailSender(
            ObjectMapper objectMapper,
            AuthProperties authProperties,
            @Value("${readtrace.auth.mail-relay-url:}") String relayUrl,
            @Value("${readtrace.auth.mail-relay-api-key:}") String relayApiKey,
            @Value("${readtrace.auth.mail-from:noreply@readtrace.example}") String fromAddress,
            @Value("${readtrace.auth.mail-relay-format:auto}") String relayFormat
    ) {
        this.objectMapper = objectMapper;
        this.authProperties = authProperties;
        this.relayUrl = relayUrl == null ? "" : relayUrl.trim();
        this.relayApiKey = relayApiKey == null ? "" : relayApiKey.trim();
        this.fromAddress = fromAddress;
        this.relayFormat = relayFormat == null ? "auto" : relayFormat.trim().toLowerCase();
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(8))
                .build();
    }

    boolean isResendFormat() {
        if ("resend".equals(relayFormat)) return true;
        if ("generic".equals(relayFormat)) return false;
        return relayUrl.toLowerCase().contains("api.resend.com");
    }

    Map<String, Object> buildPayload(String email, String code, long expiresInSeconds) {
        long minutes = Math.max(1L, expiresInSeconds / 60L);
        String subject = "阅痕 ReadTrace 登录验证码";
        String text = "你的验证码是 " + code + "，" + minutes + " 分钟内有效。如非本人操作请忽略。";
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("from", fromAddress);
        if (isResendFormat()) {
            body.put("to", List.of(email));
            body.put("subject", subject);
            body.put("text", text);
        } else {
            body.put("to", email);
            body.put("subject", subject);
            body.put("text", text);
            body.put("expiresInSeconds", expiresInSeconds);
        }
        return body;
    }

    @Override
    public void sendOtp(String email, String code, long expiresInSeconds) {
        if (relayUrl.isEmpty()) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "MAIL_NOT_CONFIGURED", "邮件网关地址未配置");
        }
        try {
            String payload = objectMapper.writeValueAsString(buildPayload(email, code, expiresInSeconds));
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(relayUrl))
                    .timeout(Duration.ofSeconds(12))
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8));
            if (!relayApiKey.isEmpty()) {
                builder.header("Authorization", "Bearer " + relayApiKey);
            }
            HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("OTP relay failed for {} with HTTP {}", CryptoUtil.maskEmail(email), response.statusCode());
                throw new ApiException(HttpStatus.BAD_GATEWAY, "MAIL_SEND_FAILED", "验证码邮件发送失败，请稍后重试");
            }
            log.info("OTP relay dispatched for {} (ttl={}s)", CryptoUtil.maskEmail(email), authProperties.otpTtlSeconds());
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("OTP relay error for {}: {}", CryptoUtil.maskEmail(email), ex.getClass().getSimpleName());
            throw new ApiException(HttpStatus.BAD_GATEWAY, "MAIL_SEND_FAILED", "验证码邮件发送失败，请稍后重试");
        }
    }
}
