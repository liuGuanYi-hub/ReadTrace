package com.example.readtrace.util

import java.util.concurrent.atomic.AtomicLong

/**
 * 线程安全的 HTTP 请求最小间隔节流器。
 *
 * 历史根因：原先多处客户端使用 `System.currentTimeMillis().toInt()` 存入 `AtomicInteger`，
 * 13 位毫秒时间戳溢出为负数后导致 `interval - (now - last)` 算出约 +20 亿毫秒（线程睡死 20 余天）。
 * 统一改为 64 位 [AtomicLong] 并严格钳制等待上限为 [intervalMs]，彻底杜绝溢出与时钟回拨长眠。
 */
class RequestPacer(private val intervalMs: Long) {

    private val lastRequestAtMs = AtomicLong(0L)

    /** 若距上次请求不足 [intervalMs]，阻塞补齐差值；首调、时钟回拨或超大差值均不异常阻塞。 */
    fun pace() {
        val delayMs = reserveDelayMs(System.currentTimeMillis())
        if (delayMs > 0L) {
            try {
                Thread.sleep(delayMs)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    internal fun reserveDelayMs(nowMs: Long): Long {
        val lastMs = lastRequestAtMs.getAndSet(nowMs)
        return computeDelayMs(nowMs, lastMs, intervalMs)
    }

    companion object {
        internal fun computeDelayMs(nowMs: Long, lastMs: Long, intervalMs: Long): Long {
            if (intervalMs <= 0L || lastMs <= 0L) return 0L
            val elapsedMs = nowMs - lastMs
            // 时钟回拨（elapsedMs < 0）或已超过最小间隔时均不再睡眠
            if (elapsedMs < 0L || elapsedMs >= intervalMs) return 0L
            return (intervalMs - elapsedMs).coerceIn(0L, intervalMs)
        }
    }
}
