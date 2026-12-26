# 阅痕 ReadTrace · Web 电脑端最小 MVP 方案

- **制定日期**：2026-12-26
- **目标**：以最小工程代价提供「电脑浏览器打开 → 登录 → 查看/筛选/检索藏库与六维雷达 → 单条笔记编辑/导出 Markdown」的跨端工作台，**直接复用** [增量同步与账号API契约.md](增量同步与账号API契约.md) 与 `server/` Spring Boot 3 后端，不另造第二套桌面原生客户端。

---

## 一、范围边界（严格做减法）

### 首版必做（MVP，约 1–2 周业余时间）
1. **邮箱验证码登录 / 登出 / 账号注销**：对接 `POST /auth/otp/send`、`POST /auth/otp/verify`、`POST /auth/refresh`、`POST /auth/logout`、`DELETE /auth/account`。
2. **藏库列表与检索筛选**：对接 `GET /sync/pull?cursor=` 增量拉取（本地缓存在 `IndexedDB`），支持按媒介、状态、评分、标签与关键词过滤（可先复用 `tools/backup-viewer.html` 的卡片排版与六维雷达 SVG 组件）。
3. **作品详情与六维心智雷达**：只读展示短评、复盘、起止日期、人物/大纲/地标、六维 SVG 雷达。
4. **单条笔记新增 / 编辑 / 软删除**：通过 `POST /sync/push` 携带 `baseRev` 推送变更；遇 `REV_MISMATCH` 冲突时复用同一套 `LWW + 墓碑优先` 合并逻辑重推。
5. **一键导出 Markdown**：纯浏览器生成并下载适配 Obsidian / Notion / Logseq 的 `.md` 文集。

### 首版不做（留待二期）
- 黑胶/磁带拟真唱机、3D 展台、海报画布工作室（移动端专属强体验能力）；
- 微信扫码登录、短信登录与端到端加密（E2EE）；
- 公开社区发帖与实时 WebSocket（首版用前台 30s 轮询 `GET /sync/pull?cursor=` 即可，后续按需升 SSE）。

---

## 二、技术选型与目录建议

| 层 | 推荐选型 | 理由 |
| :--- | :--- | :--- |
| 构建与框架 | **Vite + React 19 + TypeScript**（或 Vue 3） | 静态产物可直接挂在 Nginx 同域名子路径，零 SSR 运维成本 |
| 状态与本地缓存 | `IndexedDB`（封装 `idb-keyval` 或原生）+ 轻量内存 Store | 断网可读、增量游标 `cursor` 持久化、首屏秒开 |
| 图表 | 内联 SVG（复用 `tools/backup-viewer.html` 六维雷达） | 零重型图表包体积 |
| 冲突合并 | TypeScript 移植版 `syncRecordMerger.ts`（对照 `SyncRecordMerger.kt`） | 保证 Web 与 Android 合并语义 100% 一致 |
| 部署 | Nginx 托管静态资源 + 反代 `/auth/*`、`/sync/*` 至 Spring Boot | 同源部署无 CORS 复杂度，共用一份 HTTPS 证书 |

建议目录：新建独立 `web/`（避免混入 Android Gradle 构建），与 `server/`、`tools/` 并列。

---

## 三、核心数据流与实时性

```
浏览器登录 → 保存 accessToken/refreshToken（优先 HttpOnly Cookie 或内存+受限刷新）
   ↓
启动 / 切回标签页 (visibilitychange)
   → GET /sync/pull?cursor=<localCursor>
   → 用 syncRecordMerger 合并进 IndexedDB
   → 更新 localCursor 并重绘 UI
   ↓
用户在 Web 编辑笔记 / 新增摘录
   → 先写 IndexedDB（本地乐观更新）
   → 防抖 1.5s 调用 POST /sync/push（携带 baseRev）
   → 若 conflicts 非空 → 合并 serverRecord 后以新 baseRev 重推
```

- **前台感知延迟**：手机改完 → 2.5s 防抖推送到后端 → 电脑前台 30s 轮询（或后续 SSE 1–2s）可见。
- **零侵入过渡期**：在域名与后端上线前，可先使用已交付的 `tools/backup-viewer.html` 打开坚果云/Nextcloud 同步到本地的 `backup.json` 实现零服务器只读查看。

---

## 四、上线前检查清单
- [ ] 配置 `CORS_ALLOWED_ORIGINS` 仅放行正式 Web 域名；
- [ ] 所有用户输入（标题、短评、笔记正文）严格走 React 默认转义或显式 `escapeHtml`，严禁 `dangerouslySetInnerHTML`；
- [ ] 提供显著的「退出登录」与「注销账号（不可恢复）」入口；
- [ ] 与隐私政策页、用户协议页同域名部署，满足国内应用商店备案展示要求。

---

## 五、迭代里程碑（估算）
1. **D1–D2**：搭建 `web/` 脚手架 + 登录页 + `apiClient`（自动 401 refresh 重试）。
2. **D3–D5**：`IndexedDB` 缓存 + `pull` 增量同步 + 藏库筛选/详情/六维雷达。
3. **D6–D8**：笔记新增/编辑/墓碑删除 + `push` 冲突重试 + Markdown 导出。
4. **D9–D10**：Nginx HTTPS 联调 + 移动端↔Web 双向并发测试。
