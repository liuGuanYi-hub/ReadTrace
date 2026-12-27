package com.example.readtrace.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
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

    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private var animator: ValueAnimator? = null
    private var time = 0f
    private var animationPaused = false
    private var darkModeActive = false

    /** 安静模式开关变更时立刻重判，否则要退出页面再进来才生效 */
    private val quietModeListener: () -> Unit = {
        if (QuietMode.isQuiet() || darkModeActive) cancelAnimator() else if (!animationPaused) startAnimation()
    }

    // 默认日间高雅流体极光调色盘 (文艺草木绿、晨曦金曜、薄雾浅蓝、暖粉霞光)
    private var colors = intArrayOf(
        Color.parseColor("#148C5B34"),
        Color.parseColor("#123A6348"),
        Color.parseColor("#14C28B2C"),
        Color.parseColor("#102C2A27"),
    )

    private val isDarkTheme: Boolean
        get() = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    private var audioScale: Float = 1.0f

    // 预热单元着色器，避免每帧 4 次 RadialGradient 与 SkShader 堆内存分配
    private val orbShaders = arrayOfNulls<RadialGradient>(4)

    init {
        setWillNotDraw(false)
        // 不再叠加 RenderEffect.createBlurEffect(130f)：对已平滑衰减的 RadialGradient 做
        // 8-bit 离屏大半径模糊不仅白耗 GPU，还会放大暗部量化色带（Banding）。
        updateThemePalette()
    }

    private fun rebuildShaders() {
        for (i in 0 until 4) {
            val rgb = colors[i % colors.size] and 0x00FFFFFF
            orbShaders[i] = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(
                    (0x18 shl 24) or rgb,
                    (0x0E shl 24) or rgb,
                    (0x04 shl 24) or rgb,
                    rgb,
                ),
                floatArrayOf(0f, 0.34f, 0.68f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
    }

    fun updateThemePalette(darkMode: Boolean = isDarkTheme) {
        darkModeActive = darkMode
        colors = resolvePaletteColors(
            com.example.readtrace.util.CircadianLightingEngine.getCurrentPhase(),
            darkMode,
        )
        if (darkMode) {
            cancelAnimator()
        } else {
            rebuildShaders()
            if (isAttachedToWindow && !animationPaused && !QuietMode.isQuiet()) {
                startAnimation()
            }
        }
        invalidate()
    }

    fun setCircadianPhase(phase: com.example.readtrace.util.CircadianLightingEngine.CircadianPhase, darkMode: Boolean = isDarkTheme) {
        darkModeActive = darkMode
        colors = resolvePaletteColors(phase, darkMode)
        if (darkMode) {
            cancelAnimator()
        } else {
            rebuildShaders()
            if (isAttachedToWindow && !animationPaused && !QuietMode.isQuiet()) {
                startAnimation()
            }
        }
        invalidate()
    }

    private fun resolvePaletteColors(
        phase: com.example.readtrace.util.CircadianLightingEngine.CircadianPhase,
        darkMode: Boolean,
    ): IntArray {
        val style = com.example.readtrace.util.ThemeHelper.getThemeStyle(context)
        if (darkMode) {
            return when (style) {
                com.example.readtrace.util.AppThemeStyle.AURORA -> intArrayOf(
                    Color.parseColor("#1C2C54"),
                    Color.parseColor("#2A1F4A"),
                    Color.parseColor("#15324B"),
                    Color.parseColor("#0B0F1B"),
                )
                com.example.readtrace.util.AppThemeStyle.TERMINAL -> intArrayOf(
                    Color.parseColor("#0B2A26"),
                    Color.parseColor("#0E2028"),
                    Color.parseColor("#132820"),
                    Color.parseColor("#080C0C"),
                )
                com.example.readtrace.util.AppThemeStyle.PRUSSIAN -> intArrayOf(
                    Color.parseColor("#2D1E13"),
                    Color.parseColor("#241914"),
                    Color.parseColor("#352216"),
                    Color.parseColor("#15100C"),
                )
                else -> com.example.readtrace.util.CircadianLightingEngine.getCircadianColors(phase, isDark = true)
            }
        }
        return when (style) {
            com.example.readtrace.util.AppThemeStyle.MIST_BLUE ->
                com.example.readtrace.util.CircadianLightingEngine.getCircadianColors(phase, isDark = false)
            com.example.readtrace.util.AppThemeStyle.MOSS -> intArrayOf(
                Color.parseColor("#DCE6D9"),
                Color.parseColor("#ECE7DC"),
                Color.parseColor("#E3EAD9"),
                Color.parseColor("#F5F2EB"),
            )
            com.example.readtrace.util.AppThemeStyle.INK_PAPER -> intArrayOf(
                Color.parseColor("#EAE3D7"),
                Color.parseColor("#F0EAE0"),
                Color.parseColor("#E6DDD0"),
                Color.parseColor("#F4EFE6"),
            )
            com.example.readtrace.util.AppThemeStyle.PRUSSIAN -> intArrayOf(
                Color.parseColor("#E8D8C8"),
                Color.parseColor("#EFE3D6"),
                Color.parseColor("#E6D4C2"),
                Color.parseColor("#F2EAE0"),
            )
            com.example.readtrace.util.AppThemeStyle.TERMINAL -> intArrayOf(
                Color.parseColor("#D8E6E2"),
                Color.parseColor("#E2ECEA"),
                Color.parseColor("#DDE8E5"),
                Color.parseColor("#EAF0EE"),
            )
            com.example.readtrace.util.AppThemeStyle.AURORA -> intArrayOf(
                Color.parseColor("#D6E3FB"),
                Color.parseColor("#E6DDF8"),
                Color.parseColor("#D4EAF7"),
                Color.parseColor("#ECF1FA"),
            )
        }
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
        // 夜间 OLED 纯黑底不绘制极光，避免极暗区间 8-bit 量化断层（Banding）；安静模式同样停在首帧
        if (darkModeActive || QuietMode.isQuiet() || animationPaused) return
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
        if (darkModeActive || QuietMode.isQuiet()) return
        if (animator == null) {
            startAnimation()
        } else {
            animator?.resume()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (darkModeActive) return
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
        orbPaint.alpha = 255
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(radius, radius)
        canvas.drawCircle(0f, 0f, 1f, orbPaint)
        canvas.restore()
    }
}
