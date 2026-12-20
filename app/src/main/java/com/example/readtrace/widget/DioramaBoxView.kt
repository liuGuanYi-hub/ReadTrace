package com.example.readtrace.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Matrix
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import com.example.readtrace.util.MotionTokens
import kotlin.math.abs
import kotlin.math.hypot

/**
 * 🔮 4 层 2.5D 空间立体标本盒 (Spatial Diorama Box Container)
 *
 * - 将子 View 按层级（Layer 0 ~ Layer 3）赋予不同的景深位移与倾角系数；
 * - 触控拖拽与陀螺仪姿态联动，自动同步内部 [GlassRefractionOverlay] 与 [HolographicSpecularOverlayView]；
 * - 支持水平分页容器嵌套（[allowParentIntercept] = true 时允许横向滑页优先），松手平滑物理回弹。
 */
class DioramaBoxView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    private val camera3D = Camera()
    private val matrix3D = Matrix()
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    var maxTiltAngle: Float = 13f
    var maxParallaxTranslationDp: Float = 20f
    var currentTiltX: Float = 0f
        private set
    var currentTiltY: Float = 0f
        private set

    /** 是否启用触控倾斜交互 */
    var touchTiltEnabled: Boolean = true

    /**
     * 置为 true 时，不抢占父容器（如横向展台 RecyclerView）的滑动拦截权，
     * 仅响应轻触按压、局部拖拽与陀螺仪姿态。
     */
    var allowParentIntercept: Boolean = false

    private var resetAnimator: ValueAnimator? = null
    private var isUserDragging: Boolean = false
    private var downX: Float = 0f
    private var downY: Float = 0f
    private var movedBeyondSlop: Boolean = false

    init {
        clipChildren = false
        clipToPadding = false
        camera3D.setLocation(0f, 0f, -24f)
    }

    /**
     * 外部陀螺仪相对姿态注入（pitch / roll 范围 [-1f, 1f]）
     */
    fun setGyroscopeTilt(pitch: Float, roll: Float) {
        if (isUserDragging || resetAnimator?.isRunning == true) return
        val nextX = clampTilt(-pitch * maxTiltAngle, maxTiltAngle)
        val nextY = clampTilt(roll * maxTiltAngle, maxTiltAngle)
        if (abs(nextX - currentTiltX) < 0.02f && abs(nextY - currentTiltY) < 0.02f) return
        currentTiltX = nextX
        currentTiltY = nextY
        applyLayerParallax()
        invalidate()
    }

    /** 复位到零倾角（列表复用或切页时直接归位） */
    fun resetTiltImmediate() {
        resetAnimator?.cancel()
        isUserDragging = false
        currentTiltX = 0f
        currentTiltY = 0f
        applyLayerParallax()
        invalidate()
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!touchTiltEnabled) return super.onTouchEvent(event)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return super.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetAnimator?.cancel()
                isUserDragging = true
                downX = event.x
                downY = event.y
                movedBeyondSlop = false
                applyTouchTilt(event.x, event.y, w, h)
                if (!allowParentIntercept) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (hypot(event.x - downX, event.y - downY) > touchSlop) {
                    movedBeyondSlop = true
                }
                applyTouchTilt(event.x, event.y, w, h)
                return true
            }
            MotionEvent.ACTION_UP -> {
                isUserDragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                animateReset()
                if (!movedBeyondSlop) {
                    performClick()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                isUserDragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                animateReset()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun applyTouchTilt(x: Float, y: Float, w: Float, h: Float) {
        val normX = (((x / w) - 0.5f) * 2f).coerceIn(-1f, 1f)
        val normY = (((y / h) - 0.5f) * 2f).coerceIn(-1f, 1f)
        currentTiltY = clampTilt(normX * maxTiltAngle, maxTiltAngle)
        currentTiltX = clampTilt(-normY * maxTiltAngle, maxTiltAngle)
        applyLayerParallax()
        invalidate()
    }

    private fun applyLayerParallax() {
        val safeMax = maxTiltAngle.coerceAtLeast(0.1f)
        val normTiltX = (currentTiltX / safeMax).coerceIn(-1f, 1f)
        val normTiltY = (currentTiltY / safeMax).coerceIn(-1f, 1f)
        val maxTranslation = maxParallaxTranslationDp * resources.displayMetrics.density

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            val depthFactor = computeDepthFactor(i)
            child.translationX = normTiltY * maxTranslation * depthFactor
            child.translationY = -normTiltX * maxTranslation * depthFactor
            child.rotationX = currentTiltX * (0.45f + depthFactor * 0.35f)
            child.rotationY = currentTiltY * (0.45f + depthFactor * 0.35f)
            syncOpticalChild(child, normTiltX, normTiltY)
        }
    }

    private fun syncOpticalChild(view: View, normTiltX: Float, normTiltY: Float) {
        when (view) {
            is GlassRefractionOverlay -> {
                view.tiltFactorX = normTiltX
                view.tiltFactorY = normTiltY
            }
            is HolographicSpecularOverlayView -> {
                view.updateAngles(-normTiltX, normTiltY)
            }
            is ViewGroup -> {
                for (i in 0 until view.childCount) {
                    syncOpticalChild(view.getChildAt(i), normTiltX, normTiltY)
                }
            }
        }
    }

    private fun animateReset() {
        resetAnimator?.cancel()
        val startX = currentTiltX
        val startY = currentTiltY
        if (abs(startX) < 0.05f && abs(startY) < 0.05f) {
            currentTiltX = 0f
            currentTiltY = 0f
            applyLayerParallax()
            invalidate()
            return
        }

        resetAnimator = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = MotionTokens.Duration.CINEMATIC
            interpolator = MotionTokens.Easing.EMPHASIS
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                currentTiltX = startX * f
                currentTiltY = startY * f
                applyLayerParallax()
                invalidate()
            }
            start()
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val scale = computeTiltScale(currentTiltX, currentTiltY, maxTiltAngle)

        canvas.save()
        camera3D.save()
        camera3D.rotateX(currentTiltX)
        camera3D.rotateY(currentTiltY)
        camera3D.getMatrix(matrix3D)
        camera3D.restore()

        matrix3D.preScale(scale, scale)
        matrix3D.preTranslate(-cx, -cy)
        matrix3D.postTranslate(cx, cy)

        canvas.concat(matrix3D)
        super.dispatchDraw(canvas)
        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        resetAnimator?.cancel()
        resetAnimator = null
        isUserDragging = false
    }

    companion object {
        /** 按层级索引返回 2.5D 景深位移系数（Layer 0 下沉，Layer 3+ 悬浮） */
        internal fun computeDepthFactor(childIndex: Int): Float = when (childIndex) {
            0 -> -0.35f
            1 -> 0.25f
            2 -> 0.80f
            else -> 1.25f
        }

        internal fun clampTilt(raw: Float, maxTilt: Float): Float =
            raw.coerceIn(-maxTilt, maxTilt)

        /** 倾角激活时给予轻微抬升缩放感（1.0f ~ 1.025f） */
        internal fun computeTiltScale(tiltX: Float, tiltY: Float, maxTilt: Float): Float {
            if (maxTilt <= 0f) return 1f
            val magnitude = ((abs(tiltX) + abs(tiltY)) / (2f * maxTilt)).coerceIn(0f, 1f)
            return 1f + magnitude * 0.025f
        }
    }
}
