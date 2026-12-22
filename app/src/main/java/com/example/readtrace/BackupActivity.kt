package com.example.readtrace

import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.ui.common.runOnIo
import com.example.readtrace.ui.common.runOnSerial
import com.example.readtrace.util.BackupHelper
import com.example.readtrace.util.ElegantConfirmDialog
import com.example.readtrace.util.FloatingBack
import com.example.readtrace.util.ViewAnimationHelper
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class BackupActivity : AppCompatActivity() {

    private lateinit var databaseHelper: BookDatabaseHelper
    private lateinit var backupStatSummary: TextView

    // SAF 文件保存 Launchers
    private val createJsonLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri != null) {
            exportDataToFile(uri, "json")
        }
    }

    private val createMdLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri: Uri? ->
        if (uri != null) {
            exportDataToFile(uri, "md")
        }
    }

    private val createCsvLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri: Uri? ->
        if (uri != null) {
            exportDataToFile(uri, "csv")
        }
    }

    // SAF 文件读取 Launcher
    private val openJsonLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            importDataFromFile(uri)
        }
    }

    private val openCsvLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            importCsvFromFile(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_backup)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.backupRoot)) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        databaseHelper = BookDatabaseHelper.getInstance(this)
        backupStatSummary = findViewById(R.id.backupStatSummary)

        FloatingBack.install(this, lightInDayMode = true)

        findViewById<View>(R.id.exportJsonCard).setOnClickListener {
            val fileName = "readtrace_backup_${getTimestampForFile()}.json"
            createJsonLauncher.launch(fileName)
        }

        findViewById<View>(R.id.exportMarkdownCard).setOnClickListener {
            val fileName = "readtrace_notes_${getTimestampForFile()}.md"
            createMdLauncher.launch(fileName)
        }

        findViewById<View>(R.id.exportCsvCard).setOnClickListener {
            val fileName = "readtrace_works_${getTimestampForFile()}.csv"
            createCsvLauncher.launch(fileName)
        }

        findViewById<View>(R.id.webdavSyncCard).setOnClickListener {
            startActivity(android.content.Intent(this, WebDavConfigActivity::class.java))
        }

        findViewById<View>(R.id.importJsonCard).setOnClickListener {
            openJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
        }

        findViewById<View>(R.id.wipeDataCard).setOnClickListener {
            showWipeDataDialog()
        }

        refreshStats()

        ViewAnimationHelper.playPageEnter(
            view = findViewById(R.id.backupContent),
            savedInstanceState = savedInstanceState,
        )
    }

    private fun refreshStats() {
        // T4.6-a：原用 getBooks()（SELECT *，含 description/review 长文）仅为取作品条数，
        // 改调既有的 getTotalBooksCount()——单行 COUNT 查询，不拖出任何文本列。
        val totalWorksCount = databaseHelper.getTotalBooksCount()
        val totalNotesCount = databaseHelper.getTotalNotesCount()
        backupStatSummary.text = getString(R.string.backup_stat_summary_format, totalWorksCount, totalNotesCount)
    }

    /**
     * 清空账号数据：打字二次验证对话框——必须完整输入「我确定删除账号数据」才能执行。
     * 删除操作在后台线程执行，避免大批量物理删除阻塞主线程。
     */
    private fun showWipeDataDialog() {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val confirmPhrase = "我确定删除账号数据"

        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(22), dp(18), dp(22), dp(20))
            setBackgroundResource(R.drawable.bg_elegant_dialog)
        }
        container.addView(TextView(this).apply {
            text = "🗑️ 清空账号数据"
            textSize = 16.5f
            setTextColor(0xFFC62828.toInt())
            letterSpacing = 0.02f
        })
        container.addView(TextView(this).apply {
            text = "即将删除全部作品、笔记、打卡、人物、大纲、评分雷达与曲目，\n操作不可恢复，且不会自动恢复预设。\n\n如确定继续，请输入下方文字："
            textSize = 12.5f
            setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(context, R.attr.rtInk))
            setPadding(0, dp(8), 0, dp(10))
        })
        container.addView(TextView(this).apply {
            text = "我确定删除账号数据"
            textSize = 13f
            setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(context, R.attr.rtAccent))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(10))
        })

        val input = android.widget.EditText(this).apply {
            hint = "在此输入验证文字"
            setTextIsSelectable(false)
            maxLines = 1
            setSingleLine(true)
            setTextSize(14f)
            setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(context, R.attr.rtInk))
            setBackgroundResource(R.drawable.bg_form_input)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        container.addView(input)

        val btnConfirm = TextView(this).apply {
            text = "确认清空（不可恢复）"
            gravity = android.view.Gravity.CENTER
            textSize = 14f
            isAllCaps = false
            setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(context, R.attr.rtAccentText))
            setBackgroundResource(R.drawable.bg_primary_button)
            isEnabled = false
            alpha = 0.35f
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                dp(44),
            ).apply { topMargin = dp(14) }
        }
        container.addView(btnConfirm)

        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val ok = s?.toString()?.trim() == confirmPhrase
                btnConfirm.isEnabled = ok
                btnConfirm.alpha = if (ok) 1f else 0.35f
            }
        })

        val btnCancel = TextView(this).apply {
            text = "取 消"
            gravity = android.view.Gravity.CENTER
            textSize = 14f
            isAllCaps = false
            setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(context, R.attr.rtChipIdleText))
            setBackgroundResource(R.drawable.bg_chip_picker_idle)
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                dp(44),
            ).apply { topMargin = dp(10) }
        }
        container.addView(btnCancel)

        val dialog = android.app.Dialog(this).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            setContentView(container)
            window?.apply {
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
                setLayout(
                    (resources.displayMetrics.widthPixels * 0.88f).toInt(),
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                )
                setGravity(android.view.Gravity.CENTER)
            }
        }
        btnCancel.setOnClickListener { dialog.dismiss() }

        // 确认回调需引用 dialog，故在 dialog 声明之后注册；执行清空前先关掉对话框
        btnConfirm.setOnClickListener {
            if (!btnConfirm.isEnabled) return@setOnClickListener
            dialog.dismiss()
            // 物理删除走串行队列：与导入/导出互斥，避免「清空」和「合入」抢同一份库
            runOnSerial({ databaseHelper.wipeAllUserData() }) { (books, notes) ->
                Toast.makeText(this, "已清空 $books 部作品、$notes 条笔记，可通过导入合并包重新恢复", Toast.LENGTH_LONG).show()
                refreshStats()
            }
        }
        dialog.show()
    }

    /**
     * T4.3：全表取数（含六阶维度）+ 三种格式纯 CPU 序列化 + 整包 toByteArray 再拷一份 + 写盘，
     * 原先由三个 SAF 回调直接调用而全程留在主线程，大库必然 ANR。
     * 现走串行队列（读库与导入/清空互斥），提示回主线程并由 UiAsync 统一判活。
     */
    private fun exportDataToFile(uri: Uri, format: String) {
        runOnSerial({
            runCatching {
                val fullWorks = databaseHelper.getAllFullWorkBackups()
                val content = when (format) {
                    "json" -> BackupHelper.generateJsonBackup(fullWorks)
                    "md" -> BackupHelper.generateMarkdownArchive(fullWorks)
                    "csv" -> BackupHelper.generateCsvExport(fullWorks)
                    else -> ""
                }
                contentResolver.openOutputStream(uri)?.use { outputStream ->
                    outputStream.write(content.toByteArray(Charsets.UTF_8))
                    outputStream.flush()
                }
            }.isSuccess
        }) { succeed ->
            val tip = if (succeed) R.string.backup_export_success else R.string.backup_export_failed
            Toast.makeText(this, tip, Toast.LENGTH_SHORT).show()
        }
    }

    private fun importDataFromFile(uri: Uri) {
        // P38-G3：读取 + JSON 解析是纯文件活儿，不触库，走 io；确认弹窗回主线程
        runOnIo({
            runCatching {
                val jsonString = contentResolver.openInputStream(uri)?.use { inputStream ->
                    inputStream.bufferedReader(Charsets.UTF_8).readText()
                }
                jsonString?.let { BackupHelper.parseJsonBackup(it) }
            }.getOrNull()
        }) { parseResult ->
            val (items, exportedAt) = parseResult ?: run {
                Toast.makeText(this, R.string.backup_import_failed, Toast.LENGTH_LONG).show()
                return@runOnIo
            }
            if (items.isEmpty()) {
                Toast.makeText(this, R.string.backup_import_empty, Toast.LENGTH_SHORT).show()
                return@runOnIo
            }

            val highOrderCount = items.sumOf {
                it.sessions.size + it.characters.size + it.outlines.size + it.locations.size + it.audioTracks.size +
                    (if (it.mindprint != null) 1 else 0)
            }
            val assetHint = if (highOrderCount > 0) "，以及 $highOrderCount 条关联记录" else ""

            ElegantConfirmDialog.show(
                activity = this,
                title = "📦 确认导入备份？",
                message = "检测到来自【$exportedAt】的备份，包含 ${items.size} 部作品及 ${items.sumOf { it.notes.size }} 条笔记$assetHint。\n\n导入将自动匹配合并现有数据，是否继续？",
                confirmText = "立即合入",
                isDanger = false,
                onConfirm = {
                    // 落库走串行队列：与清空/导出互斥
                    runOnSerial({ databaseHelper.importFullBackup(items) }) { (importedWorks, importedNotes) ->
                        refreshStats()
                        ElegantConfirmDialog.show(
                            activity = this,
                            title = "🎉 恢复完成",
                            message = getString(R.string.backup_import_success_format, importedWorks, importedNotes),
                            confirmText = "我知道了",
                            showCancel = false,
                            onConfirm = {},
                        )
                    }
                },
            )
        }
    }

    /**
     * T4.6-c：CSV 解析与落库原先全程留在主线程，与已后台化的 JSON 导入路径不对称。
     * 现照 [importDataFromFile] 范式对齐：解析入后台 → 确认弹窗回主线程 → 落库再入后台。
     */
    private fun importCsvFromFile(uri: Uri) {
        // 解析 CSV 是纯文件活儿，不触库，走 io
        runOnIo({
            runCatching {
                contentResolver.openInputStream(uri)?.use { inputStream ->
                    com.example.readtrace.util.BookCsvParser.parseRecords(inputStream)
                }
            }
        }) { parseOutcome ->
            if (parseOutcome.isFailure) {
                Toast.makeText(
                    this,
                    "解析 CSV 失败: ${parseOutcome.exceptionOrNull()?.message}",
                    Toast.LENGTH_LONG,
                ).show()
                return@runOnIo
            }
            val records = parseOutcome.getOrNull()
            if (records == null) {
                Toast.makeText(this, "无法读取 CSV 文件", Toast.LENGTH_SHORT).show()
                return@runOnIo
            }
            if (records.isEmpty()) {
                Toast.makeText(this, "未能从 CSV 解析出有效记录", Toast.LENGTH_SHORT).show()
                return@runOnIo
            }

            ElegantConfirmDialog.show(
                activity = this,
                title = "📑 确认导入 CSV 清单？",
                message = "检测到 CSV 清单包含 ${records.size} 部作品记录（含评分、短评与六维评分）。\n\n导入将自动匹配合并现有作品，是否继续？",
                confirmText = "立即导入",
                isDanger = false,
                onConfirm = {
                    // 落库走串行队列：与清空/导出互斥
                    runOnSerial({ databaseHelper.importParsedRecords(records) }) { count ->
                        refreshStats()
                        ElegantConfirmDialog.show(
                            activity = this,
                            title = "🎉 导入完成",
                            message = "成功合入/更新 $count 部作品记录！",
                            confirmText = "我知道了",
                            showCancel = false,
                            onConfirm = {},
                        )
                    }
                },
            )
        }
    }

    private fun getTimestampForFile(): String =
        LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmm"))

    override fun onDestroy() {
        super.onDestroy()
    }
}
