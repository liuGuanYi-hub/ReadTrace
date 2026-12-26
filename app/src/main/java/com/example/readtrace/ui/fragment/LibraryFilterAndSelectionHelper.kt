package com.example.readtrace.ui.fragment

import android.content.Context
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.example.readtrace.R
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
import com.example.readtrace.util.MotionTokens
import com.example.readtrace.util.PinyinSearchHelper
import com.example.readtrace.util.ThemeHelper

/**
 * 藏库页「筛选条件匹配、抽屉状态、摘要文案与多选底栏状态」辅助（自 LibraryFragment 抽出）。
 */
internal object LibraryFilterAndSelectionHelper {

    fun filterBooks(
        books: List<Book>,
        mediaType: MediaType?,
        status: BookStatus?,
        ratingRange: LibraryFragment.RatingRange?,
        keyword: String,
    ): List<Book> = books.filter { book ->
        val matchesMedia = mediaType == null || book.mediaType == mediaType
        val matchesStatus = status == null || book.status == status
        val matchesRating = ratingRange == null || ratingRange.matches(book.rating)
        val matchesKeyword = keyword.isEmpty() || PinyinSearchHelper.matchesBook(book, keyword)
        matchesMedia && matchesStatus && matchesRating && matchesKeyword
    }

    fun formatStatusLabel(mediaType: MediaType?, status: BookStatus): String =
        if (mediaType == null) {
            when (status) {
                BookStatus.READING -> "进行中"
                BookStatus.FINISHED -> "已完成"
                BookStatus.WISHLIST -> "愿望单"
                else -> status.displayName
            }
        } else {
            status.getDisplayName(mediaType)
        }

    fun buildActiveAdvancedSummary(
        mediaType: MediaType?,
        status: BookStatus?,
        ratingRange: LibraryFragment.RatingRange?,
        tag: String?,
    ): String {
        val parts = mutableListOf<String>()
        status?.let { parts += formatStatusLabel(mediaType, it) }
        ratingRange?.let { parts += it.label }
        tag?.let { parts += "#$it" }
        return if (parts.isEmpty()) "" else "已启用：${parts.joinToString(" · ")}"
    }

    fun buildFilterSummary(
        mediaType: MediaType?,
        status: BookStatus?,
        ratingRange: LibraryFragment.RatingRange?,
        tag: String?,
        keyword: String,
    ): String {
        val parts = mutableListOf<String>()
        parts += mediaType?.displayName ?: "五媒介全景"
        status?.let { parts += formatStatusLabel(mediaType, it) }
        ratingRange?.let { parts += "评分 ${it.label}" }
        tag?.let { parts += "「$it」" }
        if (keyword.isNotEmpty()) parts += "检索「$keyword」"
        return parts.joinToString(" · ")
    }

    fun updateFilterDrawerState(
        ctx: Context,
        headerPanel: ViewGroup,
        drawer: View,
        toggleButton: TextView,
        resetRow: View,
        activeSummaryView: TextView,
        isExpanded: Boolean,
        mediaType: MediaType?,
        status: BookStatus?,
        ratingRange: LibraryFragment.RatingRange?,
        tag: String?,
        animate: Boolean,
    ) {
        if (animate && headerPanel.isLaidOut) {
            val transition = AutoTransition().apply {
                duration = MotionTokens.Duration.QUICK
                interpolator = MotionTokens.Easing.STANDARD
            }
            TransitionManager.beginDelayedTransition(headerPanel, transition)
        }
        drawer.visibility = if (isExpanded) View.VISIBLE else View.GONE

        val activeCount = LibraryFragment.countActiveAdvancedFilters(status, ratingRange, tag)
        toggleButton.text = LibraryFragment.formatFilterToggleLabel(isExpanded, activeCount)
        val highlightToggle = isExpanded || activeCount > 0
        toggleButton.setBackgroundResource(
            if (highlightToggle) R.drawable.bg_status_chip_selected else R.drawable.bg_status_chip,
        )
        toggleButton.setTextColor(
            ThemeHelper.resolveColor(ctx, if (highlightToggle) R.attr.rtAccentText else R.attr.rtInk),
        )

        if (activeCount > 0) {
            resetRow.visibility = View.VISIBLE
            activeSummaryView.text = buildActiveAdvancedSummary(mediaType, status, ratingRange, tag)
        } else {
            resetRow.visibility = View.GONE
        }
    }

    fun updateSelectionBar(
        ctx: Context,
        isSelectionMode: Boolean,
        selectedBooks: List<Book>,
        selectedCount: Int,
        compareLimit: Int,
        hintText: TextView,
        btnBatchStatus: TextView,
        btnCompare: TextView,
    ) {
        val batchMediaType = LibraryFragment.resolveBatchMediaType(selectedBooks)
        val canBatchStatus = selectedBooks.isNotEmpty() && batchMediaType != null

        hintText.text = when {
            selectedBooks.isEmpty() -> "长按或点选作品"
            batchMediaType != null -> batchMediaType.displayName
            else -> "跨类别"
        }
        hintText.visibility = if (isSelectionMode) View.VISIBLE else View.GONE

        btnBatchStatus.isEnabled = canBatchStatus
        btnBatchStatus.alpha = if (canBatchStatus) 1f else 0.42f
        btnBatchStatus.setBackgroundResource(
            if (canBatchStatus) R.drawable.bg_primary_button else R.drawable.bg_tag_outline_chip,
        )
        btnBatchStatus.setTextColor(
            ThemeHelper.resolveColor(
                ctx,
                if (canBatchStatus) R.attr.rtAccentText else R.attr.rtMuted,
            ),
        )

        val compareReady = selectedCount == compareLimit
        btnCompare.isEnabled = compareReady
        btnCompare.alpha = if (compareReady) 1f else 0.42f
        btnCompare.setTextColor(
            ThemeHelper.resolveColor(
                ctx,
                if (compareReady) R.attr.rtAccentText else R.attr.rtMuted,
            ),
        )
    }
}
