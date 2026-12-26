package com.example.readtrace.ui.fragment

import com.example.readtrace.model.Book
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryFilterHelpersTest {

    @Test
    fun collectDynamicTagCounts_filtersYearAndWishlistAndSortsByFrequency() {
        val books = listOf(
            Book(id = 1L, title = "A", mediaType = MediaType.BOOK, tags = listOf("科幻", "2024年", "待看清单", "经典")),
            Book(id = 2L, title = "B", mediaType = MediaType.BOOK, tags = listOf("科幻", "2025", "  ")),
            Book(id = 3L, title = "C", mediaType = MediaType.BOOK, tags = listOf("治愈", "科幻")),
        )

        val counts = LibraryFilterChipsBinder.collectDynamicTagCounts(books, selectedMediaType = MediaType.BOOK)
        assertEquals(listOf("科幻" to 3, "经典" to 1, "治愈" to 1), counts)
    }

    @Test
    fun collectDynamicTagCounts_appliesAnimeWhitelistOnlyForAnime() {
        val anime = listOf(
            Book(id = 1L, title = "CLANNAD", mediaType = MediaType.ANIME, tags = listOf("京阿尼", "催泪", "校园", "治愈")),
            Book(id = 2L, title = "钢炼", mediaType = MediaType.ANIME, tags = listOf("骨头社", "热血", "治愈")),
        )

        val animeCounts = LibraryFilterChipsBinder.collectDynamicTagCounts(anime, selectedMediaType = MediaType.ANIME)
        assertEquals(listOf("治愈" to 2, "京阿尼" to 1, "催泪" to 1, "骨头社" to 1), animeCounts)

        val allCounts = LibraryFilterChipsBinder.collectDynamicTagCounts(anime, selectedMediaType = null)
        assertEquals(true, allCounts.any { it.first == "校园" })
        assertEquals(true, allCounts.any { it.first == "热血" })
    }

    @Test
    fun formatStatusLabel_andSummaries_reflectMediaAndActiveFilters() {
        assertEquals("进行中", LibraryFilterAndSelectionHelper.formatStatusLabel(null, BookStatus.READING))
        assertEquals("通关", LibraryFilterAndSelectionHelper.formatStatusLabel(MediaType.GAME, BookStatus.FINISHED))
        assertEquals("追番中", LibraryFilterAndSelectionHelper.formatStatusLabel(MediaType.ANIME, BookStatus.READING))

        assertEquals(
            "",
            LibraryFilterAndSelectionHelper.buildActiveAdvancedSummary(null, null, null, null),
        )
        assertEquals(
            "已启用：通关 · 9.0以上 · #魂系",
            LibraryFilterAndSelectionHelper.buildActiveAdvancedSummary(
                MediaType.GAME,
                BookStatus.FINISHED,
                LibraryFragment.RatingRange.RANGE_90_PLUS,
                "魂系",
            ),
        )
        assertEquals(
            "五媒介全景 · 进行中 · 评分 8.0~9.0 · 「科幻」 · 检索「三体」",
            LibraryFilterAndSelectionHelper.buildFilterSummary(
                mediaType = null,
                status = BookStatus.READING,
                ratingRange = LibraryFragment.RatingRange.RANGE_80_90,
                tag = "科幻",
                keyword = "三体",
            ),
        )
    }

    @Test
    fun pageCount_handlesBoundaryTotals() {
        assertEquals(0, LibraryPagerHelper.pageCount(0, 20))
        assertEquals(1, LibraryPagerHelper.pageCount(1, 20))
        assertEquals(1, LibraryPagerHelper.pageCount(20, 20))
        assertEquals(2, LibraryPagerHelper.pageCount(21, 20))
        assertEquals(3, LibraryPagerHelper.pageCount(41, 20))
    }
}
