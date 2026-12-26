package com.example.readtrace.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookMindprint
import com.example.readtrace.util.CoverImageHelper
import com.example.readtrace.util.MotionTokens
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * 竖向复古电影票根海报视图 (MovieTicketPosterView)。
 * 渲染逻辑已抽离至 [MovieTicketCanvasRenderer]，支持 UI 线程采集不可变快照、后台零竞争导出。
 */
class MovieTicketPosterView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    enum class TicketTheme(
        val displayName: String,
        val bgColors: IntArray,
        val ticketBgColor: Int,
        val textColor: Int,
        val subTextColor: Int,
        val accentColor: Int,
        val stubBgColor: Int,
        val perforationColor: Int,
        val radarColor: Int,
        val borderGlowColor: Int,
    ) {
        NOIR_CINEMA(
            "经典胶片",
            intArrayOf(Color.parseColor("#121113"), Color.parseColor("#1E1B18"), Color.parseColor("#0D0D0E")),
            Color.parseColor("#211F24"),
            Color.parseColor("#F5EFE6"),
            Color.parseColor("#A89F91"),
            Color.parseColor("#D4AF37"),
            Color.parseColor("#1A181D"),
            Color.parseColor("#55D4AF37"),
            Color.parseColor("#C49A6C"),
            Color.parseColor("#40D4AF37"),
        ),
        VINTAGE_KRAFT(
            "复古羊皮",
            intArrayOf(Color.parseColor("#F5EBE1"), Color.parseColor("#EBDCC9"), Color.parseColor("#E0CDB8")),
            Color.parseColor("#FAF3EB"),
            Color.parseColor("#2C221E"),
            Color.parseColor("#7A685D"),
            Color.parseColor("#A64B2A"),
            Color.parseColor("#F0E4D3"),
            Color.parseColor("#55A64B2A"),
            Color.parseColor("#C84B31"),
            Color.parseColor("#33A64B2A"),
        ),
        SUNSET_SCREEN(
            "落日放映",
            intArrayOf(Color.parseColor("#1F1118"), Color.parseColor("#38192A"), Color.parseColor("#1A1423")),
            Color.parseColor("#2E1929"),
            Color.parseColor("#FFF0F5"),
            Color.parseColor("#D8B4C8"),
            Color.parseColor("#FF758F"),
            Color.parseColor("#241320"),
            Color.parseColor("#55FF758F"),
            Color.parseColor("#FFB703"),
            Color.parseColor("#40FF758F"),
        ),
    }

    private val renderer = MovieTicketCanvasRenderer()
    private var currentTheme: TicketTheme = TicketTheme.NOIR_CINEMA
    private var movie: Book? = null
    private var mindprint: BookMindprint? = null
    private var movieCoverBitmap: Bitmap? = null

    var isTorn: Boolean = false
        private set
    var tearProgress: Float = 0f
        private set
    private var tearAnimator: ValueAnimator? = null
    private val fissionSparks = mutableListOf<MovieTicketCanvasRenderer.FissionSpark>()

    var onTicketTearListener: ((isTorn: Boolean, seamScreenX: Float, seamScreenY: Float) -> Unit)? = null

    fun setData(
        movie: Book,
        mindprint: BookMindprint?,
        theme: TicketTheme = TicketTheme.NOIR_CINEMA,
    ) {
        this.movie = movie
        this.mindprint = mindprint
        this.currentTheme = theme
        loadCoverBitmap(movie.coverUrl.orEmpty())
        requestLayout()
        invalidate()
    }

    fun setTheme(theme: TicketTheme) {
        this.currentTheme = theme
        invalidate()
    }

    fun getTheme(): TicketTheme = currentTheme

    fun toggleTear(animate: Boolean = true) {
        isTorn = !isTorn
        val target = if (isTorn) 1.0f else 0.0f
        val (sx, sy) = getSeamScreenCoordinates()

        if (isTorn) {
            spawnFissionSparks()
        }

        onTicketTearListener?.invoke(isTorn, sx, sy)

        if (!animate) {
            tearProgress = target
            invalidate()
            return
        }

        tearAnimator?.cancel()
        tearAnimator = ValueAnimator.ofFloat(tearProgress, target).apply {
            duration = if (isTorn) MotionTokens.Duration.SEQUENCE else MotionTokens.Duration.CINEMATIC
            interpolator = if (isTorn) MotionTokens.Easing.EMPHASIS else MotionTokens.Easing.ENTER
            addUpdateListener { va ->
                tearProgress = va.animatedValue as Float
                fissionSparks.forEach { it.update(0.016f) }
                invalidate()
            }
        }
        tearAnimator?.start()
    }

    private fun spawnFissionSparks() {
        fissionSparks.clear()
        val box = renderer.computeTicketBox(width.toFloat(), height.toFloat())
        val rand = Random(System.currentTimeMillis())
        for (i in 0 until 28) {
            val px = box.left + box.notchRadius + rand.nextFloat() * (box.width - box.notchRadius * 2)
            val angle = if (rand.nextBoolean()) {
                rand.nextDouble(-Math.PI * 0.85, -Math.PI * 0.15)
            } else {
                rand.nextDouble(Math.PI * 0.15, Math.PI * 0.85)
            }
            val speed = rand.nextFloat() * 240f + 110f
            val vx = (cos(angle) * speed).toFloat()
            val vy = (sin(angle) * speed).toFloat()
            val sz = rand.nextFloat() * 4f + 2f
            val col = if (i % 2 == 0) currentTheme.accentColor else Color.WHITE
            fissionSparks.add(MovieTicketCanvasRenderer.FissionSpark(px, box.splitY, vx, vy, col, sz))
        }
    }

    fun getSeamScreenCoordinates(): Pair<Float, Float> {
        val location = IntArray(2)
        getLocationOnScreen(location)
        val box = renderer.computeTicketBox(width.toFloat(), height.toFloat())
        return Pair(location[0] + box.left + box.width * 0.5f, location[1] + box.splitY)
    }

    private fun loadCoverBitmap(url: String) {
        if (url.isBlank()) {
            movieCoverBitmap = null
            invalidate()
            return
        }
        CoverImageHelper.loadCoverBitmap(context, url, 720, 1080) { bmp ->
            movieCoverBitmap = bmp
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val availH = MeasureSpec.getSize(heightMeasureSpec)
        val mode = MeasureSpec.getMode(heightMeasureSpec)
        val pad = w * MovieTicketCanvasRenderer.PADDING_RATIO
        val desired = (w - pad * 2) * MovieTicketCanvasRenderer.TICKET_ASPECT + pad * 2
        val h = when (mode) {
            MeasureSpec.UNSPECIFIED -> desired
            else -> minOf(availH.toFloat(), desired)
        }
        setMeasuredDimension(w, h.toInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        renderer.drawTicket(
            canvas = canvas,
            w = width.toFloat(),
            h = height.toFloat(),
            movie = movie,
            coverBitmap = movieCoverBitmap,
            theme = currentTheme,
            effectiveTear = tearProgress,
            fissionSparks = fissionSparks,
            isExport = false,
        )
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) {
            toggleTear(animate = true)
            return true
        }
        return super.onTouchEvent(event)
    }

    internal fun captureExportSnapshot(): MovieTicketCanvasRenderer.ExportSnapshot =
        MovieTicketCanvasRenderer.ExportSnapshot(
            movie = movie,
            coverBitmap = movieCoverBitmap?.takeUnless { it.isRecycled },
            theme = currentTheme,
            isTorn = isTorn,
        )

    fun create1080pPosterBitmap(exportTorn: Boolean = isTorn): Bitmap =
        renderExportBitmap(captureExportSnapshot(), exportTorn = exportTorn)

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        tearAnimator?.cancel()
        fissionSparks.clear()
    }

    companion object {
        internal fun renderExportBitmap(
            snapshot: MovieTicketCanvasRenderer.ExportSnapshot,
            exportTorn: Boolean = snapshot.isTorn,
        ): Bitmap = MovieTicketCanvasRenderer().createExportBitmap(snapshot, exportTorn = exportTorn)
    }
}
