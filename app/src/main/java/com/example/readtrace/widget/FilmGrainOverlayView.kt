package com.example.readtrace.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import com.example.readtrace.util.QuietMode
import kotlin.random.Random

/**
 * 🎞️ 35mm 胶片感光颗粒微着色器 (Film Grain Analog Noise Overlay)
 * 对标 Awwwards 年度大奖电影级画质：
 * - 生成 128x128 纯物理感光胶片高斯噪点纹理并平铺；
 * - 透明度仅 2.5% ~ 3.5%，完美消除数码渐变断层（Banding）；
 * - 配合 12fps 极微慢速噪点位移矩阵，赋予画面胶片呼吸般的有机温度与殿堂质感。
 */
class FilmGrainOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val grainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        alpha = 3 // ~1% 极微抗断层噪点，保持画布清澈干净
    }

    private var noiseBitmap: Bitmap? = null
    private var noiseShader: BitmapShader? = null
    private val shaderMatrix = Matrix()
    private var animator: ValueAnimator? = null
    private var animationPaused = false
    private var lastFrameUptimeMs = 0L
    private val frameIntervalMs = 1000L / 12L

    /** 安静模式开关变更时立刻重判，否则要退出页面再进来才生效 */
    private val quietModeListener: () -> Unit = {
        if (QuietMode.isQuiet()) cancelAnimator() else if (!animationPaused) startGrainAnimation()
    }

    init {
        setWillNotDraw(false)
        generateNoiseTexture()
    }

    private fun generateNoiseTexture() {
        val size = 128
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(size * size)

        val random = Random(42)
        for (i in pixels.indices) {
            val lum = random.nextInt(256)
            // 单色微粒，带高光与暗部颗粒
            val a = random.nextInt(35) + 10
            pixels[i] = Color.argb(a, lum, lum, lum)
        }
        bmp.setPixels(pixels, 0, size, 0, 0, size, size)

        noiseBitmap = bmp
        noiseShader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        grainPaint.shader = noiseShader
    }

    fun startGrainAnimation() {
        // 安静模式：噪点不再每帧随机位移，颗粒层静止
        if (QuietMode.isQuiet() || animationPaused) return
        animator?.let { current ->
            if (current.isPaused) {
                current.resume()
                return
            }
            if (current.isRunning) return
            current.cancel()
        }
        animator = ValueAnimator.ofInt(0, 100).apply {
            duration = 1000L
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                val now = SystemClock.uptimeMillis()
                if (now - lastFrameUptimeMs < frameIntervalMs) return@addUpdateListener
                lastFrameUptimeMs = now
                // 每帧轻微随机偏移矩阵模拟真实感光胶片跳动
                val dx = (Random.nextFloat() * 64f)
                val dy = (Random.nextFloat() * 64f)
                shaderMatrix.setTranslate(dx, dy)
                noiseShader?.setLocalMatrix(shaderMatrix)
                invalidate()
            }
            start()
        }
    }

    fun stopGrainAnimation() {
        animationPaused = false
        cancelAnimator()
        lastFrameUptimeMs = 0L
    }

    private fun cancelAnimator() {
        animator?.cancel()
        animator = null
    }

    /** Scroll performance hook. Keeps the current grain position while paused. */
    fun pauseGrainAnimation() {
        animationPaused = true
        animator?.pause()
    }

    /** Resume the grain animator after scrolling has settled. */
    fun resumeGrainAnimation() {
        animationPaused = false
        if (QuietMode.isQuiet()) return
        if (animator == null) {
            startGrainAnimation()
        } else {
            animator?.resume()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        QuietMode.addListener(quietModeListener)
        startGrainAnimation()
    }

    override fun onDetachedFromWindow() {
        QuietMode.removeListener(quietModeListener)
        stopGrainAnimation()
        super.onDetachedFromWindow()
    }

    /** T2.3：视图不可见时暂停胶片颗粒动画，省电并释放 GPU */
    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == View.VISIBLE) {
            if (!animationPaused) animator?.resume()
        } else {
            animator?.pause()
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == View.VISIBLE) {
            if (!animationPaused) startGrainAnimation()
        } else {
            animator?.pause()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (noiseShader != null) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), grainPaint)
        }
    }
}
