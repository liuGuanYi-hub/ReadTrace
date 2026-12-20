package com.example.readtrace

import android.app.Application
import android.view.View
import android.widget.FrameLayout
import com.example.readtrace.community.repository.CommunityRepository
import com.example.readtrace.community.ui.CommunityGalleryActivity
import com.example.readtrace.model.BookStatus
import com.example.readtrace.ui.fragment.LibraryFragment
import com.example.readtrace.util.DimensionalScoringEngine
import com.example.readtrace.widget.DioramaBoxView
import com.example.readtrace.widget.GlassRefractionOverlay
import com.example.readtrace.widget.HolographicSpecularOverlayView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class Phase3And4UiFixesTest {

    @Test
    fun `library filter toggle badge tracks collapsed and active filter counts`() {
        assertEquals(
            0,
            LibraryFragment.countActiveAdvancedFilters(status = null, ratingRange = null, tag = null),
        )
        assertEquals(
            2,
            LibraryFragment.countActiveAdvancedFilters(
                status = BookStatus.FINISHED,
                ratingRange = LibraryFragment.RatingRange.RANGE_80_90,
                tag = null,
            ),
        )
        assertEquals(
            3,
            LibraryFragment.countActiveAdvancedFilters(
                status = BookStatus.READING,
                ratingRange = LibraryFragment.RatingRange.RANGE_90_PLUS,
                tag = "存在主义",
            ),
        )

        assertEquals("筛选 ▾", LibraryFragment.formatFilterToggleLabel(isExpanded = false, activeCount = 0))
        assertEquals("筛选·2 ▾", LibraryFragment.formatFilterToggleLabel(isExpanded = false, activeCount = 2))
        assertEquals("收起 ▴", LibraryFragment.formatFilterToggleLabel(isExpanded = true, activeCount = 0))
        assertEquals("收起·1 ▴", LibraryFragment.formatFilterToggleLabel(isExpanded = true, activeCount = 1))
    }

    @Test
    fun `diorama box math and optical overlay tilt sync work cleanly`() {
        assertTrue(DioramaBoxView.computeDepthFactor(0) < 0f)
        assertTrue(DioramaBoxView.computeDepthFactor(2) > DioramaBoxView.computeDepthFactor(1))
        assertTrue(DioramaBoxView.computeDepthFactor(3) > DioramaBoxView.computeDepthFactor(2))

        assertEquals(13f, DioramaBoxView.clampTilt(45f, 13f), 0.001f)
        assertEquals(-13f, DioramaBoxView.clampTilt(-45f, 13f), 0.001f)
        assertEquals(1.0f, DioramaBoxView.computeTiltScale(0f, 0f, 13f), 0.0001f)
        assertEquals(1.025f, DioramaBoxView.computeTiltScale(13f, 13f, 13f), 0.0001f)

        val ctx = RuntimeEnvironment.getApplication()
        val box = DioramaBoxView(ctx)
        val layer0 = View(ctx)
        val layer1 = View(ctx)
        val layer2 = View(ctx)
        val glass = GlassRefractionOverlay(ctx)
        val specular = HolographicSpecularOverlayView(ctx)
        val layer3Group = FrameLayout(ctx).apply {
            addView(glass)
            addView(specular)
        }
        box.addView(layer0)
        box.addView(layer1)
        box.addView(layer2)
        box.addView(layer3Group)

        box.maxParallaxTranslationDp = 8f
        box.setGyroscopeTilt(pitch = 0.5f, roll = 0.5f)
        assertTrue(box.currentTiltX < 0f)
        assertTrue(box.currentTiltY > 0f)
        assertTrue(layer0.translationX < 0f)
        assertTrue(layer2.translationX > 0f)
        assertTrue(glass.tiltFactorY > 0f)
        assertTrue(glass.tiltFactorX < 0f)
        assertEquals(8f, box.maxParallaxTranslationDp, 0.001f)

        box.resetTiltImmediate()
        assertEquals(0f, box.currentTiltX, 0.001f)
        assertEquals(0f, box.currentTiltY, 0.001f)
        assertEquals(0f, layer2.translationX, 0.001f)
        assertEquals(0f, glass.tiltFactorY, 0.001f)

        // 静止死区：角度未发生明显变化时不触发重绘链路
        assertTrue(com.example.readtrace.util.GyroscopeParallaxHelper.shouldDispatchPose(0f, 0f, Float.NaN, Float.NaN))
        assertFalse(com.example.readtrace.util.GyroscopeParallaxHelper.shouldDispatchPose(0.001f, 0.002f, 0f, 0f))
        assertTrue(com.example.readtrace.util.GyroscopeParallaxHelper.shouldDispatchPose(0.01f, 0f, 0f, 0f))

        glass.tiltFactorX = 0.001f
        assertEquals(0f, glass.tiltFactorX, 0.0001f)
    }

    @Test
    fun `community showcase and library layouts enforce Phase 3 and 4 structure without OpenGL`() {
        val galleryXml = resolveLayoutFile("activity_community_gallery.xml").readText()
        assertTrue(galleryXml.contains("androidx.recyclerview.widget.RecyclerView"))
        assertTrue(galleryXml.contains("communityShowcaseRecycler"))
        assertFalse(galleryXml.contains("GLSurfaceView"))

        val cardXml = resolveLayoutFile("item_community_showcase_card.xml")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(cardXml)
        val dioramaNodes = doc.getElementsByTagName("com.example.readtrace.widget.DioramaBoxView")
        assertEquals(1, dioramaNodes.length)
        val dioramaElement = dioramaNodes.item(0)
        var directElementChildren = 0
        for (i in 0 until dioramaElement.childNodes.length) {
            if (dioramaElement.childNodes.item(i).nodeType == org.w3c.dom.Node.ELEMENT_NODE) {
                directElementChildren++
            }
        }
        assertEquals(4, directElementChildren)
        val cardText = cardXml.readText()
        assertTrue(cardText.contains("GlassRefractionOverlay"))
        assertTrue(cardText.contains("HolographicSpecularOverlayView"))

        val libraryXml = resolveLayoutFile("fragment_library.xml").readText()
        assertTrue(libraryXml.contains("btnLibraryFilterToggle"))
        assertTrue(libraryXml.contains("libraryFilterDrawer"))
        assertTrue(libraryXml.contains("statusFilterBar"))
        assertTrue(libraryXml.contains("ratingFilterBar"))
        assertTrue(libraryXml.contains("libraryTagScroller"))

        val bookDetailXml = resolveLayoutFile("activity_book_detail.xml").readText()
        assertTrue(bookDetailXml.contains("detailCoverDiorama"))
        assertTrue(bookDetailXml.contains("detailCoverContainer"))
        assertTrue(bookDetailXml.contains("detailCoverGlassOverlay"))

        val quotePosterXml = resolveLayoutFile("activity_quote_poster.xml").readText()
        assertTrue(quotePosterXml.contains("quotePosterDiorama"))
        assertTrue(quotePosterXml.contains("posterCardContainer"))
        assertTrue(quotePosterXml.contains("quotePosterGlassOverlay"))

        val exhibition = CommunityRepository.getExhibitionById("ex-001")
        assertNotNull(exhibition)
        assertEquals(3, exhibition!!.curatedBooks.size)
        assertEquals("9.8", DimensionalScoringEngine.formatScore(exhibition.curatedBooks.first().rating!!))
        assertEquals(
            listOf("星空", "暖木", "禅意"),
            CommunityGalleryActivity.ShowcaseTheme.entries.map { it.shortLabel },
        )
    }

    private fun resolveLayoutFile(name: String): File {
        val direct = File("src/main/res/layout/$name")
        if (direct.exists()) return direct
        val fromRoot = File("app/src/main/res/layout/$name")
        assertTrue("Missing layout file: $name", fromRoot.exists())
        return fromRoot
    }
}
