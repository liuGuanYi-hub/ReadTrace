package com.example.readtrace.ui.fragment

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.example.readtrace.R
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookMindprint
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
import com.example.readtrace.util.ElegantChoiceDialog
import com.example.readtrace.util.HapticFeedbackEngine
import com.example.readtrace.util.ThemeHelper
import com.example.readtrace.widget.MindprintRadarView
import com.example.readtrace.widget.UndoCapsuleBar
import java.time.LocalDate
import kotlin.math.abs

/**
 * 藏库「作品状态切换 / 批量改状态 / 心智雷达双作品叠合对比」弹窗辅助（自 LibraryFragment 抽出）。
 */
internal object LibraryStatusAndCompareHelper {

    val STATUS_CHOICE_ORDER = listOf(
        BookStatus.WISHLIST,
        BookStatus.READING,
        BookStatus.FINISHED,
        BookStatus.PAUSED,
        BookStatus.DROPPED,
    )

    /**
     * P40-P3：弹出双作品心智雷达叠合对比。
     *
     * 复用 [MindprintRadarView.setComparison]——该控件本就支持双组数据叠合
     * （金曜金 = A、极光青 = B），此处只负责取数、填充标题与六维差值解读。
     */
    fun showMindprintCompareDialog(
        context: Context,
        databaseHelper: BookDatabaseHelper,
        bookA: Book,
        bookB: Book,
        onDismiss: () -> Unit,
    ) {
        val mpA = databaseHelper.getMindprint(bookA.id)
        val mpB = databaseHelper.getMindprint(bookB.id)

        val view = LayoutInflater.from(context)
            .inflate(R.layout.dialog_mindprint_compare, null)

        view.findViewById<MindprintRadarView>(R.id.compareRadar)
            .setComparison(bookA.title, mpA, bookB.title, mpB, animate = true)

        view.findViewById<TextView>(R.id.compareTitleA).text = "A《${bookA.title}》"
        view.findViewById<TextView>(R.id.compareTitleB).text = "B《${bookB.title}》"

        renderComparisonDiff(
            context = context,
            container = view.findViewById(R.id.compareDiffContainer),
            mpA = mpA,
            mpB = mpB,
        )

        val dialog = Dialog(context).apply {
            setContentView(view)
            window?.setBackgroundDrawableResource(android.R.color.transparent)
            window?.setLayout(
                (context.resources.displayMetrics.widthPixels * 0.92f).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        view.findViewById<TextView>(R.id.btnCompareClose).setOnClickListener { dialog.dismiss() }
        dialog.setOnDismissListener { onDismiss() }
        dialog.show()
    }

    /**
     * 六维差值解读：按**绝对差**倒序取前四条，标出谁更高。
     * 只展示差异显著的维度——六个都列反而看不出重点。
     */
    private fun renderComparisonDiff(
        context: Context,
        container: LinearLayout,
        mpA: BookMindprint,
        mpB: BookMindprint,
    ) {
        container.removeAllViews()

        val dims = listOf(
            "思想深度" to (mpA.depthScore to mpB.depthScore),
            "文笔意境" to (mpA.artistryScore to mpB.artistryScore),
            "情感共鸣" to (mpA.emotionScore to mpB.emotionScore),
            "逻辑构架" to (mpA.logicScore to mpB.logicScore),
            "阅读阻力" to (mpA.difficultyScore to mpB.difficultyScore),
            "心灵治愈" to (mpA.healingScore to mpB.healingScore),
        ).sortedByDescending { abs(it.second.first - it.second.second) }

        val density = context.resources.displayMetrics.density
        dims.take(4).forEach { (label, pair) ->
            val (va, vb) = pair
            val diff = va - vb
            val row = TextView(context).apply {
                text = buildString {
                    append(label)
                    append("   ")
                    append("%.1f".format(va))
                    append("  vs  ")
                    append("%.1f".format(vb))
                    append("      ")
                    append(
                        if (diff >= 0) "▲ A 高 %.1f".format(abs(diff))
                        else "▼ B 高 %.1f".format(abs(diff)),
                    )
                }
                textSize = 12f
                setTextColor(ThemeHelper.resolveColor(context, R.attr.rtInk))
                setPadding(0, (5 * density).toInt(), 0, (5 * density).toInt())
                alpha = 0.55f + (abs(diff) / 10.0).coerceAtMost(1.0).toFloat() * 0.45f
            }
            container.addView(row)
        }
    }

    fun showChangeStatusDialog(
        activity: Activity,
        databaseHelper: BookDatabaseHelper,
        book: Book,
        undoCapsuleProvider: () -> UndoCapsuleBar?,
        onReloadLibrary: () -> Unit,
    ) {
        val statuses = STATUS_CHOICE_ORDER
        val choices = buildStatusChoices(book.mediaType, statuses)
        val selectedIndex = statuses.indexOf(book.status).takeIf { it >= 0 } ?: 0

        ElegantChoiceDialog.show(
            activity = activity,
            title = "更改作品状态 · 《${book.title}》",
            choices = choices,
            selectedIndex = selectedIndex,
        ) { which ->
            val newStatus = statuses.getOrNull(which) ?: return@show
            if (newStatus == book.status) return@show

            HapticFeedbackEngine.stampImpact(activity)

            val now = LocalDate.now().toString()
            val oldBook = book
            val updated = LibraryFragment.applyStatusToBook(book, newStatus, now)

            databaseHelper.updateBook(updated)
            onReloadLibrary()

            undoCapsuleProvider()?.showCapsule(
                message = "已将《${book.title}》标记为【${newStatus.getDisplayName(book.mediaType)}】",
                onUndo = {
                    databaseHelper.updateBook(oldBook)
                    onReloadLibrary()
                },
            )
        }
    }

    fun showBatchChangeStatusDialog(
        activity: Activity,
        databaseHelper: BookDatabaseHelper,
        selectedBooks: List<Book>,
        executeQuickWrite: (() -> Unit) -> Unit,
        onExitSelection: () -> Unit,
        undoCapsuleProvider: () -> UndoCapsuleBar?,
        onReloadLibraryAsync: () -> Unit,
    ) {
        if (selectedBooks.isEmpty()) return
        val mediaType = LibraryFragment.resolveBatchMediaType(selectedBooks)
        if (mediaType == null) {
            Toast.makeText(activity, "请选择同一类别的作品后再批量设状态", Toast.LENGTH_SHORT).show()
            return
        }

        val statuses = STATUS_CHOICE_ORDER
        val choices = buildStatusChoices(mediaType, statuses)
        val commonStatus = selectedBooks.map { it.status }.distinct().singleOrNull()
        val selectedIndex = commonStatus?.let { statuses.indexOf(it).takeIf { idx -> idx >= 0 } }

        ElegantChoiceDialog.show(
            activity = activity,
            title = "批量设为（${mediaType.displayName} · ${selectedBooks.size} 部）",
            choices = choices,
            selectedIndex = selectedIndex,
        ) { which ->
            val newStatus = statuses.getOrNull(which) ?: return@show
            val statusLabel = newStatus.getDisplayName(mediaType)
            val now = LocalDate.now().toString()
            val changedOldBooks = selectedBooks.filter { it.status != newStatus }
            if (changedOldBooks.isEmpty()) {
                Toast.makeText(activity, "所选作品已是【$statusLabel】", Toast.LENGTH_SHORT).show()
                return@show
            }
            val updates = LibraryFragment.buildBatchStatusUpdates(selectedBooks, newStatus, now)

            HapticFeedbackEngine.stampImpact(activity)
            onExitSelection()

            executeQuickWrite {
                databaseHelper.updateBooksStatusBatch(updates)
                onReloadLibraryAsync()
            }

            undoCapsuleProvider()?.showCapsule(
                message = "已将 ${updates.size} 部${mediaType.displayName}设为【$statusLabel】",
                onUndo = {
                    executeQuickWrite {
                        databaseHelper.updateBooksStatusBatch(changedOldBooks)
                        onReloadLibraryAsync()
                    }
                },
            )
        }
    }

    fun buildStatusChoices(
        mediaType: MediaType,
        statuses: List<BookStatus>,
    ): List<ElegantChoiceDialog.Choice> = statuses.map { status ->
        val label = status.getDisplayName(mediaType)
        val subtitle = when (status) {
            BookStatus.READING -> when (mediaType) {
                MediaType.ANIME -> "正在热烈追更中"
                MediaType.MOVIE -> "正在品味播放中"
                MediaType.GAME -> "正在探索攻关中"
                MediaType.MUSIC -> "正在单曲循环中"
                else -> "正在用心翻阅中"
            }
            BookStatus.FINISHED -> when (mediaType) {
                MediaType.ANIME -> "已追完，全篇大圆满"
                MediaType.MOVIE -> "已看完"
                MediaType.GAME -> "已通关，征服全成就"
                MediaType.MUSIC -> "已赏毕，余音绕梁"
                else -> "已读毕，收获满篇心迹"
            }
            BookStatus.WISHLIST -> when (mediaType) {
                MediaType.ANIME -> "加入待追番单，静候空闲"
                MediaType.MOVIE -> "加入待看片单，安排观影"
                MediaType.GAME -> "加入心愿单，择期开坑"
                MediaType.MUSIC -> "收藏至待听，稍后品鉴"
                else -> "加入书单待读，静待翻启"
            }
            BookStatus.PAUSED -> "暂时搁置，稍后再续"
            BookStatus.DROPPED -> "暂不合心意，停止记录"
        }
        ElegantChoiceDialog.Choice(
            label = label,
            subtitle = subtitle,
        )
    }
}
