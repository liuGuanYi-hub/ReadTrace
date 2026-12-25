package com.example.readtrace.ui.detail

import com.example.readtrace.model.Book
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
import com.example.readtrace.model.Note
import com.example.readtrace.model.ReadingSession
import com.example.readtrace.model.TimelineEventType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailTimelineBuilderTest {

    private val sampleBook = Book(
        id = 1L,
        title = "测试书目",
        mediaType = MediaType.BOOK,
        status = BookStatus.FINISHED,
        startDate = "2026-01-10",
        finishDate = "2026年夏",
        rating = 9.0,
        review = "值得一读",
        createdAt = "2026-01-10T07:00:00",
        updatedAt = "2026-06-01T12:00:00",
    )

    private val sampleSessions = listOf(
        ReadingSession(id = 10L, bookId = 1L, durationMinutes = 45, pagesRead = "p.1-40", thought = "开篇引人入胜", createdAt = "2026-01-11T20:00:00"),
    )

    private val sampleNotes = listOf(
        Note(id = 20L, bookId = 1L, content = "一句金句", page = "42", chapter = "第一章", createdAt = "2026-01-12T21:00:00"),
    )

    @Test
    fun `build includes start session note and finish events and marks invalid finish date pending`() {
        val events = DetailTimelineBuilder.build(
            book = sampleBook,
            sessions = sampleSessions,
            notes = sampleNotes,
            locations = emptyList(),
            outlines = emptyList(),
            filter = DetailTimelineBuilder.Filter.ALL,
            notePositionLabel = { page, chapter, _ -> listOfNotNull(chapter, page?.let { "P.$it" }).joinToString(" · ") },
        )

        assertEquals(4, events.size)
        val start = events.first { it.type == TimelineEventType.START_READING }
        assertFalse(start.pendingTime)
        val finish = events.first { it.type == TimelineEventType.FINISH_REVIEW }
        assertTrue(finish.pendingTime)
        val note = events.first { it.type == TimelineEventType.NOTE_QUOTE }
        assertEquals("第一章 · P.42", note.subtitle)
    }

    @Test
    fun `build respects session and note filters`() {
        val sessionsOnly = DetailTimelineBuilder.build(
            book = sampleBook,
            sessions = sampleSessions,
            notes = sampleNotes,
            locations = emptyList(),
            outlines = emptyList(),
            filter = DetailTimelineBuilder.Filter.SESSIONS_ONLY,
            notePositionLabel = { _, _, _ -> "" },
        )
        assertEquals(listOf(TimelineEventType.READING_SESSION), sessionsOnly.map { it.type })

        val notesOnly = DetailTimelineBuilder.build(
            book = sampleBook,
            sessions = sampleSessions,
            notes = sampleNotes,
            locations = emptyList(),
            outlines = emptyList(),
            filter = DetailTimelineBuilder.Filter.NOTES_ONLY,
            notePositionLabel = { _, _, _ -> "" },
        )
        assertEquals(listOf(TimelineEventType.NOTE_QUOTE), notesOnly.map { it.type })
    }
}
