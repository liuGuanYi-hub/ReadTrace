package com.example.readtrace.ui.fragment

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.example.readtrace.R
import com.example.readtrace.util.MotionTokens
import com.example.readtrace.util.ThemeHelper

/**
 * 藏库页底部翻页条、页尾收尾文案与回到顶部按钮动效辅助（自 LibraryFragment 抽出）。
 */
internal object LibraryPagerHelper {

    fun pageCount(total: Int, pageSize: Int): Int =
        if (total <= 0) 0 else (total + pageSize - 1) / pageSize

    fun updatePager(
        pagerBar: View,
        indicator: TextView,
        prevButton: TextView,
        nextButton: TextView,
        currentPage: Int,
        totalPages: Int,
    ) {
        if (totalPages <= 1) {
            pagerBar.visibility = View.GONE
            return
        }
        pagerBar.visibility = View.VISIBLE
        indicator.text = "${currentPage + 1} / $totalPages"
        setPagerButtonEnabled(prevButton, currentPage > 0)
        setPagerButtonEnabled(nextButton, currentPage < totalPages - 1)
    }

    /**
     * 刻意保持 clickable=true：禁用时仍消费触摸事件，避免首页/末页误点穿透到底层卡片。
     */
    private fun setPagerButtonEnabled(button: TextView, enabled: Boolean) {
        button.isEnabled = enabled
        button.isClickable = true
        button.alpha = if (enabled) 1f else 0.35f
    }

    fun updateEndNote(
        ctx: Context,
        container: LinearLayout,
        existingNote: TextView?,
        total: Int,
        currentPage: Int,
        totalPages: Int,
        dpToPx: (Int) -> Int,
    ): TextView {
        val note = existingNote ?: TextView(ctx).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(ThemeHelper.resolveColor(ctx, R.attr.rtMuted))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dpToPx(18)
                bottomMargin = dpToPx(14)
            }
        }
        if (total > 0 && currentPage >= totalPages - 1) {
            note.text = "已展示全部 $total 部"
            note.visibility = View.VISIBLE
        } else {
            note.visibility = View.GONE
        }
        if (note.parent == null) {
            container.addView(note)
        } else if (container.indexOfChild(note) != container.childCount - 1) {
            container.removeView(note)
            container.addView(note)
        }
        return note
    }

    fun animateScrollTopButton(
        button: View,
        shouldShow: Boolean,
        dpToPx: (Int) -> Int,
        isStillVisible: () -> Boolean,
    ) {
        button.animate().cancel()
        if (shouldShow) {
            button.visibility = View.VISIBLE
            button.alpha = 0f
            button.scaleX = 0.85f
            button.scaleY = 0.85f
            button.translationY = dpToPx(10).toFloat()
            button.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .setDuration(MotionTokens.Duration.STANDARD)
                .setInterpolator(MotionTokens.Easing.ENTER)
                .start()
        } else {
            button.animate()
                .alpha(0f)
                .scaleX(0.85f)
                .scaleY(0.85f)
                .translationY(dpToPx(10).toFloat())
                .setDuration(MotionTokens.Duration.QUICK)
                .setInterpolator(MotionTokens.Easing.EXIT)
                .withEndAction {
                    if (!isStillVisible()) {
                        button.visibility = View.GONE
                    }
                }
                .start()
        }
    }
}
