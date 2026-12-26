# ReadTrace Web 电脑端 MVP

零构建依赖、零 `node_modules`、零 C 盘占用的浏览器工作台，直接对接 `server/` Spring Boot 3 后端的 `/auth/*` 与 `/sync/*` 契约。

## 能力
- 邮箱验证码登录、令牌自动刷新（`401 -> /auth/refresh`）、退出登录、云端账号注销（`DELETE /auth/account`）
- 免费云端实例冷启动唤醒提示（`/health` 预热检测 + 请求超过 2.5 秒自动提示并计时）
- 游标增量拉取 + 30 秒前台轮询 + 切回标签页立即同步（`syncRecordMerger.js` 与 Android `SyncRecordMerger.kt` 语义严格一致，含冲突合并重试与防丢失待推队列）
- 藏库搜索/筛选、新增作品、作品软删除、详情页内联新增笔记与墓碑软删除推送
- 一键导出 Markdown（适配 Obsidian / Notion / Logseq）

## 本地运行与测试
```powershell
# 运行纯 JS 合并器自测
node web\test_merger.mjs

# 任意静态服务器托管（Nginx 生产配置见 server/deploy/nginx.conf.example）
python -m http.server 5173 --directory web
```
打开 `http://127.0.0.1:5173`，后端地址填 `http://127.0.0.1:8080`（同源部署留空即可）。
