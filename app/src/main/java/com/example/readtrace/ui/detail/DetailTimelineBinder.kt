package com.example.readtrace.ui.detail

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.example.readtrace.QuotePosterActivity
import com.example.readtrace.R
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookLocation
import com.example.readtrace.model.BookOutline
import com.example.readtrace.model.MediaType
import com.example.readtrace.model.Note
import com.example.readtrace.model.ReadingSession
import com.example.readtrace.model.TimelineEventType
import com.example.readtrace.util.PaletteExtractorHelper

/**
 * 作品详情页「足迹时间轴」渲染辅助（自 BookDetailActivity 抽出）。
 */
internal object DetailTimelineBinder {

    private val LEADING_SYMBOL_REGEX = Regex("^[\\p{So}\\p{Sk}\\uFE0F\\u200D\\s]+")

    fun renderTimeline(
        activity: Activity,
        book: Book,
        sessions: List<ReadingSession>,
        notes: List<Note>,
        locations: List<BookLocation>,
        outlines: List<BookOutline>,
        filter: DetailTimelineBuilder.Filter,
        posterTheme: PaletteExtractorHelper.DetailPosterTheme,
        notePositionLabel: (String?, String?, MediaType) -> String,
        formatTimelineDate: (String) -> String,
    ) {
        val container = activity.findViewById<LinearLayout>(R.id.detailTimelineContainer)
        val emptyView = activity.findViewById<TextView>(R.id.detailTimelineEmpty)
        container.removeAllViews()

        val filteredEvents = DetailTimelineBuilder.build(
            book = book,
            sessions = sessions,
            notes = notes,
            locations = locations,
            outlines = outlines,
            filter = filter,
            notePositionLabel = notePositionLabel,
        )

        if (filteredEvents.isEmpty()) {
            emptyView.visibility = View.VISIBLE
            container.visibility = View.GONE
            return
        }

        emptyView.visibility = View.GONE
        container.visibility = View.VISIBLE

        filteredEvents.forEachIndexed { index, event ->
            val item = activity.layoutInflater.inflate(R.layout.item_timeline_node, container, false)
            item.findViewById<View>(R.id.timelineTopLine)?.setBackgroundColor(posterTheme.dividerColor)
            item.findViewById<View>(R.id.timelineBottomLine)?.setBackgroundColor(posterTheme.dividerColor)
            item.findViewById<View>(R.id.timelineNodeDot)?.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (index == 0) posterTheme.accentBadgeBg else posterTheme.inkSecondary)
            }
            val cleanTitle = event.title.replace(LEADING_SYMBOL_REGEX, "").trim()
            item.findViewById<TextView>(R.id.timelineTitle).apply {
                text = cleanTitle.ifEmpty { event.title }
                setTextColor(posterTheme.inkPrimary)
            }
            item.findViewById<TextView>(R.id.timelineTimeText).apply {
                text = if (event.pendingTime) "时间待整理" else formatTimelineDate(event.timestamp)
                setTextColor(posterTheme.inkTertiary)
            }

            if (index == 0) {
                item.findViewById<View>(R.id.timelineTopLine).visibility = View.INVISIBLE
            }
            if (index == filteredEvents.size - 1) {
                item.findViewById<View>(R.id.timelineBottomLine).visibility = View.INVISIBLE
            }

            val subView = item.findViewById<TextView>(R.id.timelineSubtitle)
            if (event.subtitle.isNullOrBlank()) {
                subView.visibility = View.GONE
            } else {
                subView.visibility = View.VISIBLE
                subView.text = event.subtitle
                subView.setTextColor(posterTheme.inkSecondary)
            }

            val contentView = item.findViewById<TextView>(R.id.timelineContent)
            if (event.content.isNullOrBlank()) {
                contentView.visibility = View.GONE
            } else {
                contentView.visibility = View.VISIBLE
                contentView.text = event.content
                contentView.setTextColor(posterTheme.inkSecondary)
            }

            val extraView = item.findViewById<TextView>(R.id.timelineExtraMeta)
            if (event.extraMeta.isNullOrBlank()) {
                extraView.visibility = View.GONE
            } else {
                extraView.visibility = View.VISIBLE
                extraView.text = event.extraMeta.replace(LEADING_SYMBOL_REGEX, "").trim()
                extraView.setTextColor(posterTheme.inkTertiary)
            }

            if (event.type == TimelineEventType.NOTE_QUOTE) {
                item.setOnClickListener {
                    activity.startActivity(
                        QuotePosterActivity.createIntent(
                            activity,
                            book.id,
                            book.title,
                            book.author,
                            book.coverUrl,
                            event.content.orEmpty(),
                            event.subtitle,
                        ),
                    )
                }
            }

            container.addView(item)
        }
    }
}
