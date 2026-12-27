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
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Service
public class SyncService {

    private static final int SQL_WRITE_CHUNK = 100;

    private final JdbcTemplate jdbcTemplate;
    private final SyncProperties syncProperties;
    private final ObjectMapper objectMapper;
    private final SyncEventBus eventBus;
    private final Clock clock;
    private volatile Boolean cachedIsH2;

    private record RecordKey(String entityType, String syncId) {}

    private record PreparedChange(
            RecordKey key,
            PushChangeItem item,
            JsonNode payloadNode,
            String payloadJson
    ) {}

    private record WriteRow(
            String entityType,
            String syncId,
            String payloadJson,
            long rev,
            long seq,
            long updatedAtEpochMs,
            Long deletedAtEpochMs
    ) {}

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
        if (changes.isEmpty()) {
            return new PushResponse(List.of(), List.of(), currentCursor(userId));
        }

        // 先在锁外完成白名单校验与 JSON 序列化/上限检查，最大限度缩短 users 行锁持有时间
        List<PreparedChange> prepared = new ArrayList<>(changes.size());
        Map<String, Set<String>> idsByEntity = new LinkedHashMap<>();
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
            RecordKey key = new RecordKey(entityType, syncId);
            prepared.add(new PreparedChange(key, change, payloadNode, payloadJson));
            idsByEntity.computeIfAbsent(entityType, k -> new LinkedHashSet<>()).add(syncId);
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

        // 一次批量查询取回本批涉及的既有记录（消除 TiDB Serverless 跨洋逐条 SELECT 的 200ms×N 延迟）
        Map<RecordKey, SyncRecordDto> existingMap = fetchExistingRecords(userId, idsByEntity);

        List<SyncRecordDto> accepted = new ArrayList<>(prepared.size());
        List<PushConflictDto> conflicts = new ArrayList<>();
        Map<RecordKey, WriteRow> toInsert = new LinkedHashMap<>();
        Map<RecordKey, WriteRow> toUpdate = new LinkedHashMap<>();

        for (PreparedChange pc : prepared) {
            RecordKey key = pc.key();
            PushChangeItem change = pc.item();
            SyncRecordDto existing = existingMap.get(key);

            if (existing == null) {
                currentSeq++;
                long rev = 1L;
                SyncRecordDto created = new SyncRecordDto(
                        key.entityType(), key.syncId(), rev, currentSeq,
                        change.updatedAtEpochMs(), change.deletedAtEpochMs(), pc.payloadNode()
                );
                existingMap.put(key, created);
                toInsert.put(key, new WriteRow(
                        key.entityType(), key.syncId(), pc.payloadJson(), rev, currentSeq,
                        change.updatedAtEpochMs(), change.deletedAtEpochMs()
                ));
                accepted.add(created);
            } else if (change.baseRev() == existing.rev()) {
                boolean sameContent = change.updatedAtEpochMs() == existing.updatedAtEpochMs()
                        && Objects.equals(change.deletedAtEpochMs(), existing.deletedAtEpochMs())
                        && Objects.equals(pc.payloadNode(), existing.payload());
                if (sameContent) {
                    // 幂等重推：不升 rev/seq
                    accepted.add(existing);
                } else {
                    currentSeq++;
                    long nextRev = existing.rev() + 1L;
                    SyncRecordDto updated = new SyncRecordDto(
                            key.entityType(), key.syncId(), nextRev, currentSeq,
                            change.updatedAtEpochMs(), change.deletedAtEpochMs(), pc.payloadNode()
                    );
                    existingMap.put(key, updated);
                    WriteRow row = new WriteRow(
                            key.entityType(), key.syncId(), pc.payloadJson(), nextRev, currentSeq,
                            change.updatedAtEpochMs(), change.deletedAtEpochMs()
                    );
                    // 同批内若该主键尚未落库（先增后改），直接覆盖待插行以保持单次 INSERT
                    if (toInsert.containsKey(key)) {
                        toInsert.put(key, row);
                    } else {
                        toUpdate.put(key, row);
                    }
                    accepted.add(updated);
                }
            } else {
                conflicts.add(new PushConflictDto("REV_MISMATCH", existing));
            }
        }

        if (!toInsert.isEmpty()) {
            flushMultiRowInsert(userId, new ArrayList<>(toInsert.values()), false);
        }
        if (!toUpdate.isEmpty()) {
            flushUpdates(userId, new ArrayList<>(toUpdate.values()));
        }

        if (currentSeq != initialSeq) {
            jdbcTemplate.update("UPDATE users SET sync_seq = ? WHERE id = ?", currentSeq, userId);
            eventBus.publishAfterCommit(userId, currentSeq, "push", clock.millis());
        }

        return new PushResponse(accepted, conflicts, currentSeq);
    }

    private Map<RecordKey, SyncRecordDto> fetchExistingRecords(long userId, Map<String, Set<String>> idsByEntity) {
        Map<RecordKey, SyncRecordDto> map = new HashMap<>();
        if (idsByEntity.isEmpty()) {
            return map;
        }
        StringBuilder sql = new StringBuilder(
                "SELECT entity_type, sync_id, payload_json, rev, seq, updated_at_ms, deleted_at_ms " +
                        "FROM sync_records WHERE user_id = ? AND ("
        );
        List<Object> params = new ArrayList<>();
        params.add(userId);
        int groupIdx = 0;
        for (Map.Entry<String, Set<String>> entry : idsByEntity.entrySet()) {
            if (groupIdx++ > 0) {
                sql.append(" OR ");
            }
            sql.append("(entity_type = ? AND sync_id IN (");
            params.add(entry.getKey());
            int idIdx = 0;
            for (String id : entry.getValue()) {
                if (idIdx++ > 0) {
                    sql.append(',');
                }
                sql.append('?');
                params.add(id);
            }
            sql.append("))");
        }
        sql.append(')');

        jdbcTemplate.query(
                sql.toString(),
                rs -> {
                    SyncRecordDto dto = new SyncRecordDto(
                            rs.getString("entity_type"),
                            rs.getString("sync_id"),
                            rs.getLong("rev"),
                            rs.getLong("seq"),
                            rs.getLong("updated_at_ms"),
                            rs.getObject("deleted_at_ms", Long.class),
                            readJson(rs.getString("payload_json"))
                    );
                    map.put(new RecordKey(dto.entityType(), dto.syncId()), dto);
                },
                params.toArray()
        );
        return map;
    }

    private void flushMultiRowInsert(long userId, List<WriteRow> rows, boolean onDuplicateUpdate) {
        for (int start = 0; start < rows.size(); start += SQL_WRITE_CHUNK) {
            List<WriteRow> chunk = rows.subList(start, Math.min(start + SQL_WRITE_CHUNK, rows.size()));
            StringBuilder sql = new StringBuilder(
                    "INSERT INTO sync_records " +
                            "(user_id, entity_type, sync_id, payload_json, rev, seq, updated_at_ms, deleted_at_ms) VALUES "
            );
            List<Object> params = new ArrayList<>(chunk.size() * 8);
            for (int i = 0; i < chunk.size(); i++) {
                if (i > 0) {
                    sql.append(',');
                }
                sql.append("(?,?,?,?,?,?,?,?)");
                WriteRow r = chunk.get(i);
                params.add(userId);
                params.add(r.entityType());
                params.add(r.syncId());
                params.add(r.payloadJson());
                params.add(r.rev());
                params.add(r.seq());
                params.add(r.updatedAtEpochMs());
                params.add(r.deletedAtEpochMs());
            }
            if (onDuplicateUpdate) {
                sql.append(
                        " ON DUPLICATE KEY UPDATE payload_json = VALUES(payload_json), rev = VALUES(rev), " +
                                "seq = VALUES(seq), updated_at_ms = VALUES(updated_at_ms), deleted_at_ms = VALUES(deleted_at_ms)"
                );
            }
            jdbcTemplate.update(sql.toString(), params.toArray());
        }
    }

    private void flushUpdates(long userId, List<WriteRow> rows) {
        if (!isH2Database()) {
            // MySQL 8 / TiDB Serverless：单次多行 upsert 只需 1 次网络往返
            flushMultiRowInsert(userId, rows, true);
            return;
        }
        // H2 走参数化 batchUpdate
        jdbcTemplate.batchUpdate(
                """
                UPDATE sync_records
                SET payload_json = ?, rev = ?, seq = ?, updated_at_ms = ?, deleted_at_ms = ?
                WHERE user_id = ? AND entity_type = ? AND sync_id = ?
                """,
                rows,
                SQL_WRITE_CHUNK,
                (ps, r) -> {
                    ps.setString(1, r.payloadJson());
                    ps.setLong(2, r.rev());
                    ps.setLong(3, r.seq());
                    ps.setLong(4, r.updatedAtEpochMs());
                    if (r.deletedAtEpochMs() == null) {
                        ps.setNull(5, java.sql.Types.BIGINT);
                    } else {
                        ps.setLong(5, r.deletedAtEpochMs());
                    }
                    ps.setLong(6, userId);
                    ps.setString(7, r.entityType());
                    ps.setString(8, r.syncId());
                }
        );
    }

    private boolean isH2Database() {
        Boolean cached = cachedIsH2;
        if (cached != null) {
            return cached;
        }
        Boolean detected = jdbcTemplate.execute((ConnectionCallback<Boolean>) conn -> {
            String product = conn.getMetaData().getDatabaseProductName();
            return product != null && product.toLowerCase(Locale.ROOT).contains("h2");
        });
        boolean result = Boolean.TRUE.equals(detected);
        cachedIsH2 = result;
        return result;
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
