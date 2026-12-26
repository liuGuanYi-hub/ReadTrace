package com.readtrace.server.sync;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 进程内轻量 SSE 变更事件总线（零 Redis/MQ 依赖）。
 * 仅向同一 userId 的在线连接广播轻量游标通知；无订阅者时零开销。
 */
@Component
public class SyncEventBus {

    private static final long EMITTER_TIMEOUT_MS = 25_000L;

    private final Map<Long, CopyOnWriteArrayList<SseEmitter>> emittersByUser = new ConcurrentHashMap<>();

    public record SyncChangeEvent(long cursor, String reason, long timestampMs) {}

    public SseEmitter subscribe(long userId, long currentCursor, long nowMs) {
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        CopyOnWriteArrayList<SseEmitter> list =
                emittersByUser.computeIfAbsent(userId, k -> new CopyOnWriteArrayList<>());
        list.add(emitter);

        Runnable cleanup = () -> removeEmitter(userId, emitter);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(ex -> cleanup.run());

        try {
            emitter.send(SseEmitter.event()
                    .name("ready")
                    .data(new SyncChangeEvent(currentCursor, "connected", nowMs)));
        } catch (IOException ex) {
            cleanup.run();
        }
        return emitter;
    }

    public void publishAfterCommit(long userId, long cursor, String reason, long timestampMs) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    publish(userId, cursor, reason, timestampMs);
                }
            });
        } else {
            publish(userId, cursor, reason, timestampMs);
        }
    }

    public void publish(long userId, long cursor, String reason, long timestampMs) {
        List<SseEmitter> list = emittersByUser.get(userId);
        if (list == null || list.isEmpty()) {
            return;
        }
        SyncChangeEvent event = new SyncChangeEvent(cursor, reason, timestampMs);
        for (SseEmitter emitter : list) {
            try {
                emitter.send(SseEmitter.event().name("sync").data(event));
            } catch (Exception ex) {
                removeEmitter(userId, emitter);
            }
        }
    }

    public void unsubscribe(long userId, SseEmitter emitter) {
        removeEmitter(userId, emitter);
    }

    public int subscriberCount(long userId) {
        List<SseEmitter> list = emittersByUser.get(userId);
        return list == null ? 0 : list.size();
    }

    private void removeEmitter(long userId, SseEmitter emitter) {
        CopyOnWriteArrayList<SseEmitter> list = emittersByUser.get(userId);
        if (list == null) return;
        list.remove(emitter);
        if (list.isEmpty()) {
            emittersByUser.remove(userId, list);
        }
    }
}
