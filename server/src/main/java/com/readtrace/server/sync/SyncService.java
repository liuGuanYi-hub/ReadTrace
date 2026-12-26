package com.readtrace.server.sync;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.readtrace.server.common.ApiException;
import com.readtrace.server.config.SyncProperties;
import com.readtrace.server.sync.SyncDtos.EntityStatDto;
import com.readtrace.server.sync.SyncDtos.PullResponse;
import com.readtrace.server.sync.SyncDtos.PushChangeItem;
import com.readtrace.server.sync.SyncDtos.PushConflictDto;
import com.readtrace.server.sync.SyncDtos.PushRequest;
import com.readtrace.server.sync.SyncDtos.PushResponse;
import com.readtrace.server.sync.SyncDtos.SyncRecordDto;
import com.readtrace.server.sync.SyncDtos.SyncStatsResponse;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class SyncService {

    private final JdbcTemplate jdbcTemplate;
    private final SyncProperties syncProperties;
    private final ObjectMapper objectMapper;
    private final SyncEventBus eventBus;
    private final Clock clock;

    public SyncService(
            JdbcTemplate jdbcTemplate,
            SyncProperties syncProperties,
            ObjectMapper objectMapper,
            SyncEventBus eventBus,
            Clock clock
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.syncProperties = syncProperties;
        this.objectMapper = objectMapper;
        this.eventBus = eventBus;
        this.clock = clock;
    }

    @Transactional
    public PushResponse push(long userId, PushRequest request) {
        List<PushChangeItem> changes = request.changes();
        if (changes.size() > syncProperties.maxPushBatch()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "BATCH_TOO_LARGE",
                    "单批推送最多支持 " + syncProperties.maxPushBatch() + " 条变更"
            );
        }

        // 锁定用户行，保证同账号并发推送的 seq 单调递增且无竞态覆盖
        Long currentSeqObj = jdbcTemplate.queryForObject(
                "SELECT sync_seq FROM users WHERE id = ? FOR UPDATE",
                Long.class,
                userId
        );
        if (currentSeqObj == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "USER_NOT_FOUND", "账号不存在或已注销");
        }
        long currentSeq = currentSeqObj;
        long initialSeq = currentSeq;

        List<SyncRecordDto> accepted = new ArrayList<>();
        List<PushConflictDto> conflicts = new ArrayList<>();

        for (PushChangeItem change : changes) {
            String entityType = change.entityType().trim();
            if (!SyncProperties.ALLOWED_ENTITY_TYPES.contains(entityType)) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST,
                        "INVALID_ENTITY_TYPE",
                        "不支持的同步实体类型：" + entityType
                );
            }
            String syncId = change.syncId().trim();
            JsonNode payloadNode = change.payload() == null ? objectMapper.createObjectNode() : change.payload();
            String payloadJson = writeJson(payloadNode);
            int payloadBytes = payloadJson.getBytes(StandardCharsets.UTF_8).length;
            if (payloadBytes > syncProperties.maxPayloadBytes()) {
                throw new ApiException(
                        HttpStatus.PAYLOAD_TOO_LARGE,
                        "PAYLOAD_TOO_LARGE",
                        "单条记录 payload 超过上限（" + syncProperties.maxPayloadBytes() + " 字节）"
                );
            }

            List<SyncRecordDto> existingList = jdbcTemplate.query(
                    """
                    SELECT entity_type, sync_id, payload_json, rev, seq, updated_at_ms, deleted_at_ms
                    FROM sync_records
                    WHERE user_id = ? AND entity_type = ? AND sync_id = ?
                    """,
                    (rs, rowNum) -> new SyncRecordDto(
                            rs.getString("entity_type"),
                            rs.getString("sync_id"),
                            rs.getLong("rev"),
                            rs.getLong("seq"),
                            rs.getLong("updated_at_ms"),
                            rs.getObject("deleted_at_ms", Long.class),
                            readJson(rs.getString("payload_json"))
                    ),
                    userId, entityType, syncId
            );

            if (existingList.isEmpty()) {
                currentSeq++;
                long rev = 1L;
                jdbcTemplate.update(
                        """
                        INSERT INTO sync_records (user_id, entity_type, sync_id, payload_json, rev, seq, updated_at_ms, deleted_at_ms)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                        userId, entityType, syncId, payloadJson, rev, currentSeq,
                        change.updatedAtEpochMs(), change.deletedAtEpochMs()
                );
                accepted.add(new SyncRecordDto(
                        entityType, syncId, rev, currentSeq,
                        change.updatedAtEpochMs(), change.deletedAtEpochMs(), payloadNode
                ));
            } else {
                SyncRecordDto existing = existingList.getFirst();
                if (change.baseRev() == existing.rev()) {
                    boolean sameContent = change.updatedAtEpochMs() == existing.updatedAtEpochMs()
                            && Objects.equals(change.deletedAtEpochMs(), existing.deletedAtEpochMs())
                            && Objects.equals(payloadNode, existing.payload());
                    if (sameContent) {
                        // 幂等重推：不升 rev/seq
                        accepted.add(existing);
                    } else {
                        currentSeq++;
                        long nextRev = existing.rev() + 1L;
                        jdbcTemplate.update(
                                """
                                UPDATE sync_records
                                SET payload_json = ?, rev = ?, seq = ?, updated_at_ms = ?, deleted_at_ms = ?
                                WHERE user_id = ? AND entity_type = ? AND sync_id = ?
                                """,
                                payloadJson, nextRev, currentSeq, change.updatedAtEpochMs(), change.deletedAtEpochMs(),
                                userId, entityType, syncId
                        );
                        accepted.add(new SyncRecordDto(
                                entityType, syncId, nextRev, currentSeq,
                                change.updatedAtEpochMs(), change.deletedAtEpochMs(), payloadNode
                        ));
                    }
                } else {
                    conflicts.add(new PushConflictDto("REV_MISMATCH", existing));
                }
            }
        }

        if (currentSeq != initialSeq) {
            jdbcTemplate.update("UPDATE users SET sync_seq = ? WHERE id = ?", currentSeq, userId);
            eventBus.publishAfterCommit(userId, currentSeq, "push", clock.millis());
        }

        return new PushResponse(accepted, conflicts, currentSeq);
    }

    @Transactional(readOnly = true)
    public long currentCursor(long userId) {
        Long cursorObj = jdbcTemplate.queryForObject("SELECT sync_seq FROM users WHERE id = ?", Long.class, userId);
        return cursorObj == null ? 0L : cursorObj;
    }

    @Transactional(readOnly = true)
    public PullResponse pull(long userId, long cursor, int requestedLimit) {
        int limit = requestedLimit <= 0
                ? syncProperties.defaultPullLimit()
                : Math.min(requestedLimit, syncProperties.maxPullLimit());
        long safeCursor = Math.max(0L, cursor);

        // 多查 1 条判断 hasMore
        List<SyncRecordDto> rows = jdbcTemplate.query(
                """
                SELECT entity_type, sync_id, payload_json, rev, seq, updated_at_ms, deleted_at_ms
                FROM sync_records
                WHERE user_id = ? AND seq > ?
                ORDER BY seq ASC
                LIMIT ?
                """,
                (rs, rowNum) -> new SyncRecordDto(
                        rs.getString("entity_type"),
                        rs.getString("sync_id"),
                        rs.getLong("rev"),
                        rs.getLong("seq"),
                        rs.getLong("updated_at_ms"),
                        rs.getObject("deleted_at_ms", Long.class),
                        readJson(rs.getString("payload_json"))
                ),
                userId, safeCursor, limit + 1
        );

        boolean hasMore = rows.size() > limit;
        List<SyncRecordDto> page = hasMore ? rows.subList(0, limit) : rows;
        long nextCursor = page.isEmpty() ? safeCursor : page.getLast().seq();
        long serverCursor = currentCursor(userId);
        return new PullResponse(page, nextCursor, hasMore, serverCursor);
    }

    @Transactional(readOnly = true)
    public SyncStatsResponse stats(long userId) {
        Long cursorObj = jdbcTemplate.queryForObject(
                "SELECT sync_seq FROM users WHERE id = ?",
                Long.class,
                userId
        );
        long cursor = cursorObj == null ? 0L : cursorObj;
        Map<String, EntityStatDto> byEntity = new LinkedHashMap<>();
        long[] totals = new long[3];
        jdbcTemplate.query(
                """
                SELECT entity_type,
                       SUM(CASE WHEN deleted_at_ms IS NULL THEN 1 ELSE 0 END) AS active_count,
                       SUM(CASE WHEN deleted_at_ms IS NOT NULL THEN 1 ELSE 0 END) AS tombstone_count,
                       COALESCE(SUM(LENGTH(payload_json)), 0) AS est_bytes
                FROM sync_records
                WHERE user_id = ?
                GROUP BY entity_type
                ORDER BY entity_type ASC
                """,
                rs -> {
                    String entityType = rs.getString("entity_type");
                    long active = rs.getLong("active_count");
                    long tomb = rs.getLong("tombstone_count");
                    long bytes = rs.getLong("est_bytes");
                    byEntity.put(entityType, new EntityStatDto(active, tomb, bytes));
                    totals[0] += active;
                    totals[1] += tomb;
                    totals[2] += bytes;
                },
                userId
        );
        return new SyncStatsResponse(
                cursor,
                totals[0] + totals[1],
                totals[0],
                totals[1],
                totals[2],
                byEntity
        );
    }

    private String writeJson(JsonNode node) {
        try {
            return objectMapper.writeValueAsString(node);
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAYLOAD", "payload 序列化失败");
        }
    }

    private JsonNode readJson(String raw) {
        try {
            return objectMapper.readTree(raw == null || raw.isBlank() ? "{}" : raw);
        } catch (Exception e) {
            return objectMapper.createObjectNode();
        }
    }
}
