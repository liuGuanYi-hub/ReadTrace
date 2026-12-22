package com.example.readtrace.util

import android.app.Activity
import android.app.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner

/**
 * 弹窗生命周期守卫：
 * 1. 避免 Activity 正在结束/已销毁时调用 `show()` 抛 `BadTokenException`；
 * 2. 绑定 `LifecycleOwner` 的 `ON_DESTROY` 自动 `dismiss()`，防止 `WindowLeaked`。
 */
object DialogLifecycleHelper {

    fun showSafely(
        activity: Activity,
        dialog: Dialog,
        onDismiss: (() -> Unit)? = null,
    ): Boolean {
        if (activity.isFinishing || activity.isDestroyed) return false
        val owner = activity as? LifecycleOwner
        val lifecycle = owner?.lifecycle
        if (lifecycle != null && lifecycle.currentState == Lifecycle.State.DESTROYED) {
            return false
        }

        val observer = lifecycle?.let { lc ->
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_DESTROY) {
                    runCatching {
                        if (dialog.isShowing) {
                            dialog.dismiss()
                        }
                    }
                }
            }.also { lc.addObserver(it) }
        }

        dialog.setOnDismissListener {
            if (lifecycle != null && observer != null) {
                lifecycle.removeObserver(observer)
            }
            onDismiss?.invoke()
        }

        return runCatching {
            dialog.show()
            true
        }.getOrElse {
            if (lifecycle != null && observer != null) {
                lifecycle.removeObserver(observer)
            }
            false
        }
    }
}
