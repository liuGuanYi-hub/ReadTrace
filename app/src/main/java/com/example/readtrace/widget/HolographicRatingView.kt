package com.example.readtrace.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin
import com.example.readtrace.util.MotionTokens

/**
 * 🌟 作品全息流光评分与星级解密控件 (HolographicRatingView)
 *
 * P5 阶段二核心组件：
 * 1. 五星全息逐级弹入（Staggered Star Pop & Bounce）：5 颗星带物理弹簧曲线逐次点亮；
 * 2. 物理阻尼数字滚轮解密（Score Rolling Animation）：从 0.0 滚动过渡至目标评分；
 * 3. 全息彩虹流光扫光（Holographic Chromatic Shimmer Shader）：极光青/金曜黄/霓虹粉漫射流光；
 * 4. 触控回弹与二次流光触发机制。
 */
class HolographicRatingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var targetScore: Double = 0.0
    private var currentDisplayScore: Double = 0.0
    private var isRecorded: Boolean = false

    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
    }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    // T2.9：onDraw 热路径色彩常量化（不再每帧 parseColor）
    private val LABEL_DIM_COLOR = Color.parseColor("#A89F91")
    private val LABEL_GOLD_COLOR = Color.parseColor("#E0A96D")

    // 全息流光着色器
    private var shimmerTranslate: Float = 0f
    private var shimmerShader: LinearGradient? = null
    private val shaderMatrix = Matrix()
    private var shimmerAnimator: ValueAnimator? = null
    private var scoreAnimator: ValueAnimator? = null

    // 五星动画进度 [0..1]
    private val starProgresses = FloatArray(5) { 1.0f }

    private val holographicColors = intArrayOf(
        Color.parseColor("#E5C07B"), // 古铜雅金
        Color.parseColor("#5E9E71"), // 苔绿
        Color.parseColor("#C49A6C"), // 暖琥珀铜
        Color.parseColor("#E5C07B"), // 古铜雅金
    )

    init {
        textPaint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 20f, resources.displayMetrics)
        subTextPaint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f, resources.displayMetrics)
        subTextPaint.color = Color.parseColor("#A89F91")
    }

    fun setRating(score: Double?, animate: Boolean = true) {
        if (score == null || score <= 0.0) {
            isRecorded = false
            targetScore = 0.0
            currentDisplayScore = 0.0
            invalidate()
            return
        }

        isRecorded = true
        targetScore = score

        if (!animate) {
            currentDisplayScore = targetScore
            for (i in starProgresses.indices) {
                starProgresses[i] = 1.0f
            }
            invalidate()
            return
        }

        playRatingAnimation()
    }

    fun playRatingAnimation() {
        scoreAnimator?.cancel()
        shimmerAnimator?.cancel()

        // 1. 数值滚动动画
        currentDisplayScore = 0.0
        scoreAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = MotionTokens.Duration.CELEBRATION
            interpolator = MotionTokens.Easing.ENTER
            addUpdateListener { va ->
                val p = va.animatedValue as Float
                currentDisplayScore = targetScore * p

                // 计算 5 颗星分别的弹入进度
                val starFilledCount = (targetScore / 2.0).coerceIn(0.0, 5.0).toFloat()
                for (i in 0 until 5) {
                    val starThreshold = i / 5f
                    val starP = ((p - starThreshold) / 0.35f).coerceIn(0f, 1f)
                    starProgresses[i] = starP
                }

                invalidate()
            }
        }
        scoreAnimator?.start()

        // 2. 全息彩虹扫光
        shimmerAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1200L
            interpolator = LinearInterpolator()
            addUpdateListener { va ->
                val p = va.animatedValue as Float
                val w = width.toFloat().coerceAtLeast(300f)
                shimmerTranslate = -w + p * w * 2.2f
                invalidate()
            }
        }
        shimmerAnimator?.start()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) {
            if (isRecorded) {
                playRatingAnimation()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val density = resources.displayMetrics.density
        val desiredH = (38 * density).toInt()
        val desiredW = (240 * density).toInt()
        setMeasuredDimension(
            resolveSize(desiredW, widthMeasureSpec),
            resolveSize(desiredH, heightMeasureSpec)
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0) {
            shimmerShader = LinearGradient(
                0f, 0f, w.toFloat() * 0.6f, 0f,
                holographicColors,
                null,
                Shader.TileMode.CLAMP
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val w = width.toFloat()
        val h = height.toFloat()

        if (!isRecorded) {
            textPaint.color = LABEL_DIM_COLOR
            textPaint.shader = null
            canvas.drawText("暂无评分记录", 0f, h * 0.68f, textPaint)
            return
        }

        // 绘制全息五星
        val starSize = h * 0.48f
        val starGap = starSize * 0.30f
        var currentX = 0f
        val centerY = h * 0.50f

        val activeStars = (targetScore / 2.0).coerceIn(0.0, 5.0)

        for (i in 0 until 5) {
            val starAnimP = starProgresses[i]
            val isFull = i + 1 <= activeStars
            val isHalf = !isFull && (i < activeStars)

            canvas.save()
            // 逐星弹性缩放
            val scale = if (starAnimP < 0.6f) {
                starAnimP / 0.6f * 1.15f
            } else {
                1.15f - (starAnimP - 0.6f) / 0.4f * 0.15f
            }
            val starCenterX = currentX + starSize * 0.5f
            canvas.scale(scale, scale, starCenterX, centerY)

            drawSingleStar(canvas, starCenterX, centerY, starSize * 0.5f, isFull, isHalf)
            canvas.restore()

            currentX += starSize + starGap
        }

        // 绘制评分文本 (附带全息扫光)
        currentX += starGap * 1.5f
        if (shimmerShader != null && shimmerAnimator?.isRunning == true) {
            shaderMatrix.setTranslate(shimmerTranslate, 0f)
            shimmerShader?.setLocalMatrix(shaderMatrix)
            textPaint.shader = shimmerShader
        } else {
            textPaint.shader = null
            textPaint.color = LABEL_GOLD_COLOR // 典雅烫金色
        }

        val scoreStr = String.format(Locale.getDefault(), "%.1f", currentDisplayScore)
        canvas.drawText(scoreStr, currentX, centerY + h * 0.18f, textPaint)

        val scoreTextWidth = textPaint.measureText(scoreStr)
        canvas.drawText("/ 10.0", currentX + scoreTextWidth + 8f, centerY + h * 0.16f, subTextPaint)
    }

    /** 星形 Path 按半径缓存（原点系），绘制时 translate 到目标位置，评分动画每帧零分配（P38-P4） */
    private var cachedStarRadius = -1f
    private val cachedStarPath = Path()

    private fun drawSingleStar(canvas: Canvas, cx: Float, cy: Float, radius: Float, isFull: Boolean, isHalf: Boolean) {
        if (radius != cachedStarRadius) {
            cachedStarRadius = radius
            cachedStarPath.reset()
            val innerR = radius * 0.42f
            for (i in 0 until 10) {
                val r = if (i % 2 == 0) radius else innerR
                val angle = (i * 36 - 90) * Math.PI / 180.0
                val x = (r * cos(angle)).toFloat()
                val y = (r * sin(angle)).toFloat()
                if (i == 0) cachedStarPath.moveTo(x, y) else cachedStarPath.lineTo(x, y)
            }
            cachedStarPath.close()
        }
        val path = cachedStarPath
        canvas.save()
        canvas.translate(cx, cy)

        if (isFull) {
            starPaint.color = Color.parseColor("#D9B878") // 古铜雅金
            starPaint.style = Paint.Style.FILL
            canvas.drawPath(path, starPaint)

            // 高光勾边
            starPaint.color = Color.parseColor("#FFFFFF")
            starPaint.style = Paint.Style.STROKE
            starPaint.strokeWidth = 1.2f
            starPaint.alpha = 140
            canvas.drawPath(path, starPaint)
        } else if (isHalf) {
            // 半星（原点系 clipRect）
            starPaint.color = Color.parseColor("#D9B878")
            starPaint.style = Paint.Style.FILL
            canvas.save()
            canvas.clipRect(-radius, -radius, 0f, radius)
            canvas.drawPath(path, starPaint)
            canvas.restore()

            starPaint.color = Color.parseColor("#44D9B878")
            canvas.save()
            canvas.clipRect(0f, -radius, radius, radius)
            canvas.drawPath(path, starPaint)
            canvas.restore()
        } else {
            starPaint.color = Color.parseColor("#33A89F91")
            starPaint.style = Paint.Style.FILL
            canvas.drawPath(path, starPaint)
        }
        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        scoreAnimator?.cancel()
        shimmerAnimator?.cancel()
    }
}
