package com.example.readtrace.widget

import android.content.Context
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
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import kotlin.math.min

/**
 * 典藏铜版画藏书票视图（按宽度比例自适应排版，全面屏与高清导出共享同一渲染管线）。
 */
class ExLibrisStampView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    enum class Theme(
        val displayName: String,
        val bgColors: IntArray,
        val borderColor: Int,
        val textPrimary: Int,
        val textSecondary: Int,
        val accentColor: Int,
    ) {
        PARCHMENT(
            displayName = "羊皮纸",
            bgColors = intArrayOf(Color.parseColor("#FCF8F0"), Color.parseColor("#EDE2C9")),
            borderColor = Color.parseColor("#7A5835"),
            textPrimary = Color.parseColor("#352418"),
            textSecondary = Color.parseColor("#7D603D"),
            accentColor = Color.parseColor("#A44A32"),
        ),
        MIDNIGHT(
            displayName = "子夜",
            bgColors = intArrayOf(Color.parseColor("#182030"), Color.parseColor("#0D121C")),
            borderColor = Color.parseColor("#B58E4F"),
            textPrimary = Color.parseColor("#F4F6FA"),
            textSecondary = Color.parseColor("#94A9C7"),
            accentColor = Color.parseColor("#D8B065"),
        ),
        WOODCUT(
            displayName = "木刻",
            bgColors = intArrayOf(Color.parseColor("#FAFAFA"), Color.parseColor("#EBEBEB")),
            borderColor = Color.parseColor("#141414"),
            textPrimary = Color.parseColor("#111111"),
            textSecondary = Color.parseColor("#545454"),
            accentColor = Color.parseColor("#8F2626"),
        ),
    }

    var currentTheme: Theme = Theme.PARCHMENT
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    var bookTitle: String = "小王子"
        set(value) {
            field = value
            invalidate()
        }

    var authorName: String = "安托万·德·圣-埃克苏佩里"
        set(value) {
            field = value
            invalidate()
        }

    var serialNumber: String = "#EXL-0042 // READTRACE"
        set(value) {
            field = value
            invalidate()
        }

    var quoteText: String = "真正重要的东西，用肉眼是看不见的。"
        set(value) {
            field = value
            invalidate()
        }

    var coverBitmap: Bitmap? = null
        set(value) {
            field = value
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val staticPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { isDither = true }

    private val cardRect = RectF()
    private val outerBorderRect = RectF()
    private val innerBorderRect = RectF()
    private val artRect = RectF()
    private val srcArtRect = Rect()
    private val artClipPath = Path()
    private val dashCache = mutableMapOf<Int, DashPathEffect>()

    init {
        setWillNotDraw(false)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        drawStamp(canvas, w, h, drawBackgroundFill = false)
    }

    private fun drawStamp(canvas: Canvas, w: Float, h: Float, drawBackgroundFill: Boolean) {
        if (drawBackgroundFill) {
            paint.reset()
            paint.isAntiAlias = true
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            paint.alpha = 255
            paint.shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(
                    ColorUtils.blendARGB(Color.parseColor("#111318"), currentTheme.accentColor, 0.14f),
                    ColorUtils.blendARGB(Color.parseColor("#0A0C10"), currentTheme.accentColor, 0.08f),
                ),
                null,
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.shader = null
        }

        val padH = w * 0.018f
        val padTop = w * 0.014f
        val padBottom = w * 0.024f
        val cardW = (w - padH * 2f).coerceAtLeast(1f)
        val cardH = (h - padTop - padBottom).coerceAtLeast(1f)
        cardRect.set(padH, padTop, padH + cardW, padTop + cardH)
        val corner = cardW * 0.044f

        // 柔和分层投影
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        for (i in 3 downTo 1) {
            val sp = i * cardW * 0.010f
            val dy = i * cardW * 0.011f
            paint.color = Color.argb(14 + (3 - i) * 7, 0, 0, 0)
            canvas.drawRoundRect(
                cardRect.left - sp * 0.6f,
                cardRect.top + dy,
                cardRect.right + sp * 0.6f,
                cardRect.bottom + dy + sp * 0.35f,
                corner + sp * 0.4f,
                corner + sp * 0.4f,
                paint,
            )
        }

        // 底纸渐变：显式重置 color/alpha=255，防止阴影透明度泄漏到渐变（兼容真机与 Robolectric）
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        paint.alpha = 255
        paint.shader = LinearGradient(
            cardRect.left,
            cardRect.top,
            cardRect.right,
            cardRect.bottom,
            currentTheme.bgColors,
            null,
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(cardRect, corner, corner, paint)
        paint.shader = null

        // 古典双重版画框 + 四角十字菱形饰点
        drawEngravedBorders(canvas, cardRect, cardW)

        val cx = cardRect.centerX()

        // 顶部典藏抬头（按宽度比例自适应）
        val titleTopBase = cardRect.top + cardW * 0.145f
        textPaint.reset()
        textPaint.isAntiAlias = true
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = currentTheme.textPrimary
        textPaint.typeface = Typeface.SERIF
        textPaint.textSize = cardW * 0.074f
        textPaint.isFakeBoldText = true
        textPaint.letterSpacing = 0.24f
        canvas.drawText("EX · LIBRIS", cx, titleTopBase, textPaint)

        val subTopBase = titleTopBase + cardW * 0.056f
        textPaint.color = currentTheme.textSecondary
        textPaint.typeface = Typeface.MONOSPACE
        textPaint.textSize = cardW * 0.025f
        textPaint.isFakeBoldText = false
        textPaint.letterSpacing = 0.18f
        canvas.drawText("COLLECTION OF THE MINDPRINT", cx, subTopBase, textPaint)

        // 上分隔饰线
        val topRuleY = subTopBase + cardW * 0.036f
        val ruleHalfW = cardW * 0.28f
        borderPaint.reset()
        borderPaint.isAntiAlias = true
        borderPaint.style = Paint.Style.STROKE
        borderPaint.strokeWidth = cardW * 0.0028f
        borderPaint.color = ColorUtils.setAlphaComponent(currentTheme.borderColor, 130)
        canvas.drawLine(cx - ruleHalfW, topRuleY, cx + ruleHalfW, topRuleY, borderPaint)

        // 底部固定锚点：序列号 → 金句 → 作者 → 书名
        val serialBase = cardRect.bottom - cardW * 0.095f
        textPaint.color = currentTheme.textSecondary
        textPaint.typeface = Typeface.MONOSPACE
        textPaint.textSize = cardW * 0.024f
        textPaint.letterSpacing = 0.12f
        canvas.drawText(serialNumber, cx, serialBase, textPaint)

        val innerTextW = (cardW * 0.74f).toInt().coerceAtLeast(60)
        val cleanQuote = quoteText.trim().ifBlank { "真正重要的东西，用肉眼是看不见的。" }
        val formattedQuote = if (cleanQuote.startsWith("“") || cleanQuote.startsWith("\"")) cleanQuote else "“$cleanQuote”"
        staticPaint.reset()
        staticPaint.isAntiAlias = true
        staticPaint.typeface = Typeface.SERIF
        staticPaint.color = currentTheme.textPrimary
        staticPaint.textSize = cardW * 0.036f
        val quoteLayout = StaticLayout.Builder.obtain(formattedQuote, 0, formattedQuote.length, staticPaint, innerTextW)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(4)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setLineSpacing(0f, 1.38f)
            .build()

        val quoteBottom = serialBase - cardW * 0.068f
        val quoteTop = quoteBottom - quoteLayout.height
        canvas.save()
        canvas.translate(cx - innerTextW * 0.5f, quoteTop)
        quoteLayout.draw(canvas)
        canvas.restore()

        val authorBase = quoteTop - cardW * 0.062f
        textPaint.color = currentTheme.textSecondary
        textPaint.typeface = Typeface.SERIF
        textPaint.textSize = cardW * 0.034f
        textPaint.letterSpacing = 0.08f
        val authorText = TextUtils.ellipsize(
            "— ${authorName.trim().ifBlank { "未知创作者" }} —",
            TextPaint(textPaint),
            cardW * 0.76f,
            TextUtils.TruncateAt.END,
        ).toString()
        canvas.drawText(authorText, cx, authorBase, textPaint)

        val displayTitle = "《${bookTitle.trim().ifBlank { "未命名作品" }}》"
        staticPaint.reset()
        staticPaint.isAntiAlias = true
        staticPaint.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        staticPaint.color = currentTheme.textPrimary
        var titleSize = cardW * 0.056f
        staticPaint.textSize = titleSize
        var titleLayout = StaticLayout.Builder.obtain(displayTitle, 0, displayTitle.length, staticPaint, (cardW * 0.80f).toInt())
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(2)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setLineSpacing(0f, 1.15f)
            .build()
        while (titleLayout.lineCount > 2 && titleSize > cardW * 0.038f) {
            titleSize -= cardW * 0.004f
            staticPaint.textSize = titleSize
            titleLayout = StaticLayout.Builder.obtain(displayTitle, 0, displayTitle.length, staticPaint, (cardW * 0.80f).toInt())
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setMaxLines(2)
                .setEllipsize(TextUtils.TruncateAt.END)
                .setLineSpacing(0f, 1.15f)
                .build()
        }
        val titleBottom = authorBase - cardW * 0.058f
        val titleTop = titleBottom - titleLayout.height
        canvas.save()
        canvas.translate(cx - cardW * 0.40f, titleTop)
        titleLayout.draw(canvas)
        canvas.restore()

        // 中央作品封面（自适应填充上下饰线之间的广阔画幅，严格 CenterCrop 零拉伸）
        val artAvailTop = topRuleY + cardW * 0.068f
        val artAvailBottom = titleTop - cardW * 0.068f
        val availArtH = (artAvailBottom - artAvailTop).coerceAtLeast(cardW * 0.30f)
        val maxArtW = cardW * 0.62f
        val artH = min(availArtH, maxArtW * 1.46f)
        val artW = artH / 1.46f
        val artCy = (artAvailTop + artAvailBottom) * 0.5f
        artRect.set(cx - artW * 0.5f, artCy - artH * 0.5f, cx + artW * 0.5f, artCy + artH * 0.5f)
        drawCenterArtwork(canvas, artRect, cardW)
    }

    private fun drawEngravedBorders(canvas: Canvas, rect: RectF, cardW: Float) {
        val outerPad = cardW * 0.030f
        outerBorderRect.set(rect.left + outerPad, rect.top + outerPad, rect.right - outerPad, rect.bottom - outerPad)
        borderPaint.reset()
        borderPaint.isAntiAlias = true
        borderPaint.style = Paint.Style.STROKE
        borderPaint.color = currentTheme.borderColor
        borderPaint.strokeWidth = (cardW * 0.0052f).coerceAtLeast(1.8f)
        borderPaint.pathEffect = null
        canvas.drawRoundRect(outerBorderRect, cardW * 0.028f, cardW * 0.028f, borderPaint)

        val innerPad = cardW * 0.048f
        innerBorderRect.set(rect.left + innerPad, rect.top + innerPad, rect.right - innerPad, rect.bottom - innerPad)
        val dashLen = (cardW * 0.018f).coerceAtLeast(4f)
        val dashKey = dashLen.toInt()
        val dash = dashCache.getOrPut(dashKey) {
            DashPathEffect(floatArrayOf(dashLen, dashLen * 0.65f), 0f)
        }
        borderPaint.strokeWidth = (cardW * 0.0028f).coerceAtLeast(1.0f)
        borderPaint.pathEffect = dash
        canvas.drawRoundRect(innerBorderRect, cardW * 0.020f, cardW * 0.020f, borderPaint)
        borderPaint.pathEffect = null

        // 四角古典菱形印记
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.color = currentTheme.borderColor
        val d = cardW * 0.009f
        val offset = cardW * 0.068f
        arrayOf(
            rect.left + offset to rect.top + offset,
            rect.right - offset to rect.top + offset,
            rect.left + offset to rect.bottom - offset,
            rect.right - offset to rect.bottom - offset,
        ).forEach { (px, py) ->
            artClipPath.reset()
            artClipPath.moveTo(px, py - d)
            artClipPath.lineTo(px + d, py)
            artClipPath.lineTo(px, py + d)
            artClipPath.lineTo(px - d, py)
            artClipPath.close()
            canvas.drawPath(artClipPath, paint)
        }
    }

    private fun drawCenterArtwork(canvas: Canvas, rect: RectF, cardW: Float) {
        val corner = cardW * 0.018f

        // 装裱垫衬外框与微阴影
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(38, 0, 0, 0)
        canvas.drawRoundRect(
            rect.left + cardW * 0.008f,
            rect.top + cardW * 0.014f,
            rect.right + cardW * 0.008f,
            rect.bottom + cardW * 0.014f,
            corner,
            corner,
            paint,
        )

        val bmp = coverBitmap
        if (bmp != null && !bmp.isRecycled) {
            val bmpW = bmp.width.toFloat()
            val bmpH = bmp.height.toFloat()
            val targetRatio = rect.width() / rect.height()
            val bmpRatio = bmpW / bmpH
            if (bmpRatio > targetRatio) {
                val cropW = bmpH * targetRatio
                val srcLeft = ((bmpW - cropW) * 0.5f).toInt().coerceIn(0, (bmpW - 1f).toInt())
                srcArtRect.set(srcLeft, 0, (srcLeft + cropW).toInt().coerceAtMost(bmp.width), bmp.height)
            } else {
                val cropH = bmpW / targetRatio
                val srcTop = ((bmpH - cropH) * 0.25f).toInt().coerceIn(0, (bmpH - 1f).toInt())
                srcArtRect.set(0, srcTop, bmp.width, (srcTop + cropH).toInt().coerceAtMost(bmp.height))
            }

            canvas.save()
            artClipPath.reset()
            artClipPath.addRoundRect(rect, corner, corner, Path.Direction.CW)
            canvas.clipPath(artClipPath)
            canvas.drawBitmap(bmp, srcArtRect, rect, bitmapPaint)
            canvas.restore()
        } else {
            paint.color = ColorUtils.setAlphaComponent(currentTheme.borderColor, 24)
            canvas.drawRoundRect(rect, corner, corner, paint)
            val initial = bookTitle.trim().firstOrNull()?.toString() ?: "书"
            textPaint.reset()
            textPaint.isAntiAlias = true
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            textPaint.color = ColorUtils.setAlphaComponent(currentTheme.borderColor, 150)
            textPaint.textSize = cardW * 0.16f
            canvas.drawText(initial, rect.centerX(), rect.centerY() + cardW * 0.055f, textPaint)
        }

        // 双重装裱细金边
        borderPaint.reset()
        borderPaint.isAntiAlias = true
        borderPaint.style = Paint.Style.STROKE
        borderPaint.color = currentTheme.borderColor
        borderPaint.strokeWidth = (cardW * 0.0045f).coerceAtLeast(1.4f)
        canvas.drawRoundRect(rect, corner, corner, borderPaint)

        val matPad = cardW * 0.016f
        borderPaint.strokeWidth = (cardW * 0.0022f).coerceAtLeast(0.9f)
        borderPaint.color = ColorUtils.setAlphaComponent(currentTheme.borderColor, 130)
        canvas.drawRoundRect(
            rect.left - matPad,
            rect.top - matPad,
            rect.right + matPad,
            rect.bottom + matPad,
            corner + matPad * 0.5f,
            corner + matPad * 0.5f,
            borderPaint,
        )
    }

    /** 直接按 1080×1920 手机壁纸比例离屏渲染，不改变屏幕布局状态 */
    fun createHighResBitmap(): Bitmap {
        val targetWidth = 1080
        val targetHeight = 1920
        val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawStamp(canvas, targetWidth.toFloat(), targetHeight.toFloat(), drawBackgroundFill = true)
        return bitmap
    }
}
