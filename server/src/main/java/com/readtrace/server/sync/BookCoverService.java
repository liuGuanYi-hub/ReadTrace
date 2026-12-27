package com.readtrace.server.sync;

import com.readtrace.server.auth.AuthContext;
import com.readtrace.server.auth.AvatarService;
import com.readtrace.server.common.ApiException;
import com.readtrace.server.common.CryptoUtil;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 用户自选作品封面云端存储服务（存库 user_book_covers，严格按 user_id 隔离，适配 Render Free 无持久磁盘）。
 * 仅允许真实 JPEG / PNG / WebP 魔数图片；单图 ≤ 256 KB，单账号 ≤ 200 张且总容量 ≤ 25 MB。
 */
@Service
public class BookCoverService {

    public static final int MAX_COVER_BYTES = 262_144;
    public static final int MAX_COVERS_PER_USER = 200;
    public static final long MAX_USER_TOTAL_BYTES = 25L * 1024L * 1024L;
    public static final String COVER_KEY_PREFIX = "rtcover://";

    private static final Pattern COVER_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{8,64}$");

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    public BookCoverService(JdbcTemplate jdbcTemplate, Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
    }

    public record CoverMeta(
            String coverId,
            String coverKey,
            String contentType,
            int sizeBytes,
            String sha256,
            long createdAtEpochMs
    ) {}

    public record CoverData(
            String coverId,
            String contentType,
            byte[] bytes,
            String sha256,
            long createdAtEpochMs
    ) {}

    public byte[] readBounded(InputStream input) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(16_384, MAX_COVER_BYTES));
        byte[] buf = new byte[8192];
        int total = 0;
        int n;
        while ((n = input.read(buf)) != -1) {
            total += n;
            if (total > MAX_COVER_BYTES) {
                throw new ApiException(
                        HttpStatus.PAYLOAD_TOO_LARGE,
                        "COVER_TOO_LARGE",
                        "封面文件超过 256 KB 上限，请压缩后再试"
                );
            }
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    public void validateCoverId(String coverId) {
        if (coverId == null || !COVER_ID_PATTERN.matcher(coverId).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_COVER_ID", "封面标识格式不合法");
        }
    }

    @Transactional
    public CoverMeta saveCover(AuthContext ctx, String coverId, byte[] imageBytes) {
        validateCoverId(coverId);
        if (imageBytes == null || imageBytes.length == 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "EMPTY_COVER", "未读取到封面图片内容");
        }
        if (imageBytes.length > MAX_COVER_BYTES) {
            throw new ApiException(
                    HttpStatus.PAYLOAD_TOO_LARGE,
                    "COVER_TOO_LARGE",
                    "封面文件超过 256 KB 上限，请压缩后再试"
            );
        }
        String contentType = AvatarService.sniffAllowedImageType(imageBytes);
        if (contentType == null) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_COVER_IMAGE",
                    "仅支持 JPG、PNG 或 WebP 格式封面图片"
            );
        }

        // 内容寻址幂等：同 user_id + cover_id 已存在则直接返回原元数据，不重复占用配额
        Optional<CoverMeta> existing = findMeta(ctx.userId(), coverId);
        if (existing.isPresent()) {
            return existing.get();
        }

        Integer existingCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM user_book_covers WHERE user_id = ?",
                Integer.class,
                ctx.userId()
        );
        Long existingBytes = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(size_bytes), 0) FROM user_book_covers WHERE user_id = ?",
                Long.class,
                ctx.userId()
        );
        int count = existingCount == null ? 0 : existingCount;
        long totalBytes = existingBytes == null ? 0L : existingBytes;
        if (count >= MAX_COVERS_PER_USER || totalBytes + imageBytes.length > MAX_USER_TOTAL_BYTES) {
            throw new ApiException(
                    HttpStatus.PAYLOAD_TOO_LARGE,
                    "COVER_QUOTA_EXCEEDED",
                    "自选封面数量或容量已达上限（最多 200 张 / 25 MB）"
            );
        }

        String sha256 = CryptoUtil.sha256Hex(imageBytes);
        long now = clock.millis();
        try {
            jdbcTemplate.update(
                    """
                    INSERT INTO user_book_covers (user_id, cover_id, content_type, image_bytes, sha256, size_bytes, created_at_ms)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """,
                    ctx.userId(), coverId, contentType, imageBytes, sha256, imageBytes.length, now
            );
        } catch (DuplicateKeyException ignored) {
            return findMeta(ctx.userId(), coverId)
                    .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "COVER_CONFLICT", "封面写入冲突，请重试"));
        }
        return new CoverMeta(coverId, COVER_KEY_PREFIX + coverId, contentType, imageBytes.length, sha256, now);
    }

    @Transactional(readOnly = true)
    public Optional<CoverData> getCover(AuthContext ctx, String coverId) {
        validateCoverId(coverId);
        List<CoverData> rows = jdbcTemplate.query(
                """
                SELECT cover_id, content_type, image_bytes, sha256, created_at_ms
                FROM user_book_covers
                WHERE user_id = ? AND cover_id = ?
                """,
                (rs, rowNum) -> new CoverData(
                        rs.getString("cover_id"),
                        rs.getString("content_type"),
                        rs.getBytes("image_bytes"),
                        rs.getString("sha256"),
                        rs.getLong("created_at_ms")
                ),
                ctx.userId(), coverId
        );
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    @Transactional
    public boolean deleteCover(AuthContext ctx, String coverId) {
        validateCoverId(coverId);
        int deleted = jdbcTemplate.update(
                "DELETE FROM user_book_covers WHERE user_id = ? AND cover_id = ?",
                ctx.userId(), coverId
        );
        return deleted > 0;
    }

    private Optional<CoverMeta> findMeta(long userId, String coverId) {
        List<CoverMeta> rows = jdbcTemplate.query(
                """
                SELECT cover_id, content_type, size_bytes, sha256, created_at_ms
                FROM user_book_covers
                WHERE user_id = ? AND cover_id = ?
                """,
                (rs, rowNum) -> new CoverMeta(
                        rs.getString("cover_id"),
                        COVER_KEY_PREFIX + rs.getString("cover_id"),
                        rs.getString("content_type"),
                        rs.getInt("size_bytes"),
                        rs.getString("sha256"),
                        rs.getLong("created_at_ms")
                ),
                userId, coverId
        );
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }
}
