package com.example.readtrace.util

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.readtrace.R
import com.example.readtrace.VinylCassettePlayerActivity

/**
 * 「正在播放」全局悬浮胶囊：唱机在其他页面持续播放时，
 * 于当前页面 DecorView 底部居中悬浮一枚胶囊，点击随时跳回黑胶唱机页。
 *
 * 采用 DecorView 内浮层（同 [FloatingBack] 模式），无需系统悬浮窗权限；
 * 由 ReadTraceApplication 的 ActivityLifecycleCallbacks 在每个页面 Resume 时安装、
 * Pause 时移除；唱机页自身与暂停/停止态自动跳过。
 */
object VinylNowPlayingFloat {

    private const val TAG = "vinyl_now_playing_float"
    private const val BOTTOM_MARGIN_DP = 88f

    fun install(activity: Activity) {
        if (!VinylCassettePlayerActivity.isEnginePlaying) return
        if (activity is VinylCassettePlayerActivity) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        if (content.findViewWithTag<View>(TAG) != null) return

        val dp = activity.resources.displayMetrics.density
        val row = android.widget.LinearLayout(activity).apply {
            tag = TAG
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ContextCompat.getDrawable(activity, R.drawable.vinyl_now_playing_capsule)
            elevation = 12 * dp
            alpha = 0f
            animate().alpha(1f)
                .setStartDelay(200)
                .setDuration(MotionTokens.Duration.STANDARD)
                .setInterpolator(MotionTokens.Easing.ENTER)
                .start()
        }

        val label = TextView(activity).apply {
            text = "♪ 正在播放 · 回到唱机"
            textSize = 12.5f
            setTextColor(Color.WHITE)
            setPadding((14 * dp).toInt(), (9 * dp).toInt(), (10 * dp).toInt(), (9 * dp).toInt())
            setOnClickListener {
                row.isEnabled = false
                row.animate().alpha(0f)
                    .setDuration(MotionTokens.Duration.INSTANT)
                    .withEndAction {
                        activity.startActivity(Intent(activity, VinylCassettePlayerActivity::class.java))
                    }.start()
            }
        }

        val divider = View(activity).apply {
            setBackgroundColor(Color.argb(64, 255, 255, 255))
            layoutParams = android.widget.LinearLayout.LayoutParams((1 * dp).toInt().coerceAtLeast(1), (14 * dp).toInt())
        }

        val closeBtn = TextView(activity).apply {
            text = "✕"
            textSize = 12f
            setTextColor(Color.argb(220, 255, 255, 255))
            contentDescription = "停止播放并关闭悬浮胶囊"
            gravity = Gravity.CENTER
            setPadding((10 * dp).toInt(), (9 * dp).toInt(), (13 * dp).toInt(), (9 * dp).toInt())
            setOnClickListener {
                VinylCassettePlayerActivity.stopPlaybackFromFloat()
                row.animate().alpha(0f)
                    .setDuration(MotionTokens.Duration.INSTANT)
                    .withEndAction {
                        content.removeView(row)
                    }.start()
            }
        }

        row.addView(label)
        row.addView(divider)
        row.addView(closeBtn)

        content.addView(
            row,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ).apply { bottomMargin = (BOTTOM_MARGIN_DP * dp).toInt() },
        )
    }

    fun remove(activity: Activity) {
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        content.findViewWithTag<View>(TAG)?.let {
            it.animate().cancel()
            content.removeView(it)
        }
    }
}
