package com.example.readtrace.util

import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.model.MilestoneBadge
import kotlin.math.min

object MilestoneBadgeHelper {

    fun calculateBadges(databaseHelper: BookDatabaseHelper): List<MilestoneBadge> {
        val finishedCount = databaseHelper.getTotalFinishedBooksCount()
        val totalBooksCount = databaseHelper.getTotalBooksCount()
        val notesCount = databaseHelper.getTotalNotesCount()
        val categoriesCount = databaseHelper.getUniqueCategoriesCount()
        val highRatingCount = databaseHelper.getHighRatingBooksCount()

        return listOf(
            // 维度一：书卷浩瀚 (已读书籍)
            createBadge(
                id = "finish_1",
                category = "阅读数量",
                title = "读完 1 本书",
                description = "读完第 1 本书",
                iconEmoji = "📖",
                current = finishedCount,
                max = 1,
            ),
            createBadge(
                id = "finish_5",
                category = "阅读数量",
                title = "读完 5 本书",
                description = "累计读完 5 本书",
                iconEmoji = "📚",
                current = finishedCount,
                max = 5,
            ),
            createBadge(
                id = "finish_10",
                category = "阅读数量",
                title = "读完 10 本书",
                description = "累计读完 10 本书",
                iconEmoji = "🔖",
                current = finishedCount,
                max = 10,
            ),
            createBadge(
                id = "finish_30",
                category = "阅读数量",
                title = "读完 30 本书",
                description = "累计读完 30 本书",
                iconEmoji = "🏅",
                current = finishedCount,
                max = 30,
            ),

            // 维度二：摘录笔记
            createBadge(
                id = "notes_1",
                category = "摘录笔记",
                title = "第 1 条笔记",
                description = "记录第 1 条摘录或随想",
                iconEmoji = "✍️",
                current = notesCount,
                max = 1,
            ),
            createBadge(
                id = "notes_10",
                category = "摘录笔记",
                title = "10 条笔记",
                description = "累计记录 10 条摘录或随想",
                iconEmoji = "📝",
                current = notesCount,
                max = 10,
            ),
            createBadge(
                id = "notes_50",
                category = "摘录笔记",
                title = "50 条笔记",
                description = "累计记录 50 条摘录或随想",
                iconEmoji = "💡",
                current = notesCount,
                max = 50,
            ),

            // 维度三：收藏广度
            createBadge(
                id = "books_10",
                category = "收藏广度",
                title = "收录 10 本",
                description = "书架收录达到 10 本书",
                iconEmoji = "🔖",
                current = totalBooksCount,
                max = 10,
            ),
            createBadge(
                id = "categories_3",
                category = "收藏广度",
                title = "跨 3 个分类",
                description = "涉及 3 个及以上不同分类",
                iconEmoji = "🧭",
                current = categoriesCount,
                max = 3,
            ),
            createBadge(
                id = "high_rating_5",
                category = "收藏广度",
                title = "5 本高分",
                description = "为 5 本书打出 9.0 分以上评价",
                iconEmoji = "🌟",
                current = highRatingCount,
                max = 5,
            ),
        )
    }

    private fun createBadge(
        id: String,
        category: String,
        title: String,
        description: String,
        iconEmoji: String,
        current: Int,
        max: Int,
    ): MilestoneBadge {
        val safeCurrent = min(current, max)
        return MilestoneBadge(
            id = id,
            category = category,
            title = title,
            description = description,
            iconEmoji = iconEmoji,
            currentProgress = safeCurrent,
            maxProgress = max,
            isUnlocked = current >= max,
        )
    }
}
