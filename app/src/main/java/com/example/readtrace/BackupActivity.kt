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
import com.example.readtrace.auth.CloudAuthManager
import com.example.readtrace.auth.RemoteAuthProviders
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.sync.CloudSyncEngine
import com.example.readtrace.sync.RemoteSyncClient
import com.example.readtrace.ui.CloudAuthActivity
import com.example.readtrace.ui.common.runOnIo
import com.example.readtrace.ui.common.runOnSerial
import com.example.readtrace.util.AppExecutors
import com.example.readtrace.util.BackupHelper
import com.example.readtrace.util.ElegantConfirmDialog
import com.example.readtrace.util.FloatingBack
import com.example.readtrace.util.ThemeHelper
import com.example.readtrace.util.ViewAnimationHelper
import java.text.SimpleDateFormat
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

class BackupActivity : AppCompatActivity() {

    private lateinit var databaseHelper: BookDatabaseHelper
    private lateinit var backupStatSummary: TextView
    private lateinit var btnCreateSnapshot: TextView
    private lateinit var btnRefreshSnapshots: TextView
    private lateinit var tvSnapshotHint: TextView
    private lateinit var cloudSnapshotsList: android.widget.LinearLayout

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
        btnCreateSnapshot = findViewById(R.id.btnCreateSnapshot)
        btnRefreshSnapshots = findViewById(R.id.btnRefreshSnapshots)
        tvSnapshotHint = findViewById(R.id.tvSnapshotHint)
        cloudSnapshotsList = findViewById(R.id.cloudSnapshotsList)

        FloatingBack.install(this, lightInDayMode = true)

        btnCreateSnapshot.setOnClickListener {
            if (!CloudAuthManager.isLoggedIn(this)) {
                startActivity(android.content.Intent(this, CloudAuthActivity::class.java))
                return@setOnClickListener
            }
            showCreateSnapshotDialog()
        }
        btnRefreshSnapshots.setOnClickListener { loadCloudSnapshots() }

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
        loadCloudSnapshots()

        ViewAnimationHelper.playPageEnter(
            view = findViewById(R.id.backupContent),
            savedInstanceState = savedInstanceState,
        )
    }

    override fun onResume() {
        super.onResume()
        loadCloudSnapshots()
    }

    private fun <T> callSyncWithRefresh(block: (String) -> RemoteSyncClient.Result<T>): RemoteSyncClient.Result<T> {
        val first = block(CloudAuthManager.accessToken(this))
        if (first is RemoteSyncClient.Result.Failure && first.httpCode == 401 && CloudAuthManager.refreshSessionSync(this)) {
            return block(CloudAuthManager.accessToken(this))
        }
        return first
    }

    private fun loadCloudSnapshots() {
        val loggedIn = CloudAuthManager.isLoggedIn(this)
        btnCreateSnapshot.text = if (loggedIn) "创建快照" else "去登录"
        btnRefreshSnapshots.visibility = if (loggedIn) View.VISIBLE else View.GONE
        cloudSnapshotsList.removeAllViews()
        if (!loggedIn) {
            tvSnapshotHint.text = "登录后可将当前云端记录一键存档，误删或冲突时随时回滚。"
            return
        }
        tvSnapshotHint.text = "自动保留最近 10 份 · 恢复前自动打安全备份"
        val client = RemoteAuthProviders.syncClient(CloudAuthManager.activeBaseUrl(this)) ?: return
        cloudSnapshotsList.addView(snapshotHintText("正在读取云端快照…"))
        AppExecutors.io.execute {
            val res = callSyncWithRefresh { token -> client.listSnapshots(token) }
            AppExecutors.onMain {
                if (isFinishing || isDestroyed) return@onMain
                cloudSnapshotsList.removeAllViews()
                when (res) {
                    is RemoteSyncClient.Result.Success -> {
                        if (res.data.isEmpty()) {
                            cloudSnapshotsList.addView(snapshotHintText("暂无云端快照，点击右上角「创建快照」立即存档。"))
                            return@onMain
                        }
                        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                        val density = resources.displayMetrics.density
                        fun dp(v: Int) = (v * density).toInt()
                        res.data.forEachIndexed { idx, snap ->
                            if (idx > 0) {
                                cloudSnapshotsList.addView(
                                    View(this).apply {
                                        layoutParams = android.widget.LinearLayout.LayoutParams(
                                            android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 1,
                                        )
                                        setBackgroundColor(ThemeHelper.resolveColor(this@BackupActivity, R.attr.rtDivider))
                                    },
                                )
                            }
                            val row = android.widget.LinearLayout(this).apply {
                                orientation = android.widget.LinearLayout.HORIZONTAL
                                gravity = android.view.Gravity.CENTER_VERTICAL
                                setPadding(0, dp(10), 0, dp(10))
                            }
                            val meta = android.widget.LinearLayout(this).apply {
                                orientation = android.widget.LinearLayout.VERTICAL
                                layoutParams = android.widget.LinearLayout.LayoutParams(
                                    0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
                                )
                            }
                            meta.addView(
                                TextView(this).apply {
                                    text = snap.label
                                    textSize = 13.5f
                                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                                    setTextColor(ThemeHelper.resolveColor(this@BackupActivity, R.attr.rtInk))
                                },
                            )
                            val kb = String.format(Locale.getDefault(), "%.1f", snap.sizeBytes / 1024.0)
                            meta.addView(
                                TextView(this).apply {
                                    text = "${fmt.format(Date(snap.createdAtEpochMs))} · ${snap.recordCount} 条 · ${kb}KB · #${snap.cursorSeq}"
                                    textSize = 11.5f
                                    setTextColor(ThemeHelper.resolveColor(this@BackupActivity, R.attr.rtMuted))
                                },
                            )
                            row.addView(meta)
                            val restoreBtn = TextView(this).apply {
                                text = "恢复"
                                textSize = 12f
                                setTypeface(typeface, android.graphics.Typeface.BOLD)
                                setTextColor(ThemeHelper.resolveColor(this@BackupActivity, R.attr.rtPrimaryBtnText))
                                setBackgroundResource(R.drawable.bg_primary_button)
                                setPadding(dp(12), dp(5), dp(12), dp(5))
                                isClickable = true
                                isFocusable = true
                                setOnClickListener { confirmRestoreSnapshot(snap) }
                            }
                            row.addView(restoreBtn)
                            cloudSnapshotsList.addView(row)
                        }
                    }
                    is RemoteSyncClient.Result.Failure -> {
                        cloudSnapshotsList.addView(snapshotHintText("读取失败：${res.message}"))
                    }
                }
            }
        }
    }

    private fun showCreateSnapshotDialog() {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(22), dp(18), dp(22), dp(20))
            setBackgroundResource(R.drawable.bg_elegant_dialog)
        }
        container.addView(
            TextView(this).apply {
                text = "创建云端快照"
                textSize = 16.5f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(ThemeHelper.resolveColor(this@BackupActivity, R.attr.rtInk))
            },
        )
        container.addView(
            TextView(this).apply {
                text = "保存当前云端全部记录的压缩快照，超出 10 份自动淘汰最旧一份。"
                textSize = 12.5f
                setTextColor(ThemeHelper.resolveColor(this@BackupActivity, R.attr.rtMuted))
                setPadding(0, dp(6), 0, dp(12))
            },
        )
        val input = android.widget.EditText(this).apply {
            hint = "备注（例如：改版前备份）"
            maxLines = 1
            setSingleLine(true)
            setTextSize(14f)
            setTextColor(ThemeHelper.resolveColor(this@BackupActivity, R.attr.rtInk))
            setBackgroundResource(R.drawable.bg_form_input)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        container.addView(input)

        val btnConfirm = TextView(this).apply {
            text = "立即保存快照"
            gravity = android.view.Gravity.CENTER
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(ThemeHelper.resolveColor(this@BackupActivity, R.attr.rtPrimaryBtnText))
            setBackgroundResource(R.drawable.bg_primary_button)
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, dp(44),
            ).apply { topMargin = dp(14) }
        }
        container.addView(btnConfirm)

        val dialog = android.app.Dialog(this).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            setContentView(container)
            window?.apply {
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
                setLayout((resources.displayMetrics.widthPixels * 0.88f).toInt(), android.widget.LinearLayout.LayoutParams.WRAP_CONTENT)
                setGravity(android.view.Gravity.CENTER)
            }
        }
        btnConfirm.setOnClickListener {
            val label = input.text.toString().trim().ifBlank { "手动快照" }
            dialog.dismiss()
            val client = RemoteAuthProviders.syncClient(CloudAuthManager.activeBaseUrl(this)) ?: return@setOnClickListener
            btnCreateSnapshot.isEnabled = false
            Toast.makeText(this, "正在创建云端快照…", Toast.LENGTH_SHORT).show()
            AppExecutors.io.execute {
                val res = callSyncWithRefresh { token -> client.createSnapshot(token, label) }
                AppExecutors.onMain {
                    if (isFinishing || isDestroyed) return@onMain
                    btnCreateSnapshot.isEnabled = true
                    when (res) {
                        is RemoteSyncClient.Result.Success -> {
                            Toast.makeText(this, "已创建快照「${res.data.label}」（${res.data.recordCount} 条）", Toast.LENGTH_SHORT).show()
                            loadCloudSnapshots()
                        }
                        is RemoteSyncClient.Result.Failure -> {
                            Toast.makeText(this, "创建失败：${res.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun confirmRestoreSnapshot(snap: RemoteSyncClient.SnapshotSummary) {
        ElegantConfirmDialog.show(
            activity = this,
            title = "恢复「${snap.label}」？",
            message = "系统会先自动打一份「恢复前自动备份」以便随时反悔，再将云端记录回滚到该快照（${snap.recordCount} 条）并立即同步到本机。",
            confirmText = "确认恢复",
            isDanger = true,
            onConfirm = {
                val client = RemoteAuthProviders.syncClient(CloudAuthManager.activeBaseUrl(this)) ?: return@show
                AppExecutors.io.execute {
                    val res = callSyncWithRefresh { token -> client.restoreSnapshot(token, snap.id) }
                    AppExecutors.onMain {
                        if (isFinishing || isDestroyed) return@onMain
                        when (res) {
                            is RemoteSyncClient.Result.Success -> {
                                Toast.makeText(
                                    this,
                                    "已恢复 ${res.data.restoredRecords} 条（自动备份 #${res.data.safetySnapshotId}），正在同步…",
                                    Toast.LENGTH_LONG,
                                ).show()
                                loadCloudSnapshots()
                                CloudSyncEngine.performSync(this) {
                                    if (!isFinishing && !isDestroyed) refreshStats()
                                }
                            }
                            is RemoteSyncClient.Result.Failure -> {
                                Toast.makeText(this, "恢复失败：${res.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
            },
        )
    }

    private fun snapshotHintText(msg: String): TextView = TextView(this).apply {
        text = msg
        textSize = 12f
        setTextColor(ThemeHelper.resolveColor(this@BackupActivity, R.attr.rtMuted))
        setPadding(0, 6, 0, 6)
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
            text = "清空账号数据"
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
                title = "确认导入备份？",
                message = "检测到来自【$exportedAt】的备份，包含 ${items.size} 部作品及 ${items.sumOf { it.notes.size }} 条笔记$assetHint。\n\n导入将自动匹配合并现有数据，是否继续？",
                confirmText = "立即合入",
                isDanger = false,
                onConfirm = {
                    // 落库走串行队列：与清空/导出互斥
                    runOnSerial({ databaseHelper.importFullBackup(items) }) { (importedWorks, importedNotes) ->
                        refreshStats()
                        ElegantConfirmDialog.show(
                            activity = this,
                            title = "恢复完成",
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
                title = "确认导入 CSV 清单？",
                message = "检测到 CSV 清单包含 ${records.size} 部作品记录（含评分、短评与六维评分）。\n\n导入将自动匹配合并现有作品，是否继续？",
                confirmText = "立即导入",
                isDanger = false,
                onConfirm = {
                    // 落库走串行队列：与清空/导出互斥
                    runOnSerial({ databaseHelper.importParsedRecords(records) }) { count ->
                        refreshStats()
                        ElegantConfirmDialog.show(
                            activity = this,
                            title = "导入完成",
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
