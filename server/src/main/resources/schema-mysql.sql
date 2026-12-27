CREATE TABLE IF NOT EXISTS users (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    email VARCHAR(255) NOT NULL UNIQUE,
    nickname VARCHAR(64) NULL,
    avatar_key VARCHAR(64) NULL,
    bio VARCHAR(280) NULL,
    password_hash VARCHAR(128) NULL,
    profile_updated_at_ms BIGINT NULL,
    sync_seq BIGINT NOT NULL DEFAULT 0,
    created_at_ms BIGINT NOT NULL,
    deleted_at_ms BIGINT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS otp_codes (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    email VARCHAR(255) NOT NULL,
    purpose VARCHAR(32) NOT NULL,
    code_hash CHAR(64) NOT NULL,
    failed_attempts INT NOT NULL DEFAULT 0,
    created_at_ms BIGINT NOT NULL,
    expires_at_ms BIGINT NOT NULL,
    consumed_at_ms BIGINT NULL,
    INDEX idx_otp_email_created (email, created_at_ms)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS sessions (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    access_token_hash CHAR(64) NOT NULL UNIQUE,
    refresh_token_hash CHAR(64) NOT NULL UNIQUE,
    device_name VARCHAR(128) NULL,
    access_expires_at_ms BIGINT NOT NULL,
    refresh_expires_at_ms BIGINT NOT NULL,
    created_at_ms BIGINT NOT NULL,
    revoked_at_ms BIGINT NULL,
    INDEX idx_sessions_user (user_id),
    CONSTRAINT fk_sessions_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS sync_records (
    user_id BIGINT NOT NULL,
    entity_type VARCHAR(32) NOT NULL,
    sync_id VARCHAR(64) NOT NULL,
    payload_json JSON NOT NULL,
    rev BIGINT NOT NULL,
    seq BIGINT NOT NULL,
    updated_at_ms BIGINT NOT NULL,
    deleted_at_ms BIGINT NULL,
    PRIMARY KEY (user_id, entity_type, sync_id),
    INDEX idx_sync_user_seq (user_id, seq),
    CONSTRAINT fk_sync_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS auth_attempts (
    attempt_key VARCHAR(160) NOT NULL PRIMARY KEY,
    attempts INT NOT NULL DEFAULT 0,
    window_start_ms BIGINT NOT NULL,
    locked_until_ms BIGINT NOT NULL DEFAULT 0,
    INDEX idx_auth_attempts_window (window_start_ms)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS schema_migrations (
    version VARCHAR(32) NOT NULL PRIMARY KEY,
    description VARCHAR(160) NOT NULL,
    applied_at_ms BIGINT NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS sync_snapshots (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    label VARCHAR(120) NOT NULL,
    cursor_seq BIGINT NOT NULL,
    record_count INT NOT NULL,
    size_bytes INT NOT NULL,
    snapshot_gz LONGBLOB NOT NULL,
    created_at_ms BIGINT NOT NULL,
    INDEX idx_snapshots_user_created (user_id, created_at_ms),
    CONSTRAINT fk_snapshots_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS share_links (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    token_hash CHAR(64) NOT NULL UNIQUE,
    user_id BIGINT NOT NULL,
    share_type VARCHAR(24) NOT NULL,
    target_sync_id VARCHAR(64) NULL,
    title VARCHAR(160) NOT NULL,
    snapshot_json JSON NOT NULL,
    expires_at_ms BIGINT NULL,
    revoked_at_ms BIGINT NULL,
    view_count INT NOT NULL DEFAULT 0,
    created_at_ms BIGINT NOT NULL,
    INDEX idx_share_links_user (user_id, created_at_ms),
    CONSTRAINT fk_share_links_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS user_avatars (
    user_id BIGINT NOT NULL PRIMARY KEY,
    content_type VARCHAR(32) NOT NULL,
    image_bytes MEDIUMBLOB NOT NULL,
    sha256 CHAR(64) NOT NULL,
    size_bytes INT NOT NULL,
    updated_at_ms BIGINT NOT NULL,
    CONSTRAINT fk_user_avatars_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS user_book_covers (
    user_id BIGINT NOT NULL,
    cover_id VARCHAR(64) NOT NULL,
    content_type VARCHAR(32) NOT NULL,
    image_bytes MEDIUMBLOB NOT NULL,
    sha256 CHAR(64) NOT NULL,
    size_bytes INT NOT NULL,
    created_at_ms BIGINT NOT NULL,
    PRIMARY KEY (user_id, cover_id),
    CONSTRAINT fk_user_book_covers_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
