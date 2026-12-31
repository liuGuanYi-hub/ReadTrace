package com.example.readtrace.widget

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import com.example.readtrace.R
import com.example.readtrace.util.HapticFeedbackEngine
import com.example.readtrace.util.MotionTokens

/**
 * 全站统一极简返回键。
 *
 * 设计语言（与详情页 `ic_poster_back` 完全一致）：
 * - 页首静止态：无底框、无渐变、无描边、无阴影，仅一枚纤细的左尖角箭头 `<`；
 * - 滚动附着态（affixed）：当页面滚离顶部可能穿过返回键下方时，柔和淡入一层
 *   极轻的半透明圆底与发丝描边，确保压在任意深浅封面上都清晰可读；
 * - 触控热区维持 40dp × 40dp，按压仅做克制的缩放与透明反馈，不抢内容视线。
 */
class BackOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var onBackActivated: (() -> Unit)? = null

    private companion object {
        const val VIEW_SIZE_DP = 40f

        // 箭头颜色
        const val DARK_ARROW_COLOR = Color.WHITE
        const val LIGHT_ARROW_COLOR = 0xFF1C1C1E.toInt()

        // 滚动附着态极轻背衬（页首完全透明）
        const val DARK_AFFIXED_FILL = 0xB81C1C1E.toInt()
        const val DARK_AFFIXED_STROKE = 0x26FFFFFF
        const val LIGHT_AFFIXED_FILL = 0xD8FFFFFF.toInt()
        const val LIGHT_AFFIXED_STROKE = 0x1A000000
    }

    private var lightSurface = false
    private var isAffixedState = false

    /** 附着态圆底不透明度 0..1 */
    private var backdropAlpha = 0f
    private var pressScale = 1f

    private var backdropAnimator: ValueAnimator? = null
    private var scaleAnimator: ValueAnimator? = null

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val chevronPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = DARK_ARROW_COLOR
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val chevronPath = Path()

    init {
        isClickable = true
        isFocusable = true
        contentDescription = context.getString(R.string.action_back)
        elevation = 0f
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setOval(0, 0, view.width.coerceAtLeast(1), view.height.coerceAtLeast(1))
            }
        }
    }

    private fun dpf(value: Float): Float = value * resources.displayMetrics.density

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val want = dpf(VIEW_SIZE_DP).toInt()
        setMeasuredDimension(
            resolveAdjustedSize(want, widthMeasureSpec),
            resolveAdjustedSize(want, heightMeasureSpec),
        )
    }

    private fun resolveAdjustedSize(want: Int, spec: Int): Int = when (MeasureSpec.getMode(spec)) {
        MeasureSpec.EXACTLY -> MeasureSpec.getSize(spec)
        MeasureSpec.AT_MOST -> minOf(want, MeasureSpec.getSize(spec))
        else -> want
    }

    /** 切换为浅色表面模式（日间浅底页面使用深墨箭头 + 浅白半透明附着圆底） */
    fun setLightSurface(enabled: Boolean) {
        if (lightSurface == enabled) return
        lightSurface = enabled
        chevronPaint.color = if (enabled) LIGHT_ARROW_COLOR else DARK_ARROW_COLOR
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        // 与 res/drawable/ic_poster_back.xml（24dp viewport: M15,5 L8,12 L15,19）严格同形
        val iconSize = dpf(22f)
        val scale = iconSize / 24f
        val left = (w - iconSize) / 2f
        val top = (h - iconSize) / 2f
        chevronPath.reset()
        chevronPath.moveTo(left + 15f * scale, top + 5f * scale)
        chevronPath.lineTo(left + 8f * scale, top + 12f * scale)
        chevronPath.lineTo(left + 15f * scale, top + 19f * scale)
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || height == 0) return
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 2f - dpf(2f)

        canvas.save()
        canvas.scale(pressScale, pressScale, cx, cy)

        // 仅在滚离页首时淡入极轻毛玻璃圆底
        if (backdropAlpha > 0.01f) {
            val baseFill = if (lightSurface) LIGHT_AFFIXED_FILL else DARK_AFFIXED_FILL
            val baseStroke = if (lightSurface) LIGHT_AFFIXED_STROKE else DARK_AFFIXED_STROKE
            fillPaint.color = applyAlpha(baseFill, backdropAlpha)
            strokePaint.color = applyAlpha(baseStroke, backdropAlpha)
            strokePaint.strokeWidth = dpf(0.75f)
            canvas.drawCircle(cx, cy, r, fillPaint)
            canvas.drawCircle(cx, cy, r, strokePaint)
        }

        // 极简左尖角箭头 `<`
        chevronPaint.color = if (lightSurface) LIGHT_ARROW_COLOR else DARK_ARROW_COLOR
        chevronPaint.strokeWidth = dpf(1.9f)
        canvas.drawPath(chevronPath, chevronPaint)

        canvas.restore()
    }

    private fun applyAlpha(color: Int, factor: Float): Int {
        val alpha = (Color.alpha(color) * factor.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (alpha shl 24)
    }

    /** 页面滚离顶部时柔和浮现极轻圆底；回到页首退回纯箭头 */
    fun setAffixed(affixed: Boolean) {
        if (isAffixedState == affixed) return
        isAffixedState = affixed
        val target = if (affixed) 1f else 0f
        backdropAnimator?.cancel()
        backdropAnimator = ValueAnimator.ofFloat(backdropAlpha, target).apply {
            duration = MotionTokens.Duration.QUICK
            interpolator = MotionTokens.Easing.STANDARD
            addUpdateListener {
                backdropAlpha = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    /** 首帧立即可见，避免进场瞬间箭头不可见或闪跳 */
    fun playEnter() {
        alpha = 1f
    }

    private fun playScaleTo(target: Float, duration: Long) {
        scaleAnimator?.cancel()
        scaleAnimator = ValueAnimator.ofFloat(pressScale, target).apply {
            this.duration = duration
            this.interpolator = MotionTokens.Easing.STANDARD
            addUpdateListener {
                pressScale = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                playScaleTo(0.86f, MotionTokens.Duration.INSTANT)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                playScaleTo(1f, MotionTokens.Duration.QUICK)
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        HapticFeedbackEngine.lightClick(context)
        onBackActivated?.invoke()
        return super.performClick()
    }

    override fun onDetachedFromWindow() {
        backdropAnimator?.cancel()
        scaleAnimator?.cancel()
        super.onDetachedFromWindow()
    }
}
