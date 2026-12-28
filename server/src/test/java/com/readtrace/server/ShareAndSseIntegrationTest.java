package com.readtrace.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.readtrace.server.auth.DefaultOtpMailSender;
import com.readtrace.server.sync.SyncEventBus;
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
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ShareAndSseIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DefaultOtpMailSender otpMailSender;

    @Autowired
    private SyncEventBus eventBus;

    @BeforeEach
    void resetDatabase() {
        jdbcTemplate.update("DELETE FROM share_links");
        jdbcTemplate.update("DELETE FROM sync_snapshots");
        jdbcTemplate.update("DELETE FROM sync_records");
        jdbcTemplate.update("DELETE FROM sessions");
        jdbcTemplate.update("DELETE FROM otp_codes");
        jdbcTemplate.update("DELETE FROM auth_attempts");
        jdbcTemplate.update("DELETE FROM users");
        otpMailSender.clearCapturedOtpForTest();
    }

    private JsonNode login(String email) throws Exception {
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
                                {"email":"%s","code":"%s","deviceName":"ShareTest"}
                                """.formatted(email, code)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }

    @Test
    void shareLinkCreateViewEscapeXssIncrementCountAndRevoke() throws Exception {
        JsonNode aliceAuth = login("share-alice@example.com");
        String alice = aliceAuth.get("accessToken").asText();
        String bob = login("share-bob@example.com").get("accessToken").asText();

        Integer v3Count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM schema_migrations WHERE version = 'V3'", Integer.class
        );
        assertThat(v3Count).isEqualTo(1);

        // 创建含恶意 XSS 载荷的展厅分享链接
        MvcResult createRes = mockMvc.perform(post("/share/links")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "shareType": "exhibition",
                                  "targetSyncId": "ex-001",
                                  "title": "存在主义 <script>alert(1)</script>",
                                  "expiresInHours": 24,
                                  "snapshot": {
                                    "authorName": "林间",
                                    "themeDescription": "测试 <b>转义</b>",
                                    "tags": ["哲学"],
                                    "curatedBooks": [
                                      { "title": "局外人", "author": "加缪", "rating": 9.5, "coverUrl": "javascript:alert(3)", "shortComment": "今天妈妈死了 <img src=x onerror=alert(2)>" },
                                      { "title": "小王子", "author": "圣埃克苏佩里", "rating": 9.8, "coverUrl": "https://example.com/prince.jpg", "shortComment": "玫瑰很重要" },
                                      { "title": "1984", "author": "奥威尔", "rating": 9.6, "coverUrl": "covers/douban_s4371408.jpg", "shortComment": "战争即和平" },
                                      { "title": "原型稿", "author": "档案", "rating": 8.0, "coverUrl": "covers/wiki_prototype.png", "shortComment": "保留原后缀" },
                                      { "title": "越界测试", "author": "匿名", "rating": 7.0, "coverUrl": "covers/../secret.png", "shortComment": "应当被拦截" }
                                    ]
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.sharePath").isNotEmpty())
                .andReturn();

        JsonNode created = objectMapper.readTree(createRes.getResponse().getContentAsString());
        long linkId = created.get("id").asLong();
        String token = created.get("token").asText();

        // 数据库绝不保存明文 token
        String storedHash = jdbcTemplate.queryForObject("SELECT token_hash FROM share_links WHERE id = ?", String.class, linkId);
        assertThat(storedHash).hasSize(64).isNotEqualTo(token);

        // 免登录访问两次：严格转义 XSS + 计数递增 + 不暴露邮箱
        MvcResult view1 = mockMvc.perform(get("/s/" + token))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andReturn();
        String html1 = view1.getResponse().getContentAsString();
        assertThat(html1).contains("&lt;script&gt;alert(1)&lt;/script&gt;")
                .doesNotContain("<script>alert(1)</script>")
                .doesNotContain("<img src=x onerror=alert(2)>")
                .doesNotContain("javascript:alert(3)")
                .doesNotContain("share-alice@example.com")
                .contains("cover-frame")
                .contains("cover-jacket jacket-0")
                .contains("cover-jacket jacket-1")
                .contains("class=\"index-badge\">01</span>")
                .contains("class=\"index-badge\">02</span>")
                .contains("src=\"https://example.com/prince.jpg\"")
                .contains("src=\"https://cdn.jsdelivr.net/gh/liuGuanYi-hub/readtrace-content@main/covers/douban_s4371408.webp\"")
                .contains("src=\"https://cdn.jsdelivr.net/gh/liuGuanYi-hub/readtrace-content@main/covers/wiki_prototype.png\"")
                .doesNotContain("covers/../secret.png")
                .contains("阅览 1 次")
                .contains("prefers-color-scheme:dark");

        MvcResult view2 = mockMvc.perform(get("/s/" + token))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(view2.getResponse().getContentAsString()).contains("阅览 2 次");

        // Bob 不能撤销 Alice 的分享
        mockMvc.perform(delete("/share/links/" + linkId)
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isNotFound());

        // Alice 撤销后返回 410
        mockMvc.perform(delete("/share/links/" + linkId)
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revoked").value(true));

        mockMvc.perform(get("/s/" + token))
                .andExpect(status().isGone());
    }

    @Test
    void annualShareRendersSvgRadarAndSseRequiresAuthAndTracksSubscribers() throws Exception {
        JsonNode aliceAuth = login("sse-alice@example.com");
        String alice = aliceAuth.get("accessToken").asText();
        long aliceId = aliceAuth.get("user").get("id").asLong();

        // 推送作品和六维雷达（含封面与短评，供年度精选书衣与作品详情直链验证）
        mockMvc.perform(post("/sync/push")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "cursor": 0,
                                  "changes": [
                                    { "entityType": "books", "syncId": "b-1", "baseRev": 0, "updatedAtEpochMs": 1000, "payload": { "title": "小王子", "author": "圣埃克苏佩里", "category": "文学", "status": "finished", "rating": 9.8, "coverUrl": "covers/douban_s4371408.jpg", "shortComment": "用心才能看清 <script>alert(9)</script>" } },
                                    { "entityType": "book_mindprints", "syncId": "mp-b-1", "baseRev": 0, "updatedAtEpochMs": 1100, "payload": { "bookSyncId": "b-1", "depthScore": 9.5, "artistryScore": 9.0, "emotionScore": 9.2, "logicScore": 8.0, "difficultyScore": 4.0, "healingScore": 9.8 } }
                                  ]
                                }
                                """))
                .andExpect(status().isOk());

        // 服务端自动聚合年度报告 + SVG 雷达 + 精选高分作品书衣卡片栏 & 作品详情直链
        MvcResult createAnnual = mockMvc.perform(post("/share/links")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"shareType":"annual","title":"2026 阅读年鉴"}
                                """))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode annualCreated = objectMapper.readTree(createAnnual.getResponse().getContentAsString());
        long annualLinkId = annualCreated.get("id").asLong();
        String annualToken = annualCreated.get("token").asText();

        String annualHtml = mockMvc.perform(get("/s/" + annualToken))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse().getContentAsString();
        assertThat(annualHtml)
                .contains("<svg viewBox=")
                .contains("收录作品")
                .contains("已读完")
                .contains("精选高分作品")
                .contains("小王子")
                .contains("href=\"/s/" + annualToken + "/work/0\"")
                .contains("readtrace-content@main/covers/douban_s4371408.webp")
                .doesNotContain("<script>alert(9)</script>");

        // 访问年度内嵌的作品详情直链：展示封面、短评（转义）、六维雷达和返回年鉴链接
        String workDetailHtml = mockMvc.perform(get("/s/" + annualToken + "/work/0"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andReturn()
                .getResponse().getContentAsString();
        assertThat(workDetailHtml)
                .contains("小王子")
                .contains("圣埃克苏佩里")
                .contains("· 已完成")
                .doesNotContain("· finished")
                .contains("← 返回「2026 阅读年鉴」")
                .contains("href=\"/s/" + annualToken + "\"")
                .contains("<svg viewBox=")
                .contains("&lt;script&gt;alert(9)&lt;/script&gt;")
                .doesNotContain("<script>alert(9)</script>");

        // 越界下标返回 404；撤销父分享链接后子详情同步返回 410
        mockMvc.perform(get("/s/" + annualToken + "/work/99"))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/share/links/" + annualLinkId)
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isOk());
        mockMvc.perform(get("/s/" + annualToken + "/work/0"))
                .andExpect(status().isGone());

        // SSE 端点必须鉴权
        mockMvc.perform(get("/sync/events"))
                .andExpect(status().isUnauthorized());

        // 订阅与发布不抛异常且正确管理订阅计数
        SseEmitter emitter = eventBus.subscribe(aliceId, 2L, System.currentTimeMillis());
        assertThat(eventBus.subscriberCount(aliceId)).isEqualTo(1);
        eventBus.publish(aliceId, 3L, "push", System.currentTimeMillis());
        eventBus.unsubscribe(aliceId, emitter);
        emitter.complete();
        assertThat(eventBus.subscriberCount(aliceId)).isZero();
    }
}
