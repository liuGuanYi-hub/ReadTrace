package com.example.readtrace.ui.detail

import com.example.readtrace.model.Book
import com.example.readtrace.model.BookLocation
import com.example.readtrace.model.BookOutline
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
import com.example.readtrace.model.Note
import com.example.readtrace.model.ReadingSession
import com.example.readtrace.model.TimelineEvent
import com.example.readtrace.model.TimelineEventType
import java.util.Locale

/**
 * 作品详情页时间轴事件纯构造器（自 BookDetailActivity 抽离）。
 * 零 View / Context 依赖，可直接走 JVM 单测回归。
 */
internal object DetailTimelineBuilder {

    enum class Filter {
        ALL,
        SESSIONS_ONLY,
        NOTES_ONLY,
    }

    private val TIMELINE_DATE_PATTERN = Regex("""\d{4}-\d{2}-\d{2}""")

    fun build(
        book: Book,
        sessions: List<ReadingSession>,
        notes: List<Note>,
        locations: List<BookLocation>,
        outlines: List<BookOutline>,
        filter: Filter,
        notePositionLabel: (page: String?, chapter: String?, mediaType: MediaType) -> String,
    ): List<TimelineEvent> {
        val events = mutableListOf<TimelineEvent>()

        val startTitle = when (book.mediaType) {
            MediaType.BOOK -> "启程 · 翻开扉页"
            MediaType.ANIME -> "启程 · 点开第一话"
            MediaType.MOVIE -> "启程 · 熄灯开场"
            MediaType.GAME -> "启程 · 开机启程"
            MediaType.MUSIC -> "启程 · 戴上耳机开听"
        }
        val startContent = when (book.mediaType) {
            MediaType.BOOK -> "初读期待与相遇"
            MediaType.ANIME -> "初看期待与相遇"
            MediaType.MOVIE -> "初看期待与相遇"
            MediaType.GAME -> "初玩期待与相遇"
            MediaType.MUSIC -> "初听期待与相遇"
        }
        val focusVerb = when (book.mediaType) {
            MediaType.BOOK -> "阅读"
            MediaType.ANIME -> "追番"
            MediaType.MOVIE -> "观影"
            MediaType.GAME -> "游玩"
            MediaType.MUSIC -> "聆听"
        }
        val progressPrefix = if (book.mediaType == MediaType.BOOK) "读至" else "进度"
        val outlineIcon = book.mediaType.emoji
        val outlineUnit = when (book.mediaType) {
            MediaType.BOOK -> "章"
            MediaType.ANIME -> "话"
            MediaType.MOVIE -> "幕"
            MediaType.GAME -> "章"
            MediaType.MUSIC -> "首"
        }
        val outlineSubtitle = when (book.mediaType) {
            MediaType.BOOK -> "全书大纲脉络"
            MediaType.ANIME -> "全剧集脉络"
            MediaType.MOVIE -> "全片脉络"
            MediaType.GAME -> "全程流程脉络"
            MediaType.MUSIC -> "全曲目脉络"
        }
        val finishTitle = when (book.mediaType) {
            MediaType.BOOK -> "终章 · 全书完读复盘"
            MediaType.ANIME -> "终章 · 全剧补完复盘"
            MediaType.MOVIE -> "落幕 · 观影终章复盘"
            MediaType.GAME -> "终章 · 全作通关复盘"
            MediaType.MUSIC -> "终章 · 全曲听完复盘"
        }

        if (!book.startDate.isNullOrBlank()) {
            val startDate = book.startDate.trim()
            val startValid = TIMELINE_DATE_PATTERN.matches(startDate)
            events.add(
                TimelineEvent(
                    id = "start_${book.id}",
                    type = TimelineEventType.START_READING,
                    timestamp = if (startValid) "${startDate}T08:00:00" else book.createdAt,
                    title = startTitle,
                    subtitle = "当前状态：${book.mediaType.getStatusLabel(book.status)} · 载体：${book.mediaType.displayName}",
                    content = startContent,
                    extraMeta = book.category?.let { "分类：$it" },
                    pendingTime = !startValid,
                ),
            )
        }

        sessions.forEach { session ->
            events.add(
                TimelineEvent(
                    id = "session_${session.id}",
                    type = TimelineEventType.READING_SESSION,
                    timestamp = session.createdAt,
                    title = "专注$focusVerb ${session.durationMinutes} 分钟",
                    subtitle = session.pagesRead?.takeIf { it.isNotBlank() }?.let { "$progressPrefix：$it" },
                    content = session.thought,
                    extraMeta = "打卡记录",
                    rawId = session.id,
                ),
            )
        }

        notes.forEach { note ->
            val positionMeta = notePositionLabel(note.page, note.chapter, book.mediaType)
            events.add(
                TimelineEvent(
                    id = "note_${note.id}",
                    type = TimelineEventType.NOTE_QUOTE,
                    timestamp = note.createdAt,
                    title = "[${note.noteType.displayName}] 灵感火花",
                    subtitle = positionMeta.takeIf { it.isNotEmpty() },
                    content = note.content,
                    extraMeta = "点击制作金句海报",
                    rawId = note.id,
                ),
            )
        }

        locations.forEach { loc ->
            events.add(
                TimelineEvent(
                    id = "loc_${loc.id}",
                    type = TimelineEventType.LOCATION_DISCOVERED,
                    timestamp = loc.createdAt,
                    title = "空间地点：${loc.name}",
                    subtitle = loc.locationType + (loc.coordinates?.let { " · $it" } ?: ""),
                    content = loc.description,
                    extraMeta = loc.significance?.let { "象征：$it" },
                    rawId = loc.id,
                ),
            )
        }

        outlines.forEach { outline ->
            events.add(
                TimelineEvent(
                    id = "outline_${outline.id}",
                    type = TimelineEventType.OUTLINE_CHAPTER,
                    timestamp = outline.createdAt,
                    title = "$outlineIcon 第 ${outline.chapterOrder} $outlineUnit：${outline.title}",
                    subtitle = outlineSubtitle,
                    content = outline.summary,
                    extraMeta = outline.keyTakeaways?.let { "思想精髓：$it" },
                    rawId = outline.id,
                ),
            )
        }

        if (!book.finishDate.isNullOrBlank() || book.status == BookStatus.FINISHED) {
            val finishDate = book.finishDate?.trim()
            val finishValid = finishDate != null && TIMELINE_DATE_PATTERN.matches(finishDate)
            events.add(
                TimelineEvent(
                    id = "finish_${book.id}",
                    type = TimelineEventType.FINISH_REVIEW,
                    timestamp = if (finishValid) "${finishDate}T23:59:59" else book.updatedAt,
                    title = finishTitle,
                    subtitle = book.rating?.let { "个人评分：${String.format(Locale.getDefault(), "%.1f", it)} / 10" } ?: book.mediaType.finishedLabel,
                    content = book.review?.takeIf { it.isNotBlank() } ?: book.shortComment,
                    extraMeta = "书摘与笔记",
                    pendingTime = book.finishDate != null && !finishValid,
                ),
            )
        }

        events.sort()
        return when (filter) {
            Filter.ALL -> events
            Filter.SESSIONS_ONLY -> events.filter { it.type == TimelineEventType.READING_SESSION }
            Filter.NOTES_ONLY -> events.filter { it.type == TimelineEventType.NOTE_QUOTE }
        }
    }
}
