package com.readtrace.server.auth;

import com.readtrace.server.auth.AuthDtos.AuthTokenResponse;
import com.readtrace.server.auth.AuthDtos.SendOtpResponse;
import com.readtrace.server.auth.AuthDtos.UserInfo;
import com.readtrace.server.common.ApiException;
import com.readtrace.server.common.CryptoUtil;
import com.readtrace.server.config.AuthProperties;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Clock;
import java.util.List;
import java.util.Locale;

@Service
public class AuthService {

    private static final long ONE_DAY_MS = 24L * 3600L * 1000L;

    private final JdbcTemplate jdbcTemplate;
    private final AuthProperties authProperties;
    private final OtpMailSender otpMailSender;
    private final Clock clock;

    public AuthService(
            JdbcTemplate jdbcTemplate,
            AuthProperties authProperties,
            OtpMailSender otpMailSender,
            Clock clock
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.authProperties = authProperties;
        this.otpMailSender = otpMailSender;
        this.clock = clock;
    }

    @Transactional
    public SendOtpResponse sendOtp(String rawEmail, String rawPurpose) {
        String email = normalizeEmail(rawEmail);
        String purpose = normalizePurpose(rawPurpose);
        long now = clock.millis();

        // 60s 冷却校验
        List<Long> latestTimes = jdbcTemplate.query(
                "SELECT created_at_ms FROM otp_codes WHERE email = ? ORDER BY id DESC LIMIT 1",
                (rs, rowNum) -> rs.getLong("created_at_ms"),
                email
        );
        if (!latestTimes.isEmpty()) {
            long elapsedMs = now - latestTimes.getFirst();
            long cooldownMs = authProperties.otpCooldownSeconds() * 1000L;
            if (elapsedMs < cooldownMs) {
                long remainSec = (cooldownMs - elapsedMs + 999L) / 1000L;
                throw new ApiException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "OTP_COOLDOWN",
                        "请求过于频繁，请 " + remainSec + " 秒后再试"
                );
            }
        }

        // 每日上限校验
        Integer dailyCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM otp_codes WHERE email = ? AND created_at_ms >= ?",
                Integer.class,
                email,
                now - ONE_DAY_MS
        );
        if (dailyCount != null && dailyCount >= authProperties.otpDailyLimit()) {
            throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "OTP_DAILY_LIMIT",
                    "今日验证码发送次数已达上限"
            );
        }

        // 使该邮箱+用途下的历史未消费验证码失效
        jdbcTemplate.update(
                "UPDATE otp_codes SET consumed_at_ms = ? WHERE email = ? AND purpose = ? AND consumed_at_ms IS NULL",
                now, email, purpose
        );

        String code = CryptoUtil.randomDigits(6);
        String codeHash = hashOtp(email, purpose, code);
        long expiresAt = now + authProperties.otpTtlSeconds() * 1000L;

        jdbcTemplate.update(
                "INSERT INTO otp_codes (email, purpose, code_hash, failed_attempts, created_at_ms, expires_at_ms) VALUES (?, ?, ?, 0, ?, ?)",
                email, purpose, codeHash, now, expiresAt
        );

        otpMailSender.sendOtp(email, code, authProperties.otpTtlSeconds());
        return new SendOtpResponse(true, authProperties.otpCooldownSeconds(), authProperties.otpTtlSeconds());
    }

    /** 注意：错误尝试次数递增必须在抛 ApiException 时仍提交，避免暴力试码回滚重置 */
    @Transactional(noRollbackFor = ApiException.class)
    public AuthTokenResponse verifyOtp(String rawEmail, String code, String rawPurpose, String deviceName) {
        String email = normalizeEmail(rawEmail);
        String purpose = normalizePurpose(rawPurpose);
        long now = clock.millis();

        List<OtpRow> rows = jdbcTemplate.query(
                """
                SELECT id, code_hash, failed_attempts, expires_at_ms
                FROM otp_codes
                WHERE email = ? AND purpose = ? AND consumed_at_ms IS NULL
                ORDER BY id DESC LIMIT 1
                """,
                (rs, rowNum) -> new OtpRow(
                        rs.getLong("id"),
                        rs.getString("code_hash"),
                        rs.getInt("failed_attempts"),
                        rs.getLong("expires_at_ms")
                ),
                email, purpose
        );

        if (rows.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "OTP_NOT_FOUND", "请先获取验证码");
        }
        OtpRow otp = rows.getFirst();
        if (now > otp.expiresAtMs()) {
            jdbcTemplate.update("UPDATE otp_codes SET consumed_at_ms = ? WHERE id = ?", now, otp.id());
            throw new ApiException(HttpStatus.BAD_REQUEST, "OTP_EXPIRED", "验证码已过期，请重新获取");
        }
        if (otp.failedAttempts() >= authProperties.otpMaxAttempts()) {
            jdbcTemplate.update("UPDATE otp_codes SET consumed_at_ms = ? WHERE id = ?", now, otp.id());
            throw new ApiException(HttpStatus.BAD_REQUEST, "OTP_LOCKED", "验证码错误次数过多，请重新获取");
        }

        String candidateHash = hashOtp(email, purpose, code.trim());
        if (!CryptoUtil.constantTimeEquals(otp.codeHash(), candidateHash)) {
            int nextAttempts = otp.failedAttempts() + 1;
            if (nextAttempts >= authProperties.otpMaxAttempts()) {
                jdbcTemplate.update(
                        "UPDATE otp_codes SET failed_attempts = ?, consumed_at_ms = ? WHERE id = ?",
                        nextAttempts, now, otp.id()
                );
                throw new ApiException(HttpStatus.BAD_REQUEST, "OTP_LOCKED", "错误次数过多，请重新获取验证码");
            } else {
                jdbcTemplate.update(
                        "UPDATE otp_codes SET failed_attempts = ? WHERE id = ?",
                        nextAttempts, otp.id()
                );
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_OTP", "验证码不正确");
            }
        }

        // 验证码一次性消费
        jdbcTemplate.update("UPDATE otp_codes SET consumed_at_ms = ? WHERE id = ?", now, otp.id());

        UserInfo user = findOrCreateUser(email, now);
        return issueSessionTokens(user, deviceName, now);
    }

    @Transactional
    public AuthTokenResponse refresh(String rawRefreshToken) {
        long now = clock.millis();
        String refreshHash = CryptoUtil.sha256Hex(rawRefreshToken.trim());

        List<SessionLookup> rows = jdbcTemplate.query(
                """
                SELECT s.id AS session_id, s.user_id, s.device_name, s.refresh_expires_at_ms, s.revoked_at_ms,
                       u.email, u.created_at_ms AS user_created_at_ms
                FROM sessions s
                INNER JOIN users u ON s.user_id = u.id
                WHERE s.refresh_token_hash = ? AND u.deleted_at_ms IS NULL
                """,
                (rs, rowNum) -> new SessionLookup(
                        rs.getLong("session_id"),
                        rs.getLong("user_id"),
                        rs.getString("device_name"),
                        rs.getLong("refresh_expires_at_ms"),
                        rs.getObject("revoked_at_ms", Long.class),
                        rs.getString("email"),
                        rs.getLong("user_created_at_ms")
                ),
                refreshHash
        );

        if (rows.isEmpty()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "刷新令牌无效");
        }
        SessionLookup session = rows.getFirst();
        if (session.revokedAtMs() != null || now > session.refreshExpiresAtMs()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "REFRESH_TOKEN_EXPIRED", "刷新令牌已失效，请重新登录");
        }

        // 轮转：撤销旧会话并签发新令牌对
        jdbcTemplate.update("UPDATE sessions SET revoked_at_ms = ? WHERE id = ?", now, session.sessionId());
        UserInfo user = new UserInfo(session.userId(), session.email(), session.userCreatedAtMs());
        return issueSessionTokens(user, session.deviceName(), now);
    }

    @Transactional(readOnly = true)
    public AuthContext authenticateAccessToken(String accessToken) {
        long now = clock.millis();
        String accessHash = CryptoUtil.sha256Hex(accessToken);

        List<AuthRow> rows = jdbcTemplate.query(
                """
                SELECT s.id AS session_id, s.user_id, s.access_expires_at_ms, s.revoked_at_ms, u.email
                FROM sessions s
                INNER JOIN users u ON s.user_id = u.id
                WHERE s.access_token_hash = ? AND u.deleted_at_ms IS NULL
                """,
                (rs, rowNum) -> new AuthRow(
                        rs.getLong("session_id"),
                        rs.getLong("user_id"),
                        rs.getLong("access_expires_at_ms"),
                        rs.getObject("revoked_at_ms", Long.class),
                        rs.getString("email")
                ),
                accessHash
        );

        if (rows.isEmpty()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "登录令牌无效");
        }
        AuthRow row = rows.getFirst();
        if (row.revokedAtMs() != null || now > row.accessExpiresAtMs()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "TOKEN_EXPIRED", "登录已过期，请刷新令牌或重新登录");
        }
        return new AuthContext(row.userId(), row.sessionId(), row.email());
    }

    @Transactional
    public void logout(AuthContext ctx) {
        jdbcTemplate.update(
                "UPDATE sessions SET revoked_at_ms = ? WHERE id = ? AND user_id = ?",
                clock.millis(), ctx.sessionId(), ctx.userId()
        );
    }

    /** 个保法强制要求：彻底删除用户数据、会话、验证码及同步记录 */
    @Transactional
    public void deleteAccount(AuthContext ctx) {
        jdbcTemplate.update("DELETE FROM sync_records WHERE user_id = ?", ctx.userId());
        jdbcTemplate.update("DELETE FROM sessions WHERE user_id = ?", ctx.userId());
        jdbcTemplate.update("DELETE FROM otp_codes WHERE email = ?", ctx.email());
        jdbcTemplate.update("DELETE FROM users WHERE id = ?", ctx.userId());
    }

    private UserInfo findOrCreateUser(String email, long now) {
        List<UserInfo> existing = jdbcTemplate.query(
                "SELECT id, email, created_at_ms FROM users WHERE email = ?",
                (rs, rowNum) -> new UserInfo(
                        rs.getLong("id"),
                        rs.getString("email"),
                        rs.getLong("created_at_ms")
                ),
                email
        );
        if (!existing.isEmpty()) {
            return existing.getFirst();
        }
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO users (email, sync_seq, created_at_ms) VALUES (?, 0, ?)",
                    Statement.RETURN_GENERATED_KEYS
            );
            ps.setString(1, email);
            ps.setLong(2, now);
            return ps;
        }, keyHolder);
        long userId = keyHolder.getKey().longValue();
        return new UserInfo(userId, email, now);
    }

    private AuthTokenResponse issueSessionTokens(UserInfo user, String deviceName, long now) {
        String accessToken = CryptoUtil.randomTokenBase64Url(32);
        String refreshToken = CryptoUtil.randomTokenBase64Url(48);
        String accessHash = CryptoUtil.sha256Hex(accessToken);
        String refreshHash = CryptoUtil.sha256Hex(refreshToken);

        long accessExpiresAt = now + authProperties.accessTokenTtlSeconds() * 1000L;
        long refreshExpiresAt = now + authProperties.refreshTokenTtlSeconds() * 1000L;
        String safeDevice = deviceName == null ? null : deviceName.trim();
        if (safeDevice != null && safeDevice.length() > 128) {
            safeDevice = safeDevice.substring(0, 128);
        }

        jdbcTemplate.update(
                """
                INSERT INTO sessions (
                    user_id, access_token_hash, refresh_token_hash, device_name,
                    access_expires_at_ms, refresh_expires_at_ms, created_at_ms
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                user.id(), accessHash, refreshHash, safeDevice, accessExpiresAt, refreshExpiresAt, now
        );

        return new AuthTokenResponse(
                accessToken,
                refreshToken,
                authProperties.accessTokenTtlSeconds(),
                authProperties.refreshTokenTtlSeconds(),
                user
        );
    }

    private String normalizeEmail(String raw) {
        return raw.trim().toLowerCase(Locale.ROOT);
    }

    private String normalizePurpose(String raw) {
        if (raw == null || raw.isBlank()) return "login";
        return raw.trim().toLowerCase(Locale.ROOT);
    }

    private String hashOtp(String email, String purpose, String code) {
        return CryptoUtil.sha256Hex(email + ":" + purpose + ":" + code);
    }

    private record OtpRow(long id, String codeHash, int failedAttempts, long expiresAtMs) {}

    private record SessionLookup(
            long sessionId,
            long userId,
            String deviceName,
            long refreshExpiresAtMs,
            Long revokedAtMs,
            String email,
            long userCreatedAtMs
    ) {}

    private record AuthRow(
            long sessionId,
            long userId,
            long accessExpiresAtMs,
            Long revokedAtMs,
            String email
    ) {}
}
