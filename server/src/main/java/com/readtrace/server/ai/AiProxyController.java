package com.readtrace.server.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.readtrace.server.auth.AuthContext;
import com.readtrace.server.common.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * 本人专属 AI 安全代理骨架：
 * - 默认由 AI_PROXY_ENABLED=false 关闭，防止误开启产生费用或滥用；
 * - API Key 仅读取 Render 环境变量，绝不落库、绝不打日志、绝不回传客户端；
 * - 复用 auth_attempts 表按用户每小时限流，透传 OpenAI 兼容 SSE 流式响应。
 */
@RestController
@RequestMapping("/ai")
public class AiProxyController {

    private static final long ONE_HOUR_MS = 3600L * 1000L;
    private static final int MAX_REQUEST_BYTES = 64 * 1024;

    private final AiProxyProperties props;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final HttpClient httpClient;

    public AiProxyController(
            AiProxyProperties props,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.props = props;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        return Map.of(
                "enabled", props.enabled(),
                "configured", props.hasApiKey(),
                "defaultModel", props.defaultModel(),
                "hourlyLimit", props.hourlyLimit()
        );
    }

    @PostMapping("/chat/completions")
    public ResponseEntity<StreamingResponseBody> chatCompletions(
            HttpServletRequest httpRequest,
            @RequestBody JsonNode rawBody
    ) {
        if (!props.enabled()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI_PROXY_DISABLED", "AI 安全代理默认关闭，如需使用请在环境变量开启 AI_PROXY_ENABLED=true");
        }
        if (!props.hasApiKey()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI_KEY_MISSING", "服务端未配置 AI_API_KEY");
        }
        if (rawBody == null || !rawBody.isObject() || !rawBody.path("messages").isArray() || rawBody.path("messages").isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求必须包含非空 messages 数组");
        }

        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        checkAndRecordHourlyLimit(ctx.userId());

        ObjectNode payload = ((ObjectNode) rawBody).deepCopy();
        if (!payload.has("model") || payload.path("model").asText("").isBlank()) {
            payload.put("model", props.defaultModel());
        }
        boolean stream = payload.path("stream").asBoolean(false);
        byte[] requestBytes;
        try {
            requestBytes = objectMapper.writeValueAsBytes(payload);
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求序列化失败");
        }
        if (requestBytes.length > MAX_REQUEST_BYTES) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE", "请求体超过 64KB 上限");
        }

        HttpRequest upstreamReq = HttpRequest.newBuilder()
                .uri(URI.create(props.apiBaseUrl() + "/chat/completions"))
                .timeout(Duration.ofSeconds(120))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + props.apiKey())
                .header("Accept", stream ? "text/event-stream" : "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(requestBytes))
                .build();

        HttpResponse<InputStream> upstreamResp;
        try {
            upstreamResp = httpClient.send(upstreamReq, HttpResponse.BodyHandlers.ofInputStream());
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "AI_UPSTREAM_UNREACHABLE", "上游 AI 服务暂不可达");
        }

        int statusCode = upstreamResp.statusCode();
        InputStream upstreamStream = upstreamResp.body();
        if (statusCode < 200 || statusCode >= 300) {
            closeQuietly(upstreamStream);
            throw new ApiException(HttpStatus.BAD_GATEWAY, "AI_UPSTREAM_ERROR", "上游 AI 服务返回 HTTP " + statusCode);
        }

        MediaType contentType = stream
                ? MediaType.valueOf("text/event-stream;charset=UTF-8")
                : MediaType.APPLICATION_JSON;
        StreamingResponseBody body = out -> {
            try (InputStream in = upstreamStream) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    out.flush();
                }
            }
        };
        return ResponseEntity.ok()
                .contentType(contentType)
                .header("Cache-Control", "no-cache")
                .header("X-Accel-Buffering", "no")
                .body(body);
    }

    private void checkAndRecordHourlyLimit(long userId) {
        String key = "ai_hr:" + userId;
        long now = clock.millis();
        List<long[]> rows = jdbcTemplate.query(
                "SELECT attempts, window_start_ms FROM auth_attempts WHERE attempt_key = ?",
                (rs, rowNum) -> new long[]{rs.getInt("attempts"), rs.getLong("window_start_ms")},
                key
        );
        if (rows.isEmpty() || (now - rows.getFirst()[1]) >= ONE_HOUR_MS) {
            upsertAttempt(key, 1, now);
            return;
        }
        int current = (int) rows.getFirst()[0];
        if (current >= props.hourlyLimit()) {
            long remainSec = Math.max(1L, (ONE_HOUR_MS - (now - rows.getFirst()[1]) + 999L) / 1000L);
            throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "AI_RATE_LIMITED",
                    "AI 请求已达本小时上限，请 " + remainSec + " 秒后再试"
            );
        }
        upsertAttempt(key, current + 1, rows.getFirst()[1]);
    }

    private void upsertAttempt(String key, int attempts, long windowStartMs) {
        int updated = jdbcTemplate.update(
                "UPDATE auth_attempts SET attempts = ?, window_start_ms = ?, locked_until_ms = 0 WHERE attempt_key = ?",
                attempts, windowStartMs, key
        );
        if (updated == 0) {
            try {
                jdbcTemplate.update(
                        "INSERT INTO auth_attempts (attempt_key, attempts, window_start_ms, locked_until_ms) VALUES (?, ?, ?, 0)",
                        key, attempts, windowStartMs
                );
            } catch (DuplicateKeyException ignored) {
                jdbcTemplate.update(
                        "UPDATE auth_attempts SET attempts = ?, window_start_ms = ?, locked_until_ms = 0 WHERE attempt_key = ?",
                        attempts, windowStartMs, key
                );
            }
        }
    }

    private static void closeQuietly(InputStream in) {
        if (in == null) return;
        try {
            in.close();
        } catch (Exception ignored) {
            // ignore
        }
    }
}
