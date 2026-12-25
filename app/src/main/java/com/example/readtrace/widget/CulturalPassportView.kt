package com.example.readtrace.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextUtils
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import com.example.readtrace.model.Book
import com.example.readtrace.model.MediaType
import com.example.readtrace.util.CoverImageHelper
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import com.example.readtrace.util.MotionTokens

/**
 * 🛂 精神宇宙巡礼护照视图 (CulturalPassportView)
 *
 * 重构升级：
 * 1. 【封面嵌入】：每个签证戳印文字上方均嵌入该作品的真实微缩封面海报；
 * 2. 【复古实体护照质感】：双圆/八角印泥纹样、持照人文化足迹抬头、防伪金箔暗纹；
 * 3. 【盖印物理冲击与粒子】：点击产生弹簧缩放、墨滴震荡光环与 360° 墨滴喷溅；
 * 4. 【异步图片缓存】：双层 LRU 缓存，流畅无掉帧。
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
    private var currentTab: MediaType = MediaType.ANIME // 番剧 或 游戏
    private val coverBitmaps = object : android.util.LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 4).toInt().coerceIn(8 * 1024 * 1024, 48 * 1024 * 1024),
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount.coerceAtLeast(1)
    }

    private var cachedBgW = -1f
    private var cachedBgH = -1f
    private var cachedBgShader: LinearGradient? = null
    private var cachedHeaderLeft = -1f
    private var cachedHeaderTop = -1f
    private var cachedHeaderRight = -1f
    private var cachedHeaderBottom = -1f
    private var cachedHeaderShader: LinearGradient? = null

    private val touchTargets = mutableListOf<StampTouchTarget>()
    var onStampClickListener: ((item: Book, screenX: Float, screenY: Float) -> Unit)? = null

    private val pageCornerRadius = 18f * resources.displayMetrics.density

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)

    init {
        // 屏幕展示时按圆角册页裁切并生成匹配阴影；exportUltraHdPassportBitmap 直接绘于独立 Canvas，不受影响
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), pageCornerRadius)
            }
        }
        clipToOutline = true
    }
    // 用 TextPaint 而非 Paint：TextUtils.ellipsize 需要 TextPaint 才能按宽度截断书名
    private val textPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val shockwavePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        isDither = true
    }

    // 盖印激荡动画状态
    private var activeImpactIndex: Int = -1
    private var impactProgress: Float = 0f
    private var impactCx: Float = 0f
    private var impactCy: Float = 0f
    private var impactRadius: Float = 0f
    private var impactColor: Int = Color.RED
    private val sparks = mutableListOf<InkSpark>()
    private var impactAnimator: ValueAnimator? = null

    private val stampColors = intArrayOf(
        Color.parseColor("#C84B31"), // 朱砂红
        Color.parseColor("#1B4965"), // 霁蓝
        Color.parseColor("#2D6A4F"), // 苍翠
        Color.parseColor("#5A189A"), // 紫藤
        Color.parseColor("#D35400"), // 琥珀橙
        Color.parseColor("#0E7490"), // 青碧
    )

    fun setData(items: List<Book>, tab: MediaType = MediaType.ANIME) {
        this.items = items
        this.currentTab = tab
        preloadCoversForCurrentTab()
        requestLayout()
        invalidate()
    }

    fun setTab(tab: MediaType) {
        this.currentTab = tab
        preloadCoversForCurrentTab()
        requestLayout()
        invalidate()
    }

    @Volatile
    private var pendingInvalidate = false

    private val batchedInvalidateRunnable = Runnable {
        pendingInvalidate = false
        invalidate()
    }

    private fun scheduleCoverRedraw() {
        if (pendingInvalidate) return
        pendingInvalidate = true
        postDelayed(batchedInvalidateRunnable, 120L)
    }

    private fun preloadCoversForCurrentTab() {
        // 仅加载当前选中媒介标签的封面，并按缩略印章尺寸等比压缩后再缓存，
        // 合并重绘避免 80+ 张封面回调风暴阻塞主线程。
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
        val maxW = 240
        val maxH = 340
        if (src.width <= maxW && src.height <= maxH) return src
        val ratio = minOf(maxW.toFloat() / src.width, maxH.toFloat() / src.height)
        val dstW = (src.width * ratio).toInt().coerceAtLeast(1)
        val dstH = (src.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, dstW, dstH, true)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val filtered = items.filter { it.mediaType == currentTab }
        val cols = 3
        val rows = (filtered.size + cols - 1) / cols
        val pad = w * 0.04f
        val cellW = (w - pad * 2 - w * 0.04f) / cols
        val cellH = cellW * 1.54f
        val headerH = w * 0.44f
        val totalH = (headerH + rows * cellH + w * 0.12f).toInt()
        setMeasuredDimension(w, totalH.coerceAtLeast(600))
    }

    fun triggerStampImpact(index: Int, cx: Float, cy: Float, radius: Float, color: Int) {
        activeImpactIndex = index
        impactCx = cx
        impactCy = cy
        impactRadius = radius
        impactColor = color
        sparks.clear()

        val rand = Random(System.currentTimeMillis())
        for (i in 0 until 18) {
            val angle = rand.nextDouble(0.0, Math.PI * 2.0)
            val speed = rand.nextFloat() * 320f + 160f
            val vx = (cos(angle) * speed).toFloat()
            val vy = (sin(angle) * speed).toFloat()
            val startX = cx + (cos(angle) * radius * 0.85f).toFloat()
            val startY = cy + (sin(angle) * radius * 0.85f).toFloat()
            val sz = rand.nextFloat() * 4.5f + 2.5f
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
            val x = event.x
            val y = event.y
            val hit = touchTargets.firstOrNull { it.rect.contains(x, y) }
            if (hit != null) {
                val color = stampColors[hit.index % stampColors.size]
                triggerStampImpact(hit.index, hit.cx, hit.cy, hit.radius, color)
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

    private val drawLock = Any()

    fun drawPassport(
        canvas: Canvas,
        w: Float,
        h: Float,
        isExport: Boolean = false,
        drawItems: List<Book> = items,
        drawTab: MediaType = currentTab,
    ) = synchronized(drawLock) {
        if (!isExport) {
            touchTargets.clear()
        }

        // 1. 绘制复古护照羊皮纸纹理底色（先重置 color/alpha，避免上一帧的半透明色污染 Shader）
        val bgShader = cachedBgShader?.takeIf { cachedBgW == w && cachedBgH == h }
            ?: LinearGradient(
                0f, 0f, w, h,
                intArrayOf(Color.parseColor("#FAF6F0"), Color.parseColor("#F4EDE2"), Color.parseColor("#EDE4D5")),
                null,
                Shader.TileMode.CLAMP,
            ).also {
                cachedBgW = w
                cachedBgH = h
                cachedBgShader = it
            }
        paint.color = Color.WHITE
        paint.alpha = 255
        paint.shader = bgShader
        paint.style = Paint.Style.FILL
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null

        // 绘制护照暗纹网格与外金边
        val pad = w * 0.04f
        val passportRect = RectF(pad, pad, w - pad, h - pad)
        val passportFrameRadius = w * 0.026f
        paint.color = Color.parseColor("#38B78254")
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (w * 0.0028f).coerceAtLeast(2f)
        canvas.drawRoundRect(passportRect, passportFrameRadius, passportFrameRadius, paint)

        // 2. 护照首页抬头 (Passport Header & Identification)
        val headerTop = pad + w * 0.03f
        val headerH = w * 0.40f
        val headerRect = RectF(pad + w * 0.02f, headerTop, w - pad - w * 0.02f, headerTop + headerH)
        val headerRadius = w * 0.022f

        // 护照抬头背板 (同色相深曜石海蓝三段渐变 + 抖动抗色带)：必须重置 color/alpha，避免继承外金边透明度
        val headerBgShader = cachedHeaderShader?.takeIf {
            cachedHeaderLeft == headerRect.left &&
                cachedHeaderTop == headerRect.top &&
                cachedHeaderRight == headerRect.right &&
                cachedHeaderBottom == headerRect.bottom
        } ?: LinearGradient(
                headerRect.left, headerRect.top, headerRect.right, headerRect.bottom,
                intArrayOf(
                    Color.parseColor("#1E283A"),
                    Color.parseColor("#161E2D"),
                    Color.parseColor("#101622"),
                ),
                null,
                Shader.TileMode.CLAMP,
            ).also {
                cachedHeaderLeft = headerRect.left
                cachedHeaderTop = headerRect.top
                cachedHeaderRight = headerRect.right
                cachedHeaderBottom = headerRect.bottom
                cachedHeaderShader = it
            }
        paint.color = Color.WHITE
        paint.alpha = 255
        paint.shader = headerBgShader
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(headerRect, headerRadius, headerRadius, paint)
        paint.shader = null

        // 抬头背板烫金发丝描边，增强精装护照封面层次
        paint.color = Color.parseColor("#4DE0A96D")
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (w * 0.0022f).coerceAtLeast(1.5f)
        canvas.drawRoundRect(headerRect, headerRadius, headerRadius, paint)

        // 烫金国徽/星系图腾
        paint.color = Color.parseColor("#E0A96D")
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f
        canvas.drawCircle(headerRect.left + w * 0.13f, headerRect.centerY(), w * 0.085f, paint)
        canvas.drawCircle(headerRect.left + w * 0.13f, headerRect.centerY(), w * 0.070f, paint)

        textPaint.color = Color.parseColor("#E0A96D")
        textPaint.textSize = w * 0.048f
        textPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("✦", headerRect.left + w * 0.13f, headerRect.centerY() + w * 0.017f, textPaint)

        // 护照标题
        val textLeft = headerRect.left + w * 0.26f
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = Color.parseColor("#F5EFE6")
        textPaint.textSize = w * 0.040f
        textPaint.isFakeBoldText = true
        canvas.drawText("READTRACE PASSPORT", textLeft, headerRect.top + headerH * 0.28f, textPaint)

        textPaint.color = Color.parseColor("#E0A96D")
        textPaint.textSize = w * 0.032f
        canvas.drawText("阅痕 · 观影与游戏护照", textLeft, headerRect.top + headerH * 0.48f, textPaint)

        // 持照人信息（提高对比度以适配深蓝背板）
        textPaint.color = Color.parseColor("#D2CBC0")
        textPaint.textSize = w * 0.023f
        textPaint.isFakeBoldText = false
        val holderInfo = "持照人: 本地访客 · ReadTrace"
        canvas.drawText(holderInfo, textLeft, headerRect.top + headerH * 0.70f, textPaint)

        val animeCount = drawItems.count { it.mediaType == MediaType.ANIME }
        val gameCount = drawItems.count { it.mediaType == MediaType.GAME }
        val visaStats = "已获签证: $animeCount 部番剧入境 · $gameCount 款游戏通关"
        canvas.drawText(visaStats, textLeft, headerRect.top + headerH * 0.88f, textPaint)

        // 3. 签证页印章网格 (Visa Stamp Grid)
        val filtered = drawItems.filter { it.mediaType == drawTab }
        val cols = 3
        val gridTop = headerRect.bottom + w * 0.04f
        val cellW = (w - pad * 2 - w * 0.04f) / cols
        val cellH = cellW * 1.54f

        filtered.forEachIndexed { idx, item ->
            val col = idx % cols
            val row = idx / cols
            val cx = pad + w * 0.02f + col * cellW + cellW * 0.5f
            val cy = gridTop + row * cellH + cellH * 0.5f

            val stampCardRect = RectF(cx - cellW * 0.47f, cy - cellH * 0.48f, cx + cellW * 0.47f, cy + cellH * 0.48f)
            if (!isExport) {
                touchTargets.add(StampTouchTarget(stampCardRect, item, idx, cx, cy, cellW * 0.45f))
            }

            drawSingleVisaStampWithCover(canvas, item, cx, cy, cellW, cellH, idx, isExport)
        }

        // 4. 绘制盖印墨迹震荡同心冲击环与放射微粒 (动态图层)
        if (!isExport && activeImpactIndex >= 0 && impactProgress in 0.001f..0.999f) {
            val shockR = impactRadius * (1.0f + impactProgress * 0.85f)
            val shockAlpha = ((1f - impactProgress) * 200).toInt()
            shockwavePaint.style = Paint.Style.STROKE
            shockwavePaint.strokeWidth = (1f - impactProgress) * 6f + 1.5f
            shockwavePaint.color = impactColor
            shockwavePaint.alpha = shockAlpha
            canvas.drawCircle(impactCx, impactCy, shockR, shockwavePaint)

            val innerR = impactRadius * (0.8f + impactProgress * 0.5f)
            val innerAlpha = ((1f - impactProgress) * 140).toInt()
            shockwavePaint.strokeWidth = 2f
            shockwavePaint.alpha = innerAlpha
            canvas.drawCircle(impactCx, impactCy, innerR, shockwavePaint)

            sparks.forEach { sp ->
                sparkPaint.style = Paint.Style.FILL
                sparkPaint.color = sp.color
                sparkPaint.alpha = (sp.alpha * 255).toInt()
                canvas.drawCircle(sp.x, sp.y, sp.radius * sp.alpha, sparkPaint)
            }
        }

        // 屏幕预览时沿圆角外沿补一圈随主题的极淡描边，让实体护照册页与底色自然衔接
        if (!isExport) {
            val edgeInset = 1f
            paint.color = com.example.readtrace.util.ThemeHelper.resolveColor(
                context,
                com.example.readtrace.R.attr.rtGlassStroke,
                Color.parseColor("#20A0B9DC"),
            )
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f
            canvas.drawRoundRect(
                edgeInset,
                edgeInset,
                w - edgeInset,
                h - edgeInset,
                pageCornerRadius,
                pageCornerRadius,
                paint,
            )
        }
    }

    private fun drawSingleVisaStampWithCover(
        canvas: Canvas,
        item: Book,
        cx: Float,
        cy: Float,
        cellW: Float,
        cellH: Float,
        index: Int,
        isExport: Boolean,
    ) {
        val color = stampColors[index % stampColors.size]

        canvas.save()

        // 弹簧回弹与按压形变
        if (!isExport && index == activeImpactIndex && impactProgress in 0.001f..0.999f) {
            val scale = if (impactProgress < 0.35f) {
                1.0f - (impactProgress / 0.35f) * 0.16f
            } else {
                val p = (impactProgress - 0.35f) / 0.65f
                0.84f + (1.12f - 0.84f) * sin(p * Math.PI.toFloat())
            }
            canvas.scale(scale, scale, cx, cy)
        }

        // 所有护照签证印章保持端正排版，不施加随机倾斜角度

        // 1. 签证戳印外卡槽 (Visa Frame)
        val cardRect = RectF(cx - cellW * 0.46f, cy - cellH * 0.48f, cx + cellW * 0.46f, cy + cellH * 0.48f)

        // 印泥卡底色 (微透羊皮印泥浅晕)
        paint.color = Color.argb(18, Color.red(color), Color.green(color), Color.blue(color))
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(cardRect, 12f, 12f, paint)

        // 外圈实线印泥轮廓
        paint.color = color
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.0f
        canvas.drawRoundRect(cardRect, 12f, 12f, paint)

        // 内圈虚线防伪边
        val innerMargin = cellW * 0.04f
        val innerRect = RectF(cardRect.left + innerMargin, cardRect.top + innerMargin, cardRect.right - innerMargin, cardRect.bottom - innerMargin)
        paint.strokeWidth = 1.0f
        paint.pathEffect = DashPathEffect(floatArrayOf(5f, 3.5f), 0f)
        canvas.drawRoundRect(innerRect, 9f, 9f, paint)
        paint.pathEffect = null

        // 2. 顶部印泥标志 (Header Seal)
        // 原来带 emoji（🌸 IMMIGRATION / 🎮 PLATINUM），每张卡重复一遍，纯粹是视觉噪音；
        // 现在缩成低对比的小字，让位给封面与书名
        val isGame = item.mediaType == MediaType.GAME
        textPaint.color = Color.argb(120, Color.red(color), Color.green(color), Color.blue(color))
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = cellW * 0.078f
        textPaint.isFakeBoldText = true
        val topBadge = if (isGame) "PLATINUM" else "IMMIGRATION"
        canvas.drawText(topBadge, cx, cardRect.top + cellW * 0.15f, textPaint)

        // 3. 上方真实封面微缩海报 (Cover Artwork Thumbnail - 核心满足用户诉求)
        val coverW = cellW * 0.68f
        val coverH = coverW * 1.36f
        val coverLeft = cx - coverW * 0.5f
        val coverTop = cardRect.top + cellW * 0.20f
        val coverRect = RectF(coverLeft, coverTop, coverLeft + coverW, coverTop + coverH)

        val bmp = coverBitmaps.get(item.coverUrl.orEmpty().trim())
        if (bmp != null && !bmp.isRecycled) {
            canvas.save()
            val coverClip = Path().apply {
                addRoundRect(coverRect, 7f, 7f, Path.Direction.CW)
            }
            canvas.clipPath(coverClip)

            val bmpW = bmp.width.toFloat()
            val bmpH = bmp.height.toFloat()
            val targetRatio = coverW / coverH
            val bmpRatio = bmpW / bmpH

            val srcRect = if (bmpRatio > targetRatio) {
                val cropW = bmpH * targetRatio
                val left = (bmpW - cropW) * 0.5f
                Rect(left.toInt(), 0, (left + cropW).toInt(), bmpH.toInt())
            } else {
                val cropH = bmpW / targetRatio
                val top = (bmpH - cropH) * 0.5f
                Rect(0, top.toInt(), bmpW.toInt(), (top + cropH).toInt())
            }
            canvas.drawBitmap(bmp, srcRect, coverRect, bitmapPaint)
            canvas.restore()
        } else {
            // 优雅占位
            paint.color = Color.argb(40, Color.red(color), Color.green(color), Color.blue(color))
            paint.style = Paint.Style.FILL
            canvas.drawRoundRect(coverRect, 7f, 7f, paint)

            textPaint.textSize = coverH * 0.32f
            textPaint.color = color
            // 无封面时用书名首字兜底，替代原来的 emoji 占位
            canvas.drawText(item.title.take(1), coverRect.centerX(), coverRect.centerY() + coverH * 0.10f, textPaint)
        }

        // 封面边缘微光边框与右下角戳印徽章
        paint.color = Color.argb(160, Color.red(color), Color.green(color), Color.blue(color))
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f
        canvas.drawRoundRect(coverRect, 7f, 7f, paint)

        // 4. 下方文字：作品标题 (Title Below Cover)
        val titleY = coverRect.bottom + cellW * 0.14f
        textPaint.color = color
        textPaint.isFakeBoldText = true
        // 字号自适应：卡片宽度固定，字号固定时只能放下 7 个字，
        // 「进击的巨人 最终季」这类长标题永远被截成「进击的巨人 第…」，分不清是哪一季。
        // 这里让长标题自动缩小字号，短标题保持大字，优先保证完整性。
        val titleMaxWidth = cellW * 0.88f
        var titleSize = cellW * 0.12f
        val minTitleSize = cellW * 0.075f
        textPaint.textSize = titleSize
        while (titleSize > minTitleSize && textPaint.measureText(item.title) > titleMaxWidth) {
            titleSize -= 0.5f
            textPaint.textSize = titleSize
        }
        val cleanTitle = TextUtils.ellipsize(
            item.title,
            textPaint,
            titleMaxWidth,
            TextUtils.TruncateAt.END,
        ).toString()
        canvas.drawText(cleanTitle, cx, titleY, textPaint)

        // 5. 最底部：年份与审核通过签注 (Year & Approval Date)
        val yearRegex = Regex("""\b(19\d{2}|20\d{2}|21\d{2})\b""")
        val year = item.tags.mapNotNull { yearRegex.find(it)?.groupValues?.get(1) }.firstOrNull()
            ?: yearRegex.find(item.startDate.orEmpty())?.groupValues?.get(1)
            ?: yearRegex.find(item.finishDate.orEmpty())?.groupValues?.get(1)
        val dateY = titleY + cellW * 0.11f
        textPaint.color = Color.argb(200, Color.red(color), Color.green(color), Color.blue(color))
        textPaint.textSize = cellW * 0.088f
        textPaint.isFakeBoldText = false
        // 没有年份就不画这一行，避免出现无意义的「年代 · APPROVED」
        if (year != null) {
            val approvalText = if (isGame) "$year · 100% CLEAR" else "$year · APPROVED"
            canvas.drawText(approvalText, cx, dateY, textPaint)
        }

        canvas.restore()
    }

    fun exportUltraHdPassportBitmap(
        snapshotItems: List<Book> = items,
        snapshotTab: MediaType = currentTab,
    ): Bitmap {
        val targetW = 1080
        val filtered = snapshotItems.filter { it.mediaType == snapshotTab }
        val cols = 3
        val rows = (filtered.size + cols - 1) / cols
        val pad = targetW * 0.04f
        val cellW = (targetW - pad * 2 - targetW * 0.04f) / cols
        val cellH = cellW * 1.54f
        val headerH = targetW * 0.44f
        val rawH = (headerH + rows * cellH + targetW * 0.12f).toInt().coerceAtLeast(1080)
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
