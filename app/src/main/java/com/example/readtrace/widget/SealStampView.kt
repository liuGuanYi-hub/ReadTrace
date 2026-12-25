package com.example.readtrace.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import com.example.readtrace.R
import com.example.readtrace.util.ThemeHelper

/**
 * 藏书印谱专用篆刻风双框印章组件。
 *
 * 按里程碑阶梯区分材质色系（朱砂 / 青黛 / 古铜 / 鎏金），并自动适配日夜主题对比度；
 * 未解锁态以淡虚线空印框呈现，避免死灰占位圆饼。
 */
class SealStampView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    enum class Tier(
        val label: String,
        val lightColor: Int,
        val darkColor: Int,
    ) {
        CINNABAR("朱砂", 0xFFB83B32.toInt(), 0xFFE36B61.toInt()),
        PINE("青黛", 0xFF2D6A5E.toInt(), 0xFF63B3A3.toInt()),
        BRONZE("古铜", 0xFF8C5B34.toInt(), 0xFFD49A6A.toInt()),
        GOLD("鎏金", 0xFFB88224.toInt(), 0xFFE6BE67.toInt()),
    }

    private var glyph: String = "印"
    private var tier: Tier = Tier.CINNABAR
    private var unlocked: Boolean = false

    private val rect = RectF()
    private val innerRect = RectF()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val outerStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val innerStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    }
    private val lockedDashEffect by lazy {
        DashPathEffect(floatArrayOf(dpf(4f), dpf(3.2f)), 0f)
    }

    private fun dpf(v: Float): Float = v * resources.displayMetrics.density

    fun bind(glyph: String, tier: Tier, unlocked: Boolean) {
        this.glyph = glyph.ifBlank { "印" }.take(1)
        this.tier = tier
        this.unlocked = unlocked
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val isDark = ThemeHelper.isDarkMode(context)
        val inkColor = ThemeHelper.resolveColor(context, R.attr.rtInk)
        val mutedColor = ThemeHelper.resolveColor(context, R.attr.rtMuted)
        val size = minOf(width, height).toFloat()
        val cx = width / 2f
        val cy = height / 2f
        val pad = dpf(2f)
        val half = size / 2f - pad

        rect.set(cx - half, cy - half, cx + half, cy + half)
        val corner = size * 0.24f

        if (unlocked) {
            val accent = if (isDark) tier.darkColor else tier.lightColor
            val washAlpha = if (isDark) 0x26 else 0x16
            fillPaint.color = ColorUtils.setAlphaComponent(accent, washAlpha)
            canvas.drawRoundRect(rect, corner, corner, fillPaint)

            // 外印框
            outerStrokePaint.pathEffect = null
            outerStrokePaint.strokeWidth = dpf(1.6f)
            outerStrokePaint.color = ColorUtils.setAlphaComponent(accent, if (isDark) 0xD8 else 0xC8)
            canvas.drawRoundRect(rect, corner, corner, outerStrokePaint)

            // 内细框（双圈篆印韵味）
            val inset = dpf(4.2f)
            innerRect.set(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset)
            innerStrokePaint.strokeWidth = dpf(0.8f)
            innerStrokePaint.color = ColorUtils.setAlphaComponent(accent, if (isDark) 0x6E else 0x52)
            canvas.drawRoundRect(innerRect, (corner - inset * 0.6f).coerceAtLeast(dpf(6f)), (corner - inset * 0.6f).coerceAtLeast(dpf(6f)), innerStrokePaint)

            // 鎏金与古铜高阶印章增加四方微小落款角标
            if (tier == Tier.GOLD || tier == Tier.BRONZE) {
                tickPaint.strokeWidth = dpf(1.4f)
                tickPaint.color = ColorUtils.setAlphaComponent(accent, if (isDark) 0xB8 else 0x99)
                val midX = cx
                val midY = cy
                val tickLen = dpf(2.8f)
                canvas.drawLine(midX, rect.top - dpf(0.3f), midX, rect.top + tickLen, tickPaint)
                canvas.drawLine(midX, rect.bottom - tickLen, midX, rect.bottom + dpf(0.3f), tickPaint)
                canvas.drawLine(rect.left - dpf(0.3f), midY, rect.left + tickLen, midY, tickPaint)
                canvas.drawLine(rect.right - tickLen, midY, rect.right + dpf(0.3f), midY, tickPaint)
            }

            textPaint.color = accent
        } else {
            fillPaint.color = ColorUtils.setAlphaComponent(inkColor, if (isDark) 0x0A else 0x06)
            canvas.drawRoundRect(rect, corner, corner, fillPaint)

            outerStrokePaint.strokeWidth = dpf(1.1f)
            outerStrokePaint.color = ColorUtils.setAlphaComponent(mutedColor, if (isDark) 0x66 else 0x55)
            outerStrokePaint.pathEffect = lockedDashEffect
            canvas.drawRoundRect(rect, corner, corner, outerStrokePaint)

            textPaint.color = ColorUtils.setAlphaComponent(mutedColor, if (isDark) 0x7A else 0x6B)
        }

        textPaint.textSize = size * 0.42f
        val fm = textPaint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) / 2f
        canvas.drawText(glyph, cx, baseline, textPaint)
    }
}
