package com.readtrace.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.readtrace.server.auth.DefaultOtpMailSender;
import com.readtrace.server.common.CryptoUtil;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ReadTraceApiIntegrationTest {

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
        jdbcTemplate.update("DELETE FROM sync_records");
        jdbcTemplate.update("DELETE FROM sessions");
        jdbcTemplate.update("DELETE FROM otp_codes");
        jdbcTemplate.update("DELETE FROM auth_attempts");
        jdbcTemplate.update("DELETE FROM users");
        otpMailSender.clearCapturedOtpForTest();
    }

    private JsonNode loginWithOtp(String email) throws Exception {
        mockMvc.perform(post("/auth/otp/send")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","purpose":"login"}
                                """.formatted(email)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sent").value(true))
                .andExpect(jsonPath("$.code").doesNotExist());

        String code = otpMailSender.getCapturedOtpForTest(email);
        assertThat(code).matches("^\\d{6}$");

        MvcResult verify = mockMvc.perform(post("/auth/otp/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","code":"%s","deviceName":"JUnit-Phone"}
                                """.formatted(email, code)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty())
                .andExpect(jsonPath("$.user.email").value(email))
                .andReturn();

        return objectMapper.readTree(verify.getResponse().getContentAsString());
    }

    @Test
    void healthEndpointReturnsOk() throws Exception {
        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"))
                .andExpect(jsonPath("$.service").value("readtrace-sync-server"));
    }

    @Test
    void protectedEndpointsRejectMissingOrInvalidToken() throws Exception {
        mockMvc.perform(get("/sync/pull"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED"));

        mockMvc.perform(post("/sync/push")
                        .header("Authorization", "Bearer invalid-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"cursor":0,"changes":[]}
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void otpFlowEnforcesCooldownLocksAfterMaxAttemptsAndStoresOnlyHashes() throws Exception {
        String email = "reader@example.com";
        mockMvc.perform(post("/auth/otp/send")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s"}
                                """.formatted(email)))
                .andExpect(status().isOk());

        // 60s 冷却拦截
        mockMvc.perform(post("/auth/otp/send")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s"}
                                """.formatted(email)))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").value("OTP_COOLDOWN"));

        // 连续 4 次错误 → INVALID_OTP；第 5 次 → OTP_LOCKED
        String realCode = otpMailSender.getCapturedOtpForTest(email);
        String wrongCode = "000000".equals(realCode) ? "999999" : "000000";
        for (int i = 0; i < 4; i++) {
            mockMvc.perform(post("/auth/otp/verify")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"email":"%s","code":"%s"}
                                    """.formatted(email, wrongCode)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("INVALID_OTP"));
        }
        mockMvc.perform(post("/auth/otp/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","code":"%s"}
                                """.formatted(email, wrongCode)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("OTP_LOCKED"));

        // 锁定后即使用正确验证码也无法通过
        mockMvc.perform(post("/auth/otp/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","code":"%s"}
                                """.formatted(email, realCode)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("OTP_NOT_FOUND"));

        // 验证数据库仅保存哈希而非明文验证码
        String storedHash = jdbcTemplate.queryForObject("SELECT code_hash FROM otp_codes LIMIT 1", String.class);
        assertThat(storedHash).hasSize(64).isNotEqualTo(realCode);
    }

    @Test
    void refreshRotatesTokensAndLogoutRevokesSession() throws Exception {
        JsonNode auth = loginWithOtp("rotate@example.com");
        String accessToken = auth.get("accessToken").asText();
        String refreshToken = auth.get("refreshToken").asText();

        // 数据库仅存储 token 的 SHA-256 哈希
        String storedHash = jdbcTemplate.queryForObject("SELECT access_token_hash FROM sessions LIMIT 1", String.class);
        assertThat(storedHash).isEqualTo(CryptoUtil.sha256Hex(accessToken)).isNotEqualTo(accessToken);

        // 刷新令牌并验证旧 refresh/access 失效
        MvcResult refreshed = mockMvc.perform(post("/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"refreshToken":"%s"}
                                """.formatted(refreshToken)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode nextAuth = objectMapper.readTree(refreshed.getResponse().getContentAsString());
        String newAccess = nextAuth.get("accessToken").asText();
        String newRefresh = nextAuth.get("refreshToken").asText();
        assertThat(newAccess).isNotEqualTo(accessToken);
        assertThat(newRefresh).isNotEqualTo(refreshToken);

        mockMvc.perform(post("/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"refreshToken":"%s"}
                                """.formatted(refreshToken)))
                .andExpect(status().isUnauthorized());

        // 登出后当前 accessToken 立即失效
        mockMvc.perform(post("/auth/logout")
                        .header("Authorization", "Bearer " + newAccess))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.loggedOut").value(true));

        mockMvc.perform(get("/sync/pull")
                        .header("Authorization", "Bearer " + newAccess))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void syncPushPullHandlesInsertUpdateIdempotencyConflictTombstoneAndUserIsolation() throws Exception {
        String tokenA = loginWithOtp("alice@example.com").get("accessToken").asText();
        String tokenB = loginWithOtp("bob@example.com").get("accessToken").asText();

        // 1. Alice 首次推送一本书与一条笔记
        mockMvc.perform(post("/sync/push")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "cursor": 0,
                                  "changes": [
                                    {
                                      "entityType": "books",
                                      "syncId": "book-uuid-1",
                                      "baseRev": 0,
                                      "updatedAtEpochMs": 1000,
                                      "deletedAtEpochMs": null,
                                      "payload": { "title": "百年孤独", "status": "reading" }
                                    },
                                    {
                                      "entityType": "notes",
                                      "syncId": "note-uuid-1",
                                      "baseRev": 0,
                                      "updatedAtEpochMs": 1100,
                                      "deletedAtEpochMs": null,
                                      "payload": { "bookSyncId": "book-uuid-1", "content": "生命中真正重要的不是你遭遇了什么" }
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted.length()").value(2))
                .andExpect(jsonPath("$.conflicts.length()").value(0))
                .andExpect(jsonPath("$.serverCursor").value(2))
                .andExpect(jsonPath("$.accepted[0].rev").value(1));

        // 2. 幂等重推同一变更不升 rev/seq
        mockMvc.perform(post("/sync/push")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "cursor": 2,
                                  "changes": [
                                    {
                                      "entityType": "books",
                                      "syncId": "book-uuid-1",
                                      "baseRev": 1,
                                      "updatedAtEpochMs": 1000,
                                      "deletedAtEpochMs": null,
                                      "payload": { "status": "reading", "title": "百年孤独" }
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted[0].rev").value(1))
                .andExpect(jsonPath("$.serverCursor").value(2));

        // 3. 乐观锁更新成功（baseRev=1 -> rev=2, seq=3）
        mockMvc.perform(post("/sync/push")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "cursor": 2,
                                  "changes": [
                                    {
                                      "entityType": "books",
                                      "syncId": "book-uuid-1",
                                      "baseRev": 1,
                                      "updatedAtEpochMs": 2000,
                                      "deletedAtEpochMs": null,
                                      "payload": { "title": "百年孤独", "status": "finished", "rating": 9.8 }
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted[0].rev").value(2))
                .andExpect(jsonPath("$.serverCursor").value(3));

        // 4. 过期 baseRev 推送触发 conflict（不覆盖服务端最新记录）
        mockMvc.perform(post("/sync/push")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "cursor": 1,
                                  "changes": [
                                    {
                                      "entityType": "books",
                                      "syncId": "book-uuid-1",
                                      "baseRev": 1,
                                      "updatedAtEpochMs": 1900,
                                      "deletedAtEpochMs": null,
                                      "payload": { "title": "旧冲突版本" }
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted.length()").value(0))
                .andExpect(jsonPath("$.conflicts.length()").value(1))
                .andExpect(jsonPath("$.conflicts[0].reason").value("REV_MISMATCH"))
                .andExpect(jsonPath("$.conflicts[0].serverRecord.rev").value(2))
                .andExpect(jsonPath("$.conflicts[0].serverRecord.payload.status").value("finished"));

        // 5. 墓碑删除推送（baseRev=2 -> rev=3, seq=4）
        mockMvc.perform(post("/sync/push")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "cursor": 3,
                                  "changes": [
                                    {
                                      "entityType": "books",
                                      "syncId": "book-uuid-1",
                                      "baseRev": 2,
                                      "updatedAtEpochMs": 3000,
                                      "deletedAtEpochMs": 3000,
                                      "payload": {}
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted[0].rev").value(3))
                .andExpect(jsonPath("$.accepted[0].deletedAtEpochMs").value(3000));

        // 6. 游标分页拉取（limit=1），应按 seq ASC 返回且包含墓碑
        mockMvc.perform(get("/sync/pull?cursor=0&limit=1")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes.length()").value(1))
                .andExpect(jsonPath("$.changes[0].syncId").value("note-uuid-1"))
                .andExpect(jsonPath("$.hasMore").value(true))
                .andExpect(jsonPath("$.nextCursor").value(2));

        mockMvc.perform(get("/sync/pull?cursor=2&limit=10")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes.length()").value(1))
                .andExpect(jsonPath("$.changes[0].syncId").value("book-uuid-1"))
                .andExpect(jsonPath("$.changes[0].deletedAtEpochMs").value(3000))
                .andExpect(jsonPath("$.hasMore").value(false))
                .andExpect(jsonPath("$.nextCursor").value(4));

        // 7. 用户隔离：Bob 看不到 Alice 的任何记录
        mockMvc.perform(get("/sync/pull?cursor=0")
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes.length()").value(0))
                .andExpect(jsonPath("$.nextCursor").value(0));

        // 8. 非法 entityType 返回 400
        mockMvc.perform(post("/sync/push")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "cursor": 4,
                                  "changes": [
                                    {
                                      "entityType": "unknown_table",
                                      "syncId": "x-1",
                                      "baseRev": 0,
                                      "updatedAtEpochMs": 4000,
                                      "payload": {}
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_ENTITY_TYPE"));
    }

    @Test
    void deleteAccountRemovesAllUserDataAndRevokesAccess() throws Exception {
        String token = loginWithOtp("bye@example.com").get("accessToken").asText();

        mockMvc.perform(post("/sync/push")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "cursor": 0,
                                  "changes": [
                                    {
                                      "entityType": "books",
                                      "syncId": "b-bye",
                                      "baseRev": 0,
                                      "updatedAtEpochMs": 1000,
                                      "payload": { "title": "再见" }
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/auth/account")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deleted").value(true));

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM sessions", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM sync_records", Integer.class)).isZero();

        mockMvc.perform(get("/sync/pull")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void profileAndSessionsWorkWithUserIsolation() throws Exception {
        JsonNode phone = loginWithOtp("profile@example.com");
        String phoneToken = phone.get("accessToken").asText();

        // 再用密码注册一个同邮箱？先测第二设备登录（用不同测试用户隔离）
        String bobToken = loginWithOtp("other@example.com").get("accessToken").asText();

        // 更新个人资料
        mockMvc.perform(put("/auth/profile")
                        .header("Authorization", "Bearer " + phoneToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"nickname":"清风馆长","avatarKey":"time_capsule","bio":"安静记录每一部作品。"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nickname").value("清风馆长"))
                .andExpect(jsonPath("$.avatarKey").value("time_capsule"))
                .andExpect(jsonPath("$.bio").value("安静记录每一部作品。"))
                .andExpect(jsonPath("$.profileUpdatedAtEpochMs").isNumber());

        // GET /auth/me 与 /auth/refresh 均返回最新资料
        mockMvc.perform(get("/auth/me")
                        .header("Authorization", "Bearer " + phoneToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nickname").value("清风馆长"));

        // 非法 avatarKey 被拦截
        mockMvc.perform(put("/auth/profile")
                        .header("Authorization", "Bearer " + phoneToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"avatarKey":"../evil"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_AVATAR_KEY"));

        // 给同一账号再发一次 OTP 登录（模拟第二台设备），需先回退冷却时间戳
        jdbcTemplate.update("UPDATE otp_codes SET created_at_ms = created_at_ms - 120000 WHERE email = ?", "profile@example.com");
        String webToken = loginWithOtp("profile@example.com").get("accessToken").asText();

        MvcResult listRes = mockMvc.perform(get("/auth/sessions")
                        .header("Authorization", "Bearer " + webToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sessions.length()").value(2))
                .andReturn();
        JsonNode sessions = objectMapper.readTree(listRes.getResponse().getContentAsString()).get("sessions");
        long otherSessionId = -1L;
        for (JsonNode s : sessions) {
            if (!s.get("current").asBoolean()) otherSessionId = s.get("id").asLong();
        }
        assertThat(otherSessionId).isGreaterThan(0L);

        // Bob 不能撤销 Alice 的会话
        mockMvc.perform(delete("/auth/sessions/" + otherSessionId)
                        .header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isNotFound());

        // Alice 撤销另一台设备后，那台设备的令牌立即失效
        mockMvc.perform(delete("/auth/sessions/" + otherSessionId)
                        .header("Authorization", "Bearer " + webToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revoked").value(true));

        mockMvc.perform(get("/auth/me")
                        .header("Authorization", "Bearer " + phoneToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void passwordRegisterLoginLockoutAndChangeWorkSafely() throws Exception {
        // 错误邀请码被拒
        mockMvc.perform(post("/auth/register/password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"friend@example.com","password":"StrongPassword123","inviteCode":"wrong-code","nickname":"小友"}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("INVALID_INVITE_CODE"));

        // 正确邀请码注册成功，数据库仅存 PBKDF2 哈希
        MvcResult reg = mockMvc.perform(post("/auth/register/password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"friend@example.com","password":"StrongPassword123","inviteCode":"readtrace-test-invite","nickname":"小友","deviceName":"Web-Chrome"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.email").value("friend@example.com"))
                .andExpect(jsonPath("$.user.nickname").value("小友"))
                .andExpect(jsonPath("$.user.hasPassword").value(true))
                .andReturn();
        String token = objectMapper.readTree(reg.getResponse().getContentAsString()).get("accessToken").asText();

        String storedHash = jdbcTemplate.queryForObject(
                "SELECT password_hash FROM users WHERE email = ?", String.class, "friend@example.com"
        );
        assertThat(storedHash).startsWith("pbkdf2_sha256$").doesNotContain("StrongPassword123");

        // 重复注册被拒
        mockMvc.perform(post("/auth/register/password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"friend@example.com","password":"AnotherPassword123","inviteCode":"readtrace-test-invite"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("EMAIL_EXISTS"));

        // 密码登录成功
        mockMvc.perform(post("/auth/login/password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"friend@example.com","password":"StrongPassword123","deviceName":"Pixel-9"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.hasPassword").value(true));

        // 修改密码必须核对当前密码
        mockMvc.perform(post("/auth/password/set")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"currentPassword":"WrongOldPassword","newPassword":"NewPassword456"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_CURRENT_PASSWORD"));

        mockMvc.perform(post("/auth/password/set")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"currentPassword":"StrongPassword123","newPassword":"NewPassword456"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updated").value(true));

        // 连续 5 次密码错误触发锁定（第 6 次返回 429）
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/auth/login/password")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"email":"friend@example.com","password":"BadPassword"}
                                    """))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error").value("INVALID_CREDENTIALS"));
        }
        mockMvc.perform(post("/auth/login/password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"friend@example.com","password":"NewPassword456"}
                                """))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").value("PASSWORD_LOCKED"));

        // 锁定状态已持久化到 auth_attempts 表（重启不丢失）
        Integer lockedRows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM auth_attempts WHERE locked_until_ms > 0", Integer.class
        );
        assertThat(lockedRows).isEqualTo(1);
    }

    @Test
    void batchedPushHandlesInsertsUpdatesSameBatchDuplicateAndConflicts() throws Exception {
        String token = loginWithOtp("batch@example.com").get("accessToken").asText();

        // 1. 同批插入 books + notes，并包含同主键先增后改（insert -> update in same batch）
        mockMvc.perform(post("/sync/push")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "cursor": 0,
                                  "changes": [
                                    { "entityType": "books", "syncId": "b1", "baseRev": 0, "updatedAtEpochMs": 100, "payload": { "title": "旧题" } },
                                    { "entityType": "books", "syncId": "b2", "baseRev": 0, "updatedAtEpochMs": 101, "payload": { "title": "第二本" } },
                                    { "entityType": "notes", "syncId": "n1", "baseRev": 0, "updatedAtEpochMs": 102, "payload": { "body": "摘录" } },
                                    { "entityType": "books", "syncId": "b1", "baseRev": 1, "updatedAtEpochMs": 103, "payload": { "title": "新题" } }
                                  ]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted.length()").value(4))
                .andExpect(jsonPath("$.conflicts.length()").value(0))
                .andExpect(jsonPath("$.serverCursor").value(4))
                .andExpect(jsonPath("$.accepted[3].rev").value(2))
                .andExpect(jsonPath("$.accepted[3].payload.title").value("新题"));

        // 2. 混合批次：b1 正常更新(rev=2->3)、b2 冲突(baseRev=0!=1)、n1 幂等重推、n2 新增
        mockMvc.perform(post("/sync/push")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "cursor": 4,
                                  "changes": [
                                    { "entityType": "books", "syncId": "b1", "baseRev": 2, "updatedAtEpochMs": 200, "payload": { "title": "终题" } },
                                    { "entityType": "books", "syncId": "b2", "baseRev": 0, "updatedAtEpochMs": 201, "payload": { "title": "冲突版" } },
                                    { "entityType": "notes", "syncId": "n1", "baseRev": 1, "updatedAtEpochMs": 102, "payload": { "body": "摘录" } },
                                    { "entityType": "notes", "syncId": "n2", "baseRev": 0, "updatedAtEpochMs": 202, "payload": { "body": "新笔记" } }
                                  ]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted.length()").value(3))
                .andExpect(jsonPath("$.conflicts.length()").value(1))
                .andExpect(jsonPath("$.conflicts[0].serverRecord.syncId").value("b2"))
                .andExpect(jsonPath("$.serverCursor").value(6));

        // 3. 拉取核验最终落库结果与游标一致
        mockMvc.perform(get("/sync/pull")
                        .header("Authorization", "Bearer " + token)
                        .param("cursor", "0")
                        .param("limit", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes.length()").value(4))
                .andExpect(jsonPath("$.serverCursor").value(6))
                .andExpect(jsonPath("$.changes[?(@.syncId == 'b1')].payload.title").value("终题"))
                .andExpect(jsonPath("$.changes[?(@.syncId == 'b2')].payload.title").value("第二本"));
    }
}
