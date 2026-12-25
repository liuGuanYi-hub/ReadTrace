package com.example.readtrace.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import com.example.readtrace.R
import com.example.readtrace.util.MotionTokens
import com.example.readtrace.util.ThemeHelper

/**
 * 藏书印谱顶部圆环总览仪表：柔和朱砂至鎏金渐变弧线 + 衬线达成数字，替代生硬黑横条。
 */
class SealProgressRingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var unlockedCount = 0
    private var totalCount = 10
    private var animatedRatio = 0f
    private var animator: ValueAnimator? = null

    private val arcRect = RectF()
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val countPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    }
    private val totalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
    }

    private fun dpf(v: Float): Float = v * resources.displayMetrics.density

    fun setProgress(unlocked: Int, total: Int, animate: Boolean = true) {
        unlockedCount = unlocked.coerceAtLeast(0)
        totalCount = total.coerceAtLeast(1)
        val target = (unlockedCount.toFloat() / totalCount.toFloat()).coerceIn(0f, 1f)
        animator?.cancel()
        if (!animate || !isAttachedToWindow) {
            animatedRatio = target
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(0f, target).apply {
            duration = MotionTokens.Duration.SEQUENCE + 180L
            interpolator = MotionTokens.Easing.ENTER
            addUpdateListener {
                animatedRatio = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val target = (unlockedCount.toFloat() / totalCount.toFloat()).coerceIn(0f, 1f)
        if (animatedRatio == 0f && target > 0f) {
            setProgress(unlockedCount, totalCount, animate = true)
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildShader(w, h)
    }

    private fun rebuildShader(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val isDark = ThemeHelper.isDarkMode(context)
        val start = if (isDark) 0xFFE36B61.toInt() else 0xFFB83B32.toInt()
        val mid = if (isDark) 0xFFE6BE67.toInt() else 0xFFC28B2C.toInt()
        val end = if (isDark) 0xFF63B3A3.toInt() else 0xFF2D6A5E.toInt()
        progressPaint.shader = SweepGradient(
            w / 2f,
            h / 2f,
            intArrayOf(start, mid, end, start),
            floatArrayOf(0f, 0.45f, 0.85f, 1f),
        )
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val inkColor = ThemeHelper.resolveColor(context, R.attr.rtInk)
        val mutedColor = ThemeHelper.resolveColor(context, R.attr.rtMuted)
        val isDark = ThemeHelper.isDarkMode(context)

        val stroke = dpf(5.8f)
        val size = minOf(width, height).toFloat()
        val half = size / 2f - stroke / 2f - dpf(2f)
        val cx = width / 2f
        val cy = height / 2f
        arcRect.set(cx - half, cy - half, cx + half, cy + half)

        trackPaint.strokeWidth = stroke
        trackPaint.color = ColorUtils.setAlphaComponent(inkColor, if (isDark) 0x22 else 0x12)
        canvas.drawOval(arcRect, trackPaint)

        if (animatedRatio > 0f) {
            if (progressPaint.shader == null) rebuildShader(width, height)
            progressPaint.strokeWidth = stroke
            canvas.save()
            canvas.rotate(-90f, cx, cy)
            canvas.drawArc(arcRect, 0f, animatedRatio * 360f, false, progressPaint)
            canvas.restore()
        }

        // 中央两段式数字：大衬线达成数 + 小淡分母
        countPaint.color = inkColor
        countPaint.textSize = size * 0.30f
        val countText = unlockedCount.toString()
        val fm1 = countPaint.fontMetrics
        val countBaseline = cy + dpf(1f) - fm1.descent * 0.35f
        canvas.drawText(countText, cx, countBaseline, countPaint)

        totalPaint.color = mutedColor
        totalPaint.textSize = size * 0.145f
        canvas.drawText("/ $totalCount", cx, cy + size * 0.24f, totalPaint)
    }
}
