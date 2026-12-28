package com.readtrace.server.snapshot;

import com.readtrace.server.auth.AuthContext;
import com.readtrace.server.snapshot.SnapshotDtos.CreateSnapshotRequest;
import com.readtrace.server.snapshot.SnapshotDtos.RestoreSnapshotResponse;
import com.readtrace.server.snapshot.SnapshotDtos.SnapshotDetailResponse;
import com.readtrace.server.snapshot.SnapshotDtos.SnapshotListResponse;
import com.readtrace.server.snapshot.SnapshotDtos.SnapshotSummaryDto;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/sync")
public class SnapshotController {

    private final SnapshotService snapshotService;

    public SnapshotController(SnapshotService snapshotService) {
        this.snapshotService = snapshotService;
    }

    @PostMapping("/snapshots")
    public SnapshotSummaryDto createSnapshot(
            HttpServletRequest httpRequest,
            @Valid @RequestBody(required = false) CreateSnapshotRequest request
    ) {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        return snapshotService.createSnapshot(ctx.userId(), request == null ? null : request.label());
    }

    @GetMapping("/snapshots")
    public SnapshotListResponse listSnapshots(HttpServletRequest httpRequest) {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        return snapshotService.listSnapshots(ctx.userId());
    }

    @GetMapping("/snapshots/{id}")
    public SnapshotDetailResponse getSnapshotDetail(
            HttpServletRequest httpRequest,
            @PathVariable("id") long snapshotId
    ) {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        return snapshotService.getSnapshotDetail(ctx.userId(), snapshotId);
    }

    @PostMapping("/snapshots/{id}/restore")
    public RestoreSnapshotResponse restoreSnapshot(
            HttpServletRequest httpRequest,
            @PathVariable("id") long snapshotId
    ) {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        return snapshotService.restoreSnapshot(ctx.userId(), snapshotId);
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> exportJson(HttpServletRequest httpRequest) {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        byte[] jsonBytes = snapshotService.exportBackupJson(ctx.userId());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"readtrace-export.json\"")
                .contentType(MediaType.APPLICATION_JSON)
                .body(jsonBytes);
    }
}
