package com.readtrace.server.snapshot;

import jakarta.validation.constraints.Size;

import java.util.List;

public final class SnapshotDtos {

    private SnapshotDtos() {}

    public record CreateSnapshotRequest(
            @Size(max = 120) String label
    ) {}

    public record SnapshotSummaryDto(
            long id,
            String label,
            long cursorSeq,
            int recordCount,
            int sizeBytes,
            long createdAtEpochMs
    ) {}

    public record SnapshotListResponse(
            List<SnapshotSummaryDto> snapshots,
            int maxRetention
    ) {}

    public record RestoreSnapshotResponse(
            long restoredSnapshotId,
            long safetySnapshotId,
            int restoredRecords,
            int tombstonedRecords,
            long serverCursor
    ) {}
}
