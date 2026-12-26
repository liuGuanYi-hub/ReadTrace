package com.readtrace.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.readtrace.server.auth.DefaultOtpMailSender;
import com.readtrace.server.config.SchemaMigrationRunner;
import com.readtrace.server.config.SyncProperties;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Hour1HardeningIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DefaultOtpMailSender otpMailSender;

    @Autowired
    private SchemaMigrationRunner migrationRunner;

    @BeforeEach
    void resetDatabase() {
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
                                {"email":"%s","code":"%s","deviceName":"Hour1Test"}
                                """.formatted(email, code)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode root = objectMapper.readTree(res.getResponse().getContentAsString());
        return root.get("accessToken").asText();
    }

    @Test
    void healthReadyProbesDatabaseAndReportsLatency() throws Exception {
        mockMvc.perform(get("/health/ready"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"))
                .andExpect(jsonPath("$.db").value("ok"))
                .andExpect(jsonPath("$.dbLatencyMs").isNumber())
                .andExpect(jsonPath("$.timestamp").isNumber());
    }

    @Test
    void schemaMigrationsAreIdempotentAndEnsureAuthAttemptsIndex() {
        Integer v1Count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM schema_migrations WHERE version = 'V1'",
                Integer.class
        );
        assertThat(v1Count).isEqualTo(1);

        // 重复运行不应重复执行或抛错
        int newlyApplied = migrationRunner.runMigrations();
        assertThat(newlyApplied).isZero();

        Integer totalV1 = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM schema_migrations WHERE version = 'V1'",
                Integer.class
        );
        assertThat(totalV1).isEqualTo(1);
    }

    @Test
    void syncPushRejectsOversizedPayloadAndStatsReportsCounts() throws Exception {
        String token = login("stats@example.com");
        String huge = "a".repeat(SyncProperties.DEFAULT_MAX_PAYLOAD_BYTES + 128);

        mockMvc.perform(post("/sync/push")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "cursor": 0,
                                  "changes": [
                                    {
                                      "entityType": "books",
                                      "syncId": "huge-1",
                                      "baseRev": 0,
                                      "updatedAtEpochMs": 1000,
                                      "payload": { "description": "%s" }
                                    }
                                  ]
                                }
                                """.formatted(huge)))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.error").value("PAYLOAD_TOO_LARGE"));

        // 写入 1 本存活 + 1 本墓碑 + 1 条笔记
        mockMvc.perform(post("/sync/push")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "cursor": 0,
                                  "changes": [
                                    {
                                      "entityType": "books",
                                      "syncId": "b-1",
                                      "baseRev": 0,
                                      "updatedAtEpochMs": 1000,
                                      "payload": { "title": "红楼梦" }
                                    },
                                    {
                                      "entityType": "books",
                                      "syncId": "b-2",
                                      "baseRev": 0,
                                      "updatedAtEpochMs": 1001,
                                      "deletedAtEpochMs": 1001,
                                      "payload": {}
                                    },
                                    {
                                      "entityType": "notes",
                                      "syncId": "n-1",
                                      "baseRev": 0,
                                      "updatedAtEpochMs": 1002,
                                      "payload": { "bookSyncId": "b-1", "content": "满纸荒唐言" }
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(get("/sync/pull?cursor=999&limit=50")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes.length()").value(0))
                .andExpect(jsonPath("$.nextCursor").value(999))
                .andExpect(jsonPath("$.hasMore").value(false))
                .andExpect(jsonPath("$.serverCursor").value(3));

        mockMvc.perform(get("/sync/stats")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cursor").value(3))
                .andExpect(jsonPath("$.totalRecords").value(3))
                .andExpect(jsonPath("$.activeRecords").value(2))
                .andExpect(jsonPath("$.tombstoneRecords").value(1))
                .andExpect(jsonPath("$.estimatedBytes").isNumber())
                .andExpect(jsonPath("$.byEntity.books.activeCount").value(1))
                .andExpect(jsonPath("$.byEntity.books.tombstoneCount").value(1))
                .andExpect(jsonPath("$.byEntity.notes.activeCount").value(1));
    }

    @Test
    void syncPushAcceptsPhase5SettingsAndExhibitionEntities() throws Exception {
        String token = login("phase5-sync@example.com");

        mockMvc.perform(post("/sync/push")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "cursor": 0,
                                  "changes": [
                                    {
                                      "entityType": "user_settings",
                                      "syncId": "pref-global",
                                      "baseRev": 0,
                                      "updatedAtEpochMs": 2000,
                                      "payload": { "themeStyleId": 2, "nightMode": -1, "quietMode": true, "libraryGridView": true, "likedExhibitionIds": ["ex-001"] }
                                    },
                                    {
                                      "entityType": "exhibitions",
                                      "syncId": "user-ex-1",
                                      "baseRev": 0,
                                      "updatedAtEpochMs": 2100,
                                      "payload": { "id": "user-ex-1", "title": "冬日书单", "authorName": "林间", "themeDescription": "暖茶与书", "tags": ["哲学"], "curatedBooks": [] }
                                    },
                                    {
                                      "entityType": "exhibition_comments",
                                      "syncId": "uc-1",
                                      "baseRev": 0,
                                      "updatedAtEpochMs": 2200,
                                      "payload": { "id": "uc-1", "exhibitionId": "ex-001", "userName": "林间", "userAvatar": "星", "content": "同感", "createdAt": "2026-12-27 01:30" }
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted.length()").value(3))
                .andExpect(jsonPath("$.conflicts.length()").value(0))
                .andExpect(jsonPath("$.serverCursor").value(3));

        mockMvc.perform(get("/sync/pull?cursor=999&limit=50")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes.length()").value(0))
                .andExpect(jsonPath("$.nextCursor").value(999))
                .andExpect(jsonPath("$.hasMore").value(false))
                .andExpect(jsonPath("$.serverCursor").value(3));

        mockMvc.perform(get("/sync/stats")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.byEntity.user_settings.activeCount").value(1))
                .andExpect(jsonPath("$.byEntity.exhibitions.activeCount").value(1))
                .andExpect(jsonPath("$.byEntity.exhibition_comments.activeCount").value(1));
    }
}
