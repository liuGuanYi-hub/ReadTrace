package com.example.readtrace.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.example.readtrace.R
import com.example.readtrace.model.Book
import com.example.readtrace.model.MediaType
import com.example.readtrace.util.CoverImageHelper
import com.example.readtrace.util.EditorialCoverJacketHelper
import com.example.readtrace.util.MotionTokens
import com.example.readtrace.util.ThemeHelper
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * 作品护照画刊视图（无框整屏版，对齐作品详情页 `DESIGN.md` 视觉语言）。
 *
 * 设计要点：
 * 1. 全出血融入当前日/夜间主题底色，彻底移除突兀羊皮纸白框、深蓝抬头箱与逐卡彩色虚线套娃；
 * 2. 顶部遵循「宽字距眉题 + 衬线主标题 + 克制双环印记 + 0.7dp 发丝分割线 + 三列无框等宽数字指标」；
 * 3. 三列无框 2:3 圆角封面直铺画布，封面下方仅留简洁书名与低噪年份/评分/状态；
 * 4. 保留轻触弹簧缩放、克制印泥波纹与微粒反馈，并支持 1080px 全出血海报长图导出。
 */
class CulturalPassportView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    data class StampTouchTarget(
        val rect: RectF,
        val item: Book,
        val index: Int,
        val cx: Float,
        val cy: Float,
        val radius: Float,
    )

    internal data class LayoutMetrics(
        val width: Float,
        val sidePad: Float,
        val colGap: Float,
        val cols: Int,
        val coverW: Float,
        val coverH: Float,
        val metaAreaH: Float,
        val rowGap: Float,
        val rowStride: Float,
        val headerH: Float,
        val divider1Y: Float,
        val divider2Y: Float,
        val heroTop: Float,
        val metricsTop: Float,
        val gridTop: Float,
        val footerH: Float,
        val totalH: Float,
    )

    private data class PassportPalette(
        val isDark: Boolean,
        val canvasBg: Int,
        val ambientWash: Int,
        val inkPrimary: Int,
        val inkSecondary: Int,
        val accent: Int,
        val divider: Int,
        val coverStroke: Int,
    )

    private class InkSpark(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        val color: Int,
        val radius: Float,
        var alpha: Float = 1.0f,
    ) {
        fun update(dt: Float) {
            x += vx * dt
            y += vy * dt
            vx *= 0.94f
            vy *= 0.94f
            alpha = (alpha - 1.8f * dt).coerceAtLeast(0f)
        }
    }

    private var items: List<Book> = emptyList()
    private var currentTab: MediaType = MediaType.ANIME
    private var holderName: String = "本地访客"

    private val coverBitmaps = object : android.util.LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 4).toInt().coerceIn(8 * 1024 * 1024, 48 * 1024 * 1024),
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount.coerceAtLeast(1)
    }

    private var cachedWashW = -1f
    private var cachedWashH = -1f
    private var cachedWashColor = 0
    private var cachedWashCanvasColor = 0
    private var cachedWashShader: LinearGradient? = null

    private val touchTargets = mutableListOf<StampTouchTarget>()
    var onStampClickListener: ((item: Book, screenX: Float, screenY: Float) -> Unit)? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val shockwavePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        isDither = true
    }

    private val serifBold: Typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    private val sansRegular: Typeface = Typeface.SANS_SERIF
    private val sansMedium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    private val coverClipPath = Path()
    private val coverSrcRect = Rect()
    private val coverDstRect = RectF()
    private val yearRegex = Regex("""\b(19\d{2}|20\d{2}|21\d{2})\b""")

    // 点击波纹与微粒动画状态
    private var activeImpactIndex: Int = -1
    private var impactProgress: Float = 0f
    private var impactCx: Float = 0f
    private var impactCy: Float = 0f
    private var impactRadius: Float = 0f
    private var impactColor: Int = Color.parseColor("#DFBF88")
    private val sparks = mutableListOf<InkSpark>()
    private var impactAnimator: ValueAnimator? = null

    private val drawLock = Any()

    @Volatile
    private var pendingInvalidate = false

    private val batchedInvalidateRunnable = Runnable {
        pendingInvalidate = false
        invalidate()
    }

    fun setHolderName(name: String) {
        val clean = name.trim().ifBlank { "本地访客" }
        if (clean != holderName) {
            holderName = clean
            invalidate()
        }
    }

    fun setData(items: List<Book>, tab: MediaType = MediaType.ANIME) {
        this.items = items
        this.currentTab = tab
        preloadCoversForCurrentTab()
        requestLayout()
        invalidate()
    }

    fun setTab(tab: MediaType) {
        this.currentTab = tab
        activeImpactIndex = -1
        impactAnimator?.cancel()
        sparks.clear()
        preloadCoversForCurrentTab()
        requestLayout()
        invalidate()
    }

    private fun scheduleCoverRedraw() {
        if (pendingInvalidate) return
        pendingInvalidate = true
        postDelayed(batchedInvalidateRunnable, 120L)
    }

    private fun preloadCoversForCurrentTab() {
        items.asSequence()
            .filter { it.mediaType == currentTab }
            .forEach { book ->
                val url = book.coverUrl.orEmpty().trim()
                if (url.isNotBlank() && coverBitmaps.get(url) == null) {
                    CoverImageHelper.loadCoverBitmap(context, url, 260, 390) { bmp ->
                        if (bmp != null && !bmp.isRecycled) {
                            coverBitmaps.put(url, downscaleForStamp(bmp))
                            scheduleCoverRedraw()
                        }
                    }
                }
            }
    }

    private fun downscaleForStamp(src: Bitmap): Bitmap {
        val maxW = 260
        val maxH = 390
        if (src.width <= maxW && src.height <= maxH) return src
        val ratio = minOf(maxW.toFloat() / src.width, maxH.toFloat() / src.height)
        val dstW = (src.width * ratio).toInt().coerceAtLeast(1)
        val dstH = (src.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, dstW, dstH, true)
    }

    private fun resolvePalette(): PassportPalette {
        val isDark = ThemeHelper.isDarkMode(context)
        val canvasFallback = if (isDark) Color.parseColor("#0F0E0D") else Color.parseColor("#F2F0EB")
        val inkFallback = if (isDark) Color.parseColor("#F3EFE8") else Color.parseColor("#1A1917")
        val mutedFallback = if (isDark) Color.parseColor("#9C978E") else Color.parseColor("#6B6860")
        val accentFallback = if (isDark) Color.parseColor("#DFBF88") else Color.parseColor("#2C2A27")
        val dividerFallback = if (isDark) Color.parseColor("#1FFFFFFF") else Color.parseColor("#141E1D1B")
        val strokeFallback = if (isDark) Color.parseColor("#1AFFFFFF") else Color.parseColor("#121E1D1B")

        val canvasBg = ThemeHelper.resolveColor(context, R.attr.rtBackground, canvasFallback)
        val accent = ThemeHelper.resolveColor(context, R.attr.rtAccentText, accentFallback)
        val washAlpha = if (isDark) 20 else 10
        val ambientWash = Color.argb(washAlpha, Color.red(accent), Color.green(accent), Color.blue(accent))

        return PassportPalette(
            isDark = isDark,
            canvasBg = canvasBg,
            ambientWash = ambientWash,
            inkPrimary = ThemeHelper.resolveColor(context, R.attr.rtInk, inkFallback),
            inkSecondary = ThemeHelper.resolveColor(context, R.attr.rtMuted, mutedFallback),
            accent = accent,
            divider = ThemeHelper.resolveColor(context, R.attr.rtDivider, dividerFallback),
            coverStroke = ThemeHelper.resolveColor(context, R.attr.rtGlassStroke, strokeFallback),
        )
    }

    internal fun computeMetrics(w: Float, itemCount: Int, isExport: Boolean): LayoutMetrics {
        val cols = 3
        val rows = if (itemCount <= 0) 0 else (itemCount + cols - 1) / cols
        val sidePad = w * 0.052f
        val colGap = w * 0.032f
        val coverW = ((w - sidePad * 2f - colGap * (cols - 1)) / cols).coerceAtLeast(1f)
        val coverH = coverW * 1.46f
        val metaAreaH = coverW * 0.34f
        val rowGap = w * 0.032f
        val rowStride = coverH + metaAreaH + rowGap

        val heroTop = w * 0.052f
        val divider1Y = heroTop + w * 0.205f
        val metricsTop = divider1Y + w * 0.040f
        val divider2Y = metricsTop + w * 0.128f
        val gridTop = divider2Y + w * 0.048f

        val gridHeight = if (rows == 0) {
            w * 0.42f
        } else {
            rows * (coverH + metaAreaH) + (rows - 1) * rowGap
        }
        val footerH = if (isExport) w * 0.14f else w * 0.04f
        val totalH = gridTop + gridHeight + footerH

        return LayoutMetrics(
            width = w,
            sidePad = sidePad,
            colGap = colGap,
            cols = cols,
            coverW = coverW,
            coverH = coverH,
            metaAreaH = metaAreaH,
            rowGap = rowGap,
            rowStride = rowStride,
            headerH = gridTop,
            divider1Y = divider1Y,
            divider2Y = divider2Y,
            heroTop = heroTop,
            metricsTop = metricsTop,
            gridTop = gridTop,
            footerH = footerH,
            totalH = totalH,
        )
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(1)
        val count = items.count { it.mediaType == currentTab }
        val metrics = computeMetrics(w.toFloat(), count, isExport = false)
        setMeasuredDimension(w, metrics.totalH.toInt().coerceAtLeast((w * 0.85f).toInt()))
    }

    fun triggerStampImpact(index: Int, cx: Float, cy: Float, radius: Float, color: Int) {
        activeImpactIndex = index
        impactCx = cx
        impactCy = cy
        impactRadius = radius
        impactColor = color
        sparks.clear()

        val rand = Random(System.currentTimeMillis())
        for (i in 0 until 14) {
            val angle = rand.nextDouble(0.0, Math.PI * 2.0)
            val speed = rand.nextFloat() * 240f + 120f
            val vx = (cos(angle) * speed).toFloat()
            val vy = (sin(angle) * speed).toFloat()
            val startX = cx + (cos(angle) * radius * 0.65f).toFloat()
            val startY = cy + (sin(angle) * radius * 0.65f).toFloat()
            val sz = rand.nextFloat() * 3.8f + 2.0f
            sparks.add(InkSpark(startX, startY, vx, vy, color, sz))
        }

        impactAnimator?.cancel()
        impactAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = MotionTokens.Duration.SEQUENCE
            interpolator = MotionTokens.Easing.ENTER
            addUpdateListener { va ->
                impactProgress = va.animatedValue as Float
                sparks.forEach { it.update(0.016f) }
                invalidate()
            }
        }
        impactAnimator?.start()
    }

    fun getStampScreenCoordinates(cx: Float, cy: Float): Pair<Float, Float> {
        val location = IntArray(2)
        getLocationOnScreen(location)
        return Pair(location[0] + cx, location[1] + cy)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            val hit = touchTargets.firstOrNull { it.rect.contains(event.x, event.y) }
            if (hit != null) {
                val accent = resolvePalette().accent
                triggerStampImpact(hit.index, hit.cx, hit.cy, hit.radius, accent)
                val (sx, sy) = getStampScreenCoordinates(hit.cx, hit.cy)
                onStampClickListener?.invoke(hit.item, sx, sy)
                return true
            }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        drawPassport(canvas, width.toFloat(), height.toFloat(), isExport = false)
    }

    fun drawPassport(
        canvas: Canvas,
        w: Float,
        h: Float,
        isExport: Boolean = false,
        drawItems: List<Book> = items,
        drawTab: MediaType = currentTab,
    ) = synchronized(drawLock) {
        if (w <= 0f || h <= 0f) return@synchronized
        if (!isExport) touchTargets.clear()

        val palette = resolvePalette()
        val filtered = drawItems.filter { it.mediaType == drawTab }
        val metrics = computeMetrics(w, filtered.size, isExport)

        // 1. 全出血底色（与当前主题完全融为一体，零白边、零外框）
        paint.shader = null
        paint.color = palette.canvasBg
        paint.alpha = 255
        paint.style = Paint.Style.FILL
        canvas.drawRect(0f, 0f, w, h, paint)

        // 顶部极淡氛围渐变洗底，增强画刊纵深感但绝不抢戏
        val washH = metrics.headerH * 1.15f
        val washShader = cachedWashShader?.takeIf {
            cachedWashW == w && cachedWashH == washH &&
                cachedWashColor == palette.ambientWash && cachedWashCanvasColor == palette.canvasBg
        } ?: LinearGradient(
            0f,
            0f,
            0f,
            washH,
            palette.ambientWash,
            Color.argb(0, Color.red(palette.canvasBg), Color.green(palette.canvasBg), Color.blue(palette.canvasBg)),
            Shader.TileMode.CLAMP,
        ).also {
            cachedWashW = w
            cachedWashH = washH
            cachedWashColor = palette.ambientWash
            cachedWashCanvasColor = palette.canvasBg
            cachedWashShader = it
        }
        paint.color = Color.WHITE
        paint.alpha = 255
        paint.shader = washShader
        paint.style = Paint.Style.FILL
        canvas.drawRect(0f, 0f, w, washH, paint)
        paint.shader = null

        // 2. 无框画刊抬头：宽字距眉题 + 衬线主标题 + 持照人 + 右侧双环印记
        drawEditorialHeader(canvas, metrics, palette, drawItems, drawTab)

        // 3. 三列无框 2:3 封面直铺画布
        if (filtered.isEmpty()) {
            drawEmptyState(canvas, metrics, palette, drawTab)
        } else {
            filtered.forEachIndexed { idx, item ->
                val col = idx % metrics.cols
                val row = idx / metrics.cols
                val tileLeft = metrics.sidePad + col * (metrics.coverW + metrics.colGap)
                val tileTop = metrics.gridTop + row * metrics.rowStride
                val tileCx = tileLeft + metrics.coverW * 0.5f
                val coverCy = tileTop + metrics.coverH * 0.5f

                if (!isExport) {
                    val hitRect = RectF(
                        tileLeft,
                        tileTop,
                        tileLeft + metrics.coverW,
                        tileTop + metrics.coverH + metrics.metaAreaH,
                    )
                    touchTargets.add(
                        StampTouchTarget(
                            rect = hitRect,
                            item = item,
                            index = idx,
                            cx = tileCx,
                            cy = coverCy,
                            radius = metrics.coverW * 0.48f,
                        ),
                    )
                }

                drawCoverTile(canvas, item, tileLeft, tileTop, metrics, palette, idx, isExport)
            }
        }

        // 4. 轻触波纹与微粒动态层
        if (!isExport && activeImpactIndex >= 0 && impactProgress in 0.001f..0.999f) {
            val shockR = impactRadius * (0.7f + impactProgress * 0.72f)
            val shockAlpha = ((1f - impactProgress) * 165).toInt()
            shockwavePaint.style = Paint.Style.STROKE
            shockwavePaint.strokeWidth = ((1f - impactProgress) * 4.5f + 1.2f)
            shockwavePaint.color = impactColor
            shockwavePaint.alpha = shockAlpha
            canvas.drawCircle(impactCx, impactCy, shockR, shockwavePaint)

            sparks.forEach { sp ->
                sparkPaint.style = Paint.Style.FILL
                sparkPaint.color = sp.color
                sparkPaint.alpha = (sp.alpha * 220).toInt()
                canvas.drawCircle(sp.x, sp.y, sp.radius * sp.alpha, sparkPaint)
            }
        }

        // 5. 长图导出专属静谧落款
        if (isExport) {
            drawExportColophon(canvas, metrics, palette, h)
        }
    }

    private fun drawEditorialHeader(
        canvas: Canvas,
        m: LayoutMetrics,
        p: PassportPalette,
        drawItems: List<Book>,
        drawTab: MediaType,
    ) {
        val w = m.width
        val left = m.sidePad
        val right = w - m.sidePad

        // 眉题（宽字距）
        textPaint.typeface = sansMedium
        textPaint.isFakeBoldText = false
        textPaint.letterSpacing = 0.14f
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = p.accent
        textPaint.alpha = if (p.isDark) 215 else 185
        textPaint.textSize = w * 0.023f
        canvas.drawText("READTRACE PASSPORT", left, m.heroTop + w * 0.028f, textPaint)

        // 主标题（衬线粗体，随当前 Tab 切换）
        textPaint.typeface = serifBold
        textPaint.isFakeBoldText = true
        textPaint.letterSpacing = 0.01f
        textPaint.color = p.inkPrimary
        textPaint.alpha = 255
        textPaint.textSize = w * 0.064f
        val heroTitle = if (drawTab == MediaType.GAME) "游戏通关录" else "追番入境录"
        canvas.drawText(heroTitle, left, m.heroTop + w * 0.106f, textPaint)

        // 持照人副标题
        textPaint.typeface = sansRegular
        textPaint.isFakeBoldText = false
        textPaint.letterSpacing = 0.02f
        textPaint.color = p.inkSecondary
        textPaint.alpha = 255
        textPaint.textSize = w * 0.028f
        val holderLine = TextUtils.ellipsize(
            "持照人 · $holderName",
            textPaint,
            (w * 0.62f),
            TextUtils.TruncateAt.END,
        ).toString()
        canvas.drawText(holderLine, left, m.heroTop + w * 0.156f, textPaint)

        // 右侧克制双环印记（无深蓝底盒）
        val emblemCx = right - w * 0.066f
        val emblemCy = m.heroTop + w * 0.088f
        val outerR = w * 0.062f
        val innerR = w * 0.050f

        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (w * 0.0022f).coerceAtLeast(1.4f)
        paint.color = Color.argb(if (p.isDark) 115 else 90, Color.red(p.accent), Color.green(p.accent), Color.blue(p.accent))
        canvas.drawCircle(emblemCx, emblemCy, outerR, paint)
        paint.strokeWidth = (w * 0.0014f).coerceAtLeast(1f)
        paint.color = Color.argb(if (p.isDark) 72 else 54, Color.red(p.accent), Color.green(p.accent), Color.blue(p.accent))
        canvas.drawCircle(emblemCx, emblemCy, innerR, paint)

        textPaint.typeface = sansRegular
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.letterSpacing = 0f
        textPaint.color = p.accent
        textPaint.alpha = if (p.isDark) 220 else 190
        textPaint.textSize = w * 0.042f
        canvas.drawText("✦", emblemCx, emblemCy + w * 0.015f, textPaint)

        // 0.7dp 发丝分隔线（与作品详情页对齐）
        val hairline = (w * 0.0018f).coerceAtLeast(1f)
        paint.style = Paint.Style.FILL
        paint.color = p.divider
        paint.alpha = Color.alpha(p.divider)
        canvas.drawRect(left, m.divider1Y, right, m.divider1Y + hairline, paint)

        // 三列无框等宽数字指标（呼应作品详情页 7.7 / 补完 / 8.3）
        val animeCount = drawItems.count { it.mediaType == MediaType.ANIME }
        val gameCount = drawItems.count { it.mediaType == MediaType.GAME }
        val totalCount = animeCount + gameCount

        val colW = (right - left) / 3f
        val numY = m.metricsTop + w * 0.058f
        val lblY = numY + w * 0.038f
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.fontFeatureSettings = "tnum"

        val metricsData = listOf(
            Triple(animeCount.toString(), "追番入境", drawTab == MediaType.ANIME),
            Triple(gameCount.toString(), "游戏通关", drawTab == MediaType.GAME),
            Triple(totalCount.toString(), "累计印记", false),
        )
        metricsData.forEachIndexed { i, (num, label, isFocused) ->
            val x = left + i * colW
            textPaint.typeface = sansMedium
            textPaint.isFakeBoldText = true
            textPaint.letterSpacing = -0.02f
            textPaint.color = if (isFocused) p.accent else p.inkPrimary
            textPaint.alpha = 255
            textPaint.textSize = w * 0.058f
            canvas.drawText(num, x, numY, textPaint)

            textPaint.typeface = sansRegular
            textPaint.isFakeBoldText = false
            textPaint.letterSpacing = 0.01f
            textPaint.color = p.inkSecondary
            textPaint.alpha = 255
            textPaint.textSize = w * 0.026f
            canvas.drawText(label, x, lblY, textPaint)
        }
        textPaint.fontFeatureSettings = null
        textPaint.letterSpacing = 0f

        paint.style = Paint.Style.FILL
        paint.color = p.divider
        paint.alpha = Color.alpha(p.divider)
        canvas.drawRect(left, m.divider2Y, right, m.divider2Y + hairline, paint)
    }

    private fun resolveCoverCornerRadius(coverW: Float): Float {
        val tv = android.util.TypedValue()
        return if (context.theme.resolveAttribute(R.attr.rtCoverRadius, tv, true)) {
            tv.getDimension(resources.displayMetrics).coerceAtLeast(0f)
        } else {
            coverW * 0.072f
        }
    }

    private fun drawCoverTile(
        canvas: Canvas,
        item: Book,
        left: Float,
        top: Float,
        m: LayoutMetrics,
        p: PassportPalette,
        index: Int,
        isExport: Boolean,
    ) {
        val coverW = m.coverW
        val coverH = m.coverH
        val cx = left + coverW * 0.5f
        val cy = top + coverH * 0.5f
        val cornerR = resolveCoverCornerRadius(coverW)

        canvas.save()

        if (!isExport && index == activeImpactIndex && impactProgress in 0.001f..0.999f) {
            val scale = if (impactProgress < 0.30f) {
                1.0f - (impactProgress / 0.30f) * 0.06f
            } else {
                val t = (impactProgress - 0.30f) / 0.70f
                0.94f + 0.06f * t + 0.025f * sin(t * Math.PI.toFloat())
            }
            canvas.scale(scale, scale, cx, cy)
        }

        coverDstRect.set(left, top, left + coverW, top + coverH)
        val bmp = coverBitmaps.get(item.coverUrl.orEmpty().trim())

        if (bmp != null && !bmp.isRecycled) {
            canvas.save()
            coverClipPath.reset()
            coverClipPath.addRoundRect(coverDstRect, cornerR, cornerR, Path.Direction.CW)
            canvas.clipPath(coverClipPath)

            val bmpW = bmp.width.toFloat()
            val bmpH = bmp.height.toFloat()
            val targetRatio = coverW / coverH
            val bmpRatio = bmpW / bmpH

            if (bmpRatio > targetRatio) {
                val cropW = bmpH * targetRatio
                val cropLeft = (bmpW - cropW) * 0.5f
                coverSrcRect.set(cropLeft.toInt(), 0, (cropLeft + cropW).toInt(), bmp.height)
            } else {
                val cropH = bmpW / targetRatio
                val cropTop = (bmpH - cropH) * 0.5f
                coverSrcRect.set(0, cropTop.toInt(), bmp.width, (cropTop + cropH).toInt())
            }
            canvas.drawBitmap(bmp, coverSrcRect, coverDstRect, bitmapPaint)
            canvas.restore()
        } else {
            // 无封面时复用全站书衣色板（温润渐变 + 衬线首字），无噪点与 emoji
            val jacket = EditorialCoverJacketHelper.paletteFor(index, p.isDark)
            paint.color = Color.WHITE
            paint.alpha = 255
            paint.shader = LinearGradient(
                coverDstRect.left,
                coverDstRect.top,
                coverDstRect.right,
                coverDstRect.bottom,
                jacket.gradientColors,
                null,
                Shader.TileMode.CLAMP,
            )
            paint.style = Paint.Style.FILL
            canvas.drawRoundRect(coverDstRect, cornerR, cornerR, paint)
            paint.shader = null

            textPaint.typeface = serifBold
            textPaint.isFakeBoldText = true
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = jacket.inkColor
            textPaint.alpha = 215
            textPaint.textSize = coverW * 0.30f
            canvas.drawText(
                item.title.take(1).ifBlank { "阅" },
                coverDstRect.centerX(),
                coverDstRect.centerY() + coverW * 0.09f,
                textPaint,
            )
        }

        // 极细发丝描边（0.5dp 量级）：防止暗封面融进深炭底色，也绝不形成"边框感"
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (m.width * 0.0014f).coerceAtLeast(1f)
        paint.color = p.coverStroke
        paint.alpha = Color.alpha(p.coverStroke)
        canvas.drawRoundRect(coverDstRect, cornerR, cornerR, paint)

        // 封面下方极简左对齐排版：无底盒、无彩框、无重复标签
        val textMaxW = coverW
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.letterSpacing = 0f

        textPaint.typeface = sansMedium
        textPaint.isFakeBoldText = true
        textPaint.color = p.inkPrimary
        textPaint.alpha = 255
        var titleSize = coverW * 0.126f
        val minTitleSize = coverW * 0.094f
        textPaint.textSize = titleSize
        while (titleSize > minTitleSize && textPaint.measureText(item.title) > textMaxW) {
            titleSize -= 0.5f
            textPaint.textSize = titleSize
        }
        val titleY = coverDstRect.bottom + coverW * 0.145f
        val cleanTitle = TextUtils.ellipsize(
            item.title,
            textPaint,
            textMaxW,
            TextUtils.TruncateAt.END,
        ).toString()
        canvas.drawText(cleanTitle, left, titleY, textPaint)

        // 第二行低噪信息：年份 + 评分或真实状态（十分制原值，不重复写"PLATINUM / 100% CLEAR"）
        val metaText = formatMetaLine(item)
        if (metaText.isNotEmpty()) {
            textPaint.typeface = sansRegular
            textPaint.isFakeBoldText = false
            textPaint.fontFeatureSettings = "tnum"
            textPaint.color = p.inkSecondary
            textPaint.alpha = 255
            textPaint.textSize = coverW * 0.092f
            val cleanMeta = TextUtils.ellipsize(
                metaText,
                textPaint,
                textMaxW,
                TextUtils.TruncateAt.END,
            ).toString()
            canvas.drawText(cleanMeta, left, titleY + coverW * 0.118f, textPaint)
            textPaint.fontFeatureSettings = null
        }

        canvas.restore()
    }

    private fun formatMetaLine(item: Book): String {
        val year = item.tags.mapNotNull { yearRegex.find(it)?.groupValues?.get(1) }.firstOrNull()
            ?: yearRegex.find(item.startDate.orEmpty())?.groupValues?.get(1)
            ?: yearRegex.find(item.finishDate.orEmpty())?.groupValues?.get(1)
        val ratingPart = item.rating?.let { "★ ${String.format(Locale.US, "%.1f", it)}" }
        val statusPart = item.status.getDisplayName(item.mediaType)
        val tail = ratingPart ?: statusPart
        return if (year != null) "$year · $tail" else tail
    }

    private fun drawEmptyState(canvas: Canvas, m: LayoutMetrics, p: PassportPalette, tab: MediaType) {
        textPaint.typeface = sansRegular
        textPaint.isFakeBoldText = false
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.letterSpacing = 0.02f
        textPaint.color = p.inkSecondary
        textPaint.alpha = 255
        textPaint.textSize = m.width * 0.034f
        val msg = if (tab == MediaType.GAME) "暂无游戏通关记录" else "暂无追番入境记录"
        canvas.drawText(msg, m.width * 0.5f, m.gridTop + m.width * 0.22f, textPaint)
    }

    private fun drawExportColophon(canvas: Canvas, m: LayoutMetrics, p: PassportPalette, totalH: Float) {
        val w = m.width
        val hairline = (w * 0.0016f).coerceAtLeast(1f)
        val lineY = totalH - w * 0.105f
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = p.divider
        paint.alpha = Color.alpha(p.divider)
        canvas.drawRect(m.sidePad, lineY, w - m.sidePad, lineY + hairline, paint)

        textPaint.typeface = sansRegular
        textPaint.isFakeBoldText = false
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.letterSpacing = 0.08f
        textPaint.color = p.inkSecondary
        textPaint.alpha = 215
        textPaint.textSize = w * 0.024f
        canvas.drawText("READTRACE · 阅痕作品护照", w * 0.5f, totalH - w * 0.052f, textPaint)
        textPaint.letterSpacing = 0f
    }

    fun exportUltraHdPassportBitmap(
        snapshotItems: List<Book> = items,
        snapshotTab: MediaType = currentTab,
    ): Bitmap {
        val targetW = 1080
        val filtered = snapshotItems.filter { it.mediaType == snapshotTab }
        val metrics = computeMetrics(targetW.toFloat(), filtered.size, isExport = true)
        val rawH = metrics.totalH.toInt().coerceAtLeast(1080)
        // 导出高度封顶 8192px 并等比缩放，防止超长护照分配 60MB+ 位图触发 OOM/ANR
        val maxH = 8192
        val scale = if (rawH > maxH) maxH.toFloat() / rawH else 1f
        val outW = (targetW * scale).toInt().coerceAtLeast(1)
        val outH = (rawH * scale).toInt().coerceAtLeast(1)

        val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        if (scale < 1f) canvas.scale(scale, scale)
        drawPassport(canvas, targetW.toFloat(), rawH.toFloat(), isExport = true, drawItems = snapshotItems, drawTab = snapshotTab)
        return bmp
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(batchedInvalidateRunnable)
        pendingInvalidate = false
        impactAnimator?.cancel()
        sparks.clear()
        coverBitmaps.evictAll()
    }
}
