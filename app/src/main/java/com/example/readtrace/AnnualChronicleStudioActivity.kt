package com.example.readtrace

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.model.Book
import com.example.readtrace.model.MediaType
import com.example.readtrace.ui.common.runOnIo
import com.example.readtrace.util.ElegantChoiceDialog
import com.example.readtrace.util.FloatingBack
import com.example.readtrace.util.HapticFeedbackEngine
import java.time.LocalDate

/**
 * 🏆 策展人年度精神年鉴 (AnnualChronicleStudioActivity)
 *
 * P12：摆脱大厂流水线式年度盘点，生成完全属于个人精神维度的艺术画册。
 * 页面架构：封面通行证 → 宏观足迹 → 巅峰海拔（六维心智雷达）→ 灵魂金句 →
 * 跨媒介星轨（年度最高分跨媒介作品）→ 护照印迹（月度完读分布）。
 * 支持一键渲染为印刷级竖版长图保存至相册。
 */
class AnnualChronicleStudioActivity : AppCompatActivity() {

    private lateinit var pagesContainer: LinearLayout
    private var year: Int = LocalDate.now().year

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_annual_chronicle)
        val isDark = com.example.readtrace.util.ThemeHelper.isDarkMode(this)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !isDark
            isAppearanceLightNavigationBars = !isDark
        }

        // 项目标准状态栏补偿：内容不再顶格进状态栏
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.chronicleRoot)) { view, insets ->
            val systemBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        pagesContainer = findViewById(R.id.chroniclePages)
        // 全站统一悬浮返回球（与广场/勋章页一致）
        FloatingBack.install(this, lightInDayMode = true)
        val tvYearToggle = findViewById<TextView>(R.id.chronicleYearToggle)
        tvYearToggle.text = year.toString()
        tvYearToggle.setOnClickListener {
            showYearPicker(tvYearToggle)
        }
        findViewById<TextView>(R.id.chronicleExport).setOnClickListener {
            HapticFeedbackEngine.stampImpact(this)
            showExportMenu()
        }

        buildChronicle()
    }

    private fun showYearPicker(anchor: TextView) {
        val currentYear = LocalDate.now().year
        val years = (currentYear downTo (currentYear - 5)).toList()
        val choices = years.map { y ->
            ElegantChoiceDialog.Choice(
                label = "${y} 年",
                subtitle = if (y == currentYear) "今年" else null,
            )
        }
        ElegantChoiceDialog.show(
            activity = this,
            title = "选择盘点年份",
            choices = choices,
            selectedIndex = years.indexOf(year).takeIf { it >= 0 },
        ) { which ->
            val selected = years[which]
            if (selected != year) {
                year = selected
                anchor.text = year.toString()
                HapticFeedbackEngine.pageTurnRustle(this)
                buildChronicle()
            }
        }
    }

    // ---------------------------------------------------------------- 统计

    private data class ChronicleStats(
        val addedCount: Int,
        val finishedCount: Int,
        val sessionMinutes: Int,
        val noteCount: Int,
        val topTags: List<Pair<String, Int>>,
        val bestWorks: List<Book>,
        val monthlyFinished: IntArray, // 长度 12
        val monthlyMinutes: IntArray,  // 长度 12
    )

    private fun collectStats(): ChronicleStats {
        val dbHelper = BookDatabaseHelper.getInstance(this)
        val allBooks = dbHelper.getBooksForList()
        val prefix = "$year-"

        val added = allBooks.filter { it.createdAt.startsWith(prefix) }
        val finished = allBooks.filter { it.finishDate?.startsWith(prefix) == true }
        val allSessions = dbHelper.getAllReadingSessions().filter { it.createdAt.startsWith(prefix) }
        val minutes = allSessions.sumOf { it.durationMinutes }
        // T4.6-b：原为逐作品 getNotes(b.id) 的 N+1 查询（T2.7 列举五处之外的第 6 处），
        // 改为一次批量取 (bookId, createdAt) 后内存聚合。
        // 语义等价：原实现只统计未删除作品的笔记，故此处按存活作品 id 集过滤。
        val liveBookIds = allBooks.mapTo(HashSet<Long>(allBooks.size)) { it.id }
        val notes = dbHelper.getAllNotesLite().count { (bookId, createdAt) ->
            bookId in liveBookIds && createdAt.startsWith(prefix)
        }

        val tagStats = dbHelper.getAllUniqueTags()
        val bestLite = finished.filter { it.rating != null }
            .sortedByDescending { it.rating ?: Double.NEGATIVE_INFINITY }
            .take(3)
        // 仅对榜首单条回查完整记录以保留 review 回退，避免为全库加载 description/review 长文
        val best = bestLite.mapIndexed { idx, book ->
            if (idx == 0 && book.shortComment.isNullOrBlank()) dbHelper.getBook(book.id) ?: book else book
        }

        val monthly = IntArray(12)
        finished.forEach { book ->
            book.finishDate?.let { date ->
                date.substring(5, 7).toIntOrNull()?.let { month ->
                    if (month in 1..12) monthly[month - 1]++
                }
            }
        }

        val monthlyMins = IntArray(12)
        allSessions.forEach { session ->
            if (session.createdAt.length >= 7) {
                session.createdAt.substring(5, 7).toIntOrNull()?.let { month ->
                    if (month in 1..12) monthlyMins[month - 1] += session.durationMinutes
                }
            }
        }

        return ChronicleStats(
            addedCount = added.size,
            finishedCount = finished.size,
            sessionMinutes = minutes,
            noteCount = notes,
            topTags = tagStats.take(6),
            bestWorks = best,
            monthlyFinished = monthly,
            monthlyMinutes = monthlyMins,
        )
    }

    // ---------------------------------------------------------------- 画册构建

    private fun buildChronicle() {
        pagesContainer.removeAllViews()
        val currentYear = year
        runOnIo({
            val stats = collectStats()
            val persona = BookDatabaseHelper.getInstance(this).getAnnualMindprintPersona()
            stats to persona
        }) { (stats, persona) ->
                if (currentYear != year) return@runOnIo
                pagesContainer.removeAllViews()

                // 页 1 · 封面：年度回顾
                addPage(
                    title = "$year 年度回顾",
                    body = "阅痕 ReadTrace\n\n" +
                        "这一年收录了 ${stats.addedCount} 部作品，\n" +
                        "完成了 ${stats.finishedCount} 部作品。",
                )

                // 页 2 · 统计概览
                addPage(
                    title = "年度统计",
                    body = "收录作品：${stats.addedCount} 部\n" +
                        "完成：${stats.finishedCount} 部\n" +
                        "专注时长：${formatMinutes(stats.sessionMinutes)}\n" +
                        "笔记与摘录：${stats.noteCount} 条\n" +
                        "常用标签：${stats.topTags.joinToString(" · ") { "${it.first}(${it.second})" }.ifBlank { "暂无" }}",
                    monthlyFinished = stats.monthlyFinished,
                )

                // 页 3 · 偏好画像：六维评分雷达
                addPage(
                    title = "六维评分偏好",
                    body = persona?.let {
                        "年度偏好：${it.personaTitle} —— ${it.personaDesc}"
                    } ?: "完成作品后，此处将显示六维评分均值。",
                    radar = persona?.avgMindprint,
                )

                // 页 4 · 年度摘录
                val quoteBook = stats.bestWorks.firstOrNull()
                addPage(
                    title = "年度摘录",
                    body = quoteBook?.let {
                        "「${it.shortComment ?: it.review?.lineSequence()?.firstOrNull() ?: "这一年还没有写下短评。"}」\n\n" +
                            "—— 《${it.title}》 · ${it.rating ?: "-"}/10"
                    } ?: "今年尚未记录摘录。",
                )

                // 页 5 · 年度高分作品
                val starTrail = stats.bestWorks.joinToString("\n") { book ->
                    "${book.mediaType.displayName} 《${book.title}》 · ${book.rating}"
                }
                addPage(
                    title = "高分作品",
                    body = if (starTrail.isBlank()) "暂无高分作品。" else "年度评分最高的作品：\n\n$starTrail",
                )

                // 页 6 · 月度完成分布
                val bar = buildMonthlyBar(stats.monthlyFinished)
                addPage(
                    title = "月度分布",
                    body = bar,
                )
        }
    }

    private fun addPage(
        title: String,
        body: String,
        radar: com.example.readtrace.model.BookMindprint? = null,
        monthlyFinished: IntArray? = null,
    ) {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // 画册页底色固定深色：年鉴须日夜恒定（导出一致），且避免日间玻璃白底配近白正文不可读
            setBackgroundResource(R.drawable.bg_chronicle_page)
            elevation = dp(6).toFloat()
            setPadding(dp(18), dp(18), dp(18), dp(20))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(16) }
        }

        page.addView(
            TextView(this).apply {
                text = title
                textSize = 17f
                // 固定用夜间 accent 色：深色画册底上日间深绿对比度不足
                setTextColor(android.graphics.Color.parseColor("#5E9E71"))
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            },
        )

        page.addView(
            com.example.readtrace.widget.DropCapTextView(this).apply {
                text = body
                textSize = 13.5f
                setTextColor(android.graphics.Color.parseColor("#E6FFFFFF"))
                setLineSpacing(dp(3).toFloat(), 1f)
                setPadding(0, dp(10), 0, 0)
            },
        )

        // 🌲 P15 文化宇宙年轮：月度完读足迹转为年轮环带
        monthlyFinished?.let { monthly ->
            page.addView(
                com.example.readtrace.widget.CulturalTreeRingsView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(230),
                    ).apply {
                        topMargin = dp(12)
                        gravity = android.view.Gravity.CENTER_HORIZONTAL
                    }
                    // 完读部数 → 沉浸深度量级（每部折算 30 分钟基准）
                    setData(IntArray(12) { monthly[it] * 30 })
                },
            )
        }

        radar?.let { mp ->
            page.addView(
                com.example.readtrace.widget.MindprintRadarView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(220),
                    ).apply { topMargin = dp(12) }
                    setMindprint(mp, animate = false)
                    // 画册卡片固定深底，雷达图须显式套用高对比浅色系配色，避免日间模式黑字撞深底不可读
                    applyPosterColors(
                        com.example.readtrace.widget.MindprintRadarView.RadarPosterColors(
                            web = 0x2EFFFFFF,
                            axis = 0x26FFFFFF,
                            ink = 0xFFEAE6DF.toInt(),
                            primary = 0xFF7FB28C.toInt(),
                            primaryFill = 0x447FB28C,
                            primaryText = 0xFF9AC9A6.toInt(),
                            compare = 0xFFDFB25C.toInt(),
                            compareFill = 0x33DFB25C,
                            compareText = 0xFFDFB25C.toInt(),
                            dotBorder = 0xFF14181E.toInt(),
                        ),
                    )
                },
            )
        }

        pagesContainer.addView(page)
    }

    private fun buildMonthlyBar(monthly: IntArray): String {
        val max = monthly.maxOrNull() ?: 0
        if (max == 0) return "这一年还没有完读记录，等待你盖上第一枚印章。"
        return monthly.mapIndexed { index, count ->
            val filled = if (max > 0) "▮".repeat((count.toFloat() / max * 10).toInt().coerceAtLeast(if (count > 0) 1 else 0)) else ""
            "%2d 月  %s %d".format(index + 1, filled.ifBlank { "·" }, count)
        }.joinToString("\n")
    }

    private fun formatMinutes(minutes: Int): String =
        if (minutes >= 60) "${minutes / 60} 小时 ${minutes % 60} 分钟" else "$minutes 分钟"

    // ---------------------------------------------------------------- 导出工坊 (4K 长图 & 多页矢量 PDF)

    private fun showExportMenu() {
        val choices = listOf(
            ElegantChoiceDialog.Choice(
                label = "导出 4K 印刷级长图 (PNG)",
                subtitle = "保存至系统相册，适合社交分享",
            ),
            ElegantChoiceDialog.Choice(
                label = "导出多页矢量画册 (PDF)",
                subtitle = "排版分章，适合打印与归档",
            ),
            ElegantChoiceDialog.Choice(
                label = "生成年度只读分享链接",
                subtitle = "免登录在线浏览年鉴与六维雷达，可在云端随时撤销",
            ),
        )
        ElegantChoiceDialog.show(
            activity = this,
            title = "选择导出格式",
            choices = choices,
        ) { which ->
            when (which) {
                0 -> exportChronicle()
                1 -> exportChronicleAsPdf()
                2 -> shareAnnualLink()
            }
        }
    }

    private fun shareAnnualLink() {
        val selectedYear = year
        runOnIo({
            val dbHelper = BookDatabaseHelper.getInstance(this)
            val stats = collectStats()
            val persona = dbHelper.getAnnualMindprintPersona()
            val allMindprints = dbHelper.getAllMindprints()
            val prefix = "$selectedYear-"
            val topWorks = dbHelper.getBooksForList()
                .filter { it.finishDate?.startsWith(prefix) == true && (it.rating ?: 0.0) > 0.0 }
                .sortedByDescending { it.rating ?: 0.0 }
                .take(6)

            org.json.JSONObject().apply {
                put("year", selectedYear)
                put("totalBooks", stats.addedCount)
                put("finishedBooks", stats.finishedCount)
                put("totalNotes", stats.noteCount)
                persona?.avgMindprint?.let { avg ->
                    put(
                        "avgMindprint",
                        org.json.JSONObject().apply {
                            put("depthScore", avg.depthScore)
                            put("artistryScore", avg.artistryScore)
                            put("emotionScore", avg.emotionScore)
                            put("logicScore", avg.logicScore)
                            put("difficultyScore", avg.difficultyScore)
                            put("healingScore", avg.healingScore)
                        },
                    )
                }
                if (topWorks.isNotEmpty()) {
                    val arr = org.json.JSONArray()
                    topWorks.forEach { lite ->
                        val full = if (lite.shortComment.isNullOrBlank()) dbHelper.getBook(lite.id) ?: lite else lite
                        val obj = org.json.JSONObject().apply {
                            put("syncId", "local-${full.id}")
                            put("title", full.title)
                            put("author", full.author.orEmpty())
                            put("category", full.category?.takeIf { it.isNotBlank() } ?: full.mediaType.displayName)
                            put("status", full.status.databaseValue)
                            put("coverUrl", full.coverUrl.orEmpty())
                            full.rating?.let { put("rating", it) }
                            put("shortComment", full.shortComment.orEmpty())
                            val reviewSnippet = full.review.orEmpty().trim()
                            put(
                                "review",
                                if (reviewSnippet.length > 300) reviewSnippet.take(300) + "…" else reviewSnippet,
                            )
                            allMindprints[full.id]?.let { mp ->
                                put(
                                    "mindprint",
                                    org.json.JSONObject().apply {
                                        put("depthScore", mp.depthScore)
                                        put("artistryScore", mp.artistryScore)
                                        put("emotionScore", mp.emotionScore)
                                        put("logicScore", mp.logicScore)
                                        put("difficultyScore", mp.difficultyScore)
                                        put("healingScore", mp.healingScore)
                                    },
                                )
                            }
                        }
                        arr.put(obj)
                    }
                    put("topBooks", arr)
                }
            }
        }) { snapshotJson ->
            com.example.readtrace.sync.CloudShareLinkHelper.createAndShare(
                activity = this,
                shareType = "annual",
                targetSyncId = "annual-$selectedYear",
                title = "${selectedYear} 年度阅读年鉴",
                shareTextPrefix = "阅痕年鉴",
                snapshotJson = snapshotJson,
            )
        }
    }

    private fun exportChronicle() {
        val scroll = findViewById<ScrollView>(R.id.chronicleScroll)
        val content = scroll.getChildAt(0)
        if (content.width <= 0) {
            Toast.makeText(this, "画册尚未渲染完成，请稍候", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "正在渲染印刷级长图…", Toast.LENGTH_SHORT).show()

        // P3 内存保护：限制最大维度 4096px，动态按比例缩放，避免多页超大长图 OOM
        val maxDimension = 4096f
        val rawHeight = content.height.toFloat()
        val scale = if (rawHeight > maxDimension) maxDimension / rawHeight else 1.0f
        val targetWidth = (content.width * scale).toInt().coerceAtLeast(1)
        val targetHeight = (content.height * scale).toInt().coerceAtLeast(1)

        val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (scale < 1.0f) {
            canvas.scale(scale, scale)
        }
        content.draw(canvas)
        val filename = "ReadTrace_AnnualChronicle_${year}_${System.currentTimeMillis()}.png"

        runOnIo({
            var success = false
            runCatching {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    val resolver = contentResolver
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, filename)
                        put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "image/png")
                        put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_PICTURES + "/ReadTrace")
                    }
                    resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)?.let { uri ->
                        resolver.openOutputStream(uri)?.use { out ->
                            success = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                        }
                    }
                } else {
                    val dir = java.io.File(
                        android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES),
                        "ReadTrace",
                    ).apply { if (!exists()) mkdirs() }
                    java.io.FileOutputStream(java.io.File(dir, filename)).use { out ->
                        success = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    }
                }
            }
            bitmap.recycle()
            success
        }) { success ->
            Toast.makeText(
                this,
                if (success) "长图已保存至相册 /Pictures/ReadTrace" else "导出失败，请重试",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    /**
     * F8: 将 6 页年鉴按 A4 标准分页导出为多页高清矢量 PDF 画册
     *
     * T4.7：原实现在后台线程调用 `content.draw(canvas)`。`content` 是 ScrollView 内**已 attach
     * 的屏幕 View 树**，View.draw 在非 UI 线程执行属未定义行为——可能绘出空白/错乱，
     * 或直接抛 "Only the original thread that created a view hierarchy can touch its views"。
     * 现改为两段式：**分页绘制留在主线程**（View 树只能在 UI 线程绘制，且此举保留了矢量输出），
     * **仅把 PDF 落盘与 MediaStore 写入移交后台**。
     */
    private fun exportChronicleAsPdf() {
        val scroll = findViewById<ScrollView>(R.id.chronicleScroll)
        val content = scroll.getChildAt(0)
        if (content.width <= 0) {
            Toast.makeText(this, "画册尚未渲染完成，请稍候", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "正在生成多页矢量 PDF 画册…", Toast.LENGTH_SHORT).show()

        // ① 主线程：分页绘制
        val pdfDocument = android.graphics.pdf.PdfDocument()
        var prepareError: Exception? = null

        try {
            // A4 标准比例 (1 : 1.414)
            val pageWidth = content.width
            val pageHeight = (pageWidth * 1.414f).toInt().coerceAtLeast(600)
            val totalPages = Math.ceil(content.height.toDouble() / pageHeight).toInt().coerceAtLeast(1)

            for (pageIndex in 0 until totalPages) {
                val pageInfo = android.graphics.pdf.PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageIndex + 1).create()
                val page = pdfDocument.startPage(pageInfo)
                val canvas = page.canvas

                canvas.save()
                canvas.translate(0f, -pageIndex * pageHeight.toFloat())
                content.draw(canvas)
                canvas.restore()

                pdfDocument.finishPage(page)
            }
        } catch (e: Exception) {
            prepareError = e
        }

        if (prepareError != null) {
            pdfDocument.close()
            Toast.makeText(this, "PDF 导出失败，请重试", Toast.LENGTH_SHORT).show()
            return
        }

        // ② 后台：PDF 落盘（上方已在主线程写完全部页面，此处仅顺序使用该 PdfDocument）
        runOnIo({
            var success = false
            var fileUri: android.net.Uri? = null
            val filename = "ReadTrace_AnnualChronicle_${year}_${System.currentTimeMillis()}.pdf"

            try {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    val resolver = contentResolver
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, filename)
                        put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                        put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOCUMENTS + "/ReadTrace")
                    }
                    resolver.insert(android.provider.MediaStore.Files.getContentUri("external"), values)?.let { uri ->
                        fileUri = uri
                        resolver.openOutputStream(uri)?.use { out ->
                            pdfDocument.writeTo(out)
                            success = true
                        }
                    }
                } else {
                    val dir = java.io.File(
                        android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOCUMENTS),
                        "ReadTrace",
                    ).apply { if (!exists()) mkdirs() }
                    val file = java.io.File(dir, filename)
                    java.io.FileOutputStream(file).use { out ->
                        pdfDocument.writeTo(out)
                        success = true
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("AnnualChronicle", "导出年度 PDF 失败", e)
            } finally {
                pdfDocument.close()
            }

            success
        }) { success ->
            if (success) {
                Toast.makeText(this, "PDF 已保存至 /Documents/ReadTrace", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, "PDF 导出失败，请重试", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
