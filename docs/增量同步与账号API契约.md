# 阅痕 ReadTrace · 增量同步与账号 API 契约（v1）

- **制定日期**：2026-12-26
- **适用范围**：Android App ↔ Spring Boot 3 后端（`server/`）↔ Web 电脑端（浏览器）
- **基线关系**：与 [上线与多端同步方案.md](上线与多端同步方案.md) 保持一致——电脑端首版形态为 **Web 浏览器端**，与手机端复用同一套 `/auth/*` 与 `/sync/*` 接口；本地优先原则不变（不登录也可完整使用）。
- **生产库约束**：本文档为契约与后端/合并器设计，**现阶段不修改现有 Android 生产 SQLite Schema**（当前仍为 `DATABASE_VERSION = 19`）；待后端联调拍板后再单起迁移版本。

---

## 一、同步实体范围（覆盖全部 9 张 SQLite 表）

| `entityType`（同表名） | 说明 | 父级关联方式（跨端禁用自增 `book_id`） | 批次 |
| :--- | :--- | :--- | :--- |
| `books` | 作品档案（标题/作者/状态/评分/标签/短评/长评/藏本/来源） | 根节点 | 第一批 |
| `notes` | 摘录与随想 | `payload.bookSyncId` | 第一批 |
| `curator_favorites` | 策展最爱榜单 | `payload.bookSyncId` | 第二批 |
| `reading_sessions` | 阅读打卡会话 | `payload.bookSyncId` | 第二批 |
| `book_characters` | 人物角色谱 | `payload.bookSyncId` | 第二批 |
| `book_outlines` | 章节大纲 | `payload.bookSyncId` | 第二批 |
| `book_locations` | 空间地标 | `payload.bookSyncId` | 第二批 |
| `book_mindprints` | 六维心智模型 | `payload.bookSyncId`（一书一条，建议用确定性 UUID 或映射） | 第二批 |
| `audio_tracks` | 黑胶关联曲目元数据（不含音频文件本体） | `payload.bookSyncId` | 第三批 |

> 封面大图与本地 `content://` 音频文件不进入 JSON 同步载荷；封面继续存 `coverUrl` 走 CDN。

---

## 二、每条同步记录的最小元字段

| 字段 | 类型 | 必填 | 含义 |
| :--- | :--- | :--- | :--- |
| `entityType` | `String` | 是 | 上表 9 选 1 |
| `syncId` | `String`（UUID v4） | 是 | 记录跨端唯一主键，创建时生成，永不改变 |
| `rev` | `Long` | 拉取/响应返回 | 单条记录的服务端递增版本（新建为 `1`，每次更新 `+1`）；推送时通过 `baseRev` 传入 |
| `seq` | `Long` | 服务端内部/拉取游标 | 账号维度全局单调递增游标，用于 `GET /sync/pull?cursor=` 翻页（避免漏拉与时钟漂移） |
| `updatedAtEpochMs` | `Long` | 是 | 客户端最后编辑时间戳（UTC 毫秒） |
| `deletedAtEpochMs` | `Long?` | 否 | 非空表示**墓碑删除**（UTC 毫秒）；用于跨端传播删除并防止“删后复活” |
| `payload` | `Object` | 是（墓碑可为空对象 `{}`） | 该实体的字段快照（字段名采用 camelCase，与 Android 模型/备份 JSON 对齐） |

### 9 张表 `payload` 字段清单

1. **`books`**：`title`, `author`, `coverUrl`, `category`, `status`, `mediaType`, `rating`, `tags[]`, `shortComment`, `review`, `startDate`, `finishDate`, `buyChannel`, `shelfLocation`, `bindingType`, `buyPrice`, `sourceType`, `sourceId`, `remoteRating`, `description`, `createdAt`
2. **`notes`**：`bookSyncId`, `content`, `noteType`, `page`, `chapter`, `createdAt`
3. **`reading_sessions`**：`bookSyncId`, `durationMinutes`, `pagesRead`, `thought`, `createdAt`
4. **`book_characters`**：`bookSyncId`, `name`, `roleTitle`, `avatarEmoji`, `description`, `relationship`, `createdAt`
5. **`book_outlines`**：`bookSyncId`, `chapterOrder`, `title`, `summary`, `keyTakeaways`, `createdAt`
6. **`book_locations`**：`bookSyncId`, `name`, `locationType`, `description`, `significance`, `coordinates`, `createdAt`
7. **`book_mindprints`**：`bookSyncId`, `depthScore`, `artistryScore`, `emotionScore`, `logicScore`, `difficultyScore`, `healingScore`
8. **`audio_tracks`**：`bookSyncId`, `trackOrder`, `title`, `fileUri`, `durationMs`
9. **`curator_favorites`**：`bookSyncId`, `mediaType`, `rankOrder`, `customTagline`, `createdAt`

---

## 三、冲突合并语义（与 `SyncRecordMerger.kt` 严格一致）

1. **有效时间戳**：`effectiveTimestamp(r) = max(r.updatedAtEpochMs, r.deletedAtEpochMs ?: Long.MIN_VALUE)`。
2. **先比有效时间戳**：大者胜（Last-Write-Wins）。
3. **时间戳相同时，墓碑优先**：一方为墓碑、另一方为存活记录时，墓碑胜（防止并发删除与编辑打平时记录复活）。
4. **删除后重编辑**：若存活记录的 `updatedAtEpochMs` **严格大于** 墓碑的 `effectiveTimestamp`，说明删除之后用户明确恢复或重新编辑了该记录，存活记录胜。
5. **仍打平的确定性决胜**：依次比较 `rev`（大者胜）→ `syncId`（字典序大者胜）→ `payload` 字符串（字典序大者胜），确保合并运算满足**幂等性、交换律与结合律**，任意同步顺序最终收敛到同一结果。
6. **墓碑保留期**：服务端保留墓碑至少 **30 天**，超期后在确认无活跃老游标客户端前提下清理。

---

## 四、鉴权与账号 API（`/auth/*`）

> 所有受保护接口统一使用 `Authorization: Bearer <accessToken>`。令牌至少 32 字节安全随机数，数据库仅存 **SHA-256 哈希**，绝不落明文。

### 1. 健康检查
- `GET /health` → `200 OK`
```json
{ "status": "ok", "service": "readtrace-sync-server", "timestamp": 1766716800000 }
```

### 2. 发送邮箱验证码
- `POST /auth/otp/send`
- 请求体：
```json
{ "email": "reader@example.com", "purpose": "login" }
```
- 安全约束：
  - 同一邮箱 **60s 冷却**（未过冷却返回 `429 Too Many Requests`）
  - 每日发送上限（默认 `10` 次/日/邮箱）
  - 验证码 6 位数字，`SecureRandom` 生成，**5 分钟过期**
  - 数据库仅存验证码 SHA-256 哈希（带盐/邮箱上下文）
  - 生产环境通过 SMTP 邮件服务发送；开发/测试环境可切换 `dev` 模式记录到控制台/内存发件箱（**禁止在生产响应中回传验证码**）
- 响应 `200 OK`：
```json
{ "sent": true, "cooldownSeconds": 60, "expiresInSeconds": 300 }
```

### 3. 校验验证码并登录/自动注册
- `POST /auth/otp/verify`
- 请求体：
```json
{ "email": "reader@example.com", "code": "123456", "deviceName": "Pixel 8" }
```
- 安全约束：单条验证码最多错 `5` 次，超限立即作废；验证成功立即消费（一次性使用）。
- 响应 `200 OK`：
```json
{
  "accessToken": "<opaque-token-base64url>",
  "refreshToken": "<opaque-refresh-token-base64url>",
  "expiresInSeconds": 604800,
  "refreshExpiresInSeconds": 2592000,
  "user": {
    "id": 1,
    "email": "reader@example.com",
    "createdAtEpochMs": 1766716800000
  }
}
```
- 失败响应：`400 Bad Request`（格式非法 / 验证码错误 / 过期 / 次数超限）。

### 4. 刷新访问令牌
- `POST /auth/refresh`
- 请求体：`{ "refreshToken": "<opaque-refresh-token>" }`
- 行为：校验未撤销且未过期的 `refreshToken`（按哈希查找）→ **轮转（作废旧会话，签发新 `accessToken` + `refreshToken`）**。
- 响应：`200 OK`，结构同 `/auth/otp/verify`；无效/过期返回 `401 Unauthorized`。

### 5. 登出
- `POST /auth/logout`（需 `Authorization: Bearer <accessToken>`）
- 行为：撤销当前会话记录。
- 响应：`200 OK` `{ "loggedOut": true }`。

### 6. 注销账号（个保法与商店上架强制要求）
- `DELETE /auth/account`（需 `Authorization: Bearer <accessToken>`）
- 请求体（可选确认字段）：`{ "confirm": true }`
- 行为：事务内彻底删除该用户的 `sessions`、`otp_codes`、`sync_records` 与 `users` 记录（或不可逆匿名化）。
- 响应：`200 OK` `{ "deleted": true }`。

---

## 五、增量同步 API（`/sync/*`）

### 1. 增量拉取
- `GET /sync/pull?cursor=0&limit=200`（需 `Authorization: Bearer <accessToken>`）
- 参数：`cursor` 默认 `0`（拉取 `seq > cursor` 的记录）；`limit` 默认 `200`，范围 `[1, 500]`。
- 响应 `200 OK`：
```json
{
  "changes": [
    {
      "entityType": "books",
      "syncId": "550e8400-e29b-41d4-a716-446655440000",
      "rev": 3,
      "seq": 42,
      "updatedAtEpochMs": 1766716800000,
      "deletedAtEpochMs": null,
      "payload": { "title": "百年孤独", "author": "加西亚·马尔克斯", "status": "finished" }
    }
  ],
  "nextCursor": 42,
  "hasMore": false
}
```
- 保证：按 `seq ASC` 严格递增；包含墓碑记录（`deletedAtEpochMs != null`）；严格按 `user_id` 隔离。

### 2. 批量推送（乐观锁 + 服务端裁决）
- `POST /sync/push`（需 `Authorization: Bearer <accessToken>`）
- 请求体：
```json
{
  "cursor": 41,
  "changes": [
    {
      "entityType": "books",
      "syncId": "550e8400-e29b-41d4-a716-446655440000",
      "baseRev": 2,
      "updatedAtEpochMs": 1766716900000,
      "deletedAtEpochMs": null,
      "payload": { "title": "百年孤独", "status": "finished", "rating": 9.8 }
    }
  ]
}
```
- 校验规则：
  - `changes` 单批上限 `200` 条；
  - `entityType` 必须属于第 1 节白名单的 9 张表之一；
  - `syncId` 非空（建议 UUID v4），最大长度 `64`。
- 服务端处理逻辑（逐条原子处理）：
  1. 若云端不存在该 `(user_id, entity_type, sync_id)`：
     - 分配 `rev = 1`、新 `seq` 写入，加入 `accepted`。
  2. 若云端已存在且 `baseRev == existing.rev`：
     - 幂等判断：若时间戳/墓碑/payload 完全一致，可直接返回当前记录（避免无意义升版）；
     - 否则 `rev = existing.rev + 1`、分配新 `seq` 更新，加入 `accepted`。
  3. 若云端已存在且 `baseRev != existing.rev`（并发冲突）：
     - 仅在 `conflicts` 中返回云端最新记录（同时附带 `reason: "REV_MISMATCH"`）；
     - 客户端使用 `SyncRecordMerger` 合并云端记录与本地修改后，以最新 `baseRev` 重推（若需要也可由服务端按 LWW 自动裁决并留存审计日志）。
- 响应 `200 OK`：
```json
{
  "accepted": [
    {
      "entityType": "books",
      "syncId": "550e8400-e29b-41d4-a716-446655440000",
      "rev": 3,
      "seq": 43,
      "updatedAtEpochMs": 1766716900000,
      "deletedAtEpochMs": null,
      "payload": { "title": "百年孤独", "status": "finished", "rating": 9.8 }
    }
  ],
  "conflicts": [],
  "serverCursor": 43
}
```

---

## 六、统一错误码格式

```json
{
  "error": "INVALID_OTP",
  "message": "验证码不正确",
  "timestamp": 1766716800000
}
```

常见 HTTP 状态码：`400`（参数/验证码错误）、`401`（未登录/令牌失效）、`404`（资源不存在）、`429`（请求冷却中/超限）、`500`（服务端异常，不泄漏堆栈）。

---

## 七、安全与合规要点

- 全站强制 HTTPS（Nginx 终止 TLS）；App 端 `networkSecurityConfig` 保持禁全局明文。
- 日志脱敏：禁止打印邮箱全串、验证码、明文 token 或 SQL 凭据。
- 密钥管理：SMTP 密码、数据库连接串全部通过环境变量注入，禁止提交 `.env` 或真实口令。
- 多端实时性：前台可配合 `GET /sync/pull?cursor=...`（建议 30s 轮询，后续可扩展 `GET /sync/events` SSE）；回前台立即拉一次；本地写操作后防抖 `2–3s` 推送。
- 首次登录绑定：先 `pull` 云端 → 用 `SyncRecordMerger` 合并本地 → `push` 差量 → 持久化 `cursor`。
