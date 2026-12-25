package com.example.readtrace.widget

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import com.example.readtrace.R
import com.example.readtrace.util.HapticFeedbackEngine
import com.example.readtrace.util.MotionTokens

/**
 * 墨色烟玻璃悬浮返回钮。
 *
 * 设计语言：深墨渐变圆片 + 白描细边 + 左上汗珠高光。压按时箭头向左“抽弦”回拉、
 * 两道速度线扫出方向脉冲，松手以弹性曲线归位；点击时圆内扩散一圈涟漪，
 * 并触发应用统一触感引擎的轻响。日夜主题共用同一枚深墨玻璃，使其在纸感浅底
 * 与宇宙深底页面上都保持稳定对比。
 */
class BackOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onBackActivated: (() -> Unit)? = null

    private companion object {
        // 深色烟玻璃（夜间及暗底独立画布使用）
        const val DARK_GLASS_TOP = 0xF2242426.toInt()
        const val DARK_GLASS_BOTTOM = 0xDE161618.toInt()
        const val DARK_STROKE_REST = 0x26FFFFFF
        const val DARK_STROKE_AFFIXED = 0x3DFFFFFF
        const val DARK_ARROW_COLOR = Color.WHITE
        const val DARK_SHEEN_ALPHA = 0x1AFFFFFF

        // 浅色白瓷玻璃（日间常规浅底页页首态）；滚离页首（affixed）后切为深色半透明胶囊确保压在任何浅/深封面上均清晰
        const val LIGHT_GLASS_TOP = 0xF5FFFFFF.toInt()
        const val LIGHT_GLASS_BOTTOM = 0xEBF2F2F7.toInt()
        const val LIGHT_STROKE_REST = 0x14000000
        const val LIGHT_STROKE_AFFIXED = 0x38FFFFFF
        const val LIGHT_ARROW_COLOR = 0xFF1C1C1E.toInt()
        const val LIGHT_SHEEN_ALPHA = 0x40FFFFFF
        const val LIGHT_AFFIXED_GLASS_TOP = 0xC91A1A1C.toInt()
        const val LIGHT_AFFIXED_GLASS_BOTTOM = 0xBA141416.toInt()
    }

    private var lightSurface = false
    private var isAffixedState = false
    private val strokeRest get() = if (lightSurface) LIGHT_STROKE_REST else DARK_STROKE_REST
    private val strokeAffixed get() = if (lightSurface) LIGHT_STROKE_AFFIXED else DARK_STROKE_AFFIXED

    // ---- 动画驱动量 -------------------------------------------------------
    /** 箭头向左回拉的位移（px） */
    private var arrowPullPx = 0f
    /** 速度线拖尾相位 0..1 */
    private var trailPhase = -1f
    /** 点击脉冲相位 0..1 */
    private var pulsePhase = -1f
    /** 按压缩放系数 */
    private var pressScale = 1f
    /** 描边当前颜色 */
    private var strokeCurrent = DARK_STROKE_REST

    private var pullAnimator: ValueAnimator? = null
    private var trailAnimator: ValueAnimator? = null
    private var pulseAnimator: ValueAnimator? = null
    private var scaleAnimator: ValueAnimator? = null

    // ---- 画笔 -------------------------------------------------------------
    private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = DARK_ARROW_COLOR
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = DARK_ARROW_COLOR
    }
    private val pulsePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = DARK_ARROW_COLOR
    }
    private val clipCircle = Path()

    init {
        isClickable = true
        isFocusable = true
        contentDescription = context.getString(R.string.action_back)
        elevation = dpf(6f)
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setOval(0, 0, view.width.coerceAtLeast(1), view.height.coerceAtLeast(1))
            }
        }
    }

    private fun dpf(value: Float): Float = value * resources.displayMetrics.density

    // ---- 测量 -------------------------------------------------------------

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val fallback = dpf(46f).toInt()
        setMeasuredDimension(
            resolveAdjustedSize(fallback, widthMeasureSpec),
            resolveAdjustedSize(fallback, heightMeasureSpec)
        )
    }

    private fun resolveAdjustedSize(want: Int, spec: Int): Int {
        return when (MeasureSpec.getMode(spec)) {
            MeasureSpec.EXACTLY -> MeasureSpec.getSize(spec)
            MeasureSpec.AT_MOST -> minOf(want, MeasureSpec.getSize(spec))
            else -> want
        }
    }

    /** 切换为浅色白瓷玻璃（用于日间浅底页面，避免深黑圆钮显得突兀） */
    fun setLightSurface(enabled: Boolean) {
        if (lightSurface == enabled) return
        lightSurface = enabled
        val arrowColor = if (enabled) LIGHT_ARROW_COLOR else DARK_ARROW_COLOR
        arrowPaint.color = arrowColor
        dashPaint.color = arrowColor
        pulsePaint.color = arrowColor
        strokeCurrent = strokeRest
        elevation = dpf(if (enabled) 3f else 6f)
        if (width > 0 && height > 0) {
            rebuildShaders(width, height)
        }
        invalidate()
    }

    private fun rebuildShaders(w: Int, h: Int) {
        val r = minOf(w, h) / 2f
        val useLightColors = lightSurface && !isAffixedState
        val top = if (useLightColors) LIGHT_GLASS_TOP else if (lightSurface) LIGHT_AFFIXED_GLASS_TOP else DARK_GLASS_TOP
        val bottom = if (useLightColors) LIGHT_GLASS_BOTTOM else if (lightSurface) LIGHT_AFFIXED_GLASS_BOTTOM else DARK_GLASS_BOTTOM
        val sheen = if (useLightColors) LIGHT_SHEEN_ALPHA else DARK_SHEEN_ALPHA
        val arrowColor = if (useLightColors) LIGHT_ARROW_COLOR else DARK_ARROW_COLOR
        arrowPaint.color = arrowColor
        dashPaint.color = arrowColor
        pulsePaint.color = arrowColor
        glassPaint.shader = LinearGradient(
            w / 2f, 0f,
            w / 2f, h.toFloat(),
            top, bottom,
            Shader.TileMode.CLAMP
        )
        sheenPaint.shader = RadialGradient(
            w * 0.34f,
            h * 0.16f,
            r * 1.5f,
            intArrayOf(sheen, Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val r = minOf(w, h) / 2f
        clipCircle.reset()
        clipCircle.addCircle(w / 2f, h / 2f, r, Path.Direction.CW)
        rebuildShaders(w, h)
    }

    // ---- 绘制 -------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || height == 0) return
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 2f
        val hairline = dpf(1f)

        canvas.save()
        canvas.scale(pressScale, pressScale, cx, cy)

        // 玻璃墨片本体
        canvas.drawCircle(cx, cy, r - hairline, glassPaint)
        // 左上汗珠高光（裁剪进圆内）
        if (sheenPaint.shader != null) {
            canvas.save()
            canvas.clipPath(clipCircle)
            canvas.drawCircle(cx, cy, r, sheenPaint)
            canvas.restore()
        }
        // 白描细边
        strokePaint.strokeWidth = hairline
        strokePaint.color = strokeCurrent
        canvas.drawCircle(cx, cy, r - hairline / 2f, strokePaint)

        // 箭头（轴杆 + 雪佛龙头部），随 pull 整体向左“抽弦”
        canvas.save()
        canvas.translate(-arrowPullPx, 0f)
        arrowPaint.strokeWidth = dpf(2.2f)
        val tipX = cx - dpf(5.6f)
        val tailX = cx + dpf(6.8f)
        val headSpan = dpf(4.6f)
        val headHalf = dpf(4.4f)
        canvas.drawLine(tailX, cy, tipX, cy, arrowPaint)
        canvas.drawLine(tipX + headSpan, cy - headHalf, tipX, cy, arrowPaint)
        canvas.drawLine(tipX + headSpan, cy + headHalf, tipX, cy, arrowPaint)

        // 速度线：两道自尾部滑出并消散的短划
        if (trailPhase in 0f..1f) {
            val inv = 1f - trailPhase
            val base = tailX + dpf(4.5f)
            dashPaint.strokeWidth = dpf(2f)
            dashPaint.alpha = (inv * 110).toInt().coerceIn(0, 255)
            val d1x = base + trailPhase * dpf(7f)
            canvas.drawLine(d1x, cy, d1x + dpf(3.4f), cy, dashPaint)
            dashPaint.alpha = (inv * 70).toInt().coerceIn(0, 255)
            val d2x = base + dpf(2f) + trailPhase * dpf(10f)
            canvas.drawLine(d2x, cy, d2x + dpf(2.2f), cy, dashPaint)
        }
        canvas.restore()

        // 点击脉冲涟漪：由心向外扩张后消隐
        if (pulsePhase in 0f..1f) {
            val p = pulsePhase
            pulsePaint.alpha = ((1f - p) * 105).toInt().coerceIn(0, 255)
            pulsePaint.strokeWidth = dpf(2.4f - 1.6f * p)
            val pr = (r * (0.55f + 0.4f * p)).coerceAtMost(r - hairline / 2f)
            canvas.drawCircle(cx, cy, pr, pulsePaint)
        }

        canvas.restore()
    }

    // ---- 状态控制 ---------------------------------------------------------

    /**
     * 页面滚离顶部后进入“附着”态：描边略亮、投影抬升。
     * 幂等调用安全。
     */
    fun setAffixed(affixed: Boolean) {
        val targetStroke = if (affixed) strokeAffixed else strokeRest
        val baseZ = if (lightSurface) 3f else 6f
        val targetZ = dpf(if (affixed) baseZ + 5f else baseZ)
        if (isAffixedState == affixed && strokeCurrent == targetStroke && translationZ == targetZ) return
        isAffixedState = affixed
        strokeCurrent = targetStroke
        if (width > 0 && height > 0) {
            rebuildShaders(width, height)
        }
        animate().translationZ(targetZ)
            .setDuration(MotionTokens.Duration.STANDARD)
            .setInterpolator(MotionTokens.Easing.ENTER)
            .start()
        invalidate()
    }

    /** 入场：自左侧半透明缩入并带轻微过冲 */
    fun playEnter() {
        alpha = 0f
        translationX = dpf(-16f)
        scaleX = 0.6f
        scaleY = 0.6f
        animate()
            .alpha(1f)
            .translationX(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(MotionTokens.Duration.SEQUENCE)
            .setStartDelay(80L)
            // 原为 Overshoot(1.7)，注释自述是「轻微过冲」——归入 EMPHASIS(1.2) 更贴合其本意
            .setInterpolator(MotionTokens.Easing.EMPHASIS)
            .start()
    }

    private fun playPressDown() {
        cancel(pullAnimator)
        pullAnimator = animateFloat(from = arrowPullPx, to = dpf(3.2f),
            duration = MotionTokens.Duration.INSTANT,
            interpolator = MotionTokens.Easing.ENTER) { arrowPullPx = it }
        playScaleTo(0.87f, MotionTokens.Duration.QUICK)
        startTrail()
    }

    private fun playRelease() {
        cancel(pullAnimator)
        pullAnimator = animateFloat(from = arrowPullPx, to = 0f,
            duration = MotionTokens.Duration.CINEMATIC,
            interpolator = MotionTokens.Easing.PLAYFUL) { arrowPullPx = it }
        playScaleTo(1f, MotionTokens.Duration.EMPHASIS)
    }

    private fun playScaleTo(target: Float, duration: Long) {
        cancel(scaleAnimator)
        scaleAnimator = ValueAnimator.ofFloat(pressScale, target).apply {
            this.duration = duration
            this.interpolator =
                if (target < pressScale) MotionTokens.Easing.EXIT else MotionTokens.Easing.PLAYFUL
            addUpdateListener {
                pressScale = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun startTrail() {
        cancel(trailAnimator)
        trailPhase = 0f
        trailAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = MotionTokens.Duration.CINEMATIC
            interpolator = MotionTokens.Easing.ENTER
            addUpdateListener {
                trailPhase = it.animatedFraction
                invalidate()
            }
            start()
        }
    }

    private fun playPulse() {
        cancel(pulseAnimator)
        pulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = MotionTokens.Duration.EMPHASIS
            // 原本无插值器，即系统默认的 AccelerateDecelerate；显式写成 STANDARD 档，行为不变
            interpolator = MotionTokens.Easing.STANDARD
            addUpdateListener {
                pulsePhase = it.animatedFraction
                invalidate()
            }
            start()
        }
    }

    private fun cancel(animator: ValueAnimator?) {
        animator?.cancel()
    }

    private fun animateFloat(
        from: Float,
        to: Float,
        duration: Long,
        interpolator: android.animation.TimeInterpolator,
        onUpdate: (Float) -> Unit
    ): ValueAnimator = ValueAnimator.ofFloat(from, to).apply {
        this.duration = duration
        this.interpolator = interpolator
        addUpdateListener { onUpdate(it.animatedValue as Float) }
        start()
    }

    // ---- 触摸 -------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                playPressDown()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> playRelease()
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        playPulse()
        startTrail()
        HapticFeedbackEngine.lightClick(context)
        onBackActivated?.invoke()
        return super.performClick()
    }

    override fun onDetachedFromWindow() {
        pullAnimator?.cancel()
        trailAnimator?.cancel()
        pulseAnimator?.cancel()
        scaleAnimator?.cancel()
        super.onDetachedFromWindow()
    }
}
