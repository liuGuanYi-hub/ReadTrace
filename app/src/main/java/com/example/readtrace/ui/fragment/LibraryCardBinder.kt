package com.example.readtrace.ui.fragment

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.readtrace.R
import com.example.readtrace.model.Book
import com.example.readtrace.model.MediaType
import com.example.readtrace.util.CoverImageHelper
import com.example.readtrace.util.SealGlyphHelper
import com.example.readtrace.util.ViewAnimationHelper
import com.example.readtrace.widget.SwipeableActionLayout
import java.text.DecimalFormat

/**
 * 藏库列表卡片与双列网格卡片构建、多选态视觉绑定辅助（自 LibraryFragment 抽出）。
 */
internal object LibraryCardBinder {

    fun createGridRow(ctx: Context, dpToPx: (Int) -> Int): LinearLayout = LinearLayout(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dpToPx(8) }
        orientation = LinearLayout.HORIZONTAL
        weightSum = 2f
    }

    fun createBookCard(
        context: Context,
        book: Book,
        ratingFormat: DecimalFormat,
        isSelectionMode: () -> Boolean,
        selectedBookIds: Set<Long>,
        onOpenDetail: (Book, View?) -> Unit,
        onToggleSelection: (Book) -> Unit,
        onEnterSelection: (Book) -> Unit,
        onChangeStatus: (Book) -> Unit,
        onQuickMarkReading: (Book) -> Unit,
        onQuickTrash: (Book) -> Unit,
    ): View {
        val swipeLayout = SwipeableActionLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        val card = LayoutInflater.from(context).inflate(R.layout.item_book_card, swipeLayout, false)
        val coverImageView = card.findViewById<ImageView>(R.id.bookCardCoverImage)
        val coverPlaceholder = card.findViewById<View>(R.id.bookCardCoverPlaceholder)
        card.findViewById<TextView>(R.id.bookCardCoverMonogram).text =
            SealGlyphHelper.resolveCoverMonogram(book.title, book.mediaType.emoji)
        card.findViewById<TextView>(R.id.bookCardCoverMediaLabel).text = book.mediaType.displayName
        CoverImageHelper.loadCover(coverImageView, book.coverUrl, placeholderView = coverPlaceholder)

        card.findViewById<TextView>(R.id.bookCardTitle).text = book.title
        card.findViewById<TextView>(R.id.bookCardAuthor).text = book.author ?: context.getString(R.string.unknown_author)

        val ratingLabel = book.rating?.let {
            context.getString(R.string.rating_format, ratingFormat.format(it))
        } ?: context.getString(R.string.unrated)
        card.findViewById<TextView>(R.id.bookCardMeta).visibility = View.GONE
        card.findViewById<View>(R.id.bookCardSummaryRow).visibility = View.VISIBLE
        card.findViewById<TextView>(R.id.bookCardMediaBadge).text = book.mediaType.emoji
        val statusPill = card.findViewById<TextView>(R.id.bookCardStatusPill)
        if (book.mediaType == MediaType.MUSIC) {
            statusPill.visibility = View.GONE
        } else {
            statusPill.visibility = View.VISIBLE
            statusPill.text = book.status.getDisplayName(book.mediaType)
            statusPill.setOnClickListener {
                onChangeStatus(book)
            }
            ViewAnimationHelper.attachSpringTouch(statusPill, 0.92f)
        }

        card.findViewById<TextView>(R.id.bookCardRating).text = ratingLabel
        card.findViewById<TextView>(R.id.bookCardCategory).apply {
            val category = book.category?.trim()
            if (category.isNullOrEmpty()) {
                visibility = View.GONE
            } else {
                visibility = View.VISIBLE
                text = category
            }
        }

        card.findViewById<TextView>(R.id.bookCardTags).apply {
            val displayTags = LibraryFragment.deduplicatedDisplayTags(book.category, book.tags)
            if (displayTags.isEmpty()) {
                visibility = View.GONE
            } else {
                visibility = View.VISIBLE
                text = displayTags.joinToString(" · ")
            }
        }
        card.findViewById<TextView>(R.id.bookCardComment).apply {
            val comment = book.shortComment?.trim()
            if (comment.isNullOrEmpty()) {
                visibility = View.GONE
            } else {
                visibility = View.VISIBLE
                text = comment
            }
        }
        // P40-P3：多选模式下点击 = 勾选/取消；否则进入详情
        card.setOnClickListener {
            if (isSelectionMode()) {
                onToggleSelection(book)
            } else {
                onOpenDetail(book, card.findViewById(R.id.bookCardCoverFrame))
            }
        }
        // P40-P3：长按进入多选并勾选当前项。
        // 原先长按是「更改状态」，移走后入口并未减少——状态胶囊（点击）与详情页都还能改状态。
        card.setOnLongClickListener {
            if (isSelectionMode()) {
                onToggleSelection(book)
            } else {
                onEnterSelection(book)
            }
            true
        }
        // P40-P3：把 bookId 挂在卡片上，多选态刷新时按 tag 反查勾选状态
        card.tag = book.id
        applyCardSelectionVisual(card, book.id in selectedBookIds)
        ViewAnimationHelper.attachSpringTouch(card, 0.97f)
        swipeLayout.addView(card)

        swipeLayout.onSwipeRightTriggered = { onQuickMarkReading(book) }
        swipeLayout.onSwipeLeftTriggered = { onQuickTrash(book) }

        return swipeLayout
    }

    fun createBookGridCard(
        context: Context,
        parent: ViewGroup,
        book: Book,
        ratingFormat: DecimalFormat,
        isSelectionMode: () -> Boolean,
        selectedBookIds: Set<Long>,
        onOpenDetail: (Book, View?) -> Unit,
        onToggleSelection: (Book) -> Unit,
        onEnterSelection: (Book) -> Unit,
        onChangeStatus: (Book) -> Unit,
    ): View {
        val card = LayoutInflater.from(context).inflate(R.layout.item_book_grid_card, parent, false)
        val coverImg = card.findViewById<ImageView>(R.id.bookGridCoverImage)
        val coverPlaceholder = card.findViewById<View>(R.id.bookGridCoverPlaceholder)
        card.findViewById<TextView>(R.id.bookGridCoverMonogram).text =
            SealGlyphHelper.resolveCoverMonogram(book.title, book.mediaType.emoji)
        card.findViewById<TextView>(R.id.bookGridCoverTitle).text = book.title
        CoverImageHelper.loadCover(coverImg, book.coverUrl, placeholderView = coverPlaceholder)

        card.findViewById<TextView>(R.id.bookGridMediaBadge).text = book.mediaType.emoji
        val statusPill = card.findViewById<TextView>(R.id.bookGridStatusPill)
        if (book.mediaType == MediaType.MUSIC) {
            statusPill.visibility = View.GONE
        } else {
            statusPill.visibility = View.VISIBLE
            statusPill.text = book.status.getDisplayName(book.mediaType)
            statusPill.setOnClickListener {
                onChangeStatus(book)
            }
            ViewAnimationHelper.attachSpringTouch(statusPill, 0.92f)
        }
        card.findViewById<TextView>(R.id.bookGridTitle).text = book.title
        card.findViewById<TextView>(R.id.bookGridAuthor).text = book.author ?: context.getString(R.string.unknown_author)

        val ratingLabel = book.rating?.let {
            context.getString(R.string.rating_format, ratingFormat.format(it))
        } ?: context.getString(R.string.unrated)
        card.findViewById<TextView>(R.id.bookGridRating).text = ratingLabel

        card.findViewById<TextView>(R.id.bookGridCategory).apply {
            val category = book.category?.trim()
            if (category.isNullOrEmpty()) {
                visibility = View.GONE
            } else {
                visibility = View.VISIBLE
                text = category
            }
        }

        card.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        // P40-P3：多选模式下点击 = 勾选/取消；否则进入详情
        card.setOnClickListener {
            if (isSelectionMode()) {
                onToggleSelection(book)
            } else {
                onOpenDetail(book, card.findViewById(R.id.bookGridCoverFrame))
            }
        }
        // P40-P3：长按进入多选并勾选当前项。
        card.setOnLongClickListener {
            if (isSelectionMode()) {
                onToggleSelection(book)
            } else {
                onEnterSelection(book)
            }
            true
        }
        // P40-P3：把 bookId 挂在卡片上，多选态刷新时按 tag 反查勾选状态
        card.tag = book.id
        applyCardSelectionVisual(card, book.id in selectedBookIds)
        ViewAnimationHelper.attachSpringTouch(card, 0.96f)
        return card
    }

    /**
     * 按勾选状态刷新已构建卡片的视觉。
     * 卡片以 `bookId` 作为 `tag`；网格模式下卡片嵌在 row 容器里，故需递归。
     */
    fun refreshCardSelectionVisuals(container: ViewGroup, selectedBookIds: Set<Long>) {
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            val id = child.tag as? Long
            if (id != null) {
                applyCardSelectionVisual(child, id in selectedBookIds)
            } else if (child is ViewGroup) {
                refreshCardSelectionVisuals(child, selectedBookIds)
            }
        }
    }

    /** 选中态：降透明度 + 轻微缩放。刻意不做描边，避免与已有的滑动菜单层叠冲突 */
    fun applyCardSelectionVisual(card: View, selected: Boolean) {
        card.alpha = if (selected) 0.62f else 1f
        card.scaleX = if (selected) 0.96f else 1f
        card.scaleY = if (selected) 0.96f else 1f
    }
}
