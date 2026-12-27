package com.readtrace.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.readtrace.server.auth.DefaultOtpMailSender;
import com.readtrace.server.sync.BookCoverService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BookCoverIntegrationTest {

    private static final byte[] SAMPLE_JPEG = new byte[]{
            (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10, 'J', 'F', 'I', 'F', 0x00, 0x01
    };

    private static final byte[] SAMPLE_PNG = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D
    };

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DefaultOtpMailSender otpMailSender;

    @BeforeEach
    void resetDatabase() {
        jdbcTemplate.update("DELETE FROM user_book_covers");
        jdbcTemplate.update("DELETE FROM user_avatars");
        jdbcTemplate.update("DELETE FROM share_links");
        jdbcTemplate.update("DELETE FROM sync_snapshots");
        jdbcTemplate.update("DELETE FROM sync_records");
        jdbcTemplate.update("DELETE FROM sessions");
        jdbcTemplate.update("DELETE FROM otp_codes");
        jdbcTemplate.update("DELETE FROM auth_attempts");
        jdbcTemplate.update("DELETE FROM users");
        otpMailSender.clearCapturedOtpForTest();
    }

    private String login(String email) throws Exception {
        mockMvc.perform(post("/auth/otp/send")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","purpose":"login"}
                                """.formatted(email)))
                .andExpect(status().isOk());
        String code = otpMailSender.getCapturedOtpForTest(email);
        MvcResult res = mockMvc.perform(post("/auth/otp/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","code":"%s","deviceName":"CoverTest"}
                                """.formatted(email, code)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode root = objectMapper.readTree(res.getResponse().getContentAsString());
        return root.get("accessToken").asText();
    }

    @Test
    void v5MigrationRecordedAndEndpointsRequireAuth() throws Exception {
        Integer v5Count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM schema_migrations WHERE version = 'V5'",
                Integer.class
        );
        assertThat(v5Count).isEqualTo(1);

        mockMvc.perform(get("/sync/covers/abc12345678")).andExpect(status().isUnauthorized());
        mockMvc.perform(put("/sync/covers/abc12345678").contentType(MediaType.IMAGE_JPEG).content(SAMPLE_JPEG))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/sync/covers/abc12345678")).andExpect(status().isUnauthorized());
    }

    @Test
    void uploadIdempotencyEtagIsolationDeleteAndAccountCascade() throws Exception {
        String tokenA = login("cover-a@example.com");
        String tokenB = login("cover-b@example.com");
        String coverId = "0123456789abcdef0123456789abcdef";

        MvcResult upload1 = mockMvc.perform(put("/sync/covers/" + coverId)
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.IMAGE_JPEG)
                        .content(SAMPLE_JPEG))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coverId").value(coverId))
                .andExpect(jsonPath("$.coverKey").value("rtcover://" + coverId))
                .andExpect(jsonPath("$.contentType").value("image/jpeg"))
                .andExpect(jsonPath("$.sizeBytes").value(SAMPLE_JPEG.length))
                .andReturn();
        String etag = "\"" + objectMapper.readTree(upload1.getResponse().getContentAsString()).get("sha256").asText() + "\"";

        // 幂等重复上传不会报错或产生重复行
        mockMvc.perform(put("/sync/covers/" + coverId)
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.IMAGE_PNG)
                        .content(SAMPLE_PNG))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contentType").value("image/jpeg"));
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_book_covers", Integer.class)).isEqualTo(1);

        // 隔离：用户 B 不能读或删用户 A 的封面
        mockMvc.perform(get("/sync/covers/" + coverId).header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/sync/covers/" + coverId).header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deleted").value(false));

        // 读取返回原字节 + 安全响应头 + ETag 304
        mockMvc.perform(get("/sync/covers/" + coverId).header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/jpeg"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("ETag", etag))
                .andExpect(content().bytes(SAMPLE_JPEG));

        mockMvc.perform(get("/sync/covers/" + coverId)
                        .header("Authorization", "Bearer " + tokenA)
                        .header("If-None-Match", etag))
                .andExpect(status().isNotModified());

        // 非法 ID / 非法格式 / 超限均被拦截
        mockMvc.perform(put("/sync/covers/bad").header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.IMAGE_JPEG).content(SAMPLE_JPEG))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/sync/covers/validid12345").header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.TEXT_HTML).content("<svg/>".getBytes(StandardCharsets.UTF_8)))
                .andExpect(status().isBadRequest());
        byte[] oversized = new byte[BookCoverService.MAX_COVER_BYTES + 1];
        oversized[0] = (byte) 0xFF;
        oversized[1] = (byte) 0xD8;
        oversized[2] = (byte) 0xFF;
        mockMvc.perform(put("/sync/covers/oversized123").header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.IMAGE_JPEG).content(oversized))
                .andExpect(status().isPayloadTooLarge());

        // 删除后再读返回 404
        mockMvc.perform(delete("/sync/covers/" + coverId).header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deleted").value(true));
        mockMvc.perform(get("/sync/covers/" + coverId).header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isNotFound());

        // 注销账号级联清理 user_book_covers
        mockMvc.perform(put("/sync/covers/cascade12345").header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.IMAGE_PNG).content(SAMPLE_PNG))
                .andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_book_covers", Integer.class)).isEqualTo(1);
        mockMvc.perform(delete("/auth/account").header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_book_covers", Integer.class)).isZero();
    }
}
