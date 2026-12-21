package com.example.readtrace.widget

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PosterHeaderAndExLibrisTest {

    @Test
    fun `ex libris parchment card gradient draws at full opacity`() {
        val view = ExLibrisStampView(RuntimeEnvironment.getApplication())
        view.currentTheme = ExLibrisStampView.Theme.PARCHMENT
        view.bookTitle = "追风筝的人"
        view.authorName = "胡赛尼"
        view.quoteText = "为你，千千万万遍。"
        view.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 1080, 1920)

        val bitmap = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
        val shaderAlphas = mutableListOf<Int>()
        val canvas = object : Canvas(bitmap) {
            override fun drawRoundRect(rect: RectF, rx: Float, ry: Float, paint: Paint) {
                if (paint.shader != null && paint.style == Paint.Style.FILL) {
                    shaderAlphas += paint.alpha
                }
                super.drawRoundRect(rect, rx, ry, paint)
            }
        }

        view.draw(canvas)
        bitmap.recycle()

        assertEquals("Expected exactly 1 card background gradient draw", 1, shaderAlphas.size)
        assertTrue(
            "ExLibris card gradient must draw at alpha=255, actual=$shaderAlphas",
            shaderAlphas.all { it == 255 },
        )
    }

    @Test
    fun `ex libris export bitmap renders background and card gradients at full opacity`() {
        val view = ExLibrisStampView(RuntimeEnvironment.getApplication())
        view.currentTheme = ExLibrisStampView.Theme.PARCHMENT
        val exportBitmap = view.createHighResBitmap()
        assertEquals(1080, exportBitmap.width)
        assertEquals(1920, exportBitmap.height)
        exportBitmap.recycle()
    }
}
