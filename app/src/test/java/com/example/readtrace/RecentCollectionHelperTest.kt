package com.example.readtrace

import com.example.readtrace.model.Book
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
import com.example.readtrace.util.RecentCollectionHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class RecentCollectionHelperTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = LocalDate.of(2026, 12, 20)

    @Test
    fun `sortRecent orders by parsed timestamp desc then id desc and excludes deleted`() {
        val books = listOf(
            Book(id = 1, title = "老作品", mediaType = MediaType.BOOK, status = BookStatus.FINISHED, createdAt = "2026-09-07 10:00:00"),
            Book(id = 2, title = "同时间A", mediaType = MediaType.ANIME, status = BookStatus.FINISHED, createdAt = "2026-12-20T18:35:45+08:00"),
            Book(id = 5, title = "同时间B", mediaType = MediaType.GAME, status = BookStatus.FINISHED, createdAt = "2026-12-20T18:35:45+08:00"),
            Book(id = 9, title = "已删除", mediaType = MediaType.GAME, status = BookStatus.FINISHED, createdAt = "2026-12-20T20:00:00+08:00", isDeleted = true),
            Book(id = 3, title = "昨天", mediaType = MediaType.MOVIE, status = BookStatus.WISHLIST, createdAt = "2026-12-19T09:15:00+08:00"),
        )

        val ordered = RecentCollectionHelper.sortRecent(books, zoneId = zone)
        assertEquals(listOf(5L, 2L, 3L, 1L), ordered.map { it.id })

        val gamesOnly = RecentCollectionHelper.sortRecent(books, mediaFilter = MediaType.GAME, zoneId = zone)
        assertEquals(listOf(5L), gamesOnly.map { it.id })

        val limited = RecentCollectionHelper.sortRecent(books, limit = 2, zoneId = zone)
        assertEquals(listOf(5L, 2L), limited.map { it.id })
    }

    @Test
    fun `bucketLabel and formatAddedLabel classify dates accurately`() {
        assertEquals("今天", RecentCollectionHelper.bucketLabel("2026-12-20T18:35:45+08:00", today, zone))
        assertEquals("今天 18:35", RecentCollectionHelper.formatAddedLabel("2026-12-20T18:35:45+08:00", today, zone))
        assertEquals("昨天", RecentCollectionHelper.bucketLabel("2026-12-19T08:00:00+08:00", today, zone))
        assertEquals("昨天 08:00", RecentCollectionHelper.formatAddedLabel("2026-12-19T08:00:00+08:00", today, zone))
        assertEquals("近 7 天", RecentCollectionHelper.bucketLabel("2026-12-15", today, zone))
        assertEquals("12-15", RecentCollectionHelper.formatAddedLabel("2026-12-15", today, zone))
        assertEquals("本月", RecentCollectionHelper.bucketLabel("2026-12-01", today, zone))
        assertEquals("更早", RecentCollectionHelper.bucketLabel("2025-11-10", today, zone))
        assertEquals("2025", RecentCollectionHelper.formatShortTag("2025-11-10", today, zone))
        assertEquals("旧藏", RecentCollectionHelper.formatShortTag("", today, zone))
    }

    @Test
    fun `buildGroupedItems respects recent window by default and supports full history`() {
        val books = listOf(
            Book(id = 1, title = "A", mediaType = MediaType.ANIME, createdAt = "2026-12-20T18:00:00+08:00"),
            Book(id = 2, title = "B", mediaType = MediaType.GAME, createdAt = "2026-12-20T17:00:00+08:00"),
            Book(id = 3, title = "C", mediaType = MediaType.BOOK, createdAt = "2026-12-18T12:00:00+08:00"),
            Book(id = 4, title = "D", mediaType = MediaType.MOVIE, createdAt = "2026-11-19T12:00:00+08:00"),
        )

        val recentItems = RecentCollectionHelper.buildGroupedItems(books, today = today, zoneId = zone)
        assertEquals(5, recentItems.size)
        assertEquals(RecentCollectionHelper.ListItem.Header("今天", 2), recentItems[0])
        assertEquals(RecentCollectionHelper.ListItem.Header("近 7 天", 1), recentItems[3])

        val allItems = RecentCollectionHelper.buildGroupedItems(books, windowDays = null, today = today, zoneId = zone)
        assertEquals(7, allItems.size)
        assertEquals(RecentCollectionHelper.ListItem.Header("更早", 1), allItems[5])
        assertTrue(RecentCollectionHelper.countLastSevenDays(books, today, zone) == 3)
    }
}
