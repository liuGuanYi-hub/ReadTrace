package com.example.readtrace.util

import android.app.Application
import android.content.Context
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.data.TABLE_BOOKS
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PersonalizedRecommendationEngineTest {

    private lateinit var context: Context
    private lateinit var db: BookDatabaseHelper

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        db = BookDatabaseHelper.getInstance(context)
        db.writableDatabase.delete(TABLE_BOOKS, null, null)
    }

    @After
    fun tearDown() {
        db.writableDatabase.delete(TABLE_BOOKS, null, null)
    }

    @Test
    fun `cold start on empty library falls back to BOOK and non-empty curated recommendations`() {
        val taste = PersonalizedRecommendationEngine.analyzeUserTaste(context)
        assertTrue(taste.topTags.isEmpty())
        assertEquals(MediaType.BOOK, taste.dominantMediaType)
        assertEquals(0, taste.highlyRatedCount)

        val recs = PersonalizedRecommendationEngine.getCuratedRecommendations(context, taste)
        assertEquals(8, recs.size)
        assertTrue(recs.all { !it.isFromAi })
    }

    @Test
    fun `dominant media type follows user highly rated or finished works`() {
        repeat(3) { idx ->
            db.insertBook(
                Book(
                    title = "测试游戏$idx",
                    mediaType = MediaType.GAME,
                    status = BookStatus.FINISHED,
                    rating = 9.0,
                ),
            )
        }
        db.insertBook(
            Book(
                title = "测试书籍",
                mediaType = MediaType.BOOK,
                status = BookStatus.FINISHED,
                rating = 8.5,
            ),
        )

        val taste = PersonalizedRecommendationEngine.analyzeUserTaste(context)
        assertEquals(MediaType.GAME, taste.dominantMediaType)
        assertEquals(4, taste.highlyRatedCount)
    }

    @Test
    fun `recommendations deduplicate existing works case-insensitively`() {
        db.insertBook(Book(title = "虫师", mediaType = MediaType.ANIME, status = BookStatus.FINISHED, rating = 9.6))
        db.insertBook(Book(title = "夏目友人帐", mediaType = MediaType.ANIME, status = BookStatus.WISHLIST))

        val taste = PersonalizedRecommendationEngine.analyzeUserTaste(context)
        val recs = PersonalizedRecommendationEngine.getCuratedRecommendations(context, taste)
        val titles = recs.map { it.title }
        assertFalse("已收藏作品不得重复推荐: 虫师", titles.contains("虫师"))
        assertFalse("已收录心愿单作品不得重复推荐: 夏目友人帐", titles.contains("夏目友人帐"))
    }

    @Test
    fun `top tags weight matching curated works higher and cap results at 8`() {
        db.insertBook(
            Book(
                title = "我的科幻笔记",
                mediaType = MediaType.BOOK,
                status = BookStatus.FINISHED,
                rating = 9.2,
                tags = listOf("#科幻", "赛博朋克"),
                shortComment = "非常喜欢的科幻与赛博朋克作品",
            ),
        )
        val taste = PersonalizedRecommendationEngine.analyzeUserTaste(context)
        assertTrue(taste.topTags.any { it.first == "科幻" })
        assertTrue(taste.topTags.any { it.first == "赛博朋克" })

        val recs = PersonalizedRecommendationEngine.getCuratedRecommendations(context, taste)
        assertEquals(8, recs.size)
        val topTitle = recs.first().title
        assertTrue(
            "预期科幻/赛博朋克权重作品排首，实际为 $topTitle",
            recs.first().tags.any { it == "科幻" || it == "赛博朋克" },
        )
        assertTrue(recs.first().matchReason.contains("基于你喜爱的"))
    }

    @Test
    fun `deleted books and low-rated wishlist items are excluded from taste profile`() {
        db.insertBook(
            Book(
                title = "低分搁置",
                mediaType = MediaType.MUSIC,
                status = BookStatus.WISHLIST,
                rating = 4.0,
                tags = listOf("冷门标签"),
            ),
        )
        val deletedId = db.insertBook(
            Book(
                title = "已删科幻",
                mediaType = MediaType.MOVIE,
                status = BookStatus.FINISHED,
                rating = 9.9,
                tags = listOf("已删标签"),
            ),
        )
        db.archiveBook(deletedId)

        val taste = PersonalizedRecommendationEngine.analyzeUserTaste(context)
        assertEquals(0, taste.highlyRatedCount)
        assertTrue(taste.topTags.isEmpty())
    }

    @Test
    fun `curated recommendations keep unique titles`() {
        val taste = PersonalizedRecommendationEngine.analyzeUserTaste(context)
        val recs = PersonalizedRecommendationEngine.getCuratedRecommendations(context, taste)
        assertEquals(recs.size, recs.map { it.title }.toSet().size)
    }
}
