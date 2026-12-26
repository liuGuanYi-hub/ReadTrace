package com.example.readtrace.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import com.example.readtrace.model.BookMindprint
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import com.example.readtrace.util.MotionTokens

class MindprintRadarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var depthScore = 8.0
    private var artistryScore = 8.0
    private var emotionScore = 8.0
    private var logicScore = 8.0
    private var difficultyScore = 5.0
    private var healingScore = 8.0

    private var primaryTitle: String = ""
    private var compareTitle: String? = null
    private var compareMindprint: BookMindprint? = null

    /** 紧凑模式（用于「我的」页双栏布局）：收窄外留白并隐藏顶点小号分值，改由旁侧指标栏清晰展示 */
    var showVertexScores: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private var animProgress = 1.0f
    private var animator: ValueAnimator? = null

    // T2.3：onDraw 复用对象——蛛网/多边形路径与顶点坐标逐帧 reset 重填，不再逐帧分配
    private val hexPath = Path()
    private val dataPath = Path()
    private val compPath = Path()
    private val dataDotCoords = FloatArray(12)
    private val compDotCoords = FloatArray(12)
    private var legendPrimaryColor = Color.parseColor("#3A6348")
    private var legendCompareColor = Color.parseColor("#9E7638")

    /** 可选的动态海报覆盖色板（详情页全屏沉浸模式使用，未设置时走全局日夜语义色） */
    data class RadarPosterColors(
        val web: Int,
        val axis: Int,
        val ink: Int,
        val primary: Int,
        val primaryFill: Int,
        val primaryText: Int,
        val compare: Int,
        val compareFill: Int,
        val compareText: Int,
        val dotBorder: Int,
    )

    private var posterColors: RadarPosterColors? = null

    fun applyPosterColors(colors: RadarPosterColors?) {
        posterColors = colors
        invalidate()
    }

    private val dimensionLabels = arrayOf(
        "思想",
        "文笔",
        "情感",
        "逻辑",
        "门槛",
        "治愈",
    )

    // 网格画笔
    private val webPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#DDD4CA")
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(1f)
    }

    // 放射轴线画笔
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EADFD5")
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(1f)
        pathEffect = DashPathEffect(floatArrayOf(dpToPx(3f), dpToPx(3f)), 0f)
    }

    // 主作品填充区画笔（阅痕苔绿）
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3D3A6348")
        style = Paint.Style.FILL
    }

    // 主作品外轮廓画笔
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3A6348")
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(2.5f)
    }

    // 主作品顶点圆点画笔
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2B4E37")
        style = Paint.Style.FILL
    }

    // 对比作品填充区画笔（古铜雅金）
    private val compareFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#339E7638")
        style = Paint.Style.FILL
    }

    // 对比作品外轮廓画笔
    private val compareStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#9E7638")
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(2.2f)
    }

    // 对比作品顶点圆点画笔
    private val compareDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#856129")
        style = Paint.Style.FILL
    }

    private val dotBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(1.5f)
    }

    // 文本画笔
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3F3832")
        textSize = dpToPx(11.5f)
        textAlign = Paint.Align.CENTER
    }

    private val scoreTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3A6348")
        textSize = dpToPx(10f)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private val compareScoreTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#9E7638")
        textSize = dpToPx(9.5f)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private val legendPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dpToPx(10.5f)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private fun updateThemeColors() {
        posterColors?.let { pc ->
            webPaint.color = pc.web
            axisPaint.color = pc.axis
            labelPaint.color = pc.ink
            fillPaint.color = pc.primaryFill
            strokePaint.color = pc.primary
            dotPaint.color = pc.primary
            scoreTextPaint.color = pc.primaryText
            compareFillPaint.color = pc.compareFill
            compareStrokePaint.color = pc.compare
            compareDotPaint.color = pc.compare
            compareScoreTextPaint.color = pc.compareText
            legendPrimaryColor = pc.primaryText
            legendCompareColor = pc.compareText
            dotBorderPaint.color = pc.dotBorder
            return
        }
        val isNight = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val accent = com.example.readtrace.util.ThemeHelper.resolveColor(context, com.example.readtrace.R.attr.rtAccent, Color.parseColor(if (isNight) "#D4B074" else "#2C2A27"))
        val accentText = com.example.readtrace.util.ThemeHelper.resolveColor(context, com.example.readtrace.R.attr.rtAccentText, Color.parseColor(if (isNight) "#DFBF88" else "#7A542F"))
        val gold = com.example.readtrace.util.ThemeHelper.resolveColor(context, com.example.readtrace.R.attr.rtGoldAccent, Color.parseColor(if (isNight) "#FFD60A" else "#F59E0B"))
        val goldText = com.example.readtrace.util.ThemeHelper.resolveColor(context, com.example.readtrace.R.attr.rtGoldText, Color.parseColor(if (isNight) "#FFD60A" else "#B46900"))
        val ink = com.example.readtrace.util.ThemeHelper.resolveColor(context, com.example.readtrace.R.attr.rtInk, Color.parseColor(if (isNight) "#F5F5F7" else "#1C1C1E"))
        val surface = com.example.readtrace.util.ThemeHelper.resolveColor(context, com.example.readtrace.R.attr.rtGlass, if (isNight) Color.parseColor("#1C1C1E") else Color.WHITE)
        val divider = com.example.readtrace.util.ThemeHelper.resolveColor(context, com.example.readtrace.R.attr.rtDivider, Color.parseColor(if (isNight) "#2E3138" else "#E5E5EA"))

        webPaint.color = if (isNight) Color.argb(60, Color.red(ink), Color.green(ink), Color.blue(ink)) else divider
        axisPaint.color = if (isNight) Color.argb(42, Color.red(ink), Color.green(ink), Color.blue(ink)) else Color.argb(26, Color.red(ink), Color.green(ink), Color.blue(ink))
        labelPaint.color = ink
        fillPaint.color = Color.argb(if (isNight) 54 else 38, Color.red(accent), Color.green(accent), Color.blue(accent))
        strokePaint.color = accent
        dotPaint.color = if (isNight) accentText else accent
        scoreTextPaint.color = accentText
        compareFillPaint.color = Color.argb(if (isNight) 46 else 38, Color.red(gold), Color.green(gold), Color.blue(gold))
        compareStrokePaint.color = gold
        compareDotPaint.color = gold
        compareScoreTextPaint.color = goldText
        legendPrimaryColor = accentText
        legendCompareColor = goldText
        dotBorderPaint.color = surface
    }

    fun setMindprint(mindprint: BookMindprint, animate: Boolean = true) {
        setComparison("", mindprint, null, null, animate)
    }

    fun setComparison(
        pTitle: String,
        pMindprint: BookMindprint,
        cTitle: String?,
        cMindprint: BookMindprint?,
        animate: Boolean = true,
    ) {
        primaryTitle = pTitle
        depthScore = pMindprint.depthScore.coerceIn(0.0, 10.0)
        artistryScore = pMindprint.artistryScore.coerceIn(0.0, 10.0)
        emotionScore = pMindprint.emotionScore.coerceIn(0.0, 10.0)
        logicScore = pMindprint.logicScore.coerceIn(0.0, 10.0)
        difficultyScore = pMindprint.difficultyScore.coerceIn(0.0, 10.0)
        healingScore = pMindprint.healingScore.coerceIn(0.0, 10.0)

        compareTitle = cTitle
        compareMindprint = cMindprint

        if (animate) {
            animator?.cancel()
            animator = ValueAnimator.ofFloat(0.1f, 1.0f).apply {
                duration = MotionTokens.Duration.SEQUENCE
                interpolator = MotionTokens.Easing.ENTER
                addUpdateListener {
                    animProgress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            animProgress = 1.0f
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val defaultWidth = dpToPx(280f).toInt()
        val defaultHeight = dpToPx(240f).toInt()

        val width = resolveSize(defaultWidth, widthMeasureSpec)
        val height = resolveSize(defaultHeight, heightMeasureSpec)
        setMeasuredDimension(width, height)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        updateThemeColors()

        val cx = width / 2f
        val cy = height / 2f + (if (compareMindprint != null) dpToPx(8f) else 0f)
        val marginPx = if (showVertexScores) dpToPx(48f) else dpToPx(26f)
        val maxRadius = min(width / 2f, height / 2f) - marginPx
        if (maxRadius <= 0) return

        // 绘制图例 (若处于对比模式)
        if (compareMindprint != null && !compareTitle.isNullOrBlank()) {
            val legendY = dpToPx(14f)
            legendPaint.color = legendPrimaryColor
            canvas.drawText("■ $primaryTitle", cx - dpToPx(65f), legendY, legendPaint)

            legendPaint.color = legendCompareColor
            canvas.drawText("■ $compareTitle", cx + dpToPx(65f), legendY, legendPaint)
        }

        // 1. 绘制 4 层正六边形同心蛛网
        val levels = 4
        for (i in 1..levels) {
            val levelRadius = maxRadius * (i.toFloat() / levels)
            hexPath.reset()
            for (j in 0 until 6) {
                val angle = -Math.PI / 2 + j * (Math.PI / 3)
                val x = (cx + levelRadius * cos(angle)).toFloat()
                val y = (cy + levelRadius * sin(angle)).toFloat()
                if (j == 0) hexPath.moveTo(x, y) else hexPath.lineTo(x, y)
            }
            hexPath.close()
            canvas.drawPath(hexPath, webPaint)
        }

        // 2. 绘制 6 条放射轴线与文字标签
        val scores = doubleArrayOf(
            depthScore,
            artistryScore,
            emotionScore,
            logicScore,
            difficultyScore,
            healingScore,
        )

        val compScores = compareMindprint?.let {
            doubleArrayOf(
                it.depthScore,
                it.artistryScore,
                it.emotionScore,
                it.logicScore,
                it.difficultyScore,
                it.healingScore,
            )
        }

        for (j in 0 until 6) {
            val angle = -Math.PI / 2 + j * (Math.PI / 3)
            val endX = (cx + maxRadius * cos(angle)).toFloat()
            val endY = (cy + maxRadius * sin(angle)).toFloat()
            canvas.drawLine(cx, cy, endX, endY, axisPaint)

            val labelDistance = maxRadius + if (showVertexScores) dpToPx(20f) else dpToPx(15f)
            val labelX = (cx + labelDistance * cos(angle)).toFloat()
            val labelY = (cy + labelDistance * sin(angle)).toFloat()

            val scoreStr = String.format(Locale.getDefault(), "%.1f", scores[j])
            val labelStr = dimensionLabels[j]

            if (showVertexScores) {
                labelPaint.textSize = dpToPx(11.5f)
                val yOffset = when (j) {
                    0 -> -dpToPx(4f)
                    3 -> dpToPx(6f)
                    else -> dpToPx(4f)
                }

                canvas.drawText(labelStr, labelX, labelY + yOffset, labelPaint)

                if (compScores != null) {
                    val compStr = String.format(Locale.getDefault(), "%.1f", compScores[j])
                    canvas.drawText("$scoreStr vs $compStr", labelX, labelY + yOffset + dpToPx(12f), compareScoreTextPaint)
                } else {
                    canvas.drawText(scoreStr, labelX, labelY + yOffset + dpToPx(12f), scoreTextPaint)
                }
            } else {
                labelPaint.textSize = dpToPx(12f)
                val fm = labelPaint.fontMetrics
                val baseline = labelY - (fm.ascent + fm.descent) / 2f
                canvas.drawText(labelStr, labelX, baseline, labelPaint)
            }
        }

        // 3. 绘制对比作品覆盖多边形 (若存在)
        if (compScores != null) {
            compPath.reset()

            for (j in 0 until 6) {
                val angle = -Math.PI / 2 + j * (Math.PI / 3)
                val currentScore = (compScores[j] / 10.0).toFloat() * animProgress
                val scoreRadius = maxRadius * currentScore.coerceIn(0.05f, 1.0f)
                val x = (cx + scoreRadius * cos(angle)).toFloat()
                val y = (cy + scoreRadius * sin(angle)).toFloat()

                compDotCoords[j * 2] = x
                compDotCoords[j * 2 + 1] = y
                if (j == 0) compPath.moveTo(x, y) else compPath.lineTo(x, y)
            }
            compPath.close()

            canvas.drawPath(compPath, compareFillPaint)
            canvas.drawPath(compPath, compareStrokePaint)

            for (j in 0 until 6) {
                val x = compDotCoords[j * 2]
                val y = compDotCoords[j * 2 + 1]
                canvas.drawCircle(x, y, dpToPx(3.5f), compareDotPaint)
                canvas.drawCircle(x, y, dpToPx(3.5f), dotBorderPaint)
            }
        }

        // 4. 绘制主作品覆盖多边形
        dataPath.reset()

        for (j in 0 until 6) {
            val angle = -Math.PI / 2 + j * (Math.PI / 3)
            val currentScore = (scores[j] / 10.0).toFloat() * animProgress
            val scoreRadius = maxRadius * currentScore.coerceIn(0.05f, 1.0f)
            val x = (cx + scoreRadius * cos(angle)).toFloat()
            val y = (cy + scoreRadius * sin(angle)).toFloat()

            dataDotCoords[j * 2] = x
            dataDotCoords[j * 2 + 1] = y
            if (j == 0) dataPath.moveTo(x, y) else dataPath.lineTo(x, y)
        }
        dataPath.close()

        canvas.drawPath(dataPath, fillPaint)
        canvas.drawPath(dataPath, strokePaint)

        for (j in 0 until 6) {
            val x = dataDotCoords[j * 2]
            val y = dataDotCoords[j * 2 + 1]
            canvas.drawCircle(x, y, dpToPx(4.5f), dotPaint)
            canvas.drawCircle(x, y, dpToPx(4.5f), dotBorderPaint)
        }
    }

    private fun dpToPx(dp: Float): Float =
        dp * resources.displayMetrics.density
}
