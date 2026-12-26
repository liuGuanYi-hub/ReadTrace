package com.example.readtrace.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.util.AttributeSet
import android.view.View

/**
 * 典藏铜版画藏书票视图。
 * 渲染逻辑已抽离至 [ExLibrisCanvasRenderer]，支持 UI 线程采集不可变快照、后台零竞争导出。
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

    private val renderer = ExLibrisCanvasRenderer()

    init {
        setWillNotDraw(false)
    }

    internal fun captureExportSnapshot(): ExLibrisCanvasRenderer.ExportSnapshot =
        ExLibrisCanvasRenderer.ExportSnapshot(
            theme = currentTheme,
            bookTitle = bookTitle,
            authorName = authorName,
            serialNumber = serialNumber,
            quoteText = quoteText,
            coverBitmap = coverBitmap?.takeUnless { it.isRecycled },
        )

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        renderer.drawStamp(canvas, w, h, captureExportSnapshot(), drawBackgroundFill = false)
    }

    /** 直接按 1080×1920 手机壁纸比例离屏渲染，不改变屏幕布局状态 */
    fun createHighResBitmap(): Bitmap = renderExportBitmap(captureExportSnapshot())

    companion object {
        internal fun renderExportBitmap(snapshot: ExLibrisCanvasRenderer.ExportSnapshot): Bitmap =
            ExLibrisCanvasRenderer().createHighResBitmap(snapshot)
    }
}
