package com.example.readtrace.ui

import android.app.Activity
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.example.readtrace.R
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.data.UserPreferencesManager
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookCharacter
import com.example.readtrace.model.BookOutline
import com.example.readtrace.model.Note
import com.example.readtrace.model.NoteType
import com.example.readtrace.util.AiAssistantEngine
import com.example.readtrace.util.HapticFeedbackEngine
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * 🤖 AI 角色与故事大纲智能分析底板 (AiStoryAssistantBottomSheet)
 */
object AiStoryAssistantBottomSheet {

    fun show(activity: Activity, book: Book, onBookUpdated: () -> Unit) {
        val dialog = BottomSheetDialog(activity, R.style.Theme_ReadTrace_BottomSheetDialog)
        val view = LayoutInflater.from(activity).inflate(R.layout.dialog_ai_story_assistant_bottom_sheet, null)
        dialog.setContentView(view)

        dialog.behavior.apply {
            state = BottomSheetBehavior.STATE_EXPANDED
            skipCollapsed = true
        }

        val tvTitle = view.findViewById<TextView>(R.id.txtAiAssistantTitle)
        val tvSubtitle = view.findViewById<TextView>(R.id.txtAiAssistantSubtitle)
        val btnConfig = view.findViewById<View>(R.id.btnAiConfig)
        val loadingBox = view.findViewById<View>(R.id.aiLoadingBox)
        val contentScroll = view.findViewById<View>(R.id.aiContentScroll)
        val txtSourceTag = view.findViewById<TextView>(R.id.txtAiSourceTag)
        val txtPremise = view.findViewById<TextView>(R.id.txtAiPremise)
        val charsContainer = view.findViewById<LinearLayout>(R.id.aiCharactersContainer)
        val outlineContainer = view.findViewById<LinearLayout>(R.id.aiOutlineContainer)
        val btnFillDesc = view.findViewById<TextView>(R.id.btnAiFillDescription)
        val btnSaveNote = view.findViewById<TextView>(R.id.btnAiSaveAsNote)

        tvTitle.text = "AI 角色与故事大纲"
        tvSubtitle.text = "《${book.title}》· 智能梳理人物与脉络"

        var currentAnalysis: AiAssistantEngine.AiStoryAnalysis? = null

        fun runAnalysis() {
            loadingBox.visibility = View.VISIBLE
            contentScroll.visibility = View.GONE

            AiAssistantEngine.analyzeStory(
                context = activity,
                title = book.title,
                author = book.author,
                mediaType = book.mediaType,
                existingSummary = book.description,
            ) { analysis ->
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    currentAnalysis = analysis
                    loadingBox.visibility = View.GONE
                    contentScroll.visibility = View.VISIBLE

                    txtSourceTag.text = if (analysis.isFromOffline) "✦ 离线经典知识库" else "✦ AI 实时深度生成"
                    txtPremise.text = analysis.premise

                    val density = activity.resources.displayMetrics.density
                    fun dp(v: Int) = (v * density).toInt()

                    // 渲染角色列表
                    charsContainer.removeAllViews()
                    analysis.characters.forEach { char ->
                        val charCard = LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            setBackgroundResource(R.drawable.bg_status_chip)
                            setPadding(dp(12), dp(10), dp(12), dp(10))
                            val lp = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                            ).apply { bottomMargin = dp(8) }
                            layoutParams = lp

                            val topRow = LinearLayout(activity).apply {
                                orientation = LinearLayout.HORIZONTAL
                                val nameView = TextView(activity).apply {
                                    text = char.name
                                    textSize = 14f
                                    setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(activity, R.attr.rtInk))
                                    setTypeface(null, android.graphics.Typeface.BOLD)
                                    layoutParams = LinearLayout.LayoutParams(
                                        LinearLayout.LayoutParams.WRAP_CONTENT,
                                        LinearLayout.LayoutParams.WRAP_CONTENT,
                                    ).apply { weight = 1f }
                                }
                                val badgeView = TextView(activity).apply {
                                    text = char.identity
                                    textSize = 11f
                                    setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(activity, R.attr.rtOnAccent))
                                    setBackgroundResource(R.drawable.bg_dark_chip_selected)
                                    setPadding(dp(8), dp(2), dp(8), dp(2))
                                }
                                addView(nameView)
                                addView(badgeView)
                            }
                            val descView = TextView(activity).apply {
                                text = char.description
                                textSize = 12f
                                setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(activity, R.attr.rtMuted))
                                setLineSpacing(0f, 1.2f)
                                setPadding(0, dp(6), 0, 0)
                            }
                            addView(topRow)
                            addView(descView)
                        }
                        charsContainer.addView(charCard)
                    }

                    // 渲染分幕大纲
                    outlineContainer.removeAllViews()
                    analysis.outline.forEach { item ->
                        val outlineCard = LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            setBackgroundResource(R.drawable.bg_status_chip)
                            setPadding(dp(12), dp(10), dp(12), dp(10))
                            val lp = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                            ).apply { bottomMargin = dp(8) }
                            layoutParams = lp

                            val topRow = LinearLayout(activity).apply {
                                orientation = LinearLayout.HORIZONTAL
                                val phaseView = TextView(activity).apply {
                                    text = item.phase
                                    textSize = 11f
                                    setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(activity, R.attr.rtInk))
                                    setBackgroundResource(R.drawable.bg_status_chip)
                                    setPadding(dp(8), dp(2), dp(8), dp(2))
                                }
                                val titleView = TextView(activity).apply {
                                    text = item.title
                                    textSize = 13f
                                    setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(activity, R.attr.rtInk))
                                    setTypeface(null, android.graphics.Typeface.BOLD)
                                    setPadding(dp(8), 0, 0, 0)
                                }
                                addView(phaseView)
                                addView(titleView)
                            }
                            val summaryView = TextView(activity).apply {
                                text = item.summary
                                textSize = 12f
                                setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(activity, R.attr.rtMuted))
                                setLineSpacing(0f, 1.2f)
                                setPadding(0, dp(6), 0, 0)
                            }
                            addView(topRow)
                            addView(summaryView)
                        }
                        outlineContainer.addView(outlineCard)
                    }
                }
            }
        }

        btnConfig.setOnClickListener {
            HapticFeedbackEngine.lightClick(activity)
            showConfigDialog(activity) {
                runAnalysis()
            }
        }

        btnFillDesc.setOnClickListener {
            val a = currentAnalysis ?: return@setOnClickListener
            HapticFeedbackEngine.stampImpact(activity)
            val fullText = buildFormattedText(a)
            val db = BookDatabaseHelper.getInstance(activity)
            val updated = book.copy(description = fullText)
            db.updateBook(updated)
            onBookUpdated()
            Toast.makeText(activity, "角色与大纲已填入作品简介", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }

        btnSaveNote.setOnClickListener {
            val a = currentAnalysis ?: return@setOnClickListener
            HapticFeedbackEngine.cartridgeSnap(activity)
            val fullText = buildFormattedText(a)
            val db = BookDatabaseHelper.getInstance(activity)

            // 1. 存为深度笔记
            val note = Note(
                bookId = book.id,
                content = fullText,
                noteType = NoteType.NOTE,
                chapter = "AI 角色与大纲",
            )
            db.insertNote(note)

            // 2. 自动同步填充至人物角色谱
            a.characters.forEach { c ->
                db.insertCharacter(
                    BookCharacter(
                        bookId = book.id,
                        name = c.name,
                        roleTitle = c.identity,
                        description = c.description,
                        avatarEmoji = c.name.trim().take(1),
                    )
                )
            }

            // 3. 自动同步填充至章节大纲
            a.outline.forEachIndexed { index, o ->
                db.insertOutline(
                    BookOutline(
                        bookId = book.id,
                        chapterOrder = index + 1,
                        title = o.title,
                        summary = o.summary,
                        keyTakeaways = o.phase,
                    )
                )
            }

            onBookUpdated()
            Toast.makeText(activity, "角色谱与分幕大纲已入库沉淀", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }

        dialog.show()
        // 已配置本机 Key 或开启云端安全代理时直接分析；否则弹模式选择（取消走离线知识库兜底）
        if (!com.example.readtrace.util.AiChatClient.hasAvailableAi(activity)) {
            showConfigDialog(activity) { runAnalysis() }
        } else {
            runAnalysis()
        }
    }

    private fun buildFormattedText(a: AiAssistantEngine.AiStoryAnalysis): String {
        val sb = StringBuilder()
        sb.appendLine("【核心主旨与背景】")
        sb.appendLine(a.premise)
        sb.appendLine()
        sb.appendLine("【核心人物角色表】")
        a.characters.forEach {
            sb.appendLine("• ${it.name}（${it.identity}）：${it.description}")
        }
        sb.appendLine()
        sb.appendLine("【故事分幕与大纲】")
        a.outline.forEach {
            sb.appendLine("• [${it.phase}] ${it.title}：${it.summary}")
        }
        return sb.toString().trim()
    }

    private fun showConfigDialog(activity: Activity, onSaved: () -> Unit) {
        if (com.example.readtrace.auth.CloudAuthManager.isLoggedIn(activity)) {
            val proxyOn = UserPreferencesManager.isAiCloudProxyEnabled(activity)
            com.example.readtrace.util.ElegantChoiceDialog.show(
                activity = activity,
                title = "选择 AI 接入方式",
                choices = listOf(
                    com.example.readtrace.util.ElegantChoiceDialog.Choice(
                        label = "云端安全代理（推荐 · 密钥不进手机）",
                        subtitle = if (proxyOn) "当前已开启 · 调用后端 /ai/chat/completions" else "使用服务端环境变量托管 API Key",
                    ),
                    com.example.readtrace.util.ElegantChoiceDialog.Choice(
                        label = "本机直连 API Key",
                        subtitle = "自行填写 Base URL、模型与 sk- 密钥",
                    ),
                    com.example.readtrace.util.ElegantChoiceDialog.Choice(
                        label = "暂不使用（离线知识库）",
                        subtitle = "无需联网与密钥，直接生成参考内容",
                    ),
                ),
            ) { which ->
                when (which) {
                    0 -> {
                        UserPreferencesManager.setAiCloudProxyEnabled(activity, true)
                        com.example.readtrace.util.AppExecutors.io.execute {
                            val (_, msg) = com.example.readtrace.util.AiChatClient.checkCloudProxyStatus(activity)
                            com.example.readtrace.util.AppExecutors.onMain {
                                Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                                onSaved()
                            }
                        }
                    }
                    1 -> {
                        UserPreferencesManager.setAiCloudProxyEnabled(activity, false)
                        showLocalKeyDialog(activity, onSaved)
                    }
                    else -> onSaved()
                }
            }
            return
        }
        showLocalKeyDialog(activity, onSaved)
    }

    private fun showLocalKeyDialog(activity: Activity, onSaved: () -> Unit) {
        com.example.readtrace.util.ElegantFormDialog.show(
            activity = activity,
            title = "AI 助手模型配置",
            confirmText = "保 存",
            fields = listOf(
                com.example.readtrace.util.ElegantFormDialog.Field(
                    key = "apiKey",
                    label = "API Key（支持 B.AI / DeepSeek / OpenAI / Kimi）",
                    hint = "sk-...",
                    preset = UserPreferencesManager.getAiApiKey(activity),
                ),
                com.example.readtrace.util.ElegantFormDialog.Field(
                    key = "baseUrl",
                    label = "Base URL（可选，默认 B.AI 聚合网关）",
                    hint = UserPreferencesManager.DEFAULT_AI_BASE_URL,
                    preset = UserPreferencesManager.getAiBaseUrl(activity),
                ),
                com.example.readtrace.util.ElegantFormDialog.Field(
                    key = "model",
                    label = "Model（可选，如 glm-5.3-flash / deepseek-chat）",
                    hint = UserPreferencesManager.DEFAULT_AI_MODEL,
                    preset = UserPreferencesManager.getAiModel(activity),
                ),
            ),
            // 取消也继续分析：无密钥时走离线知识库兜底，避免底板卡在加载态
            onCancel = { onSaved() },
        ) { values ->
            UserPreferencesManager.setAiApiKey(activity, values["apiKey"].orEmpty())
            UserPreferencesManager.setAiBaseUrl(activity, values["baseUrl"].orEmpty())
            UserPreferencesManager.setAiModel(activity, values["model"].orEmpty())
            Toast.makeText(activity, "AI 配置已保存（密钥仅存本机）", Toast.LENGTH_SHORT).show()
            onSaved()
        }
    }
}
