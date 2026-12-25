package com.example.readtrace.ui.detail

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.example.readtrace.R
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookCharacter
import com.example.readtrace.model.BookLocation
import com.example.readtrace.model.BookOutline
import com.example.readtrace.util.AiAssistantEngine
import com.example.readtrace.util.ElegantChoiceDialog
import com.example.readtrace.util.ElegantConfirmDialog
import com.example.readtrace.util.ElegantFormDialog
import com.example.readtrace.util.PaletteExtractorHelper
import com.example.readtrace.util.SealGlyphHelper
import com.example.readtrace.util.ViewAnimationHelper

/**
 * 作品详情页「人物谱 / 章节大纲 / 空间地标」绑定与增删交互辅助（自 BookDetailActivity 抽出）。
 * 只做视图绑定、弹窗录入与 AI 生成调度，状态仍由宿主 Activity 持有并经回调同步。
 */
internal object DetailCharacterOutlineLocationBinder {

    private fun dpToPx(activity: Activity, value: Int): Int =
        (value * activity.resources.displayMetrics.density).toInt()

    fun renderCharacters(
        activity: Activity,
        databaseHelper: BookDatabaseHelper,
        bookId: Long,
        posterTheme: PaletteExtractorHelper.DetailPosterTheme,
        characters: List<BookCharacter>,
        onCharactersChanged: (List<BookCharacter>) -> Unit,
    ) {
        val container = activity.findViewById<LinearLayout>(R.id.detailCharsContainer)
        val emptyView = activity.findViewById<TextView>(R.id.detailCharsEmpty)
        container.removeAllViews()

        if (characters.isEmpty()) {
            emptyView.visibility = View.VISIBLE
            container.visibility = View.GONE
            return
        }

        emptyView.visibility = View.GONE
        container.visibility = View.VISIBLE

        characters.forEach { char ->
            val item = activity.layoutInflater.inflate(R.layout.item_character_card, container, false)
            val avatarView = item.findViewById<TextView>(R.id.charAvatarEmoji)
            avatarView.text = SealGlyphHelper.resolveCharacterGlyph(char.avatarEmoji, char.name)
            avatarView.setTextColor(posterTheme.inkPrimary)
            avatarView.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(posterTheme.chipFillColor)
                setStroke(dpToPx(activity, 1), posterTheme.chipStrokeColor)
            }

            item.findViewById<TextView>(R.id.charName).apply {
                text = char.name
                setTextColor(posterTheme.inkPrimary)
            }
            item.findViewById<TextView>(R.id.charRoleTitle).apply {
                text = char.roleTitle ?: "人物角色"
                setTextColor(posterTheme.inkTertiary)
            }

            val descView = item.findViewById<TextView>(R.id.charDescription)
            if (char.description.isNullOrBlank()) {
                descView.visibility = View.GONE
            } else {
                descView.visibility = View.VISIBLE
                descView.text = char.description
                descView.setTextColor(posterTheme.inkSecondary)
            }

            val relView = item.findViewById<TextView>(R.id.charRelationship)
            if (char.relationship.isNullOrBlank()) {
                relView.visibility = View.GONE
            } else {
                relView.visibility = View.VISIBLE
                relView.text = "羁绊 · ${char.relationship}"
                relView.setTextColor(posterTheme.inkTertiary)
            }

            val delBtn = item.findViewById<TextView>(R.id.charDeleteBtn)
            delBtn.setTextColor(posterTheme.inkTertiary)
            delBtn.setOnClickListener {
                ElegantConfirmDialog.show(
                    activity = activity,
                    title = "删除人物角色",
                    message = "确定要从人物谱中移除「${char.name}」吗？",
                    confirmText = "删除",
                    isDanger = true,
                    posterTheme = posterTheme,
                    onConfirm = {
                        databaseHelper.deleteCharacter(char.id)
                        onCharactersChanged(databaseHelper.getCharacters(bookId))
                    },
                )
            }
            ViewAnimationHelper.attachSpringTouch(delBtn)

            container.addView(item)
        }
    }

    fun showCharacterSourceDialog(
        activity: Activity,
        databaseHelper: BookDatabaseHelper,
        bookId: Long,
        book: Book?,
        posterTheme: PaletteExtractorHelper.DetailPosterTheme,
        onCharactersChanged: (List<BookCharacter>) -> Unit,
    ) {
        ElegantChoiceDialog.show(
            activity = activity,
            title = "添加人物角色",
            choices = listOf(
                ElegantChoiceDialog.Choice("AI 生成角色谱", "约 1~3 分钟梳理核心人物"),
                ElegantChoiceDialog.Choice("手动添加角色", "录入姓名、身份与羁绊"),
            ),
            posterTheme = posterTheme,
        ) { which ->
            if (which == 0) {
                if (book != null) {
                    generateCharactersWithAi(activity, databaseHelper, bookId, book, onCharactersChanged)
                }
            } else {
                showAddCharacterDialog(activity, databaseHelper, bookId, posterTheme, onCharactersChanged)
            }
        }
    }

    private fun generateCharactersWithAi(
        activity: Activity,
        databaseHelper: BookDatabaseHelper,
        bookId: Long,
        book: Book,
        onCharactersChanged: (List<BookCharacter>) -> Unit,
    ) {
        val addBtn = activity.findViewById<TextView>(R.id.detailAddCharButton)
        addBtn.text = "AI 生成中..."
        addBtn.isEnabled = false
        Toast.makeText(activity, "AI 正在梳理《${book.title}》的核心人物，请稍候", Toast.LENGTH_SHORT).show()

        AiAssistantEngine.analyzeStory(
            context = activity,
            title = book.title,
            author = book.author,
            mediaType = book.mediaType,
            existingSummary = book.description,
        ) { analysis ->
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                addBtn.text = "+ 添加角色"
                addBtn.isEnabled = true

                if (analysis.characters.isEmpty()) {
                    Toast.makeText(activity, "AI 未返回可用角色，请稍后重试", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }

                val existingNames = databaseHelper.getCharacters(bookId)
                    .filter { !it.isDeleted }
                    .map { it.name.trim() }
                    .toHashSet()
                var added = 0
                analysis.characters.forEach { c ->
                    if (c.name.isNotBlank() && existingNames.add(c.name.trim())) {
                        databaseHelper.insertCharacter(
                            BookCharacter(
                                bookId = bookId,
                                name = c.name,
                                roleTitle = c.identity,
                                description = c.description,
                                avatarEmoji = c.name.trim().take(1),
                            ),
                        )
                        added += 1
                    }
                }
                onCharactersChanged(databaseHelper.getCharacters(bookId))

                val tip = when {
                    added == 0 -> "AI 返回的角色均已存在，未新增"
                    analysis.isFromOffline -> "已按离线知识库生成 $added 位角色（未配置 AI 密钥或连接失败）"
                    else -> "AI 已生成 $added 位核心人物"
                }
                Toast.makeText(activity, tip, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showAddCharacterDialog(
        activity: Activity,
        databaseHelper: BookDatabaseHelper,
        bookId: Long,
        posterTheme: PaletteExtractorHelper.DetailPosterTheme,
        onCharactersChanged: (List<BookCharacter>) -> Unit,
    ) {
        ElegantFormDialog.show(
            activity,
            title = "添加人物角色",
            confirmText = "保存角色",
            fields = listOf(
                ElegantFormDialog.Field("name", "角色姓名", "如：小狐狸", required = true),
                ElegantFormDialog.Field("role", "身份 / 阵营 / 头衔", "如：启蒙导师 · 麦田守望者"),
                ElegantFormDialog.Field("emoji", "角色徽记（选填）", "单字或字符，留空自动取首字", preset = ""),
                ElegantFormDialog.Field("desc", "人物生平与性格简述", "他们是谁，经历了什么...", minLines = 3),
                ElegantFormDialog.Field("rel", "核心羁绊", "如：亦师亦友 / 宿命之敌...", minLines = 2),
            ),
            posterTheme = posterTheme,
        ) { v ->
            val name = v.getValue("name")
            if (name.isNotEmpty()) {
                val character = BookCharacter(
                    bookId = bookId,
                    name = name,
                    roleTitle = v.getValue("role").ifBlank { null },
                    avatarEmoji = v.getValue("emoji").ifBlank { name.trim().take(1) },
                    description = v.getValue("desc").ifBlank { null },
                    relationship = v.getValue("rel").ifBlank { null },
                )
                databaseHelper.insertCharacter(character)
                onCharactersChanged(databaseHelper.getCharacters(bookId))
            }
        }
    }

    fun renderOutlines(
        activity: Activity,
        databaseHelper: BookDatabaseHelper,
        bookId: Long,
        posterTheme: PaletteExtractorHelper.DetailPosterTheme,
        outlines: List<BookOutline>,
        styleNumberBadge: (TextView, Int) -> Unit,
        onOutlinesChanged: (List<BookOutline>) -> Unit,
    ) {
        val container = activity.findViewById<LinearLayout>(R.id.detailOutlinesContainer)
        val emptyView = activity.findViewById<TextView>(R.id.detailOutlinesEmpty)
        container.removeAllViews()

        if (outlines.isEmpty()) {
            emptyView.visibility = View.VISIBLE
            container.visibility = View.GONE
            return
        }

        emptyView.visibility = View.GONE
        container.visibility = View.VISIBLE

        outlines.forEachIndexed { idx, outline ->
            val item = activity.layoutInflater.inflate(R.layout.item_outline_card, container, false)
            val badge = item.findViewById<TextView>(R.id.outlineOrderBadge)
            styleNumberBadge(badge, idx)
            item.findViewById<TextView>(R.id.outlineTitle).apply {
                text = outline.title
                setTextColor(posterTheme.inkPrimary)
            }
            item.findViewById<TextView>(R.id.outlineSummary).apply {
                text = outline.summary
                setTextColor(posterTheme.inkSecondary)
            }

            val mindMapContainer = item.findViewById<View>(R.id.outlineMindMapContainer)
            val keyTakeawaysView = item.findViewById<TextView>(R.id.outlineKeyTakeaways)
            if (outline.keyTakeaways.isNullOrBlank()) {
                mindMapContainer.visibility = View.GONE
            } else {
                mindMapContainer.visibility = View.VISIBLE
                keyTakeawaysView.text = "要点 · ${outline.keyTakeaways}"
                keyTakeawaysView.setTextColor(posterTheme.inkTertiary)
            }

            val delBtn = item.findViewById<TextView>(R.id.outlineDeleteBtn)
            delBtn.setTextColor(posterTheme.inkTertiary)
            delBtn.setOnClickListener {
                ElegantConfirmDialog.show(
                    activity = activity,
                    title = "删除章节大纲",
                    message = "确定要删除「${outline.title}」的大纲吗？",
                    confirmText = "删除",
                    isDanger = true,
                    posterTheme = posterTheme,
                    onConfirm = {
                        databaseHelper.deleteOutline(outline.id)
                        onOutlinesChanged(databaseHelper.getOutlines(bookId))
                    },
                )
            }
            ViewAnimationHelper.attachSpringTouch(delBtn)

            container.addView(item)
        }
    }

    fun showOutlineSourceDialog(
        activity: Activity,
        databaseHelper: BookDatabaseHelper,
        bookId: Long,
        book: Book?,
        posterTheme: PaletteExtractorHelper.DetailPosterTheme,
        onOutlinesChanged: (List<BookOutline>) -> Unit,
    ) {
        ElegantChoiceDialog.show(
            activity = activity,
            title = "添加章节大纲",
            choices = listOf(
                ElegantChoiceDialog.Choice("AI 生成大纲", "约 1~3 分钟梳理情节脉络"),
                ElegantChoiceDialog.Choice("手动添加大纲", "录入序号、标题与摘要"),
            ),
            posterTheme = posterTheme,
        ) { which ->
            if (which == 0) {
                if (book != null) {
                    generateOutlinesWithAi(activity, databaseHelper, bookId, book, onOutlinesChanged)
                }
            } else {
                showAddOutlineDialog(activity, databaseHelper, bookId, posterTheme, onOutlinesChanged)
            }
        }
    }

    private fun generateOutlinesWithAi(
        activity: Activity,
        databaseHelper: BookDatabaseHelper,
        bookId: Long,
        book: Book,
        onOutlinesChanged: (List<BookOutline>) -> Unit,
    ) {
        val addBtn = activity.findViewById<TextView>(R.id.detailAddOutlineButton)
        addBtn.text = "AI 生成中..."
        addBtn.isEnabled = false
        Toast.makeText(activity, "AI 正在梳理《${book.title}》的章节脉络，请稍候", Toast.LENGTH_SHORT).show()

        AiAssistantEngine.analyzeStory(
            context = activity,
            title = book.title,
            author = book.author,
            mediaType = book.mediaType,
            existingSummary = book.description,
        ) { analysis ->
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                addBtn.text = "+ 添加大纲"
                addBtn.isEnabled = true

                if (analysis.outline.isEmpty()) {
                    Toast.makeText(activity, "AI 未返回可用大纲，请稍后重试", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }

                var order = databaseHelper.getOutlines(bookId).size
                analysis.outline.forEach { o ->
                    order += 1
                    databaseHelper.insertOutline(
                        BookOutline(
                            bookId = bookId,
                            chapterOrder = order,
                            title = o.title,
                            summary = o.summary,
                            keyTakeaways = o.phase,
                        ),
                    )
                }
                onOutlinesChanged(databaseHelper.getOutlines(bookId))

                val tip = if (analysis.isFromOffline) {
                    "已按离线知识库生成 ${analysis.outline.size} 段大纲（未配置 AI 密钥或连接失败）"
                } else {
                    "AI 已生成 ${analysis.outline.size} 段章节大纲"
                }
                Toast.makeText(activity, tip, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showAddOutlineDialog(
        activity: Activity,
        databaseHelper: BookDatabaseHelper,
        bookId: Long,
        posterTheme: PaletteExtractorHelper.DetailPosterTheme,
        onOutlinesChanged: (List<BookOutline>) -> Unit,
    ) {
        ElegantFormDialog.show(
            activity,
            title = "添加章节大纲",
            confirmText = "保存大纲",
            fields = listOf(
                ElegantFormDialog.Field(
                    "order", "章节序号", "如：1",
                    preset = "${databaseHelper.getOutlines(bookId).size + 1}",
                    inputType = InputType.TYPE_CLASS_NUMBER,
                ),
                ElegantFormDialog.Field("title", "章节名称", "如：荒原中的相遇与羊的肖像", required = true),
                ElegantFormDialog.Field("summary", "核心情节 / 大纲概要", "这一章发生了什么，推进了什么...", minLines = 3, required = true),
                ElegantFormDialog.Field("takeaways", "脉络要点（选填）", "值得反复回味的要点...", minLines = 2),
            ),
            posterTheme = posterTheme,
        ) { v ->
            val title = v.getValue("title")
            val summary = v.getValue("summary")
            val order = v.getValue("order").toIntOrNull() ?: 1
            if (title.isNotEmpty() && summary.isNotEmpty()) {
                val outline = BookOutline(
                    bookId = bookId,
                    chapterOrder = order,
                    title = title,
                    summary = summary,
                    keyTakeaways = v.getValue("takeaways").ifBlank { null },
                )
                databaseHelper.insertOutline(outline)
                onOutlinesChanged(databaseHelper.getOutlines(bookId))
            }
        }
    }

    fun renderLocations(
        activity: Activity,
        databaseHelper: BookDatabaseHelper,
        bookId: Long,
        posterTheme: PaletteExtractorHelper.DetailPosterTheme,
        locations: List<BookLocation>,
        onLocationsChanged: (List<BookLocation>) -> Unit,
    ) {
        val container = activity.findViewById<LinearLayout>(R.id.detailLocationsContainer)
        val emptyView = activity.findViewById<TextView>(R.id.detailLocationsEmpty)
        container.removeAllViews()

        if (locations.isEmpty()) {
            emptyView.visibility = View.VISIBLE
            container.visibility = View.GONE
            return
        }

        emptyView.visibility = View.GONE
        container.visibility = View.VISIBLE

        locations.forEach { loc ->
            val item = activity.layoutInflater.inflate(R.layout.item_location_card, container, false)
            item.findViewById<TextView>(R.id.locationTypeBadge).apply {
                text = loc.locationType
                setTextColor(posterTheme.inkTertiary)
            }
            item.findViewById<TextView>(R.id.locationName).apply {
                text = loc.name
                setTextColor(posterTheme.inkPrimary)
            }

            val descView = item.findViewById<TextView>(R.id.locationDescription)
            if (loc.description.isNullOrBlank()) {
                descView.visibility = View.GONE
            } else {
                descView.visibility = View.VISIBLE
                descView.text = loc.description
                descView.setTextColor(posterTheme.inkSecondary)
            }

            val sigView = item.findViewById<TextView>(R.id.locationSignificance)
            if (loc.significance.isNullOrBlank()) {
                sigView.visibility = View.GONE
            } else {
                sigView.visibility = View.VISIBLE
                sigView.text = "象征 · ${loc.significance}"
                sigView.setTextColor(posterTheme.inkTertiary)
            }

            val coordView = item.findViewById<TextView>(R.id.locationCoordinates)
            if (loc.coordinates.isNullOrBlank()) {
                coordView.visibility = View.GONE
            } else {
                coordView.visibility = View.VISIBLE
                coordView.text = "方位 · ${loc.coordinates}"
                coordView.setTextColor(posterTheme.inkTertiary)
            }

            item.findViewById<TextView>(R.id.locationDeleteBtn).apply {
                setTextColor(posterTheme.inkTertiary)
                setOnClickListener {
                    ElegantConfirmDialog.show(
                        activity = activity,
                        title = "删除空间地标",
                        message = "确定要移除地标「${loc.name}」吗？",
                        confirmText = "删除",
                        isDanger = true,
                        posterTheme = posterTheme,
                        onConfirm = {
                            databaseHelper.deleteLocation(loc.id)
                            onLocationsChanged(databaseHelper.getLocations(bookId))
                        },
                    )
                }
            }

            container.addView(item)
        }
    }

    fun showAddLocationDialog(
        activity: Activity,
        databaseHelper: BookDatabaseHelper,
        bookId: Long,
        posterTheme: PaletteExtractorHelper.DetailPosterTheme,
        onLocationsChanged: (List<BookLocation>) -> Unit,
    ) {
        ElegantFormDialog.show(
            activity,
            title = "添加空间叙事地标",
            confirmText = "保存地标",
            fields = listOf(
                ElegantFormDialog.Field("name", "地标名称", "如：B-612小行星 / 贝克街221B", required = true),
                ElegantFormDialog.Field("type", "空间类型", "如：架空 / 都市 / 自然", preset = "都市"),
                ElegantFormDialog.Field("desc", "空间环境与景观描写", "描述这里的风貌与氛围...", minLines = 2),
                ElegantFormDialog.Field("sig", "情节与象征意义", "在这里发生了什么重要事件...", minLines = 2),
                ElegantFormDialog.Field("coord", "空间方位 / 坐标（选填）", "如：撒哈拉沙漠腹地 / 经纬度"),
            ),
            posterTheme = posterTheme,
        ) { v ->
            val name = v.getValue("name")
            if (name.isNotEmpty()) {
                val location = BookLocation(
                    bookId = bookId,
                    name = name,
                    locationType = v.getValue("type").ifBlank { "现实都市" },
                    description = v.getValue("desc").ifBlank { null },
                    significance = v.getValue("sig").ifBlank { null },
                    coordinates = v.getValue("coord").ifBlank { null },
                )
                databaseHelper.insertLocation(location)
                onLocationsChanged(databaseHelper.getLocations(bookId))
            }
        }
    }
}
