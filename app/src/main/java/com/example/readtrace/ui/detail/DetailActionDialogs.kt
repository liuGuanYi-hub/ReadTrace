package com.example.readtrace.ui.detail

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookMindprint
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
import com.example.readtrace.util.ElegantChoiceDialog
import com.example.readtrace.util.MotionTokens
import com.example.readtrace.util.PaletteExtractorHelper
import java.time.LocalDate
import java.util.Locale

/**
 * 作品详情页心智评分编辑、雷达对比与状态切换弹窗（自 BookDetailActivity 抽离）。
 */
internal object DetailActionDialogs {

    fun showEditMindprintDialog(
        activity: Activity,
        databaseHelper: BookDatabaseHelper,
        bookId: Long,
        posterTheme: PaletteExtractorHelper.DetailPosterTheme,
        accentText: Int,
        onSaved: (BookMindprint) -> Unit,
    ) {
        val current = databaseHelper.getMindprint(bookId)
        val density = activity.resources.displayMetrics.density
        fun px(v: Int) = (v * density).toInt()

        val dialogBg = if (posterTheme.isLightCanvas) {
            ColorUtils.blendARGB(posterTheme.canvasColor, Color.WHITE, 0.36f)
        } else {
            ColorUtils.blendARGB(posterTheme.canvasColor, Color.WHITE, 0.08f)
        }

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(22), px(18), px(22), px(20))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = px(22).toFloat()
                setColor(dialogBg)
                setStroke(px(1), posterTheme.dividerColor)
            }
        }
        container.addView(TextView(activity).apply {
            text = "调整六维评分"
            textSize = 16.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(posterTheme.inkPrimary)
            setPadding(0, 0, 0, px(4))
        })
        container.addView(TextView(activity).apply {
            text = "拖动滑条调整后点保存"
            textSize = 11.5f
            setTextColor(posterTheme.inkTertiary)
            setPadding(0, 0, 0, px(6))
        })

        data class Row(val seek: SeekBar, val valueView: TextView, val label: String)
        val rows = mutableListOf<Row>()

        fun addRow(label: String, score: Double) {
            val head = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, px(10), 0, px(2))
            }
            head.addView(TextView(activity).apply {
                text = label
                textSize = 13f
                setTextColor(posterTheme.inkPrimary)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            val valueView = TextView(activity).apply {
                text = String.format(Locale.getDefault(), "%.1f", score)
                textSize = 13.5f
                setTextColor(accentText)
                setTypeface(typeface, Typeface.BOLD)
            }
            head.addView(valueView)
            container.addView(head)

            val seek = SeekBar(activity).apply {
                max = 90
                progress = ((score - 1.0) * 10).toInt().coerceIn(0, 90)
                progressTintList = ColorStateList.valueOf(posterTheme.accentBadgeBg)
                thumbTintList = ColorStateList.valueOf(posterTheme.accentBadgeBg)
                progressBackgroundTintList = ColorStateList.valueOf(posterTheme.dividerColor)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
            }
            seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) valueView.text = String.format(Locale.getDefault(), "%.1f", 1.0 + progress / 10.0)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
            container.addView(seek)
            rows += Row(seek, valueView, label)
        }

        addRow("思想深度", current.depthScore)
        addRow("文笔意境", current.artistryScore)
        addRow("情感共鸣", current.emotionScore)
        addRow("逻辑构架", current.logicScore)
        addRow("阅读门槛", current.difficultyScore)
        addRow("心灵治愈", current.healingScore)

        val btnSave = TextView(activity).apply {
            text = "保存评分"
            gravity = Gravity.CENTER
            textSize = 14f
            isAllCaps = false
            setTypeface(typeface, Typeface.BOLD)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = px(999).toFloat()
                setColor(posterTheme.primaryButtonBg)
            }
            setTextColor(posterTheme.primaryButtonText)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                px(44),
            ).apply { topMargin = px(16) }
        }
        container.addView(btnSave)

        val dialog = Dialog(activity).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(ScrollView(activity).apply { addView(container) })
            window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setLayout((activity.resources.displayMetrics.widthPixels * 0.9f).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT)
                setGravity(Gravity.CENTER)
            }
        }

        container.alpha = 0f
        container.translationY = px(28).toFloat()
        container.animate().alpha(1f).translationY(0f)
            .setDuration(MotionTokens.Duration.EMPHASIS)
            .setInterpolator(MotionTokens.Easing.ENTER)
            .start()

        btnSave.setOnClickListener {
            fun scoreOf(row: Row): Double = 1.0 + row.seek.progress / 10.0
            val newMindprint = current.copy(
                depthScore = scoreOf(rows[0]),
                artistryScore = scoreOf(rows[1]),
                emotionScore = scoreOf(rows[2]),
                logicScore = scoreOf(rows[3]),
                difficultyScore = scoreOf(rows[4]),
                healingScore = scoreOf(rows[5]),
            )
            databaseHelper.saveMindprint(newMindprint)
            onSaved(databaseHelper.getMindprint(bookId))
            Toast.makeText(activity, "六维评分已更新", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }

        dialog.show()
    }

    fun showCompareMindprintDialog(
        activity: Activity,
        databaseHelper: BookDatabaseHelper,
        bookId: Long,
        currentTitle: String,
        posterTheme: PaletteExtractorHelper.DetailPosterTheme,
        onResetSingle: (BookMindprint) -> Unit,
        onCompare: (currentMindprint: BookMindprint, targetTitle: String, targetMindprint: BookMindprint) -> Unit,
    ) {
        val allBooks = databaseHelper.getBooksForList().filter { it.id != bookId }
        if (allBooks.isEmpty()) {
            Toast.makeText(activity, "藏库中暂无其他作品可用于对比", Toast.LENGTH_SHORT).show()
            return
        }

        val choices = mutableListOf(
            ElegantChoiceDialog.Choice("取消对比", "恢复单作品雷达图", "×"),
        )
        choices.addAll(allBooks.map { ElegantChoiceDialog.Choice("《${it.title}》", it.author ?: "未知作者") })

        ElegantChoiceDialog.show(
            activity,
            title = "选择要对比的作品",
            choices = choices,
            posterTheme = posterTheme,
        ) { which ->
            val currentMindprint = databaseHelper.getMindprint(bookId)
            if (which == 0) {
                onResetSingle(currentMindprint)
                Toast.makeText(activity, "已恢复单作品雷达图", Toast.LENGTH_SHORT).show()
            } else {
                val targetBook = allBooks[which - 1]
                val targetMindprint = databaseHelper.getMindprint(targetBook.id)
                onCompare(currentMindprint, targetBook.title, targetMindprint)
                Toast.makeText(activity, "已对比《$currentTitle》与《${targetBook.title}》", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun showChangeStatusDialog(
        activity: Activity,
        databaseHelper: BookDatabaseHelper,
        book: Book,
        posterTheme: PaletteExtractorHelper.DetailPosterTheme,
        onStatusUpdated: (Book) -> Unit,
    ) {
        val statuses = listOf(
            BookStatus.READING,
            BookStatus.FINISHED,
            BookStatus.WISHLIST,
            BookStatus.PAUSED,
            BookStatus.DROPPED,
        )
        val mediaType = book.mediaType
        val choices = statuses.map { status ->
            val label = status.getDisplayName(mediaType)
            val subtitle = when (status) {
                BookStatus.READING -> when (mediaType) {
                    MediaType.ANIME -> "正在追看连载"
                    MediaType.MOVIE -> "正在观看中"
                    MediaType.GAME -> "正在游玩中"
                    MediaType.MUSIC -> "正在收听中"
                    else -> "正在阅读中"
                }
                BookStatus.FINISHED -> when (mediaType) {
                    MediaType.ANIME -> "已全剧补完"
                    MediaType.MOVIE -> "已观影完毕"
                    MediaType.GAME -> "已通关"
                    MediaType.MUSIC -> "已完整收听"
                    else -> "已读完"
                }
                BookStatus.WISHLIST -> when (mediaType) {
                    MediaType.ANIME -> "加入待追番单"
                    MediaType.MOVIE -> "加入待看片单"
                    MediaType.GAME -> "加入心愿单"
                    MediaType.MUSIC -> "加入待听清单"
                    else -> "加入待读书单"
                }
                BookStatus.PAUSED -> "暂时搁置，稍后再续"
                BookStatus.DROPPED -> "暂不合心意，停止记录"
            }
            ElegantChoiceDialog.Choice(label = label, subtitle = subtitle)
        }

        val selectedIndex = statuses.indexOf(book.status).takeIf { it >= 0 } ?: 0

        ElegantChoiceDialog.show(
            activity = activity,
            title = "更改作品状态 · 《${book.title}》",
            choices = choices,
            selectedIndex = selectedIndex,
            posterTheme = posterTheme,
        ) { which ->
            val newStatus = statuses.getOrNull(which) ?: return@show
            if (newStatus == book.status) return@show

            val now = LocalDate.now().toString()
            val updated = when {
                newStatus == BookStatus.FINISHED && book.finishDate.isNullOrBlank() ->
                    book.copy(status = newStatus, finishDate = now)
                newStatus == BookStatus.READING && book.startDate.isNullOrBlank() ->
                    book.copy(status = newStatus, startDate = now)
                else ->
                    book.copy(status = newStatus)
            }

            databaseHelper.updateBook(updated)
            val reloaded = databaseHelper.getBook(book.id) ?: updated
            onStatusUpdated(reloaded)
        }
    }
}
