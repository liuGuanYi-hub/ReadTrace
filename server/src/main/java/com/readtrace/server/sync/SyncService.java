package com.readtrace.server.sync;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.readtrace.server.common.ApiException;
import com.readtrace.server.config.SyncProperties;
import com.readtrace.server.sync.SyncDtos.PullResponse;
import com.readtrace.server.sync.SyncDtos.PushChangeItem;
import com.readtrace.server.sync.SyncDtos.PushConflictDto;
import com.readtrace.server.sync.SyncDtos.PushRequest;
import com.readtrace.server.sync.SyncDtos.PushResponse;
import com.readtrace.server.sync.SyncDtos.SyncRecordDto;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

@Service
public class SyncService {

    private final JdbcTemplate jdbcTemplate;
    private final SyncProperties syncProperties;
    private final ObjectMapper objectMapper;

    public SyncService(JdbcTemplate jdbcTemplate, SyncProperties syncProperties, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.syncProperties = syncProperties;
        this.objectMapper = objectMapper;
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
        }

        return new PushResponse(accepted, conflicts, currentSeq);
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
        return new PullResponse(page, nextCursor, hasMore);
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
