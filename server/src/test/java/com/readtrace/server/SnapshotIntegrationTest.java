package com.readtrace.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.readtrace.server.auth.DefaultOtpMailSender;
import com.readtrace.server.maintenance.MaintenanceCleanupService;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SnapshotIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DefaultOtpMailSender otpMailSender;

    @Autowired
    private MaintenanceCleanupService cleanupService;

    @BeforeEach
    void resetDatabase() {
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
                                {"email":"%s","code":"%s","deviceName":"SnapTest"}
                                """.formatted(email, code)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("accessToken").asText();
    }

    @Test
    void snapshotCreateModifyRestoreWithSafetyBackupAndUserIsolation() throws Exception {
        String alice = login("snap-alice@example.com");
        String bob = login("snap-bob@example.com");

        // 1. V2 迁移已登记
        Integer v2Count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM schema_migrations WHERE version = 'V2'", Integer.class
        );
        assertThat(v2Count).isEqualTo(1);

        // 2. Alice 推送初始书籍和笔记
        mockMvc.perform(post("/sync/push")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "cursor": 0,
                                  "changes": [
                                    { "entityType": "books", "syncId": "b-1", "baseRev": 0, "updatedAtEpochMs": 1000, "payload": { "title": "百年孤独", "status": "reading" } },
                                    { "entityType": "notes", "syncId": "n-1", "baseRev": 0, "updatedAtEpochMs": 1100, "payload": { "bookSyncId": "b-1", "content": "初版笔记" } }
                                  ]
                                }
                                """))
                .andExpect(status().isOk());

        // 3. 创建快照
        MvcResult createRes = mockMvc.perform(post("/sync/snapshots")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"label":"改版前备份"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.label").value("改版前备份"))
                .andExpect(jsonPath("$.recordCount").value(2))
                .andExpect(jsonPath("$.sizeBytes").isNumber())
                .andReturn();
        long snapId = objectMapper.readTree(createRes.getResponse().getContentAsString()).get("id").asLong();

        // 4. 导出兼容 BackupHelper schemaVersion 6
        MvcResult exportRes = mockMvc.perform(get("/sync/export")
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("readtrace-export.json")))
                .andReturn();
        JsonNode exportRoot = objectMapper.readTree(exportRes.getResponse().getContentAsByteArray());
        assertThat(exportRoot.get("schemaVersion").asInt()).isEqualTo(6);
        assertThat(exportRoot.get("worksCount").asInt()).isEqualTo(1);
        assertThat(exportRoot.get("notesCount").asInt()).isEqualTo(1);
        assertThat(exportRoot.get("works").get(0).get("title").asText()).isEqualTo("百年孤独");
        assertThat(exportRoot.get("works").get(0).get("notes").get(0).get("content").asText()).isEqualTo("初版笔记");

        // 5. Bob 无法恢复 Alice 的快照
        mockMvc.perform(post("/sync/snapshots/" + snapId + "/restore")
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("SNAPSHOT_NOT_FOUND"));

        // 6. Alice 误改书籍并新增另一本书 b-2
        mockMvc.perform(post("/sync/push")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "cursor": 2,
                                  "changes": [
                                    { "entityType": "books", "syncId": "b-1", "baseRev": 1, "updatedAtEpochMs": 2000, "payload": { "title": "误改标题" } },
                                    { "entityType": "books", "syncId": "b-2", "baseRev": 0, "updatedAtEpochMs": 2100, "payload": { "title": "多余书籍" } }
                                  ]
                                }
                                """))
                .andExpect(status().isOk());

        // 6.5. 查询快照详情与差异（含隔离校验）
        mockMvc.perform(get("/sync/snapshots/" + snapId)
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("SNAPSHOT_NOT_FOUND"));

        mockMvc.perform(get("/sync/snapshots/" + snapId)
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entityCounts.books").value(1))
                .andExpect(jsonPath("$.entityCounts.notes").value(1))
                .andExpect(jsonPath("$.currentEntityCounts.books").value(2))
                .andExpect(jsonPath("$.addedSinceSnapshot").value(1))
                .andExpect(jsonPath("$.modifiedSinceSnapshot").value(1))
                .andExpect(jsonPath("$.removedSinceSnapshot").value(0))
                .andExpect(jsonPath("$.sampleAddedBooks[0]").value("多余书籍"))
                .andExpect(jsonPath("$.sampleModifiedBooks[0]").value("误改标题"));

        // 7. 恢复快照 → 自动打安全备份，b-1 复原、b-2 墓碑化
        mockMvc.perform(post("/sync/snapshots/" + snapId + "/restore")
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.restoredRecords").value(2))
                .andExpect(jsonPath("$.tombstonedRecords").value(1))
                .andExpect(jsonPath("$.safetySnapshotId").isNumber());

        // 列表现在应有 2 份快照（含恢复前自动备份）
        mockMvc.perform(get("/sync/snapshots")
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.snapshots.length()").value(2));

        // 校验拉取结果收敛到快照状态
        MvcResult statsRes = mockMvc.perform(get("/sync/stats")
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeRecords").value(2))
                .andExpect(jsonPath("$.tombstoneRecords").value(1))
                .andReturn();
        assertThat(objectMapper.readTree(statsRes.getResponse().getContentAsString()).get("cursor").asLong()).isGreaterThan(4L);

        String restoredTitle = jdbcTemplate.queryForObject(
                "SELECT payload_json FROM sync_records WHERE entity_type = 'books' AND sync_id = 'b-1'",
                String.class
        );
        assertThat(restoredTitle).contains("百年孤独").doesNotContain("误改标题");
    }

    @Test
    void snapshotsAutoEvictOldestBeyondTen() throws Exception {
        String alice = login("snap-limit@example.com");

        for (int i = 1; i <= 12; i++) {
            mockMvc.perform(post("/sync/snapshots")
                            .header("Authorization", "Bearer " + alice)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"label":"快照-%d"}
                                    """.formatted(i)))
                    .andExpect(status().isOk());
        }

        MvcResult listRes = mockMvc.perform(get("/sync/snapshots")
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.snapshots.length()").value(10))
                .andExpect(jsonPath("$.maxRetention").value(10))
                .andReturn();
        JsonNode snaps = objectMapper.readTree(listRes.getResponse().getContentAsString()).get("snapshots");
        assertThat(snaps.get(0).get("label").asText()).isEqualTo("快照-12");
        assertThat(snaps.get(9).get("label").asText()).isEqualTo("快照-3");

        // MaintenanceCleanupService 定时清理同样保持幂等
        var report = cleanupService.cleanupExpiredData();
        assertThat(report.deletedSnapshots()).isZero();
    }
}
