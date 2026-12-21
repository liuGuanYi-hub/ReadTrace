package com.example.readtrace.ui.fragment

import com.example.readtrace.model.Book
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LibraryBatchStatusTest {

    @Test
    fun resolveBatchMediaType_returnsCommonTypeOrNullWhenMixed() {
        val anime1 = Book(id = 1L, title = "进击的巨人", mediaType = MediaType.ANIME)
        val anime2 = Book(id = 2L, title = "进击的巨人 第二季", mediaType = MediaType.ANIME)
        val book1 = Book(id = 3L, title = "追风筝的人", mediaType = MediaType.BOOK)

        assertNull(LibraryFragment.resolveBatchMediaType(emptyList()))
        assertEquals(MediaType.ANIME, LibraryFragment.resolveBatchMediaType(listOf(anime1)))
        assertEquals(MediaType.ANIME, LibraryFragment.resolveBatchMediaType(listOf(anime1, anime2)))
        assertNull(LibraryFragment.resolveBatchMediaType(listOf(anime1, book1)))
    }

    @Test
    fun buildBatchStatusUpdates_skipsUnchangedAndPreservesExistingDates() {
        val wishlistAnime = Book(id = 1L, title = "巨人1", mediaType = MediaType.ANIME, status = BookStatus.WISHLIST)
        val alreadyFinished = Book(
            id = 2L,
            title = "巨人2",
            mediaType = MediaType.ANIME,
            status = BookStatus.FINISHED,
            finishDate = "2025-01-01",
        )
        val readingWithFinishDate = Book(
            id = 3L,
            title = "巨人3",
            mediaType = MediaType.ANIME,
            status = BookStatus.READING,
            finishDate = "2024-06-15",
        )

        val updates = LibraryFragment.buildBatchStatusUpdates(
            books = listOf(wishlistAnime, alreadyFinished, readingWithFinishDate),
            newStatus = BookStatus.FINISHED,
            today = "2026-12-21",
        )

        assertEquals(2, updates.size)
        assertEquals(1L, updates[0].id)
        assertEquals(BookStatus.FINISHED, updates[0].status)
        assertEquals("2026-12-21", updates[0].finishDate)

        assertEquals(3L, updates[1].id)
        assertEquals(BookStatus.FINISHED, updates[1].status)
        assertEquals("2024-06-15", updates[1].finishDate)
    }

    @Test
    fun applyStatusToBook_setsStartDateOnlyWhenBlankOnReading() {
        val blank = Book(id = 10L, title = "影之刃零", mediaType = MediaType.GAME, status = BookStatus.WISHLIST)
        val updated = LibraryFragment.applyStatusToBook(blank, BookStatus.READING, "2026-12-21")
        assertEquals("2026-12-21", updated.startDate)

        val existing = blank.copy(startDate = "2026-11-01")
        val kept = LibraryFragment.applyStatusToBook(existing, BookStatus.READING, "2026-12-21")
        assertEquals("2026-11-01", kept.startDate)
    }
}
