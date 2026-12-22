package com.example.readtrace

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Layout
import android.text.StaticLayout
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookCharacter
import com.example.readtrace.model.BookLocation
import com.example.readtrace.model.BookMindprint
import com.example.readtrace.model.BookOutline
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
import com.example.readtrace.model.Note
import com.example.readtrace.model.NoteType
import com.example.readtrace.model.ReadingSession
import com.example.readtrace.ui.common.runOnIo
import com.example.readtrace.util.CoverImageHelper
import com.example.readtrace.util.ElegantChoiceDialog
import com.example.readtrace.util.ElegantConfirmDialog
import com.example.readtrace.util.ElegantFormDialog
import com.example.readtrace.util.MotionTokens
import com.example.readtrace.util.PaletteExtractorHelper
import com.example.readtrace.util.ViewAnimationHelper
import java.text.DecimalFormat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

class BookDetailActivity : AppCompatActivity() {
    private lateinit var databaseHelper: BookDatabaseHelper
    private var bookId: Long = NO_BOOK_ID
    private var currentBook: Book? = null
    private var lastBundle: DetailBundle? = null
    private var posterTheme: PaletteExtractorHelper.DetailPosterTheme =
        PaletteExtractorHelper.defaultPosterTheme(isNightFallback = true)
    private var activeNavIndex = 0
    private var lastExtractedCoverPath: String? = null
    private var scrollTopFadeProgress = 0f

    /**
     * 共享元素转场是否仍被挂起（见 onCreate 里的 postponeEnterTransition）。
     * 用标志位而不是直接多次调用 `startPostponedEnterTransition()`：
     * 封面回调与兜底超时可能都会触发，只允许放行一次。
     */
    private var sharedCoverAwaitingRelease = false

    /**
     * 封面就位 / 兜底超时后放行被挂起的共享元素转场。
     * 幂等：重复调用只有第一次生效。
     */
    private fun releaseSharedCoverTransition() {
        if (!sharedCoverAwaitingRelease) return
        sharedCoverAwaitingRelease = false
        startPostponedEnterTransition()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_book_detail)

        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        posterTheme = PaletteExtractorHelper.defaultPosterTheme(isNightFallback = isNight)

        val detailTopBar = findViewById<View>(R.id.detailTopBar)
        val mainScrollView = findViewById<ScrollView>(R.id.detailScrollView)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.detailRoot)) { _, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            detailTopBar.setPadding(systemBars.left, systemBars.top, systemBars.right, 0)
            mainScrollView.setPadding(
                dpToPx(24) + systemBars.left,
                systemBars.top + dpToPx(60),
                dpToPx(24) + systemBars.right,
                systemBars.bottom + dpToPx(48),
            )
            insets
        }

        databaseHelper = BookDatabaseHelper.getInstance(this)
        bookId = intent.getLongExtra(EXTRA_BOOK_ID, NO_BOOK_ID)
        if (bookId == NO_BOOK_ID) {
            val dataUri = intent.data
            if (dataUri != null && dataUri.scheme.equals("readtrace", ignoreCase = true) && dataUri.host.equals("work", ignoreCase = true)) {
                bookId = dataUri.lastPathSegment?.toLongOrNull() ?: NO_BOOK_ID
            }
        }
        if (bookId == NO_BOOK_ID) {
            showMissingBookAndClose()
            return
        }

        val coverDiorama = findViewById<com.example.readtrace.widget.DioramaBoxView>(R.id.detailCoverDiorama)
        val coverContainer = findViewById<View>(R.id.detailCoverContainer)
        var hasSharedCoverTransition = false
        if (coverContainer != null) {
            // 共享元素转场的接收端：把发起方传来的唯一名字挂到目标容器上。
            // 名字不匹配时 Android 找不到共享元素，会静默退化成普通转场——
            // 所以这里必须与发起方（LibraryFragment.openDetailWithSharedCover）严格一致。
            val sharedCoverName = intent.getStringExtra(EXTRA_SHARED_COVER_NAME)
            if (!sharedCoverName.isNullOrBlank()) {
                hasSharedCoverTransition = true
                coverContainer.transitionName = sharedCoverName
                // 封面要等后台线程取出 Book 后才真正开始加载（见 loadDetailData → renderBook）。
                // 不挂住转场的话，Hero 会拖着一个空占位图飞过去，落地后才"啪"地出现封面。
                // 这里只挂起，放行交给 renderBook 里 loadCover 的 onSettled。
                // 另配兜底超时：数据异常时不能让用户永远停在"没有详情页"的状态。
                postponeEnterTransition()
                sharedCoverAwaitingRelease = true
                window.decorView.postDelayed({
                    releaseSharedCoverTransition()
                }, SHARED_COVER_TIMEOUT_MS)
            }
        }

        if (coverDiorama != null) {
            val density = resources.displayMetrics.density
            coverDiorama.maxTiltAngle = 9f
            coverDiorama.maxParallaxTranslationDp = 5f
            coverDiorama.allowParentIntercept = false
            findViewById<com.example.readtrace.widget.GlassRefractionOverlay>(R.id.detailCoverGlassOverlay)
                ?.cornerRadius = 10f * density
            findViewById<com.example.readtrace.widget.HolographicSpecularOverlayView>(R.id.detailCoverSpecularOverlay)
                ?.cornerRadius = 10f * density

            val gyroscopeHelper = com.example.readtrace.util.GyroscopeParallaxHelper(this)
            gyroscopeHelper.bindLifecycle(lifecycle)
            gyroscopeHelper.setOnTiltChangedListener { pitch, roll ->
                coverDiorama.setGyroscopeTilt(pitch, roll)
            }
        } else if (coverContainer != null) {
            val gyroscopeHelper = com.example.readtrace.util.GyroscopeParallaxHelper(this)
            gyroscopeHelper.bind3DParallax(coverContainer, maxRotation = 12f, maxTranslation = 14f)
            gyroscopeHelper.bindLifecycle(lifecycle)
        }

        findViewById<View>(R.id.detailBackButton).setOnClickListener {
            com.example.readtrace.util.HapticFeedbackEngine.lightClick(this)
            supportFinishAfterTransition()
        }
        findViewById<View>(R.id.detailMoreButton).setOnClickListener {
            showMoreActionsDialog()
        }
        // 📱 P14 全屏左边缘侧滑返回手势
        com.example.readtrace.util.EdgeSwipeDismissHelper.install(this)
        findViewById<View>(R.id.detailQuickNoteBtn).setOnClickListener {
            startActivity(AddNoteActivity.createAddIntent(this, bookId))
        }
        findViewById<View>(R.id.detailNotesAddButton).setOnClickListener {
            startActivity(AddNoteActivity.createAddIntent(this, bookId))
        }
        findViewById<View>(R.id.detailAddCharButton).setOnClickListener {
            showCharacterSourceDialog()
        }
        findViewById<View>(R.id.detailAddOutlineButton).setOnClickListener {
            showOutlineSourceDialog()
        }
        findViewById<View>(R.id.detailEditMindprintBtn).setOnClickListener {
            showEditMindprintDialog()
        }
        findViewById<View>(R.id.detailAddLocationBtn).setOnClickListener {
            showAddLocationDialog()
        }
        findViewById<View>(R.id.metricRatingBlock).setOnClickListener {
            val book = currentBook ?: return@setOnClickListener
            com.example.readtrace.util.HapticFeedbackEngine.lightClick(this)
            com.example.readtrace.ui.DimensionalScoringBottomSheet.show(
                activity = this,
                workTitle = book.title,
                mediaType = book.mediaType,
                currentScore = book.rating,
            ) { newScore ->
                val updated = book.copy(rating = newScore, updatedAt = formatNowTimestamp())
                databaseHelper.updateBook(updated)
                currentBook = updated
                renderBook(updated)
            }
        }
        findViewById<View>(R.id.metricStatusBlock).setOnClickListener {
            currentBook?.let { showChangeStatusDialog(it) }
        }

        // 📑 极简下划线导航条 + 顶栏滚动渐显
        val navOverview = findViewById<TextView>(R.id.navTabOverview)
        val navNotes = findViewById<TextView>(R.id.navTabNotes)
        val navCharacters = findViewById<TextView>(R.id.navTabCharacters)
        val navTimeline = findViewById<TextView>(R.id.navTabTimeline)

        // 计算目标视图相对滚动内容根布局的绝对纵向偏移（跨越任意嵌套层级与横向滚动容器）
        val scrollContentRoot = mainScrollView.getChildAt(0)
        fun View.offsetTopToRoot(): Int {
            var offset = 0
            var current: View? = this
            while (current != null && current !== scrollContentRoot) {
                offset += current.top
                current = current.parent as? View
            }
            return offset
        }

        findViewById<View>(R.id.metricNotesBlock).setOnClickListener {
            activeNavIndex = 1
            applyNavTabStyles()
            val y = (findViewById<View>(R.id.detailSectionNotesTitle).offsetTopToRoot() - dpToPx(14)).coerceAtLeast(0)
            mainScrollView.smoothScrollTo(0, y)
        }

        navOverview.setOnClickListener {
            activeNavIndex = 0
            applyNavTabStyles()
            mainScrollView.smoothScrollTo(0, 0)
        }
        navNotes.setOnClickListener {
            activeNavIndex = 1
            applyNavTabStyles()
            val y = (findViewById<View>(R.id.detailSectionNotesTitle).offsetTopToRoot() - dpToPx(14)).coerceAtLeast(0)
            mainScrollView.smoothScrollTo(0, y)
        }
        navCharacters.setOnClickListener {
            activeNavIndex = 2
            applyNavTabStyles()
            val y = (findViewById<View>(R.id.detailSectionCharTitle).offsetTopToRoot() - dpToPx(14)).coerceAtLeast(0)
            mainScrollView.smoothScrollTo(0, y)
        }
        navTimeline.setOnClickListener {
            activeNavIndex = 3
            applyNavTabStyles()
            val y = (findViewById<View>(R.id.detailTimelineSection).offsetTopToRoot() - dpToPx(14)).coerceAtLeast(0)
            mainScrollView.smoothScrollTo(0, y)
        }

        val fadeDistance = dpToPx(96).toFloat()
        mainScrollView.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            val p = (scrollY / fadeDistance).coerceIn(0f, 1f)
            scrollTopFadeProgress = p
            applyTopBarScrollState()
        }

        // ⏳ 时间轴筛选按钮
        val filterAll = findViewById<TextView>(R.id.detailTimelineFilterAll)
        val filterSessions = findViewById<TextView>(R.id.detailTimelineFilterSessions)
        val filterNotes = findViewById<TextView>(R.id.detailTimelineFilterNotes)

        fun updateFilterUi(filter: TimelineFilter) {
            currentTimelineFilter = filter
            applyTimelineFilterStyles()
            currentBook?.let { refreshTimelineOnly(it) }
        }

        filterAll.setOnClickListener { updateFilterUi(TimelineFilter.ALL) }
        filterSessions.setOnClickListener { updateFilterUi(TimelineFilter.SESSIONS_ONLY) }
        filterNotes.setOnClickListener { updateFilterUi(TimelineFilter.NOTES_ONLY) }

        findViewById<View>(R.id.detailTimelineExportBtn).setOnClickListener {
            exportTimelineAsLongImage()
        }
        findViewById<View>(R.id.detailCompareMindprintBtn).setOnClickListener {
            showCompareMindprintDialog()
        }
        findViewById<View>(R.id.detailExportWidgetBtn).setOnClickListener {
            showSelectWidgetThemeDialog()
        }

        // 注入轻盈手势触感反馈
        listOfNotNull<View>(
            findViewById(R.id.detailBackButton),
            findViewById(R.id.detailMoreButton),
            findViewById(R.id.detailQuotePosterButton),
            findViewById(R.id.detailRead3DButton),
            findViewById(R.id.detailExLibrisButton),
            findViewById(R.id.detailQuickNoteBtn),
            findViewById(R.id.detailAddCharButton),
            findViewById(R.id.detailAddOutlineButton),
            findViewById(R.id.detailAddLocationBtn),
            findViewById(R.id.detailEditMindprintBtn),
            findViewById(R.id.detailCompareMindprintBtn),
            findViewById(R.id.detailExportWidgetBtn),
            findViewById(R.id.detailTimelineExportBtn),
        ).forEach { ViewAnimationHelper.attachSpringTouch(it) }

        applyPosterTheme(posterTheme, rebindLists = false)
        ViewAnimationHelper.playPageEnter(
            view = findViewById(R.id.detailContent),
            savedInstanceState = savedInstanceState,
            skipAnimation = hasSharedCoverTransition,
        )
    }

    /** 详情页数据加载代际：快速进出/切书时过期回调自我作废（P38-P1） */
    private var detailLoadSeq = 0

    override fun onResume() {
        super.onResume()
        if (bookId == NO_BOOK_ID) return
        val seq = ++detailLoadSeq
        // P38-P1：原主线程 12 连查全部后台化；notes/locations/outlines 只查一次复用
        runOnIo({ loadDetailBundle() }) { bundle ->
            if (seq != detailLoadSeq) return@runOnIo
            if (bundle == null) {
                showMissingBookAndClose()
                return@runOnIo
            }
            currentBook = bundle.book
            lastBundle = bundle
            renderBook(bundle.book)
            renderCollection(bundle.book)
            renderNotes(bundle.notes)
            renderCharacters(bundle.characters)
            renderOutlines(bundle.outlines)
            renderMindprint(bundle.mindprint)
            renderVibeChips(bundle.book)
            renderLocations(bundle.locations)
            renderTimeline(bundle.book, bundle.sessions, bundle.notes, bundle.locations, bundle.outlines)
            renderSimilarBooks(bundle.similar)
            findViewById<TextView>(R.id.detailMetricNotesValue)?.text = bundle.notes.size.toString()
        }
    }

    /** 详情页一次性取数结果：把 8 次串行查询打包，避免回主线程时丢字段 */
    private data class DetailBundle(
        val book: Book,
        val notes: List<Note>,
        val characters: List<BookCharacter>,
        val outlines: List<BookOutline>,
        val mindprint: BookMindprint,
        val locations: List<BookLocation>,
        val sessions: List<ReadingSession>,
        val similar: List<com.example.readtrace.util.SimilarBookRecommendation>,
    )

    /** 作品不存在时返回 null，交由调用方决定提示与关闭 */
    private fun loadDetailBundle(): DetailBundle? {
        val book = databaseHelper.getBook(bookId) ?: return null
        return DetailBundle(
            book = book,
            notes = databaseHelper.getNotes(bookId),
            characters = databaseHelper.getCharacters(bookId),
            outlines = databaseHelper.getOutlines(bookId),
            mindprint = databaseHelper.getMindprint(bookId),
            locations = databaseHelper.getLocations(bookId),
            sessions = databaseHelper.getReadingSessions(bookId),
            similar = com.example.readtrace.util.BookSimilarityEngine.findSimilarBooks(book, databaseHelper, limit = 2),
        )
    }

    private fun renderCollection(book: Book) {
        val hasCollectionInfo = !book.buyChannel.isNullOrBlank() ||
            !book.shelfLocation.isNullOrBlank() ||
            !book.bindingType.isNullOrBlank() ||
            book.buyPrice != null

        findViewById<View>(R.id.detailCollectionCard).visibility =
            if (book.mediaType == MediaType.BOOK && hasCollectionInfo) View.VISIBLE else View.GONE

        findViewById<TextView>(R.id.detailBuyChannel).text = valueOrFallback(book.buyChannel)
        findViewById<TextView>(R.id.detailShelfLocation).text = valueOrFallback(book.shelfLocation)
        findViewById<TextView>(R.id.detailBindingType).text = valueOrFallback(book.bindingType)
        findViewById<TextView>(R.id.detailBuyPrice).text = book.buyPrice?.let {
            String.format(Locale.getDefault(), "¥ %.2f", it)
        } ?: getString(R.string.not_recorded)
    }


    private fun renderCharacters(characters: List<com.example.readtrace.model.BookCharacter>) {
        val container = findViewById<LinearLayout>(R.id.detailCharsContainer)
        val emptyView = findViewById<TextView>(R.id.detailCharsEmpty)
        container.removeAllViews()

        if (characters.isEmpty()) {
            emptyView.visibility = View.VISIBLE
            container.visibility = View.GONE
            return
        }

        emptyView.visibility = View.GONE
        container.visibility = View.VISIBLE

        characters.forEach { char ->
            val item = layoutInflater.inflate(R.layout.item_character_card, container, false)
            val avatarView = item.findViewById<TextView>(R.id.charAvatarEmoji)
            val rawEmoji = char.avatarEmoji.trim()
            avatarView.text = if (rawEmoji.isEmpty() || rawEmoji == "👤" || rawEmoji == "🎭") {
                char.name.trim().take(1).ifEmpty { "·" }
            } else {
                rawEmoji
            }
            avatarView.setTextColor(posterTheme.inkPrimary)
            avatarView.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(posterTheme.chipFillColor)
                setStroke(dpToPx(1), posterTheme.chipStrokeColor)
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
                    activity = this,
                    title = "删除人物角色",
                    message = "确定要从人物谱中移除「${char.name}」吗？",
                    confirmText = "删除",
                    isDanger = true,
                    posterTheme = posterTheme,
                    onConfirm = {
                        databaseHelper.deleteCharacter(char.id)
                        val refreshed = databaseHelper.getCharacters(bookId)
                        lastBundle = lastBundle?.copy(characters = refreshed)
                        renderCharacters(refreshed)
                    },
                )
            }
            ViewAnimationHelper.attachSpringTouch(delBtn)

            container.addView(item)
        }
    }

    /** 角色来源选择：AI 智能生成（需已配置 sk- 密钥）或手动录入 */
    private fun showCharacterSourceDialog() {
        ElegantChoiceDialog.show(
            activity = this,
            title = "添加人物角色",
            choices = listOf(
                ElegantChoiceDialog.Choice("AI 生成角色谱", "约 1~3 分钟梳理核心人物"),
                ElegantChoiceDialog.Choice("手动添加角色", "录入姓名、身份与羁绊"),
            ),
            posterTheme = posterTheme,
        ) { which ->
            if (which == 0) generateCharactersWithAi() else showAddCharacterDialog()
        }
    }

    /** 用 AI 生成作品的核心人物角色谱，按姓名去重后追加入库 */
    private fun generateCharactersWithAi() {
        val book = currentBook ?: return
        val addBtn = findViewById<TextView>(R.id.detailAddCharButton)
        addBtn.text = "⏳ AI 生成中..."
        addBtn.isEnabled = false
        Toast.makeText(this, "AI 正在梳理《${book.title}》的核心人物，请稍候", Toast.LENGTH_SHORT).show()

        com.example.readtrace.util.AiAssistantEngine.analyzeStory(
            context = this,
            title = book.title,
            author = book.author,
            mediaType = book.mediaType,
            existingSummary = book.description,
        ) { analysis ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                addBtn.text = "+ 添加角色"
                addBtn.isEnabled = true

                if (analysis.characters.isEmpty()) {
                    Toast.makeText(this, "AI 未返回可用角色，请稍后重试", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }

                // 按姓名去重：已存在的角色不重复写入，新角色追加入库
                val existingNames = databaseHelper.getCharacters(bookId)
                    .filter { !it.isDeleted }
                    .map { it.name.trim() }
                    .toHashSet()
                var added = 0
                analysis.characters.forEach { c ->
                    if (c.name.isNotBlank() && existingNames.add(c.name.trim())) {
                        databaseHelper.insertCharacter(
                            com.example.readtrace.model.BookCharacter(
                                bookId = bookId,
                                name = c.name,
                                roleTitle = c.identity,
                                description = c.description,
                                avatarEmoji = "🎭",
                            )
                        )
                        added += 1
                    }
                }
                renderCharacters(databaseHelper.getCharacters(bookId))

                val tip = when {
                    added == 0 -> "AI 返回的角色均已存在，未新增"
                    analysis.isFromOffline -> "已按离线知识库生成 $added 位角色（未配置 AI 密钥或连接失败）"
                    else -> "AI 已生成 $added 位核心人物"
                }
                Toast.makeText(this, tip, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showAddCharacterDialog() {
        ElegantFormDialog.show(
            this,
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
                val character = com.example.readtrace.model.BookCharacter(
                    bookId = bookId,
                    name = name,
                    roleTitle = v.getValue("role").ifBlank { null },
                    avatarEmoji = v.getValue("emoji").ifBlank { "👤" },
                    description = v.getValue("desc").ifBlank { null },
                    relationship = v.getValue("rel").ifBlank { null },
                )
                databaseHelper.insertCharacter(character)
                renderCharacters(databaseHelper.getCharacters(bookId))
            }
        }
    }

    private fun renderOutlines(outlines: List<com.example.readtrace.model.BookOutline>) {
        val container = findViewById<LinearLayout>(R.id.detailOutlinesContainer)
        val emptyView = findViewById<TextView>(R.id.detailOutlinesEmpty)
        container.removeAllViews()

        if (outlines.isEmpty()) {
            emptyView.visibility = View.VISIBLE
            container.visibility = View.GONE
            return
        }

        emptyView.visibility = View.GONE
        container.visibility = View.VISIBLE

        outlines.forEachIndexed { idx, outline ->
            val item = layoutInflater.inflate(R.layout.item_outline_card, container, false)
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
                    activity = this,
                    title = "删除章节大纲",
                    message = "确定要删除「${outline.title}」的大纲吗？",
                    confirmText = "删除",
                    isDanger = true,
                    posterTheme = posterTheme,
                    onConfirm = {
                        databaseHelper.deleteOutline(outline.id)
                        val refreshed = databaseHelper.getOutlines(bookId)
                        lastBundle = lastBundle?.copy(outlines = refreshed)
                        renderOutlines(refreshed)
                    },
                )
            }
            ViewAnimationHelper.attachSpringTouch(delBtn)

            container.addView(item)
        }
    }

    /** 大纲来源选择：AI 智能生成（需已配置 sk- 密钥）或手动录入 */
    private fun showOutlineSourceDialog() {
        ElegantChoiceDialog.show(
            activity = this,
            title = "添加章节大纲",
            choices = listOf(
                ElegantChoiceDialog.Choice("AI 生成大纲", "约 1~3 分钟梳理情节脉络"),
                ElegantChoiceDialog.Choice("手动添加大纲", "录入序号、标题与摘要"),
            ),
            posterTheme = posterTheme,
        ) { which ->
            if (which == 0) generateOutlinesWithAi() else showAddOutlineDialog()
        }
    }

    /** 用 AI 生成整部作品的章节大纲，逐段追加入库（不覆盖已有大纲） */
    private fun generateOutlinesWithAi() {
        val book = currentBook ?: return
        val addBtn = findViewById<TextView>(R.id.detailAddOutlineButton)
        addBtn.text = "⏳ AI 生成中..."
        addBtn.isEnabled = false
        Toast.makeText(this, "AI 正在梳理《${book.title}》的章节脉络，请稍候", Toast.LENGTH_SHORT).show()

        com.example.readtrace.util.AiAssistantEngine.analyzeStory(
            context = this,
            title = book.title,
            author = book.author,
            mediaType = book.mediaType,
            existingSummary = book.description,
        ) { analysis ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                addBtn.text = "+ 添加大纲"
                addBtn.isEnabled = true

                if (analysis.outline.isEmpty()) {
                    Toast.makeText(this, "AI 未返回可用大纲，请稍后重试", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }

                // 追加写入：序号接在现有大纲之后，不覆盖用户已录内容
                var order = databaseHelper.getOutlines(bookId).size
                analysis.outline.forEach { o ->
                    order += 1
                    databaseHelper.insertOutline(
                        com.example.readtrace.model.BookOutline(
                            bookId = bookId,
                            chapterOrder = order,
                            title = o.title,
                            summary = o.summary,
                            keyTakeaways = o.phase,
                        )
                    )
                }
                renderOutlines(databaseHelper.getOutlines(bookId))

                val tip = if (analysis.isFromOffline) {
                    "已按离线知识库生成 ${analysis.outline.size} 段大纲（未配置 AI 密钥或连接失败）"
                } else {
                    "AI 已生成 ${analysis.outline.size} 段章节大纲"
                }
                Toast.makeText(this, tip, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showAddOutlineDialog() {
        ElegantFormDialog.show(
            this,
            title = "添加章节大纲",
            confirmText = "保存大纲",
            fields = listOf(
                ElegantFormDialog.Field(
                    "order", "章节序号", "如：1",
                    preset = "${databaseHelper.getOutlines(bookId).size + 1}",
                    inputType = android.text.InputType.TYPE_CLASS_NUMBER,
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
                val outline = com.example.readtrace.model.BookOutline(
                    bookId = bookId,
                    chapterOrder = order,
                    title = title,
                    summary = summary,
                    keyTakeaways = v.getValue("takeaways").ifBlank { null },
                )
                databaseHelper.insertOutline(outline)
                renderOutlines(databaseHelper.getOutlines(bookId))
            }
        }
    }

    private fun renderMindprint(mindprint: com.example.readtrace.model.BookMindprint) {
        val avg = mindprint.averageScore()
        val tag = when {
            avg >= 9.0 -> "高分佳作"
            avg >= 8.0 -> "值得一读"
            avg >= 7.0 -> "良好评价"
            else -> "个人偏好"
        }
        findViewById<TextView>(R.id.detailMindprintSummary).text =
            String.format(Locale.getDefault(), "%.1f / 10 · %s", avg, tag)

        // 驱动原生 Canvas 蛛网雷达图绘制并同步当前海报色板
        val radar = findViewById<com.example.readtrace.widget.MindprintRadarView>(R.id.detailMindprintRadar)
        radar?.applyPosterColors(buildRadarPosterColors())
        radar?.setMindprint(mindprint, animate = true)

        findViewById<TextView>(R.id.detailScoreDepth).text = String.format(Locale.getDefault(), "%.1f", mindprint.depthScore)
        findViewById<TextView>(R.id.detailScoreArtistry).text = String.format(Locale.getDefault(), "%.1f", mindprint.artistryScore)
        findViewById<TextView>(R.id.detailScoreEmotion).text = String.format(Locale.getDefault(), "%.1f", mindprint.emotionScore)
        findViewById<TextView>(R.id.detailScoreLogic).text = String.format(Locale.getDefault(), "%.1f", mindprint.logicScore)
        findViewById<TextView>(R.id.detailScoreDifficulty).text = String.format(Locale.getDefault(), "%.1f", mindprint.difficultyScore)
        findViewById<TextView>(R.id.detailScoreHealing).text = String.format(Locale.getDefault(), "%.1f", mindprint.healingScore)
    }

    /** 🔮 渲染美学情绪胶囊并支持与六维雷达实时联动 (P39 Phase 3) */
    private fun renderVibeChips(book: Book) {
        val container = findViewById<com.example.readtrace.widget.FlowLayout>(R.id.detailVibeChipsGroup) ?: return
        container.removeAllViews()

        val chips = com.example.readtrace.util.VibeChipEngine.getVibeChips(book.mediaType)
        val density = resources.displayMetrics.density
        fun px(v: Int) = (v * density).toInt()

        chips.forEach { vibe ->
            val isSelected = book.tags.any {
                com.example.readtrace.util.VibeChipEngine.normalizeTag(it).equals(
                    com.example.readtrace.util.VibeChipEngine.normalizeTag(vibe.tag),
                    ignoreCase = true,
                )
            }

            val chipView = TextView(this).apply {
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
                com.example.readtrace.util.HapticFeedbackEngine.dockBrushRatchetTick(this)
                val targetSelected = !isSelected
                val currentMindprint = databaseHelper.getMindprint(book.id)
                val newMindprint = com.example.readtrace.util.VibeChipEngine.applyChipStep(
                    current = currentMindprint,
                    chipTag = vibe.tag,
                    isAdd = targetSelected,
                    mediaType = book.mediaType,
                )
                databaseHelper.saveMindprint(newMindprint)

                val updatedTags = book.tags.toMutableList()
                val norm = com.example.readtrace.util.VibeChipEngine.normalizeTag(vibe.tag)
                if (targetSelected) {
                    if (!updatedTags.any { com.example.readtrace.util.VibeChipEngine.normalizeTag(it).equals(norm, ignoreCase = true) }) {
                        updatedTags.add(vibe.displayTag)
                    }
                } else {
                    updatedTags.removeAll { com.example.readtrace.util.VibeChipEngine.normalizeTag(it).equals(norm, ignoreCase = true) }
                }

                val updatedBook = book.copy(tags = updatedTags)
                databaseHelper.updateBook(updatedBook)
                currentBook = updatedBook
                lastBundle = lastBundle?.copy(book = updatedBook, mindprint = newMindprint)

                renderMindprint(newMindprint)
                renderVibeChips(updatedBook)
                findViewById<TextView>(R.id.detailTags)?.text =
                    if (updatedBook.tags.isEmpty()) "" else updatedBook.tags.joinToString(" · ")
                findViewById<TextView>(R.id.detailTags)?.visibility =
                    if (updatedBook.tags.isEmpty()) View.GONE else View.VISIBLE

                val actionTip = if (targetSelected) "注入" else "卸载"
                Toast.makeText(this, "已${actionTip}「${vibe.displayTag}」", Toast.LENGTH_SHORT).show()
            }

            container.addView(chipView)
        }
    }

    private fun showEditMindprintDialog() {
        val current = databaseHelper.getMindprint(bookId)
        val density = resources.displayMetrics.density
        fun px(v: Int) = (v * density).toInt()

        val dialogBg = if (posterTheme.isLightCanvas) {
            ColorUtils.blendARGB(posterTheme.canvasColor, Color.WHITE, 0.36f)
        } else {
            ColorUtils.blendARGB(posterTheme.canvasColor, Color.WHITE, 0.08f)
        }
        val accentText = posterAccentTextColor()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(22), px(18), px(22), px(20))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = px(22).toFloat()
                setColor(dialogBg)
                setStroke(px(1), posterTheme.dividerColor)
            }
        }
        container.addView(TextView(this).apply {
            text = "调整六维评分"
            textSize = 16.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(posterTheme.inkPrimary)
            setPadding(0, 0, 0, px(4))
        })
        container.addView(TextView(this).apply {
            text = "拖动滑条调整后点保存"
            textSize = 11.5f
            setTextColor(posterTheme.inkTertiary)
            setPadding(0, 0, 0, px(6))
        })

        data class Row(val seek: android.widget.SeekBar, val valueView: TextView, val label: String)
        val rows = mutableListOf<Row>()

        fun addRow(label: String, score: Double) {
            val head = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, px(10), 0, px(2))
            }
            head.addView(TextView(this).apply {
                text = label
                textSize = 13f
                setTextColor(posterTheme.inkPrimary)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            val valueView = TextView(this).apply {
                text = String.format(java.util.Locale.getDefault(), "%.1f", score)
                textSize = 13.5f
                setTextColor(accentText)
                setTypeface(typeface, Typeface.BOLD)
            }
            head.addView(valueView)
            container.addView(head)

            val seek = android.widget.SeekBar(this).apply {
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
            seek.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) valueView.text = String.format(java.util.Locale.getDefault(), "%.1f", 1.0 + progress / 10.0)
                }
                override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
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

        // 保存按钮（金色胶囊，松手即存即生效）
        val btnSave = TextView(this).apply {
            text = "保存评分"
            gravity = android.view.Gravity.CENTER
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
                LinearLayout.LayoutParams.MATCH_PARENT, px(44),
            ).apply { topMargin = px(16) }
        }
        container.addView(btnSave)

        val dialog = android.app.Dialog(this).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            setContentView(android.widget.ScrollView(this@BookDetailActivity).apply {
                addView(container)
            })
            window?.apply {
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
                setLayout((resources.displayMetrics.widthPixels * 0.9f).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT)
                setGravity(android.view.Gravity.CENTER)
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
            renderMindprint(databaseHelper.getMindprint(bookId))
            Toast.makeText(this@BookDetailActivity, "六维评分已更新", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun showCompareMindprintDialog() {
        val allBooks = databaseHelper.getBooks().filter { it.id != bookId }
        if (allBooks.isEmpty()) {
            Toast.makeText(this, "藏库中暂无其他作品可用于对比", Toast.LENGTH_SHORT).show()
            return
        }

        val choices = mutableListOf(
            ElegantChoiceDialog.Choice("取消对比", "恢复单作品雷达图", "×"),
        )
        choices.addAll(allBooks.map { ElegantChoiceDialog.Choice("《${it.title}》", it.author ?: "未知作者") })

        ElegantChoiceDialog.show(
            this,
            title = "选择要对比的作品",
            choices = choices,
            posterTheme = posterTheme,
        ) { which ->
            val currentMindprint = databaseHelper.getMindprint(bookId)
            val currentTitle = currentBook?.title ?: "当前作品"
            val radarView = findViewById<com.example.readtrace.widget.MindprintRadarView>(R.id.detailMindprintRadar)

            if (which == 0) {
                radarView?.setMindprint(currentMindprint, animate = true)
                Toast.makeText(this, "已恢复单作品雷达图", Toast.LENGTH_SHORT).show()
            } else {
                val targetBook = allBooks[which - 1]
                val targetMindprint = databaseHelper.getMindprint(targetBook.id)
                radarView?.setComparison(
                    currentTitle,
                    currentMindprint,
                    targetBook.title,
                    targetMindprint,
                    animate = true,
                )
                Toast.makeText(this, "已对比《$currentTitle》与《${targetBook.title}》", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun renderLocations(locations: List<com.example.readtrace.model.BookLocation>) {
        val container = findViewById<LinearLayout>(R.id.detailLocationsContainer)
        val emptyView = findViewById<TextView>(R.id.detailLocationsEmpty)
        container.removeAllViews()

        if (locations.isEmpty()) {
            emptyView.visibility = View.VISIBLE
            container.visibility = View.GONE
            return
        }

        emptyView.visibility = View.GONE
        container.visibility = View.VISIBLE

        locations.forEach { loc ->
            val item = layoutInflater.inflate(R.layout.item_location_card, container, false)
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
                        activity = this@BookDetailActivity,
                        title = "删除空间地标",
                        message = "确定要移除地标「${loc.name}」吗？",
                        confirmText = "删除",
                        isDanger = true,
                        posterTheme = posterTheme,
                        onConfirm = {
                            databaseHelper.deleteLocation(loc.id)
                            val refreshed = databaseHelper.getLocations(bookId)
                            lastBundle = lastBundle?.copy(locations = refreshed)
                            renderLocations(refreshed)
                        },
                    )
                }
            }

            container.addView(item)
        }
    }

    private fun renderSimilarBooks(recommendations: List<com.example.readtrace.util.SimilarBookRecommendation>) {
        val container = findViewById<LinearLayout>(R.id.detailSimilarContainer) ?: return
        val emptyView = findViewById<TextView>(R.id.detailSimilarEmpty) ?: return
        container.removeAllViews()

        if (recommendations.isEmpty()) {
            emptyView.visibility = View.VISIBLE
            container.visibility = View.GONE
            return
        }

        emptyView.visibility = View.GONE
        container.visibility = View.VISIBLE

        recommendations.forEach { rec ->
            val card = layoutInflater.inflate(R.layout.item_similar_book_card, container, false)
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
                text = rec.book.author ?: getString(R.string.unknown_author)
                setTextColor(posterTheme.inkSecondary)
            }
            card.findViewById<TextView>(R.id.similarMatchBadge).apply {
                text = "${rec.similarityPercent}%"
                setTextColor(posterAccentTextColor())
            }
            card.findViewById<TextView>(R.id.similarMatchReason).apply {
                text = rec.matchReason
                setTextColor(posterTheme.inkTertiary)
            }

            card.setOnClickListener {
                startActivity(createIntent(this, rec.book.id))
            }
            ViewAnimationHelper.attachSpringTouch(card, 0.98f)

            container.addView(card)
        }
    }

    private fun showAddLocationDialog() {
        ElegantFormDialog.show(
            this,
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
                val location = com.example.readtrace.model.BookLocation(
                    bookId = bookId,
                    name = name,
                    locationType = v.getValue("type").ifBlank { "现实都市" },
                    description = v.getValue("desc").ifBlank { null },
                    significance = v.getValue("sig").ifBlank { null },
                    coordinates = v.getValue("coord").ifBlank { null },
                )
                databaseHelper.insertLocation(location)
                renderLocations(databaseHelper.getLocations(bookId))
                currentBook?.let { refreshTimelineOnly(it) }
            }
        }
    }

    private enum class TimelineFilter {
        ALL, SESSIONS_ONLY, NOTES_ONLY
    }

    private var currentTimelineFilter = TimelineFilter.ALL

    private fun refreshTimelineOnly(book: Book) {
        renderTimeline(
            book,
            databaseHelper.getReadingSessions(book.id),
            databaseHelper.getNotes(book.id),
            databaseHelper.getLocations(book.id),
            databaseHelper.getOutlines(book.id),
        )
    }

    private fun renderTimeline(
        book: Book,
        sessions: List<com.example.readtrace.model.ReadingSession>,
        notes: List<Note>,
        locations: List<com.example.readtrace.model.BookLocation>,
        outlines: List<com.example.readtrace.model.BookOutline>,
    ) {
        val container = findViewById<LinearLayout>(R.id.detailTimelineContainer)
        val emptyView = findViewById<TextView>(R.id.detailTimelineEmpty)
        container.removeAllViews()

        val events = mutableListOf<com.example.readtrace.model.TimelineEvent>()

        // 媒介适配文案：番剧/影视/游戏/音乐不再使用"全书/阅读"类书籍字眼
        val startTitle = when (book.mediaType) {
            MediaType.BOOK -> "🏁 启程 · 翻开扉页"
            MediaType.ANIME -> "🏁 启程 · 点开第一话"
            MediaType.MOVIE -> "🏁 启程 · 熄灯开场"
            MediaType.GAME -> "🏁 启程 · 开机启程"
            MediaType.MUSIC -> "🏁 启程 · 戴上耳机开听"
        }
        val startContent = when (book.mediaType) {
            MediaType.BOOK -> "初读期待与相遇"
            MediaType.ANIME -> "初看期待与相遇"
            MediaType.MOVIE -> "初看期待与相遇"
            MediaType.GAME -> "初玩期待与相遇"
            MediaType.MUSIC -> "初听期待与相遇"
        }
        val focusVerb = when (book.mediaType) {
            MediaType.BOOK -> "阅读"
            MediaType.ANIME -> "追番"
            MediaType.MOVIE -> "观影"
            MediaType.GAME -> "游玩"
            MediaType.MUSIC -> "聆听"
        }
        val progressPrefix = if (book.mediaType == MediaType.BOOK) "读至" else "进度"
        val outlineIcon = when (book.mediaType) {
            MediaType.BOOK -> "📖"
            MediaType.ANIME -> "🌸"
            MediaType.MOVIE -> "🎬"
            MediaType.GAME -> "🎮"
            MediaType.MUSIC -> "💿"
        }
        val outlineUnit = when (book.mediaType) {
            MediaType.BOOK -> "章"
            MediaType.ANIME -> "话"
            MediaType.MOVIE -> "幕"
            MediaType.GAME -> "章"
            MediaType.MUSIC -> "首"
        }
        val outlineSubtitle = when (book.mediaType) {
            MediaType.BOOK -> "全书大纲脉络"
            MediaType.ANIME -> "全剧集脉络"
            MediaType.MOVIE -> "全片脉络"
            MediaType.GAME -> "全程流程脉络"
            MediaType.MUSIC -> "全曲目脉络"
        }
        val finishTitle = when (book.mediaType) {
            MediaType.BOOK -> "🌟 终章 · 全书完读复盘"
            MediaType.ANIME -> "🌟 终章 · 全剧补完复盘"
            MediaType.MOVIE -> "🌟 落幕 · 观影终章复盘"
            MediaType.GAME -> "🌟 终章 · 全作通关复盘"
            MediaType.MUSIC -> "🌟 终章 · 全曲听完复盘"
        }

        // 1. 初读起点（日期为占位文本如「待整理」时不再拼接时间后缀）
        if (!book.startDate.isNullOrBlank()) {
            val startDate = book.startDate.trim()
            val startValid = TIMELINE_DATE_PATTERN.matches(startDate)
            events.add(
                com.example.readtrace.model.TimelineEvent(
                    id = "start_${book.id}",
                    type = com.example.readtrace.model.TimelineEventType.START_READING,
                    timestamp = if (startValid) startDate + "T08:00:00" else book.createdAt,
                    title = startTitle,
                    subtitle = "当前状态：${book.mediaType.getStatusLabel(book.status)} · 载体：${book.mediaType.displayName}",
                    content = startContent,
                    extraMeta = book.category?.let { "分类：$it" },
                    pendingTime = !startValid,
                ),
            )
        }

        // 2. 专注阅读打卡
        sessions.forEach { session ->
            events.add(
                com.example.readtrace.model.TimelineEvent(
                    id = "session_${session.id}",
                    type = com.example.readtrace.model.TimelineEventType.READING_SESSION,
                    timestamp = session.createdAt,
                    title = "⏱️ 专注$focusVerb ${session.durationMinutes} 分钟",
                    subtitle = session.pagesRead?.takeIf { it.isNotBlank() }?.let { "$progressPrefix：$it" },
                    content = session.thought,
                    extraMeta = "打卡记录",
                    rawId = session.id,
                ),
            )
        }

        // 3. 灵感与高光摘录
        notes.forEach { note ->
            val positionMeta = notePositionLabel(note.page, note.chapter, book.mediaType)

            events.add(
                com.example.readtrace.model.TimelineEvent(
                    id = "note_${note.id}",
                    type = com.example.readtrace.model.TimelineEventType.NOTE_QUOTE,
                    timestamp = note.createdAt,
                    title = "💬 [${note.noteType.displayName}] 灵感火花",
                    subtitle = positionMeta.takeIf { it.isNotEmpty() },
                    content = note.content,
                    extraMeta = "🎨 点击制作金句海报",
                    rawId = note.id,
                ),
            )
        }

        // 4. 空间叙事地标
        locations.forEach { loc ->
            events.add(
                com.example.readtrace.model.TimelineEvent(
                    id = "loc_${loc.id}",
                    type = com.example.readtrace.model.TimelineEventType.LOCATION_DISCOVERED,
                    timestamp = loc.createdAt,
                    title = "空间地点：${loc.name}",
                    subtitle = loc.locationType + (loc.coordinates?.let { " · $it" } ?: ""),
                    content = loc.description,
                    extraMeta = loc.significance?.let { "📍 象征：$it" },
                    rawId = loc.id,
                ),
            )
        }

        // 5. 章节大纲脑图
        outlines.forEach { outline ->
            events.add(
                com.example.readtrace.model.TimelineEvent(
                    id = "outline_${outline.id}",
                    type = com.example.readtrace.model.TimelineEventType.OUTLINE_CHAPTER,
                    timestamp = outline.createdAt,
                    title = "$outlineIcon 第 ${outline.chapterOrder} $outlineUnit：${outline.title}",
                    subtitle = outlineSubtitle,
                    content = outline.summary,
                    extraMeta = outline.keyTakeaways?.let { "💡 思想精髓：$it" },
                    rawId = outline.id,
                ),
            )
        }

        // 6. 完读与深度复盘（日期为占位文本时退回更新时间排序，并标记待整理）
        if (!book.finishDate.isNullOrBlank() || book.status == BookStatus.FINISHED) {
            val finishDate = book.finishDate?.trim()
            val finishValid = finishDate != null && TIMELINE_DATE_PATTERN.matches(finishDate)
            events.add(
                com.example.readtrace.model.TimelineEvent(
                    id = "finish_${book.id}",
                    type = com.example.readtrace.model.TimelineEventType.FINISH_REVIEW,
                    timestamp = if (finishValid) finishDate + "T23:59:59" else book.updatedAt,
                    title = finishTitle,
                    subtitle = book.rating?.let { "个人评分：${String.format(Locale.getDefault(), "%.1f", it)} / 10" } ?: book.mediaType.finishedLabel,
                    content = book.review?.takeIf { it.isNotBlank() } ?: book.shortComment,
                    extraMeta = "书摘与笔记",
                    pendingTime = book.finishDate != null && !finishValid,
                ),
            )
        }

        // 按发生时间排序
        events.sort()

        val filteredEvents = when (currentTimelineFilter) {
            TimelineFilter.ALL -> events
            TimelineFilter.SESSIONS_ONLY -> events.filter { it.type == com.example.readtrace.model.TimelineEventType.READING_SESSION }
            TimelineFilter.NOTES_ONLY -> events.filter { it.type == com.example.readtrace.model.TimelineEventType.NOTE_QUOTE }
        }

        if (filteredEvents.isEmpty()) {
            emptyView.visibility = View.VISIBLE
            container.visibility = View.GONE
            return
        }

        emptyView.visibility = View.GONE
        container.visibility = View.VISIBLE

        filteredEvents.forEachIndexed { index, event ->
            val item = layoutInflater.inflate(R.layout.item_timeline_node, container, false)
            item.findViewById<View>(R.id.timelineTopLine)?.setBackgroundColor(posterTheme.dividerColor)
            item.findViewById<View>(R.id.timelineBottomLine)?.setBackgroundColor(posterTheme.dividerColor)
            item.findViewById<View>(R.id.timelineNodeDot)?.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (index == 0) posterTheme.accentBadgeBg else posterTheme.inkSecondary)
            }
            val cleanTitle = event.title.replace(Regex("^[\\p{So}\\p{Sk}\\uFE0F\\u200D\\s]+"), "").trim()
            item.findViewById<TextView>(R.id.timelineTitle).apply {
                text = cleanTitle.ifEmpty { event.title }
                setTextColor(posterTheme.inkPrimary)
            }
            item.findViewById<TextView>(R.id.timelineTimeText).apply {
                text = if (event.pendingTime) "时间待整理" else formatTimelineDate(event.timestamp)
                setTextColor(posterTheme.inkTertiary)
            }

            if (index == 0) {
                item.findViewById<View>(R.id.timelineTopLine).visibility = View.INVISIBLE
            }
            if (index == filteredEvents.size - 1) {
                item.findViewById<View>(R.id.timelineBottomLine).visibility = View.INVISIBLE
            }

            val subView = item.findViewById<TextView>(R.id.timelineSubtitle)
            if (event.subtitle.isNullOrBlank()) {
                subView.visibility = View.GONE
            } else {
                subView.visibility = View.VISIBLE
                subView.text = event.subtitle
                subView.setTextColor(posterTheme.inkSecondary)
            }

            val contentView = item.findViewById<TextView>(R.id.timelineContent)
            if (event.content.isNullOrBlank()) {
                contentView.visibility = View.GONE
            } else {
                contentView.visibility = View.VISIBLE
                contentView.text = event.content
                contentView.setTextColor(posterTheme.inkSecondary)
            }

            val extraView = item.findViewById<TextView>(R.id.timelineExtraMeta)
            if (event.extraMeta.isNullOrBlank()) {
                extraView.visibility = View.GONE
            } else {
                extraView.visibility = View.VISIBLE
                extraView.text = event.extraMeta.replace(Regex("^[\\p{So}\\p{Sk}\\uFE0F\\u200D\\s]+"), "").trim()
                extraView.setTextColor(posterTheme.inkTertiary)
            }

            if (event.type == com.example.readtrace.model.TimelineEventType.NOTE_QUOTE) {
                item.setOnClickListener {
                    startActivity(
                        QuotePosterActivity.createIntent(
                            this,
                            book.id,
                            book.title,
                            book.author,
                            book.coverUrl,
                            event.content.orEmpty(),
                            event.subtitle,
                        ),
                    )
                }
            }

            container.addView(item)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        // 主动回收时间轴长图位图，避免高分辨率 ARGB_8888 长图滞留至 GC
        if (pendingTimelineBitmap?.isRecycled == false) {
            pendingTimelineBitmap?.recycle()
        }
        pendingTimelineBitmap = null
    }

    private var pendingTimelineBitmap: android.graphics.Bitmap? = null
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun exportTimelineAsLongImage() {
        val timelineView = findViewById<View>(R.id.detailTimelineSection)
        if (timelineView == null || timelineView.width <= 0 || timelineView.height <= 0) {
            Toast.makeText(this, "时间轴尚未渲染完毕，请稍候", Toast.LENGTH_SHORT).show()
            return
        }

        try {
            // P3 内存保护：主线程采样时若高度超限（如多笔记巨长轴）按比例缩放至 ≤4096px，防止 OOM
            val maxDimension = 4096f
            val rawHeight = timelineView.height.toFloat()
            val scale = if (rawHeight > maxDimension) maxDimension / rawHeight else 1.0f
            val targetWidth = (timelineView.width * scale).toInt().coerceAtLeast(1)
            val targetHeight = (timelineView.height * scale).toInt().coerceAtLeast(1)

            val bitmap = android.graphics.Bitmap.createBitmap(
                targetWidth,
                targetHeight,
                android.graphics.Bitmap.Config.ARGB_8888,
            )
            val canvas = android.graphics.Canvas(bitmap)
            canvas.drawColor(posterTheme.canvasColor)
            if (scale < 1.0f) {
                canvas.scale(scale, scale)
            }
            val padPx = dpToPx(12)
            canvas.save()
            timelineView.draw(canvas)
            canvas.restore()
            @Suppress("UNUSED_VARIABLE") val _pad = padPx
            pendingTimelineBitmap = bitmap

            val bookName = currentBook?.title?.replace(" ", "_") ?: "book"
            val filename = "ReadTrace_Timeline_${bookName}_${System.currentTimeMillis()}.png"

            runOnIo({
                var success = false
                runCatching {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        val resolver = contentResolver
                        val contentValues = android.content.ContentValues().apply {
                            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, filename)
                            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "image/png")
                            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_PICTURES + "/ReadTrace")
                        }
                        val imageUri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
                        if (imageUri != null) {
                            resolver.openOutputStream(imageUri)?.use { fos ->
                                success = bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, fos)
                            }
                        }
                    } else {
                        val imagesDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES).toString() + "/ReadTrace"
                        val file = java.io.File(imagesDir)
                        if (!file.exists()) file.mkdirs()
                        val imageFile = java.io.File(file, filename)
                        java.io.FileOutputStream(imageFile).use { fos ->
                            success = bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, fos)
                        }
                    }
                }.onFailure { e ->
                    e.printStackTrace()
                }

                success
            }) { success ->
                if (success) {
                    ElegantConfirmDialog.show(
                        activity = this,
                        title = "时间轴长图已生成",
                        message = "心路长图已保存至系统相册，是否立即分享？",
                        confirmText = "立即分享",
                        cancelText = "稍后再说",
                        isDanger = false,
                        posterTheme = posterTheme,
                        onConfirm = { shareTimelineBitmap(bitmap) },
                    )
                } else {
                    Toast.makeText(this, "导出长图失败，请稍后重试", Toast.LENGTH_SHORT).show()
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(this, "生成长图出现异常: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareTimelineBitmap(bitmap: android.graphics.Bitmap) {
        if (bitmap.isRecycled) {
            Toast.makeText(this, "图片已释放，请重新点击导出", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val cachePath = java.io.File(cacheDir, "images")
            cachePath.mkdirs()
            val file = java.io.File(cachePath, "share_timeline.png")
            val stream = java.io.FileOutputStream(file)
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream)
            stream.close()

            val contentUri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, contentUri)
                putExtra(Intent.EXTRA_SUBJECT, "《${currentBook?.title}》心路历程 · 阅痕 ReadTrace")
                putExtra(Intent.EXTRA_TEXT, "我在《${currentBook?.title}》留下的阅读记录。")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(shareIntent, "分享心路长图"))
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(this, "分享长图失败", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openQuotePoster(book: Book) {
        val notes = databaseHelper.getNotes(book.id)
        val quote = book.shortComment?.takeIf { it.isNotBlank() }
            ?: notes.firstOrNull()?.content
            ?: when (book.mediaType) {
                MediaType.MOVIE -> "记住看过的这一部电影。"
                MediaType.ANIME -> "记住追过的这一部番剧。"
                MediaType.GAME -> "记住玩过的这一款游戏。"
                MediaType.MUSIC -> "记住听过的这一段旋律。"
                else -> "记录看过的书，也记录当时的想法。"
            }
        val source = if (book.shortComment.isNullOrBlank() && notes.isNotEmpty()) {
            notePositionLabel(notes.first().page, notes.first().chapter, book.mediaType)
        } else when (book.mediaType) {
            MediaType.MOVIE -> "电影台词"
            MediaType.ANIME -> "番剧台词"
            MediaType.GAME -> "游戏寄语"
            MediaType.MUSIC -> "歌词 / 笔记"
            else -> "一句话感悟"
        }
        startActivity(
            QuotePosterActivity.createIntent(
                this,
                book.id,
                book.title,
                book.author,
                book.coverUrl,
                quote,
                source,
            ),
        )
    }

    private fun renderBook(book: Book) {
        val coverImage = findViewById<ImageView>(R.id.detailCoverImage)
        // onSettled 在封面真正贴到 ImageView 之后触发（含占位图回退）。
        // 共享元素转场正等在这里：封面没就位就放行，Hero 会拖着空占位飞过去。
        CoverImageHelper.loadCover(coverImage, book.coverUrl, onSettled = {
            releaseSharedCoverTransition()
        })
        updatePosterThemeFromCover(book.coverUrl)

        val coverClickTarget = findViewById<View>(R.id.detailCoverDiorama) ?: coverImage
        coverClickTarget.setOnClickListener {
            Toast.makeText(this, "正在联网检索《${book.title}》官方高清海报...", Toast.LENGTH_SHORT).show()
            com.example.readtrace.util.AnimeCoverScraperHelper.fetchAndSaveAnimeCover(this, book, databaseHelper) { success, path ->
                if (success && path != null) {
                    Toast.makeText(this, "已下载《${book.title}》海报", Toast.LENGTH_SHORT).show()
                    CoverImageHelper.loadCover(coverImage, path)
                    currentBook = databaseHelper.getBook(book.id)
                    lastExtractedCoverPath = null
                    updatePosterThemeFromCover(path)
                } else {
                    Toast.makeText(this, "未找到匹配的高清海报，可手动在编辑中添加图片", Toast.LENGTH_SHORT).show()
                }
            }
        }

        // 🏷️ 顶栏与各板块按媒介适配文案
        val read3DBtn = findViewById<TextView>(R.id.detailRead3DButton)
        val quotePosterBtn = findViewById<TextView>(R.id.detailQuotePosterButton)
        val sectionThoughtsTitle = findViewById<TextView>(R.id.detailSectionThoughtsTitle)
        val shortCommentLabel = findViewById<TextView>(R.id.detailShortCommentLabel)
        val reviewLabel = findViewById<TextView>(R.id.detailReviewLabel)
        val sectionNotesTitle = findViewById<TextView>(R.id.detailSectionNotesTitle)
        val collectionTitle = findViewById<TextView>(R.id.detailCollectionTitle)
        val sectionCharTitle = findViewById<TextView>(R.id.detailSectionCharTitle)
        val navTabNotes = findViewById<TextView>(R.id.navTabNotes)

        when (book.mediaType) {
            MediaType.BOOK -> {
                read3DBtn.visibility = View.GONE
                quotePosterBtn.text = "金句海报"
                quotePosterBtn.setOnClickListener { openQuotePoster(book) }
                sectionThoughtsTitle.text = "核心感悟"
                shortCommentLabel.text = "一句话感悟"
                reviewLabel.text = "长篇书评"
                sectionNotesTitle.text = "摘录与笔记"
                collectionTitle.text = "实体收藏"
                sectionCharTitle.text = "人物角色"
                navTabNotes.text = "摘录"
            }
            MediaType.ANIME -> {
                read3DBtn.text = "追番画卷"
                read3DBtn.visibility = View.VISIBLE
                read3DBtn.setOnClickListener {
                    startActivity(MediaTimelineScrollActivity.createIntent(this, MediaType.ANIME))
                }
                quotePosterBtn.text = "番剧签证"
                quotePosterBtn.setOnClickListener {
                    startActivity(CulturalPassportActivity.createIntent(this, MediaType.ANIME))
                }
                sectionThoughtsTitle.text = "追番感受"
                shortCommentLabel.text = "经典台词"
                reviewLabel.text = "完结长评"
                sectionNotesTitle.text = "高光台词与名场面"
                collectionTitle.text = "周边与碟片"
                sectionCharTitle.text = "角色与声优"
                navTabNotes.text = "台词"
            }
            MediaType.MOVIE -> {
                read3DBtn.text = "电影票根"
                read3DBtn.visibility = View.VISIBLE
                read3DBtn.setOnClickListener {
                    startActivity(MovieTicketPosterActivity.createIntent(this, book.id))
                }
                quotePosterBtn.text = "台词海报"
                quotePosterBtn.setOnClickListener { openQuotePoster(book) }
                sectionThoughtsTitle.text = "观影感受"
                shortCommentLabel.text = "经典台词"
                reviewLabel.text = "深度影评"
                sectionNotesTitle.text = "光影名句与笔记"
                collectionTitle.text = "票根与蓝光"
                sectionCharTitle.text = "演职与角色"
                navTabNotes.text = "台词"
            }
            MediaType.GAME -> {
                read3DBtn.text = "游戏卡带"
                read3DBtn.visibility = View.VISIBLE
                read3DBtn.setOnClickListener {
                    startActivity(GameCartridgePosterActivity.createIntent(this, book.id))
                }
                quotePosterBtn.text = "通关签证"
                quotePosterBtn.setOnClickListener {
                    startActivity(CulturalPassportActivity.createIntent(this, MediaType.GAME))
                }
                sectionThoughtsTitle.text = "通关心得"
                shortCommentLabel.text = "通关寄语"
                reviewLabel.text = "深度评测"
                sectionNotesTitle.text = "高光战报与心得"
                collectionTitle.text = "卡带与周边"
                sectionCharTitle.text = "角色与人物"
                navTabNotes.text = "心得"
            }
            MediaType.MUSIC -> {
                read3DBtn.text = "黑胶唱机"
                read3DBtn.visibility = View.VISIBLE
                read3DBtn.setOnClickListener {
                    startActivity(VinylCassettePlayerActivity.createIntent(this, book.id))
                }
                quotePosterBtn.text = "对比卡片"
                quotePosterBtn.setOnClickListener {
                    startActivity(Intent(this, ResonancePosterActivity::class.java))
                }
                sectionThoughtsTitle.text = "听后感悟"
                shortCommentLabel.text = "灵感歌词"
                reviewLabel.text = "深度听感"
                sectionNotesTitle.text = "灵感火花与速记"
                collectionTitle.text = "唱片与磁带"
                sectionCharTitle.text = "创作者"
                navTabNotes.text = "速记"
                findViewById<View>(R.id.detailOutlineSection).visibility = View.GONE
            }
        }

        findViewById<TextView>(R.id.detailExLibrisButton)?.setOnClickListener {
            com.example.readtrace.util.HapticFeedbackEngine.lightClick(this)
            startActivity(ExLibrisStudioActivity.createIntent(this, book.id))
        }

        // 顶栏编号 / 滚动标题 / 分类细描边胶囊
        findViewById<TextView>(R.id.detailIndexLabel)?.text = "NO.${1000 + (book.id % 9000)}"
        findViewById<TextView>(R.id.detailTopBarTitle)?.text = book.title
        findViewById<TextView>(R.id.detailMediaBadge)?.text = book.mediaType.displayName

        // Hero 标题与副标
        findViewById<TextView>(R.id.detailBookTitle).text = book.title
        findViewById<TextView>(R.id.detailBookAuthor).text = valueOrFallback(book.author)
        val metaSub = listOfNotNull(
            book.startDate?.trim()?.takeIf { it.isNotEmpty() }?.take(4),
            book.category?.trim()?.takeIf { it.isNotEmpty() },
        ).joinToString(" · ")
        findViewById<TextView>(R.id.detailBookMetaSub).apply {
            text = metaSub
            visibility = if (metaSub.isEmpty()) View.GONE else View.VISIBLE
        }

        // 三列大号核心指标
        findViewById<TextView>(R.id.detailMetricRatingValue).text =
            book.rating?.let { String.format(Locale.getDefault(), "%.1f", it) } ?: "—"
        findViewById<TextView>(R.id.detailMetricRatingLabel).text =
            if (book.rating == null) "点击打分" else "个人评分 / 10"
        findViewById<TextView>(R.id.detailMetricStatusValue).text =
            "${book.status.getDisplayName(book.mediaType)} ▾"

        val btnToggleFav = findViewById<ImageView>(R.id.btnToggleFavorite)
        val isFav = databaseHelper.isFavorite(book.id)
        updateFavoriteIconTint(btnToggleFav, isFav)
        btnToggleFav?.setOnClickListener {
            val currentlyFav = databaseHelper.isFavorite(book.id)
            if (currentlyFav) {
                databaseHelper.removeFavorite(book.id)
                updateFavoriteIconTint(btnToggleFav, false)
                com.example.readtrace.util.HapticFeedbackEngine.lightClick(this)
                Toast.makeText(this, "已从【我的最爱】中移除", Toast.LENGTH_SHORT).show()
            } else {
                databaseHelper.addFavorite(book.id, book.mediaType)
                updateFavoriteIconTint(btnToggleFav, true)
                btnToggleFav.scaleX = 0.8f
                btnToggleFav.scaleY = 0.8f
                btnToggleFav.animate().scaleX(1f).scaleY(1f)
                    .setDuration(MotionTokens.Duration.STANDARD)
                    .setInterpolator(MotionTokens.Easing.PLAYFUL)
                    .start()
                com.example.readtrace.util.HapticFeedbackEngine.stampImpact(this)
                Toast.makeText(this, "已加入【我的最爱 · ${book.mediaType.displayName}】", Toast.LENGTH_SHORT).show()
            }
        }

        renderRemoteRatingAdopt(book)

        // 无框直排核心感悟（无怪异 DropCap）
        val shortCommentView = findViewById<TextView>(R.id.detailShortComment)
        val shortCommentText = book.shortComment?.trim().orEmpty()
        if (shortCommentText.isEmpty()) {
            shortCommentView.visibility = View.GONE
        } else {
            shortCommentView.visibility = View.VISIBLE
            shortCommentView.text = shortCommentText
        }

        val reviewText = book.review?.trim().orEmpty()
        val reviewView = findViewById<TextView>(R.id.detailReview)
        if (reviewText.isEmpty()) {
            reviewLabel.visibility = View.GONE
            reviewView.visibility = View.GONE
        } else {
            reviewLabel.visibility = if (shortCommentText.isNotEmpty()) View.VISIBLE else View.GONE
            reviewView.visibility = View.VISIBLE
            reviewView.text = reviewText
        }

        // 页脚出版信息
        findViewById<TextView>(R.id.detailTags).apply {
            text = book.tags.joinToString(" · ")
            visibility = if (book.tags.isEmpty()) View.GONE else View.VISIBLE
        }
        findViewById<TextView>(R.id.detailColophonDates).text =
            "开始 ${valueOrFallback(book.startDate)} · 完成 ${valueOrFallback(book.finishDate)}"
        findViewById<TextView>(R.id.detailColophonTimestamps).text =
            "录入 ${formatTimestamp(book.createdAt)} · 更新 ${formatTimestamp(book.updatedAt)}"

        renderDescription(book)
        renderThoughtsHint(book)
        applyActionButtonStyles()

        // 🖋️ P25 文心雕龙：AI 读后感大师润色与金句提炼工坊
        val btnThoughtPolisher = findViewById<View>(R.id.btnDetailThoughtPolisher)
        btnThoughtPolisher?.let { btn ->
            com.example.readtrace.util.ViewAnimationHelper.attachSpringTouch(btn)
            btn.setOnClickListener {
                com.example.readtrace.util.HapticFeedbackEngine.lightClick(this)
                val draft = listOfNotNull(
                    book.shortComment?.takeIf { it.isNotBlank() },
                    book.review?.takeIf { it.isNotBlank() }
                ).joinToString("\n\n")

                com.example.readtrace.ui.bottomsheet.ThoughtPolisherBottomSheet.show(
                    activity = this,
                    bookTitle = book.title,
                    author = book.author.takeIf { !it.isNullOrBlank() },
                    mediaType = book.mediaType,
                    bookCoverUrl = book.coverUrl,
                    bookId = book.id,
                    currentDraft = draft,
                ) { polishedText, isAppend ->
                    val updatedReview = if (isAppend && !book.review.isNullOrBlank()) {
                        "${book.review}\n\n$polishedText"
                    } else {
                        polishedText
                    }
                    val updatedBook = book.copy(
                        review = updatedReview,
                        updatedAt = formatNowTimestamp()
                    )
                    databaseHelper.updateBook(updatedBook)
                    currentBook = updatedBook
                    renderBook(updatedBook)
                    val perceptionName = when (book.mediaType) {
                        MediaType.GAME -> "游玩心得"
                        MediaType.MUSIC -> "听感短评"
                        MediaType.MOVIE -> "影评感悟"
                        MediaType.ANIME -> "漫评心得"
                        else -> "读后感"
                    }
                    Toast.makeText(this, "✓ ${perceptionName}已保存入库", Toast.LENGTH_SHORT).show()
                }
            }
        }

        renderConceptWeb(book)
    }

    /**
     * 🌌 P12 双向概念脉络：结合显式 [[双链]] 与内存自动提炼概念，点击展开跨媒介共鸣藏品
     */
    private fun renderConceptWeb(book: Book) {
        val scroll = findViewById<View>(R.id.conceptWebScroll) ?: return
        val row = findViewById<LinearLayout>(R.id.conceptWebRow) ?: return

        val bookId = book.id
        com.example.readtrace.data.ConceptIndexRepository.ensureIndexedAsync(this) { _ ->
            val nodes = com.example.readtrace.data.ConceptIndexRepository
                .getRankedConceptsForWork(bookId.toString(), limit = 8)
            if (nodes.isEmpty()) {
                mainHandler.post {
                    if (isFinishing || isDestroyed || currentBook?.id != bookId) return@post
                    scroll.visibility = View.GONE
                }
                return@ensureIndexedAsync
            }

            mainHandler.post {
                if (isFinishing || isDestroyed || currentBook?.id != bookId) return@post
                row.removeAllViews()
                scroll.visibility = View.VISIBLE
                nodes.forEach { node ->
                    val prefix = if (node.isExplicit) "[[${node.concept}]]" else "✦ ${node.concept}"
                    val countSuffix = if (node.relatedWorkIds.isNotEmpty()) {
                        " · ${node.relatedWorkIds.size} 部关联"
                    } else {
                        ""
                    }
                    val chip = TextView(this@BookDetailActivity).apply {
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
                        com.example.readtrace.util.HapticFeedbackEngine.pageTurnRustle(this@BookDetailActivity)
                        showRelatedWorksDialog(book, node.concept, node.relatedWorkIds)
                    }
                    row.addView(chip)
                }

                // 🧪 P15 思想炼金碰撞入口：选择另一部作品 → 六维共鸣碰撞
                val colliderChip = TextView(this@BookDetailActivity).apply {
                    text = "关联碰撞"
                    textSize = 11.5f
                    setPadding(dpToPx(11), dpToPx(5), dpToPx(11), dpToPx(5))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dpToPx(999).toFloat()
                        setColor(posterTheme.chipFillColor)
                        setStroke(dpToPx(1), posterTheme.accentBadgeBg)
                    }
                    setTextColor(posterAccentTextColor())
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { marginEnd = dpToPx(8) }
                    setOnClickListener { showColliderPicker(book) }
                }
                row.addView(colliderChip)
            }
        }
    }

    private fun showColliderPicker(current: Book) {
        val candidates = databaseHelper.getBooks().filter { it.id != current.id }
        if (candidates.isEmpty()) {
            Toast.makeText(this, "藏库中还没有其它作品可以碰撞", Toast.LENGTH_SHORT).show()
            return
        }
        com.example.readtrace.util.ElegantChoiceDialog.show(
            activity = this,
            title = "选择碰撞对象",
            choices = candidates.map {
                com.example.readtrace.util.ElegantChoiceDialog.Choice(
                    label = "《${it.title}》",
                    subtitle = it.mediaType.displayName,
                )
            },
            posterTheme = posterTheme,
            onSelected = { index ->
                val other = candidates[index]
                val result = com.example.readtrace.util.MentalColliderEngine.collide(
                    current,
                    other,
                    databaseHelper.getMindprint(current.id),
                    databaseHelper.getMindprint(other.id),
                )
                com.example.readtrace.util.HapticFeedbackEngine.celestialResonancePulse(this)
                com.example.readtrace.util.ElegantConfirmDialog.show(
                    activity = this,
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

    private fun showRelatedWorksDialog(current: Book, concept: String, relatedIds: List<String>) {
        val booksById = databaseHelper.getCachedBooks().associateBy { it.id.toString() }
        val relatedBooks = relatedIds
            .mapNotNull { booksById[it] }
            .sortedWith(
                compareByDescending<Book> { it.mediaType != current.mediaType }
                    .thenByDescending { it.rating ?: 0.0 },
            )
        if (relatedBooks.isEmpty()) {
            Toast.makeText(this, "「$concept」暂无其它共读作品", Toast.LENGTH_SHORT).show()
            return
        }
        com.example.readtrace.util.ElegantChoiceDialog.show(
            activity = this,
            title = "「$concept」跨媒介脉络",
            choices = relatedBooks.map {
                com.example.readtrace.util.ElegantChoiceDialog.Choice(
                    label = "《${it.title}》",
                    subtitle = it.mediaType.displayName +
                        (it.rating?.takeIf { r -> r > 0.0 }?.let { r ->
                            " · ${com.example.readtrace.util.DimensionalScoringEngine.formatScore(r)} 分"
                        } ?: ""),
                )
            },
            posterTheme = posterTheme,
            onSelected = { index ->
                startActivity(createIntent(this, relatedBooks[index].id))
            },
        )
    }

    // ---------------------------------------------------------------- 作品简介（外部导入收尾）

    private var descriptionExpanded = false

    /**
     * 远程评分 → 个人评分联动引导：
     * 外部导入条目（有 remoteRating）且个人 rating 未填时，
     * 在评分区展示引导条，点击一键采用远程评分写入个人评分。
     */
    private fun renderRemoteRatingAdopt(book: Book) {
        val adopt = findViewById<TextView>(R.id.detailRemoteRatingAdopt) ?: return
        val remote = book.remoteRating
        if (remote == null || book.rating != null) {
            adopt.visibility = View.GONE
            adopt.setOnClickListener(null)
            return
        }
        val stars = remote / 2.0
        adopt.text = getString(
            R.string.detail_remote_rating_adopt,
            RATING_FORMAT.format(stars),
            book.sourceType?.let { descriptionSourceLabel(it) } ?: getString(R.string.discover_summary_source_generic),
        )
        adopt.visibility = View.VISIBLE
        adopt.setOnClickListener {
            com.example.readtrace.util.HapticFeedbackEngine.lightClick(this)
            databaseHelper.updateBook(book.copy(rating = remote, updatedAt = formatNowTimestamp()))
            Toast.makeText(this, R.string.detail_remote_rating_adopted, Toast.LENGTH_SHORT).show()
            renderBook(book.copy(rating = remote))
        }
    }

    /**
     * 作品简介展示：默认折叠 3 行，超长时点击正文或「展开全文」切换；
     * 底部按来源显示小字标注（手动录入的简介不标注来源）。
     */
    private fun renderDescription(book: Book) {
        val label = findViewById<TextView>(R.id.detailDescriptionLabel)
        val btnAi = findViewById<View>(R.id.btnAiStoryAssistant)
        val body = findViewById<TextView>(R.id.detailDescription)
        val toggle = findViewById<TextView>(R.id.detailDescriptionToggle)
        val source = findViewById<TextView>(R.id.detailDescriptionSource)

        btnAi?.setOnClickListener {
            com.example.readtrace.util.HapticFeedbackEngine.lightClick(this)
            com.example.readtrace.ui.AiStoryAssistantBottomSheet.show(this, book) {
                val updated = databaseHelper.getBook(book.id) ?: book
                currentBook = updated
                renderBook(updated)
                renderCharacters(databaseHelper.getCharacters(book.id))
                renderOutlines(databaseHelper.getOutlines(book.id))
                renderNotes(databaseHelper.getNotes(book.id))
            }
        }

        val desc = book.description?.trim().orEmpty()
        val headerRow = findViewById<View>(R.id.detailDescriptionHeaderRow)
        if (desc.isEmpty()) {
            label?.text = "暂无作品简介"
            headerRow?.layoutParams = (headerRow?.layoutParams as? ViewGroup.MarginLayoutParams)?.apply {
                topMargin = dpToPx(14)
            }
            body.visibility = View.GONE
            toggle.visibility = View.GONE
            source.visibility = View.GONE
            return
        }
        label?.text = getString(R.string.detail_description)
        headerRow?.layoutParams = (headerRow?.layoutParams as? ViewGroup.MarginLayoutParams)?.apply {
            topMargin = dpToPx(22)
        }
        body.visibility = View.VISIBLE
        val sourceLabel = descriptionSourceLabel(book.sourceType)
        source.visibility = if (sourceLabel.isNullOrBlank()) View.GONE else View.VISIBLE
        source.text = sourceLabel
        descriptionExpanded = false
        body.text = desc
        val toggleDescription: () -> Unit = {
            com.example.readtrace.util.HapticFeedbackEngine.lightClick(this)
            descriptionExpanded = !descriptionExpanded
            applyDescriptionState(body, toggle)
        }
        body.setOnClickListener { toggleDescription() }
        toggle.setOnClickListener { toggleDescription() }
        applyDescriptionState(body, toggle)
    }

    private fun applyDescriptionState(body: TextView, toggle: TextView) {
        if (descriptionExpanded) {
            body.maxLines = Int.MAX_VALUE
            body.ellipsize = null
            toggle.text = getString(R.string.detail_description_collapse)
        } else {
            body.maxLines = DESCRIPTION_COLLAPSED_LINES
            body.ellipsize = TextUtils.TruncateAt.END
            toggle.text = getString(R.string.detail_description_expand)
        }
        // 等本轮 layout 完成后测量：只有真实溢出才露出切换按钮
        body.post {
            toggle.visibility = if (isDescriptionOverflowing(body)) View.VISIBLE else View.GONE
        }
    }

    /**
     * 用 StaticLayout 全量测量真实行数。
     * 折叠态下 TextView.layout 已被 maxLines 截断，不能直接数；
     * 测量画笔必须保持 LEFT 对齐（CENTER 会把每行再居中，行数计算失真）。
     */
    private fun isDescriptionOverflowing(body: TextView): Boolean {
        val text = body.text ?: return false
        if (text.isEmpty()) return false
        val width = body.width - body.paddingLeft - body.paddingRight
        if (width <= 0) return false
        return runCatching {
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, body.paint, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(body.lineSpacingExtra, body.lineSpacingMultiplier)
                .setIncludePad(body.includeFontPadding)
                .build()
            layout.lineCount > DESCRIPTION_COLLAPSED_LINES
        }.getOrDefault(false)
    }

    /** 简介来源标注：与落库的 sourceType 对应；手动录入（null/空）不标注 */
    private fun descriptionSourceLabel(sourceType: String?): String? = when (sourceType) {
        "bangumi" -> getString(R.string.discover_summary_source_bangumi)
        "douban" -> getString(R.string.discover_summary_source_douban)
        "steam" -> getString(R.string.discover_summary_source_steam)
        "netease" -> getString(R.string.discover_summary_source_netease)
        null, "" -> null
        else -> getString(R.string.discover_summary_source_generic)
    }

    /** 骨架档案且短评/长评皆空 → 轻提示，点击直达编辑页 */
    private fun renderThoughtsHint(book: Book) {
        val hint = findViewById<TextView>(R.id.detailThoughtsEmptyHint) ?: return
        val thoughtsEmpty = book.shortComment.isNullOrBlank() && book.review.isNullOrBlank()
        if (thoughtsEmpty) {
            hint.visibility = View.VISIBLE
            hint.setOnClickListener {
                com.example.readtrace.util.HapticFeedbackEngine.lightClick(this)
                startActivity(AddBookActivity.createEditIntent(this, book.id))
            }
        } else {
            hint.visibility = View.GONE
            hint.setOnClickListener(null)
        }
    }

    private fun renderNotes(notes: List<Note>) {
        val container = findViewById<LinearLayout>(R.id.detailNotesContainer)
        val emptyView = findViewById<TextView>(R.id.detailNotesEmpty)
        val countView = findViewById<TextView>(R.id.detailNotesCount)
        findViewById<TextView>(R.id.detailMetricNotesValue)?.text = notes.size.toString()
        container.removeAllViews()
        if (notes.isEmpty()) {
            emptyView.visibility = View.VISIBLE
            countView.visibility = View.GONE
            container.visibility = View.GONE
            return
        }

        emptyView.visibility = View.GONE
        countView.visibility = View.VISIBLE
        countView.text = "· ${notes.size} 条"
        container.visibility = View.VISIBLE
        notes.forEachIndexed { index, note ->
            val item = layoutInflater.inflate(R.layout.item_detail_note, container, false)
            styleNumberBadge(item.findViewById(R.id.noteIndexBadge), index)
            item.findViewById<TextView>(R.id.noteTypeBadge).apply {
                text = note.noteType.displayName
                setTextColor(if (note.noteType == NoteType.QUOTE) posterAccentTextColor() else posterTheme.inkTertiary)
            }
            item.findViewById<TextView>(R.id.noteCreatedAt).apply {
                text = formatTimelineDate(note.createdAt)
                setTextColor(posterTheme.inkTertiary)
            }
            item.findViewById<TextView>(R.id.noteContent).apply {
                text = note.content
                setTextColor(posterTheme.inkPrimary)
            }
            val positionMeta = notePositionLabel(
                note.page,
                note.chapter,
                currentBook?.mediaType ?: MediaType.BOOK,
            )
            item.findViewById<TextView>(R.id.notePositionMeta).apply {
                text = if (positionMeta.isEmpty()) "" else "· $positionMeta"
                setTextColor(posterTheme.inkTertiary)
                visibility = if (positionMeta.isEmpty()) View.GONE else View.VISIBLE
            }
            item.setOnClickListener {
                ElegantChoiceDialog.show(
                    this,
                    title = "笔记操作",
                    choices = listOf(
                        ElegantChoiceDialog.Choice("生成金句海报", "把这段文字做成可分享的海报"),
                        ElegantChoiceDialog.Choice("编辑笔记", "修改这条笔记的内容与出处"),
                        ElegantChoiceDialog.Choice("归档至回收站", "移入回收站，可随时恢复"),
                    ),
                    posterTheme = posterTheme,
                ) { which ->
                    when (which) {
                        0 -> {
                            currentBook?.let { book ->
                                val source = notePositionLabel(note.page, note.chapter, book.mediaType)
                                startActivity(
                                    QuotePosterActivity.createIntent(
                                        this,
                                        book.id,
                                        book.title,
                                        book.author,
                                        book.coverUrl,
                                        note.content,
                                        source.ifBlank { null },
                                    ),
                                )
                            }
                        }
                        1 -> openNoteEditor(note.id)
                        2 -> confirmArchiveNote(note)
                    }
                }
            }
            item.setOnLongClickListener {
                confirmArchiveNote(note)
                true
            }
            container.addView(item)
        }
    }

    private fun openNoteEditor(noteId: Long) {
        startActivity(AddNoteActivity.createEditIntent(this, noteId))
    }

    private fun confirmArchiveNote(note: Note) {
        ElegantConfirmDialog.show(
            activity = this,
            title = getString(R.string.note_archive_confirm_title),
            message = getString(R.string.note_archive_confirm_message),
            confirmText = getString(R.string.action_archive),
            isDanger = true,
            posterTheme = posterTheme,
            onConfirm = {
                val archived = runCatching {
                    databaseHelper.archiveNote(note.id)
                }.getOrDefault(false)
                if (archived) {
                    Toast.makeText(this, R.string.note_archive_success, Toast.LENGTH_SHORT).show()
                    val refreshed = databaseHelper.getNotes(bookId)
                    lastBundle = lastBundle?.copy(notes = refreshed)
                    renderNotes(refreshed)
                } else {
                    Toast.makeText(this, R.string.note_archive_failed, Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    private fun dpToPx(value: Int): Int =
        (value * resources.displayMetrics.density).roundToInt()

    private fun confirmArchive() {
        val book = currentBook ?: return
        ElegantConfirmDialog.show(
            activity = this,
            title = getString(R.string.archive_confirm_title),
            message = getString(R.string.archive_confirm_message),
            confirmText = getString(R.string.action_archive),
            isDanger = true,
            posterTheme = posterTheme,
            onConfirm = {
                archiveBook(book.id)
            },
        )
    }

    private fun archiveBook(id: Long) {
        val archived = runCatching { databaseHelper.archiveBook(id) }.getOrDefault(false)
        val mediaName = currentBook?.mediaType?.displayName ?: "作品"
        if (archived) {
            Toast.makeText(this, "${mediaName}已归档", Toast.LENGTH_SHORT).show()
            finish()
        } else {
            Toast.makeText(this, "${mediaName}归档失败", Toast.LENGTH_SHORT).show()
        }
    }

    private fun valueOrFallback(value: String?): String =
        value?.trim()?.takeIf { it.isNotEmpty() } ?: getString(R.string.not_recorded)

    /**
     * 笔记/台词定位文案：不同媒介不再统一标「第 X 页」（不同出版社页数不统一），
     * 数字页码按媒介转换为章/集；非数字内容（如出处角色名）原样展示。
     */
    private fun notePositionLabel(page: String?, chapter: String?, mediaType: MediaType): String =
        buildList {
            val pageText = page?.trim()
            if (!pageText.isNullOrEmpty()) {
                val pageNum = pageText.toIntOrNull()
                if (pageNum != null) {
                    when (mediaType) {
                        MediaType.BOOK -> add("第 $pageNum 章")
                        MediaType.ANIME -> add("第 $pageNum 集")
                        else -> Unit // 影视/游戏/音乐等不标记定位刻度
                    }
                } else {
                    add(pageText)
                }
            }
            val chapterText = chapter?.trim()
            if (!chapterText.isNullOrEmpty()) add(chapterText)
        }.joinToString(" · ")

    private fun buildHeroMeta(book: Book): String {
        val ratingLabel = book.rating?.let {
            "★ " + String.format(java.util.Locale.getDefault(), "%.1f", it) + " 分"
        } ?: getString(R.string.not_recorded)
        val statusDisplay = "${book.status.getDisplayName(book.mediaType)} ▾"
        return listOfNotNull(
            statusDisplay,
            ratingLabel,
            book.category?.trim()?.takeIf { it.isNotEmpty() },
        ).joinToString(" · ")
    }

    private fun showChangeStatusDialog(book: Book) {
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
            ElegantChoiceDialog.Choice(
                label = label,
                subtitle = subtitle,
            )
        }

        val selectedIndex = statuses.indexOf(book.status).takeIf { it >= 0 } ?: 0

        ElegantChoiceDialog.show(
            activity = this,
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
            currentBook = databaseHelper.getBook(book.id) ?: updated

            currentBook?.let { reloaded ->
                val statusMetric = findViewById<TextView>(R.id.detailMetricStatusValue)
                statusMetric?.text = "${reloaded.status.getDisplayName(reloaded.mediaType)} ▾"
                ViewAnimationHelper.playCardBounce(statusMetric)

                findViewById<TextView>(R.id.detailColophonDates)?.text =
                    "开始 ${valueOrFallback(reloaded.startDate)} · 完成 ${valueOrFallback(reloaded.finishDate)}"
                lastBundle = lastBundle?.copy(book = reloaded)

                refreshTimelineOnly(reloaded)
            }

            com.example.readtrace.util.HapticFeedbackEngine.stampImpact(this)
            Toast.makeText(
                this,
                "已将《${book.title}》状态变更为「${newStatus.getDisplayName(mediaType)}」",
                Toast.LENGTH_SHORT
            ).show()

            setResult(RESULT_OK)
        }
    }

    private fun formatTimestamp(value: String): String =
        runCatching {
            OffsetDateTime.parse(value).format(DISPLAY_TIME_FORMAT)
        }.recoverCatching {
            LocalDateTime.parse(value).format(DISPLAY_TIME_FORMAT)
        }.getOrDefault(
            TIMELINE_DATE_PATTERN.find(value)?.value ?: valueOrFallback(value)
        )

    private fun formatTimelineDate(value: String): String =
        TIMELINE_DATE_PATTERN.find(value)?.value ?: formatTimestamp(value)

    /** 当前时间戳（ISO-8601，与数据库时间格式一致），用于 updateBook 时刷新 updatedAt */
    private fun formatNowTimestamp(): String =
        runCatching {
            java.time.OffsetDateTime.now().format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        }.getOrDefault(valueOrFallback(bookId.toString()))

    private fun showSelectWidgetThemeDialog() {
        val themes = com.example.readtrace.model.WidgetCardTheme.values()
        ElegantChoiceDialog.show(
            this,
            title = "选择锁屏微卡主题",
            choices = themes.map { ElegantChoiceDialog.Choice(it.displayName, it.description) },
            posterTheme = posterTheme,
        ) { which ->
            exportMindprintWidgetCard(themes[which])
        }

    }

    private fun exportMindprintWidgetCard(theme: com.example.readtrace.model.WidgetCardTheme = com.example.readtrace.model.WidgetCardTheme.ALABASTER_PAPER) {
        val book = currentBook ?: return
        val mindprint = databaseHelper.getMindprint(book.id)

        try {
            val width = 1080
            val height = 1080
            val bitmap = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bitmap)

            val bgColor = theme.bgColor
            val cardBgColor = theme.cardBgColor
            val strokeColor = theme.strokeColor
            val textPrimaryColor = theme.textPrimaryColor
            val textMutedColor = theme.textMutedColor
            val accentColor = theme.accentColor

            // 1. 背景底色
            canvas.drawColor(bgColor)

            // 2. 居中微卡 (Margin 48px, CornerRadius 44px)
            val cardRect = android.graphics.RectF(48f, 48f, width - 48f, height - 48f)
            val cardPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = cardBgColor
                style = android.graphics.Paint.Style.FILL
            }
            canvas.drawRoundRect(cardRect, 44f, 44f, cardPaint)

            val strokePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = strokeColor
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = 3f
            }
            canvas.drawRoundRect(cardRect, 44f, 44f, strokePaint)

            // 3. 顶部 Header
            val headerPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = accentColor
                textSize = 30f
                isFakeBoldText = true
            }
            canvas.drawText("阅痕 · 作品微卡", 96f, 126f, headerPaint)

            val subHeaderPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = textMutedColor
                textSize = 24f
                textAlign = android.graphics.Paint.Align.RIGHT
            }
            val dateStr = java.text.SimpleDateFormat("yyyy.MM.dd", java.util.Locale.getDefault()).format(java.util.Date())
            canvas.drawText(dateStr, width - 96f, 126f, subHeaderPaint)

            // 4. 左侧作品档案信息
            val titlePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = textPrimaryColor
                textSize = 46f
                isFakeBoldText = true
            }
            val shortTitle = if (book.title.length > 12) book.title.take(11) + "…" else book.title
            canvas.drawText("《$shortTitle》", 96f, 210f, titlePaint)

            val authorPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = textMutedColor
                textSize = 28f
            }
            val authorStr = "${book.mediaType.emoji} ${book.author ?: "未知作者"} · ${book.category ?: "精选"}"
            canvas.drawText(authorStr, 96f, 260f, authorPaint)

            // 左侧心智评语与指标徽章
            val badgeBoxPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = theme.pillBgColor
                style = android.graphics.Paint.Style.FILL
            }
            val badgeTextPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = accentColor
                textSize = 24f
                isFakeBoldText = true
            }

            val p1 = "深度 ${mindprint.depthScore} · 文笔 ${mindprint.artistryScore}"
            val p2 = "情感 ${mindprint.emotionScore} · 逻辑 ${mindprint.logicScore}"
            val p3 = "门槛 ${mindprint.difficultyScore} · 治愈 ${mindprint.healingScore}"

            canvas.drawRoundRect(android.graphics.RectF(96f, 310f, 520f, 368f), 18f, 18f, badgeBoxPaint)
            canvas.drawText(p1, 114f, 348f, badgeTextPaint)

            canvas.drawRoundRect(android.graphics.RectF(96f, 388f, 520f, 446f), 18f, 18f, badgeBoxPaint)
            canvas.drawText(p2, 114f, 426f, badgeTextPaint)

            canvas.drawRoundRect(android.graphics.RectF(96f, 466f, 520f, 524f), 18f, 18f, badgeBoxPaint)
            canvas.drawText(p3, 114f, 504f, badgeTextPaint)

            // 左下方短评金句
            val quoteContent = book.shortComment?.takeIf { it.isNotBlank() }
                ?: book.review?.takeIf { it.isNotBlank() }
                ?: "暂无短评"
            val quotePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = textMutedColor
                textSize = 26f
            }
            val qLine = if (quoteContent.length > 16) quoteContent.take(15) + "…" else quoteContent
            canvas.drawText("短评：", 96f, 600f, badgeTextPaint)
            canvas.drawText(qLine, 96f, 646f, quotePaint)

            // 底部水印
            val footerPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = textMutedColor
                textSize = 22f
                letterSpacing = 0.1f
            }
            canvas.drawText("READTRACE · ${theme.name}", 96f, 980f, footerPaint)

            // 5. 右侧原生绘制六维心智雷达
            val radarCenterX = 780f
            val radarCenterY = 560f
            val radarRadius = 210f

            val webPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = theme.radarWebColor
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = 2.5f
            }
            val axisPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = theme.radarAxisColor
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = 2.5f
            }
            val fillPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = theme.radarFillColor
                style = android.graphics.Paint.Style.FILL
            }
            val strokeRadarPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = theme.radarStrokeColor
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = 5f
            }
            val dotPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = theme.radarDotColor
                style = android.graphics.Paint.Style.FILL
            }
            val labelRadarPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = textPrimaryColor
                textSize = 24f
                textAlign = android.graphics.Paint.Align.CENTER
                isFakeBoldText = true
            }

            val scores = floatArrayOf(
                mindprint.depthScore.toFloat(),
                mindprint.artistryScore.toFloat(),
                mindprint.emotionScore.toFloat(),
                mindprint.logicScore.toFloat(),
                mindprint.difficultyScore.toFloat(),
                mindprint.healingScore.toFloat(),
            )
            val labels = arrayOf("思想", "文笔", "情感", "逻辑", "门槛", "治愈")

            // 绘制 4 层蛛网多边形
            for (level in 1..4) {
                val r = radarRadius * (level / 4f)
                val path = android.graphics.Path()
                for (i in 0 until 6) {
                    val angle = (Math.PI / 3 * i - Math.PI / 2).toFloat()
                    val px = radarCenterX + r * Math.cos(angle.toDouble()).toFloat()
                    val py = radarCenterY + r * Math.sin(angle.toDouble()).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
                canvas.drawPath(path, webPaint)
            }

            // 绘制 6 条放射轴线及标签
            for (i in 0 until 6) {
                val angle = (Math.PI / 3 * i - Math.PI / 2).toFloat()
                val ax = radarCenterX + radarRadius * Math.cos(angle.toDouble()).toFloat()
                val ay = radarCenterY + radarRadius * Math.sin(angle.toDouble()).toFloat()
                canvas.drawLine(radarCenterX, radarCenterY, ax, ay, axisPaint)

                val lx = radarCenterX + (radarRadius + 44f) * Math.cos(angle.toDouble()).toFloat()
                val ly = radarCenterY + (radarRadius + 44f) * Math.sin(angle.toDouble()).toFloat() + 8f
                canvas.drawText(labels[i], lx, ly, labelRadarPaint)
            }

            // 绘制心智数据多边形
            val polyPath = android.graphics.Path()
            for (i in 0 until 6) {
                val angle = (Math.PI / 3 * i - Math.PI / 2).toFloat()
                val r = radarRadius * (scores[i] / 10f).coerceIn(0.1f, 1f)
                val px = radarCenterX + r * Math.cos(angle.toDouble()).toFloat()
                val py = radarCenterY + r * Math.sin(angle.toDouble()).toFloat()
                if (i == 0) polyPath.moveTo(px, py) else polyPath.lineTo(px, py)
            }
            polyPath.close()
            canvas.drawPath(polyPath, fillPaint)
            canvas.drawPath(polyPath, strokeRadarPaint)

            for (i in 0 until 6) {
                val angle = (Math.PI / 3 * i - Math.PI / 2).toFloat()
                val r = radarRadius * (scores[i] / 10f).coerceIn(0.1f, 1f)
                val px = radarCenterX + r * Math.cos(angle.toDouble()).toFloat()
                val py = radarCenterY + r * Math.sin(angle.toDouble()).toFloat()
                canvas.drawCircle(px, py, 9f, dotPaint)
            }

            // 6. 保存至相册与分享
            val bookName = book.title.replace(" ", "_")
            val filename = "ReadTrace_Widget_${theme.name}_${bookName}_${System.currentTimeMillis()}.png"
            var fos: java.io.OutputStream? = null
            var imageUri: android.net.Uri? = null

            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                val resolver = contentResolver
                val contentValues = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, filename)
                    put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "image/png")
                    put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_PICTURES + "/ReadTrace")
                }
                imageUri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
                if (imageUri != null) {
                    fos = resolver.openOutputStream(imageUri)
                }
            } else {
                val imagesDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES).toString() + "/ReadTrace"
                val file = java.io.File(imagesDir)
                if (!file.exists()) file.mkdirs()
                val imgFile = java.io.File(imagesDir, filename)
                fos = java.io.FileOutputStream(imgFile)
                imageUri = androidx.core.content.FileProvider.getUriForFile(
                    this,
                    "$packageName.fileprovider",
                    imgFile,
                )
            }

            if (fos != null && imageUri != null) {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, fos)
                fos.flush()
                fos.close()
                Toast.makeText(this, "已导出「${theme.displayName}」锁屏微卡至相册", Toast.LENGTH_SHORT).show()

                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, imageUri)
                    putExtra(Intent.EXTRA_TEXT, "《${book.title}》的「${theme.displayName}」评分卡片。")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(shareIntent, "分享「${theme.displayName}」锁屏微卡"))
            } else {
                Toast.makeText(this, "保存微卡失败，请重试", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(this, "生成微卡异常: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updatePosterThemeFromCover(coverPath: String?) {
        val key = coverPath?.trim().orEmpty()
        if (key.isNotEmpty() && key == lastExtractedCoverPath) return
        lastExtractedCoverPath = key
        PaletteExtractorHelper.getCachedPosterTheme(coverPath)?.let { cached ->
            applyPosterTheme(cached, rebindLists = true)
            return
        }
        PaletteExtractorHelper.extractPosterThemeAsync(this, coverPath) { theme ->
            if (isFinishing || isDestroyed) return@extractPosterThemeAsync
            applyPosterTheme(theme, rebindLists = true)
        }
    }

    private fun posterAccentTextColor(): Int =
        if (ColorUtils.calculateContrast(posterTheme.accentBadgeBg, posterTheme.canvasColor) >= 2.6) {
            posterTheme.accentBadgeBg
        } else {
            posterTheme.inkPrimary
        }

    private fun buildRadarPosterColors(): com.example.readtrace.widget.MindprintRadarView.RadarPosterColors =
        com.example.readtrace.widget.MindprintRadarView.RadarPosterColors(
            web = posterTheme.radarWebColor,
            axis = posterTheme.radarAxisColor,
            ink = posterTheme.inkPrimary,
            primary = posterTheme.radarStrokeColor,
            primaryFill = posterTheme.radarFillColor,
            primaryText = posterAccentTextColor(),
            compare = posterTheme.radarCompareColor,
            compareFill = posterTheme.radarCompareFillColor,
            compareText = posterTheme.radarCompareColor,
            dotBorder = posterTheme.canvasColor,
        )

    private fun applyPosterTheme(theme: PaletteExtractorHelper.DetailPosterTheme, rebindLists: Boolean) {
        posterTheme = theme
        findViewById<View>(R.id.detailRoot)?.background = PaletteExtractorHelper.createPosterBackground(theme)

        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = theme.isLightCanvas
        controller.isAppearanceLightNavigationBars = theme.isLightCanvas

        val accentText = posterAccentTextColor()
        fun tintTagged(view: View) {
            when (view.tag) {
                "poster_ink" -> (view as? TextView)?.setTextColor(theme.inkPrimary)
                "poster_muted" -> (view as? TextView)?.setTextColor(theme.inkSecondary)
                "poster_tertiary" -> (view as? TextView)?.setTextColor(theme.inkTertiary)
                "poster_accent_text" -> (view as? TextView)?.setTextColor(accentText)
                "poster_divider" -> view.setBackgroundColor(theme.dividerColor)
            }
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) tintTagged(view.getChildAt(i))
            }
        }
        findViewById<View>(R.id.detailRoot)?.let { tintTagged(it) }

        val iconTint = ColorStateList.valueOf(theme.inkPrimary)
        findViewById<ImageView>(R.id.detailBackButton)?.imageTintList = iconTint
        findViewById<ImageView>(R.id.detailMoreButton)?.imageTintList = iconTint
        currentBook?.let {
            updateFavoriteIconTint(findViewById(R.id.btnToggleFavorite), databaseHelper.isFavorite(it.id))
        }

        // 顶栏右侧极简细描边分类胶囊
        findViewById<TextView>(R.id.detailMediaBadge)?.apply {
            setTextColor(theme.inkPrimary)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(999).toFloat()
                setColor(Color.TRANSPARENT)
                setStroke(dpToPx(1), theme.chipStrokeColor)
            }
        }

        // 远程评分提示条
        findViewById<TextView>(R.id.detailRemoteRatingAdopt)?.apply {
            setTextColor(theme.inkPrimary)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(10).toFloat()
                setColor(theme.chipFillColor)
                setStroke(dpToPx(1), theme.dividerColor)
            }
        }

        applyActionButtonStyles()
        applyNavTabStyles()
        applyTimelineFilterStyles()
        applyTopBarScrollState()

        findViewById<com.example.readtrace.widget.MindprintRadarView>(R.id.detailMindprintRadar)
            ?.applyPosterColors(buildRadarPosterColors())

        if (rebindLists) {
            lastBundle?.let { bundle ->
                renderNotes(bundle.notes)
                renderCharacters(bundle.characters)
                renderOutlines(bundle.outlines)
                renderVibeChips(bundle.book)
                renderLocations(bundle.locations)
                renderTimeline(bundle.book, bundle.sessions, bundle.notes, bundle.locations, bundle.outlines)
                renderSimilarBooks(bundle.similar)
                renderConceptWeb(bundle.book)
            }
        }
    }

    private fun applyActionButtonStyles() {
        val readBtn = findViewById<TextView>(R.id.detailRead3DButton) ?: return
        val quoteBtn = findViewById<TextView>(R.id.detailQuotePosterButton) ?: return
        val isBook = readBtn.visibility != View.VISIBLE

        readBtn.setTextColor(posterTheme.primaryButtonText)
        readBtn.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(999).toFloat()
            setColor(posterTheme.primaryButtonBg)
        }

        if (isBook) {
            quoteBtn.setTextColor(posterTheme.primaryButtonText)
            quoteBtn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(999).toFloat()
                setColor(posterTheme.primaryButtonBg)
            }
        } else {
            quoteBtn.setTextColor(posterTheme.inkPrimary)
            quoteBtn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(999).toFloat()
                setColor(Color.TRANSPARENT)
                setStroke(dpToPx(1), posterTheme.chipStrokeColor)
            }
        }
    }

    private fun applyNavTabStyles() {
        val tabs = listOf(
            findViewById<TextView>(R.id.navTabOverview) to findViewById<View>(R.id.navUnderlineOverview),
            findViewById<TextView>(R.id.navTabNotes) to findViewById<View>(R.id.navUnderlineNotes),
            findViewById<TextView>(R.id.navTabCharacters) to findViewById<View>(R.id.navUnderlineCharacters),
            findViewById<TextView>(R.id.navTabTimeline) to findViewById<View>(R.id.navUnderlineTimeline),
        )
        tabs.forEachIndexed { idx, (label, line) ->
            val selected = idx == activeNavIndex
            label?.setTextColor(if (selected) posterTheme.inkPrimary else posterTheme.inkTertiary)
            label?.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
            line?.setBackgroundColor(posterTheme.accentBadgeBg)
            line?.visibility = if (selected) View.VISIBLE else View.INVISIBLE
        }
    }

    private fun applyTimelineFilterStyles() {
        val items = listOf(
            findViewById<TextView>(R.id.detailTimelineFilterAll) to TimelineFilter.ALL,
            findViewById<TextView>(R.id.detailTimelineFilterSessions) to TimelineFilter.SESSIONS_ONLY,
            findViewById<TextView>(R.id.detailTimelineFilterNotes) to TimelineFilter.NOTES_ONLY,
        )
        items.forEach { (view, type) ->
            val selected = type == currentTimelineFilter
            view?.setTextColor(if (selected) posterTheme.inkPrimary else posterTheme.inkTertiary)
            view?.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    private fun applyTopBarScrollState() {
        val p = scrollTopFadeProgress.coerceIn(0f, 1f)
        val topBar = findViewById<View>(R.id.detailTopBar)
        val divider = findViewById<View>(R.id.detailTopBarDivider)
        val indexLabel = findViewById<View>(R.id.detailIndexLabel)
        val topTitle = findViewById<View>(R.id.detailTopBarTitle)

        val alpha = (p * 255).toInt().coerceIn(0, 255)
        topBar?.setBackgroundColor(ColorUtils.setAlphaComponent(posterTheme.canvasColor, alpha))
        divider?.alpha = p
        indexLabel?.alpha = (1f - p * 1.5f).coerceIn(0f, 1f)
        topTitle?.alpha = ((p - 0.30f) / 0.70f).coerceIn(0f, 1f)
    }

    private fun updateFavoriteIconTint(icon: ImageView?, isFav: Boolean) {
        icon ?: return
        icon.setImageResource(if (isFav) R.drawable.ic_heart_filled else R.drawable.ic_heart_outline)
        icon.imageTintList = ColorStateList.valueOf(
            if (isFav) {
                if (posterTheme.isLightCanvas) Color.parseColor("#DC4636") else Color.parseColor("#FF7A70")
            } else {
                posterTheme.inkPrimary
            }
        )
    }

    /** 参考图灵魂：01 用高亮强调色实心方标，02+ 用细描边方标 */
    private fun styleNumberBadge(badge: TextView, index: Int) {
        badge.text = String.format(Locale.getDefault(), "%02d", index + 1)
        if (index == 0) {
            badge.setTextColor(posterTheme.accentBadgeText)
            badge.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(5).toFloat()
                setColor(posterTheme.accentBadgeBg)
            }
        } else {
            badge.setTextColor(posterTheme.inkSecondary)
            badge.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(5).toFloat()
                setColor(Color.TRANSPARENT)
                setStroke(dpToPx(1), posterTheme.chipStrokeColor)
            }
        }
    }

    private fun showMoreActionsDialog() {
        val book = currentBook ?: return
        ElegantChoiceDialog.show(
            activity = this,
            title = "《${book.title}》",
            choices = listOf(
                ElegantChoiceDialog.Choice("编辑作品信息", "修改标题、作者、简介、标签或封面"),
                ElegantChoiceDialog.Choice("联网刷新高清封面", "自动匹配官方高清海报并重新取色"),
                ElegantChoiceDialog.Choice("归档至回收站", "移入回收站，之后可随时恢复"),
            ),
            posterTheme = posterTheme,
        ) { which ->
            when (which) {
                0 -> startActivity(AddBookActivity.createEditIntent(this, bookId))
                1 -> findViewById<View>(R.id.detailCoverDiorama)?.performClick()
                2 -> confirmArchive()
            }
        }
    }

    private fun showMissingBookAndClose() {
        Toast.makeText(this, R.string.book_not_found, Toast.LENGTH_SHORT).show()
        finish()
    }

    companion object {
        const val EXTRA_BOOK_ID = "com.example.readtrace.extra.BOOK_ID"

        /**
         * 共享元素转场的封面名字，由发起方（藏库等）按 bookId 生成后经此 extra 传入。
         *
         * 为什么用 extra 传而不是两边各自写死常量：列表会被复用，
         * 若名字写死在 item 布局上，多张卡片会同时占用同名锚点，
         * Android 只会认先找到的那个，转场就从错误的卡片飞出。
         * 发起方每次点击生成唯一名字，详情页据此把目标 View 设成同名。
         */
        const val EXTRA_SHARED_COVER_NAME = "com.example.readtrace.extra.SHARED_COVER_NAME"

        /**
         * 共享元素转场的兜底放行超时（ms）。
         * 正常路径由 renderBook 里 loadCover 的 onSettled 放行；此超时只用于
         * 数据异常/封面永久不可达时兜底，避免用户被永久卡在"没有详情页"。
         * 取 600ms：明显长于内存命中与磁盘命中的耗时，又不至于让人感到停顿。
         */
        private const val SHARED_COVER_TIMEOUT_MS = 600L

        private const val NO_BOOK_ID = -1L
        private const val DESCRIPTION_COLLAPSED_LINES = 3
        private val RATING_FORMAT = DecimalFormat("0.#")
        private val TIMELINE_DATE_PATTERN = Regex("\\d{4}-\\d{2}-\\d{2}")
        private val DISPLAY_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

        fun createIntent(context: Context, bookId: Long): Intent =
            Intent(context, BookDetailActivity::class.java)
                .putExtra(EXTRA_BOOK_ID, bookId)
    }
}
