package com.example.readtrace.ui.fragment

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.readtrace.R
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
import com.example.readtrace.util.ThemeHelper

/**
 * 藏库页顶部媒介栏、状态分段、评分区间与动态标签筛选渲染辅助（自 LibraryFragment 抽出）。
 */
internal object LibraryFilterChipsBinder {

    private val YEAR_TAG_REGEX = Regex("^\\d{4}年?$")

    // 番剧分类标签白名单（用户偏好 2026-09-01）
    internal val ANIME_TAG_WHITELIST = setOf(
        "京阿尼",
        "麻枝准",
        "骨头社",
        "催泪",
        "治愈",
    )

    /** 统计候选作品中可展示的筛选标签及频次（过滤年份标签与「待看清单」，番剧按白名单收敛） */
    internal fun collectDynamicTagCounts(
        filteredBooks: List<Book>,
        selectedMediaType: MediaType?,
    ): List<Pair<String, Int>> {
        val tagCounts = mutableMapOf<String, Int>()
        filteredBooks.forEach { book ->
            book.tags.forEach { tag ->
                if (selectedMediaType == MediaType.ANIME && !ANIME_TAG_WHITELIST.contains(tag)) return@forEach
                val clean = tag.trim()
                if (clean.isEmpty() || YEAR_TAG_REGEX.matches(clean) || clean == "待看清单") return@forEach
                tagCounts[clean] = (tagCounts[clean] ?: 0) + 1
            }
        }
        return tagCounts.filter { it.value > 0 }.toList().sortedByDescending { it.second }
    }

    fun scrollMediaChipIntoView(scroller: HorizontalScrollView?, targetChip: View) {
        scroller ?: return
        scroller.post {
            val targetLeft = (targetChip.left - scroller.width / 2 + targetChip.width / 2).coerceAtLeast(0)
            scroller.smoothScrollTo(targetLeft, 0)
        }
    }

    fun updateMediaChips(ctx: Context, chips: List<Pair<TextView, Boolean>>) {
        chips.forEach { (chip, isSelected) ->
            if (isSelected) {
                chip.setBackgroundResource(R.drawable.bg_media_tab_selected)
                chip.setTextColor(ThemeHelper.resolveColor(ctx, R.attr.rtInk))
                chip.typeface = Typeface.DEFAULT_BOLD
            } else {
                chip.setBackgroundResource(0)
                chip.setTextColor(ThemeHelper.resolveColor(ctx, R.attr.rtMuted))
                chip.typeface = Typeface.DEFAULT
            }
        }
    }

    fun updateStatusChips(
        ctx: Context,
        statusFilterBar: View,
        selectedMediaType: MediaType?,
        selectedStatus: BookStatus?,
        chipAll: TextView,
        chipReading: TextView,
        chipFinished: TextView,
        chipWishlist: TextView,
    ) {
        if (selectedMediaType == MediaType.MUSIC) {
            statusFilterBar.visibility = View.GONE
            return
        }

        statusFilterBar.visibility = View.VISIBLE
        chipReading.visibility = View.VISIBLE
        chipFinished.visibility = View.VISIBLE
        chipWishlist.visibility = View.VISIBLE
        chipAll.visibility = View.VISIBLE

        val (readingText, finishedText, wishlistText) = when (selectedMediaType) {
            MediaType.BOOK -> Triple("在读", "已读", "想读")
            MediaType.ANIME -> Triple("追番中", "补完", "想追")
            MediaType.MOVIE -> Triple("在看", "已看", "想看")
            MediaType.GAME -> Triple("游玩中", "通关", "想玩")
            MediaType.MUSIC -> Triple("在听", "听完", "想听")
            null -> Triple("进行中", "已完成", "愿望单")
        }
        chipAll.text = "全部"
        chipReading.text = readingText
        chipFinished.text = finishedText
        chipWishlist.text = wishlistText

        updateSegmentedChips(
            ctx,
            listOf(
                chipAll to (selectedStatus == null),
                chipReading to (selectedStatus == BookStatus.READING),
                chipFinished to (selectedStatus == BookStatus.FINISHED),
                chipWishlist to (selectedStatus == BookStatus.WISHLIST),
            ),
        )
    }

    fun updateRatingChips(ctx: Context, chips: List<Pair<TextView, Boolean>>) {
        updateSegmentedChips(ctx, chips)
    }

    private fun updateSegmentedChips(ctx: Context, chips: List<Pair<TextView, Boolean>>) {
        chips.forEach { (chip, isSelected) ->
            if (isSelected) {
                chip.setBackgroundResource(R.drawable.bg_segmented_item_selected)
                chip.setTextColor(ThemeHelper.resolveColor(ctx, R.attr.rtAccentText))
                chip.typeface = Typeface.DEFAULT_BOLD
            } else {
                chip.setBackgroundResource(0)
                chip.setTextColor(ThemeHelper.resolveColor(ctx, R.attr.rtMuted))
                chip.typeface = Typeface.DEFAULT
            }
        }
    }

    fun renderDynamicTags(
        ctx: Context,
        scroller: HorizontalScrollView,
        group: LinearLayout,
        filteredBooks: List<Book>,
        selectedMediaType: MediaType?,
        selectedTag: String?,
        dpToPx: (Int) -> Int,
        onClearSelectedTag: () -> Unit,
        onTagClicked: (String) -> Unit,
    ) {
        val tagList = collectDynamicTagCounts(filteredBooks, selectedMediaType)
        val hasSelected = selectedTag != null && tagList.any { it.first == selectedTag }
        if (!hasSelected && selectedTag != null) {
            onClearSelectedTag()
        }

        if (tagList.isEmpty()) {
            scroller.visibility = View.GONE
            onClearSelectedTag()
            group.removeAllViews()
            return
        }

        val activeTag = if (hasSelected) selectedTag else null
        scroller.visibility = View.VISIBLE
        tagList.forEachIndexed { index, (tag, count) ->
            val chip = (group.getChildAt(index) as? TextView) ?: TextView(ctx).apply {
                textSize = 11.5f
                gravity = Gravity.CENTER
                setPadding(dpToPx(10), 0, dpToPx(10), 0)
                isClickable = true
                isFocusable = true
            }
            val isSelected = activeTag == tag
            chip.tag = tag
            chip.text = if (isSelected) "✓ $tag ($count)" else "$tag ($count)"
            chip.setBackgroundResource(if (isSelected) R.drawable.bg_tag_outline_chip_selected else R.drawable.bg_tag_outline_chip)
            chip.setTextColor(ThemeHelper.resolveColor(ctx, if (isSelected) R.attr.rtAccentText else R.attr.rtInk))
            chip.setOnClickListener {
                val chipTag = it.tag as? String ?: return@setOnClickListener
                onTagClicked(chipTag)
            }

            val params = chip.layoutParams as? LinearLayout.LayoutParams
                ?: LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dpToPx(26),
                )
            params.width = LinearLayout.LayoutParams.WRAP_CONTENT
            params.height = dpToPx(26)
            params.marginStart = if (index > 0) dpToPx(6) else 0
            if (chip.parent == null) {
                group.addView(chip, params)
            } else {
                chip.layoutParams = params
            }
        }

        while (group.childCount > tagList.size) {
            group.removeViewAt(group.childCount - 1)
        }
    }

    fun updateTagChips(ctx: Context, group: LinearLayout, selectedTag: String?) {
        for (i in 0 until group.childCount) {
            val chip = group.getChildAt(i) as? TextView ?: continue
            val rawTag = chip.tag as? String ?: continue
            val count = chip.text.toString().substringAfterLast(" (").removeSuffix(")")
            val isSelected = selectedTag == rawTag
            chip.setBackgroundResource(if (isSelected) R.drawable.bg_tag_outline_chip_selected else R.drawable.bg_tag_outline_chip)
            chip.setTextColor(ThemeHelper.resolveColor(ctx, if (isSelected) R.attr.rtAccentText else R.attr.rtInk))
            chip.text = if (isSelected) "✓ $rawTag ($count)" else "$rawTag ($count)"
        }
    }
}
