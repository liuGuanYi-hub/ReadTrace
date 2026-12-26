package com.readtrace.server.share;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class ShareDtos {

    private ShareDtos() {}

    public record CreateShareLinkRequest(
            @NotBlank @Size(max = 24) String shareType,
            @Size(max = 64) String targetSyncId,
            @NotBlank @Size(max = 160) String title,
            JsonNode snapshot,
            Integer expiresInHours
    ) {}

    public record CreateShareLinkResponse(
            long id,
            String token,
            String sharePath,
            String shareType,
            String title,
            Long expiresAtEpochMs,
            long createdAtEpochMs
    ) {}

    public record ShareLinkSummaryDto(
            long id,
            String shareType,
            String targetSyncId,
            String title,
            int viewCount,
            boolean revoked,
            boolean expired,
            Long expiresAtEpochMs,
            Long revokedAtEpochMs,
            long createdAtEpochMs
    ) {}

    public record ShareLinkListResponse(
            List<ShareLinkSummaryDto> links
    ) {}

    public record RevokeShareResponse(boolean revoked) {}
}
