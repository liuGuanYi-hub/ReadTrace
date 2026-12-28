package com.readtrace.server.snapshot;

import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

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

    public record SnapshotDetailResponse(
            long id,
            String label,
            long cursorSeq,
            int recordCount,
            int sizeBytes,
            long createdAtEpochMs,
            Map<String, Integer> entityCounts,
            Map<String, Integer> currentEntityCounts,
            int addedSinceSnapshot,
            int removedSinceSnapshot,
            int modifiedSinceSnapshot,
            List<String> sampleAddedBooks,
            List<String> sampleRemovedBooks,
            List<String> sampleModifiedBooks
    ) {}

    public record RestoreSnapshotResponse(
            long restoredSnapshotId,
            long safetySnapshotId,
            int restoredRecords,
            int tombstonedRecords,
            long serverCursor
    ) {}
}
