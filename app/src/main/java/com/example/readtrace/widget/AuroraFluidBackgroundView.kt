package com.example.readtrace.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import com.example.readtrace.util.QuietMode
import kotlin.math.cos
import kotlin.math.sin

class AuroraFluidBackgroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var animator: ValueAnimator? = null
    private var time = 0f
    private var animationPaused = false

    /** 安静模式开关变更时立刻重判，否则要退出页面再进来才生效 */
    private val quietModeListener: () -> Unit = {
        if (QuietMode.isQuiet()) cancelAnimator() else if (!animationPaused) startAnimation()
    }

    // 默认日间高雅流体极光调色盘 (文艺草木绿、晨曦金曜、薄雾浅蓝、暖粉霞光)
    private var colors = intArrayOf(
        Color.parseColor("#18007AFF"),
        Color.parseColor("#145E5CE6"),
        Color.parseColor("#1690B8F8"),
        Color.parseColor("#10C5D8F5"),
    )

    private val isDarkTheme: Boolean
        get() = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    private var audioScale: Float = 1.0f

    // 预热单元着色器，避免每帧 4 次 RadialGradient 与 SkShader 堆内存分配
    private val orbShaders = arrayOfNulls<RadialGradient>(4)

    init {
        setWillNotDraw(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Android 12+ 原生高斯深度模糊着色器，将多色球融合为超平滑液体流动网格
            try {
                setRenderEffect(RenderEffect.createBlurEffect(130f, 130f, Shader.TileMode.CLAMP))
            } catch (_: Exception) {}
        }
        updateThemePalette()
    }

    private fun rebuildShaders() {
        for (i in 0 until 4) {
            val color = colors[i % colors.size]
            val transparentColor = color and 0x00FFFFFF
            orbShaders[i] = RadialGradient(
                0f, 0f, 1f,
                color, transparentColor,
                Shader.TileMode.CLAMP,
            )
        }
    }

    fun updateThemePalette(darkMode: Boolean = isDarkTheme) {
        colors = com.example.readtrace.util.CircadianLightingEngine.getCircadianColors(isDark = darkMode)
        rebuildShaders()
        invalidate()
    }

    fun setCircadianPhase(phase: com.example.readtrace.util.CircadianLightingEngine.CircadianPhase, darkMode: Boolean = isDarkTheme) {
        colors = com.example.readtrace.util.CircadianLightingEngine.getCircadianColors(phase, isDark = darkMode)
        rebuildShaders()
        invalidate()
    }

    /**
     * 🎵 音频低频反应式光斑脉冲 (Audio-Reactive Pulse)
     */
    fun applyAudioPulse(bassLevel: Float) {
        audioScale = (1.0f + bassLevel.coerceIn(0f, 0.6f)).coerceIn(1.0f, 1.6f)
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        QuietMode.addListener(quietModeListener)
        startAnimation()
    }

    override fun onDetachedFromWindow() {
        QuietMode.removeListener(quietModeListener)
        stopAnimation()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) {
            startAnimation()
        } else {
            stopAnimation()
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) {
            startAnimation()
        } else {
            stopAnimation()
        }
    }

    fun startAnimation() {
        // 安静模式：极光停在首帧成为静态渐变，不做 20s 无限流淌
        if (QuietMode.isQuiet() || animationPaused) return
        animator?.let { current ->
            if (current.isPaused) {
                current.resume()
                return
            }
            if (current.isRunning) return
            current.cancel()
        }
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 20000L // 20 秒缓慢周期流淌，极致舒缓优雅
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                time = it.animatedFraction * 2 * Math.PI.toFloat()
                invalidate()
            }
            start()
        }
    }

    fun stopAnimation() {
        animationPaused = false
        cancelAnimator()
    }

    private fun cancelAnimator() {
        animator?.cancel()
        animator = null
    }

    /** Scroll performance hook. Keeps the current frame and resumes without changing the visual state. */
    fun pauseAnimation() {
        animationPaused = true
        animator?.pause()
    }

    /** Resume the existing animation after scrolling has settled. */
    fun resumeAnimation() {
        animationPaused = false
        if (QuietMode.isQuiet()) return
        if (animator == null) {
            startAnimation()
        } else {
            animator?.resume()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return

        // 绘制 4 个按多维正弦流体轨迹运动的交融光斑，受音频脉冲缩放驱动
        val scale = audioScale
        drawOrb(canvas, 0, w * 0.3f + sin(time) * w * 0.25f, h * 0.25f + cos(time * 0.8f) * h * 0.15f, w * 0.55f * scale)
        drawOrb(canvas, 1, w * 0.7f + cos(time * 1.1f) * w * 0.22f, h * 0.40f + sin(time * 0.9f) * h * 0.20f, w * 0.60f * scale)
        drawOrb(canvas, 2, w * 0.4f + cos(time * 0.7f) * w * 0.28f, h * 0.70f + sin(time * 1.2f) * h * 0.18f, w * 0.58f * scale)
        drawOrb(canvas, 3, w * 0.8f + sin(time * 1.3f) * w * 0.20f, h * 0.85f + cos(time) * h * 0.15f, w * 0.50f * scale)
    }

    private fun drawOrb(canvas: Canvas, colorIndex: Int, cx: Float, cy: Float, radius: Float) {
        if (radius <= 0f) return
        val shader = orbShaders[colorIndex % orbShaders.size] ?: return
        orbPaint.shader = shader
        orbPaint.alpha = if (isDarkTheme) 38 else 24
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(radius, radius)
        canvas.drawCircle(0f, 0f, 1f, orbPaint)
        canvas.restore()
    }
}
