# ReadTrace Web 电脑端 MVP

零构建依赖、零 `node_modules`、零 C 盘占用的浏览器工作台，直接对接 `server/` Spring Boot 3 后端的 `/auth/*` 与 `/sync/*` 契约。

## 能力
- 素墨温纸 / 深墨夜读双主题，对齐 Android `DESIGN.md` 视觉规范
- 三种登录/注册方式：邮箱 6 位验证码（自动注册）、邮箱 + 密码登录、内测邀请码注册（需服务端配置 `AUTH_INVITE_CODE`）
- 账号与安全中心：个人通行证预览、云端个人资料（印记头像 / 昵称 / 简介）、登录设备列表与一键下线、设置或修改密码、退出登录、云端账号注销（`DELETE /auth/account`）
- 免费云端实例冷启动唤醒提示（可折叠后端地址栏 + `/health` 预热检测 + 超过 2.5 秒自动读秒提示）
- 游标增量拉取 + 30 秒前台轮询 + 切回标签页立即同步（`syncRecordMerger.js` 与 Android `SyncRecordMerger.kt` 语义严格一致，含冲突合并重试与防丢失待推队列）
- 藏库搜索/筛选、新增作品、作品软删除、详情页内联新增笔记与墓碑软删除推送
- 一键导出 Markdown（适配 Obsidian / Notion / Logseq）

## 线上托管与三端同步（默认直连 Render）

Web 端已默认直连 `https://readtrace-sync-server.onrender.com`（手机 APK 与 Web 端登录同一个阅痕云端账号即可双向同步）。零构建步骤，可任选其一免费托管：

- **Vercel**：导入本仓库 → `Root Directory` 设为 `web` → `Framework Preset` 选 `Other` → 留空 Build / Output Command 直接 Deploy。
- **Cloudflare Pages**：导入本仓库 → `Framework preset` 选 `None` → 留空 Build command → `Build output directory` 设为 `web` 直接 Deploy。

部署完成后，在 **Render Dashboard → Environment** 把以下来源加入 `CORS_ALLOWED_ORIGINS`（逗号分隔，无尾斜杠）：
- 你的线上 Web 域名，如 `https://your-readtrace-web.vercel.app` 或 `https://your-readtrace-web.pages.dev`
- 如仍需本地浏览器打开：`http://localhost:5173,http://127.0.0.1:5173`

同时确认 Render 控制台已设置 `AUTH_INVITE_CODE`（用于手机与 Web 首次「凭邀请码开通」注册你的个人云端账号）。

## 本地校验与预览
```powershell
# 运行纯 JS 合并器自测
node web\test_merger.mjs

# 可选：本地静态预览（默认已连线上 Render 后端）
python -m http.server 5173 --directory web
```
打开 `http://127.0.0.1:5173` 即可（无需再起本地后端进程；若要临时指向其他地址，点「后端地址 / 唤醒」覆盖）。
