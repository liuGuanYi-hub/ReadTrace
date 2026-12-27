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
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 版本化幂等数据库迁移账本（兼容 H2、MySQL 8 与 TiDB Serverless）。
 * 每次启动先确保 schema_migrations 表存在，再按版本顺序执行未应用的增量迁移。
 * 所有 DDL 均先探测元数据再执行，绝不破坏既有表与用户数据。
 */
@Component
@Order(20)
public class SchemaMigrationRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SchemaMigrationRunner.class);

    private final DataSource dataSource;
    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    public SchemaMigrationRunner(DataSource dataSource, JdbcTemplate jdbcTemplate, Clock clock) {
        this.dataSource = dataSource;
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
    }

    public record Migration(String version, String description, Runnable action) {}

    @Override
    public void run(ApplicationArguments args) {
        runMigrations();
    }

    public int runMigrations() {
        ensureLedgerTable();
        int applied = 0;
        for (Migration m : migrations()) {
            if (isApplied(m.version())) {
                continue;
            }
            m.action().run();
            jdbcTemplate.update(
                    "INSERT INTO schema_migrations (version, description, applied_at_ms) VALUES (?, ?, ?)",
                    m.version(), m.description(), clock.millis()
            );
            applied++;
            log.info("Applied schema migration {} - {}", m.version(), m.description());
        }
        return applied;
    }

    private void ensureLedgerTable() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS schema_migrations (
                    version VARCHAR(32) NOT NULL PRIMARY KEY,
                    description VARCHAR(160) NOT NULL,
                    applied_at_ms BIGINT NOT NULL
                )
                """);
    }

    private boolean isApplied(String version) {
        Integer cnt = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM schema_migrations WHERE version = ?",
                Integer.class,
                version
        );
        return cnt != null && cnt > 0;
    }

    private List<Migration> migrations() {
        return List.of(
                new Migration(
                        "V1",
                        "baseline users additive columns, auth_attempts table and idx_auth_attempts_window",
                        this::applyV1
                ),
                new Migration(
                        "V2",
                        "create sync_snapshots table and idx_snapshots_user_created",
                        this::applyV2
                ),
                new Migration(
                        "V3",
                        "create share_links table and idx_share_links_user",
                        this::applyV3
                ),
                new Migration(
                        "V4",
                        "create user_avatars table for custom profile avatars",
                        this::applyV4
                ),
                new Migration(
                        "V5",
                        "create user_book_covers table for synced custom work covers",
                        this::applyV5
                )
        );
    }

    private void applyV5() {
        boolean isH2 = isH2Database();
        String blobCol = isH2 ? "BLOB NOT NULL" : "MEDIUMBLOB NOT NULL";
        String suffix = isH2 ? "" : " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci";
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS user_book_covers (
                    user_id BIGINT NOT NULL,
                    cover_id VARCHAR(64) NOT NULL,
                    content_type VARCHAR(32) NOT NULL,
                    image_bytes %s,
                    sha256 CHAR(64) NOT NULL,
                    size_bytes INT NOT NULL,
                    created_at_ms BIGINT NOT NULL,
                    PRIMARY KEY (user_id, cover_id),
                    CONSTRAINT fk_user_book_covers_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
                )%s
                """.formatted(blobCol, suffix));
    }

    private void applyV4() {
        boolean isH2 = isH2Database();
        String blobCol = isH2 ? "BLOB NOT NULL" : "MEDIUMBLOB NOT NULL";
        String suffix = isH2 ? "" : " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci";
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS user_avatars (
                    user_id BIGINT NOT NULL PRIMARY KEY,
                    content_type VARCHAR(32) NOT NULL,
                    image_bytes %s,
                    sha256 CHAR(64) NOT NULL,
                    size_bytes INT NOT NULL,
                    updated_at_ms BIGINT NOT NULL,
                    CONSTRAINT fk_user_avatars_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
                )%s
                """.formatted(blobCol, suffix));
    }

    private void applyV3() {
        boolean isH2 = isH2Database();
        String idCol = isH2
                ? "id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY"
                : "id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY";
        String jsonCol = isH2 ? "CLOB NOT NULL" : "JSON NOT NULL";
        String suffix = isH2 ? "" : " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci";
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS share_links (
                    %s,
                    token_hash CHAR(64) NOT NULL UNIQUE,
                    user_id BIGINT NOT NULL,
                    share_type VARCHAR(24) NOT NULL,
                    target_sync_id VARCHAR(64) NULL,
                    title VARCHAR(160) NOT NULL,
                    snapshot_json %s,
                    expires_at_ms BIGINT NULL,
                    revoked_at_ms BIGINT NULL,
                    view_count INT NOT NULL DEFAULT 0,
                    created_at_ms BIGINT NOT NULL,
                    CONSTRAINT fk_share_links_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
                )%s
                """.formatted(idCol, jsonCol, suffix));
        ensureIndexExists(
                "share_links",
                "idx_share_links_user",
                "CREATE INDEX idx_share_links_user ON share_links (user_id, created_at_ms)"
        );
    }

    private void applyV2() {
        boolean isH2 = isH2Database();
        String idCol = isH2
                ? "id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY"
                : "id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY";
        String blobCol = isH2 ? "BLOB NOT NULL" : "LONGBLOB NOT NULL";
        String suffix = isH2 ? "" : " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci";
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS sync_snapshots (
                    %s,
                    user_id BIGINT NOT NULL,
                    label VARCHAR(120) NOT NULL,
                    cursor_seq BIGINT NOT NULL,
                    record_count INT NOT NULL,
                    size_bytes INT NOT NULL,
                    snapshot_gz %s,
                    created_at_ms BIGINT NOT NULL,
                    CONSTRAINT fk_snapshots_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
                )%s
                """.formatted(idCol, blobCol, suffix));
        ensureIndexExists(
                "sync_snapshots",
                "idx_snapshots_user_created",
                "CREATE INDEX idx_snapshots_user_created ON sync_snapshots (user_id, created_at_ms)"
        );
    }

    protected boolean isH2Database() {
        try (Connection conn = dataSource.getConnection()) {
            String product = conn.getMetaData().getDatabaseProductName();
            return product != null && product.toLowerCase(Locale.ROOT).contains("h2");
        } catch (Exception e) {
            return false;
        }
    }

    private void applyV1() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS auth_attempts (
                    attempt_key VARCHAR(160) NOT NULL PRIMARY KEY,
                    attempts INT NOT NULL DEFAULT 0,
                    window_start_ms BIGINT NOT NULL,
                    locked_until_ms BIGINT NOT NULL DEFAULT 0
                )
                """);
        ensureIndexExists(
                "auth_attempts",
                "idx_auth_attempts_window",
                "CREATE INDEX idx_auth_attempts_window ON auth_attempts (window_start_ms)"
        );
    }

    /** 兼容 MySQL 8 / TiDB / H2：MySQL 8 不支持 CREATE INDEX IF NOT EXISTS，先通过元数据探测 */
    void ensureIndexExists(String tableName, String indexName, String createSql) {
        if (hasIndex(tableName, indexName)) {
            return;
        }
        jdbcTemplate.execute(createSql);
        log.info("Created missing index {} on {}", indexName, tableName);
    }

    private boolean hasIndex(String tableName, String indexName) {
        String target = indexName.toLowerCase(Locale.ROOT);
        Set<String> found = new HashSet<>();
        try (Connection conn = dataSource.getConnection()) {
            DatabaseMetaData meta = conn.getMetaData();
            String catalog = conn.getCatalog();
            String schema = conn.getSchema();
            collectIndexes(meta, catalog, schema, tableName, found);
            if (found.isEmpty()) {
                collectIndexes(meta, catalog, schema, tableName.toUpperCase(Locale.ROOT), found);
            }
        } catch (Exception e) {
            throw new IllegalStateException("Failed to inspect indexes for table " + tableName, e);
        }
        return found.contains(target);
    }

    private void collectIndexes(
            DatabaseMetaData meta,
            String catalog,
            String schema,
            String tableName,
            Set<String> out
    ) throws Exception {
        try (ResultSet rs = meta.getIndexInfo(catalog, schema, tableName, false, false)) {
            while (rs.next()) {
                String idx = rs.getString("INDEX_NAME");
                if (idx != null) {
                    out.add(idx.toLowerCase(Locale.ROOT));
                }
            }
        }
    }
}
