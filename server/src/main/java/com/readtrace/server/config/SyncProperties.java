package com.readtrace.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Set;

@ConfigurationProperties(prefix = "readtrace.sync")
public record SyncProperties(
        int maxPushBatch,
        int defaultPullLimit,
        int maxPullLimit,
        int maxPayloadBytes
) {
    public static final int DEFAULT_MAX_PAYLOAD_BYTES = 256 * 1024;

    /** 与 docs/增量同步与账号API契约.md 及五期扩容一致的 12 张同步实体白名单 */
    public static final Set<String> ALLOWED_ENTITY_TYPES = Set.of(
            "books",
            "notes",
            "reading_sessions",
            "book_characters",
            "book_outlines",
            "book_locations",
            "book_mindprints",
            "audio_tracks",
            "curator_favorites",
            "user_settings",
            "exhibitions",
            "exhibition_comments"
    );

    public SyncProperties {
        if (maxPushBatch <= 0) maxPushBatch = 200;
        if (defaultPullLimit <= 0) defaultPullLimit = 200;
        if (maxPullLimit <= 0) maxPullLimit = 500;
        if (maxPayloadBytes <= 0) maxPayloadBytes = DEFAULT_MAX_PAYLOAD_BYTES;
    }
}
