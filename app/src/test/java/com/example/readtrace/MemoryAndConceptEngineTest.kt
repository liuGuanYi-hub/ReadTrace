package com.example.readtrace

import com.example.readtrace.model.Book
import com.example.readtrace.model.MediaType
import com.example.readtrace.util.BidirectionalConceptHelper
import com.example.readtrace.util.MemoryFlashbackEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class MemoryAndConceptEngineTest {

    private fun book(
        id: Long,
        title: String,
        startDate: String? = null,
        finishDate: String? = null,
        shortComment: String? = null,
        review: String? = null,
    ) = Book(
        id = id,
        title = title,
        mediaType = MediaType.BOOK,
        startDate = startDate,
        finishDate = finishDate,
        shortComment = shortComment,
        review = review,
    )

    // --- MemoryFlashbackEngine ---

    @Test
    fun `识别一年前完读的作品`() {
        val today = LocalDate.of(2026, 9, 2)
        val memories = MemoryFlashbackEngine.findFlashbacks(
            listOf(
                book(1, "百年孤独", finishDate = "2025-09-02", shortComment = "回忆没有归途"),
                book(2, "局外人", finishDate = "2025-09-03"),
            ),
            today,
        )

        assertEquals(1, memories.size)
        assertEquals("百年孤独", memories[0].book.title)
        assertEquals(1, memories[0].yearsAgo)
        assertTrue(memories[0].isFinished)
        assertEquals("回忆没有归途", memories[0].quote)
    }

    @Test
    fun `同日开读也能唤醒且当年记录不算回忆`() {
        val today = LocalDate.of(2026, 9, 2)
        val memories = MemoryFlashbackEngine.findFlashbacks(
            listOf(
                book(1, "雪国", startDate = "2024-09-02"),
                book(2, "今天刚开的书", startDate = "2026-09-02"),
            ),
            today,
        )

        assertEquals(1, memories.size)
        assertEquals("雪国", memories[0].book.title)
        assertEquals(2, memories[0].yearsAgo)
        assertTrue(!memories[0].isFinished)
    }

    @Test
    fun `最久远的记忆排在前面且文案正确`() {
        val today = LocalDate.of(2026, 6, 3)
        val memories = MemoryFlashbackEngine.findFlashbacks(
            listOf(
                book(1, "近作", finishDate = "2025-06-03"),
                book(2, "旧作", finishDate = "2021-06-03", review = "如同大学般转瞬即逝。\n第二行"),
            ),
            today,
        )

        assertEquals("旧作", memories[0].book.title)
        assertEquals(5, memories[0].yearsAgo)
        val text = MemoryFlashbackEngine.formatRibbonText(memories[0])
        assertTrue(text.contains("五年前的今天"))
        assertTrue(text.contains("《旧作》"))
        assertTrue(text.contains("如同大学般转瞬即逝。"))
    }

    // --- BidirectionalConceptHelper ---

    @Test
    fun `双链语法提取概念`() {
        val concepts = BidirectionalConceptHelper.extractConcepts(
            "这本书探讨 [[存在主义]] 与 [[虚无与救赎]]，也顺带提到 [[存在主义]]。",
        )

        assertEquals(listOf("存在主义", "虚无与救赎"), concepts)
    }

    @Test
    fun `无双链文本返回空`() {
        assertTrue(BidirectionalConceptHelper.extractConcepts("普通长评没有双链").isEmpty())
        assertTrue(BidirectionalConceptHelper.extractConcepts(null).isEmpty())
    }

    @Test
    fun `倒排索引跨媒介关联`() {
        val index = BidirectionalConceptHelper.buildConceptIndex(
            listOf(
                "1" to listOf("探讨 [[存在主义]] 的巨作", "再看 [[荒诞]]"),
                "2" to listOf("笔记：[[存在主义]] 与自由"),
                "3" to listOf("毫无概念链接"),
            ),
        )

        assertEquals(setOf("1", "2"), index["存在主义"])
        assertEquals(listOf("1"), BidirectionalConceptHelper.relatedWorkIds(index, "荒诞"))
        // 排除自身
        assertEquals(listOf("2"), BidirectionalConceptHelper.relatedWorkIds(index, "存在主义", excludeWorkId = "1"))
    }

    @Test
    fun `无侵入自动索引结合标签与笔记词自动归并跨媒介概念`() {
        val rawNoteBook = "荒原与工业美学交织，还有一丝对自由的追问。"
        val rawNoteGame = "霓虹雨夜中的赛博朋克与人工智能哲学。"
        val inputs = listOf(
            BidirectionalConceptHelper.WorkConceptInput(
                workId = "1",
                mediaType = MediaType.BOOK,
                category = "反乌托邦",
                tags = listOf("经典", "2024年", "#自由"),
                texts = listOf(rawNoteBook),
            ),
            BidirectionalConceptHelper.WorkConceptInput(
                workId = "2",
                mediaType = MediaType.GAME,
                category = "赛博朋克",
                tags = listOf("神作"),
                texts = listOf(rawNoteGame, "主角对自由与反乌托邦秩序发出质问"),
            ),
            BidirectionalConceptHelper.WorkConceptInput(
                workId = "3",
                mediaType = MediaType.ANIME,
                category = "科幻",
                tags = listOf("人工智能", "[[自由]]"),
                texts = listOf("探讨 [[自由]] 的边界"),
            ),
        )

        val result = BidirectionalConceptHelper.buildAutoConceptIndex(inputs)

        // 不修改任何原文字符串，仅在内存索引层归并
        assertTrue(!rawNoteBook.contains("[["))
        assertTrue(!rawNoteGame.contains("[["))

        // 噪声标签被过滤
        assertTrue(!result.conceptToWorkIds.containsKey("经典"))
        assertTrue(!result.conceptToWorkIds.containsKey("2024年"))
        assertTrue(!result.conceptToWorkIds.containsKey("神作"))

        // 书(标签#自由) + 游(笔记自由) + 番(显式[[自由]]) 三媒介自动收敛
        assertEquals(setOf("1", "2", "3"), result.conceptToWorkIds["自由"])
        // 书(分类反乌托邦) + 游(笔记反乌托邦) 跨媒介关联
        assertEquals(setOf("1", "2"), result.conceptToWorkIds["反乌托邦"])
        // 游(笔记人工智能) + 番(标签人工智能) 跨媒介关联
        assertEquals(setOf("2", "3"), result.conceptToWorkIds["人工智能"])

        val mediaMap = mapOf("1" to MediaType.BOOK, "2" to MediaType.GAME, "3" to MediaType.ANIME)
        val rankedForAnime = BidirectionalConceptHelper.getRankedConceptsForWork(
            workId = "3",
            result = result,
            limit = 6,
            mediaByWorkId = mediaMap,
        )
        assertTrue(rankedForAnime.first().isExplicit)
        assertEquals("自由", rankedForAnime.first().concept)
        assertEquals(3, rankedForAnime.first().crossMediaCount)
        assertTrue(rankedForAnime.any { it.concept == "人工智能" && !it.isExplicit && it.relatedWorkIds == listOf("2") })
    }

    @Test
    fun `无标签且非预设词表时能从跨作品笔记高频词自动建立概念`() {
        val inputs = listOf(
            BidirectionalConceptHelper.WorkConceptInput(
                workId = "10",
                mediaType = MediaType.BOOK,
                texts = listOf("克制的留白艺术与冷静叙述。"),
            ),
            BidirectionalConceptHelper.WorkConceptInput(
                workId = "11",
                mediaType = MediaType.MOVIE,
                texts = listOf("长镜头中的留白艺术令人震撼。"),
            ),
        )

        val result = BidirectionalConceptHelper.buildAutoConceptIndex(inputs)
        assertEquals(setOf("10", "11"), result.conceptToWorkIds["留白艺术"])
    }
}
