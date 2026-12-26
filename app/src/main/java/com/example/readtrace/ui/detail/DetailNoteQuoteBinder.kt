package com.example.readtrace.ui.detail

import android.app.Activity
import android.text.Layout
import android.text.StaticLayout
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.example.readtrace.AddBookActivity
import com.example.readtrace.AddNoteActivity
import com.example.readtrace.QuotePosterActivity
import com.example.readtrace.R
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.model.Book
import com.example.readtrace.model.MediaType
import com.example.readtrace.model.Note
import com.example.readtrace.model.NoteType
import com.example.readtrace.ui.AiStoryAssistantBottomSheet
import com.example.readtrace.util.ElegantChoiceDialog
import com.example.readtrace.util.ElegantConfirmDialog
import com.example.readtrace.util.HapticFeedbackEngine
import com.example.readtrace.util.PaletteExtractorHelper

/**
 * 作品详情页「简介折叠、短评轻提示与笔记列表/操作弹窗」绑定辅助（自 BookDetailActivity 抽出）。
 */
internal object DetailNoteQuoteBinder {

    private const val DESCRIPTION_COLLAPSED_LINES = 3

    fun descriptionSourceLabel(activity: Activity, sourceType: String?): String? = when (sourceType) {
        "bangumi" -> activity.getString(R.string.discover_summary_source_bangumi)
        "douban" -> activity.getString(R.string.discover_summary_source_douban)
        "steam" -> activity.getString(R.string.discover_summary_source_steam)
        "netease" -> activity.getString(R.string.discover_summary_source_netease)
        null, "" -> null
        else -> activity.getString(R.string.discover_summary_source_generic)
    }

    fun renderDescription(
        activity: Activity,
        databaseHelper: BookDatabaseHelper,
        book: Book,
        dpToPx: (Int) -> Int,
        isExpanded: () -> Boolean,
        setExpanded: (Boolean) -> Unit,
        onAiAssistantApplied: (Book) -> Unit,
    ) {
        val label = activity.findViewById<TextView>(R.id.detailDescriptionLabel)
        val btnAi = activity.findViewById<View>(R.id.btnAiStoryAssistant)
        val body = activity.findViewById<TextView>(R.id.detailDescription)
        val toggle = activity.findViewById<TextView>(R.id.detailDescriptionToggle)
        val source = activity.findViewById<TextView>(R.id.detailDescriptionSource)

        btnAi?.setOnClickListener {
            HapticFeedbackEngine.lightClick(activity)
            AiStoryAssistantBottomSheet.show(activity, book) {
                val updated = databaseHelper.getBook(book.id) ?: book
                onAiAssistantApplied(updated)
            }
        }

        val desc = book.description?.trim().orEmpty()
        val headerRow = activity.findViewById<View>(R.id.detailDescriptionHeaderRow)
        if (desc.isEmpty()) {
            label?.text = "暂无作品简介"
            headerRow?.layoutParams = (headerRow?.layoutParams as? ViewGroup.MarginLayoutParams)?.apply {
                topMargin = dpToPx(14)
            }
            body.visibility = View.GONE
            toggle.visibility = View.GONE
            source.visibility = View.GONE
            return
        }
        label?.text = activity.getString(R.string.detail_description)
        headerRow?.layoutParams = (headerRow?.layoutParams as? ViewGroup.MarginLayoutParams)?.apply {
            topMargin = dpToPx(22)
        }
        body.visibility = View.VISIBLE
        val sourceLabel = descriptionSourceLabel(activity, book.sourceType)
        source.visibility = if (sourceLabel.isNullOrBlank()) View.GONE else View.VISIBLE
        source.text = sourceLabel
        setExpanded(false)
        body.text = desc
        val toggleDescription: () -> Unit = {
            HapticFeedbackEngine.lightClick(activity)
            setExpanded(!isExpanded())
            applyDescriptionState(activity, body, toggle, isExpanded())
        }
        body.setOnClickListener { toggleDescription() }
        toggle.setOnClickListener { toggleDescription() }
        applyDescriptionState(activity, body, toggle, isExpanded())
    }

    private fun applyDescriptionState(
        activity: Activity,
        body: TextView,
        toggle: TextView,
        expanded: Boolean,
    ) {
        if (expanded) {
            body.maxLines = Int.MAX_VALUE
            body.ellipsize = null
            toggle.text = activity.getString(R.string.detail_description_collapse)
        } else {
            body.maxLines = DESCRIPTION_COLLAPSED_LINES
            body.ellipsize = TextUtils.TruncateAt.END
            toggle.text = activity.getString(R.string.detail_description_expand)
        }
        // 等本轮 layout 完成后测量：只有真实溢出才露出切换按钮
        body.post {
            toggle.visibility = if (isDescriptionOverflowing(body)) View.VISIBLE else View.GONE
        }
    }

    private fun isDescriptionOverflowing(body: TextView): Boolean {
        val text = body.text ?: return false
        if (text.isEmpty()) return false
        val width = body.width - body.paddingLeft - body.paddingRight
        if (width <= 0) return false
        return runCatching {
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, body.paint, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(body.lineSpacingExtra, body.lineSpacingMultiplier)
                .setIncludePad(body.includeFontPadding)
                .build()
            layout.lineCount > DESCRIPTION_COLLAPSED_LINES
        }.getOrDefault(false)
    }

    fun renderThoughtsHint(activity: Activity, book: Book) {
        val hint = activity.findViewById<TextView>(R.id.detailThoughtsEmptyHint) ?: return
        val thoughtsEmpty = book.shortComment.isNullOrBlank() && book.review.isNullOrBlank()
        if (thoughtsEmpty) {
            hint.visibility = View.VISIBLE
            hint.setOnClickListener {
                HapticFeedbackEngine.lightClick(activity)
                activity.startActivity(AddBookActivity.createEditIntent(activity, book.id))
            }
        } else {
            hint.visibility = View.GONE
            hint.setOnClickListener(null)
        }
    }

    fun renderNotes(
        activity: Activity,
        databaseHelper: BookDatabaseHelper,
        bookId: Long,
        currentBookProvider: () -> Book?,
        notes: List<Note>,
        posterTheme: PaletteExtractorHelper.DetailPosterTheme,
        accentTextColor: Int,
        styleNumberBadge: (TextView, Int) -> Unit,
        formatTimelineDate: (String) -> String,
        onNotesChanged: (List<Note>) -> Unit,
    ) {
        val container = activity.findViewById<LinearLayout>(R.id.detailNotesContainer)
        val emptyView = activity.findViewById<TextView>(R.id.detailNotesEmpty)
        val countView = activity.findViewById<TextView>(R.id.detailNotesCount)
        activity.findViewById<TextView>(R.id.detailMetricNotesValue)?.text =
            String.format(java.util.Locale.getDefault(), "%d", notes.size)
        container.removeAllViews()
        if (notes.isEmpty()) {
            emptyView.visibility = View.VISIBLE
            countView.visibility = View.GONE
            container.visibility = View.GONE
            return
        }

        emptyView.visibility = View.GONE
        countView.visibility = View.VISIBLE
        countView.text = "· ${notes.size} 条"
        container.visibility = View.VISIBLE
        notes.forEachIndexed { index, note ->
            val item = activity.layoutInflater.inflate(R.layout.item_detail_note, container, false)
            styleNumberBadge(item.findViewById(R.id.noteIndexBadge), index)
            item.findViewById<TextView>(R.id.noteTypeBadge).apply {
                text = note.noteType.displayName
                setTextColor(if (note.noteType == NoteType.QUOTE) accentTextColor else posterTheme.inkTertiary)
            }
            item.findViewById<TextView>(R.id.noteCreatedAt).apply {
                text = formatTimelineDate(note.createdAt)
                setTextColor(posterTheme.inkTertiary)
            }
            item.findViewById<TextView>(R.id.noteContent).apply {
                text = note.content
                setTextColor(posterTheme.inkPrimary)
            }
            val positionMeta = notePositionLabel(
                note.page,
                note.chapter,
                currentBookProvider()?.mediaType ?: MediaType.BOOK,
            )
            item.findViewById<TextView>(R.id.notePositionMeta).apply {
                text = if (positionMeta.isEmpty()) "" else "· $positionMeta"
                setTextColor(posterTheme.inkTertiary)
                visibility = if (positionMeta.isEmpty()) View.GONE else View.VISIBLE
            }
            item.setOnClickListener {
                ElegantChoiceDialog.show(
                    activity,
                    title = "笔记操作",
                    choices = listOf(
                        ElegantChoiceDialog.Choice("生成金句海报", "把这段文字做成可分享的海报"),
                        ElegantChoiceDialog.Choice("编辑笔记", "修改这条笔记的内容与出处"),
                        ElegantChoiceDialog.Choice("归档至回收站", "移入回收站，可随时恢复"),
                    ),
                    posterTheme = posterTheme,
                ) { which ->
                    when (which) {
                        0 -> {
                            currentBookProvider()?.let { book ->
                                val source = notePositionLabel(note.page, note.chapter, book.mediaType)
                                activity.startActivity(
                                    QuotePosterActivity.createIntent(
                                        activity,
                                        book.id,
                                        book.title,
                                        book.author,
                                        book.coverUrl,
                                        note.content,
                                        source.ifBlank { null },
                                    ),
                                )
                            }
                        }
                        1 -> activity.startActivity(AddNoteActivity.createEditIntent(activity, note.id))
                        2 -> confirmArchiveNote(activity, databaseHelper, bookId, note, posterTheme, onNotesChanged)
                    }
                }
            }
            item.setOnLongClickListener {
                confirmArchiveNote(activity, databaseHelper, bookId, note, posterTheme, onNotesChanged)
                true
            }
            container.addView(item)
        }
    }

    private fun confirmArchiveNote(
        activity: Activity,
        databaseHelper: BookDatabaseHelper,
        bookId: Long,
        note: Note,
        posterTheme: PaletteExtractorHelper.DetailPosterTheme,
        onNotesChanged: (List<Note>) -> Unit,
    ) {
        ElegantConfirmDialog.show(
            activity = activity,
            title = activity.getString(R.string.note_archive_confirm_title),
            message = activity.getString(R.string.note_archive_confirm_message),
            confirmText = activity.getString(R.string.action_archive),
            isDanger = true,
            posterTheme = posterTheme,
            onConfirm = {
                val archived = runCatching {
                    databaseHelper.archiveNote(note.id)
                }.getOrDefault(false)
                if (archived) {
                    Toast.makeText(activity, R.string.note_archive_success, Toast.LENGTH_SHORT).show()
                    onNotesChanged(databaseHelper.getNotes(bookId))
                } else {
                    Toast.makeText(activity, R.string.note_archive_failed, Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    internal fun notePositionLabel(page: String?, chapter: String?, mediaType: MediaType): String =
        buildList {
            val pageText = page?.trim()
            if (!pageText.isNullOrEmpty()) {
                val pageNum = pageText.toIntOrNull()
                if (pageNum != null) {
                    when (mediaType) {
                        MediaType.BOOK -> add("第 $pageNum 章")
                        MediaType.ANIME -> add("第 $pageNum 集")
                        else -> Unit
                    }
                } else {
                    add(pageText)
                }
            }
            val chapterText = chapter?.trim()
            if (!chapterText.isNullOrEmpty()) add(chapterText)
        }.joinToString(" · ")
}
