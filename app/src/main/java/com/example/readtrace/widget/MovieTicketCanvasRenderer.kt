package com.example.readtrace.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import com.example.readtrace.model.Book
import com.example.readtrace.widget.MovieTicketPosterView.TicketTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sin

/**
 * 竖向复古电影票根 Canvas 渲染器（自 MovieTicketPosterView 抽出）。
 *
 * 每个渲染实例持有独立的 Paint / Path / RectF 状态，既服务屏显 `onDraw`，
 * 也可在后台导出线程中独立实例化实现零竞争离屏渲染。
 */
internal class MovieTicketCanvasRenderer {

    class FissionSpark(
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
            vx *= 0.92f
            vy *= 0.92f
            alpha = (alpha - 1.5f * dt).coerceAtLeast(0f)
        }
    }

    /** 票根几何：left/top/right/bottom 为外框，splitY 为主票与副券的横向撕线 */
    class TicketBox(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val splitY: Float,
        val cornerRadius: Float,
        val notchRadius: Float,
    ) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
        val stubHeight: Float get() = bottom - splitY
    }

    data class ExportSnapshot(
        val movie: Book?,
        val coverBitmap: Bitmap?,
        val theme: TicketTheme,
        val isTorn: Boolean,
    )

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val fissionPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        isDither = true
    }

    fun computeTicketBox(w: Float, h: Float): TicketBox {
        val pad = w * PADDING_RATIO
        val availW = w - pad * 2
        val availH = h - pad * 2

        var tw = availW
        var th = tw * TICKET_ASPECT
        if (th > availH) {
            th = availH
            tw = th / TICKET_ASPECT
        }

        val left = (w - tw) * 0.5f
        val top = (h - th) * 0.5f
        return TicketBox(
            left = left,
            top = top,
            right = left + tw,
            bottom = top + th,
            splitY = top + th * MAIN_RATIO,
            cornerRadius = tw * 0.045f,
            notchRadius = tw * 0.055f,
        )
    }

    fun drawTicket(
        canvas: Canvas,
        w: Float,
        h: Float,
        movie: Book?,
        coverBitmap: Bitmap?,
        theme: TicketTheme,
        effectiveTear: Float,
        fissionSparks: List<FissionSpark>,
        isExport: Boolean = false,
    ) {
        // 1. 仅高清导出时绘制影院暗房底；屏显透明透出柔焦电影氛围底图
        if (isExport) {
            val bgShader = LinearGradient(0f, 0f, w, h, theme.bgColors, null, Shader.TileMode.CLAMP)
            paint.shader = bgShader
            paint.style = Paint.Style.FILL
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.shader = null
        }

        val movieItem = movie ?: return
        val box = computeTicketBox(w, h)

        if (effectiveTear <= 0.001f) {
            drawIntactTicket(canvas, movieItem, coverBitmap, theme, box)
        } else {
            drawTornTicketFission(canvas, movieItem, coverBitmap, theme, box, effectiveTear, fissionSparks, isExport)
        }
    }

    fun createExportBitmap(snapshot: ExportSnapshot, exportTorn: Boolean): Bitmap {
        val bmp = Bitmap.createBitmap(EXPORT_WIDTH, EXPORT_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawTicket(
            canvas = canvas,
            w = EXPORT_WIDTH.toFloat(),
            h = EXPORT_HEIGHT.toFloat(),
            movie = snapshot.movie,
            coverBitmap = snapshot.coverBitmap?.takeUnless { it.isRecycled },
            theme = snapshot.theme,
            effectiveTear = if (exportTorn) 1.0f else 0.0f,
            fissionSparks = emptyList(),
            isExport = true,
        )
        return bmp
    }

    // ------------------------------------------------------------------ 路径构建

    private fun buildIntactOutline(box: TicketBox): Path {
        val cr = box.cornerRadius
        val nr = box.notchRadius
        return Path().apply {
            moveTo(box.left + cr, box.top)
            lineTo(box.right - cr, box.top)
            arcTo(box.right - cr * 2, box.top, box.right, box.top + cr * 2, 270f, 90f, false)
            lineTo(box.right, box.splitY - nr)
            arcTo(box.right - nr, box.splitY - nr, box.right + nr, box.splitY + nr, 270f, -180f, false)
            lineTo(box.right, box.bottom - cr)
            arcTo(box.right - cr * 2, box.bottom - cr * 2, box.right, box.bottom, 0f, 90f, false)
            lineTo(box.left + cr, box.bottom)
            arcTo(box.left, box.bottom - cr * 2, box.left + cr * 2, box.bottom, 90f, 90f, false)
            lineTo(box.left, box.splitY + nr)
            arcTo(box.left - nr, box.splitY - nr, box.left + nr, box.splitY + nr, 90f, -180f, false)
            lineTo(box.left, box.top + cr)
            arcTo(box.left, box.top, box.left + cr * 2, box.top + cr * 2, 180f, 90f, false)
            close()
        }
    }

    private fun buildTornMainPath(box: TicketBox): Path {
        val cr = box.cornerRadius
        val nr = box.notchRadius
        return Path().apply {
            moveTo(box.left + cr, box.top)
            lineTo(box.right - cr, box.top)
            arcTo(box.right - cr * 2, box.top, box.right, box.top + cr * 2, 270f, 90f, false)
            lineTo(box.right, box.splitY - nr)
            arcTo(box.right - nr, box.splitY - nr, box.right + nr, box.splitY + nr, 270f, -90f, false)
            appendTearZigzag(box, rightToLeft = true)
            arcTo(box.left - nr, box.splitY - nr, box.left + nr, box.splitY + nr, 0f, -90f, false)
            lineTo(box.left, box.top + cr)
            arcTo(box.left, box.top, box.left + cr * 2, box.top + cr * 2, 180f, 90f, false)
            close()
        }
    }

    private fun buildTornStubPath(box: TicketBox): Path {
        val cr = box.cornerRadius
        val nr = box.notchRadius
        return Path().apply {
            moveTo(box.left, box.splitY + nr)
            arcTo(box.left - nr, box.splitY - nr, box.left + nr, box.splitY + nr, 90f, -90f, false)
            appendTearZigzag(box, rightToLeft = false)
            arcTo(box.right - nr, box.splitY - nr, box.right + nr, box.splitY + nr, 180f, -90f, false)
            lineTo(box.right, box.bottom - cr)
            arcTo(box.right - cr * 2, box.bottom - cr * 2, box.right, box.bottom, 0f, 90f, false)
            lineTo(box.left + cr, box.bottom)
            arcTo(box.left, box.bottom - cr * 2, box.left + cr * 2, box.bottom, 90f, 90f, false)
            close()
        }
    }

    /** 沿撕线生成程序化锯齿；两半使用同一组 y 值，保证撕开后边缘严丝合缝 */
    private fun Path.appendTearZigzag(box: TicketBox, rightToLeft: Boolean) {
        val nr = box.notchRadius
        val amp = box.height * 0.006f
        val segments = 24
        val startX = if (rightToLeft) box.right - nr else box.left + nr
        val endX = if (rightToLeft) box.left + nr else box.right - nr
        val stepX = (endX - startX) / segments
        for (i in 1..segments) {
            val x = startX + i * stepX
            val y = if (i == segments) box.splitY else box.splitY + (if (i % 2 == 1) amp else -amp)
            lineTo(x, y)
        }
    }

    // ------------------------------------------------------------------ 完整票根

    private fun drawIntactTicket(
        canvas: Canvas,
        movieItem: Book,
        coverBitmap: Bitmap?,
        theme: TicketTheme,
        box: TicketBox,
    ) {
        val outline = buildIntactOutline(box)

        paint.color = theme.borderGlowColor
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        canvas.drawPath(outline, paint)

        paint.color = theme.ticketBgColor
        paint.style = Paint.Style.FILL
        canvas.drawPath(outline, paint)

        canvas.save()
        canvas.clipPath(outline)
        val stubRect = RectF(box.left - 1f, box.splitY, box.right + 1f, box.bottom + 1f)
        paint.color = theme.stubBgColor
        paint.style = Paint.Style.FILL
        canvas.drawRect(stubRect, paint)
        canvas.restore()

        // 横向撕线虚线
        paint.color = theme.perforationColor
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.5f
        paint.pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
        canvas.drawLine(box.left + box.notchRadius, box.splitY, box.right - box.notchRadius, box.splitY, paint)
        paint.pathEffect = null

        drawMainTicketContent(canvas, movieItem, coverBitmap, theme, box)
        drawStubTicketContent(canvas, movieItem, theme, box)
    }

    // ------------------------------------------------------------------ 撕票裂变

    private fun drawTornTicketFission(
        canvas: Canvas,
        movieItem: Book,
        coverBitmap: Bitmap?,
        theme: TicketTheme,
        box: TicketBox,
        tear: Float,
        fissionSparks: List<FissionSpark>,
        isExport: Boolean,
    ) {
        // A. 上半主票
        val mainPath = buildTornMainPath(box)
        paint.color = theme.borderGlowColor
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        canvas.drawPath(mainPath, paint)

        paint.color = theme.ticketBgColor
        paint.style = Paint.Style.FILL
        canvas.drawPath(mainPath, paint)

        drawMainTicketContent(canvas, movieItem, coverBitmap, theme, box)

        // B. 下半副券（物理脱落：右下位移 + 轻微偏转）
        val stubDx = tear * box.width * 0.045f
        val stubDy = tear * box.height * 0.055f
        val stubRot = -tear * 2.6f

        canvas.save()
        val pivotX = box.left + box.width * 0.5f
        val pivotY = box.splitY + box.stubHeight * 0.5f
        canvas.translate(stubDx, stubDy)
        canvas.rotate(stubRot, pivotX, pivotY)

        val stubPath = buildTornStubPath(box)
        paint.color = theme.borderGlowColor
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        canvas.drawPath(stubPath, paint)

        paint.color = theme.stubBgColor
        paint.style = Paint.Style.FILL
        canvas.drawPath(stubPath, paint)

        drawStubTicketContent(canvas, movieItem, theme, box)
        canvas.restore()

        // C. 中缝裂变流光与自发光粒子
        if (!isExport && tear in 0.01f..0.999f) {
            val beamAlpha = (sin(tear * Math.PI.toFloat()) * 230).toInt()
            fissionPaint.color = theme.accentColor
            fissionPaint.alpha = beamAlpha
            fissionPaint.strokeWidth = 3.5f
            fissionPaint.style = Paint.Style.STROKE
            val beamY = box.splitY + stubDy * 0.35f
            canvas.drawLine(box.left + box.notchRadius, beamY, box.right - box.notchRadius, beamY, fissionPaint)

            fissionSparks.forEach { sp ->
                fissionPaint.style = Paint.Style.FILL
                fissionPaint.color = sp.color
                fissionPaint.alpha = (sp.alpha * 255).toInt()
                canvas.drawCircle(sp.x, sp.y, sp.radius * sp.alpha, fissionPaint)
            }
        }
    }

    // ------------------------------------------------------------------ 主票内容

    private fun drawMainTicketContent(
        canvas: Canvas,
        movie: Book,
        coverBitmap: Bitmap?,
        theme: TicketTheme,
        box: TicketBox,
    ) {
        val w = box.width
        val mainH = box.splitY - box.top
        val pad = w * 0.07f
        val unit = w // 所有字号以票面宽度为基准，保证导出与屏幕一致

        // A. 影院放映头
        textPaint.textAlign = Paint.Align.LEFT
        val headerY = box.top + mainH * 0.055f
        textPaint.color = theme.accentColor
        textPaint.textSize = unit * 0.038f
        textPaint.isFakeBoldText = true
        canvas.drawText("READTRACE CINEMA", box.left + pad, headerY, textPaint)

        textPaint.color = theme.subTextColor
        textPaint.textSize = unit * 0.032f
        textPaint.isFakeBoldText = false
        val seat = "DOLBY ATMOS · 4K"
        canvas.drawText(seat, box.right - pad - textPaint.measureText(seat), headerY, textPaint)

        val lineY = headerY + mainH * 0.022f
        paint.color = theme.perforationColor
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f
        canvas.drawLine(box.left + pad, lineY, box.right - pad, lineY, paint)

        // B. 文本区预留高度（标题 + 元信息 + 金句）
        val titleSize = unit * 0.072f
        val metaSize = unit * 0.034f
        val textBlockH = titleSize * 1.5f + metaSize * 2.2f + unit * 0.12f

        // C. 2:3 剧照（居中，占据主票视觉主体）
        val posterTop = lineY + mainH * 0.045f
        val posterMaxH = (box.splitY - pad * 0.8f - textBlockH - posterTop).coerceAtLeast(unit * 0.3f)
        var posterH = posterMaxH
        var posterW = posterH / 1.45f
        if (posterW > w - pad * 2) {
            posterW = w - pad * 2
            posterH = posterW * 1.45f
        }
        val posterLeft = box.left + (w - posterW) * 0.5f
        val posterRect = RectF(posterLeft, posterTop, posterLeft + posterW, posterTop + posterH)
        drawPoster(canvas, coverBitmap, theme, posterRect)

        // D. 片名（居中大字，单行省略而非硬截断）
        val centerX = box.left + w * 0.5f
        val titleY = posterRect.bottom + titleSize * 1.2f
        textPaint.color = theme.textColor
        textPaint.textSize = titleSize
        textPaint.isFakeBoldText = true
        textPaint.textAlign = Paint.Align.CENTER
        val titleText = TextUtils.ellipsize(movie.title, textPaint, w - pad * 2, TextUtils.TruncateAt.END).toString()
        canvas.drawText(titleText, centerX, titleY, textPaint)

        // E. 元信息：导演 · 类型 · 评分
        val metaY = titleY + metaSize * 1.9f
        textPaint.textSize = metaSize
        textPaint.isFakeBoldText = false
        textPaint.color = theme.subTextColor
        val director = movie.author?.takeIf { it.isNotBlank() } ?: "经典名导"
        val category = movie.category?.takeIf { it.isNotBlank() }
        val rating = movie.rating?.div(2.0) ?: 4.0
        val metaText = buildString {
            append("导演 ").append(director)
            category?.let { append(" · ").append(it) }
            append(" · ★").append(String.format(Locale.US, "%.1f", rating))
        }
        val metaFit = TextUtils.ellipsize(metaText, textPaint, w - pad * 2, TextUtils.TruncateAt.END).toString()
        canvas.drawText(metaFit, centerX, metaY, textPaint)

        // F. 底部金句（底对齐，自动折行，最多三行）
        val quote = movie.shortComment?.takeIf { it.isNotBlank() }
            ?: "有些鸟儿是关不住的，它们的每一片羽毛都闪耀着自由的光辉。"
        val quoteText = "“$quote”"
        textPaint.color = theme.textColor
        textPaint.textSize = unit * 0.032f
        // StaticLayout 自行按 setAlignment 计算行偏移，画笔必须回到 LEFT
        val quotePaint = TextPaint(textPaint).apply { textAlign = Paint.Align.LEFT }
        val quoteLayout = StaticLayout.Builder
            .obtain(quoteText, 0, quoteText.length, quotePaint, (w - pad * 2).toInt())
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(3)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()

        val quoteBottom = box.splitY - pad * 0.7f
        val quoteTop = quoteBottom - quoteLayout.height
        if (quoteTop > metaY + metaSize * 0.8f) {
            canvas.save()
            canvas.translate(box.left + pad, quoteTop)
            quoteLayout.draw(canvas)
            canvas.restore()
        }

        textPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawPoster(canvas: Canvas, bmp: Bitmap?, theme: TicketTheme, rect: RectF) {
        val rx = rect.width() * 0.035f
        val ry = rect.height() * 0.025f

        if (bmp != null && !bmp.isRecycled) {
            canvas.save()
            canvas.clipPath(Path().apply { addRoundRect(rect, rx, ry, Path.Direction.CW) })

            val bmpW = bmp.width.toFloat()
            val bmpH = bmp.height.toFloat()
            val targetRatio = rect.width() / rect.height()
            val bmpRatio = bmpW / bmpH
            val srcRect = if (bmpRatio > targetRatio) {
                val cropW = bmpH * targetRatio
                val l = (bmpW - cropW) * 0.5f
                Rect(l.toInt(), 0, (l + cropW).toInt(), bmpH.toInt())
            } else {
                val cropH = bmpW / targetRatio
                // 竖向海报优先保留上部（片名与主体通常在上三分之一）
                val t = (bmpH - cropH) * 0.28f
                Rect(0, t.toInt(), bmpW.toInt(), (t + cropH).toInt())
            }
            canvas.drawBitmap(bmp, srcRect, rect, bitmapPaint)
            canvas.restore()
        } else {
            paint.color = theme.stubBgColor
            paint.style = Paint.Style.FILL
            canvas.drawRoundRect(rect, rx, ry, paint)

            textPaint.color = theme.subTextColor
            textPaint.textSize = rect.width() * 0.16f
            textPaint.textAlign = Paint.Align.CENTER
            canvas.drawText("影", rect.centerX(), rect.centerY() + rect.width() * 0.06f, textPaint)
            textPaint.textAlign = Paint.Align.LEFT
        }

        paint.color = theme.accentColor
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f
        canvas.drawRoundRect(rect, rx, ry, paint)
    }

    // ------------------------------------------------------------------ 副券内容

    private fun drawStubTicketContent(canvas: Canvas, movie: Book, theme: TicketTheme, box: TicketBox) {
        val w = box.width
        val h = box.stubHeight
        val pad = w * 0.06f
        val top = box.splitY

        // 左列：ADMIT ONE 纪念印章 + 片名 + 日期 + 编码
        val stampW = w * 0.42f
        val stampH = h * 0.26f
        val stampRect = RectF(box.left + pad, top + h * 0.12f, box.left + pad + stampW, top + h * 0.12f + stampH)

        paint.color = theme.accentColor
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.5f
        canvas.drawRoundRect(stampRect, 8f, 8f, paint)

        textPaint.color = theme.accentColor
        textPaint.textSize = stampH * 0.40f
        textPaint.isFakeBoldText = true
        textPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("ADMIT ONE", stampRect.centerX(), stampRect.centerY() + stampH * 0.14f, textPaint)

        textPaint.color = theme.textColor
        textPaint.textSize = h * 0.115f
        val shortTitle = TextUtils.ellipsize(movie.title, textPaint, stampW, TextUtils.TruncateAt.END).toString()
        canvas.drawText("《$shortTitle》", stampRect.centerX(), top + h * 0.52f, textPaint)

        textPaint.color = theme.subTextColor
        textPaint.textSize = h * 0.09f
        textPaint.isFakeBoldText = false
        val curDate = SimpleDateFormat("yyyy.MM.dd", Locale.getDefault()).format(Date())
        canvas.drawText(curDate, stampRect.centerX(), top + h * 0.70f, textPaint)
        val movieCode = "NO." + (1000 + (movie.id % 9000)) + "-RT"
        canvas.drawText(movieCode, stampRect.centerX(), top + h * 0.86f, textPaint)

        // 右列：防伪条形码
        val barcodeW = w * 0.38f
        val barcodeH = h * 0.34f
        val barcodeLeft = box.right - pad - barcodeW
        drawBarcode(canvas, barcodeLeft, top + h * 0.22f, barcodeW, barcodeH, movie, theme)

        textPaint.color = theme.subTextColor
        textPaint.textSize = h * 0.075f
        canvas.drawText("READTRACE VERIFIED", barcodeLeft + barcodeW * 0.5f, top + h * 0.72f, textPaint)
        textPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawBarcode(
        canvas: Canvas,
        left: Float,
        top: Float,
        w: Float,
        h: Float,
        movie: Book,
        theme: TicketTheme,
    ) {
        paint.color = theme.textColor
        paint.style = Paint.Style.FILL

        val barCount = 30
        val gap = w / barCount
        val hash = movie.title.hashCode()

        for (i in 0 until barCount) {
            val isThick = ((hash shr (i % 16)) and 1) == 1
            val bw = if (isThick) gap * 0.68f else gap * 0.32f
            val bx = left + i * gap
            canvas.drawRect(bx, top, bx + bw, top + h, paint)
        }
    }

    companion object {
        /** 票根高宽比（竖向票根，接近真实入场券 1:2.2） */
        internal const val TICKET_ASPECT = 2.2f
        /** 票根相对视图宽度两侧的留白比例 */
        internal const val PADDING_RATIO = 0.05f
        /** 主票占票根总高度的比例，其余为副券 */
        private const val MAIN_RATIO = 0.78f

        private const val EXPORT_WIDTH = 1080
        private const val EXPORT_HEIGHT = 2376
    }
}
