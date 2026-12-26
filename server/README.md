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

## 生产化待补项
- 替换 `DefaultOtpMailSender` 为真实 SMTP / 阿里云邮件推送实现；
- 配置 Nginx 终止 HTTPS，并严格限制 `CORS_ALLOWED_ORIGINS` 为正式 Web 域名；
- 定期清理超期（> 30 天）墓碑与已过期/已撤销会话。
