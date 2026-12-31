package com.example.readtrace.util

import android.app.Application
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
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
class ExternalSearchLinksAndOpenLibraryTest {

    @Test
    fun externalSearchAndSubjectUrlsEncodeCorrectly() {
        val doubanBook = ExternalSearchLinks.buildSearchUrl(ExternalSearchLinks.Site.DOUBAN, "三体 黑暗森林", MediaType.BOOK)
        assertEquals("https://search.douban.com/book/subject_search?search_text=%E4%B8%89%E4%BD%93%20%E9%BB%91%E6%9A%97%E6%A3%AE%E6%9E%97", doubanBook)

        val doubanGame = ExternalSearchLinks.buildSearchUrl(ExternalSearchLinks.Site.DOUBAN, "黑神话", MediaType.GAME)
        assertTrue(doubanGame.startsWith("https://www.douban.com/search?cat=3114&q="))

        val bgmSubject = ExternalSearchLinks.buildSubjectUrl(
            site = ExternalSearchLinks.Site.BANGUMI,
            title = "黑神话：悟空",
            mediaType = MediaType.GAME,
            sourceType = "bangumi",
            sourceId = "313495",
        )
        assertEquals("https://bgm.tv/subject/313495", bgmSubject)

        val bgmFallback = ExternalSearchLinks.buildSubjectUrl(
            site = ExternalSearchLinks.Site.BANGUMI,
            title = "百年孤独",
            mediaType = MediaType.BOOK,
            sourceType = "douban",
            sourceId = "6082808",
        )
        assertTrue(bgmFallback.startsWith("https://bgm.tv/subject_search/"))
        assertTrue(bgmFallback.endsWith("?cat=1"))

        assertEquals(3, ExternalSearchLinks.availableSitesFor(MediaType.BOOK).size)
        assertEquals(2, ExternalSearchLinks.availableSitesFor(MediaType.GAME).size)
    }

    @Test
    fun openLibrarySearchJsonParsesCoverAndFallbackIsbn() {
        val json = """
            {
              "docs": [
                {
                  "key": "/works/OL12345W",
                  "title": "The Three-Body Problem",
                  "author_name": ["Cixin Liu", "Ken Liu"],
                  "first_publish_year": 2008,
                  "cover_i": 8306667,
                  "subject": ["Science fiction", "Hugo Award"]
                },
                {
                  "key": "/works/OL999W",
                  "title": "Rare Indie Booklet",
                  "isbn": ["9780141036144"]
                }
              ]
            }
        """.trimIndent()
        val items = OpenLibraryClient.parseSearchJson(json)
        assertNotNull(items)
        assertEquals(2, items!!.size)
        assertEquals(12345L, items[0].id)
        assertEquals("Cixin Liu / Ken Liu", items[0].creator)
        assertEquals("2008", items[0].date)
        assertEquals("https://covers.openlibrary.org/b/id/8306667-L.jpg?default=false", items[0].coverUrl)
        assertEquals(OpenLibraryClient.SOURCE_OPENLIBRARY, items[0].source)
        assertEquals("https://covers.openlibrary.org/b/isbn/9780141036144-L.jpg?default=false", items[1].coverUrl)
    }

    @Test
    fun animeCoverNeedsCoverRecognizesCloudAndBundledKeys() {
        assertTrue(AnimeCoverScraperHelper.needsCover(null))
        assertTrue(AnimeCoverScraperHelper.needsCover("   "))
        assertFalse(AnimeCoverScraperHelper.needsCover("https://lain.bgm.tv/pic/cover/l/a.jpg"))
        assertFalse(AnimeCoverScraperHelper.needsCover("covers/book_123.jpg"))
        assertFalse(AnimeCoverScraperHelper.needsCover("rtcover://abc123def456"))
        assertFalse(AnimeCoverScraperHelper.needsCover("file:///android_asset/covers/a.webp"))

        val books = listOf(
            Book(title = "A", status = BookStatus.WISHLIST, mediaType = MediaType.BOOK, coverUrl = null),
            Book(title = "B", status = BookStatus.WISHLIST, mediaType = MediaType.BOOK, coverUrl = "rtcover://12345678"),
            Book(title = "C", status = BookStatus.WISHLIST, mediaType = MediaType.GAME, coverUrl = ""),
        )
        assertEquals(2, AnimeCoverScraperHelper.countMissingCovers(books))
        assertEquals(1, AnimeCoverScraperHelper.countMissingCovers(books, MediaType.BOOK))
        assertEquals(1, AnimeCoverScraperHelper.countMissingCovers(books, MediaType.GAME))
    }
}
