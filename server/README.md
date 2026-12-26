# ReadTrace Sync Server (Spring Boot 3)

阅痕 ReadTrace 的最小账号与增量同步后端骨架，接口契约与 [../docs/增量同步与账号API契约.md](../docs/增量同步与账号API契约.md) 严格对齐。

## 技术栈
- Spring Boot `3.5.11`（Java 21）
- Spring Web + Spring JDBC + Bean Validation
- 默认开发/测试库：**H2**（MySQL 兼容模式，零外部依赖即跑通）
- 生产数据库：`mysql` profile + **MySQL 8**（附 `schema-mysql.sql` 与 `docker-compose.yml`）

## 已实现接口
| 方法 | 路径 | 说明 |
| :--- | :--- | :--- |
| GET | `/health` | 健康检查 |
| POST | `/auth/otp/send` | 发送 6 位邮箱验证码（60s 冷却、每日上限 10 次、数据库仅存 SHA-256 哈希） |
| POST | `/auth/otp/verify` | 校验验证码（5 次输错锁定、一次性消费），签发 `accessToken` + `refreshToken` |
| POST | `/auth/refresh` | 轮转刷新令牌（旧会话立即失效） |
| POST | `/auth/logout` | 登出并撤销当前会话（需 Bearer Token） |
| DELETE | `/auth/account` | 注销账号并级联清空全部同步记录/会话/验证码（需 Bearer Token） |
| POST | `/sync/push` | 批量推送（9 张表白名单 + `baseRev` 乐观锁 + 幂等 + 冲突返回 `REV_MISMATCH`） |
| GET | `/sync/pull?cursor=0&limit=200` | 游标分页增量拉取（含墓碑删除，严格按账号隔离） |

## 本地运行与测试（复用 D 盘 Maven 仓库，避免占用 C 盘）

```powershell
# 运行全部 MockMvc 集成测试
mvn -o "-Dmaven.repo.local=D:\maven-repo" -f server\pom.xml test

# 以默认 H2 文件库启动开发服务（监听 8080）
mvn -o "-Dmaven.repo.local=D:\maven-repo" -f server\pom.xml spring-boot:run
```

## 切换到 MySQL 8
1. 复制 `.env.example` 为本地环境变量配置并填写真实密码（**切勿提交真实 `.env`**）。
2. 可选启动本地 MySQL：`docker compose -f server/docker-compose.yml up -d`
3. 以 `SPRING_PROFILES_ACTIVE=mysql` 启动服务，首次启动会自动执行 `schema-mysql.sql`。

## 零花费联调部署（Render + TiDB Serverless + Resend）
1. 在 **TiDB Cloud** 创建一个免费的 Serverless 集群（MySQL 兼容，端口 `4000`，强制 TLS `VERIFY_IDENTITY`），建库 `readtrace` 并记录连接信息。
2. 在 **Render** Dashboard 选择 `New -> Blueprint`，选中本仓库根目录的 [render.yaml](../render.yaml)。
3. 仅在 Render 控制台环境变量里填写真实值（切勿提交进 Git）：`MYSQL_HOST`、`MYSQL_USER`、`MYSQL_PASS`；默认 `AUTH_MAIL_MODE=log-masked` 即可零域名测通 `/health`、`/auth/*` 与 `/sync/*`（验证码不回传接口、仅打脱敏日志）。
4. 拿到自定义域名并接入 **Resend** 后，再填 `MAIL_RELAY_API_KEY`、`MAIL_FROM`，并将 `AUTH_MAIL_MODE` 改为 `http-relay`（`MAIL_RELAY_FORMAT=auto` 会自动识别 `api.resend.com` 并使用 `{from, to: [email], subject, text}` 标准格式）。
5. Android 端联调时只需在未入库用户级 `gradle.properties` 或命令行传 `-PCLOUD_BASE_URL=https://你的服务.onrender.com`，`RemoteAuthProviders.resolve()` 与 `RemoteAuthProviders.syncClient()` 即自动切换至 `HttpRemoteAuthProvider` / `RemoteSyncClient`；留空则保持离线游客模式。

## 生产化待补项
- 配置正式域名 + Nginx（参考 `deploy/nginx.conf.example`）或云平台 TLS，并严格限制 `CORS_ALLOWED_ORIGINS` 为正式 Web 域名；
- 接通 Resend 或自建 SMTP 网关后，定期观察 Render 控制台清理任务日志（`MaintenanceCleanupService`）。
