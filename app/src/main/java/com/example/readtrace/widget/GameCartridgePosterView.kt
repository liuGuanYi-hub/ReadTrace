package com.example.readtrace.widget

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import androidx.core.graphics.ColorUtils
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookMindprint
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
import com.example.readtrace.util.CoverImageHelper
import com.example.readtrace.util.MotionTokens
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 典藏实体游戏卡带（双面翻转 · 物理外壳剪影 · 正面海报 / 背面心智档案）。
 *
 * 设计要点：
 * - 单一真实物理轮廓：右上 45° 切角（翻至背面时镜像至左上）、两侧防滑握槽、顶部压印条、底部金手指触点。
 * - 四套差异化材质纹理：钛银（拉丝阳极铝）、熏黑（半透烟熏壳 + 隐约 PCB 走线）、红白（复古磨砂 ABS + 漆红铭牌）、暗金（火山喷砂哑光 + 锻铜镶边）。
 * - 零错位视差：陀螺仪反光带与外壳绘制在同一个轮廓裁剪内，3D 倾斜交给父容器统一驱动。
 * - 真实数据驱动：状态标签、个人评分、记录日期、短评与六维雷达全部读取作品真实字段，未录入时不伪造数据。
 */
class GameCartridgePosterView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    enum class TextureKind { BRUSHED_METAL, SMOKED_PCB, MATTE_SPECKLE, SAND_GRAIN }

    enum class CartridgeTheme(
        val displayName: String,
        val textureKind: TextureKind,
        val shellColors: IntArray,
        val shellBevelLight: Int,
        val shellBevelDark: Int,
        val grooveDark: Int,
        val grooveLight: Int,
        val engravedTextColor: Int,
        val frontPlateColor: Int,
        val frontTitleColor: Int,
        val frontSubColor: Int,
        val frontAccentColor: Int,
        val frontAccentInk: Int,
        val backPlateColor: Int,
        val backInkPrimary: Int,
        val backInkMuted: Int,
        val backDividerColor: Int,
        val backAccentColor: Int,
        val backIsLight: Boolean,
        val pinColors: IntArray,
        val cavityColor: Int,
        val starColor: Int,
        val sheenTint: Int,
        val swatchCenterColor: Int,
    ) {
        TITANIUM_SILVER(
            displayName = "钛银",
            textureKind = TextureKind.BRUSHED_METAL,
            shellColors = intArrayOf(
                Color.parseColor("#E3E8EF"),
                Color.parseColor("#C7D0DB"),
                Color.parseColor("#AAB5C4"),
            ),
            shellBevelLight = Color.argb(235, 255, 255, 255),
            shellBevelDark = Color.argb(120, 42, 54, 70),
            grooveDark = Color.argb(105, 45, 58, 76),
            grooveLight = Color.argb(190, 255, 255, 255),
            engravedTextColor = Color.argb(165, 36, 48, 64),
            frontPlateColor = Color.parseColor("#131922"),
            frontTitleColor = Color.parseColor("#F4F7FB"),
            frontSubColor = Color.parseColor("#A5B2C4"),
            frontAccentColor = Color.parseColor("#5EA8F0"),
            frontAccentInk = Color.parseColor("#0B131E"),
            backPlateColor = Color.parseColor("#EEF2F6"),
            backInkPrimary = Color.parseColor("#18212D"),
            backInkMuted = Color.parseColor("#5B6878"),
            backDividerColor = Color.argb(36, 24, 33, 45),
            backAccentColor = Color.parseColor("#1E5FA6"),
            backIsLight = true,
            pinColors = intArrayOf(
                Color.parseColor("#A8863E"),
                Color.parseColor("#EED58F"),
                Color.parseColor("#B99546"),
            ),
            cavityColor = Color.parseColor("#181E26"),
            starColor = Color.parseColor("#F0C75E"),
            sheenTint = Color.argb(66, 255, 255, 255),
            swatchCenterColor = Color.parseColor("#D1D8E2"),
        ),
        SMOKED_ONYX(
            displayName = "熏黑",
            textureKind = TextureKind.SMOKED_PCB,
            shellColors = intArrayOf(
                Color.parseColor("#252C3A"),
                Color.parseColor("#161B25"),
                Color.parseColor("#0E121A"),
            ),
            shellBevelLight = Color.argb(150, 154, 184, 218),
            shellBevelDark = Color.argb(200, 0, 0, 0),
            grooveDark = Color.argb(175, 0, 0, 0),
            grooveLight = Color.argb(72, 160, 194, 232),
            engravedTextColor = Color.argb(165, 190, 210, 235),
            frontPlateColor = Color.parseColor("#0B0F16"),
            frontTitleColor = Color.parseColor("#F2F6FA"),
            frontSubColor = Color.parseColor("#94A4B8"),
            frontAccentColor = Color.parseColor("#9FB3C8"),
            frontAccentInk = Color.parseColor("#09131F"),
            backPlateColor = Color.parseColor("#121722"),
            backInkPrimary = Color.parseColor("#EDF2F8"),
            backInkMuted = Color.parseColor("#8D9BB0"),
            backDividerColor = Color.argb(46, 175, 200, 235),
            backAccentColor = Color.parseColor("#9FB3C8"),
            backIsLight = false,
            pinColors = intArrayOf(
                Color.parseColor("#6E87A3"),
                Color.parseColor("#D3E3F5"),
                Color.parseColor("#859FB9"),
            ),
            cavityColor = Color.parseColor("#06080D"),
            starColor = Color.parseColor("#FFD60A"),
            sheenTint = Color.argb(48, 175, 215, 255),
            swatchCenterColor = Color.parseColor("#1A202B"),
        ),
        FAMICOM_RETRO(
            displayName = "红白",
            textureKind = TextureKind.MATTE_SPECKLE,
            shellColors = intArrayOf(
                Color.parseColor("#F4EDE1"),
                Color.parseColor("#E8DEC9"),
                Color.parseColor("#D6C9B2"),
            ),
            shellBevelLight = Color.argb(230, 255, 252, 245),
            shellBevelDark = Color.argb(115, 92, 74, 54),
            grooveDark = Color.argb(100, 96, 76, 56),
            grooveLight = Color.argb(195, 255, 251, 242),
            engravedTextColor = Color.argb(180, 148, 36, 40),
            frontPlateColor = Color.parseColor("#8A1F26"),
            frontTitleColor = Color.parseColor("#FCF5EA"),
            frontSubColor = Color.parseColor("#E7C9C0"),
            frontAccentColor = Color.parseColor("#EED18B"),
            frontAccentInk = Color.parseColor("#4F1418"),
            backPlateColor = Color.parseColor("#FAF4EA"),
            backInkPrimary = Color.parseColor("#2B211C"),
            backInkMuted = Color.parseColor("#78685B"),
            backDividerColor = Color.argb(38, 60, 40, 30),
            backAccentColor = Color.parseColor("#9E252C"),
            backIsLight = true,
            pinColors = intArrayOf(
                Color.parseColor("#9F7A31"),
                Color.parseColor("#E6CA7A"),
                Color.parseColor("#B58E3D"),
            ),
            cavityColor = Color.parseColor("#261B17"),
            starColor = Color.parseColor("#F4CF73"),
            sheenTint = Color.argb(56, 255, 249, 235),
            swatchCenterColor = Color.parseColor("#EDE4D5"),
        ),
        EMBER_GOLD(
            displayName = "暗金",
            textureKind = TextureKind.SAND_GRAIN,
            shellColors = intArrayOf(
                Color.parseColor("#2D2622"),
                Color.parseColor("#1D1815"),
                Color.parseColor("#120F0D"),
            ),
            shellBevelLight = Color.argb(175, 214, 168, 102),
            shellBevelDark = Color.argb(215, 0, 0, 0),
            grooveDark = Color.argb(190, 0, 0, 0),
            grooveLight = Color.argb(92, 208, 162, 98),
            engravedTextColor = Color.argb(190, 214, 168, 104),
            frontPlateColor = Color.parseColor("#130F0C"),
            frontTitleColor = Color.parseColor("#F7EFE3"),
            frontSubColor = Color.parseColor("#B3A18E"),
            frontAccentColor = Color.parseColor("#E0A552"),
            frontAccentInk = Color.parseColor("#1E140B"),
            backPlateColor = Color.parseColor("#181310"),
            backInkPrimary = Color.parseColor("#F5EDE2"),
            backInkMuted = Color.parseColor("#A59380"),
            backDividerColor = Color.argb(48, 224, 165, 82),
            backAccentColor = Color.parseColor("#E0A552"),
            backIsLight = false,
            pinColors = intArrayOf(
                Color.parseColor("#A37331"),
                Color.parseColor("#F3CF86"),
                Color.parseColor("#BC8840"),
            ),
            cavityColor = Color.parseColor("#080605"),
            starColor = Color.parseColor("#F2C464"),
            sheenTint = Color.argb(54, 245, 198, 128),
            swatchCenterColor = Color.parseColor("#26201C"),
        ),
    }

    private var currentTheme: CartridgeTheme = CartridgeTheme.TITANIUM_SILVER
    private var game: Book? = null
    private var mindprint: BookMindprint? = null
    private var gameCoverBitmap: Bitmap? = null
    private var loadedCoverUrl: String? = null

    /** 当前是否展示背面 */
    var isShowingBack: Boolean = false
        private set

    /** 翻面状态变化回调 */
    var onFaceChangedListener: ((showingBack: Boolean) -> Unit)? = null

    /** 卡带轻点/翻面触感反馈回调 */
    var onCartridgeSnapListener: (() -> Unit)? = null

    /** 封面取景焦点（0=贴左/上，1=贴右/下，0.5=居中）：拖拽调整，导出同偏移渲染 */
    var coverFocalX: Float = 0.5f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }
    var coverFocalY: Float = DEFAULT_PORTRAIT_FOCAL_Y
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    var onCoverOffsetChanged: ((focalX: Float, focalY: Float) -> Unit)? = null

    private var tiltPitch = 0f
    private var tiltRoll = 0f
    private var flipAnimator: ValueAnimator? = null
    private var isFlipping = false

    private val lastCoverRect = RectF()
    private val lastCardRect = RectF()
    private var draggingCover = false
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var downX = 0f
    private var downY = 0f
    private var pendingSingleTapFlip: Runnable? = null
    private var lastCoverTapTime = 0L

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val staticTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        isDither = true
    }
    private val scratchPath = Path()
    private val scratchRect = RectF()
    private val scratchSrcRect = Rect()
    private val shaderMatrix = Matrix()
    private val dashEffectCache = mutableMapOf<Int, DashPathEffect>()
    private val textureShaders = mutableMapOf<TextureKind, BitmapShader>()

    private val monoTypeface = Typeface.MONOSPACE
    private val sansBoldTypeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    private val sansMediumTypeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    init {
        val density = resources.displayMetrics.density
        cameraDistance = 9000f * density
        isClickable = true
    }

    fun setData(
        game: Book,
        mindprint: BookMindprint?,
        theme: CartridgeTheme = currentTheme,
        hasSavedFocal: Boolean = false,
    ) {
        val coverUrl = game.coverUrl.orEmpty()
        val existingCover = gameCoverBitmap
        val sameCover = coverUrl == loadedCoverUrl && existingCover != null && !existingCover.isRecycled
        this.game = game
        this.mindprint = mindprint
        this.currentTheme = theme
        if (!hasSavedFocal) {
            coverFocalX = 0.5f
            coverFocalY = DEFAULT_PORTRAIT_FOCAL_Y
        }
        if (!sameCover) {
            loadedCoverUrl = coverUrl
            loadCoverBitmap(coverUrl)
        } else {
            invalidate()
        }
    }

    fun setTheme(theme: CartridgeTheme) {
        if (currentTheme == theme) return
        currentTheme = theme
        invalidate()
    }

    fun getTheme(): CartridgeTheme = currentTheme

    fun updateTilt(pitch: Float, roll: Float) {
        if (abs(pitch - tiltPitch) < 0.004f && abs(roll - tiltRoll) < 0.004f) return
        tiltPitch = pitch.coerceIn(-1f, 1f)
        tiltRoll = roll.coerceIn(-1f, 1f)
        invalidate()
    }

    fun setShowingBack(showBack: Boolean, animate: Boolean = true) {
        if (showBack == isShowingBack && !isFlipping) return
        pendingSingleTapFlip?.let { removeCallbacks(it) }
        pendingSingleTapFlip = null

        if (!animate) {
            flipAnimator?.cancel()
            isFlipping = false
            rotationY = 0f
            scaleX = 1f
            scaleY = 1f
            isShowingBack = showBack
            onFaceChangedListener?.invoke(isShowingBack)
            invalidate()
            return
        }
        if (isFlipping) return
        isFlipping = true
        onCartridgeSnapListener?.invoke()

        val halfDuration = MotionTokens.Duration.CINEMATIC / 2L
        val firstHalf = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = halfDuration
            interpolator = AccelerateInterpolator(1.35f)
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                rotationY = if (showBack) 90f * f else -90f * f
                val s = 1f - 0.06f * f
                scaleX = s
                scaleY = s
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled) {
                        isFlipping = false
                        rotationY = 0f
                        scaleX = 1f
                        scaleY = 1f
                        return
                    }
                    isShowingBack = showBack
                    onFaceChangedListener?.invoke(isShowingBack)
                    invalidate()
                    val secondHalf = ValueAnimator.ofFloat(0f, 1f).apply {
                        duration = halfDuration + 30L
                        interpolator = DecelerateInterpolator(1.6f)
                        addUpdateListener { anim ->
                            val f = anim.animatedValue as Float
                            rotationY = if (showBack) -90f * (1f - f) else 90f * (1f - f)
                            val s = 0.94f + 0.06f * f
                            scaleX = s
                            scaleY = s
                        }
                        addListener(object : AnimatorListenerAdapter() {
                            override fun onAnimationEnd(animation: Animator) {
                                isFlipping = false
                                rotationY = 0f
                                scaleX = 1f
                                scaleY = 1f
                            }
                        })
                    }
                    flipAnimator = secondHalf
                    secondHalf.start()
                }
            })
        }
        flipAnimator = firstHalf
        firstHalf.start()
    }

    fun toggleFace(animate: Boolean = true) {
        setShowingBack(!isShowingBack, animate = animate)
    }

    private fun loadCoverBitmap(url: String) {
        if (url.isBlank()) {
            gameCoverBitmap = null
            invalidate()
            return
        }
        CoverImageHelper.loadCoverBitmap(context, url, 720, 1080) { bmp ->
            if (loadedCoverUrl != url) return@loadCoverBitmap
            gameCoverBitmap = bmp
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        flipAnimator?.cancel()
        pendingSingleTapFlip?.let { removeCallbacks(it) }
        pendingSingleTapFlip = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // 给边缘投影预留极小呼吸缝，让卡带尽可能贴满视口（像一张实体壁纸）
        val padH = w * 0.014f
        val padTop = w * 0.010f
        val padBottom = w * 0.020f
        val availW = (w - padH * 2f).coerceAtLeast(1f)
        val availH = (h - padTop - padBottom).coerceAtLeast(1f)

        // 支持从紧凑 0.727（经典双面卡比例）到修长 0.49（全面屏壁纸卡比例）的自适应外壳
        val desiredAspect = (availW / availH).coerceIn(MIN_WALLPAPER_ASPECT, CARTRIDGE_ASPECT)
        val cardW: Float
        val cardH: Float
        if (availW / availH > desiredAspect) {
            cardH = availH
            cardW = cardH * desiredAspect
        } else {
            cardW = availW
            cardH = cardW / desiredAspect
        }
        val left = (w - cardW) * 0.5f
        val top = padTop + (availH - cardH) * 0.5f
        lastCardRect.set(left, top, left + cardW, top + cardH)

        drawDropShadow(canvas, lastCardRect, isShowingBack)

        val item = game ?: return
        drawCartridgeFace(
            canvas = canvas,
            cardRect = lastCardRect,
            game = item,
            mindprint = mindprint,
            coverBitmap = gameCoverBitmap,
            theme = currentTheme,
            isBack = isShowingBack,
            recordCoverRect = !isShowingBack,
            pitch = tiltPitch,
            roll = tiltRoll,
        )
    }

    // ------------------------------------------------------------------
    // 触摸交互：封面区域拖动取景 / 双击智能复位 / 单击翻面
    // ------------------------------------------------------------------

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.x
                lastTouchY = event.y
                downX = event.x
                downY = event.y
                draggingCover = !isShowingBack &&
                    lastCoverRect.contains(event.x, event.y) &&
                    gameCoverBitmap != null
            }

            MotionEvent.ACTION_MOVE -> if (draggingCover) {
                val dx = event.x - lastTouchX
                val dy = event.y - lastTouchY
                val slop = ViewConfiguration.get(context).scaledTouchSlop
                if (abs(event.x - downX) > slop || abs(event.y - downY) > slop) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                lastTouchX = event.x
                lastTouchY = event.y
                panCoverBy(dx, dy)
            }

            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                val slop = ViewConfiguration.get(context).scaledTouchSlop
                val moved = abs(event.x - downX) > slop || abs(event.y - downY) > slop
                val insideCard = lastCardRect.contains(event.x, event.y)

                if (draggingCover && moved) {
                    onCoverOffsetChanged?.invoke(coverFocalX, coverFocalY)
                } else if (!moved && insideCard) {
                    if (!isShowingBack && lastCoverRect.contains(event.x, event.y) && gameCoverBitmap != null) {
                        val now = System.currentTimeMillis()
                        if (now - lastCoverTapTime < DOUBLE_TAP_WINDOW_MS) {
                            // 双击封面区：复位到智能取景焦点（竖图偏上避开削头）
                            pendingSingleTapFlip?.let { removeCallbacks(it) }
                            pendingSingleTapFlip = null
                            lastCoverTapTime = 0L
                            val bmp = gameCoverBitmap
                            coverFocalX = 0.5f
                            coverFocalY = if (bmp != null) {
                                smartDefaultFocalY(bmp.width, bmp.height, lastCoverRect.width(), lastCoverRect.height())
                            } else {
                                DEFAULT_PORTRAIT_FOCAL_Y
                            }
                            onCartridgeSnapListener?.invoke()
                            onCoverOffsetChanged?.invoke(coverFocalX, coverFocalY)
                        } else {
                            lastCoverTapTime = now
                            val flipTask = Runnable {
                                pendingSingleTapFlip = null
                                toggleFace(animate = true)
                            }
                            pendingSingleTapFlip = flipTask
                            postDelayed(flipTask, DOUBLE_TAP_WINDOW_MS)
                        }
                    } else {
                        // 封面外区域或背面：立即翻面，零等待
                        toggleFace(animate = true)
                    }
                }
                draggingCover = false
            }

            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                draggingCover = false
            }
        }
        return true
    }

    private fun panCoverBy(dx: Float, dy: Float) {
        val bmp = gameCoverBitmap ?: return
        val r = lastCoverRect
        if (r.width() <= 0f || r.height() <= 0f) return
        val bmpRatio = bmp.width.toFloat() / bmp.height.toFloat()
        val targetRatio = r.width() / r.height()
        if (bmpRatio > targetRatio) {
            val screenSlackX = r.width() * (1f - targetRatio / bmpRatio)
            if (screenSlackX > 1f) coverFocalX -= dx / screenSlackX
        } else {
            val screenSlackY = r.height() * (1f - bmpRatio / targetRatio)
            if (screenSlackY > 1f) coverFocalY -= dy / screenSlackY
        }
    }

    // ------------------------------------------------------------------
    // 轮廓与阴影
    // ------------------------------------------------------------------

    private fun buildCartridgePath(path: Path, r: RectF, isBack: Boolean) {
        val w = r.width()
        val chamfer = w * 0.088f
        val rTop = w * 0.056f
        val rBot = w * 0.044f
        // 所有硬件细节按宽度锚定，在修长壁纸比例下依然保持真实工业比例不拉伸
        val bayBottom = r.bottom - w * 0.032f
        val bayTop = bayBottom - w * 0.114f
        val notchH = w * 0.056f
        val notchY = (bayTop - w * 0.105f).coerceAtLeast(r.top + w * 0.45f)
        val notchIn = w * 0.015f

        path.reset()
        if (!isBack) {
            // 正面：右上 45° 切角
            path.moveTo(r.left + rTop, r.top)
            path.lineTo(r.right - chamfer, r.top)
            path.lineTo(r.right, r.top + chamfer)
            // 右侧卡扣凹槽
            path.lineTo(r.right, notchY)
            path.lineTo(r.right - notchIn, notchY + notchH * 0.25f)
            path.lineTo(r.right - notchIn, notchY + notchH * 0.75f)
            path.lineTo(r.right, notchY + notchH)
            path.lineTo(r.right, r.bottom - rBot)
            path.quadTo(r.right, r.bottom, r.right - rBot, r.bottom)
            path.lineTo(r.left + rBot, r.bottom)
            path.quadTo(r.left, r.bottom, r.left, r.bottom - rBot)
            // 左侧卡扣凹槽
            path.lineTo(r.left, notchY + notchH)
            path.lineTo(r.left + notchIn, notchY + notchH * 0.75f)
            path.lineTo(r.left + notchIn, notchY + notchH * 0.25f)
            path.lineTo(r.left, notchY)
            path.lineTo(r.left, r.top + rTop)
            path.quadTo(r.left, r.top, r.left + rTop, r.top)
        } else {
            // 背面：镜像至左上 45° 切角，翻牌空间连续感拉满
            path.moveTo(r.left + chamfer, r.top)
            path.lineTo(r.right - rTop, r.top)
            path.quadTo(r.right, r.top, r.right, r.top + rTop)
            path.lineTo(r.right, notchY)
            path.lineTo(r.right - notchIn, notchY + notchH * 0.25f)
            path.lineTo(r.right - notchIn, notchY + notchH * 0.75f)
            path.lineTo(r.right, notchY + notchH)
            path.lineTo(r.right, r.bottom - rBot)
            path.quadTo(r.right, r.bottom, r.right - rBot, r.bottom)
            path.lineTo(r.left + rBot, r.bottom)
            path.quadTo(r.left, r.bottom, r.left, r.bottom - rBot)
            path.lineTo(r.left, notchY + notchH)
            path.lineTo(r.left + notchIn, notchY + notchH * 0.75f)
            path.lineTo(r.left + notchIn, notchY + notchH * 0.25f)
            path.lineTo(r.left, notchY)
            path.lineTo(r.left, r.top + chamfer)
            path.close()
            return
        }
        path.close()
    }

    private fun drawDropShadow(canvas: Canvas, cardRect: RectF, isBack: Boolean) {
        val s = cardRect.width() / 304f
        val layers = 4
        for (i in layers downTo 1) {
            val spread = i * 3.8f * s
            val dy = i * 4.2f * s
            scratchRect.set(
                cardRect.left - spread * 0.65f,
                cardRect.top - spread * 0.15f + dy,
                cardRect.right + spread * 0.65f,
                cardRect.bottom + spread * 0.55f + dy,
            )
            buildCartridgePath(scratchPath, scratchRect, isBack)
            paint.reset()
            paint.isAntiAlias = true
            paint.style = Paint.Style.FILL
            paint.color = Color.argb((38 / layers) + (layers - i) * 7, 0, 0, 0)
            canvas.drawPath(scratchPath, paint)
        }
    }

    // ------------------------------------------------------------------
    // 材质底纹缓存（每种材质只生成一次，onDraw 零分配）
    // ------------------------------------------------------------------

    private fun getTextureShader(kind: TextureKind): BitmapShader {
        textureShaders[kind]?.let { return it }
        val size = 192
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        var seed = when (kind) {
            TextureKind.BRUSHED_METAL -> 101L
            TextureKind.SMOKED_PCB -> 211L
            TextureKind.MATTE_SPECKLE -> 307L
            TextureKind.SAND_GRAIN -> 401L
        }
        fun nextRand(): Float {
            seed = (seed * 6364136223846793005L + 1442695040888963407L)
            return ((seed ushr 33) and 0x7FFFFFL).toFloat() / 0x7FFFFFL.toFloat()
        }

        when (kind) {
            TextureKind.BRUSHED_METAL -> {
                for (y in 0 until size step 2) {
                    val v = nextRand()
                    p.strokeWidth = if (v > 0.7f) 1.4f else 0.9f
                    p.color = if (v > 0.5f) {
                        Color.argb((12 + v * 16).toInt(), 255, 255, 255)
                    } else {
                        Color.argb((10 + (0.5f - v) * 20).toInt(), 45, 58, 76)
                    }
                    c.drawLine(0f, y.toFloat(), size.toFloat(), y.toFloat(), p)
                }
            }

            TextureKind.SMOKED_PCB -> {
                // 隐约电路板走线与过孔
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.6f
                p.color = Color.argb(24, 150, 190, 230)
                val lines = arrayOf(
                    floatArrayOf(18f, 0f, 18f, 64f, 44f, 90f, 44f, 192f),
                    floatArrayOf(84f, 0f, 84f, 42f, 118f, 76f, 118f, 138f, 98f, 158f, 98f, 192f),
                    floatArrayOf(152f, 0f, 152f, 96f, 134f, 114f, 134f, 192f),
                    floatArrayOf(0f, 48f, 38f, 48f, 60f, 70f, 192f, 70f),
                    floatArrayOf(0f, 146f, 62f, 146f, 82f, 126f, 192f, 126f),
                )
                lines.forEach { pts ->
                    val path = Path()
                    path.moveTo(pts[0], pts[1])
                    var idx = 2
                    while (idx < pts.size) {
                        path.lineTo(pts[idx], pts[idx + 1])
                        idx += 2
                    }
                    c.drawPath(path, p)
                }
                p.style = Paint.Style.FILL
                p.color = Color.argb(30, 175, 210, 245)
                arrayOf(
                    44f to 90f, 118f to 76f, 98f to 158f, 134f to 114f,
                    60f to 70f, 82f to 126f, 18f to 64f, 152f to 96f,
                ).forEach { (vx, vy) -> c.drawCircle(vx, vy, 2.8f, p) }
                // 微弱颗粒
                repeat(450) {
                    val x = nextRand() * size
                    val y = nextRand() * size
                    p.color = Color.argb((nextRand() * 14).toInt(), 210, 228, 250)
                    c.drawPoint(x, y, p)
                }
            }

            TextureKind.MATTE_SPECKLE -> {
                repeat(900) {
                    val x = nextRand() * size
                    val y = nextRand() * size
                    val light = nextRand() > 0.55f
                    p.color = if (light) {
                        Color.argb((nextRand() * 16).toInt(), 255, 252, 242)
                    } else {
                        Color.argb((nextRand() * 13).toInt(), 92, 74, 52)
                    }
                    c.drawRect(x, y, x + 1.5f, y + 1.5f, p)
                }
            }

            TextureKind.SAND_GRAIN -> {
                repeat(1200) {
                    val x = nextRand() * size
                    val y = nextRand() * size
                    val warm = nextRand() > 0.62f
                    p.color = if (warm) {
                        Color.argb((nextRand() * 20).toInt(), 228, 184, 118)
                    } else {
                        Color.argb((nextRand() * 18).toInt(), 0, 0, 0)
                    }
                    c.drawRect(x, y, x + 1.4f, y + 1.4f, p)
                }
            }
        }

        return BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).also {
            textureShaders[kind] = it
        }
    }

    // ------------------------------------------------------------------
    // 统一卡面绘制（供屏显与单/双面高清导出复用）
    // ------------------------------------------------------------------

    private fun drawCartridgeFace(
        canvas: Canvas,
        cardRect: RectF,
        game: Book,
        mindprint: BookMindprint?,
        coverBitmap: Bitmap?,
        theme: CartridgeTheme,
        isBack: Boolean,
        recordCoverRect: Boolean,
        pitch: Float,
        roll: Float,
    ) {
        val w = cardRect.width()
        val h = cardRect.height()
        val s = w / 304f

        buildCartridgePath(scratchPath, cardRect, isBack)

        canvas.save()
        canvas.clipPath(scratchPath)

        // 1. 外壳金属/塑料渐变底
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            cardRect.left,
            cardRect.top,
            cardRect.right,
            cardRect.bottom,
            theme.shellColors,
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(cardRect, paint)
        paint.shader = null

        // 2. 材质底纹（拉丝 / PCB 走线 / 哑光颗粒 / 火山砂纹）
        val texShader = getTextureShader(theme.textureKind)
        shaderMatrix.setScale(s.coerceAtLeast(0.8f), s.coerceAtLeast(0.8f))
        texShader.setLocalMatrix(shaderMatrix)
        paint.shader = texShader
        canvas.drawRect(cardRect, paint)
        paint.shader = null

        // 3. 顶部左侧轻微弧面受光（模拟实体注塑曲面）
        paint.shader = LinearGradient(
            cardRect.left,
            cardRect.top,
            cardRect.left + w * 0.45f,
            cardRect.top + h * 0.35f,
            intArrayOf(
                Color.argb(if (theme.backIsLight) 58 else 26, 255, 255, 255),
                Color.TRANSPARENT,
            ),
            null,
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(cardRect, paint)
        paint.shader = null

        // 4. 两侧防滑抓棱
        drawSideGripRibs(canvas, cardRect, theme, s)

        // 5. 顶部压印铭文槽
        drawTopMoldedHeader(canvas, cardRect, game, theme, isBack, s)

        // 6. 主内容区（正面贴纸 / 背面档案）
        if (!isBack) {
            drawFrontSticker(canvas, cardRect, game, coverBitmap, theme, recordCoverRect, s)
        } else {
            drawBackArchivePlate(canvas, cardRect, game, mindprint, theme, s)
        }

        // 7. 底部金手指触点槽
        drawBottomContactBay(canvas, cardRect, theme, isBack, s)

        // 8. 陀螺仪动态流光（严格裁剪在轮廓内，彻底杜绝外框错位）
        drawDynamicSheen(canvas, cardRect, theme, pitch, roll)

        // 9. 外壳内倒角高光与暗边
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (2.4f * s).coerceAtLeast(1.5f)
        paint.shader = LinearGradient(
            cardRect.left,
            cardRect.top,
            cardRect.right,
            cardRect.bottom,
            intArrayOf(theme.shellBevelLight, Color.TRANSPARENT, theme.shellBevelDark),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(scratchPath, paint)
        paint.shader = null

        canvas.restore()

        // 外缘 1px 精密收口描边
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (1.0f * s).coerceAtLeast(0.9f)
        paint.shader = LinearGradient(
            cardRect.left,
            cardRect.top,
            cardRect.right,
            cardRect.bottom,
            intArrayOf(theme.shellBevelLight, theme.shellBevelDark),
            null,
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(scratchPath, paint)
        paint.shader = null
    }

    private fun drawSideGripRibs(
        canvas: Canvas,
        cardRect: RectF,
        theme: CartridgeTheme,
        s: Float,
    ) {
        val w = cardRect.width()
        val ribW = w * 0.044f
        val ribH = w * 0.0115f
        val gap = w * 0.031f
        val startY = cardRect.top + w * 0.34f
        val r = ribH * 0.5f

        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL

        for (i in 0 until 5) {
            val y = startY + i * gap
            // 左侧凹棱
            scratchRect.set(cardRect.left + w * 0.016f, y, cardRect.left + w * 0.016f + ribW, y + ribH)
            paint.color = theme.grooveDark
            canvas.drawRoundRect(scratchRect, r, r, paint)
            scratchRect.offset(0f, ribH * 0.72f)
            paint.color = theme.grooveLight
            canvas.drawRoundRect(scratchRect, r, r, paint)

            // 右侧凹棱
            scratchRect.set(cardRect.right - w * 0.016f - ribW, y, cardRect.right - w * 0.016f, y + ribH)
            paint.color = theme.grooveDark
            canvas.drawRoundRect(scratchRect, r, r, paint)
            scratchRect.offset(0f, ribH * 0.72f)
            paint.color = theme.grooveLight
            canvas.drawRoundRect(scratchRect, r, r, paint)
        }
    }

    private fun drawTopMoldedHeader(
        canvas: Canvas,
        cardRect: RectF,
        game: Book,
        theme: CartridgeTheme,
        isBack: Boolean,
        s: Float,
    ) {
        val w = cardRect.width()
        val barTop = cardRect.top + w * 0.044f
        val barBottom = barTop + w * 0.064f
        // 避开 45° 切角
        val barLeft = cardRect.left + if (isBack) w * 0.145f else w * 0.088f
        val barRight = cardRect.right - if (isBack) w * 0.088f else w * 0.145f
        val barRect = RectF(barLeft, barTop, barRight, barBottom)
        val br = (barBottom - barTop) * 0.5f

        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(theme.grooveDark, Color.alpha(theme.grooveDark) / 3)
        canvas.drawRoundRect(barRect, br, br, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f * s
        paint.color = theme.grooveLight
        canvas.drawRoundRect(barRect, br, br, paint)

        // 压印文字（先画浅色下偏移高光，再画深色主字）
        val label = if (!isBack) {
            "READTRACE · CARTRIDGE"
        } else {
            "ARCHIVE · ${resolveSerialCode(game.id)}"
        }
        textPaint.reset()
        textPaint.isAntiAlias = true
        textPaint.typeface = sansBoldTypeface
        textPaint.textSize = (8.8f * s).coerceAtLeast(7f)
        textPaint.letterSpacing = 0.14f
        textPaint.textAlign = Paint.Align.CENTER
        val baseline = barRect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f

        textPaint.color = theme.grooveLight
        canvas.drawText(label, barRect.centerX(), baseline + 0.8f * s, textPaint)
        textPaint.color = theme.engravedTextColor
        canvas.drawText(label, barRect.centerX(), baseline, textPaint)
    }

    private fun drawFrontSticker(
        canvas: Canvas,
        cardRect: RectF,
        game: Book,
        coverBitmap: Bitmap?,
        theme: CartridgeTheme,
        recordCoverRect: Boolean,
        s: Float,
    ) {
        val w = cardRect.width()
        val bayBottom = cardRect.bottom - w * 0.032f
        val bayTop = bayBottom - w * 0.114f
        val stickerLeft = cardRect.left + w * 0.088f
        val stickerRight = cardRect.right - w * 0.088f
        val stickerTop = cardRect.top + w * 0.138f
        val stickerBottom = bayTop - w * 0.056f
        val stickerRect = RectF(stickerLeft, stickerTop, stickerRight, stickerBottom)
        val stickerRadius = w * 0.040f

        if (recordCoverRect) {
            lastCoverRect.set(stickerRect)
        }

        // 外壳凹槽阴影（左上压暗 + 右下高光唇边）
        scratchRect.set(stickerRect.left - 1.5f * s, stickerRect.top - 1.5f * s, stickerRect.right + 1.5f * s, stickerRect.bottom + 1.5f * s)
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.6f * s
        paint.shader = LinearGradient(
            scratchRect.left,
            scratchRect.top,
            scratchRect.right,
            scratchRect.bottom,
            intArrayOf(theme.grooveDark, theme.grooveLight),
            null,
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(scratchRect, stickerRadius + 1.5f * s, stickerRadius + 1.5f * s, paint)
        paint.shader = null

        val stickerClip = Path().apply {
            addRoundRect(stickerRect, stickerRadius, stickerRadius, Path.Direction.CW)
        }

        canvas.save()
        canvas.clipPath(stickerClip)

        // 1. 贴纸底色
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.color = theme.frontPlateColor
        canvas.drawRect(stickerRect, paint)

        // 2. 封面画幅（占贴纸上方 80% 并自然融入底部铭牌，避免人物削头）
        val sh = stickerRect.height()
        val sw = stickerRect.width()
        if (coverBitmap != null && !coverBitmap.isRecycled) {
            val bmpW = coverBitmap.width.toFloat()
            val bmpH = coverBitmap.height.toFloat()
            val bmpRatio = bmpW / bmpH
            val fy = coverFocalY.coerceIn(0f, 1f)
            val fx = coverFocalX.coerceIn(0f, 1f)

            val artRect = RectF(stickerRect.left, stickerRect.top, stickerRect.right, stickerRect.top + sh * 0.80f)
            val artRatio = artRect.width() / artRect.height()
            if (bmpRatio > artRatio) {
                val cropW = bmpH * artRatio
                val srcLeft = ((bmpW - cropW) * fx).toInt().coerceIn(0, (bmpW - 1f).toInt())
                scratchSrcRect.set(srcLeft, 0, (srcLeft + cropW).toInt().coerceAtMost(coverBitmap.width), coverBitmap.height)
            } else {
                val cropH = bmpW / artRatio
                val srcTop = ((bmpH - cropH) * fy).toInt().coerceIn(0, (bmpH - 1f).toInt())
                scratchSrcRect.set(0, srcTop, coverBitmap.width, (srcTop + cropH).toInt().coerceAtMost(coverBitmap.height))
            }
            if (recordCoverRect) {
                lastCoverRect.set(artRect)
            }
            canvas.drawBitmap(coverBitmap, scratchSrcRect, artRect, bitmapPaint)
        } else {
            // 无封面时的优雅极简底纹 + 首字印章
            paint.shader = LinearGradient(
                stickerRect.left,
                stickerRect.top,
                stickerRect.right,
                stickerRect.bottom,
                intArrayOf(
                    ColorUtils.blendARGB(theme.frontPlateColor, theme.frontAccentColor, 0.28f),
                    theme.frontPlateColor,
                ),
                null,
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(stickerRect, paint)
            paint.shader = null

            val initial = game.title.trim().firstOrNull()?.toString() ?: "游"
            textPaint.reset()
            textPaint.isAntiAlias = true
            textPaint.typeface = sansBoldTypeface
            textPaint.textSize = 68f * s
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = ColorUtils.setAlphaComponent(theme.frontTitleColor, 72)
            canvas.drawText(initial, stickerRect.centerX(), stickerRect.top + sh * 0.44f, textPaint)
        }

        // 3. 底部无缝融合渐变铭牌遮罩（在状态栏与编号高度已有足够压暗，确保任何封面亮部上都清晰可读）
        val plate = theme.frontPlateColor
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            0f,
            stickerRect.top + sh * 0.46f,
            0f,
            stickerRect.top + sh * 0.80f,
            intArrayOf(
                ColorUtils.setAlphaComponent(plate, 0),
                ColorUtils.setAlphaComponent(plate, 110),
                ColorUtils.setAlphaComponent(plate, 214),
                plate,
            ),
            floatArrayOf(0f, 0.36f, 0.72f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(stickerRect.left, stickerRect.top + sh * 0.46f, stickerRect.right, stickerRect.bottom, paint)
        paint.shader = null

        // 铭牌底部实色层（保证标题与编号 100% 清晰）
        paint.color = plate
        canvas.drawRect(stickerRect.left, stickerRect.top + sh * 0.79f, stickerRect.right, stickerRect.bottom, paint)

        val innerPadX = 14f * s
        val contentLeft = stickerRect.left + innerPadX
        val contentRight = stickerRect.right - innerPadX
        val contentW = (contentRight - contentLeft).toInt().coerceAtLeast(40)

        // 4. 底部制作/发行商与极简介质标（先定基线，再将标题贴合底部向上生长，单行标题不再留大段空白）
        val authorText = resolveAuthorLabel(game.author)
        val footerBase = stickerRect.bottom - 11f * s
        val authorTopLimit = footerBase - 14f * s

        // 5. 标题（最多 2 行，动态字号适配长游戏名，底部贴近制作方）
        val badgeH = 16.5f * s
        val maxTitleBottom = authorTopLimit - 6f * s
        val maxBadgeTop = stickerRect.top + sh * 0.655f
        val maxTitleH = (maxTitleBottom - (maxBadgeTop + badgeH + 6.5f * s)).coerceAtLeast(22f * s)
        val displayTitle = game.title.ifBlank { "未命名游戏" }
        var titleSize = 18.5f * s
        staticTextPaint.reset()
        staticTextPaint.isAntiAlias = true
        staticTextPaint.typeface = sansBoldTypeface
        staticTextPaint.color = theme.frontTitleColor
        var titleLayout = buildEllipsizedLayout(displayTitle, staticTextPaint, contentW, titleSize, 2, 1.12f)
        while (titleLayout.height > maxTitleH && titleSize > 12.5f * s) {
            titleSize -= 0.8f * s
            titleLayout = buildEllipsizedLayout(displayTitle, staticTextPaint, contentW, titleSize, 2, 1.12f)
        }
        val titleTop = (maxTitleBottom - titleLayout.height).coerceAtLeast(maxBadgeTop + badgeH + 6f * s)

        // 6. 状态微章 + 真实评分 + 编号（紧贴标题上方，形成紧凑杂志标题组）
        val badgeTop = titleTop - badgeH - 7.5f * s
        val statusText = game.mediaType.getStatusLabel(game.status)

        textPaint.reset()
        textPaint.isAntiAlias = true
        textPaint.typeface = sansBoldTypeface
        textPaint.textSize = (8.8f * s).coerceAtLeast(7f)
        textPaint.textAlign = Paint.Align.LEFT
        val statusW = textPaint.measureText(statusText)
        val badgeW = statusW + 11f * s
        val badgeRect = RectF(contentLeft, badgeTop, contentLeft + badgeW, badgeTop + badgeH)

        paint.color = if (game.status == BookStatus.FINISHED) {
            theme.frontAccentColor
        } else {
            ColorUtils.setAlphaComponent(theme.frontTitleColor, 44)
        }
        canvas.drawRoundRect(badgeRect, 3.2f * s, 3.2f * s, paint)

        textPaint.color = if (game.status == BookStatus.FINISHED) {
            theme.frontAccentInk
        } else {
            theme.frontTitleColor
        }
        val badgeBase = badgeRect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f
        canvas.drawText(statusText, badgeRect.left + 5.5f * s, badgeBase, textPaint)

        // 真实个人评分（未评分不伪造）
        val realRating = game.rating?.takeIf { it > 0.0 }
        if (realRating != null) {
            val ratingText = "★ ${formatOneDecimal(realRating)}"
            textPaint.color = theme.starColor
            textPaint.typeface = sansBoldTypeface
            textPaint.textSize = (10.2f * s).coerceAtLeast(8f)
            canvas.drawText(ratingText, badgeRect.right + 7f * s, badgeBase + 0.3f * s, textPaint)
        }

        // 右侧卡带编号（提高不透明度保证可读性）
        val serial = resolveSerialCode(game.id)
        textPaint.color = ColorUtils.setAlphaComponent(theme.frontTitleColor, 212)
        textPaint.typeface = monoTypeface
        textPaint.textSize = (8.4f * s).coerceAtLeast(6.8f)
        textPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(serial, contentRight, badgeBase, textPaint)

        canvas.save()
        canvas.translate(contentLeft, titleTop)
        titleLayout.draw(canvas)
        canvas.restore()

        // 7. 底部制作/发行商
        textPaint.reset()
        textPaint.isAntiAlias = true
        textPaint.typeface = sansMediumTypeface
        textPaint.textSize = (9.5f * s).coerceAtLeast(7.5f)
        textPaint.color = theme.frontSubColor
        textPaint.textAlign = Paint.Align.LEFT
        val clippedAuthor = TextUtils.ellipsize(
            authorText,
            TextPaint(textPaint),
            contentW * 0.78f,
            TextUtils.TruncateAt.END,
        ).toString()
        canvas.drawText(clippedAuthor, contentLeft, footerBase, textPaint)

        // 右下角极简介质标
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.typeface = monoTypeface
        textPaint.textSize = (7.8f * s).coerceAtLeast(6.5f)
        textPaint.color = ColorUtils.setAlphaComponent(theme.frontAccentColor, 210)
        canvas.drawText("GAME", contentRight, footerBase, textPaint)

        // 8. 贴纸表面斜向覆膜微高光（让贴纸像亮膜印刷品）
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            stickerRect.left,
            stickerRect.top,
            stickerRect.right,
            stickerRect.top + sh * 0.55f,
            intArrayOf(Color.argb(30, 255, 255, 255), Color.argb(8, 255, 255, 255), Color.TRANSPARENT),
            floatArrayOf(0f, 0.38f, 0.72f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(stickerRect.left, stickerRect.top, stickerRect.right, stickerRect.top + sh * 0.58f, paint)
        paint.shader = null

        canvas.restore()

        // 贴纸边缘细收边
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 0.9f * s
        paint.color = Color.argb(72, 255, 255, 255)
        canvas.drawPath(stickerClip, paint)
    }

    private fun drawBackArchivePlate(
        canvas: Canvas,
        cardRect: RectF,
        game: Book,
        mindprint: BookMindprint?,
        theme: CartridgeTheme,
        s: Float,
    ) {
        val w = cardRect.width()
        val bayBottom = cardRect.bottom - w * 0.032f
        val bayTop = bayBottom - w * 0.114f
        val plateLeft = cardRect.left + w * 0.088f
        val plateRight = cardRect.right - w * 0.088f
        val plateTop = cardRect.top + w * 0.138f
        val plateBottom = bayTop - w * 0.056f
        val plateRect = RectF(plateLeft, plateTop, plateRight, plateBottom)
        val plateRadius = w * 0.040f

        // 凹槽外阴影
        scratchRect.set(plateRect.left - 1.5f * s, plateRect.top - 1.5f * s, plateRect.right + 1.5f * s, plateRect.bottom + 1.5f * s)
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.4f * s
        paint.shader = LinearGradient(
            scratchRect.left,
            scratchRect.top,
            scratchRect.right,
            scratchRect.bottom,
            intArrayOf(theme.grooveDark, theme.grooveLight),
            null,
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(scratchRect, plateRadius + 1.5f * s, plateRadius + 1.5f * s, paint)
        paint.shader = null

        val plateClip = Path().apply {
            addRoundRect(plateRect, plateRadius, plateRadius, Path.Direction.CW)
        }
        canvas.save()
        canvas.clipPath(plateClip)

        // 底色
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.color = theme.backPlateColor
        canvas.drawRect(plateRect, paint)

        val padX = 14f * s
        val innerL = plateRect.left + padX
        val innerR = plateRect.right - padX
        val innerW = innerR - innerL
        val plateH = plateRect.height()

        // 顶部小栏：标题 + 均分
        val headerBase = plateRect.top + 20f * s
        textPaint.reset()
        textPaint.isAntiAlias = true
        textPaint.typeface = sansBoldTypeface
        textPaint.textSize = (9.2f * s).coerceAtLeast(7.2f)
        textPaint.letterSpacing = 0.08f
        textPaint.color = theme.backInkMuted
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("心智维度档案", innerL, headerBase, textPaint)

        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.letterSpacing = 0f
        if (mindprint != null) {
            textPaint.color = theme.backAccentColor
            textPaint.textSize = (10.5f * s).coerceAtLeast(8f)
            canvas.drawText("均分 ${formatOneDecimal(mindprint.averageScore())}", innerR, headerBase, textPaint)
        } else {
            textPaint.color = theme.backInkMuted
            textPaint.textSize = (9.0f * s).coerceAtLeast(7.2f)
            canvas.drawText("暂未录入", innerR, headerBase, textPaint)
        }

        val div1Y = headerBase + 8f * s
        paint.color = theme.backDividerColor
        paint.strokeWidth = 0.9f * s
        paint.style = Paint.Style.STROKE
        canvas.drawLine(innerL, div1Y, innerR, div1Y, paint)

        // 中上：带标签与分值的 6 维雷达图（壁纸比例下自动放大雷达半径，更舒展清晰）
        val isTall = plateH > w * 1.22f
        val radarAreaTop = div1Y + 4f * s
        val radarAreaH = if (isTall) plateH * 0.445f else plateH * 0.455f
        val radarCx = plateRect.centerX()
        val radarCy = radarAreaTop + radarAreaH * 0.495f
        val radarRadius = min(innerW * 0.280f, radarAreaH * 0.295f)
        drawLabeledRadar(canvas, radarCx, radarCy, radarRadius, mindprint, theme, s)

        val div2Y = radarAreaTop + radarAreaH + 2f * s
        paint.reset()
        paint.isAntiAlias = true
        paint.color = theme.backDividerColor
        paint.strokeWidth = 0.9f * s
        paint.style = Paint.Style.STROKE
        canvas.drawLine(innerL, div2Y, innerR, div2Y, paint)

        // 中下：编辑风左竖线短评（修长壁纸模式下最多 5 行，并附真实分类与标签）
        val commentTop = div2Y + 12f * s
        val tagStripText = if (isTall) resolveCategoryTagsLine(game) else ""
        val metaTop = plateRect.bottom - 68f * s
        val commentBottom = if (tagStripText.isNotEmpty()) metaTop - 26f * s else metaTop - 8f * s
        val quoteRaw = resolveCommentText(game)
        val barColor = theme.backAccentColor
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(barColor, 200)
        val maxQuoteLines = if (isTall) 5 else 3
        val quoteSize = if (isTall) 11.4f * s else 10.6f * s
        val quoteW = (innerW - 11f * s).toInt().coerceAtLeast(40)
        staticTextPaint.reset()
        staticTextPaint.isAntiAlias = true
        staticTextPaint.typeface = sansMediumTypeface
        staticTextPaint.color = theme.backInkPrimary
        val quoteLayout = buildEllipsizedLayout(quoteRaw, staticTextPaint, quoteW, quoteSize, maxQuoteLines, 1.34f)
        val maxQuoteH = (commentBottom - commentTop).coerceAtLeast(24f * s)
        val accentBarBottom = (commentTop + quoteLayout.height.toFloat()).coerceAtMost(commentTop + maxQuoteH)
        canvas.drawRoundRect(
            RectF(innerL, commentTop + 2f * s, innerL + 2.6f * s, accentBarBottom.coerceAtLeast(commentTop + 18f * s)),
            1.3f * s,
            1.3f * s,
            paint,
        )
        canvas.save()
        canvas.clipRect(innerL + 8f * s, commentTop, innerR, commentTop + maxQuoteH)
        canvas.translate(innerL + 9.5f * s, commentTop)
        quoteLayout.draw(canvas)
        canvas.restore()

        if (tagStripText.isNotEmpty()) {
            textPaint.reset()
            textPaint.isAntiAlias = true
            textPaint.typeface = sansMediumTypeface
            textPaint.textSize = (8.8f * s).coerceAtLeast(7.2f)
            textPaint.color = theme.backInkMuted
            textPaint.textAlign = Paint.Align.LEFT
            val clippedTags = TextUtils.ellipsize(
                tagStripText,
                TextPaint(textPaint),
                innerW,
                TextUtils.TruncateAt.END,
            ).toString()
            canvas.drawText(clippedTags, innerL, metaTop - 10f * s, textPaint)
        }

        // 元信息双栏：状态 · 记录日期
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 0.9f * s
        paint.color = theme.backDividerColor
        canvas.drawLine(innerL, metaTop, innerR, metaTop, paint)

        val colLabelBase = metaTop + 13f * s
        val colValueBase = metaTop + 26.5f * s

        textPaint.reset()
        textPaint.isAntiAlias = true
        textPaint.typeface = sansMediumTypeface
        textPaint.textSize = (7.4f * s).coerceAtLeast(6.5f)
        textPaint.color = theme.backInkMuted
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("当前状态", innerL, colLabelBase, textPaint)

        textPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText("记录日期", innerR, colLabelBase, textPaint)

        val statusAndScore = buildString {
            append(game.mediaType.getStatusLabel(game.status))
            game.rating?.takeIf { it > 0.0 }?.let {
                append(" · ★ ")
                append(formatOneDecimal(it))
            }
        }
        textPaint.typeface = sansBoldTypeface
        textPaint.textSize = (10.6f * s).coerceAtLeast(8.2f)
        textPaint.color = theme.backInkPrimary
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(statusAndScore, innerL, colValueBase, textPaint)

        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.typeface = monoTypeface
        textPaint.textSize = (10.0f * s).coerceAtLeast(7.8f)
        canvas.drawText(resolveDisplayDate(game), innerR, colValueBase, textPaint)

        // 底部条码 + 编号
        val barTop = plateRect.bottom - 31f * s
        val barH = 19f * s
        drawDeterministicBarcode(canvas, innerL, barTop, innerW * 0.56f, barH, game, theme.backInkPrimary, s)

        textPaint.reset()
        textPaint.isAntiAlias = true
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.typeface = monoTypeface
        textPaint.textSize = (8.8f * s).coerceAtLeast(7f)
        textPaint.color = theme.backInkPrimary
        canvas.drawText(resolveSerialCode(game.id), innerR, barTop + 9f * s, textPaint)

        textPaint.textSize = (6.6f * s).coerceAtLeast(5.8f)
        textPaint.letterSpacing = 0.08f
        textPaint.color = theme.backInkMuted
        canvas.drawText("GAME ARCHIVE", innerR, barTop + 18.5f * s, textPaint)

        canvas.restore()

        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 0.9f * s
        paint.color = Color.argb(if (theme.backIsLight) 80 else 65, 255, 255, 255)
        canvas.drawPath(plateClip, paint)
    }

    private fun drawLabeledRadar(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        mindprint: BookMindprint?,
        theme: CartridgeTheme,
        s: Float,
    ) {
        val hexPath = Path()
        val webColor = ColorUtils.setAlphaComponent(theme.backInkPrimary, if (theme.backIsLight) 34 else 42)
        val axisColor = ColorUtils.setAlphaComponent(theme.backInkPrimary, if (theme.backIsLight) 26 else 32)
        val dashKey = (s * 100f).toInt()
        val dash = dashEffectCache.getOrPut(dashKey) {
            DashPathEffect(floatArrayOf(2.5f * s, 2.5f * s), 0f)
        }

        // 4 层同心六边形网
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 0.85f * s
        paint.color = webColor
        for (step in 1..4) {
            val r = radius * (step / 4f)
            hexPath.reset()
            for (i in 0 until 6) {
                val angle = -Math.PI / 2.0 + i * Math.PI / 3.0
                val px = (cx + r * cos(angle)).toFloat()
                val py = (cy + r * sin(angle)).toFloat()
                if (i == 0) hexPath.moveTo(px, py) else hexPath.lineTo(px, py)
            }
            hexPath.close()
            canvas.drawPath(hexPath, paint)
        }

        // 6 条放射虚线轴
        paint.color = axisColor
        paint.pathEffect = dash
        for (i in 0 until 6) {
            val angle = -Math.PI / 2.0 + i * Math.PI / 3.0
            canvas.drawLine(
                cx,
                cy,
                (cx + radius * cos(angle)).toFloat(),
                (cy + radius * sin(angle)).toFloat(),
                paint,
            )
        }
        paint.pathEffect = null

        val scores = mindprint?.let {
            floatArrayOf(
                it.depthScore.toFloat(),
                it.artistryScore.toFloat(),
                it.emotionScore.toFloat(),
                it.logicScore.toFloat(),
                it.difficultyScore.toFloat(),
                it.healingScore.toFloat(),
            )
        }

        // 真实数据多边形 + 顶点高光点
        if (scores != null) {
            val dataPath = Path()
            val dotX = FloatArray(6)
            val dotY = FloatArray(6)
            for (i in 0 until 6) {
                val norm = (scores[i] / 10f).coerceIn(0.08f, 1f)
                val r = radius * norm
                val angle = -Math.PI / 2.0 + i * Math.PI / 3.0
                val px = (cx + r * cos(angle)).toFloat()
                val py = (cy + r * sin(angle)).toFloat()
                dotX[i] = px
                dotY[i] = py
                if (i == 0) dataPath.moveTo(px, py) else dataPath.lineTo(px, py)
            }
            dataPath.close()

            paint.style = Paint.Style.FILL
            paint.color = ColorUtils.setAlphaComponent(theme.backAccentColor, if (theme.backIsLight) 46 else 64)
            canvas.drawPath(dataPath, paint)

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.9f * s
            paint.color = theme.backAccentColor
            canvas.drawPath(dataPath, paint)

            for (i in 0 until 6) {
                paint.style = Paint.Style.FILL
                paint.color = theme.backAccentColor
                canvas.drawCircle(dotX[i], dotY[i], 3.3f * s, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 1.1f * s
                paint.color = theme.backPlateColor
                canvas.drawCircle(dotX[i], dotY[i], 3.3f * s, paint)
            }
        } else {
            textPaint.reset()
            textPaint.isAntiAlias = true
            textPaint.typeface = sansMediumTypeface
            textPaint.textSize = (8.8f * s).coerceAtLeast(7f)
            textPaint.color = theme.backInkMuted
            textPaint.textAlign = Paint.Align.CENTER
            canvas.drawText("暂无六维评分", cx, cy + 3f * s, textPaint)
        }

        // 外圈维度名与分值（适当放大字号，全屏与背面预览都一目了然）
        val labelDist = radius + 18.0f * s
        for (i in 0 until 6) {
            val angle = -Math.PI / 2.0 + i * Math.PI / 3.0
            val lx = (cx + labelDist * cos(angle)).toFloat()
            val ly = (cy + labelDist * sin(angle)).toFloat()
            val yBias = when (i) {
                0 -> -6.0f * s
                3 -> 0.5f * s
                else -> -2.0f * s
            }
            textPaint.reset()
            textPaint.isAntiAlias = true
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.typeface = sansMediumTypeface
            textPaint.textSize = (9.4f * s).coerceAtLeast(7.5f)
            textPaint.color = theme.backInkPrimary
            canvas.drawText(GAME_AXIS_LABELS[i], lx, ly + yBias, textPaint)

            if (scores != null) {
                textPaint.typeface = monoTypeface
                textPaint.textSize = (8.4f * s).coerceAtLeast(6.8f)
                textPaint.color = theme.backAccentColor
                canvas.drawText(formatOneDecimal(scores[i].toDouble()), lx, ly + yBias + 10.0f * s, textPaint)
            }
        }
    }

    private fun drawDeterministicBarcode(
        canvas: Canvas,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        game: Book,
        color: Int,
        s: Float,
    ) {
        var seed = (game.id * 2654435761L) xor (game.title.hashCode().toLong() shl 16) xor 0x5A17C9L
        fun nextBit(): Int {
            seed = seed * 6364136223846793005L + 1442695040888963407L
            return ((seed ushr 40) and 3L).toInt()
        }

        paint.reset()
        paint.isAntiAlias = false
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(color, 210)

        var x = left
        val end = left + width
        val unit = (1.55f * s).coerceAtLeast(1f)
        // 起止保护条
        canvas.drawRect(x, top, x + unit, top + height, paint)
        x += unit * 2.2f
        canvas.drawRect(x, top, x + unit, top + height, paint)
        x += unit * 2.5f

        while (x < end - unit * 4.2f) {
            val barUnits = if (nextBit() == 0) 2f else 1f
            val gapUnits = if (nextBit() >= 2) 1.6f else 1.0f
            val maxBarEnd = end - unit * 4.0f
            val bw = (barUnits * unit).coerceAtMost(maxBarEnd - x)
            if (bw < unit * 0.8f) break
            canvas.drawRect(x, top, x + bw, top + height - 2f * s, paint)
            x += bw + gapUnits * unit
        }
        canvas.drawRect(end - unit * 3.4f, top, end - unit * 2.4f, top + height, paint)
        canvas.drawRect(end - unit, top, end, top + height, paint)
    }

    private fun drawBottomContactBay(
        canvas: Canvas,
        cardRect: RectF,
        theme: CartridgeTheme,
        isBack: Boolean,
        s: Float,
    ) {
        val w = cardRect.width()
        val bayBottom = cardRect.bottom - w * 0.032f
        val bayTop = bayBottom - w * 0.114f

        // 小指示符（正面 ▼，背面 KEEP YOUR TRACE）
        if (!isBack) {
            val triCx = cardRect.centerX()
            val triTop = bayTop - w * 0.036f
            val triHalfW = 4.8f * s
            val triH = 5.0f * s
            scratchPath.reset()
            scratchPath.moveTo(triCx - triHalfW, triTop)
            scratchPath.lineTo(triCx + triHalfW, triTop)
            scratchPath.lineTo(triCx, triTop + triH)
            scratchPath.close()
            paint.reset()
            paint.isAntiAlias = true
            paint.style = Paint.Style.FILL
            paint.color = theme.engravedTextColor
            canvas.drawPath(scratchPath, paint)
        } else {
            textPaint.reset()
            textPaint.isAntiAlias = true
            textPaint.typeface = monoTypeface
            textPaint.textSize = (6.8f * s).coerceAtLeast(5.8f)
            textPaint.letterSpacing = 0.22f
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = theme.engravedTextColor
            canvas.drawText("KEEP YOUR TRACE", cardRect.centerX(), bayTop - w * 0.022f, textPaint)
        }

        val bayLeft = cardRect.left + w * 0.145f
        val bayRight = cardRect.right - w * 0.145f
        val bayRect = RectF(bayLeft, bayTop, bayRight, bayBottom)
        val bayR = 4.5f * s

        // 暗色接插件内腔
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.color = theme.cavityColor
        canvas.drawRoundRect(bayRect, bayR, bayR, paint)

        val pinCount = if (!isBack) 10 else 8
        val sidePad = 6.5f * s
        val slotSpan = bayRect.width() - sidePad * 2f
        val step = slotSpan / pinCount
        val pinW = step * 0.62f

        for (i in 0 until pinCount) {
            val pxLeft = bayRect.left + sidePad + i * step + (step - pinW) * 0.5f
            val pxRight = pxLeft + pinW
            val pyTop = if (!isBack) {
                bayRect.top + if (i == 0 || i == pinCount - 1) 4.0f * s else 6.2f * s
            } else {
                bayRect.top + 8.5f * s
            }
            val pyBottom = bayRect.bottom - 1.5f * s
            scratchRect.set(pxLeft, pyTop, pxRight, pyBottom)

            if (!isBack) {
                // 正面：饱满拉丝金手指触点
                paint.shader = LinearGradient(
                    pxLeft,
                    pyTop,
                    pxRight,
                    pyTop,
                    theme.pinColors,
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRoundRect(scratchRect, pinW * 0.25f, pinW * 0.25f, paint)
                paint.shader = null
            } else {
                // 背面：内敛哑光对位铜垫
                paint.color = ColorUtils.setAlphaComponent(theme.pinColors[0], 135)
                canvas.drawRoundRect(scratchRect, pinW * 0.22f, pinW * 0.22f, paint)
            }
            // 分隔隔栅细竖线
            if (i < pinCount - 1) {
                val ribX = bayRect.left + sidePad + (i + 1) * step
                paint.color = ColorUtils.blendARGB(theme.cavityColor, theme.shellColors[2], 0.36f)
                paint.strokeWidth = 1.4f * s
                paint.style = Paint.Style.STROKE
                canvas.drawLine(ribX, bayTop + 2f * s, ribX, bayBottom - 1f * s, paint)
                paint.style = Paint.Style.FILL
            }
        }

        // 内腔上缘压暗唇边
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f * s
        paint.color = theme.grooveDark
        canvas.drawRoundRect(bayRect, bayR, bayR, paint)
    }

    private fun drawDynamicSheen(
        canvas: Canvas,
        cardRect: RectF,
        theme: CartridgeTheme,
        pitch: Float,
        roll: Float,
    ) {
        val w = cardRect.width()
        val h = cardRect.height()
        val cx = cardRect.centerX() + roll * w * 0.48f
        val cy = cardRect.centerY() - pitch * h * 0.38f
        val span = max(w, h) * 0.72f
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            cx - span * 0.5f,
            cy - span * 0.5f,
            cx + span * 0.5f,
            cy + span * 0.5f,
            intArrayOf(Color.TRANSPARENT, theme.sheenTint, Color.TRANSPARENT),
            floatArrayOf(0.28f, 0.50f, 0.72f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(cardRect, paint)
        paint.shader = null
    }

    private fun buildEllipsizedLayout(
        text: String,
        tp: TextPaint,
        widthPx: Int,
        textSizePx: Float,
        maxLines: Int,
        lineMult: Float,
    ): StaticLayout {
        tp.textSize = textSizePx
        return StaticLayout.Builder.obtain(text, 0, text.length, tp, widthPx)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setLineSpacing(0f, lineMult)
            .build()
    }

    // ------------------------------------------------------------------
    // 高清导出（单面当前 / 双面并排典藏画册）
    // ------------------------------------------------------------------

    fun createExportBitmap(dualSide: Boolean, studioAccentColor: Int): Bitmap {
        val item = game
        if (dualSide) {
            val outW = 2040
            val outH = 1480
            val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawStudioBackdrop(canvas, outW.toFloat(), outH.toFloat(), studioAccentColor)

            if (item != null) {
                val padX = 88f
                val gap = 76f
                val cardW = (outW - padX * 2f - gap) * 0.5f
                val cardH = cardW / CARTRIDGE_ASPECT
                val cardTop = 98f
                val frontRect = RectF(padX, cardTop, padX + cardW, cardTop + cardH)
                val backRect = RectF(padX + cardW + gap, cardTop, outW - padX, cardTop + cardH)

                drawDropShadow(canvas, frontRect, isBack = false)
                drawCartridgeFace(canvas, frontRect, item, mindprint, gameCoverBitmap, currentTheme, isBack = false, recordCoverRect = false, pitch = -0.18f, roll = 0.22f)

                drawDropShadow(canvas, backRect, isBack = true)
                drawCartridgeFace(canvas, backRect, item, mindprint, null, currentTheme, isBack = true, recordCoverRect = false, pitch = -0.18f, roll = -0.22f)

                drawExportCaption(canvas, outW * 0.5f, outH - 58f, item, currentTheme)
            }
            return bmp
        } else {
            // 单面导出采用 9:16 手机壁纸比例（1080×1920）
            val outW = 1080
            val outH = 1920
            val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawStudioBackdrop(canvas, outW.toFloat(), outH.toFloat(), studioAccentColor)

            if (item != null) {
                val cardW = 948f
                val cardH = 1712f
                val left = (outW - cardW) * 0.5f
                val top = 74f
                val cardRect = RectF(left, top, left + cardW, top + cardH)

                drawDropShadow(canvas, cardRect, isBack = isShowingBack)
                drawCartridgeFace(
                    canvas = canvas,
                    cardRect = cardRect,
                    game = item,
                    mindprint = mindprint,
                    coverBitmap = if (isShowingBack) null else gameCoverBitmap,
                    theme = currentTheme,
                    isBack = isShowingBack,
                    recordCoverRect = false,
                    pitch = -0.16f,
                    roll = 0.20f,
                )
                drawExportCaption(canvas, outW * 0.5f, outH - 58f, item, currentTheme)
            }
            return bmp
        }
    }

    private fun drawStudioBackdrop(canvas: Canvas, w: Float, h: Float, accentColor: Int) {
        val baseDark = ColorUtils.blendARGB(Color.parseColor("#111318"), accentColor, 0.16f)
        val deepEdge = ColorUtils.blendARGB(Color.parseColor("#0A0C10"), accentColor, 0.08f)
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(baseDark, deepEdge), null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)

        val spotCenter = ColorUtils.blendARGB(Color.parseColor("#2A303D"), accentColor, 0.34f)
        paint.shader = RadialGradient(
            w * 0.5f,
            h * 0.44f,
            max(w, h) * 0.60f,
            intArrayOf(ColorUtils.setAlphaComponent(spotCenter, 130), Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
    }

    private fun drawExportCaption(
        canvas: Canvas,
        cx: Float,
        baseline: Float,
        game: Book,
        theme: CartridgeTheme,
    ) {
        val caption = "《${game.title}》 · ${resolveSerialCode(game.id)} · ${theme.displayName}典藏卡带 · 阅痕 ReadTrace"
        textPaint.reset()
        textPaint.isAntiAlias = true
        textPaint.typeface = sansMediumTypeface
        textPaint.textSize = 26f
        textPaint.letterSpacing = 0.06f
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = Color.argb(175, 226, 232, 240)
        canvas.drawText(caption, cx, baseline, textPaint)
    }

    companion object {
        /** 经典掌机卡带比例（宽:高 = 304:418 ≈ 0.727，供双面并排典藏导出使用） */
        const val CARTRIDGE_ASPECT = 0.727f
        /** 全面屏壁纸级卡带最修长比例下限（约 9:18.4） */
        const val MIN_WALLPAPER_ASPECT = 0.49f
        const val DEFAULT_PORTRAIT_FOCAL_Y = 0.22f
        private const val DOUBLE_TAP_WINDOW_MS = 260L

        internal fun resolveCategoryTagsLine(game: Book): String {
            val parts = mutableListOf<String>()
            game.category?.trim()?.takeIf { it.isNotEmpty() }?.let { parts += it }
            game.tags.asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.equals(game.category?.trim(), ignoreCase = true) }
                .distinct()
                .take(4)
                .forEach { parts += it }
            return parts.joinToString(" · ")
        }

        /** 面向游戏语义映射后的六维标签（对应 BookMindprint 的六个维度） */
        internal val GAME_AXIS_LABELS = arrayOf("叙事", "美术", "共鸣", "玩法", "门槛", "沉浸")

        internal fun resolveSerialCode(id: Long): String {
            val safe = if (id > 0L) id else 0L
            return "RT-${safe.toString().padStart(4, '0')}"
        }

        internal fun resolveDisplayDate(game: Book): String {
            val candidates = listOf(game.finishDate, game.startDate, game.createdAt)
            for (raw in candidates) {
                val cleaned = raw?.trim().orEmpty()
                if (cleaned.length >= 10) {
                    val dayPart = cleaned.substring(0, 10)
                    if (dayPart[4] == '-' && dayPart[7] == '-') {
                        return dayPart.replace('-', '.')
                    }
                    if (dayPart[4] == '.' && dayPart[7] == '.') {
                        return dayPart
                    }
                }
            }
            return "—"
        }

        internal fun resolveAuthorLabel(author: String?): String {
            val trimmed = author?.trim().orEmpty()
            return trimmed.ifBlank { "独立工作室" }
        }

        internal fun resolveCommentText(game: Book): String {
            val short = game.shortComment?.trim().orEmpty()
            if (short.isNotEmpty()) return short
            val review = game.review?.trim()?.replace('\n', ' ').orEmpty()
            if (review.isNotEmpty()) return review
            return game.mediaType.getDefaultQuote()
        }

        internal fun smartDefaultFocalY(bmpW: Int, bmpH: Int, targetW: Float, targetH: Float): Float {
            if (bmpW <= 0 || bmpH <= 0 || targetW <= 0f || targetH <= 0f) return DEFAULT_PORTRAIT_FOCAL_Y
            val bmpRatio = bmpW.toFloat() / bmpH.toFloat()
            val targetRatio = targetW / targetH
            return if (bmpRatio < targetRatio) DEFAULT_PORTRAIT_FOCAL_Y else 0.5f
        }

        private fun formatOneDecimal(value: Double): String =
            String.format(java.util.Locale.getDefault(), "%.1f", value)
    }
}
