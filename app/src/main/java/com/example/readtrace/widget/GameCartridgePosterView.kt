package com.example.readtrace.widget

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookMindprint
import com.example.readtrace.util.CoverImageHelper
import com.example.readtrace.util.MotionTokens
import kotlin.math.abs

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

    private val renderer = GameCartridgeCanvasRenderer()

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

        renderer.drawDropShadow(canvas, lastCardRect, isShowingBack)

        val item = game ?: return
        renderer.drawCartridgeFace(
            canvas = canvas,
            cardRect = lastCardRect,
            game = item,
            mindprint = mindprint,
            coverBitmap = gameCoverBitmap,
            theme = currentTheme,
            isBack = isShowingBack,
            outCoverRect = if (!isShowingBack) lastCoverRect else null,
            coverFocalX = coverFocalX,
            coverFocalY = coverFocalY,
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
    // 高清导出（UI 线程采集不可变快照，后台线程独立渲染器绘图，零竞争防 ANR）
    // ------------------------------------------------------------------

    internal data class ExportSnapshot(
        val game: Book?,
        val mindprint: BookMindprint?,
        val coverBitmap: Bitmap?,
        val theme: CartridgeTheme,
        val isShowingBack: Boolean,
        val coverFocalX: Float,
        val coverFocalY: Float,
    )

    internal fun captureExportSnapshot(): ExportSnapshot = ExportSnapshot(
        game = game,
        mindprint = mindprint,
        coverBitmap = gameCoverBitmap?.takeUnless { it.isRecycled },
        theme = currentTheme,
        isShowingBack = isShowingBack,
        coverFocalX = coverFocalX,
        coverFocalY = coverFocalY,
    )

    fun createExportBitmap(dualSide: Boolean, studioAccentColor: Int): Bitmap =
        renderExportBitmap(captureExportSnapshot(), dualSide, studioAccentColor)

    companion object {
        internal fun renderExportBitmap(
            snapshot: ExportSnapshot,
            dualSide: Boolean,
            studioAccentColor: Int,
        ): Bitmap = GameCartridgeCanvasRenderer().createExportBitmap(
            game = snapshot.game,
            mindprint = snapshot.mindprint,
            coverBitmap = snapshot.coverBitmap?.takeUnless { it.isRecycled },
            theme = snapshot.theme,
            isShowingBack = snapshot.isShowingBack,
            dualSide = dualSide,
            studioAccentColor = studioAccentColor,
            coverFocalX = snapshot.coverFocalX,
            coverFocalY = snapshot.coverFocalY,
        )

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

        internal fun formatOneDecimal(value: Double): String =
            String.format(java.util.Locale.getDefault(), "%.1f", value)
    }
}
