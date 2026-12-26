package com.example.readtrace.widget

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
import androidx.core.graphics.ColorUtils
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookMindprint
import com.example.readtrace.model.BookStatus
import com.example.readtrace.widget.GameCartridgePosterView.CartridgeTheme
import com.example.readtrace.widget.GameCartridgePosterView.TextureKind
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 典藏实体游戏卡带 Canvas 渲染器（自 GameCartridgePosterView 抽出）。
 *
 * 复用全套 Paint / Path / RectF / Matrix / BitmapShader 缓存以维持 `onDraw` 零分配；
 * 同时为屏显与单/双面高清导出提供统一卡面绘制路径。
 */
internal class GameCartridgeCanvasRenderer {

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

    private fun getTextureShader(kind: TextureKind): BitmapShader =
        textureShaders.getOrPut(kind) { GameCartridgeTextureCache.createShader(kind) }

    // ------------------------------------------------------------------
    // 轮廓与阴影
    // ------------------------------------------------------------------

    fun buildCartridgePath(path: Path, r: RectF, isBack: Boolean) {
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

    fun drawDropShadow(canvas: Canvas, cardRect: RectF, isBack: Boolean) {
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
    // 统一卡面绘制（供屏显与单/双面高清导出复用）
    // ------------------------------------------------------------------

    fun drawCartridgeFace(
        canvas: Canvas,
        cardRect: RectF,
        game: Book,
        mindprint: BookMindprint?,
        coverBitmap: Bitmap?,
        theme: CartridgeTheme,
        isBack: Boolean,
        outCoverRect: RectF?,
        coverFocalX: Float,
        coverFocalY: Float,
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
        drawSideGripRibs(canvas, cardRect, theme)

        // 5. 顶部压印铭文槽
        drawTopMoldedHeader(canvas, cardRect, game, theme, isBack, s)

        // 6. 主内容区（正面贴纸 / 背面档案）
        if (!isBack) {
            drawFrontSticker(canvas, cardRect, game, coverBitmap, theme, outCoverRect, coverFocalX, coverFocalY, s)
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
            "ARCHIVE · ${GameCartridgePosterView.resolveSerialCode(game.id)}"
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
        outCoverRect: RectF?,
        coverFocalX: Float,
        coverFocalY: Float,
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

        outCoverRect?.set(stickerRect)

        // 外壳凹槽阴影（左上压暗 + 右下高光唇边）
        scratchRect.set(
            stickerRect.left - 1.5f * s,
            stickerRect.top - 1.5f * s,
            stickerRect.right + 1.5f * s,
            stickerRect.bottom + 1.5f * s,
        )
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
            outCoverRect?.set(artRect)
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
        val authorText = GameCartridgePosterView.resolveAuthorLabel(game.author)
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
            val ratingText = "★ ${GameCartridgePosterView.formatOneDecimal(realRating)}"
            textPaint.color = theme.starColor
            textPaint.typeface = sansBoldTypeface
            textPaint.textSize = (10.2f * s).coerceAtLeast(8f)
            canvas.drawText(ratingText, badgeRect.right + 7f * s, badgeBase + 0.3f * s, textPaint)
        }

        // 右侧卡带编号（提高不透明度保证可读性）
        val serial = GameCartridgePosterView.resolveSerialCode(game.id)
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
        scratchRect.set(
            plateRect.left - 1.5f * s,
            plateRect.top - 1.5f * s,
            plateRect.right + 1.5f * s,
            plateRect.bottom + 1.5f * s,
        )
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
            canvas.drawText("均分 ${GameCartridgePosterView.formatOneDecimal(mindprint.averageScore())}", innerR, headerBase, textPaint)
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
        val tagStripText = if (isTall) GameCartridgePosterView.resolveCategoryTagsLine(game) else ""
        val metaTop = plateRect.bottom - 68f * s
        val commentBottom = if (tagStripText.isNotEmpty()) metaTop - 26f * s else metaTop - 8f * s
        val quoteRaw = GameCartridgePosterView.resolveCommentText(game)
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
                append(GameCartridgePosterView.formatOneDecimal(it))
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
        canvas.drawText(GameCartridgePosterView.resolveDisplayDate(game), innerR, colValueBase, textPaint)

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
        canvas.drawText(GameCartridgePosterView.resolveSerialCode(game.id), innerR, barTop + 9f * s, textPaint)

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
            canvas.drawText(GameCartridgePosterView.GAME_AXIS_LABELS[i], lx, ly + yBias, textPaint)

            if (scores != null) {
                textPaint.typeface = monoTypeface
                textPaint.textSize = (8.4f * s).coerceAtLeast(6.8f)
                textPaint.color = theme.backAccentColor
                canvas.drawText(
                    GameCartridgePosterView.formatOneDecimal(scores[i].toDouble()),
                    lx,
                    ly + yBias + 10.0f * s,
                    textPaint,
                )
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

    fun createExportBitmap(
        game: Book?,
        mindprint: BookMindprint?,
        coverBitmap: Bitmap?,
        theme: CartridgeTheme,
        isShowingBack: Boolean,
        dualSide: Boolean,
        studioAccentColor: Int,
        coverFocalX: Float,
        coverFocalY: Float,
    ): Bitmap {
        if (dualSide) {
            val outW = 2040
            val outH = 1480
            val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawStudioBackdrop(canvas, outW.toFloat(), outH.toFloat(), studioAccentColor)

            if (game != null) {
                val padX = 88f
                val gap = 76f
                val cardW = (outW - padX * 2f - gap) * 0.5f
                val cardH = cardW / GameCartridgePosterView.CARTRIDGE_ASPECT
                val cardTop = 98f
                val frontRect = RectF(padX, cardTop, padX + cardW, cardTop + cardH)
                val backRect = RectF(padX + cardW + gap, cardTop, outW - padX, cardTop + cardH)

                drawDropShadow(canvas, frontRect, isBack = false)
                drawCartridgeFace(
                    canvas = canvas,
                    cardRect = frontRect,
                    game = game,
                    mindprint = mindprint,
                    coverBitmap = coverBitmap,
                    theme = theme,
                    isBack = false,
                    outCoverRect = null,
                    coverFocalX = coverFocalX,
                    coverFocalY = coverFocalY,
                    pitch = -0.18f,
                    roll = 0.22f,
                )

                drawDropShadow(canvas, backRect, isBack = true)
                drawCartridgeFace(
                    canvas = canvas,
                    cardRect = backRect,
                    game = game,
                    mindprint = mindprint,
                    coverBitmap = null,
                    theme = theme,
                    isBack = true,
                    outCoverRect = null,
                    coverFocalX = coverFocalX,
                    coverFocalY = coverFocalY,
                    pitch = -0.18f,
                    roll = -0.22f,
                )

                drawExportCaption(canvas, outW * 0.5f, outH - 58f, game, theme)
            }
            return bmp
        } else {
            // 单面导出采用 9:16 手机壁纸比例（1080×1920）
            val outW = 1080
            val outH = 1920
            val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawStudioBackdrop(canvas, outW.toFloat(), outH.toFloat(), studioAccentColor)

            if (game != null) {
                val cardW = 948f
                val cardH = 1712f
                val left = (outW - cardW) * 0.5f
                val top = 74f
                val cardRect = RectF(left, top, left + cardW, top + cardH)

                drawDropShadow(canvas, cardRect, isBack = isShowingBack)
                drawCartridgeFace(
                    canvas = canvas,
                    cardRect = cardRect,
                    game = game,
                    mindprint = mindprint,
                    coverBitmap = if (isShowingBack) null else coverBitmap,
                    theme = theme,
                    isBack = isShowingBack,
                    outCoverRect = null,
                    coverFocalX = coverFocalX,
                    coverFocalY = coverFocalY,
                    pitch = -0.16f,
                    roll = 0.20f,
                )
                drawExportCaption(canvas, outW * 0.5f, outH - 58f, game, theme)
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
        val caption = "《${game.title}》 · ${GameCartridgePosterView.resolveSerialCode(game.id)} · ${theme.displayName}典藏卡带 · 阅痕 ReadTrace"
        textPaint.reset()
        textPaint.isAntiAlias = true
        textPaint.typeface = sansMediumTypeface
        textPaint.textSize = 26f
        textPaint.letterSpacing = 0.06f
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = Color.argb(175, 226, 232, 240)
        canvas.drawText(caption, cx, baseline, textPaint)
    }
}
