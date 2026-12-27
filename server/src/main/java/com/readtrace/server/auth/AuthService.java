package com.readtrace.server.auth;

import com.readtrace.server.auth.AuthDtos.AuthTokenResponse;
import com.readtrace.server.auth.AuthDtos.SendOtpResponse;
import com.readtrace.server.auth.AuthDtos.SessionInfo;
import com.readtrace.server.auth.AuthDtos.SessionListResponse;
import com.readtrace.server.auth.AuthDtos.UserInfo;
import com.readtrace.server.common.ApiException;
import com.readtrace.server.common.CryptoUtil;
import com.readtrace.server.config.AuthProperties;
import org.springframework.dao.DuplicateKeyException;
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
import java.util.regex.Pattern;

@Service
public class AuthService {

    private static final long ONE_DAY_MS = 24L * 3600L * 1000L;
    private static final long ONE_HOUR_MS = 3600L * 1000L;
    private static final long FIFTEEN_MIN_MS = 15L * 60L * 1000L;
    private static final int OTP_IP_HOURLY_LIMIT = 30;
    private static final int REGISTER_IP_HOURLY_LIMIT = 20;
    private static final int PASSWORD_IP_WINDOW_LIMIT = 60;
    private static final Pattern SAFE_AVATAR_KEY = Pattern.compile("^[a-zA-Z0-9_-]{1,64}$");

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

    @Transactional(noRollbackFor = ApiException.class)
    public SendOtpResponse sendOtp(String rawEmail, String rawPurpose) {
        return sendOtp(rawEmail, rawPurpose, null);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public SendOtpResponse sendOtp(String rawEmail, String rawPurpose, String clientIp) {
        String email = normalizeEmail(rawEmail);
        String purpose = normalizePurpose(rawPurpose);
        long now = clock.millis();
        checkAndRecordIpLimit("ip_otp:" + normalizeIp(clientIp), OTP_IP_HOURLY_LIMIT, ONE_HOUR_MS, now);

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

    @Transactional(noRollbackFor = ApiException.class)
    public AuthTokenResponse registerWithPassword(
            String rawEmail,
            String rawPassword,
            String rawInviteCode,
            String rawNickname,
            String deviceName
    ) {
        return registerWithPassword(rawEmail, rawPassword, rawInviteCode, rawNickname, deviceName, null);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public AuthTokenResponse registerWithPassword(
            String rawEmail,
            String rawPassword,
            String rawInviteCode,
            String rawNickname,
            String deviceName,
            String clientIp
    ) {
        long ipNow = clock.millis();
        checkAndRecordIpLimit("ip_reg:" + normalizeIp(clientIp), REGISTER_IP_HOURLY_LIMIT, ONE_HOUR_MS, ipNow);
        String configuredInvite = authProperties.inviteCode();
        if (configuredInvite == null || configuredInvite.isBlank()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "INVITE_DISABLED", "服务端暂未开启邀请码注册，请使用邮箱验证码登录");
        }
        if (!CryptoUtil.constantTimeEquals(configuredInvite, rawInviteCode == null ? "" : rawInviteCode.trim())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "INVALID_INVITE_CODE", "邀请码不正确");
        }

        String email = normalizeEmail(rawEmail);
        String password = validatePassword(rawPassword);
        String nickname = normalizeOptionalText(rawNickname, 64);
        long now = clock.millis();

        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users WHERE email = ?",
                Integer.class,
                email
        );
        if (count != null && count > 0) {
            throw new ApiException(HttpStatus.CONFLICT, "EMAIL_EXISTS", "该邮箱已注册，请直接登录");
        }

        String passwordHash = CryptoUtil.hashPassword(password);
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    """
                    INSERT INTO users (email, nickname, password_hash, profile_updated_at_ms, sync_seq, created_at_ms)
                    VALUES (?, ?, ?, ?, 0, ?)
                    """,
                    Statement.RETURN_GENERATED_KEYS
            );
            ps.setString(1, email);
            ps.setString(2, nickname);
            ps.setString(3, passwordHash);
            ps.setLong(4, now);
            ps.setLong(5, now);
            return ps;
        }, keyHolder);

        long userId = keyHolder.getKey().longValue();
        UserInfo user = new UserInfo(userId, email, now, nickname, null, null, true, now, null);
        return issueSessionTokens(user, deviceName, now);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public AuthTokenResponse loginWithPassword(String rawEmail, String rawPassword, String deviceName) {
        return loginWithPassword(rawEmail, rawPassword, deviceName, null);
    }

    /** 注意：错误尝试次数写入 auth_attempts 表，须在抛 ApiException 时保留提交防止暴力爆破回滚 */
    @Transactional(noRollbackFor = ApiException.class)
    public AuthTokenResponse loginWithPassword(
            String rawEmail,
            String rawPassword,
            String deviceName,
            String clientIp
    ) {
        String email = normalizeEmail(rawEmail);
        long now = clock.millis();
        checkAndRecordIpLimit("ip_pw:" + normalizeIp(clientIp), PASSWORD_IP_WINDOW_LIMIT, FIFTEEN_MIN_MS, now);
        checkPasswordLockout(email, now);

        List<UserAuthRow> rows = jdbcTemplate.query(
                """
                SELECT u.id, u.email, u.created_at_ms, u.nickname, u.avatar_key, u.bio,
                       u.password_hash, u.profile_updated_at_ms, ua.updated_at_ms AS avatar_updated_at_ms
                FROM users u
                LEFT JOIN user_avatars ua ON ua.user_id = u.id
                WHERE u.email = ? AND u.deleted_at_ms IS NULL
                """,
                (rs, rowNum) -> mapUserAuthRow(rs),
                email
        );

        boolean matched = false;
        UserAuthRow found = rows.isEmpty() ? null : rows.getFirst();
        if (found != null && found.passwordHash() != null && !found.passwordHash().isBlank()) {
            matched = CryptoUtil.verifyPassword(rawPassword, found.passwordHash());
        }

        if (!matched) {
            recordPasswordFailure(email, now);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "邮箱或密码不正确");
        }

        clearAttemptKey(pwAttemptKey(email));
        return issueSessionTokens(found.toUserInfo(), deviceName, now);
    }

    @Transactional
    public void setPassword(AuthContext ctx, String currentPassword, String rawNewPassword) {
        String newPassword = validatePassword(rawNewPassword);
        String existingHash = jdbcTemplate.queryForObject(
                "SELECT password_hash FROM users WHERE id = ? AND deleted_at_ms IS NULL",
                String.class,
                ctx.userId()
        );
        if (existingHash != null && !existingHash.isBlank()) {
            if (currentPassword == null || !CryptoUtil.verifyPassword(currentPassword, existingHash)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CURRENT_PASSWORD", "当前密码不正确");
            }
        }
        String nextHash = CryptoUtil.hashPassword(newPassword);
        jdbcTemplate.update("UPDATE users SET password_hash = ? WHERE id = ?", nextHash, ctx.userId());
        clearAttemptKey(pwAttemptKey(ctx.email()));
    }

    @Transactional(readOnly = true)
    public UserInfo getProfile(AuthContext ctx) {
        return loadUserInfo(ctx.userId());
    }

    @Transactional
    public UserInfo updateProfile(AuthContext ctx, String rawNickname, String rawAvatarKey, String rawBio) {
        String nickname = normalizeOptionalText(rawNickname, 64);
        String bio = normalizeOptionalText(rawBio, 280);
        String avatarKey = normalizeOptionalText(rawAvatarKey, 64);
        if (avatarKey != null && !SAFE_AVATAR_KEY.matcher(avatarKey).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_AVATAR_KEY", "头像标识格式不正确");
        }
        long now = clock.millis();
        jdbcTemplate.update(
                """
                UPDATE users
                SET nickname = ?, avatar_key = ?, bio = ?, profile_updated_at_ms = ?
                WHERE id = ? AND deleted_at_ms IS NULL
                """,
                nickname, avatarKey, bio, now, ctx.userId()
        );
        return loadUserInfo(ctx.userId());
    }

    @Transactional(readOnly = true)
    public SessionListResponse listActiveSessions(AuthContext ctx) {
        long now = clock.millis();
        List<SessionInfo> sessions = jdbcTemplate.query(
                """
                SELECT id, device_name, created_at_ms, refresh_expires_at_ms
                FROM sessions
                WHERE user_id = ? AND revoked_at_ms IS NULL AND refresh_expires_at_ms > ?
                ORDER BY created_at_ms DESC, id DESC
                """,
                (rs, rowNum) -> new SessionInfo(
                        rs.getLong("id"),
                        rs.getString("device_name"),
                        rs.getLong("created_at_ms"),
                        rs.getLong("refresh_expires_at_ms"),
                        rs.getLong("id") == ctx.sessionId()
                ),
                ctx.userId(), now
        );
        return new SessionListResponse(sessions);
    }

    @Transactional
    public void revokeSession(AuthContext ctx, long sessionId) {
        int updated = jdbcTemplate.update(
                "UPDATE sessions SET revoked_at_ms = ? WHERE id = ? AND user_id = ? AND revoked_at_ms IS NULL",
                clock.millis(), sessionId, ctx.userId()
        );
        if (updated == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "设备会话不存在或已下线");
        }
    }

    @Transactional
    public AuthTokenResponse refresh(String rawRefreshToken) {
        long now = clock.millis();
        String refreshHash = CryptoUtil.sha256Hex(rawRefreshToken.trim());

        List<SessionLookup> rows = jdbcTemplate.query(
                """
                SELECT s.id AS session_id, s.user_id, s.device_name, s.refresh_expires_at_ms, s.revoked_at_ms,
                       u.email, u.created_at_ms AS user_created_at_ms,
                       u.nickname, u.avatar_key, u.bio, u.password_hash, u.profile_updated_at_ms,
                       ua.updated_at_ms AS avatar_updated_at_ms
                FROM sessions s
                INNER JOIN users u ON s.user_id = u.id
                LEFT JOIN user_avatars ua ON ua.user_id = u.id
                WHERE s.refresh_token_hash = ? AND u.deleted_at_ms IS NULL
                """,
                (rs, rowNum) -> new SessionLookup(
                        rs.getLong("session_id"),
                        rs.getLong("user_id"),
                        rs.getString("device_name"),
                        rs.getLong("refresh_expires_at_ms"),
                        rs.getObject("revoked_at_ms", Long.class),
                        rs.getString("email"),
                        rs.getLong("user_created_at_ms"),
                        rs.getString("nickname"),
                        rs.getString("avatar_key"),
                        rs.getString("bio"),
                        hasText(rs.getString("password_hash")),
                        rs.getObject("profile_updated_at_ms", Long.class),
                        rs.getObject("avatar_updated_at_ms", Long.class)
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
        UserInfo user = new UserInfo(
                session.userId(),
                session.email(),
                session.userCreatedAtMs(),
                session.nickname(),
                session.avatarKey(),
                session.bio(),
                session.hasPassword(),
                session.profileUpdatedAtEpochMs(),
                session.avatarUpdatedAtEpochMs()
        );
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
        jdbcTemplate.update("DELETE FROM share_links WHERE user_id = ?", ctx.userId());
        jdbcTemplate.update("DELETE FROM user_book_covers WHERE user_id = ?", ctx.userId());
        jdbcTemplate.update("DELETE FROM user_avatars WHERE user_id = ?", ctx.userId());
        jdbcTemplate.update("DELETE FROM sync_snapshots WHERE user_id = ?", ctx.userId());
        jdbcTemplate.update("DELETE FROM sync_records WHERE user_id = ?", ctx.userId());
        jdbcTemplate.update("DELETE FROM sessions WHERE user_id = ?", ctx.userId());
        jdbcTemplate.update("DELETE FROM otp_codes WHERE email = ?", ctx.email());
        jdbcTemplate.update("DELETE FROM users WHERE id = ?", ctx.userId());
        clearAttemptKey(pwAttemptKey(ctx.email()));
    }

    private UserInfo loadUserInfo(long userId) {
        List<UserAuthRow> rows = jdbcTemplate.query(
                """
                SELECT u.id, u.email, u.created_at_ms, u.nickname, u.avatar_key, u.bio,
                       u.password_hash, u.profile_updated_at_ms, ua.updated_at_ms AS avatar_updated_at_ms
                FROM users u
                LEFT JOIN user_avatars ua ON ua.user_id = u.id
                WHERE u.id = ? AND u.deleted_at_ms IS NULL
                """,
                (rs, rowNum) -> mapUserAuthRow(rs),
                userId
        );
        if (rows.isEmpty()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "USER_NOT_FOUND", "账号不存在或已注销");
        }
        return rows.getFirst().toUserInfo();
    }

    private UserInfo findOrCreateUser(String email, long now) {
        List<UserAuthRow> existing = jdbcTemplate.query(
                """
                SELECT u.id, u.email, u.created_at_ms, u.nickname, u.avatar_key, u.bio,
                       u.password_hash, u.profile_updated_at_ms, ua.updated_at_ms AS avatar_updated_at_ms
                FROM users u
                LEFT JOIN user_avatars ua ON ua.user_id = u.id
                WHERE u.email = ?
                """,
                (rs, rowNum) -> mapUserAuthRow(rs),
                email
        );
        if (!existing.isEmpty()) {
            return existing.getFirst().toUserInfo();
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
        return new UserInfo(userId, email, now, null, null, null, false, null, null);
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

    private void checkPasswordLockout(String email, long now) {
        String key = pwAttemptKey(email);
        AttemptRow state = loadAttempt(key);
        if (state == null) return;
        if (state.lockedUntilMs() > now) {
            long remainSec = (state.lockedUntilMs() - now + 999L) / 1000L;
            throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "PASSWORD_LOCKED",
                    "密码错误次数过多，请 " + remainSec + " 秒后再试"
            );
        }
        if (state.lockedUntilMs() > 0L && state.lockedUntilMs() <= now) {
            clearAttemptKey(key);
        }
    }

    private void recordPasswordFailure(String email, long now) {
        String key = pwAttemptKey(email);
        AttemptRow prev = loadAttempt(key);
        boolean expired = prev == null || (prev.lockedUntilMs() > 0L && prev.lockedUntilMs() <= now)
                || (now - prev.windowStartMs() > authProperties.passwordLockoutSeconds() * 1000L);
        int nextCount = expired ? 1 : prev.attempts() + 1;
        long windowStart = expired ? now : prev.windowStartMs();
        long lockUntil = nextCount >= authProperties.passwordMaxAttempts()
                ? now + authProperties.passwordLockoutSeconds() * 1000L
                : 0L;
        upsertAttempt(key, nextCount, windowStart, lockUntil);
    }

    private void checkAndRecordIpLimit(String key, int maxRequests, long windowMs, long now) {
        if (key.endsWith(":none")) return;
        AttemptRow prev = loadAttempt(key);
        if (prev == null || (now - prev.windowStartMs()) >= windowMs) {
            upsertAttempt(key, 1, now, 0L);
            return;
        }
        if (prev.attempts() >= maxRequests) {
            long remainSec = Math.max(1L, (windowMs - (now - prev.windowStartMs()) + 999L) / 1000L);
            throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "RATE_LIMITED",
                    "请求过于频繁，请 " + remainSec + " 秒后再试"
            );
        }
        upsertAttempt(key, prev.attempts() + 1, prev.windowStartMs(), 0L);
    }

    private AttemptRow loadAttempt(String key) {
        List<AttemptRow> rows = jdbcTemplate.query(
                "SELECT attempts, window_start_ms, locked_until_ms FROM auth_attempts WHERE attempt_key = ?",
                (rs, rowNum) -> new AttemptRow(
                        rs.getInt("attempts"),
                        rs.getLong("window_start_ms"),
                        rs.getLong("locked_until_ms")
                ),
                key
        );
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private void upsertAttempt(String key, int attempts, long windowStartMs, long lockedUntilMs) {
        int updated = jdbcTemplate.update(
                "UPDATE auth_attempts SET attempts = ?, window_start_ms = ?, locked_until_ms = ? WHERE attempt_key = ?",
                attempts, windowStartMs, lockedUntilMs, key
        );
        if (updated == 0) {
            try {
                jdbcTemplate.update(
                        "INSERT INTO auth_attempts (attempt_key, attempts, window_start_ms, locked_until_ms) VALUES (?, ?, ?, ?)",
                        key, attempts, windowStartMs, lockedUntilMs
                );
            } catch (DuplicateKeyException ignored) {
                jdbcTemplate.update(
                        "UPDATE auth_attempts SET attempts = ?, window_start_ms = ?, locked_until_ms = ? WHERE attempt_key = ?",
                        attempts, windowStartMs, lockedUntilMs, key
                );
            }
        }
    }

    private void clearAttemptKey(String key) {
        jdbcTemplate.update("DELETE FROM auth_attempts WHERE attempt_key = ?", key);
    }

    private String pwAttemptKey(String email) {
        return "pw:" + CryptoUtil.sha256Hex(email).substring(0, 32);
    }

    private String normalizeIp(String rawIp) {
        if (rawIp == null || rawIp.isBlank()) return "none";
        String first = rawIp.split(",")[0].trim();
        if (first.isEmpty()) return "none";
        return CryptoUtil.sha256Hex(first).substring(0, 24);
    }

    private String validatePassword(String rawPassword) {
        if (rawPassword == null || rawPassword.length() < 8 || rawPassword.length() > 128) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "WEAK_PASSWORD", "密码长度须在 8 到 128 位之间");
        }
        return rawPassword;
    }

    private String normalizeOptionalText(String raw, int maxLen) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return null;
        return trimmed.length() > maxLen ? trimmed.substring(0, maxLen) : trimmed;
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

    private static boolean hasText(String s) {
        return s != null && !s.isBlank();
    }

    private static UserAuthRow mapUserAuthRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new UserAuthRow(
                rs.getLong("id"),
                rs.getString("email"),
                rs.getLong("created_at_ms"),
                rs.getString("nickname"),
                rs.getString("avatar_key"),
                rs.getString("bio"),
                rs.getString("password_hash"),
                rs.getObject("profile_updated_at_ms", Long.class),
                rs.getObject("avatar_updated_at_ms", Long.class)
        );
    }

    private record OtpRow(long id, String codeHash, int failedAttempts, long expiresAtMs) {}

    private record AttemptRow(int attempts, long windowStartMs, long lockedUntilMs) {}

    private record UserAuthRow(
            long id,
            String email,
            long createdAtEpochMs,
            String nickname,
            String avatarKey,
            String bio,
            String passwordHash,
            Long profileUpdatedAtEpochMs,
            Long avatarUpdatedAtEpochMs
    ) {
        UserInfo toUserInfo() {
            return new UserInfo(
                    id, email, createdAtEpochMs, nickname, avatarKey, bio, hasText(passwordHash),
                    profileUpdatedAtEpochMs, avatarUpdatedAtEpochMs
            );
        }
    }

    private record SessionLookup(
            long sessionId,
            long userId,
            String deviceName,
            long refreshExpiresAtMs,
            Long revokedAtMs,
            String email,
            long userCreatedAtMs,
            String nickname,
            String avatarKey,
            String bio,
            boolean hasPassword,
            Long profileUpdatedAtEpochMs,
            Long avatarUpdatedAtEpochMs
    ) {}

    private record AuthRow(
            long sessionId,
            long userId,
            long accessExpiresAtMs,
            Long revokedAtMs,
            String email
    ) {}
}
