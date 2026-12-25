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
}
