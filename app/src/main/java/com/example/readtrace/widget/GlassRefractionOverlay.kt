package com.example.readtrace.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs

/**
 * 🔍 真实物理折射率光学透镜覆盖层 (Glass Refraction Optical Overlay)
 * 对标 Apple visionOS 磨砂水晶玻璃与 Awwwards 顶奢数字展品：
 * - 在卡片四角与四周渲染光学透镜弯曲高光条与双重反射带；
 * - 结合倾角动态移动折射光斑，呈现极富厚实质感的水晶玻璃材质。
 */
class GlassRefractionOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    var cornerRadius: Float = 18f * resources.displayMetrics.density
        set(value) {
            field = value
            if (width > 0 && height > 0) {
                cardPath.reset()
                cardPath.addRoundRect(rectF, field, field, Path.Direction.CW)
                invalidate()
            }
        }

    private val refractionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val cardPath = Path()
    private val rectF = RectF()
    private val shaderMatrix = Matrix()
    private var refractionShader: LinearGradient? = null
    private var glowShader: LinearGradient? = null

    var tiltFactorX: Float = 0f
        set(value) {
            val clamped = value.coerceIn(-1f, 1f)
            if (abs(clamped - field) < 0.003f) return
            field = clamped
            invalidate()
        }

    var tiltFactorY: Float = 0f
        set(value) {
            val clamped = value.coerceIn(-1f, 1f)
            if (abs(clamped - field) < 0.003f) return
            field = clamped
            invalidate()
        }

    init {
        setWillNotDraw(false)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) {
            MeasureSpec.getSize(widthMeasureSpec)
        } else {
            suggestedMinimumWidth
        }
        val h = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            MeasureSpec.getSize(heightMeasureSpec)
        } else {
            suggestedMinimumHeight
        }
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val fw = w.toFloat()
        val fh = h.toFloat()
        rectF.set(2f, 2f, fw - 2f, fh - 2f)
        cardPath.reset()
        cardPath.addRoundRect(rectF, cornerRadius, cornerRadius, Path.Direction.CW)

        if (fw > 0f && fh > 0f) {
            refractionShader = LinearGradient(
                fw * (0.35f - 0.4f), fh * (0.30f - 0.4f),
                fw * (0.35f + 0.4f), fh * (0.30f + 0.4f),
                REFRACTION_COLORS,
                REFRACTION_POSITIONS,
                Shader.TileMode.CLAMP,
            )
            glowShader = LinearGradient(
                0f, 0f, fw, fh,
                GLOW_COLORS,
                GLOW_POSITIONS,
                Shader.TileMode.CLAMP,
            )
            refractionPaint.shader = refractionShader
            glowPaint.shader = glowShader
        } else {
            refractionShader = null
            glowShader = null
            refractionPaint.shader = null
            glowPaint.shader = null
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // 1. 绘制物理厚度折射边缘（复用预分配 Shader 与 Matrix，避免倾角刷新时每帧堆分配）
        refractionShader?.let { shader ->
            shaderMatrix.setTranslate(tiltFactorY * w * 0.3f, -tiltFactorX * h * 0.3f)
            shader.setLocalMatrix(shaderMatrix)
            canvas.drawPath(cardPath, refractionPaint)
        }

        // 2. 绘制透镜内部微折射光晕
        if (glowShader != null) {
            canvas.drawPath(cardPath, glowPaint)
        }
    }

    companion object {
        private val REFRACTION_COLORS = intArrayOf(
            Color.argb(180, 255, 255, 255),
            Color.argb(40, 77, 238, 234),
            Color.argb(10, 255, 255, 255),
            Color.argb(90, 255, 255, 255),
        )
        private val REFRACTION_POSITIONS = floatArrayOf(0f, 0.35f, 0.7f, 1.0f)
        private val GLOW_COLORS = intArrayOf(
            Color.argb(25, 255, 255, 255),
            Color.TRANSPARENT,
            Color.argb(15, 77, 238, 234),
        )
        private val GLOW_POSITIONS = floatArrayOf(0f, 0.5f, 1f)
    }
}
