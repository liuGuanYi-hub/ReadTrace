package com.example.readtrace.ui.fragment

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.example.readtrace.AddBookActivity
import com.example.readtrace.R
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.data.UserPreferencesManager
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
import com.example.readtrace.ui.common.runOnSerial
import com.example.readtrace.util.HapticFeedbackEngine
import com.example.readtrace.util.MotionTokens
import com.example.readtrace.util.ViewAnimationHelper
import java.text.DecimalFormat
import kotlin.math.roundToInt

class LibraryFragment : Fragment() {

    private lateinit var databaseHelper: BookDatabaseHelper

    private lateinit var libraryScroll: ScrollView
    private lateinit var btnLibraryScrollTop: View
    private var isScrollTopVisible: Boolean = false

    private lateinit var btnLibraryAdd: View
    private lateinit var mediaChipAll: TextView
    private lateinit var mediaChipBook: TextView
    private lateinit var mediaChipAnime: TextView
    private lateinit var mediaChipMovie: TextView
    private lateinit var mediaChipGame: TextView
    private lateinit var mediaChipMusic: TextView

    private lateinit var librarySearchInput: EditText
    private lateinit var librarySearchClearButton: View
    private lateinit var libraryHeaderPanel: ViewGroup
    private lateinit var btnLibraryFilterToggle: TextView
    private lateinit var libraryFilterDrawer: View
    private lateinit var statusFilterBar: View
    private lateinit var statusChipAll: TextView
    private lateinit var statusChipReading: TextView
    private lateinit var statusChipFinished: TextView
    private lateinit var statusChipWishlist: TextView
    private lateinit var libraryTagScroller: HorizontalScrollView
    private lateinit var libraryTagGroup: LinearLayout
    private lateinit var libraryFilterResetRow: View
    private lateinit var libraryActiveFilterSummary: TextView
    private lateinit var btnLibraryResetFilters: TextView

    private lateinit var ratingFilterBar: LinearLayout
    private lateinit var ratingChipAll: TextView
    private lateinit var ratingChip7075: TextView
    private lateinit var ratingChip7580: TextView
    private lateinit var ratingChip8090: TextView
    private lateinit var ratingChip90Plus: TextView

    enum class RatingRange(val label: String) {
        RANGE_70_75("7.0~7.5"),
        RANGE_75_80("7.5~8.0"),
        RANGE_80_90("8.0~9.0"),
        RANGE_90_PLUS("9.0以上");

        fun matches(rating: Double?): Boolean {
            if (rating == null) return false
            return when (this) {
                RANGE_70_75 -> rating in 7.0..7.5
                RANGE_75_80 -> rating in 7.5..8.0
                RANGE_80_90 -> rating >= 8.0 && rating < 9.0
                RANGE_90_PLUS -> rating >= 9.0
            }
        }
    }
    private var selectedRatingRange: RatingRange? = null

    private lateinit var libraryCountText: TextView
    private lateinit var btnLibraryToggleView: TextView
    private lateinit var btnLibraryFillCovers: TextView
    private lateinit var btnLibraryExportScroll: TextView
    private lateinit var libraryBooksContainer: LinearLayout
    private lateinit var libraryEmptyPanel: View

    // 整页翻页导航条
    private lateinit var libraryPagerBar: View
    private lateinit var btnLibraryPrevPage: TextView
    private lateinit var btnLibraryNextPage: TextView
    private lateinit var libraryPageIndicator: TextView

    private data class PendingLibraryFilter(
        val mediaType: MediaType?,
        val status: BookStatus?,
        val overrideStatus: Boolean,
        val resetOthers: Boolean,
        val expandFilterDrawer: Boolean?,
    )

    private var selectedMediaType: MediaType? = null
    private var pendingLibraryFilter: PendingLibraryFilter? = null
    private var selectedStatus: BookStatus? = null
    private var searchKeyword: String = ""
    private var selectedTag: String? = null
    private var isFilterDrawerExpanded: Boolean = false
    private var isGridView: Boolean = false

    // ===== P40-P3：藏库多选与「心智雷达双作品叠合对比」=====

    /** 是否处于多选模式（长按任意卡片进入） */
    private var isSelectionMode = false

    /**
     * 已勾选的作品 id。用 LinkedHashSet 保留**勾选顺序**——
     * 对比弹窗里 A/B 的先后即用户勾选的先后，叠合时主色（金曜金）分配给先勾的那部。
     */
    private val selectedBookIds = LinkedHashSet<Long>()

    /** 当前列表的作品索引，供对比弹窗按 id 反查 */
    private val booksById = HashMap<Long, Book>()

    private lateinit var selectionBar: View
    private lateinit var selectionCountText: TextView
    private lateinit var selectionHintText: TextView
    private lateinit var btnBatchStatus: TextView
    private lateinit var btnSelectionCancel: TextView
    private lateinit var btnMindprintCompare: TextView

    // 整页翻页：currentPage 为 0 基页码，currentFilteredBooks 为当前筛选结果集
    // （endNoteView：最后一页尾部的收尾文案）
    private var currentPage: Int = 0
    private var currentFilteredBooks: List<Book> = emptyList()
    private var endNoteView: TextView? = null
    private data class RenderedPageKey(
        val page: Int,
        val grid: Boolean,
        val books: List<Book>,
    )
    private var renderedPageKey: RenderedPageKey? = null

    // 内存数据缓存与搜索防抖，避免频繁切标签与按键触发 SQLite 全表扫描
    private var cachedAllBooks: List<Book> = emptyList()

    /** 藏库加载时的全局缓存代际版本（T2.1）：版本变化说明外部页面写过数据，需要重查 */
    private var loadedCacheVersion = -1

    private val searchHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var searchRunnable: Runnable? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View? {
        return inflater.inflate(R.layout.fragment_library, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        databaseHelper = BookDatabaseHelper.getInstance(requireContext())

        isGridView = UserPreferencesManager.isLibraryGridView(requireContext())
        if (savedInstanceState != null) {
            isFilterDrawerExpanded = savedInstanceState.getBoolean(KEY_FILTER_DRAWER_EXPANDED, false)
        }

        initViews(view)
        // The view hierarchy can be recreated while the Fragment instance survives.
        // Force the new container to render even if the data page itself is unchanged.
        renderedPageKey = null
        endNoteView = null
        setupListeners()
        pendingLibraryFilter?.let { pending ->
            pendingLibraryFilter = null
            applyPendingFilterToViews(pending)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_FILTER_DRAWER_EXPANDED, isFilterDrawerExpanded)
    }

    override fun onResume() {
        super.onResume()
        // T2.1：不再无条件绕过缓存——refreshLibrary 内部按全局缓存版本号判断
        // 「外部页面发生过写操作」时才重查，纯切 Tab 零数据库查询
        refreshLibrary(forceDbReload = false)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        searchRunnable?.let { searchHandler.removeCallbacks(it) }
    }

    private fun initViews(view: View) {
        btnLibraryAdd = view.findViewById(R.id.btnLibraryAdd)
        mediaChipAll = view.findViewById(R.id.mediaChipAll)
        mediaChipBook = view.findViewById(R.id.mediaChipBook)
        mediaChipAnime = view.findViewById(R.id.mediaChipAnime)
        mediaChipMovie = view.findViewById(R.id.mediaChipMovie)
        mediaChipGame = view.findViewById(R.id.mediaChipGame)
        mediaChipMusic = view.findViewById(R.id.mediaChipMusic)

        librarySearchInput = view.findViewById(R.id.librarySearchInput)
        librarySearchClearButton = view.findViewById(R.id.librarySearchClearButton)
        libraryHeaderPanel = view.findViewById(R.id.libraryHeaderPanel)
        btnLibraryFilterToggle = view.findViewById(R.id.btnLibraryFilterToggle)
        libraryFilterDrawer = view.findViewById(R.id.libraryFilterDrawer)
        statusFilterBar = view.findViewById(R.id.statusFilterBar)
        statusChipAll = view.findViewById(R.id.statusChipAll)
        statusChipReading = view.findViewById(R.id.statusChipReading)
        statusChipFinished = view.findViewById(R.id.statusChipFinished)
        statusChipWishlist = view.findViewById(R.id.statusChipWishlist)
        ratingFilterBar = view.findViewById(R.id.ratingFilterBar)
        ratingChipAll = view.findViewById(R.id.ratingChipAll)
        ratingChip7075 = view.findViewById(R.id.ratingChip7075)
        ratingChip7580 = view.findViewById(R.id.ratingChip7580)
        ratingChip8090 = view.findViewById(R.id.ratingChip8090)
        ratingChip90Plus = view.findViewById(R.id.ratingChip90Plus)

        libraryTagScroller = view.findViewById(R.id.libraryTagScroller)
        libraryTagGroup = view.findViewById(R.id.libraryTagGroup)
        libraryFilterResetRow = view.findViewById(R.id.libraryFilterResetRow)
        libraryActiveFilterSummary = view.findViewById(R.id.libraryActiveFilterSummary)
        btnLibraryResetFilters = view.findViewById(R.id.btnLibraryResetFilters)

        libraryScroll = view.findViewById(R.id.libraryScroll)
        btnLibraryScrollTop = view.findViewById(R.id.btnLibraryScrollTop)
        libraryCountText = view.findViewById(R.id.libraryCountText)
        btnLibraryToggleView = view.findViewById(R.id.btnLibraryToggleView)
        btnLibraryFillCovers = view.findViewById(R.id.btnLibraryFillCovers)
        btnLibraryExportScroll = view.findViewById(R.id.btnLibraryExportScroll)
        libraryBooksContainer = view.findViewById(R.id.libraryBooksContainer)
        libraryEmptyPanel = view.findViewById(R.id.libraryEmptyPanel)

        // P40-P3：多选操作栏
        selectionBar = view.findViewById(R.id.librarySelectionBar)
        selectionCountText = view.findViewById(R.id.librarySelectionCount)
        selectionHintText = view.findViewById(R.id.librarySelectionHint)
        btnBatchStatus = view.findViewById(R.id.btnBatchStatus)
        btnSelectionCancel = view.findViewById(R.id.btnSelectionCancel)
        btnMindprintCompare = view.findViewById(R.id.btnMindprintCompare)
        setupSelectionBar()

        libraryPagerBar = view.findViewById(R.id.libraryPagerBar)
        btnLibraryPrevPage = view.findViewById(R.id.btnLibraryPrevPage)
        btnLibraryNextPage = view.findViewById(R.id.btnLibraryNextPage)
        libraryPageIndicator = view.findViewById(R.id.libraryPageIndicator)

        updateMediaChips()
        updateStatusChips()
        updateRatingChips()
        updateFilterDrawerState(animate = false)
        updateViewModeButton()
    }

    private fun setupListeners() {
        btnLibraryAdd.setOnClickListener {
            val intent = Intent(requireContext(), AddBookActivity::class.java).apply {
                selectedMediaType?.let { putExtra("extra_default_media_type", it.databaseValue) }
            }
            startActivity(intent)
        }

        libraryScroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            updateScrollTopButton(scrollY)
        }

        btnLibraryPrevPage.setOnClickListener {
            HapticFeedbackEngine.lightClick(requireContext())
            goToPage(currentPage - 1)
        }

        btnLibraryNextPage.setOnClickListener {
            HapticFeedbackEngine.lightClick(requireContext())
            goToPage(currentPage + 1)
        }

        btnLibraryScrollTop.setOnClickListener {
            libraryScroll.smoothScrollTo(0, 0)
        }

        mediaChipAll.setOnClickListener { selectMediaType(null) }
        mediaChipBook.setOnClickListener { selectMediaType(MediaType.BOOK) }
        mediaChipAnime.setOnClickListener { selectMediaType(MediaType.ANIME) }
        mediaChipMovie.setOnClickListener { selectMediaType(MediaType.MOVIE) }
        mediaChipGame.setOnClickListener { selectMediaType(MediaType.GAME) }
        mediaChipMusic.setOnClickListener { selectMediaType(MediaType.MUSIC) }

        btnLibraryFilterToggle.setOnClickListener {
            HapticFeedbackEngine.lightClick(requireContext())
            isFilterDrawerExpanded = !isFilterDrawerExpanded
            updateFilterDrawerState(animate = true)
        }

        btnLibraryResetFilters.setOnClickListener {
            HapticFeedbackEngine.lightClick(requireContext())
            resetAdvancedFilters()
        }

        statusChipAll.setOnClickListener { selectStatus(null) }
        statusChipReading.setOnClickListener { selectStatus(BookStatus.READING) }
        statusChipFinished.setOnClickListener { selectStatus(BookStatus.FINISHED) }
        statusChipWishlist.setOnClickListener { selectStatus(BookStatus.WISHLIST) }

        ratingChipAll.setOnClickListener {
            HapticFeedbackEngine.lightClick(requireContext())
            selectRatingRange(null)
        }
        ratingChip7075.setOnClickListener {
            HapticFeedbackEngine.lightClick(requireContext())
            selectRatingRange(RatingRange.RANGE_70_75)
        }
        ratingChip7580.setOnClickListener {
            HapticFeedbackEngine.lightClick(requireContext())
            selectRatingRange(RatingRange.RANGE_75_80)
        }
        ratingChip8090.setOnClickListener {
            HapticFeedbackEngine.lightClick(requireContext())
            selectRatingRange(RatingRange.RANGE_80_90)
        }
        ratingChip90Plus.setOnClickListener {
            HapticFeedbackEngine.lightClick(requireContext())
            selectRatingRange(RatingRange.RANGE_90_PLUS)
        }

        librarySearchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s?.toString()?.trim().orEmpty()
                if (searchKeyword != query) {
                    searchKeyword = query
                    currentPage = 0
                    librarySearchClearButton.visibility = if (query.isNotEmpty()) View.VISIBLE else View.GONE
                    searchRunnable?.let { searchHandler.removeCallbacks(it) }
                    val task = Runnable {
                        if (isAdded) {
                            refreshLibrary(forceDbReload = false)
                        }
                    }
                    searchRunnable = task
                    searchHandler.postDelayed(task, 250)
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        librarySearchClearButton.setOnClickListener {
            librarySearchInput.setText("")
            searchRunnable?.let { searchHandler.removeCallbacks(it) }
            refreshLibrary(forceDbReload = false)
        }

        btnLibraryToggleView.setOnClickListener {
            isGridView = !isGridView
            UserPreferencesManager.setLibraryGridView(requireContext(), isGridView)
            updateViewModeButton()
            refreshShelfOnly()
        }

        btnLibraryFillCovers.setOnClickListener {
            HapticFeedbackEngine.lightClick(requireContext())
            promptFillMissingCovers()
        }

        btnLibraryExportScroll.setOnClickListener {
            HapticFeedbackEngine.lightClick(requireContext())
            exportLibraryScroll()
        }

        listOfNotNull<View>(
            btnLibraryAdd, btnLibraryToggleView, btnLibraryFillCovers, btnLibraryExportScroll, btnLibraryScrollTop,
            btnLibraryPrevPage, btnLibraryNextPage, btnLibraryFilterToggle, btnLibraryResetFilters,
            mediaChipAll, mediaChipBook, mediaChipAnime, mediaChipMovie, mediaChipGame, mediaChipMusic,
        ).forEach { ViewAnimationHelper.attachSpringTouch(it) }
    }

    /** 一键联网批量补全当前媒介范围内缺失的封面（Bangumi → Open Library → Google Books） */
    private fun promptFillMissingCovers() {
        val activity = activity ?: return
        val scopeLabel = selectedMediaType?.displayName ?: "全部藏品"
        val missingCount = com.example.readtrace.util.AnimeCoverScraperHelper
            .countMissingCovers(cachedAllBooks, selectedMediaType)
        if (missingCount == 0) {
            Toast.makeText(activity, "${scopeLabel}内所有作品均已有封面", Toast.LENGTH_SHORT).show()
            return
        }
        com.example.readtrace.util.ElegantConfirmDialog.show(
            activity = activity,
            title = "联网补全缺失封面",
            message = "检测到「$scopeLabel」中有 $missingCount 部作品缺失封面。\n将通过 Bangumi / Open Library 自动匹配并保存至本地，是否开始？",
            confirmText = "开始补全",
            cancelText = "取消",
            onConfirm = { startBatchFillCovers(activity) },
        )
    }

    private fun startBatchFillCovers(activity: androidx.fragment.app.FragmentActivity) {
        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val ink = com.example.readtrace.util.ThemeHelper.resolveColor(activity, R.attr.rtInk)
        val muted = com.example.readtrace.util.ThemeHelper.resolveColor(activity, R.attr.rtMuted)

        val progressText = TextView(activity).apply {
            text = "准备检索缺失封面…"
            textSize = 13f
            setTextColor(muted)
            setPadding(0, dp(8), 0, dp(12))
        }
        val progressBar = android.widget.ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            progress = 0
        }
        val dialog = android.app.Dialog(activity).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            setCancelable(false)
            window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        }
        val cancelBtn = TextView(activity).apply {
            text = "停止"
            gravity = android.view.Gravity.CENTER
            textSize = 13.5f
            setTextColor(ink)
            setBackgroundResource(R.drawable.bg_secondary_button)
            setPadding(0, dp(10), 0, dp(10))
            setOnClickListener {
                cancelled.set(true)
                text = "正在停止…"
                isEnabled = false
            }
        }
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_elegant_dialog)
            setPadding(dp(22), dp(20), dp(22), dp(20))
            addView(
                TextView(activity).apply {
                    text = "正在补全封面"
                    textSize = 17f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    setTextColor(ink)
                },
            )
            addView(progressText)
            addView(
                progressBar,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(8),
                ).apply { bottomMargin = dp(18) },
            )
            addView(cancelBtn)
        }
        dialog.setContentView(container)
        dialog.window?.setLayout(
            minOf((activity.resources.displayMetrics.widthPixels * 0.88f).toInt(), dp(390)),
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        com.example.readtrace.util.DialogLifecycleHelper.showSafely(activity, dialog)

        val appCtx = activity.applicationContext
        com.example.readtrace.util.AnimeCoverScraperHelper.batchFetchAnimeCovers(
            context = appCtx,
            dbHelper = databaseHelper,
            targetMediaType = selectedMediaType,
            isCancelled = cancelled,
            onProgress = { current, total, title ->
                if (!activity.isFinishing && !activity.isDestroyed) {
                    progressText.text = "正在匹配 ($current/$total)：《$title》"
                    progressBar.max = total.coerceAtLeast(1)
                    progressBar.progress = current
                }
            },
            onComplete = { successCount, totalCount ->
                runCatching { if (dialog.isShowing) dialog.dismiss() }
                if (!isAdded) return@batchFetchAnimeCovers
                refreshLibrary(forceDbReload = true)
                val msg = if (cancelled.get()) {
                    "已停止：本次已补全 $successCount 部封面"
                } else {
                    "封面补全完成：成功匹配 $successCount / $totalCount 部"
                }
                Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
            },
        )
    }

    private fun updateViewModeButton() {
        btnLibraryToggleView.text = if (isGridView) "列表" else "双列"
    }

    private fun updateFilterDrawerState(animate: Boolean) {
        val ctx = context ?: return
        LibraryFilterAndSelectionHelper.updateFilterDrawerState(
            ctx = ctx,
            headerPanel = libraryHeaderPanel,
            drawer = libraryFilterDrawer,
            toggleButton = btnLibraryFilterToggle,
            resetRow = libraryFilterResetRow,
            activeSummaryView = libraryActiveFilterSummary,
            isExpanded = isFilterDrawerExpanded,
            mediaType = selectedMediaType,
            status = selectedStatus,
            ratingRange = selectedRatingRange,
            tag = selectedTag,
            animate = animate,
        )
    }

    private fun resetAdvancedFilters() {
        if (selectedStatus == null && selectedRatingRange == null && selectedTag == null) return
        selectedStatus = null
        selectedRatingRange = null
        selectedTag = null
        currentPage = 0
        updateStatusChips()
        updateRatingChips()
        refreshLibrary(forceDbReload = false)
    }

    /** 供外部入口（如主页五媒介统计）切换藏库媒介分类，兼容视图尚未创建的冷启动场景 */
    fun applyMediaFilter(type: MediaType?) {
        val pending = PendingLibraryFilter(
            mediaType = type,
            status = null,
            overrideStatus = false,
            resetOthers = false,
            expandFilterDrawer = null,
        )
        if (view == null) {
            pendingLibraryFilter = pending
            return
        }
        val changed = selectedMediaType != type
        selectedMediaType = type
        if (type == MediaType.MUSIC) {
            selectedStatus = null
        }
        if (changed) {
            currentPage = 0
            updateMediaChips()
            updateStatusChips()
            refreshLibrary(forceDbReload = false)
        }
        scrollMediaChipIntoView(type)
        libraryScroll.scrollTo(0, 0)
    }

    /** 供主页「数据总览」点击直达：重置其他筛选并定位到对应状态或展开筛选抽屉 */
    fun applyOverviewFilter(status: BookStatus? = null, expandFilterDrawer: Boolean = false) {
        val pending = PendingLibraryFilter(
            mediaType = null,
            status = status,
            overrideStatus = true,
            resetOthers = true,
            expandFilterDrawer = expandFilterDrawer,
        )
        if (view == null) {
            pendingLibraryFilter = pending
            return
        }
        applyPendingFilterToViews(pending)
        refreshLibrary(forceDbReload = false)
        libraryScroll.scrollTo(0, 0)
    }

    private fun applyPendingFilterToViews(pending: PendingLibraryFilter) {
        if (pending.resetOthers) {
            selectedRatingRange = null
            selectedTag = null
            searchRunnable?.let { searchHandler.removeCallbacks(it) }
            searchKeyword = ""
            librarySearchClearButton.visibility = View.GONE
            if (librarySearchInput.text.isNotEmpty()) {
                librarySearchInput.setText("")
            }
        }
        selectedMediaType = pending.mediaType
        if (pending.overrideStatus) {
            selectedStatus = if (pending.mediaType == MediaType.MUSIC) null else pending.status
        } else if (pending.mediaType == MediaType.MUSIC) {
            selectedStatus = null
        }
        pending.expandFilterDrawer?.let { isFilterDrawerExpanded = it }
        currentPage = 0
        updateMediaChips()
        updateStatusChips()
        updateRatingChips()
        updateFilterDrawerState(animate = false)
        scrollMediaChipIntoView(pending.mediaType)
    }

    private fun scrollMediaChipIntoView(type: MediaType?) {
        val scroller = view?.findViewById<HorizontalScrollView>(R.id.mediaChipScroll)
        val targetChip = when (type) {
            null -> mediaChipAll
            MediaType.BOOK -> mediaChipBook
            MediaType.ANIME -> mediaChipAnime
            MediaType.MOVIE -> mediaChipMovie
            MediaType.GAME -> mediaChipGame
            MediaType.MUSIC -> mediaChipMusic
        }
        LibraryFilterChipsBinder.scrollMediaChipIntoView(scroller, targetChip)
    }

    private fun selectMediaType(type: MediaType?) {
        if (selectedMediaType == type) return
        selectedMediaType = type
        if (type == MediaType.MUSIC) {
            selectedStatus = null
        }
        currentPage = 0
        updateMediaChips()
        updateStatusChips()
        refreshLibrary(forceDbReload = false)
    }

    private fun updateMediaChips() {
        val ctx = context ?: return
        LibraryFilterChipsBinder.updateMediaChips(
            ctx,
            listOf(
                mediaChipAll to (selectedMediaType == null),
                mediaChipBook to (selectedMediaType == MediaType.BOOK),
                mediaChipAnime to (selectedMediaType == MediaType.ANIME),
                mediaChipMovie to (selectedMediaType == MediaType.MOVIE),
                mediaChipGame to (selectedMediaType == MediaType.GAME),
                mediaChipMusic to (selectedMediaType == MediaType.MUSIC),
            ),
        )
    }

    private fun selectStatus(status: BookStatus?) {
        if (selectedMediaType == MediaType.MUSIC) {
            if (selectedStatus == null) return
            selectedStatus = null
        } else {
            if (selectedStatus == status) return
            selectedStatus = status
        }
        currentPage = 0
        updateStatusChips()
        refreshLibrary(forceDbReload = false)
    }

    private fun updateStatusChips() {
        val ctx = context ?: return
        LibraryFilterChipsBinder.updateStatusChips(
            ctx = ctx,
            statusFilterBar = statusFilterBar,
            selectedMediaType = selectedMediaType,
            selectedStatus = selectedStatus,
            chipAll = statusChipAll,
            chipReading = statusChipReading,
            chipFinished = statusChipFinished,
            chipWishlist = statusChipWishlist,
        )
    }

    private fun selectRatingRange(range: RatingRange?) {
        if (selectedRatingRange == range) return
        selectedRatingRange = range
        currentPage = 0
        updateRatingChips()
        refreshLibrary(forceDbReload = false)
    }

    private fun updateRatingChips() {
        val ctx = context ?: return
        LibraryFilterChipsBinder.updateRatingChips(
            ctx,
            listOf(
                ratingChipAll to (selectedRatingRange == null),
                ratingChip7075 to (selectedRatingRange == RatingRange.RANGE_70_75),
                ratingChip7580 to (selectedRatingRange == RatingRange.RANGE_75_80),
                ratingChip8090 to (selectedRatingRange == RatingRange.RANGE_80_90),
                ratingChip90Plus to (selectedRatingRange == RatingRange.RANGE_90_PLUS),
            ),
        )
    }

    private fun selectTag(tag: String?) {
        if (selectedTag == tag) return
        selectedTag = tag
        currentPage = 0
        updateTagChips()
        updateFilterDrawerState(animate = false)
        refreshShelfOnly()
    }

    private fun refreshLibrary(forceDbReload: Boolean = true) {
        // T2.1：全局缓存版本号检测外部写操作（详情页/速记/备份恢复等 invalidate 过缓存时重查），
        // 数据源改用轻量列表查询（不含 description/review 长文本）
        val globalVersion = BookDatabaseHelper.getBookListCacheVersion()
        if (forceDbReload || cachedAllBooks.isEmpty() || globalVersion != loadedCacheVersion) {
            cachedAllBooks = databaseHelper.getBooksForList()
            loadedCacheVersion = globalVersion
        }
        val baseFilteredBooks = LibraryFilterAndSelectionHelper.filterBooks(
            books = cachedAllBooks,
            mediaType = selectedMediaType,
            status = selectedStatus,
            ratingRange = selectedRatingRange,
            keyword = searchKeyword,
        )
        renderDynamicTags(baseFilteredBooks)
        updateFilterDrawerState(animate = false)
        refreshShelfOnly(baseFilteredBooks)
    }

    private fun renderDynamicTags(filteredBooks: List<Book>) {
        val ctx = context ?: return
        LibraryFilterChipsBinder.renderDynamicTags(
            ctx = ctx,
            scroller = libraryTagScroller,
            group = libraryTagGroup,
            filteredBooks = filteredBooks,
            selectedMediaType = selectedMediaType,
            selectedTag = selectedTag,
            dpToPx = ::dpToPx,
            onClearSelectedTag = { selectedTag = null },
            onTagClicked = { chipTag -> selectTag(if (selectedTag == chipTag) null else chipTag) },
        )
    }

    private fun updateTagChips() {
        val ctx = context ?: return
        LibraryFilterChipsBinder.updateTagChips(ctx, libraryTagGroup, selectedTag)
    }

    private fun refreshShelfOnly(baseBooks: List<Book>? = null) {
        val candidates = baseBooks ?: LibraryFilterAndSelectionHelper.filterBooks(
            books = databaseHelper.getCachedBooks(),
            mediaType = selectedMediaType,
            status = selectedStatus,
            ratingRange = selectedRatingRange,
            keyword = searchKeyword,
        )

        val books = if (selectedTag != null) {
            candidates.filter { it.tags.contains(selectedTag) }
        } else {
            candidates
        }
        currentFilteredBooks = books

        libraryCountText.text = "共 ${books.size} 部藏品"

        if (books.isEmpty()) {
            libraryBooksContainer.removeAllViews()
            renderedPageKey = null
            libraryBooksContainer.visibility = View.GONE
            libraryPagerBar.visibility = View.GONE
            libraryEmptyPanel.clearAnimation()
            libraryEmptyPanel.visibility = View.VISIBLE
            libraryEmptyPanel.alpha = 0f
            libraryEmptyPanel.animate().alpha(1f)
            .setDuration(MotionTokens.Duration.STANDARD)
            .setInterpolator(MotionTokens.Easing.ENTER)
            .start()
            return
        }

        libraryEmptyPanel.clearAnimation()
        libraryEmptyPanel.visibility = View.GONE
        libraryBooksContainer.visibility = View.VISIBLE

        // 整页翻页：每次只渲染当前页的 PAGE_SIZE 部（页码越界由 renderPage 内部收敛）
        renderPage()

        libraryScroll.post {
            if (isAdded) {
                updateScrollTopButton(libraryScroll.scrollY)
            }
        }
    }

    // ---------------------------------------------------------------- 整页翻页（每页 PAGE_SIZE 部）

    /** 渲染当前页区间 [currentPage * PAGE_SIZE, +PAGE_SIZE)，页码越界时自动收敛 */
    private fun renderPage() {
        val books = currentFilteredBooks

        if (books.isEmpty()) {
            libraryBooksContainer.removeAllViews()
            renderedPageKey = null
            endNoteView = null
            libraryPagerBar.visibility = View.GONE
            return
        }

        val totalPages = pageCount()
        currentPage = currentPage.coerceIn(0, totalPages - 1)
        val from = currentPage * PAGE_SIZE
        val to = minOf(books.size, from + PAGE_SIZE)

        // Selection comparison may span pages. Keep the full filtered index current even
        // when this page's visible cards do not need to be recreated.
        booksById.clear()
        books.forEach { booksById[it.id] = it }

        val pageKey = RenderedPageKey(
            page = currentPage,
            grid = isGridView,
            books = books.subList(from, to).toList(),
        )
        if (pageKey == renderedPageKey) {
            updateEndNote()
            updatePager(totalPages)
            return
        }

        libraryBooksContainer.removeAllViews()
        endNoteView = null
        renderedPageKey = pageKey

        renderCardsRange(from, to)
        updateEndNote()
        updatePager(totalPages)
    }

    /** 翻到指定页：越界即忽略；换页后回到列表顶部 */
    private fun goToPage(page: Int) {
        val totalPages = pageCount()
        if (page < 0 || page >= totalPages || page == currentPage) return
        currentPage = page
        renderPage()
        libraryScroll.scrollTo(0, 0)
        updateScrollTopButton(0)
    }

    private fun pageCount(): Int = LibraryPagerHelper.pageCount(currentFilteredBooks.size, PAGE_SIZE)

    private fun updatePager(totalPages: Int = pageCount()) {
        LibraryPagerHelper.updatePager(
            pagerBar = libraryPagerBar,
            indicator = libraryPageIndicator,
            prevButton = btnLibraryPrevPage,
            nextButton = btnLibraryNextPage,
            currentPage = currentPage,
            totalPages = totalPages,
        )
    }

    /**
     * 渲染 [from, to) 区间：整页翻页每次只渲染一页，两页之间互不牵连。
     * 列表模式逐卡追加；双列模式两两成行，本页末尾落单的卡片独占最后一行左侧。
     */
    private fun renderCardsRange(from: Int, to: Int) {
        if (from >= to) return
        val books = currentFilteredBooks
        if (!isGridView) {
            for (i in from until to) {
                val card = createBookCard(books[i])
                libraryBooksContainer.addView(card)
                if (i - from < 8) ViewAnimationHelper.staggerFadeIn(card, i - from)
            }
            return
        }
        val ctx = context ?: return
        var index = from
        var rowIndex = 0
        while (index + 1 < to) {
            val row = LibraryCardBinder.createGridRow(ctx, ::dpToPx)
            row.addView(buildGridCard(row, books[index], isLeft = true))
            row.addView(buildGridCard(row, books[index + 1], isLeft = false))
            libraryBooksContainer.addView(row)
            if (rowIndex < 4) ViewAnimationHelper.staggerFadeIn(row, rowIndex)
            rowIndex++
            index += 2
        }
        if (index < to) {
            val row = LibraryCardBinder.createGridRow(ctx, ::dpToPx)
            row.addView(buildGridCard(row, books[index], isLeft = true))
            libraryBooksContainer.addView(row)
            if (rowIndex < 4) ViewAnimationHelper.staggerFadeIn(row, rowIndex)
        }
    }

    private fun buildGridCard(parent: ViewGroup, book: Book, isLeft: Boolean): View = createBookGridCard(parent, book).apply {
        val p = layoutParams as LinearLayout.LayoutParams
        if (isLeft) p.marginEnd = dpToPx(4) else p.marginStart = dpToPx(4)
        layoutParams = p
    }

    /**
     * 带共享元素转场地打开作品详情：藏库封面 → 详情页封面（Hero）。
     * 实现见 [com.example.readtrace.util.SharedCoverTransition]。
     */
    private fun openDetailWithSharedCover(book: Book, sourceCover: View?) {
        com.example.readtrace.util.SharedCoverTransition.start(requireActivity(), book, sourceCover)
    }
    /** 尾部静态文案：翻到最后一页才显示「已展示全部 N 部」，并始终保持在容器最后一个子视图 */
    private fun updateEndNote() {
        val ctx = context ?: return
        endNoteView = LibraryPagerHelper.updateEndNote(
            ctx = ctx,
            container = libraryBooksContainer,
            existingNote = endNoteView,
            total = currentFilteredBooks.size,
            currentPage = currentPage,
            totalPages = pageCount(),
            dpToPx = ::dpToPx,
        )
    }

    private fun updateScrollTopButton(scrollY: Int) {
        val screenHeight = if (libraryScroll.height > 0) libraryScroll.height else resources.displayMetrics.heightPixels
        val shouldShow = scrollY > screenHeight
        if (shouldShow != isScrollTopVisible) {
            isScrollTopVisible = shouldShow
            LibraryPagerHelper.animateScrollTopButton(
                button = btnLibraryScrollTop,
                shouldShow = shouldShow,
                dpToPx = ::dpToPx,
                isStillVisible = { isScrollTopVisible },
            )
        }
    }

    private fun createBookCard(book: Book): View = LibraryCardBinder.createBookCard(
        context = requireContext(),
        book = book,
        ratingFormat = RATING_FORMAT,
        isSelectionMode = { isSelectionMode },
        selectedBookIds = selectedBookIds,
        onOpenDetail = ::openDetailWithSharedCover,
        onToggleSelection = ::toggleBookSelection,
        onEnterSelection = ::enterSelectionMode,
        onChangeStatus = ::showChangeStatusDialog,
        onQuickMarkReading = ::handleQuickMarkReading,
        onQuickTrash = ::handleQuickTrash,
    )

    private fun handleQuickMarkReading(book: Book) {
        val oldStatus = book.status
        val updated = book.copy(status = BookStatus.READING)
        val undoCapsule = view?.findViewById<com.example.readtrace.widget.UndoCapsuleBar>(R.id.libraryUndoCapsule)
        // T2.6：迁移至 AppExecutors.single（与全局写库严格串行且无泄漏），落盘后回主线程刷新
        runOnSerial(
            work = { databaseHelper.updateBook(updated) },
            then = { refreshLibrary(forceDbReload = true) },
        )
        undoCapsule?.showCapsule(
            message = "已标记《${book.title}》为在读",
            onUndo = {
                runOnSerial(
                    work = { databaseHelper.updateBook(book.copy(status = oldStatus)) },
                    then = { refreshLibrary(forceDbReload = true) },
                )
            },
        )
    }

    private fun handleQuickTrash(book: Book) {
        val undoCapsule = view?.findViewById<com.example.readtrace.widget.UndoCapsuleBar>(R.id.libraryUndoCapsule)
        runOnSerial(
            work = { databaseHelper.archiveBook(book.id) },
            then = { refreshLibrary(forceDbReload = true) },
        )
        undoCapsule?.showCapsule(
            message = "已移入回收站《${book.title}》",
            onUndo = {
                runOnSerial(
                    work = { databaseHelper.restoreBook(book.id) },
                    then = { refreshLibrary(forceDbReload = true) },
                )
            },
        )
    }

    private fun createBookGridCard(parent: ViewGroup, book: Book): View = LibraryCardBinder.createBookGridCard(
        context = requireContext(),
        parent = parent,
        book = book,
        ratingFormat = RATING_FORMAT,
        isSelectionMode = { isSelectionMode },
        selectedBookIds = selectedBookIds,
        onOpenDetail = ::openDetailWithSharedCover,
        onToggleSelection = ::toggleBookSelection,
        onEnterSelection = ::enterSelectionMode,
        onChangeStatus = ::showChangeStatusDialog,
    )

    // ===== P40-P3：藏库多选与「心智雷达双作品叠合对比」=====

    private fun setupSelectionBar() {
        btnSelectionCancel.setOnClickListener { exitSelectionMode() }
        btnBatchStatus.setOnClickListener { showBatchChangeStatusDialog() }
        btnMindprintCompare.setOnClickListener { showMindprintCompareDialog() }
    }

    private fun enterSelectionMode(first: Book?) {
        if (isSelectionMode) return
        isSelectionMode = true
        first?.let { selectedBookIds.add(it.id) }
        HapticFeedbackEngine.lightClick(requireContext())
        refreshSelectionUi()
    }

    private fun exitSelectionMode() {
        if (!isSelectionMode) return
        isSelectionMode = false
        selectedBookIds.clear()
        refreshSelectionUi()
    }

    private fun toggleBookSelection(book: Book) {
        if (!selectedBookIds.remove(book.id)) {
            selectedBookIds.add(book.id)
        }
        HapticFeedbackEngine.lightClick(requireContext())
        refreshSelectionUi()
    }

    private fun resolveSelectedBooks(): List<Book> {
        if (selectedBookIds.isEmpty()) return emptyList()
        val fallbackById = cachedAllBooks.associateBy { it.id }
        return selectedBookIds.mapNotNull { id -> booksById[id] ?: fallbackById[id] }
    }

    private fun refreshSelectionUi() {
        selectionBar.visibility = if (isSelectionMode) View.VISIBLE else View.GONE
        selectionCountText.text = if (isSelectionMode) "已选 ${selectedBookIds.size} 部" else ""
        updateSelectionBar()
        LibraryCardBinder.refreshCardSelectionVisuals(libraryBooksContainer, selectedBookIds)
    }

    private fun updateSelectionBar() {
        LibraryFilterAndSelectionHelper.updateSelectionBar(
            ctx = requireContext(),
            isSelectionMode = isSelectionMode,
            selectedBooks = resolveSelectedBooks(),
            selectedCount = selectedBookIds.size,
            compareLimit = COMPARE_LIMIT,
            hintText = selectionHintText,
            btnBatchStatus = btnBatchStatus,
            btnCompare = btnMindprintCompare,
        )
    }

    private fun showMindprintCompareDialog() {
        val ids = selectedBookIds.toList()
        if (ids.size != COMPARE_LIMIT) return
        val bookA = booksById[ids[0]] ?: return
        val bookB = booksById[ids[1]] ?: return
        LibraryStatusAndCompareHelper.showMindprintCompareDialog(
            context = requireContext(),
            databaseHelper = databaseHelper,
            bookA = bookA,
            bookB = bookB,
            onDismiss = ::exitSelectionMode,
        )
    }

    private fun showChangeStatusDialog(book: Book) {
        LibraryStatusAndCompareHelper.showChangeStatusDialog(
            activity = requireActivity(),
            databaseHelper = databaseHelper,
            book = book,
            undoCapsuleProvider = { view?.findViewById(R.id.libraryUndoCapsule) },
            onReloadLibrary = { refreshLibrary(forceDbReload = true) },
        )
    }

    private fun showBatchChangeStatusDialog() {
        LibraryStatusAndCompareHelper.showBatchChangeStatusDialog(
            activity = requireActivity(),
            databaseHelper = databaseHelper,
            selectedBooks = resolveSelectedBooks(),
            executeQuickWrite = { task -> runOnSerial(work = task) },
            onExitSelection = ::exitSelectionMode,
            undoCapsuleProvider = { view?.findViewById(R.id.libraryUndoCapsule) },
            onReloadLibraryAsync = {
                com.example.readtrace.util.AppExecutors.onMain {
                    if (isAdded && view != null) refreshLibrary(forceDbReload = true)
                }
            },
        )
    }

    // ---------------------------------------------------------------- 📜 导出全息藏书长卷

    /** 当前筛选条件的可读摘要，展示于长卷副标题与分享文案 */
    private fun buildFilterSummary(): String = LibraryFilterAndSelectionHelper.buildFilterSummary(
        mediaType = selectedMediaType,
        status = selectedStatus,
        ratingRange = selectedRatingRange,
        tag = selectedTag,
        keyword = searchKeyword,
    )

    /**
     * 导出全息藏书长卷：跳转预览页实时展示当前筛选结果绘制的画卷，
     * 由用户确认后手动点击「导出分享」再离屏渲染并拉起系统分享。
     */
    private fun exportLibraryScroll() {
        val books = currentFilteredBooks
        if (books.isEmpty()) {
            Toast.makeText(requireContext(), "藏库暂无藏品，先收录几部心水之作吧", Toast.LENGTH_SHORT).show()
            return
        }

        startActivity(
            com.example.readtrace.LibraryScrollPreviewActivity.createIntent(
                requireContext(),
                books.map { it.id }.toLongArray(),
                buildFilterSummary(),
            ),
        )
    }

    private fun dpToPx(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    companion object {
        private val RATING_FORMAT = DecimalFormat("0.#")

        // 整页翻页：每页展示的作品数量
        private const val PAGE_SIZE = 20

        // P40-P3：心智对比上限。雷达叠合在语义上只能比较两部作品，故硬约束为 2
        private const val COMPARE_LIMIT = 2

        private const val KEY_FILTER_DRAWER_EXPANDED = "library_filter_drawer_expanded"

        /** 多选作品同属同一媒介时返回该媒介；空选或跨媒介返回 null */
        internal fun resolveBatchMediaType(books: Collection<Book>): MediaType? {
            if (books.isEmpty()) return null
            val firstType = books.first().mediaType
            return if (books.all { it.mediaType == firstType }) firstType else null
        }

        /** 计算单个作品切换到目标状态后的副本（补齐空白完成/开始日期，不覆盖已有日期） */
        internal fun applyStatusToBook(book: Book, newStatus: BookStatus, today: String): Book = when {
            newStatus == BookStatus.FINISHED && book.finishDate.isNullOrBlank() ->
                book.copy(status = newStatus, finishDate = today)
            newStatus == BookStatus.READING && book.startDate.isNullOrBlank() ->
                book.copy(status = newStatus, startDate = today)
            else ->
                book.copy(status = newStatus)
        }

        /** 生成需要落盘的批量状态更新列表（跳过状态本就相同的作品） */
        internal fun buildBatchStatusUpdates(
            books: List<Book>,
            newStatus: BookStatus,
            today: String,
        ): List<Book> = books
            .filter { it.status != newStatus }
            .map { applyStatusToBook(it, newStatus, today) }

        /** 统计折叠区中当前激活的高级筛选数量（状态 / 评分区间 / 标签） */
        internal fun countActiveAdvancedFilters(
            status: BookStatus?,
            ratingRange: RatingRange?,
            tag: String?,
        ): Int {
            var count = 0
            if (status != null) count++
            if (ratingRange != null) count++
            if (!tag.isNullOrBlank()) count++
            return count
        }

        /** 生成顶部筛选折叠开关胶囊文案 */
        internal fun formatFilterToggleLabel(isExpanded: Boolean, activeCount: Int): String = when {
            isExpanded && activeCount > 0 -> "收起·$activeCount ▴"
            isExpanded -> "收起 ▴"
            activeCount > 0 -> "筛选·$activeCount ▾"
            else -> "筛选 ▾"
        }

        /** 过滤与主分类同名以及空白/重复的标签，避免卡片同一行相邻重复展示 */
        internal fun deduplicatedDisplayTags(category: String?, tags: List<String>): List<String> {
            val normalizedCategory = category?.trim()?.takeIf { it.isNotEmpty() }
            return tags.asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .filter { tag -> normalizedCategory == null || !tag.equals(normalizedCategory, ignoreCase = true) }
                .distinct()
                .toList()
        }
    }
}
