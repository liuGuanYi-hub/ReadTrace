# APK 封面资产瘦身与按需 CDN 评估报告

- **评估日期**：2026-12-26
- **当前 Release APK**：`11.45 MB`（`12,010,301` 字节），其中 `assets/` 压缩后占 `7.75 MB`（68.5%），`assets/covers/`（192 张 WebP/PNG）占 **`6.93 MB`**。

---

## 一、对「60 张零引用封面」的二次核查结论（纠偏！）

初轮只扫描了 `app/src/main/assets/*.json`（根层），未包含 `app/src/main/assets/curated/` 子目录。**经全仓二次核查**：
- `app/src/main/assets/covers/` 的 **192 张图片全部存在引用**（零引用为 **0 张**）：
  - **132 张**：在 `preset_all.json` / `rich_content_*.json` / Kotlin 源码中被引用；
  - **60 张（1.50 MB）**：仅在 `app/src/main/assets/curated/*.json`（如 `shelf_movie_douban250.json` 等精选榜单）中被引用。
- **真正零引用的资产是 4 个旧 CSV 文件**（合计 `75,540` 字节 ≈ `73.8 KB`）：
  - `preset_anime.csv`（20,226 B）
  - `preset_books.csv`（21,372 B）
  - `preset_games.csv`（28,704 B）
  - `preset_movies.csv`（5,238 B）
  - 全仓代码与单测零引用（仅历史文档提及），**本次已安全移除**。

> **结论**：绝不能盲删那 60 张 `curated` 封面，否则离线浏览精选榜单会直接丢失封面。

---

## 二、92 张已入 `cover_cdn_map.json` 封面的按需 CDN 评估（4.07 MB）

`cover_cdn_map.json` 共收录 **238 条** 映射，域名分布如下：

| 域名类别 | 映射条数 | 国内可达性与离线风险 | 建议 |
| :--- | :---: | :--- | :--- |
| `cdn.jsdelivr.net`（可切 `gcore`/`testingcf`） | 29 | 较稳，但偶有运营商抖动 | 可优先改为按需 CDN + 磁盘缓存 |
| `steam` CDN | 64 | 国内直连稳定性一般 | 建议同步镜像至 `content-repo` 后再移出 APK |
| `douban` 图床 | 37 | 存在防盗链（`Referer`）与 403 风险 | **先镜像再移出**，不可直接裸删本地图 |
| `lain.bgm.tv` | 19 | **受阻/不稳定**；单测 `UiEmojiAndCoverAssetsTest` 强制断言这 19+ 张必须内置离线封面 | **暂保留内置**，除非全部镜像至国内对象存储/CDN |
| 其他图床 | 89 | 可达性参差不齐 | 逐域名探活并镜像后再评估 |

### 覆盖体积与目标 APK 测算

- **当前内置封面**：192 张 / `6.93 MB` → APK **`11.45 MB`**
- **仅移除 4 个零引用 CSV**：APK 约 **`11.39 MB`**（无感无损）
- **方案 A（推荐稳妥版：仅把 jsDelivr 镜像已验证稳达的封面移出 APK）**：预计可减 `1.5–2.5 MB` → APK **`~9.0–9.8 MB`**
- **方案 B（目标 `~5.5 MB` 版：需先镜像 92 张 + 60 张精选封面至自有 CDN/OSS）**：
  1. 将 `assets/covers/` 下待移出图片上传至自有国内 CDN（或 `readtrace-content` 镜像目录），更新 `cover_cdn_map.json`；
  2. 保留 `cover_starfield_premium` 等少数占位图 + 失败兜底纯色 monogram；
  3. 同步更新 `UiEmojiAndCoverAssetsTest` 中针对 `lain.bgm.tv` 的内置断言；
  4. **预计 APK 降至 `~5.2–6.0 MB`**（硬底线为 `classes.dex 2.41 MB + resources.arsc 0.80 MB + res 0.55 MB + preset/rich JSON ~0.7 MB ≈ 4.5 MB`）。

---

## 三、待你拍板

- **本次保留全部 192 张内置封面不动**（仅移除了 4 个零引用 CSV），确保离线首屏与 `UiEmojiAndCoverAssetsTest` 100% 不受损。
- 若你确认采用 **方案 B（目标 ~5.5 MB）**，只需确认「图片托管位置」（自有 OSS/COS 还是继续用 `readtrace-content` + jsDelivr 镜像），即可分批迁移并做国内网络首屏实测。
