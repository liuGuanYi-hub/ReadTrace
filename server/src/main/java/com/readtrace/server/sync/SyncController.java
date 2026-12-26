package com.readtrace.server.sync;

import com.readtrace.server.auth.AuthContext;
import com.readtrace.server.sync.SyncDtos.PullResponse;
import com.readtrace.server.sync.SyncDtos.PushRequest;
import com.readtrace.server.sync.SyncDtos.PushResponse;
import com.readtrace.server.sync.SyncDtos.SyncStatsResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/sync")
public class SyncController {

    private final SyncService syncService;

    public SyncController(SyncService syncService) {
        this.syncService = syncService;
    }

    @PostMapping("/push")
    public PushResponse push(
            HttpServletRequest httpRequest,
            @Valid @RequestBody PushRequest request
    ) {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        return syncService.push(ctx.userId(), request);
    }

    @GetMapping("/pull")
    public PullResponse pull(
            HttpServletRequest httpRequest,
            @RequestParam(defaultValue = "0") long cursor,
            @RequestParam(defaultValue = "200") int limit
    ) {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        return syncService.pull(ctx.userId(), cursor, limit);
    }

    @GetMapping("/stats")
    public SyncStatsResponse stats(HttpServletRequest httpRequest) {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        return syncService.stats(ctx.userId());
    }
}
