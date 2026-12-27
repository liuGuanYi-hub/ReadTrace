package com.example.readtrace.util

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PaletteExtractorHelperTest {

    private fun solidBitmap(color: Int, w: Int = 24, h: Int = 36): Bitmap {
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            eraseColor(color)
        }
    }

    @Test
    fun `pure black cover falls back to dark canvas with readable light ink`() {
        val bitmap = solidBitmap(Color.BLACK)
        try {
            val theme = PaletteExtractorHelper.extractPosterTheme(bitmap)
            assertFalse("纯黑封面应使用深色画布", theme.isLightCanvas)
            val contrast = ColorUtils.calculateContrast(theme.inkPrimary, theme.canvasColor)
            assertTrue("深色画布主文字对比度应 >= 4.5，实际 $contrast", contrast >= 4.5)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun `pure white cover falls back to light paper canvas with readable dark ink`() {
        val bitmap = solidBitmap(Color.WHITE)
        try {
            val theme = PaletteExtractorHelper.extractPosterTheme(bitmap)
            assertTrue("纯白封面应使用浅色画布", theme.isLightCanvas)
            val contrast = ColorUtils.calculateContrast(theme.inkPrimary, theme.canvasColor)
            assertTrue("浅色画布主文字对比度应 >= 4.5，实际 $contrast", contrast >= 4.5)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun `vivid warm yellow cover yields light canvas and readable badge contrast`() {
        val bitmap = solidBitmap(Color.rgb(245, 206, 66))
        try {
            val theme = PaletteExtractorHelper.extractPosterTheme(bitmap)
            assertTrue("明黄封面应保留浅暖纸感画布", theme.isLightCanvas)
            val inkContrast = ColorUtils.calculateContrast(theme.inkPrimary, theme.canvasColor)
            assertTrue("明黄画布主文字对比度应 >= 4.5，实际 $inkContrast", inkContrast >= 4.5)
            val btnContrast = ColorUtils.calculateContrast(theme.primaryButtonText, theme.primaryButtonBg)
            assertTrue("主按钮对比度应 >= 4.5，实际 $btnContrast", btnContrast >= 4.5)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun `deep crimson cover yields dark canvas with warm high-contrast ink`() {
        val bitmap = solidBitmap(Color.rgb(112, 24, 24))
        try {
            val theme = PaletteExtractorHelper.extractPosterTheme(bitmap)
            assertFalse("深红暗调封面应使用深色画布", theme.isLightCanvas)
            val inkContrast = ColorUtils.calculateContrast(theme.inkPrimary, theme.canvasColor)
            assertTrue("暗红画布主文字对比度应 >= 4.5，实际 $inkContrast", inkContrast >= 4.5)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun `defaultPosterTheme provides matching dark and light fallbacks`() {
        val light = PaletteExtractorHelper.defaultPosterTheme(isNightFallback = false)
        val dark = PaletteExtractorHelper.defaultPosterTheme(isNightFallback = true)
        assertTrue(light.isLightCanvas)
        assertFalse(dark.isLightCanvas)
        assertTrue(ColorUtils.calculateContrast(light.inkPrimary, light.canvasColor) >= 4.5)
        assertTrue(ColorUtils.calculateContrast(dark.inkPrimary, dark.canvasColor) >= 4.5)
    }

    @Test
    fun `createPosterBackground returns gradient drawable with exact two colors`() {
        val theme = PaletteExtractorHelper.defaultPosterTheme(isNightFallback = true)
        val drawable = PaletteExtractorHelper.createPosterBackground(theme)
        assertNotNull(drawable)
        assertEquals(2, drawable.colors?.size)
        assertEquals(theme.canvasColor, drawable.colors?.get(0))
        assertEquals(theme.canvasColorBottom, drawable.colors?.get(1))
    }

    @Test
    fun `light dusty rose cover like Izu no Odoriko sinks to deep dark canvas with AA contrast`() {
        // 上半褪色暗粉红木版画 + 下半旧米纸（模拟《伊豆的舞女》封面）
        val bitmap = Bitmap.createBitmap(24, 36, Bitmap.Config.ARGB_8888)
        for (y in 0 until 36) {
            for (x in 0 until 24) {
                val color = if (y < 20) Color.rgb(189, 120, 127) else Color.rgb(214, 206, 189)
                bitmap.setPixel(x, y, color)
            }
        }
        try {
            val theme = PaletteExtractorHelper.extractPosterTheme(bitmap)
            assertFalse("浅粉/暗红纸封面应沉入深色炭调画布", theme.isLightCanvas)
            val hsv = FloatArray(3)
            Color.colorToHSV(theme.canvasColor, hsv)
            assertTrue("深色画布明度应 <= 0.16，实际 ${hsv[2]}", hsv[2] <= 0.16f)
            assertContrastAA(theme, "浅粉红封面")
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun `light magenta cover sinks to deep dark canvas instead of neon lilac`() {
        val bitmap = solidBitmap(Color.rgb(225, 130, 225))
        try {
            val theme = PaletteExtractorHelper.extractPosterTheme(bitmap)
            assertFalse("浅玫紫封面应沉入深色画布", theme.isLightCanvas)
            val hsv = FloatArray(3)
            Color.colorToHSV(theme.canvasColor, hsv)
            assertTrue("深色画布饱和度应克制 <= 0.43，实际 ${hsv[1]}", hsv[1] <= 0.43f)
            assertContrastAA(theme, "浅玫紫封面")
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun `bright cyan blue cover clamps saturation and keeps secondary and tertiary contrast AA`() {
        val bitmap = solidBitmap(Color.rgb(65, 190, 240))
        try {
            val theme = PaletteExtractorHelper.extractPosterTheme(bitmap)
            assertTrue("亮蓝封面应保留柔和浅色色纸画布", theme.isLightCanvas)
            val hsv = FloatArray(3)
            Color.colorToHSV(theme.canvasColor, hsv)
            assertTrue("浅色蓝画布饱和度应 <= 0.29，实际 ${hsv[1]}", hsv[1] <= 0.29f)
            assertContrastAA(theme, "亮蓝封面")
        } finally {
            bitmap.recycle()
        }
    }

    private fun assertContrastAA(theme: PaletteExtractorHelper.DetailPosterTheme, label: String) {
        val bgTop = theme.canvasColor
        val bgBottom = theme.canvasColorBottom
        val primaryTop = ColorUtils.calculateContrast(theme.inkPrimary, bgTop)
        val secTop = ColorUtils.calculateContrast(ColorUtils.compositeColors(theme.inkSecondary, bgTop), bgTop)
        val secBot = ColorUtils.calculateContrast(ColorUtils.compositeColors(theme.inkSecondary, bgBottom), bgBottom)
        val terTop = ColorUtils.calculateContrast(ColorUtils.compositeColors(theme.inkTertiary, bgTop), bgTop)
        val terBot = ColorUtils.calculateContrast(ColorUtils.compositeColors(theme.inkTertiary, bgBottom), bgBottom)
        assertTrue("$label 主文字对比度应 >= 4.5，实际 $primaryTop", primaryTop >= 4.5)
        assertTrue("$label 次文字对比度应 >= 4.5，实际 top=$secTop bot=$secBot", minOf(secTop, secBot) >= 4.5)
        assertTrue("$label 三级文字对比度应 >= 4.5，实际 top=$terTop bot=$terBot", minOf(terTop, terBot) >= 4.5)
    }
}
