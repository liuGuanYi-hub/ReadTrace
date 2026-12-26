package com.example.readtrace.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import com.example.readtrace.R
import com.example.readtrace.util.ThemeHelper

/**
 * 登录页静态画刊氛围层（零帧动画、零 onDraw 热分配，符合 QuietMode 与低功耗原则）。
 *
 * 仅在纸白/曜炭画布上铺陈极淡的暖铜/素墨径向光晕与书页同心细弧线、四角刊印折标，
 * 让登录表单如同落在独立书店的藏书笺上，同时自动随 4 套日间主题与夜间 OLED 变色。
 */
class AuthAtmosphereView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val glowPaintTop = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaintBottom = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.SQUARE
    }

    private var cachedWidth = 0
    private var cachedHeight = 0
    private var topGlowX = 0f
    private var topGlowY = 0f
    private var topGlowR = 1f
    private var botGlowX = 0f
    private var botGlowY = 0f
    private var botGlowR = 1f
    private var ringCenterX = 0f
    private var ringCenterY = 0f
    private var baseRingRadius = 1f

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        cachedWidth = w
        cachedHeight = h
        rebuildShaders()
    }

    private fun rebuildShaders() {
        val w = cachedWidth.toFloat()
        val h = cachedHeight.toFloat()
        val isDark = ThemeHelper.isDarkMode(context)
        val warmColor = ThemeHelper.resolveColor(context, R.attr.rtGoldAccent)
        val inkColor = ThemeHelper.resolveColor(context, R.attr.rtInk)
        val accentText = ThemeHelper.resolveColor(context, R.attr.rtAccentText)

        topGlowX = w * 0.88f
        topGlowY = h * 0.14f
        topGlowR = w * 0.82f
        val topAlpha = if (isDark) 0x1A else 0x14
        val topSeed = if (isDark) accentText else warmColor
        glowPaintTop.shader = RadialGradient(
            topGlowX, topGlowY, topGlowR,
            intArrayOf(
                ColorUtils.setAlphaComponent(topSeed, topAlpha),
                ColorUtils.setAlphaComponent(topSeed, 0x00),
            ),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )

        botGlowX = w * 0.08f
        botGlowY = h * 0.86f
        botGlowR = w * 0.72f
        val botAlpha = if (isDark) 0x12 else 0x0C
        glowPaintBottom.shader = RadialGradient(
            botGlowX, botGlowY, botGlowR,
            intArrayOf(
                ColorUtils.setAlphaComponent(inkColor, botAlpha),
                ColorUtils.setAlphaComponent(inkColor, 0x00),
            ),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )

        ringCenterX = w * 0.94f
        ringCenterY = h * 0.16f
        baseRingRadius = w * 0.28f

        arcPaint.strokeWidth = dp(0.75f)
        arcPaint.color = ColorUtils.setAlphaComponent(
            if (isDark) accentText else inkColor,
            if (isDark) 0x14 else 0x0C,
        )

        tickPaint.strokeWidth = dp(0.9f)
        tickPaint.color = ColorUtils.setAlphaComponent(
            if (isDark) accentText else inkColor,
            if (isDark) 0x26 else 0x18,
        )
    }

    override fun onDraw(canvas: Canvas) {
        if (cachedWidth <= 0 || cachedHeight <= 0) return
        val w = cachedWidth.toFloat()
        val h = cachedHeight.toFloat()

        // 1. 右上暖铜与左下素墨极柔光晕
        canvas.drawCircle(topGlowX, topGlowY, topGlowR, glowPaintTop)
        canvas.drawCircle(botGlowX, botGlowY, botGlowR, glowPaintBottom)

        // 2. 右上角书页同心细弧线（营造藏书笺肌理，不抢表单焦点）
        canvas.drawCircle(ringCenterX, ringCenterY, baseRingRadius, arcPaint)
        canvas.drawCircle(ringCenterX, ringCenterY, baseRingRadius * 1.48f, arcPaint)
        canvas.drawCircle(ringCenterX, ringCenterY, baseRingRadius * 1.98f, arcPaint)

        // 3. 页尾极简出版物折标线（呼应画刊版心）
        val inset = dp(20f)
        val tick = dp(9f)
        val bottomY = h - dp(28f)
        canvas.drawLine(inset, bottomY, inset + tick, bottomY, tickPaint)
        canvas.drawLine(inset, bottomY - tick, inset, bottomY, tickPaint)
        canvas.drawLine(w - inset - tick, bottomY, w - inset, bottomY, tickPaint)
        canvas.drawLine(w - inset, bottomY - tick, w - inset, bottomY, tickPaint)
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
