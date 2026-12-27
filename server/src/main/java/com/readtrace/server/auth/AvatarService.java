package com.readtrace.server.auth;

import com.readtrace.server.auth.AuthDtos.UserInfo;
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

/**
 * 用户自定义头像存储服务（存库 user_avatars，适配 Render Free 无持久磁盘场景）。
 * 仅允许真实 JPEG / PNG / WebP 二进制（魔数校验，严禁 SVG / HTML），单图上限 256 KB。
 */
@Service
public class AvatarService {

    public static final int MAX_AVATAR_BYTES = 262_144;

    private final JdbcTemplate jdbcTemplate;
    private final AuthService authService;
    private final Clock clock;

    public AvatarService(JdbcTemplate jdbcTemplate, AuthService authService, Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.authService = authService;
        this.clock = clock;
    }

    public record AvatarData(
            String contentType,
            byte[] bytes,
            String sha256,
            long updatedAtEpochMs
    ) {}

    public byte[] readBounded(InputStream input) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(16_384, MAX_AVATAR_BYTES));
        byte[] buf = new byte[8192];
        int total = 0;
        int n;
        while ((n = input.read(buf)) != -1) {
            total += n;
            if (total > MAX_AVATAR_BYTES) {
                throw new ApiException(
                        HttpStatus.PAYLOAD_TOO_LARGE,
                        "AVATAR_TOO_LARGE",
                        "头像文件超过 256 KB 上限，请压缩后再试"
                );
            }
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    @Transactional
    public UserInfo saveAvatar(AuthContext ctx, byte[] imageBytes) {
        if (imageBytes == null || imageBytes.length == 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "EMPTY_AVATAR", "未读取到头像图片内容");
        }
        if (imageBytes.length > MAX_AVATAR_BYTES) {
            throw new ApiException(
                    HttpStatus.PAYLOAD_TOO_LARGE,
                    "AVATAR_TOO_LARGE",
                    "头像文件超过 256 KB 上限，请压缩后再试"
            );
        }
        String contentType = sniffAllowedImageType(imageBytes);
        if (contentType == null) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_AVATAR_IMAGE",
                    "仅支持 JPG、PNG 或 WebP 格式头像图片"
            );
        }
        String sha256 = CryptoUtil.sha256Hex(imageBytes);
        long now = clock.millis();
        int updated = jdbcTemplate.update(
                """
                UPDATE user_avatars
                SET content_type = ?, image_bytes = ?, sha256 = ?, size_bytes = ?, updated_at_ms = ?
                WHERE user_id = ?
                """,
                contentType, imageBytes, sha256, imageBytes.length, now, ctx.userId()
        );
        if (updated == 0) {
            try {
                jdbcTemplate.update(
                        """
                        INSERT INTO user_avatars (user_id, content_type, image_bytes, sha256, size_bytes, updated_at_ms)
                        VALUES (?, ?, ?, ?, ?, ?)
                        """,
                        ctx.userId(), contentType, imageBytes, sha256, imageBytes.length, now
                );
            } catch (DuplicateKeyException ignored) {
                jdbcTemplate.update(
                        """
                        UPDATE user_avatars
                        SET content_type = ?, image_bytes = ?, sha256 = ?, size_bytes = ?, updated_at_ms = ?
                        WHERE user_id = ?
                        """,
                        contentType, imageBytes, sha256, imageBytes.length, now, ctx.userId()
                );
            }
        }
        jdbcTemplate.update(
                "UPDATE users SET profile_updated_at_ms = ? WHERE id = ? AND deleted_at_ms IS NULL",
                now, ctx.userId()
        );
        return authService.getProfile(ctx);
    }

    @Transactional(readOnly = true)
    public Optional<AvatarData> getAvatar(AuthContext ctx) {
        List<AvatarData> rows = jdbcTemplate.query(
                """
                SELECT content_type, image_bytes, sha256, updated_at_ms
                FROM user_avatars
                WHERE user_id = ?
                """,
                (rs, rowNum) -> new AvatarData(
                        rs.getString("content_type"),
                        rs.getBytes("image_bytes"),
                        rs.getString("sha256"),
                        rs.getLong("updated_at_ms")
                ),
                ctx.userId()
        );
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    @Transactional
    public UserInfo deleteAvatar(AuthContext ctx) {
        int deleted = jdbcTemplate.update("DELETE FROM user_avatars WHERE user_id = ?", ctx.userId());
        if (deleted > 0) {
            jdbcTemplate.update(
                    "UPDATE users SET profile_updated_at_ms = ? WHERE id = ? AND deleted_at_ms IS NULL",
                    clock.millis(), ctx.userId()
            );
        }
        return authService.getProfile(ctx);
    }

    public static String sniffAllowedImageType(byte[] b) {
        if (b == null) return null;
        if (b.length >= 3
                && (b[0] & 0xFF) == 0xFF
                && (b[1] & 0xFF) == 0xD8
                && (b[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (b.length >= 8
                && (b[0] & 0xFF) == 0x89
                && b[1] == 0x50
                && b[2] == 0x4E
                && b[3] == 0x47
                && b[4] == 0x0D
                && b[5] == 0x0A
                && b[6] == 0x1A
                && b[7] == 0x0A) {
            return "image/png";
        }
        if (b.length >= 12
                && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
            return "image/webp";
        }
        return null;
    }
}
