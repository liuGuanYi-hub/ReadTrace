package com.readtrace.server.sync;

import com.readtrace.server.auth.AuthContext;
import com.readtrace.server.sync.SyncDtos.PullResponse;
import com.readtrace.server.sync.SyncDtos.PushRequest;
import com.readtrace.server.sync.SyncDtos.PushResponse;
import com.readtrace.server.sync.SyncDtos.SyncStatsResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Clock;

@RestController
@RequestMapping("/sync")
public class SyncController {

    private final SyncService syncService;
    private final SyncEventBus eventBus;
    private final Clock clock;

    public SyncController(SyncService syncService, SyncEventBus eventBus, Clock clock) {
        this.syncService = syncService;
        this.eventBus = eventBus;
        this.clock = clock;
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

    @GetMapping(path = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(HttpServletRequest httpRequest) {
        AuthContext ctx = (AuthContext) httpRequest.getAttribute(AuthContext.REQUEST_ATTR);
        return eventBus.subscribe(ctx.userId(), syncService.currentCursor(ctx.userId()), clock.millis());
    }
}
