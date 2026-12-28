package com.readtrace.server.share;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.readtrace.server.common.ApiException;
import com.readtrace.server.common.CryptoUtil;
import com.readtrace.server.share.ShareDtos.CreateShareLinkRequest;
import com.readtrace.server.share.ShareDtos.CreateShareLinkResponse;
import com.readtrace.server.share.ShareDtos.ShareLinkListResponse;
import com.readtrace.server.share.ShareDtos.ShareLinkSummaryDto;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class ShareService {

    private static final Set<String> ALLOWED_TYPES = Set.of("exhibition", "book", "annual");
    private static final int MAX_SNAPSHOT_BYTES = 128 * 1024;

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final ShareHtmlRenderer renderer;
    private final Clock clock;

    public ShareService(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            ShareHtmlRenderer renderer,
            Clock clock
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.renderer = renderer;
        this.clock = clock;
    }

    public record RenderedShareResult(int statusCode, String html) {}

    @Transactional
    public CreateShareLinkResponse createShareLink(long userId, CreateShareLinkRequest request) {
        String shareType = request.shareType().trim().toLowerCase();
        if (!ALLOWED_TYPES.contains(shareType)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SHARE_TYPE", "不支持的分享类型：" + shareType);
        }
        String title = request.title().trim();
        String targetSyncId = request.targetSyncId() == null || request.targetSyncId().isBlank()
                ? null
                : request.targetSyncId().trim();

        JsonNode snapshotNode = request.snapshot() != null && !request.snapshot().isNull()
                ? request.snapshot()
                : buildServerSnapshot(userId, shareType, targetSyncId);

        String snapshotJson;
        try {
            snapshotJson = objectMapper.writeValueAsString(snapshotNode);
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SNAPSHOT", "分享快照序列化失败");
        }
        if (snapshotJson.getBytes(StandardCharsets.UTF_8).length > MAX_SNAPSHOT_BYTES) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "SNAPSHOT_TOO_LARGE", "分享快照超出 128KB 上限");
        }

        long now = clock.millis();
        Long expiresAt = null;
        if (request.expiresInHours() != null && request.expiresInHours() > 0) {
            long clampedHours = Math.min(request.expiresInHours(), 24 * 365);
            expiresAt = now + clampedHours * 3600L * 1000L;
        }
        final Long finalExpiresAt = expiresAt;

        String rawToken = CryptoUtil.randomTokenBase64Url(24);
        String tokenHash = CryptoUtil.sha256Hex(rawToken);

        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    """
                    INSERT INTO share_links (
                        token_hash, user_id, share_type, target_sync_id, title,
                        snapshot_json, expires_at_ms, revoked_at_ms, view_count, created_at_ms
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, NULL, 0, ?)
                    """,
                    Statement.RETURN_GENERATED_KEYS
            );
            ps.setString(1, tokenHash);
            ps.setLong(2, userId);
            ps.setString(3, shareType);
            ps.setString(4, targetSyncId);
            ps.setString(5, title);
            ps.setString(6, snapshotJson);
            if (finalExpiresAt == null) ps.setNull(7, java.sql.Types.BIGINT);
            else ps.setLong(7, finalExpiresAt);
            ps.setLong(8, now);
            return ps;
        }, keyHolder);

        long id = keyHolder.getKey().longValue();
        return new CreateShareLinkResponse(id, rawToken, "/s/" + rawToken, shareType, title, finalExpiresAt, now);
    }

    @Transactional(readOnly = true)
    public ShareLinkListResponse listShareLinks(long userId) {
        long now = clock.millis();
        List<ShareLinkSummaryDto> links = jdbcTemplate.query(
                """
                SELECT id, share_type, target_sync_id, title, view_count,
                       expires_at_ms, revoked_at_ms, created_at_ms
                FROM share_links
                WHERE user_id = ?
                ORDER BY created_at_ms DESC, id DESC
                """,
                (rs, rowNum) -> {
                    Long expiresAt = rs.getObject("expires_at_ms", Long.class);
                    Long revokedAt = rs.getObject("revoked_at_ms", Long.class);
                    boolean revoked = revokedAt != null;
                    boolean expired = expiresAt != null && now > expiresAt;
                    return new ShareLinkSummaryDto(
                            rs.getLong("id"),
                            rs.getString("share_type"),
                            rs.getString("target_sync_id"),
                            rs.getString("title"),
                            rs.getInt("view_count"),
                            revoked,
                            expired,
                            expiresAt,
                            revokedAt,
                            rs.getLong("created_at_ms")
                    );
                },
                userId
        );
        return new ShareLinkListResponse(links);
    }

    @Transactional
    public void revokeShareLink(long userId, long linkId) {
        int updated = jdbcTemplate.update(
                "UPDATE share_links SET revoked_at_ms = ? WHERE id = ? AND user_id = ? AND revoked_at_ms IS NULL",
                clock.millis(), linkId, userId
        );
        if (updated == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "SHARE_LINK_NOT_FOUND", "分享链接不存在或已撤销");
        }
    }

    @Transactional
    public RenderedShareResult renderPublicShare(String rawToken) {
        if (rawToken == null || rawToken.isBlank() || rawToken.length() > 128) {
            return new RenderedShareResult(404, renderer.renderNotice("链接不存在", "未找到对应的分享内容。"));
        }
        String tokenHash = CryptoUtil.sha256Hex(rawToken.trim());
        List<ShareRow> rows = jdbcTemplate.query(
                """
                SELECT id, share_type, title, snapshot_json, expires_at_ms, revoked_at_ms, view_count, created_at_ms
                FROM share_links
                WHERE token_hash = ?
                """,
                (rs, rowNum) -> new ShareRow(
                        rs.getLong("id"),
                        rs.getString("share_type"),
                        rs.getString("title"),
                        rs.getString("snapshot_json"),
                        rs.getObject("expires_at_ms", Long.class),
                        rs.getObject("revoked_at_ms", Long.class),
                        rs.getInt("view_count"),
                        rs.getLong("created_at_ms")
                ),
                tokenHash
        );
        if (rows.isEmpty()) {
            return new RenderedShareResult(404, renderer.renderNotice("链接不存在", "未找到对应的分享内容，请确认链接是否完整。"));
        }
        ShareRow row = rows.getFirst();
        long now = clock.millis();
        if (row.revokedAtMs() != null) {
            return new RenderedShareResult(410, renderer.renderNotice("分享已撤销", "作者已撤销该只读分享链接。"));
        }
        if (row.expiresAtMs() != null && now > row.expiresAtMs()) {
            return new RenderedShareResult(410, renderer.renderNotice("分享已过期", "该只读分享链接已超过有效期。"));
        }

        jdbcTemplate.update("UPDATE share_links SET view_count = view_count + 1 WHERE id = ?", row.id());
        JsonNode snap = parseJson(row.snapshotJson());
        String html = renderer.renderPage(row.shareType(), row.title(), snap, row.createdAtMs(), row.viewCount() + 1, rawToken.trim());
        return new RenderedShareResult(200, html);
    }

    @Transactional(readOnly = true)
    public RenderedShareResult renderPublicShareWork(String rawToken, int workIndex) {
        if (rawToken == null || rawToken.isBlank() || rawToken.length() > 128 || workIndex < 0) {
            return new RenderedShareResult(404, renderer.renderNotice("作品档案不存在", "未找到对应的作品详情。"));
        }
        String trimmedToken = rawToken.trim();
        String tokenHash = CryptoUtil.sha256Hex(trimmedToken);
        List<ShareRow> rows = jdbcTemplate.query(
                """
                SELECT id, share_type, title, snapshot_json, expires_at_ms, revoked_at_ms, view_count, created_at_ms
                FROM share_links
                WHERE token_hash = ?
                """,
                (rs, rowNum) -> new ShareRow(
                        rs.getLong("id"),
                        rs.getString("share_type"),
                        rs.getString("title"),
                        rs.getString("snapshot_json"),
                        rs.getObject("expires_at_ms", Long.class),
                        rs.getObject("revoked_at_ms", Long.class),
                        rs.getInt("view_count"),
                        rs.getLong("created_at_ms")
                ),
                tokenHash
        );
        if (rows.isEmpty()) {
            return new RenderedShareResult(404, renderer.renderNotice("链接不存在", "未找到对应的分享内容，请确认链接是否完整。"));
        }
        ShareRow row = rows.getFirst();
        long now = clock.millis();
        if (row.revokedAtMs() != null) {
            return new RenderedShareResult(410, renderer.renderNotice("分享已撤销", "作者已撤销该只读分享链接。"));
        }
        if (row.expiresAtMs() != null && now > row.expiresAtMs()) {
            return new RenderedShareResult(410, renderer.renderNotice("分享已过期", "该只读分享链接已超过有效期。"));
        }
        if (!"annual".equals(row.shareType())) {
            return new RenderedShareResult(404, renderer.renderNotice("作品档案不存在", "仅年度回顾支持查看内嵌作品详情。"));
        }
        JsonNode snap = parseJson(row.snapshotJson());
        JsonNode topBooks = snap.path("topBooks");
        if (!topBooks.isArray() || workIndex >= topBooks.size()) {
            return new RenderedShareResult(404, renderer.renderNotice("作品档案不存在", "未找到对应的精选作品。"));
        }
        String html = renderer.renderAnnualWorkDetail(row.title(), "/s/" + trimmedToken, topBooks.get(workIndex), row.createdAtMs());
        return new RenderedShareResult(200, html);
    }

    private JsonNode buildServerSnapshot(long userId, String shareType, String targetSyncId) {
        if ("book".equals(shareType) && targetSyncId != null) {
            List<String> books = jdbcTemplate.query(
                    "SELECT payload_json FROM sync_records WHERE user_id = ? AND entity_type = 'books' AND sync_id = ? AND deleted_at_ms IS NULL",
                    (rs, rowNum) -> rs.getString("payload_json"),
                    userId, targetSyncId
            );
            if (!books.isEmpty()) {
                ObjectNode node = parseJson(books.getFirst()).deepCopy();
                List<String> mps = jdbcTemplate.query(
                        "SELECT payload_json FROM sync_records WHERE user_id = ? AND entity_type = 'book_mindprints' AND deleted_at_ms IS NULL",
                        (rs, rowNum) -> rs.getString("payload_json"),
                        userId
                );
                for (String mpRaw : mps) {
                    JsonNode mp = parseJson(mpRaw);
                    if (targetSyncId.equals(mp.path("bookSyncId").asText(""))) {
                        node.set("mindprint", mp);
                        break;
                    }
                }
                return node;
            }
        }
        if ("annual".equals(shareType)) {
            return buildAnnualSnapshot(userId);
        }
        return objectMapper.createObjectNode();
    }

    private ObjectNode buildAnnualSnapshot(long userId) {
        int[] counts = new int[3]; // totalBooks, finishedBooks, totalNotes
        double[] sums = new double[6];
        int[] mpCount = new int[1];
        record BookEntry(String syncId, JsonNode payload, double rating, String title) {}
        List<BookEntry> ratedBooks = new ArrayList<>();
        Map<String, JsonNode> mindprintByBook = new HashMap<>();

        jdbcTemplate.query(
                "SELECT entity_type, sync_id, payload_json FROM sync_records WHERE user_id = ? AND deleted_at_ms IS NULL",
                rs -> {
                    String et = rs.getString("entity_type");
                    String syncId = rs.getString("sync_id");
                    JsonNode payload = parseJson(rs.getString("payload_json"));
                    switch (et) {
                        case "books" -> {
                            counts[0]++;
                            if ("finished".equals(payload.path("status").asText(""))) counts[1]++;
                            if (payload.has("rating") && payload.get("rating").isNumber()) {
                                double r = payload.get("rating").asDouble(0);
                                if (r > 0) {
                                    ratedBooks.add(new BookEntry(syncId, payload, r, payload.path("title").asText("")));
                                }
                            }
                        }
                        case "notes" -> counts[2]++;
                        case "book_mindprints" -> {
                            sums[0] += payload.path("depthScore").asDouble(0);
                            sums[1] += payload.path("artistryScore").asDouble(0);
                            sums[2] += payload.path("emotionScore").asDouble(0);
                            sums[3] += payload.path("logicScore").asDouble(0);
                            sums[4] += payload.path("difficultyScore").asDouble(0);
                            sums[5] += payload.path("healingScore").asDouble(0);
                            mpCount[0]++;
                            String bookSyncId = payload.path("bookSyncId").asText("");
                            if (!bookSyncId.isEmpty()) {
                                mindprintByBook.put(bookSyncId, payload);
                            }
                        }
                        default -> {}
                    }
                },
                userId
        );
        ObjectNode root = objectMapper.createObjectNode();
        root.put("totalBooks", counts[0]);
        root.put("finishedBooks", counts[1]);
        root.put("totalNotes", counts[2]);
        if (mpCount[0] > 0) {
            ObjectNode avg = objectMapper.createObjectNode();
            avg.put("depthScore", sums[0] / mpCount[0]);
            avg.put("artistryScore", sums[1] / mpCount[0]);
            avg.put("emotionScore", sums[2] / mpCount[0]);
            avg.put("logicScore", sums[3] / mpCount[0]);
            avg.put("difficultyScore", sums[4] / mpCount[0]);
            avg.put("healingScore", sums[5] / mpCount[0]);
            root.set("avgMindprint", avg);
        }
        ratedBooks.sort(Comparator.comparingDouble(BookEntry::rating).reversed().thenComparing(BookEntry::title));
        ArrayNode topBooks = objectMapper.createArrayNode();
        int limit = Math.min(6, ratedBooks.size());
        for (int i = 0; i < limit; i++) {
            BookEntry entry = ratedBooks.get(i);
            JsonNode p = entry.payload();
            ObjectNode item = objectMapper.createObjectNode();
            item.put("syncId", entry.syncId());
            item.put("title", p.path("title").asText(""));
            item.put("author", p.path("author").asText(""));
            item.put("category", p.path("category").asText(""));
            item.put("status", p.path("status").asText(""));
            item.put("coverUrl", p.path("coverUrl").asText(""));
            item.put("rating", entry.rating());
            item.put("shortComment", p.path("shortComment").asText(""));
            String review = p.path("review").asText("");
            if (review.length() > 300) review = review.substring(0, 300) + "…";
            item.put("review", review);
            JsonNode mp = mindprintByBook.get(entry.syncId());
            if (mp != null && mp.isObject()) {
                item.set("mindprint", mp);
            }
            topBooks.add(item);
        }
        if (!topBooks.isEmpty()) {
            root.set("topBooks", topBooks);
        }
        return root;
    }

    private JsonNode parseJson(String raw) {
        try {
            return objectMapper.readTree(raw == null || raw.isBlank() ? "{}" : raw);
        } catch (Exception e) {
            return objectMapper.createObjectNode();
        }
    }

    private record ShareRow(
            long id,
            String shareType,
            String title,
            String snapshotJson,
            Long expiresAtMs,
            Long revokedAtMs,
            int viewCount,
            long createdAtMs
    ) {}
}
