package com.example.readtrace.ui.common

import android.app.Activity
import android.util.Log
import androidx.fragment.app.Fragment
import com.example.readtrace.util.AppExecutors
import java.util.concurrent.Executor

private const val TAG = "UiAsync"

/**
 * UI 层专用的小工具：后台干活，回主线程前先判活。
 *
 * 存在的理由只有一个——把「查询挪后台 + 回来时页面还在不在」这两件事收敛到一处。
 * 之前是每个页面各自 `Thread { ... runOnUiThread { if (isFinishing) return@... } }`，
 * 写得对的地方侥幸没事，写漏的地方就是往已销毁的 View 上赋值。
 *
 * 用法：
 * ```
 * runOnIo({ dao.getBooks(db) }) { books -> render(books) }
 * ```
 * 页面的存活判断由这里统一负责，调用点不要再写一遍。
 */

/** Activity 版：work 在 [AppExecutors.io] 执行，then 回主线程且仅在页面存活时回调 */
fun <T> Activity.runOnIo(work: () -> T, then: ((T) -> Unit)? = null) =
    submit(AppExecutors.io, work, then, { !isFinishing && !isDestroyed })

/** Activity 版串行队列：写库、导出等不能并发的活走这里 */
fun <T> Activity.runOnSerial(work: () -> T, then: ((T) -> Unit)? = null) =
    submit(AppExecutors.single, work, then, { !isFinishing && !isDestroyed })

/** Fragment 版：以 isAdded 且 view 非空为存活判据 */
fun <T> Fragment.runOnIo(work: () -> T, then: ((T) -> Unit)? = null) =
    submit(AppExecutors.io, work, then, { isAdded && view != null })

/** Fragment 版串行队列 */
fun <T> Fragment.runOnSerial(work: () -> T, then: ((T) -> Unit)? = null) =
    submit(AppExecutors.single, work, then, { isAdded && view != null })

private fun <T> submit(
    executor: Executor,
    work: () -> T,
    then: ((T) -> Unit)?,
    isAlive: () -> Boolean,
) {
    executor.execute {
        val result = try {
            work()
        } catch (t: Throwable) {
            // 静默吞掉会让「后台任务悄悄失败」变成最难查的一类 bug，至少留一条日志
            Log.e(TAG, "后台任务抛出异常", t)
            return@execute
        }
        then?.let { callback ->
            AppExecutors.onMain {
                if (isAlive()) callback(result)
            }
        }
    }
}
