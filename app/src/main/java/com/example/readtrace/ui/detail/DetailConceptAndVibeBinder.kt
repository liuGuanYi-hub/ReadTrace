package com.example.readtrace.ui.detail

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.example.readtrace.BookDetailActivity
import com.example.readtrace.R
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.data.ConceptIndexRepository
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookMindprint
import com.example.readtrace.util.CoverImageHelper
import com.example.readtrace.util.DimensionalScoringEngine
import com.example.readtrace.util.ElegantChoiceDialog
import com.example.readtrace.util.ElegantConfirmDialog
import com.example.readtrace.util.HapticFeedbackEngine
import com.example.readtrace.util.MentalColliderEngine
import com.example.readtrace.util.PaletteExtractorHelper
import com.example.readtrace.util.SimilarBookRecommendation
import com.example.readtrace.util.VibeChipEngine
import com.example.readtrace.util.ViewAnimationHelper
import com.example.readtrace.widget.FlowLayout

/**
 * 作品详情页「美学情绪胶囊、相似推荐与双向概念脉络/思想碰撞」绑定辅助（自 BookDetailActivity 抽出）。
 */
internal object DetailConceptAndVibeBinder {

    fun renderVibeChips(
        activity: Activity,
        databaseHelper: BookDatabaseHelper,
        book: Book,
        posterTheme: PaletteExtractorHelper.DetailPosterTheme,
        onBookAndMindprintUpdated: (Book, BookMindprint) -> Unit,
    ) {
        val container = activity.findViewById<FlowLayout>(R.id.detailVibeChipsGroup) ?: return
        container.removeAllViews()

        val chips = VibeChipEngine.getVibeChips(book.mediaType)
        val density = activity.resources.displayMetrics.density
        fun px(v: Int) = (v * density).toInt()

        chips.forEach { vibe ->
            val isSelected = book.tags.any {
                VibeChipEngine.normalizeTag(it).equals(
                    VibeChipEngine.normalizeTag(vibe.tag),
                    ignoreCase = true,
                )
            }

            val chipView = TextView(activity).apply {
                text = vibe.displayTag
                textSize = 12f
                setPadding(px(12), px(6), px(12), px(6))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = px(999).toFloat()
                    if (isSelected) {
                        setColor(posterTheme.accentBadgeBg)
                    } else {
                        setColor(Color.TRANSPARENT)
                        setStroke(px(1), posterTheme.chipStrokeColor)
                    }
                }
                setTextColor(if (isSelected) posterTheme.accentBadgeText else posterTheme.inkSecondary)
                setTypeface(typeface, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
            }
            ViewAnimationHelper.attachSpringTouch(chipView)

            chipView.setOnClickListener {
                HapticFeedbackEngine.dockBrushRatchetTick(activity)
                val targetSelected = !isSelected
                val currentMindprint = databaseHelper.getMindprint(book.id)
                val newMindprint = VibeChipEngine.applyChipStep(
                    current = currentMindprint,
                    chipTag = vibe.tag,
                    isAdd = targetSelected,
                    mediaType = book.mediaType,
                )
                databaseHelper.saveMindprint(newMindprint)

                val updatedTags = book.tags.toMutableList()
                val norm = VibeChipEngine.normalizeTag(vibe.tag)
                if (targetSelected) {
                    if (!updatedTags.any { VibeChipEngine.normalizeTag(it).equals(norm, ignoreCase = true) }) {
                        updatedTags.add(vibe.displayTag)
                    }
                } else {
                    updatedTags.removeAll { VibeChipEngine.normalizeTag(it).equals(norm, ignoreCase = true) }
                }

                val updatedBook = book.copy(tags = updatedTags)
                databaseHelper.updateBook(updatedBook)
                onBookAndMindprintUpdated(updatedBook, newMindprint)
                renderVibeChips(activity, databaseHelper, updatedBook, posterTheme, onBookAndMindprintUpdated)
                activity.findViewById<TextView>(R.id.detailTags)?.text =
                    if (updatedBook.tags.isEmpty()) "" else updatedBook.tags.joinToString(" · ")
                activity.findViewById<TextView>(R.id.detailTags)?.visibility =
                    if (updatedBook.tags.isEmpty()) View.GONE else View.VISIBLE

                val actionTip = if (targetSelected) "注入" else "卸载"
                Toast.makeText(activity, "已${actionTip}「${vibe.displayTag}」", Toast.LENGTH_SHORT).show()
            }

            container.addView(chipView)
        }
    }

    fun renderSimilarBooks(
        activity: Activity,
        recommendations: List<SimilarBookRecommendation>,
        posterTheme: PaletteExtractorHelper.DetailPosterTheme,
        accentTextColor: Int,
    ) {
        val container = activity.findViewById<LinearLayout>(R.id.detailSimilarContainer) ?: return
        val emptyView = activity.findViewById<TextView>(R.id.detailSimilarEmpty) ?: return
        container.removeAllViews()

        if (recommendations.isEmpty()) {
            emptyView.visibility = View.VISIBLE
            container.visibility = View.GONE
            return
        }

        emptyView.visibility = View.GONE
        container.visibility = View.VISIBLE

        recommendations.forEach { rec ->
            val card = activity.layoutInflater.inflate(R.layout.item_similar_book_card, container, false)
            val coverImg = card.findViewById<ImageView>(R.id.similarCoverImage)
            CoverImageHelper.loadCover(coverImg, rec.book.coverUrl)

            card.findViewById<TextView>(R.id.similarMediaBadge).apply {
                text = rec.book.mediaType.displayName
                setTextColor(posterTheme.inkTertiary)
            }
            card.findViewById<TextView>(R.id.similarTitle).apply {
                text = rec.book.title
                setTextColor(posterTheme.inkPrimary)
            }
            card.findViewById<TextView>(R.id.similarAuthor).apply {
                text = rec.book.author ?: activity.getString(R.string.unknown_author)
                setTextColor(posterTheme.inkSecondary)
            }
            card.findViewById<TextView>(R.id.similarMatchBadge).apply {
                text = "${rec.similarityPercent}%"
                setTextColor(accentTextColor)
            }
            card.findViewById<TextView>(R.id.similarMatchReason).apply {
                text = rec.matchReason
                setTextColor(posterTheme.inkTertiary)
            }

            card.setOnClickListener {
                activity.startActivity(BookDetailActivity.createIntent(activity, rec.book.id))
            }
            ViewAnimationHelper.attachSpringTouch(card, 0.98f)

            container.addView(card)
        }
    }

    fun renderConceptWeb(
        activity: Activity,
        databaseHelper: BookDatabaseHelper,
        mainHandler: Handler,
        book: Book,
        posterTheme: PaletteExtractorHelper.DetailPosterTheme,
        accentTextColor: Int,
        dpToPx: (Int) -> Int,
        isCurrentBook: (Long) -> Boolean,
    ) {
        val scroll = activity.findViewById<View>(R.id.conceptWebScroll) ?: return
        val row = activity.findViewById<LinearLayout>(R.id.conceptWebRow) ?: return

        val bookId = book.id
        ConceptIndexRepository.ensureIndexedAsync(activity) { _ ->
            val nodes = ConceptIndexRepository.getRankedConceptsForWork(bookId.toString(), limit = 8)
            if (nodes.isEmpty()) {
                mainHandler.post {
                    if (activity.isFinishing || activity.isDestroyed || !isCurrentBook(bookId)) return@post
                    scroll.visibility = View.GONE
                }
                return@ensureIndexedAsync
            }

            mainHandler.post {
                if (activity.isFinishing || activity.isDestroyed || !isCurrentBook(bookId)) return@post
                row.removeAllViews()
                scroll.visibility = View.VISIBLE
                nodes.forEach { node ->
                    val prefix = if (node.isExplicit) "[[${node.concept}]]" else "✦ ${node.concept}"
                    val countSuffix = if (node.relatedWorkIds.isNotEmpty()) {
                        " · ${node.relatedWorkIds.size} 部关联"
                    } else {
                        ""
                    }
                    val chip = TextView(activity).apply {
                        text = "$prefix$countSuffix"
                        textSize = 11.5f
                        setPadding(dpToPx(11), dpToPx(5), dpToPx(11), dpToPx(5))
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dpToPx(999).toFloat()
                            setColor(Color.TRANSPARENT)
                            setStroke(dpToPx(1), posterTheme.chipStrokeColor)
                        }
                        setTextColor(posterTheme.inkSecondary)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply { marginEnd = dpToPx(8) }
                    }
                    chip.setOnClickListener {
                        HapticFeedbackEngine.pageTurnRustle(activity)
                        showRelatedWorksDialog(activity, databaseHelper, book, node.concept, node.relatedWorkIds, posterTheme)
                    }
                    row.addView(chip)
                }

                // P15 思想炼金碰撞入口：选择另一部作品 → 六维共鸣碰撞
                val colliderChip = TextView(activity).apply {
                    text = "关联碰撞"
                    textSize = 11.5f
                    setPadding(dpToPx(11), dpToPx(5), dpToPx(11), dpToPx(5))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dpToPx(999).toFloat()
                        setColor(posterTheme.chipFillColor)
                        setStroke(dpToPx(1), posterTheme.accentBadgeBg)
                    }
                    setTextColor(accentTextColor)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { marginEnd = dpToPx(8) }
                    setOnClickListener { showColliderPicker(activity, databaseHelper, book, posterTheme) }
                }
                row.addView(colliderChip)
            }
        }
    }

    private fun showColliderPicker(
        activity: Activity,
        databaseHelper: BookDatabaseHelper,
        current: Book,
        posterTheme: PaletteExtractorHelper.DetailPosterTheme,
    ) {
        val candidates = databaseHelper.getBooksForList().filter { it.id != current.id }
        if (candidates.isEmpty()) {
            Toast.makeText(activity, "藏库中还没有其它作品可以碰撞", Toast.LENGTH_SHORT).show()
            return
        }
        ElegantChoiceDialog.show(
            activity = activity,
            title = "选择碰撞对象",
            choices = candidates.map {
                ElegantChoiceDialog.Choice(
                    label = "《${it.title}》",
                    subtitle = it.mediaType.displayName,
                )
            },
            posterTheme = posterTheme,
            onSelected = { index ->
                val other = candidates[index]
                val result = MentalColliderEngine.collide(
                    current,
                    other,
                    databaseHelper.getMindprint(current.id),
                    databaseHelper.getMindprint(other.id),
                )
                HapticFeedbackEngine.celestialResonancePulse(activity)
                ElegantConfirmDialog.show(
                    activity = activity,
                    title = "${result.resonance}% 相似度",
                    message = "《${result.bookA.title}》×《${result.bookB.title}》\n\n" +
                        "主导纽带：${result.dominantDimension}\n\n「${result.trait}」",
                    confirmText = "好的",
                    isDanger = false,
                    showCancel = false,
                    posterTheme = posterTheme,
                    onConfirm = {},
                )
            },
        )
    }

    private fun showRelatedWorksDialog(
        activity: Activity,
        databaseHelper: BookDatabaseHelper,
        current: Book,
        concept: String,
        relatedIds: List<String>,
        posterTheme: PaletteExtractorHelper.DetailPosterTheme,
    ) {
        val booksById = databaseHelper.getCachedBooks().associateBy { it.id.toString() }
        val relatedBooks = relatedIds
            .mapNotNull { booksById[it] }
            .sortedWith(
                compareByDescending<Book> { it.mediaType != current.mediaType }
                    .thenByDescending { it.rating ?: 0.0 },
            )
        if (relatedBooks.isEmpty()) {
            Toast.makeText(activity, "「$concept」暂无其它共读作品", Toast.LENGTH_SHORT).show()
            return
        }
        ElegantChoiceDialog.show(
            activity = activity,
            title = "「$concept」跨媒介脉络",
            choices = relatedBooks.map {
                ElegantChoiceDialog.Choice(
                    label = "《${it.title}》",
                    subtitle = it.mediaType.displayName +
                        (it.rating?.takeIf { r -> r > 0.0 }?.let { r ->
                            " · ${DimensionalScoringEngine.formatScore(r)} 分"
                        } ?: ""),
                )
            },
            posterTheme = posterTheme,
            onSelected = { index ->
                activity.startActivity(BookDetailActivity.createIntent(activity, relatedBooks[index].id))
            },
        )
    }
}
