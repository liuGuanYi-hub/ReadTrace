package com.readtrace.server.maintenance;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;

/**
 * 定时数据卫生任务：
 * 1. 清理过期或已消费的验证码记录；
 * 2. 清理已撤销或过期的会话令牌；
 * 3. 清理超过保留期（默认 30 天）的同步墓碑记录。
 */
@Service
public class MaintenanceCleanupService {

    private static final Logger log = LoggerFactory.getLogger(MaintenanceCleanupService.class);
    private static final long ONE_DAY_MS = 24L * 3600L * 1000L;

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;
    private final long tombstoneRetentionDays;
    private final int maxSnapshotsPerUser;

    public MaintenanceCleanupService(
            JdbcTemplate jdbcTemplate,
            Clock clock,
            @Value("${readtrace.sync.tombstone-retention-days:30}") long tombstoneRetentionDays,
            @Value("${readtrace.sync.max-snapshots-per-user:10}") int maxSnapshotsPerUser
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
        this.tombstoneRetentionDays = Math.max(1L, tombstoneRetentionDays);
        this.maxSnapshotsPerUser = Math.max(1, maxSnapshotsPerUser);
    }

    public record CleanupReport(
            int deletedOtps,
            int deletedSessions,
            int deletedTombstones,
            int deletedAttempts,
            int deletedSnapshots
    ) {}

    @Scheduled(cron = "${readtrace.maintenance.cleanup-cron:0 30 3 * * *}")
    public void runScheduledCleanup() {
        CleanupReport report = cleanupExpiredData();
        log.info(
                "Maintenance cleanup done: otps={}, sessions={}, tombstones={}, attempts={}, snapshots={}",
                report.deletedOtps(), report.deletedSessions(), report.deletedTombstones(),
                report.deletedAttempts(), report.deletedSnapshots()
        );
    }

    @Transactional
    public CleanupReport cleanupExpiredData() {
        long now = clock.millis();
        long otpCutoff = now - ONE_DAY_MS;
        long tombstoneCutoff = now - tombstoneRetentionDays * ONE_DAY_MS;

        int deletedOtps = jdbcTemplate.update(
                "DELETE FROM otp_codes WHERE expires_at_ms < ? OR (consumed_at_ms IS NOT NULL AND consumed_at_ms < ?)",
                now, otpCutoff
        );
        int deletedSessions = jdbcTemplate.update(
                "DELETE FROM sessions WHERE refresh_expires_at_ms < ? OR (revoked_at_ms IS NOT NULL AND revoked_at_ms < ?)",
                now, otpCutoff
        );
        int deletedTombstones = jdbcTemplate.update(
                "DELETE FROM sync_records WHERE deleted_at_ms IS NOT NULL AND deleted_at_ms < ?",
                tombstoneCutoff
        );
        int deletedAttempts = jdbcTemplate.update(
                "DELETE FROM auth_attempts WHERE window_start_ms < ? AND locked_until_ms < ?",
                otpCutoff, now
        );
        int deletedSnapshots = pruneOverflowSnapshots(maxSnapshotsPerUser);
        return new CleanupReport(deletedOtps, deletedSessions, deletedTombstones, deletedAttempts, deletedSnapshots);
    }

    public int pruneOverflowSnapshots(int maxPerUser) {
        List<Long> userIds = jdbcTemplate.query(
                "SELECT DISTINCT user_id FROM sync_snapshots",
                (rs, rowNum) -> rs.getLong("user_id")
        );
        int deleted = 0;
        for (Long userId : userIds) {
            deleted += pruneUserSnapshots(userId, maxPerUser);
        }
        return deleted;
    }

    public int pruneUserSnapshots(long userId, int maxPerUser) {
        List<Long> ids = jdbcTemplate.query(
                "SELECT id FROM sync_snapshots WHERE user_id = ? ORDER BY created_at_ms DESC, id DESC",
                (rs, rowNum) -> rs.getLong("id"),
                userId
        );
        if (ids.size() <= maxPerUser) {
            return 0;
        }
        int deleted = 0;
        for (int i = maxPerUser; i < ids.size(); i++) {
            deleted += jdbcTemplate.update("DELETE FROM sync_snapshots WHERE id = ? AND user_id = ?", ids.get(i), userId);
        }
        return deleted;
    }
}
