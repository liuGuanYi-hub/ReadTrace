package com.example.readtrace

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
import com.example.readtrace.ui.fragment.LibraryFragment
import com.example.readtrace.widget.CulturalPassportView
import com.example.readtrace.widget.MediaTimelineScrollView
import com.example.readtrace.widget.MindprintConstellationView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class Phase1VisualFixesTest {

    @Test
    fun `passport header shader resets paint alpha to 255`() {
        val view = CulturalPassportView(RuntimeEnvironment.getApplication())
        view.setData(
            listOf(
                Book(id = 1, title = "进击的巨人", mediaType = MediaType.ANIME, status = BookStatus.FINISHED),
            ),
            MediaType.ANIME,
        )

        val bitmap = Bitmap.createBitmap(1080, 1600, Bitmap.Config.ARGB_8888)
        val recordedShaderAlphas = mutableListOf<Int>()
        val canvas = object : Canvas(bitmap) {
            override fun drawRoundRect(rect: RectF, rx: Float, ry: Float, paint: Paint) {
                if (paint.shader != null && paint.style == Paint.Style.FILL) {
                    recordedShaderAlphas += paint.alpha
                }
                super.drawRoundRect(rect, rx, ry, paint)
            }
        }

        view.drawPassport(canvas, 1080f, 1600f, isExport = false)
        bitmap.recycle()

        assertTrue("Expected passport header shader round rect to be drawn", recordedShaderAlphas.isNotEmpty())
        assertTrue(
            "Passport header shader must draw at full opacity (255), actual=$recordedShaderAlphas",
            recordedShaderAlphas.all { it == 255 },
        )
    }

    @Test
    fun `passport stamp cards render upright without tilted rotation`() {
        val view = CulturalPassportView(RuntimeEnvironment.getApplication())
        view.setData(
            listOf(
                Book(id = 1, title = "进击的巨人 最终季 Part.2", mediaType = MediaType.ANIME, status = BookStatus.FINISHED),
                Book(id = 2, title = "辉夜大小姐想让我告白", mediaType = MediaType.ANIME, status = BookStatus.FINISHED),
                Book(id = 3, title = "夏目友人帐 陆", mediaType = MediaType.ANIME, status = BookStatus.FINISHED),
            ),
            MediaType.ANIME,
        )

        val bitmap = Bitmap.createBitmap(1080, 1600, Bitmap.Config.ARGB_8888)
        val skewedDraws = mutableListOf<Pair<Float, Float>>()
        var drawCount = 0
        val matrix = android.graphics.Matrix()
        val values = FloatArray(9)
        val canvas = object : Canvas(bitmap) {
            override fun drawRoundRect(rect: RectF, rx: Float, ry: Float, paint: Paint) {
                drawCount++
                @Suppress("DEPRECATION")
                getMatrix(matrix)
                matrix.getValues(values)
                val skewX = values[android.graphics.Matrix.MSKEW_X]
                val skewY = values[android.graphics.Matrix.MSKEW_Y]
                if (kotlin.math.abs(skewX) > 0.0001f || kotlin.math.abs(skewY) > 0.0001f) {
                    skewedDraws += skewX to skewY
                }
                super.drawRoundRect(rect, rx, ry, paint)
            }
        }

        view.drawPassport(canvas, 1080f, 1600f, isExport = false)
        bitmap.recycle()

        assertTrue("Expected passport stamp cards to be drawn", drawCount > 3)
        assertTrue(
            "Passport stamp cards should sit upright without rotation/skew, but got $skewedDraws",
            skewedDraws.isEmpty(),
        )
    }

    @Test
    fun `timeline badge keeps 10-point rating without halving`() {
        val ratedAnime = Book(
            id = 10,
            title = "EVA",
            mediaType = MediaType.ANIME,
            status = BookStatus.FINISHED,
            rating = 8.9,
        )
        val unratedMusic = Book(
            id = 11,
            title = "晴る",
            mediaType = MediaType.MUSIC,
            status = BookStatus.FINISHED,
            rating = null,
        )

        assertEquals("★ 8.9", MediaTimelineScrollView.formatTimelineFinishedBadge(ratedAnime))
        assertEquals("听完", MediaTimelineScrollView.formatTimelineFinishedBadge(unratedMusic))
    }

    @Test
    fun `library tags strip category duplicate and repeated entries`() {
        val result = LibraryFragment.deduplicatedDisplayTags(
            category = "新感觉派",
            tags = listOf("新感觉派", " 文学名著 ", "经典", "文学名著", "   "),
        )
        assertEquals(listOf("文学名著", "经典"), result)

        val noCategory = LibraryFragment.deduplicatedDisplayTags(
            category = null,
            tags = listOf("科幻", "硬科幻", "科幻"),
        )
        assertEquals(listOf("科幻", "硬科幻"), noCategory)
    }

    @Test
    fun `constellation label truncation and collision detection work as expected`() {
        assertEquals("ルバート", MindprintConstellationView.formatStarLabelTitle("ルバート", 11))
        assertEquals("新世纪福音战士最终季…", MindprintConstellationView.formatStarLabelTitle("新世纪福音战士最终季剧场版", 11))

        assertTrue(
            "Boxes within margin should be treated as overlapping",
            MindprintConstellationView.boxesOverlap(
                0f, 0f, 100f, 30f,
                104f, 0f, 200f, 30f,
                margin = 6f,
            ),
        )
        assertFalse(
            "Boxes separated beyond margin should not overlap",
            MindprintConstellationView.boxesOverlap(
                0f, 0f, 100f, 30f,
                110f, 0f, 210f, 30f,
                margin = 6f,
            ),
        )
    }
}
