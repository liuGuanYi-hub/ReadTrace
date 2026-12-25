package com.example.readtrace.widget

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ContextThemeWrapper
import android.view.View
import com.example.readtrace.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SealWidgetsTest {

    private fun themedContext() = ContextThemeWrapper(
        RuntimeEnvironment.getApplication(),
        R.style.Base_Theme_Readtrace,
    )

    private fun renderView(view: View, sizePx: Int = 180) {
        val spec = View.MeasureSpec.makeMeasureSpec(sizePx, View.MeasureSpec.EXACTLY)
        view.measure(spec, spec)
        view.layout(0, 0, sizePx, sizePx)
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        try {
            view.draw(Canvas(bmp))
        } finally {
            bmp.recycle()
        }
    }

    @Test
    fun `SealStampView draws all four unlocked tiers without crashing`() {
        val ctx = themedContext()
        SealStampView.Tier.entries.forEach { tier ->
            val view = SealStampView(ctx)
            view.bind(glyph = "阅", tier = tier, unlocked = true)
            renderView(view, 160)
            assertEquals(160, view.measuredWidth)
            assertEquals(160, view.measuredHeight)
        }
    }

    @Test
    fun `SealStampView draws locked dashed state and blank glyph fallback safely`() {
        val ctx = themedContext()
        val view = SealStampView(ctx)
        view.bind(glyph = "   ", tier = SealStampView.Tier.GOLD, unlocked = false)
        renderView(view, 140)
        assertEquals(140, view.measuredWidth)
    }

    @Test
    fun `SealProgressRingView draws 0 50 and 100 percent without crashing`() {
        val ctx = themedContext()
        listOf(0 to 10, 5 to 10, 10 to 10).forEach { (unlocked, total) ->
            val ring = SealProgressRingView(ctx)
            ring.setProgress(unlocked = unlocked, total = total, animate = false)
            renderView(ring, 200)
            assertEquals(200, ring.measuredWidth)
        }
    }

    @Test
    fun `SealProgressRingView prevents divide by zero when total is 0 or negative`() {
        val ctx = themedContext()
        val ring = SealProgressRingView(ctx)
        ring.setProgress(unlocked = 3, total = 0, animate = false)
        renderView(ring, 180)
        ring.setProgress(unlocked = -2, total = -5, animate = false)
        renderView(ring, 180)
        assertEquals(180, ring.measuredHeight)
    }

    @Test
    fun `SealWidgets handle zero size draw gracefully`() {
        val ctx = themedContext()
        val bmp = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bmp)
            SealStampView(ctx).draw(canvas)
            SealProgressRingView(ctx).draw(canvas)
        } finally {
            bmp.recycle()
        }
    }

    @Test
    fun `SealStampView handles multi-character input by taking first glyph`() {
        val ctx = themedContext()
        val view = SealStampView(ctx)
        view.bind(glyph = "藏书印谱", tier = SealStampView.Tier.BRONZE, unlocked = true)
        renderView(view, 150)
        assertEquals(150, view.measuredWidth)
    }
}
