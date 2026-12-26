package com.readtrace.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.readtrace.server.auth.AvatarService;
import com.readtrace.server.auth.DefaultOtpMailSender;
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
class AvatarIntegrationTest {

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
                                {"email":"%s","code":"%s","deviceName":"AvatarTest"}
                                """.formatted(email, code)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode root = objectMapper.readTree(res.getResponse().getContentAsString());
        return root.get("accessToken").asText();
    }

    @Test
    void v4MigrationRecordedAndEndpointsRequireAuth() throws Exception {
        Integer v4Count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM schema_migrations WHERE version = 'V4'",
                Integer.class
        );
        assertThat(v4Count).isEqualTo(1);

        mockMvc.perform(get("/auth/avatar"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(put("/auth/avatar").contentType(MediaType.IMAGE_JPEG).content(SAMPLE_JPEG))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/auth/avatar"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void uploadFetchEtagReplaceDeleteAndIsolateBetweenUsers() throws Exception {
        String tokenA = login("avatar-a@example.com");
        String tokenB = login("avatar-b@example.com");

        // 初始无自定义头像
        mockMvc.perform(get("/auth/avatar").header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/auth/me").header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarUpdatedAtEpochMs").doesNotExist());

        // 上传 JPEG
        MvcResult uploadRes = mockMvc.perform(put("/auth/avatar")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.IMAGE_JPEG)
                        .content(SAMPLE_JPEG))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarUpdatedAtEpochMs").isNumber())
                .andReturn();
        long updatedAt = objectMapper.readTree(uploadRes.getResponse().getContentAsString())
                .get("avatarUpdatedAtEpochMs").asLong();
        assertThat(updatedAt).isPositive();

        // /auth/me 携带 avatarUpdatedAtEpochMs
        mockMvc.perform(get("/auth/me").header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarUpdatedAtEpochMs").value(updatedAt));

        // 用户 B 看不到用户 A 头像（严格隔离）
        mockMvc.perform(get("/auth/avatar").header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());

        // GET /auth/avatar 返回原字节与安全响应头
        MvcResult fetchRes = mockMvc.perform(get("/auth/avatar").header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_JPEG))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().exists("ETag"))
                .andReturn();
        assertThat(fetchRes.getResponse().getContentAsByteArray()).isEqualTo(SAMPLE_JPEG);
        String etag = fetchRes.getResponse().getHeader("ETag");

        // If-None-Match 命中 304
        mockMvc.perform(get("/auth/avatar")
                        .header("Authorization", "Bearer " + tokenA)
                        .header("If-None-Match", etag))
                .andExpect(status().isNotModified())
                .andExpect(header().string("ETag", etag));

        // 替换为 PNG（魔数校验识别为 image/png）
        mockMvc.perform(put("/auth/avatar")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .content(SAMPLE_PNG))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarUpdatedAtEpochMs").isNumber());

        mockMvc.perform(get("/auth/avatar").header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG))
                .andExpect(content().bytes(SAMPLE_PNG));

        // 删除恢复单字头像
        mockMvc.perform(delete("/auth/avatar").header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatarUpdatedAtEpochMs").doesNotExist());

        mockMvc.perform(get("/auth/avatar").header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isNotFound());
    }

    @Test
    void rejectsSvgEmptyAndOversizedAvatarsAndCleansUpOnDeleteAccount() throws Exception {
        String token = login("avatar-sec@example.com");

        // 严禁 SVG / HTML（防止存储型 XSS）
        byte[] svg = "<svg xmlns='http://www.w3.org/2000/svg'><script>alert(1)</script></svg>"
                .getBytes(StandardCharsets.UTF_8);
        mockMvc.perform(put("/auth/avatar")
                        .header("Authorization", "Bearer " + token)
                        .contentType("image/svg+xml")
                        .content(svg))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_AVATAR_IMAGE"));

        // 空请求体拒绝
        mockMvc.perform(put("/auth/avatar")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.IMAGE_JPEG)
                        .content(new byte[0]))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("EMPTY_AVATAR"));

        // 超限拒绝（256 KB + 1 byte）
        byte[] oversized = new byte[AvatarService.MAX_AVATAR_BYTES + 1];
        oversized[0] = (byte) 0xFF;
        oversized[1] = (byte) 0xD8;
        oversized[2] = (byte) 0xFF;
        mockMvc.perform(put("/auth/avatar")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.IMAGE_JPEG)
                        .content(oversized))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.error").value("AVATAR_TOO_LARGE"));

        // 合法上传后注销账号，应同步删除 user_avatars 行
        mockMvc.perform(put("/auth/avatar")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.IMAGE_JPEG)
                        .content(SAMPLE_JPEG))
                .andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_avatars", Integer.class)).isEqualTo(1);

        mockMvc.perform(delete("/auth/account").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_avatars", Integer.class)).isZero();
    }
}
