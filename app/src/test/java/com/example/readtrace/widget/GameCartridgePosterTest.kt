package com.example.readtrace.widget

import com.example.readtrace.model.Book
import com.example.readtrace.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Test

class GameCartridgePosterTest {

    @Test
    fun resolveSerialCode_padsPositiveAndClampsNonPositive() {
        assertEquals("RT-0042", GameCartridgePosterView.resolveSerialCode(42L))
        assertEquals("RT-0000", GameCartridgePosterView.resolveSerialCode(0L))
        assertEquals("RT-0000", GameCartridgePosterView.resolveSerialCode(-7L))
        assertEquals("RT-12345", GameCartridgePosterView.resolveSerialCode(12345L))
    }

    @Test
    fun resolveDisplayDate_prefersFinishThenStartThenCreated() {
        val finished = Book(
            id = 1L,
            title = "明末：渊虚之羽",
            mediaType = MediaType.GAME,
            startDate = "2026-06-01",
            finishDate = "2026-07-18",
            createdAt = "2026-05-20 12:00:00",
        )
        assertEquals("2026.07.18", GameCartridgePosterView.resolveDisplayDate(finished))

        val startedOnly = finished.copy(finishDate = null)
        assertEquals("2026.06.01", GameCartridgePosterView.resolveDisplayDate(startedOnly))

        val createdOnly = finished.copy(finishDate = " ", startDate = "")
        assertEquals("2026.05.20", GameCartridgePosterView.resolveDisplayDate(createdOnly))

        val emptyDate = finished.copy(finishDate = null, startDate = null, createdAt = "")
        assertEquals("—", GameCartridgePosterView.resolveDisplayDate(emptyDate))
    }

    @Test
    fun resolveCommentText_fallsBackFromShortToReviewToDefault() {
        val withShort = Book(
            id = 2L,
            title = "黑神话：悟空",
            mediaType = MediaType.GAME,
            shortComment = "棒挥八十一难",
            review = "长评内容",
        )
        assertEquals("棒挥八十一难", GameCartridgePosterView.resolveCommentText(withShort))

        val withReview = withShort.copy(shortComment = "  ")
        assertEquals("长评内容", GameCartridgePosterView.resolveCommentText(withReview))

        val empty = withShort.copy(shortComment = null, review = null)
        assertEquals(MediaType.GAME.getDefaultQuote(), GameCartridgePosterView.resolveCommentText(empty))
    }

    @Test
    fun smartDefaultFocalY_shiftsUpForPortraitCovers() {
        val portrait = GameCartridgePosterView.smartDefaultFocalY(600, 900, 300f, 300f)
        assertEquals(GameCartridgePosterView.DEFAULT_PORTRAIT_FOCAL_Y, portrait, 0.001f)

        val landscape = GameCartridgePosterView.smartDefaultFocalY(1600, 900, 300f, 300f)
        assertEquals(0.5f, landscape, 0.001f)
    }
}
