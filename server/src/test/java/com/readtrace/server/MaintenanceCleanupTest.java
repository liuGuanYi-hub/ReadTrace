package com.readtrace.server;

import com.readtrace.server.maintenance.MaintenanceCleanupService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class MaintenanceCleanupTest {

    @Autowired
    private MaintenanceCleanupService cleanupService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Clock clock;

    @Test
    void cleanupRemovesExpiredOtpsSessionsAndOldTombstonesWhileKeepingLiveRecords() {
        long now = clock.millis();
        long fortyDaysAgo = now - 40L * 24L * 3600L * 1000L;
        long twoDaysAgo = now - 2L * 24L * 3600L * 1000L;

        jdbcTemplate.update("DELETE FROM sync_records");
        jdbcTemplate.update("DELETE FROM sessions");
        jdbcTemplate.update("DELETE FROM otp_codes");
        jdbcTemplate.update("DELETE FROM auth_attempts");
        jdbcTemplate.update("DELETE FROM users");

        jdbcTemplate.update(
                "INSERT INTO users (id, email, sync_seq, created_at_ms) VALUES (1, 'clean@example.com', 2, ?)",
                fortyDaysAgo
        );
        // 过期验证码 & 未过期验证码
        jdbcTemplate.update(
                "INSERT INTO otp_codes (email, purpose, code_hash, failed_attempts, created_at_ms, expires_at_ms) VALUES ('clean@example.com', 'login', 'h1', 0, ?, ?)",
                twoDaysAgo, twoDaysAgo + 300_000L
        );
        jdbcTemplate.update(
                "INSERT INTO otp_codes (email, purpose, code_hash, failed_attempts, created_at_ms, expires_at_ms) VALUES ('clean@example.com', 'login', 'h2', 0, ?, ?)",
                now, now + 300_000L
        );
        // 已撤销且超 24h 的会话 & 活跃会话
        jdbcTemplate.update(
                "INSERT INTO sessions (user_id, access_token_hash, refresh_token_hash, access_expires_at_ms, refresh_expires_at_ms, created_at_ms, revoked_at_ms) VALUES (1, 'a1', 'r1', ?, ?, ?, ?)",
                now + 100_000L, now + 1_000_000L, twoDaysAgo, twoDaysAgo
        );
        jdbcTemplate.update(
                "INSERT INTO sessions (user_id, access_token_hash, refresh_token_hash, access_expires_at_ms, refresh_expires_at_ms, created_at_ms) VALUES (1, 'a2', 'r2', ?, ?, ?)",
                now + 100_000L, now + 1_000_000L, now
        );
        // 40 天前墓碑 & 存活记录
        jdbcTemplate.update(
                "INSERT INTO sync_records (user_id, entity_type, sync_id, payload_json, rev, seq, updated_at_ms, deleted_at_ms) VALUES (1, 'books', 'old-tomb', '{}', 2, 1, ?, ?)",
                fortyDaysAgo, fortyDaysAgo
        );
        jdbcTemplate.update(
                "INSERT INTO sync_records (user_id, entity_type, sync_id, payload_json, rev, seq, updated_at_ms, deleted_at_ms) VALUES (1, 'books', 'live-book', '{}', 1, 2, ?, NULL)",
                now
        );
        // 过期与活跃的限流记录
        jdbcTemplate.update(
                "INSERT INTO auth_attempts (attempt_key, attempts, window_start_ms, locked_until_ms) VALUES ('ip_otp:old', 3, ?, 0)",
                twoDaysAgo
        );
        jdbcTemplate.update(
                "INSERT INTO auth_attempts (attempt_key, attempts, window_start_ms, locked_until_ms) VALUES ('ip_otp:active', 1, ?, 0)",
                now
        );

        var report = cleanupService.cleanupExpiredData();
        assertThat(report.deletedOtps()).isEqualTo(1);
        assertThat(report.deletedSessions()).isEqualTo(1);
        assertThat(report.deletedTombstones()).isEqualTo(1);
        assertThat(report.deletedAttempts()).isEqualTo(1);

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM otp_codes", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM sessions", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM auth_attempts", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM sync_records WHERE sync_id = 'live-book'", Integer.class)).isEqualTo(1);
    }
}
