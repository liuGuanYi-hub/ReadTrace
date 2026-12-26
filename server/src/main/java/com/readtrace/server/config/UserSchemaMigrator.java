package com.readtrace.server.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 幂等启动期表结构升级（兼容 H2、MySQL 8 与 TiDB Serverless）。
 * 仅对缺失的可空列执行 ADD COLUMN，绝不删除或改写任何已有列与数据。
 */
@Component
@Order(10)
public class UserSchemaMigrator implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(UserSchemaMigrator.class);

    private static final Map<String, String> REQUIRED_USER_COLUMNS = new LinkedHashMap<>();

    static {
        REQUIRED_USER_COLUMNS.put("nickname", "VARCHAR(64) NULL");
        REQUIRED_USER_COLUMNS.put("avatar_key", "VARCHAR(64) NULL");
        REQUIRED_USER_COLUMNS.put("bio", "VARCHAR(280) NULL");
        REQUIRED_USER_COLUMNS.put("password_hash", "VARCHAR(128) NULL");
        REQUIRED_USER_COLUMNS.put("profile_updated_at_ms", "BIGINT NULL");
    }

    private final DataSource dataSource;
    private final JdbcTemplate jdbcTemplate;

    public UserSchemaMigrator(DataSource dataSource, JdbcTemplate jdbcTemplate) {
        this.dataSource = dataSource;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        Set<String> existing = readExistingUserColumns();
        for (Map.Entry<String, String> entry : REQUIRED_USER_COLUMNS.entrySet()) {
            String column = entry.getKey();
            if (existing.contains(column)) {
                continue;
            }
            String sql = "ALTER TABLE users ADD COLUMN " + column + " " + entry.getValue();
            jdbcTemplate.execute(sql);
            log.info("Applied additive migration on users: added column {}", column);
        }
        // 幂等补齐持久化限流/锁定表（兼容旧库热升级，H2/MySQL/TiDB 通用语法）
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS auth_attempts (
                    attempt_key VARCHAR(160) NOT NULL PRIMARY KEY,
                    attempts INT NOT NULL DEFAULT 0,
                    window_start_ms BIGINT NOT NULL,
                    locked_until_ms BIGINT NOT NULL DEFAULT 0
                )
                """);
    }

    private Set<String> readExistingUserColumns() {
        Set<String> columns = new HashSet<>();
        try (Connection conn = dataSource.getConnection()) {
            DatabaseMetaData meta = conn.getMetaData();
            String catalog = conn.getCatalog();
            String schema = conn.getSchema();
            collectColumns(meta, catalog, schema, "users", columns);
            if (columns.isEmpty()) {
                collectColumns(meta, catalog, schema, "USERS", columns);
            }
        } catch (Exception e) {
            throw new IllegalStateException("Failed to inspect users table columns for migration", e);
        }
        return columns;
    }

    private void collectColumns(
            DatabaseMetaData meta,
            String catalog,
            String schema,
            String tableName,
            Set<String> out
    ) throws Exception {
        try (ResultSet rs = meta.getColumns(catalog, schema, tableName, null)) {
            while (rs.next()) {
                String col = rs.getString("COLUMN_NAME");
                if (col != null) {
                    out.add(col.toLowerCase(Locale.ROOT));
                }
            }
        }
    }
}
