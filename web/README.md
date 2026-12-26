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

## 本地运行与测试
```powershell
# 运行纯 JS 合并器自测
node web\test_merger.mjs

# 任意静态服务器托管（Nginx 生产配置见 server/deploy/nginx.conf.example）
python -m http.server 5173 --directory web
```
打开 `http://127.0.0.1:5173`，后端地址填 `http://127.0.0.1:8080`（同源部署留空即可）。
