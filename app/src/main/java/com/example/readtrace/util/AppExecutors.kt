package com.example.readtrace.util

import android.os.Handler
import android.os.Looper
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * 全应用统一的后台派工窗口。
 *
 * 背景：`BookDao` 的每个函数都是 `fun xxx(db: SQLiteDatabase, ...)` 同步返回，
 * 线程边界完全靠调用点自觉。改造前 UI 层散落着 32 处裸 `Thread {}`，既没有
 * 统一的线程上限，也没有统一的销毁判活——页面退出后回调仍可能写已销毁的 View。
 *
 * 约定：
 * - [io]    网络、图片解码、绘图等可并行的重活
 * - [single] 写库、导入导出等必须串行的活；进程启动时的预开库也排在这里，
 *            保证它在后续所有写操作之前完成
 * - 结果回主线程一律走 [onMain]，不要在业务代码里各自 new Handler
 *
 * 这不是 MVVM 的替代品，只保证「这行代码在哪个线程跑」有唯一答案。
 */
object AppExecutors {

    private const val IO_THREADS = 4

    private val seq = AtomicInteger(0)

    /** 可并行的后台任务，固定 4 线程；守护线程，进程退出时不阻塞 */
    val io: ExecutorService by lazy {
        Executors.newFixedThreadPool(IO_THREADS) { runnable ->
            Thread(runnable, "rt-io-${seq.incrementAndGet()}").apply { isDaemon = true }
        }
    }

    /** 必须串行的后台任务，单线程队列 */
    val single: ExecutorService by lazy {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "rt-serial").apply { isDaemon = true }
        }
    }

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    /** 统一回主线程；无论当前在哪个线程，一律排队到主线程执行，避免同步回调打乱时序 */
    fun onMain(block: () -> Unit) {
        mainHandler.post(block)
    }
}
