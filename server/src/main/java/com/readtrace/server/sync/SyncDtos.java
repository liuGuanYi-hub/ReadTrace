package com.readtrace.server.sync;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

public final class SyncDtos {

    private SyncDtos() {}

    public record PushChangeItem(
            @NotBlank @Size(max = 32) String entityType,
            @NotBlank @Size(max = 64) String syncId,
            long baseRev,
            long updatedAtEpochMs,
            Long deletedAtEpochMs,
            JsonNode payload
    ) {}

    public record PushRequest(
            long cursor,
            @NotNull List<@Valid PushChangeItem> changes
    ) {}

    public record SyncRecordDto(
            String entityType,
            String syncId,
            long rev,
            long seq,
            long updatedAtEpochMs,
            Long deletedAtEpochMs,
            JsonNode payload
    ) {}

    public record PushConflictDto(
            String reason,
            SyncRecordDto serverRecord
    ) {}

    public record PushResponse(
            List<SyncRecordDto> accepted,
            List<PushConflictDto> conflicts,
            long serverCursor
    ) {}

    public record PullResponse(
            List<SyncRecordDto> changes,
            long nextCursor,
            boolean hasMore,
            long serverCursor
    ) {}

    public record EntityStatDto(
            long activeCount,
            long tombstoneCount,
            long estimatedBytes
    ) {}

    public record SyncStatsResponse(
            long cursor,
            long totalRecords,
            long activeRecords,
            long tombstoneRecords,
            long estimatedBytes,
            Map<String, EntityStatDto> byEntity
    ) {}
}
