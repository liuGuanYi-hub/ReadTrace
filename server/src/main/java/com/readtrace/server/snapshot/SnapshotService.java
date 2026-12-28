package com.readtrace.server.snapshot;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.readtrace.server.common.ApiException;
import com.readtrace.server.maintenance.MaintenanceCleanupService;
import com.readtrace.server.sync.SyncEventBus;
import com.readtrace.server.snapshot.SnapshotDtos.RestoreSnapshotResponse;
import com.readtrace.server.snapshot.SnapshotDtos.SnapshotDetailResponse;
import com.readtrace.server.snapshot.SnapshotDtos.SnapshotListResponse;
import com.readtrace.server.snapshot.SnapshotDtos.SnapshotSummaryDto;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

@Service
public class SnapshotService {

    private static final int BACKUP_SCHEMA_VERSION = 6;

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final MaintenanceCleanupService cleanupService;
    private final SyncEventBus eventBus;
    private final int maxSnapshotsPerUser;

    public SnapshotService(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            Clock clock,
            MaintenanceCleanupService cleanupService,
            SyncEventBus eventBus,
            @Value("${readtrace.sync.max-snapshots-per-user:10}") int maxSnapshotsPerUser
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.cleanupService = cleanupService;
        this.eventBus = eventBus;
        this.maxSnapshotsPerUser = Math.max(1, maxSnapshotsPerUser);
    }

    public record SnapshotRecord(
            String entityType,
            String syncId,
            long updatedAtEpochMs,
            String payloadJson
    ) {}

    @Transactional
    public SnapshotSummaryDto createSnapshot(long userId, String rawLabel) {
        String label = normalizeLabel(rawLabel, "手动快照");
        long cursorSeq = currentCursor(userId);
        List<SnapshotRecord> active = loadActiveRecords(userId);
        byte[] gz = gzipJson(active);
        long now = clock.millis();

        long id = insertSnapshot(userId, label, cursorSeq, active.size(), gz, now);
        cleanupService.pruneUserSnapshots(userId, maxSnapshotsPerUser);
        return new SnapshotSummaryDto(id, label, cursorSeq, active.size(), gz.length, now);
    }

    @Transactional(readOnly = true)
    public SnapshotListResponse listSnapshots(long userId) {
        List<SnapshotSummaryDto> list = jdbcTemplate.query(
                """
                SELECT id, label, cursor_seq, record_count, size_bytes, created_at_ms
                FROM sync_snapshots
                WHERE user_id = ?
                ORDER BY created_at_ms DESC, id DESC
                """,
                (rs, rowNum) -> new SnapshotSummaryDto(
                        rs.getLong("id"),
                        rs.getString("label"),
                        rs.getLong("cursor_seq"),
                        rs.getInt("record_count"),
                        rs.getInt("size_bytes"),
                        rs.getLong("created_at_ms")
                ),
                userId
        );
        return new SnapshotListResponse(list, maxSnapshotsPerUser);
    }

    @Transactional(readOnly = true)
    public SnapshotDetailResponse getSnapshotDetail(long userId, long snapshotId) {
        record StoredSnapshot(long id, String label, long cursorSeq, int recordCount, int sizeBytes, long createdAtMs, byte[] gz) {}
        StoredSnapshot stored = jdbcTemplate.query(
                """
                SELECT id, label, cursor_seq, record_count, size_bytes, created_at_ms, snapshot_gz
                FROM sync_snapshots
                WHERE id = ? AND user_id = ?
                """,
                (rs, rowNum) -> new StoredSnapshot(
                        rs.getLong("id"),
                        rs.getString("label"),
                        rs.getLong("cursor_seq"),
                        rs.getInt("record_count"),
                        rs.getInt("size_bytes"),
                        rs.getLong("created_at_ms"),
                        rs.getBytes("snapshot_gz")
                ),
                snapshotId, userId
        ).stream().findFirst().orElseThrow(() -> new ApiException(
                HttpStatus.NOT_FOUND, "SNAPSHOT_NOT_FOUND", "快照不存在或无权访问"
        ));

        List<SnapshotRecord> snapRecords = gunzipRecords(stored.gz());
        List<SnapshotRecord> currentRecords = loadActiveRecords(userId);

        Map<String, Integer> entityCounts = new TreeMap<>();
        Map<String, SnapshotRecord> snapByKey = new HashMap<>(snapRecords.size());
        for (SnapshotRecord rec : snapRecords) {
            entityCounts.merge(rec.entityType(), 1, Integer::sum);
            snapByKey.put(recordKey(rec.entityType(), rec.syncId()), rec);
        }

        Map<String, Integer> currentEntityCounts = new TreeMap<>();
        Map<String, SnapshotRecord> currentByKey = new HashMap<>(currentRecords.size());
        for (SnapshotRecord rec : currentRecords) {
            currentEntityCounts.merge(rec.entityType(), 1, Integer::sum);
            currentByKey.put(recordKey(rec.entityType(), rec.syncId()), rec);
        }

        int added = 0;
        int removed = 0;
        int modified = 0;
        List<String> sampleAdded = new ArrayList<>();
        List<String> sampleRemoved = new ArrayList<>();
        List<String> sampleModified = new ArrayList<>();

        for (Map.Entry<String, SnapshotRecord> entry : currentByKey.entrySet()) {
            SnapshotRecord cur = entry.getValue();
            SnapshotRecord old = snapByKey.get(entry.getKey());
            if (old == null) {
                added++;
                if ("books".equals(cur.entityType()) && sampleAdded.size() < 5) {
                    sampleAdded.add(extractTitle(cur));
                }
            } else if (!Objects.equals(old.payloadJson(), cur.payloadJson())) {
                modified++;
                if ("books".equals(cur.entityType()) && sampleModified.size() < 5) {
                    sampleModified.add(extractTitle(cur));
                }
            }
        }
        for (Map.Entry<String, SnapshotRecord> entry : snapByKey.entrySet()) {
            if (!currentByKey.containsKey(entry.getKey())) {
                removed++;
                SnapshotRecord old = entry.getValue();
                if ("books".equals(old.entityType()) && sampleRemoved.size() < 5) {
                    sampleRemoved.add(extractTitle(old));
                }
            }
        }

        return new SnapshotDetailResponse(
                stored.id(),
                stored.label(),
                stored.cursorSeq(),
                stored.recordCount(),
                stored.sizeBytes(),
                stored.createdAtMs(),
                entityCounts,
                currentEntityCounts,
                added,
                removed,
                modified,
                sampleAdded,
                sampleRemoved,
                sampleModified
        );
    }

    private String extractTitle(SnapshotRecord rec) {
        JsonNode node = parseJson(rec.payloadJson());
        String title = node.path("title").asText("").trim();
        return title.isEmpty() ? rec.syncId() : title;
    }

    @Transactional
    public RestoreSnapshotResponse restoreSnapshot(long userId, long snapshotId) {
        // 先读取目标快照内容到内存，避免后续打「恢复前自动备份」时淘汰掉目标快照本身
        byte[] targetGz = jdbcTemplate.query(
                "SELECT snapshot_gz FROM sync_snapshots WHERE id = ? AND user_id = ?",
                (rs, rowNum) -> rs.getBytes("snapshot_gz"),
                snapshotId, userId
        ).stream().findFirst().orElseThrow(() -> new ApiException(
                HttpStatus.NOT_FOUND, "SNAPSHOT_NOT_FOUND", "快照不存在或无权访问"
        ));

        List<SnapshotRecord> targetRecords = gunzipRecords(targetGz);

        // 锁定用户行保证游标单调递增
        Long currentSeqObj = jdbcTemplate.queryForObject(
                "SELECT sync_seq FROM users WHERE id = ? FOR UPDATE",
                Long.class,
                userId
        );
        if (currentSeqObj == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "USER_NOT_FOUND", "账号不存在或已注销");
        }
        long currentSeq = currentSeqObj;
        long now = clock.millis();

        // 自动打一份恢复前安全快照，保证随时可反悔
        List<SnapshotRecord> currentActive = loadActiveRecords(userId);
        byte[] safetyGz = gzipJson(currentActive);
        long safetySnapshotId = insertSnapshot(userId, "恢复前自动备份", currentSeq, currentActive.size(), safetyGz, now);
        cleanupService.pruneUserSnapshots(userId, maxSnapshotsPerUser);

        // 查询该用户全部既有行（含墓碑）的 rev，以便用新 seq + rev+1 无损推进所有客户端
        Map<String, Long> existingRevs = new HashMap<>();
        Set<String> currentlyActiveKeys = new HashSet<>();
        jdbcTemplate.query(
                "SELECT entity_type, sync_id, rev, deleted_at_ms FROM sync_records WHERE user_id = ?",
                rs -> {
                    String key = recordKey(rs.getString("entity_type"), rs.getString("sync_id"));
                    existingRevs.put(key, rs.getLong("rev"));
                    if (rs.getObject("deleted_at_ms") == null) {
                        currentlyActiveKeys.add(key);
                    }
                },
                userId
        );

        Set<String> targetKeys = new HashSet<>();
        int restoredCount = 0;
        for (SnapshotRecord rec : targetRecords) {
            String key = recordKey(rec.entityType(), rec.syncId());
            targetKeys.add(key);
            currentSeq++;
            Long existingRev = existingRevs.get(key);
            if (existingRev == null) {
                jdbcTemplate.update(
                        """
                        INSERT INTO sync_records (user_id, entity_type, sync_id, payload_json, rev, seq, updated_at_ms, deleted_at_ms)
                        VALUES (?, ?, ?, ?, 1, ?, ?, NULL)
                        """,
                        userId, rec.entityType(), rec.syncId(), rec.payloadJson(), currentSeq, now
                );
            } else {
                jdbcTemplate.update(
                        """
                        UPDATE sync_records
                        SET payload_json = ?, rev = ?, seq = ?, updated_at_ms = ?, deleted_at_ms = NULL
                        WHERE user_id = ? AND entity_type = ? AND sync_id = ?
                        """,
                        rec.payloadJson(), existingRev + 1L, currentSeq, now,
                        userId, rec.entityType(), rec.syncId()
                );
            }
            restoredCount++;
        }

        int tombstonedCount = 0;
        for (String activeKey : currentlyActiveKeys) {
            if (targetKeys.contains(activeKey)) continue;
            String[] parts = activeKey.split("\u001f", 2);
            if (parts.length != 2) continue;
            long prevRev = existingRevs.getOrDefault(activeKey, 0L);
            currentSeq++;
            jdbcTemplate.update(
                    """
                    UPDATE sync_records
                    SET rev = ?, seq = ?, updated_at_ms = ?, deleted_at_ms = ?
                    WHERE user_id = ? AND entity_type = ? AND sync_id = ?
                    """,
                    prevRev + 1L, currentSeq, now, now,
                    userId, parts[0], parts[1]
            );
            tombstonedCount++;
        }

        jdbcTemplate.update("UPDATE users SET sync_seq = ? WHERE id = ?", currentSeq, userId);
        eventBus.publishAfterCommit(userId, currentSeq, "snapshot_restore", now);
        return new RestoreSnapshotResponse(snapshotId, safetySnapshotId, restoredCount, tombstonedCount, currentSeq);
    }

    /** 生成兼容 Android BackupHelper (schemaVersion=6) 与 tools/backup-viewer.html 的全库导出 JSON */
    @Transactional(readOnly = true)
    public byte[] exportBackupJson(long userId) {
        List<SnapshotRecord> active = loadActiveRecords(userId);
        long cursor = currentCursor(userId);
        Map<String, ObjectNode> booksBySyncId = new LinkedHashMap<>();
        Map<String, List<JsonNode>> notesByBook = new HashMap<>();
        Map<String, List<JsonNode>> sessionsByBook = new HashMap<>();
        Map<String, List<JsonNode>> charsByBook = new HashMap<>();
        Map<String, List<JsonNode>> outlinesByBook = new HashMap<>();
        Map<String, List<JsonNode>> locsByBook = new HashMap<>();
        Map<String, JsonNode> mindprintsByBook = new HashMap<>();
        Map<String, List<JsonNode>> tracksByBook = new HashMap<>();
        List<JsonNode> favorites = new ArrayList<>();
        List<JsonNode> exhibitions = new ArrayList<>();
        List<JsonNode> exhibitionComments = new ArrayList<>();
        JsonNode userSettings = null;

        for (SnapshotRecord rec : active) {
            JsonNode payload = parseJson(rec.payloadJson());
            String bookSyncId = payload.path("bookSyncId").asText("");
            switch (rec.entityType()) {
                case "books" -> {
                    ObjectNode bookObj = payload.isObject() ? ((ObjectNode) payload).deepCopy() : objectMapper.createObjectNode();
                    bookObj.put("syncId", rec.syncId());
                    bookObj.put("updatedAtEpochMs", rec.updatedAtEpochMs());
                    booksBySyncId.put(rec.syncId(), bookObj);
                }
                case "notes" -> notesByBook.computeIfAbsent(bookSyncId, k -> new ArrayList<>()).add(payload);
                case "reading_sessions" -> sessionsByBook.computeIfAbsent(bookSyncId, k -> new ArrayList<>()).add(payload);
                case "book_characters" -> charsByBook.computeIfAbsent(bookSyncId, k -> new ArrayList<>()).add(payload);
                case "book_outlines" -> outlinesByBook.computeIfAbsent(bookSyncId, k -> new ArrayList<>()).add(payload);
                case "book_locations" -> locsByBook.computeIfAbsent(bookSyncId, k -> new ArrayList<>()).add(payload);
                case "book_mindprints" -> mindprintsByBook.put(bookSyncId, payload);
                case "audio_tracks" -> tracksByBook.computeIfAbsent(bookSyncId, k -> new ArrayList<>()).add(payload);
                case "curator_favorites" -> favorites.add(payload);
                case "user_settings" -> userSettings = payload;
                case "exhibitions" -> exhibitions.add(payload);
                case "exhibition_comments" -> exhibitionComments.add(payload);
                default -> {}
            }
        }

        ArrayNode works = objectMapper.createArrayNode();
        int totalNotes = 0;
        for (Map.Entry<String, ObjectNode> entry : booksBySyncId.entrySet()) {
            String bookId = entry.getKey();
            ObjectNode work = entry.getValue();
            List<JsonNode> notes = notesByBook.getOrDefault(bookId, List.of());
            totalNotes += notes.size();
            work.set("notes", toArrayNode(notes));
            work.set("sessions", toArrayNode(sessionsByBook.getOrDefault(bookId, List.of())));
            work.set("characters", toArrayNode(charsByBook.getOrDefault(bookId, List.of())));
            work.set("outlines", toArrayNode(outlinesByBook.getOrDefault(bookId, List.of())));
            work.set("locations", toArrayNode(locsByBook.getOrDefault(bookId, List.of())));
            JsonNode mp = mindprintsByBook.get(bookId);
            if (mp != null) work.set("mindprint", mp);
            work.set("audioTracks", toArrayNode(tracksByBook.getOrDefault(bookId, List.of())));
            works.add(work);
        }

        ObjectNode root = objectMapper.createObjectNode();
        root.put("app", "ReadTrace");
        root.put("version", "3.1");
        root.put("schemaVersion", BACKUP_SCHEMA_VERSION);
        root.put("exportedAt", OffsetDateTime.ofInstant(Instant.ofEpochMilli(clock.millis()), ZoneOffset.UTC)
                .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        root.put("cursorSeq", cursor);
        root.put("worksCount", works.size());
        root.put("notesCount", totalNotes);
        root.put("tombstonesCount", 0);
        root.set("works", works);
        root.set("tombstones", objectMapper.createArrayNode());
        if (userSettings != null) root.set("userSettings", userSettings);
        root.set("curatorFavorites", toArrayNode(favorites));
        root.set("exhibitions", toArrayNode(exhibitions));
        root.set("exhibitionComments", toArrayNode(exhibitionComments));

        try {
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(root);
        } catch (Exception e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "EXPORT_FAILED", "生成导出文件失败");
        }
    }

    private long currentCursor(long userId) {
        Long cursor = jdbcTemplate.queryForObject("SELECT sync_seq FROM users WHERE id = ?", Long.class, userId);
        return cursor == null ? 0L : cursor;
    }

    private List<SnapshotRecord> loadActiveRecords(long userId) {
        return jdbcTemplate.query(
                """
                SELECT entity_type, sync_id, updated_at_ms, payload_json
                FROM sync_records
                WHERE user_id = ? AND deleted_at_ms IS NULL
                ORDER BY entity_type ASC, sync_id ASC
                """,
                (rs, rowNum) -> new SnapshotRecord(
                        rs.getString("entity_type"),
                        rs.getString("sync_id"),
                        rs.getLong("updated_at_ms"),
                        rs.getString("payload_json")
                ),
                userId
        );
    }

    private long insertSnapshot(long userId, String label, long cursorSeq, int recordCount, byte[] gz, long now) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    """
                    INSERT INTO sync_snapshots (user_id, label, cursor_seq, record_count, size_bytes, snapshot_gz, created_at_ms)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """,
                    Statement.RETURN_GENERATED_KEYS
            );
            ps.setLong(1, userId);
            ps.setString(2, label);
            ps.setLong(3, cursorSeq);
            ps.setInt(4, recordCount);
            ps.setInt(5, gz.length);
            ps.setBytes(6, gz);
            ps.setLong(7, now);
            return ps;
        }, keyHolder);
        return keyHolder.getKey().longValue();
    }

    private byte[] gzipJson(List<SnapshotRecord> records) {
        try {
            byte[] raw = objectMapper.writeValueAsBytes(records);
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            try (GZIPOutputStream gzos = new GZIPOutputStream(baos)) {
                gzos.write(raw);
            }
            return baos.toByteArray();
        } catch (Exception e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "SNAPSHOT_COMPRESS_FAILED", "快照压缩失败");
        }
    }

    private List<SnapshotRecord> gunzipRecords(byte[] gz) {
        try (GZIPInputStream gzis = new GZIPInputStream(new ByteArrayInputStream(gz))) {
            byte[] raw = gzis.readAllBytes();
            return objectMapper.readValue(raw, new TypeReference<>() {});
        } catch (Exception e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "SNAPSHOT_CORRUPTED", "快照数据读取失败");
        }
    }

    private ArrayNode toArrayNode(List<JsonNode> items) {
        ArrayNode arr = objectMapper.createArrayNode();
        items.forEach(arr::add);
        return arr;
    }

    private JsonNode parseJson(String raw) {
        try {
            return objectMapper.readTree(raw == null || raw.isBlank() ? "{}" : raw);
        } catch (Exception e) {
            return objectMapper.createObjectNode();
        }
    }

    private String normalizeLabel(String raw, String fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        String trimmed = raw.trim();
        return trimmed.length() > 120 ? trimmed.substring(0, 120) : trimmed;
    }

    private static String recordKey(String entityType, String syncId) {
        return entityType + "\u001f" + syncId;
    }
}
