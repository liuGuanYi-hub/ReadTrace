package com.example.readtrace.util

import com.example.readtrace.model.Book
import com.example.readtrace.model.MediaType
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * 「近期收藏」排序、时间解析与分组工具。
 *
 * 作品 `createdAt` 可能混用 ISO-8601 带时区格式（新写入）、`yyyy-MM-dd HH:mm:ss`
 * 或纯日期 `yyyy-MM-dd`（早期导入），统一解析为毫秒时间戳后降序排列，并用 `id DESC` 兜底，
 * 避免纯字符串比较因小数位或时区格式不同导致错序。
 */
object RecentCollectionHelper {

    private val spaceDateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private val spaceMinuteFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    private val hourMinuteFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val monthDayFormatter = DateTimeFormatter.ofPattern("MM-dd")

    data class ParsedTime(
        val epochMillis: Long,
        val date: LocalDate,
        val hasTime: Boolean,
        val timeText: String,
    )

    sealed class ListItem {
        data class Header(val title: String, val count: Int) : ListItem()
        data class WorkRow(val book: Book, val timeLabel: String) : ListItem()
    }

    fun parseAddedTime(raw: String?, zoneId: ZoneId = ZoneId.systemDefault()): ParsedTime? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null

        runCatching { OffsetDateTime.parse(text) }.getOrNull()?.let { odt ->
            val local = odt.atZoneSameInstant(zoneId).toLocalDateTime()
            return ParsedTime(
                epochMillis = odt.toInstant().toEpochMilli(),
                date = local.toLocalDate(),
                hasTime = true,
                timeText = local.format(hourMinuteFormatter),
            )
        }

        runCatching { Instant.parse(text) }.getOrNull()?.let { inst ->
            val local = inst.atZone(zoneId).toLocalDateTime()
            return ParsedTime(
                epochMillis = inst.toEpochMilli(),
                date = local.toLocalDate(),
                hasTime = true,
                timeText = local.format(hourMinuteFormatter),
            )
        }

        listOf(
            DateTimeFormatter.ISO_LOCAL_DATE_TIME,
            spaceDateTimeFormatter,
            spaceMinuteFormatter,
        ).forEach { fmt ->
            runCatching { LocalDateTime.parse(text, fmt) }.getOrNull()?.let { ldt ->
                return ParsedTime(
                    epochMillis = ldt.atZone(zoneId).toInstant().toEpochMilli(),
                    date = ldt.toLocalDate(),
                    hasTime = true,
                    timeText = ldt.format(hourMinuteFormatter),
                )
            }
        }

        runCatching { LocalDate.parse(text.take(10)) }.getOrNull()?.let { ld ->
            return ParsedTime(
                epochMillis = ld.atStartOfDay(zoneId).toInstant().toEpochMilli(),
                date = ld,
                hasTime = false,
                timeText = "",
            )
        }

        return null
    }

    fun parseAddedEpochMillis(raw: String?, zoneId: ZoneId = ZoneId.systemDefault()): Long =
        parseAddedTime(raw, zoneId)?.epochMillis ?: 0L

    const val DEFAULT_RECENT_DAYS = 30

    fun sortRecent(
        books: List<Book>,
        mediaFilter: MediaType? = null,
        windowDays: Int? = null,
        limit: Int? = null,
        today: LocalDate = LocalDate.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<Book> {
        val sorted = books
            .asSequence()
            .filter { !it.isDeleted }
            .filter { mediaFilter == null || it.mediaType == mediaFilter }
            .filter { book ->
                if (windowDays == null) return@filter true
                val parsed = parseAddedTime(book.createdAt, zoneId) ?: return@filter false
                ChronoUnit.DAYS.between(parsed.date, today) in 0L until windowDays.toLong()
            }
            .sortedWith(
                compareByDescending<Book> { parseAddedEpochMillis(it.createdAt, zoneId) }
                    .thenByDescending { it.id },
            )
            .toList()
        return if (limit != null) sorted.take(limit) else sorted
    }

    fun bucketLabel(
        raw: String?,
        today: LocalDate = LocalDate.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        val parsed = parseAddedTime(raw, zoneId) ?: return "更早"
        val days = ChronoUnit.DAYS.between(parsed.date, today)
        return when {
            days <= 0L -> "今天"
            days == 1L -> "昨天"
            days in 2L..6L -> "近 7 天"
            parsed.date.year == today.year && parsed.date.monthValue == today.monthValue -> "本月"
            else -> "更早"
        }
    }

    fun formatAddedLabel(
        raw: String?,
        today: LocalDate = LocalDate.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        val parsed = parseAddedTime(raw, zoneId) ?: return "早期记录"
        val days = ChronoUnit.DAYS.between(parsed.date, today)
        return when {
            days == 0L -> if (parsed.hasTime) "今天 ${parsed.timeText}" else "今天"
            days == 1L -> if (parsed.hasTime) "昨天 ${parsed.timeText}" else "昨天"
            parsed.date.year == today.year -> parsed.date.format(monthDayFormatter)
            else -> parsed.date.toString()
        }
    }

    fun formatShortTag(
        raw: String?,
        today: LocalDate = LocalDate.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        val parsed = parseAddedTime(raw, zoneId) ?: return "旧藏"
        val days = ChronoUnit.DAYS.between(parsed.date, today)
        return when {
            days <= 0L -> "今天"
            days == 1L -> "昨天"
            parsed.date.year == today.year -> parsed.date.format(monthDayFormatter)
            else -> "${parsed.date.year}"
        }
    }

    fun buildGroupedItems(
        books: List<Book>,
        mediaFilter: MediaType? = null,
        windowDays: Int? = DEFAULT_RECENT_DAYS,
        today: LocalDate = LocalDate.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<ListItem> {
        val ordered = sortRecent(
            books,
            mediaFilter = mediaFilter,
            windowDays = windowDays,
            today = today,
            zoneId = zoneId,
        )
        if (ordered.isEmpty()) return emptyList()

        val groups = LinkedHashMap<String, MutableList<Book>>()
        ordered.forEach { book ->
            val bucket = bucketLabel(book.createdAt, today, zoneId)
            groups.getOrPut(bucket) { mutableListOf() }.add(book)
        }

        val items = mutableListOf<ListItem>()
        groups.forEach { (bucket, list) ->
            items.add(ListItem.Header(bucket, list.size))
            list.forEach { book ->
                items.add(ListItem.WorkRow(book, formatAddedLabel(book.createdAt, today, zoneId)))
            }
        }
        return items
    }

    fun countLastSevenDays(
        books: List<Book>,
        today: LocalDate = LocalDate.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Int {
        return books.count { book ->
            if (book.isDeleted) return@count false
            val parsed = parseAddedTime(book.createdAt, zoneId) ?: return@count false
            ChronoUnit.DAYS.between(parsed.date, today) in 0L..6L
        }
    }
}
