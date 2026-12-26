package com.example.readtrace.util

import android.os.Handler
import android.os.Looper
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.atomic.AtomicInteger

/**
 * 全应用统一的后台派工窗口（收口散落的独立线程池，全仓仅保留 io / single / scheduled 3 个池）。
 *
 * 约定：
 * - [io]        网络、图片解码、绘图、音频合成等可并行的任务（有界守护线程池）
 * - [single]    写库、导入导出、小组件读取等必须串行的任务
 * - [scheduled] 防抖推送、延迟调度等定时任务（单守护线程，勿直接跑长阻塞 IO）
 * - 结果回主线程一律走 [onMain]
 */
object AppExecutors {

    private val ioThreads = maxOf(4, minOf(6, Runtime.getRuntime().availableProcessors()))

    private val seq = AtomicInteger(0)

    /** 可并行的后台任务，4–6 线程；守护线程，进程退出时不阻塞 */
    val io: ExecutorService by lazy {
        Executors.newFixedThreadPool(ioThreads) { runnable ->
            Thread(runnable, "rt-io-${seq.incrementAndGet()}").apply { isDaemon = true }
        }
    }

    /** 必须串行的后台任务，单守护线程队列 */
    val single: ExecutorService by lazy {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "rt-serial").apply { isDaemon = true }
        }
    }

    /** 定时/防抖调度器，单守护线程；到期任务应立即转投 [io] 或 [single] 执行 */
    val scheduled: ScheduledExecutorService by lazy {
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "rt-sched").apply { isDaemon = true }
        }
    }

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    /** 统一回主线程；无论当前在哪个线程，一律排队到主线程执行，避免同步回调打乱时序 */
    fun onMain(block: () -> Unit) {
        mainHandler.post(block)
    }
}
