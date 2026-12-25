package com.example.readtrace.ui.fragment

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.example.readtrace.AddBookActivity
import com.example.readtrace.BookDetailActivity
import com.example.readtrace.R
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.data.UserPreferencesManager
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
import com.example.readtrace.util.CoverImageHelper
import com.example.readtrace.util.ElegantChoiceDialog
import com.example.readtrace.util.HapticFeedbackEngine
import com.example.readtrace.util.MotionTokens
import com.example.readtrace.util.ViewAnimationHelper
import com.example.readtrace.widget.MindprintRadarView
import java.text.DecimalFormat
import java.time.LocalDate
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

    /** T2.6：快速写操作（标记在读/移入回收站/撤销）的单线程执行器——串行化保证撤销顺序与写入顺序一致 */
    private val quickWriteExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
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

        btnLibraryExportScroll.setOnClickListener {
            HapticFeedbackEngine.lightClick(requireContext())
            exportLibraryScroll()
        }

        listOfNotNull<View>(
            btnLibraryAdd, btnLibraryToggleView, btnLibraryExportScroll, btnLibraryScrollTop,
            btnLibraryPrevPage, btnLibraryNextPage, btnLibraryFilterToggle, btnLibraryResetFilters,
            mediaChipAll, mediaChipBook, mediaChipAnime, mediaChipMovie, mediaChipGame, mediaChipMusic,
        ).forEach { ViewAnimationHelper.attachSpringTouch(it) }
    }

    private fun updateViewModeButton() {
        btnLibraryToggleView.text = if (isGridView) "列表" else "双列"
    }

    private fun updateFilterDrawerState(animate: Boolean) {
        val ctx = context ?: return
        if (animate && libraryHeaderPanel.isLaidOut) {
            val transition = android.transition.AutoTransition().apply {
                duration = MotionTokens.Duration.QUICK
                interpolator = MotionTokens.Easing.STANDARD
            }
            android.transition.TransitionManager.beginDelayedTransition(libraryHeaderPanel, transition)
        }
        libraryFilterDrawer.visibility = if (isFilterDrawerExpanded) View.VISIBLE else View.GONE

        val activeCount = countActiveAdvancedFilters(selectedStatus, selectedRatingRange, selectedTag)
        btnLibraryFilterToggle.text = formatFilterToggleLabel(isFilterDrawerExpanded, activeCount)
        val highlightToggle = isFilterDrawerExpanded || activeCount > 0
        btnLibraryFilterToggle.setBackgroundResource(
            if (highlightToggle) R.drawable.bg_status_chip_selected else R.drawable.bg_status_chip,
        )
        btnLibraryFilterToggle.setTextColor(
            com.example.readtrace.util.ThemeHelper.resolveColor(ctx, if (highlightToggle) R.attr.rtAccentText else R.attr.rtInk),
        )

        if (activeCount > 0) {
            libraryFilterResetRow.visibility = View.VISIBLE
            libraryActiveFilterSummary.text = buildActiveAdvancedSummary()
        } else {
            libraryFilterResetRow.visibility = View.GONE
        }
    }

    private fun formatStatusLabel(status: BookStatus): String =
        if (selectedMediaType == null) {
            when (status) {
                BookStatus.READING -> "进行中"
                BookStatus.FINISHED -> "已完成"
                BookStatus.WISHLIST -> "愿望单"
                else -> status.displayName
            }
        } else {
            status.getDisplayName(selectedMediaType)
        }

    private fun buildActiveAdvancedSummary(): String {
        val parts = mutableListOf<String>()
        selectedStatus?.let { parts += formatStatusLabel(it) }
        selectedRatingRange?.let { parts += it.label }
        selectedTag?.let { parts += "#$it" }
        return if (parts.isEmpty()) "" else "已启用：${parts.joinToString(" · ")}"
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
        val scroller = view?.findViewById<android.widget.HorizontalScrollView>(R.id.mediaChipScroll) ?: return
        val targetChip = when (type) {
            null -> mediaChipAll
            MediaType.BOOK -> mediaChipBook
            MediaType.ANIME -> mediaChipAnime
            MediaType.MOVIE -> mediaChipMovie
            MediaType.GAME -> mediaChipGame
            MediaType.MUSIC -> mediaChipMusic
        }
        scroller.post {
            val targetLeft = (targetChip.left - scroller.width / 2 + targetChip.width / 2).coerceAtLeast(0)
            scroller.smoothScrollTo(targetLeft, 0)
        }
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
        val chips = listOf(
            mediaChipAll to (selectedMediaType == null),
            mediaChipBook to (selectedMediaType == MediaType.BOOK),
            mediaChipAnime to (selectedMediaType == MediaType.ANIME),
            mediaChipMovie to (selectedMediaType == MediaType.MOVIE),
            mediaChipGame to (selectedMediaType == MediaType.GAME),
            mediaChipMusic to (selectedMediaType == MediaType.MUSIC),
        )
        val ctx = context ?: return
        chips.forEach { (chip, isSelected) ->
            if (isSelected) {
                chip.setBackgroundResource(R.drawable.bg_media_tab_selected)
                chip.setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(ctx, R.attr.rtInk))
                chip.typeface = android.graphics.Typeface.DEFAULT_BOLD
            } else {
                chip.setBackgroundResource(0)
                chip.setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(ctx, R.attr.rtMuted))
                chip.typeface = android.graphics.Typeface.DEFAULT
            }
        }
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
        if (selectedMediaType == MediaType.MUSIC) {
            // 音乐分类无需在听/听完/想听状态筛选，直接隐藏状态分段条
            statusFilterBar.visibility = View.GONE
            return
        }

        // 其他分类：恢复状态筛选
        statusFilterBar.visibility = View.VISIBLE
        statusChipReading.visibility = View.VISIBLE
        statusChipFinished.visibility = View.VISIBLE
        statusChipWishlist.visibility = View.VISIBLE
        statusChipAll.visibility = View.VISIBLE

        val (readingText, finishedText, wishlistText) = when (selectedMediaType) {
            MediaType.BOOK -> Triple("在读", "已读", "想读")
            MediaType.ANIME -> Triple("追番中", "补完", "想追")
            MediaType.MOVIE -> Triple("在看", "已看", "想看")
            MediaType.GAME -> Triple("游玩中", "通关", "想玩")
            MediaType.MUSIC -> Triple("在听", "听完", "想听")
            null -> Triple("进行中", "已完成", "愿望单")
        }
        statusChipAll.text = "全部"
        statusChipReading.text = readingText
        statusChipFinished.text = finishedText
        statusChipWishlist.text = wishlistText

        val chips = listOf(
            statusChipAll to (selectedStatus == null),
            statusChipReading to (selectedStatus == BookStatus.READING),
            statusChipFinished to (selectedStatus == BookStatus.FINISHED),
            statusChipWishlist to (selectedStatus == BookStatus.WISHLIST),
        )
        chips.forEach { (chip, isSelected) ->
            if (isSelected) {
                chip.setBackgroundResource(R.drawable.bg_segmented_item_selected)
                chip.setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(ctx, R.attr.rtAccentText))
                chip.typeface = android.graphics.Typeface.DEFAULT_BOLD
            } else {
                chip.setBackgroundResource(0)
                chip.setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(ctx, R.attr.rtMuted))
                chip.typeface = android.graphics.Typeface.DEFAULT
            }
        }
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
        val chips = listOf(
            ratingChipAll to (selectedRatingRange == null),
            ratingChip7075 to (selectedRatingRange == RatingRange.RANGE_70_75),
            ratingChip7580 to (selectedRatingRange == RatingRange.RANGE_75_80),
            ratingChip8090 to (selectedRatingRange == RatingRange.RANGE_80_90),
            ratingChip90Plus to (selectedRatingRange == RatingRange.RANGE_90_PLUS),
        )
        chips.forEach { (chip, isSelected) ->
            if (isSelected) {
                chip.setBackgroundResource(R.drawable.bg_segmented_item_selected)
                chip.setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(ctx, R.attr.rtAccentText))
                chip.typeface = android.graphics.Typeface.DEFAULT_BOLD
            } else {
                chip.setBackgroundResource(0)
                chip.setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(ctx, R.attr.rtMuted))
                chip.typeface = android.graphics.Typeface.DEFAULT
            }
        }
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
        val activeRatingRange = selectedRatingRange
        val baseFilteredBooks = cachedAllBooks.filter { book ->
            val matchesMedia = selectedMediaType == null || book.mediaType == selectedMediaType
            val matchesStatus = selectedStatus == null || book.status == selectedStatus
            val matchesRating = activeRatingRange == null || activeRatingRange.matches(book.rating)
            val matchesKeyword = searchKeyword.isEmpty() ||
                com.example.readtrace.util.PinyinSearchHelper.matchesBook(book, searchKeyword)
            matchesMedia && matchesStatus && matchesRating && matchesKeyword
        }
        renderDynamicTags(baseFilteredBooks)
        updateFilterDrawerState(animate = false)
        refreshShelfOnly(baseFilteredBooks)
    }

    private fun renderDynamicTags(filteredBooks: List<Book>) {
        val tagCounts = mutableMapOf<String, Int>()
        // 年份类标签（如「2024年」）与「待看清单」（愿望单/想读状态已承载）不入分类筛选
        val yearTagRegex = Regex("^\\d{4}年?$")
        filteredBooks.forEach { book ->
            book.tags.forEach { tag ->
                // 番剧分类下的标签按用户偏好白名单过滤，
                // 只保留「京阿尼 / 麻枝准 / 骨头社 / 催泪神作 / 治愈」
                if (selectedMediaType == MediaType.ANIME && !ANIME_TAG_WHITELIST.contains(tag)) return@forEach
                val clean = tag.trim()
                if (clean.isEmpty() || yearTagRegex.matches(clean) || clean == "待看清单") return@forEach
                tagCounts[clean] = (tagCounts[clean] ?: 0) + 1
            }
        }
        val tagList = tagCounts.filter { it.value > 0 }.toList().sortedByDescending { it.second }

        if (selectedTag != null && (tagCounts[selectedTag] ?: 0) == 0) {
            selectedTag = null
        }

        if (tagList.isEmpty()) {
            libraryTagScroller.visibility = View.GONE
            selectedTag = null
            libraryTagGroup.removeAllViews()
            return
        }

        libraryTagScroller.visibility = View.VISIBLE
        val ctx = context ?: return
        tagList.forEachIndexed { index, (tag, count) ->
            val chip = (libraryTagGroup.getChildAt(index) as? TextView) ?: TextView(ctx).apply {
                textSize = 11.5f
                gravity = android.view.Gravity.CENTER
                setPadding(dpToPx(10), 0, dpToPx(10), 0)
                isClickable = true
                isFocusable = true
            }
            val isSelected = selectedTag == tag
            chip.tag = tag
            chip.text = if (isSelected) "✓ $tag ($count)" else "$tag ($count)"
            chip.setBackgroundResource(if (isSelected) R.drawable.bg_tag_outline_chip_selected else R.drawable.bg_tag_outline_chip)
            chip.setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(ctx, if (isSelected) R.attr.rtAccentText else R.attr.rtInk))
            chip.setOnClickListener {
                val chipTag = it.tag as? String ?: return@setOnClickListener
                selectTag(if (selectedTag == chipTag) null else chipTag)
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
                libraryTagGroup.addView(chip, params)
            } else {
                chip.layoutParams = params
            }
        }

        while (libraryTagGroup.childCount > tagList.size) {
            libraryTagGroup.removeViewAt(libraryTagGroup.childCount - 1)
        }
    }

    private fun updateTagChips() {
        val ctx = context ?: return
        for (i in 0 until libraryTagGroup.childCount) {
            val chip = libraryTagGroup.getChildAt(i) as? TextView ?: continue
            val rawTag = chip.tag as? String ?: continue
            val count = chip.text.toString().substringAfterLast(" (").removeSuffix(")")
            val isSelected = selectedTag == rawTag
            chip.setBackgroundResource(if (isSelected) R.drawable.bg_tag_outline_chip_selected else R.drawable.bg_tag_outline_chip)
            chip.setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(ctx, if (isSelected) R.attr.rtAccentText else R.attr.rtInk))
            chip.text = if (isSelected) "✓ $rawTag ($count)" else "$rawTag ($count)"
        }
    }

    private fun refreshShelfOnly(baseBooks: List<Book>? = null) {
        val activeRatingRange = selectedRatingRange
        val candidates = baseBooks ?: run {
            val allBooks = databaseHelper.getCachedBooks()
            allBooks.filter { book ->
                val matchesMedia = selectedMediaType == null || book.mediaType == selectedMediaType
                val matchesStatus = selectedStatus == null || book.status == selectedStatus
                val matchesRating = activeRatingRange == null || activeRatingRange.matches(book.rating)
                val matchesKeyword = searchKeyword.isEmpty() ||
                    com.example.readtrace.util.PinyinSearchHelper.matchesBook(book, searchKeyword)
                matchesMedia && matchesStatus && matchesRating && matchesKeyword
            }
        }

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

    private fun pageCount(): Int {
        val total = currentFilteredBooks.size
        return if (total <= 0) 0 else (total + PAGE_SIZE - 1) / PAGE_SIZE
    }

    /** 同步底部页码条：只有一页时整条隐藏，首/末页时置灰对应按钮 */
    private fun updatePager(totalPages: Int = pageCount()) {
        if (totalPages <= 1) {
            libraryPagerBar.visibility = View.GONE
            return
        }
        libraryPagerBar.visibility = View.VISIBLE
        libraryPageIndicator.text = "${currentPage + 1} / $totalPages"
        setPagerButtonEnabled(btnLibraryPrevPage, currentPage > 0)
        setPagerButtonEnabled(btnLibraryNextPage, currentPage < totalPages - 1)
    }

    /**
     * 仅切换可用态与置灰观感，刻意保留 clickable：
     * 若禁用时一并把 clickable 置为 false，按钮就不再消费触摸事件，
     * 于是在首页点「上一页」、末页点「下一页」会穿透到底层卡片并误开作品详情页。
     * 保持 clickable=true 时，禁用按钮只吞掉事件、不触发 onClick，恰好是所需行为。
     */
    private fun setPagerButtonEnabled(button: TextView, enabled: Boolean) {
        button.isEnabled = enabled
        button.isClickable = true
        button.alpha = if (enabled) 1f else 0.35f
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
            val row = createGridRow(ctx)
            row.addView(buildGridCard(books[index], isLeft = true))
            row.addView(buildGridCard(books[index + 1], isLeft = false))
            libraryBooksContainer.addView(row)
            if (rowIndex < 4) ViewAnimationHelper.staggerFadeIn(row, rowIndex)
            rowIndex++
            index += 2
        }
        if (index < to) {
            val row = createGridRow(ctx)
            row.addView(buildGridCard(books[index], isLeft = true))
            libraryBooksContainer.addView(row)
            if (rowIndex < 4) ViewAnimationHelper.staggerFadeIn(row, rowIndex)
        }
    }

    private fun createGridRow(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dpToPx(8) }
        orientation = LinearLayout.HORIZONTAL
        weightSum = 2f
    }

    private fun buildGridCard(book: Book, isLeft: Boolean): View = createBookGridCard(book).apply {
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
        val total = currentFilteredBooks.size
        val note = endNoteView ?: TextView(ctx).apply {
            textSize = 12f
            gravity = android.view.Gravity.CENTER
            setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(ctx, R.attr.rtMuted))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dpToPx(18)
                bottomMargin = dpToPx(14)
            }
            endNoteView = this
        }
        if (total > 0 && currentPage >= pageCount() - 1) {
            note.text = "已展示全部 $total 部"
            note.visibility = View.VISIBLE
        } else {
            note.visibility = View.GONE
        }
        if (note.parent == null) {
            libraryBooksContainer.addView(note)
        } else if (libraryBooksContainer.indexOfChild(note) != libraryBooksContainer.childCount - 1) {
            libraryBooksContainer.removeView(note)
            libraryBooksContainer.addView(note)
        }
    }

    private fun updateScrollTopButton(scrollY: Int) {
        val screenHeight = if (libraryScroll.height > 0) libraryScroll.height else resources.displayMetrics.heightPixels
        val shouldShow = scrollY > screenHeight
        if (shouldShow != isScrollTopVisible) {
            isScrollTopVisible = shouldShow
            btnLibraryScrollTop.animate().cancel()
            if (shouldShow) {
                btnLibraryScrollTop.visibility = View.VISIBLE
                btnLibraryScrollTop.alpha = 0f
                btnLibraryScrollTop.scaleX = 0.85f
                btnLibraryScrollTop.scaleY = 0.85f
                btnLibraryScrollTop.translationY = dpToPx(10).toFloat()
                btnLibraryScrollTop.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .translationY(0f)
                    .setDuration(MotionTokens.Duration.STANDARD)
                    .setInterpolator(MotionTokens.Easing.ENTER)
                    .start()
            } else {
                btnLibraryScrollTop.animate()
                    .alpha(0f)
                    .scaleX(0.85f)
                    .scaleY(0.85f)
                    .translationY(dpToPx(10).toFloat())
                    .setDuration(MotionTokens.Duration.QUICK)
                    .setInterpolator(MotionTokens.Easing.EXIT)
                    .withEndAction {
                        if (!isScrollTopVisible) {
                            btnLibraryScrollTop.visibility = View.GONE
                        }
                    }
                    .start()
            }
        }
    }

    private fun createBookCard(book: Book): View {
        val swipeLayout = com.example.readtrace.widget.SwipeableActionLayout(requireContext()).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        val card = LayoutInflater.from(requireContext()).inflate(R.layout.item_book_card, swipeLayout, false)
        val coverImageView = card.findViewById<ImageView>(R.id.bookCardCoverImage)
        CoverImageHelper.loadCover(coverImageView, book.coverUrl)

        card.findViewById<TextView>(R.id.bookCardTitle).text = book.title
        card.findViewById<TextView>(R.id.bookCardAuthor).text = book.author ?: getString(R.string.unknown_author)

        val ratingLabel = book.rating?.let {
            getString(R.string.rating_format, RATING_FORMAT.format(it))
        } ?: getString(R.string.unrated)
        card.findViewById<TextView>(R.id.bookCardMeta).visibility = View.GONE
        card.findViewById<View>(R.id.bookCardSummaryRow).visibility = View.VISIBLE
        card.findViewById<TextView>(R.id.bookCardMediaBadge).text = book.mediaType.emoji
        val statusPill = card.findViewById<TextView>(R.id.bookCardStatusPill)
        if (book.mediaType == MediaType.MUSIC) {
            statusPill.visibility = View.GONE
        } else {
            statusPill.visibility = View.VISIBLE
            statusPill.text = book.status.getDisplayName(book.mediaType)
            statusPill.setOnClickListener {
                showChangeStatusDialog(book)
            }
            ViewAnimationHelper.attachSpringTouch(statusPill, 0.92f)
        }

        card.findViewById<TextView>(R.id.bookCardRating).text = ratingLabel
        card.findViewById<TextView>(R.id.bookCardCategory).apply {
            val category = book.category?.trim()
            if (category.isNullOrEmpty()) {
                visibility = View.GONE
            } else {
                visibility = View.VISIBLE
                text = category
            }
        }

        card.findViewById<TextView>(R.id.bookCardTags).apply {
            val displayTags = deduplicatedDisplayTags(book.category, book.tags)
            if (displayTags.isEmpty()) {
                visibility = View.GONE
            } else {
                visibility = View.VISIBLE
                text = displayTags.joinToString(" · ")
            }
        }
        card.findViewById<TextView>(R.id.bookCardComment).apply {
            val comment = book.shortComment?.trim()
            if (comment.isNullOrEmpty()) {
                visibility = View.GONE
            } else {
                visibility = View.VISIBLE
                text = comment
            }
        }
        // P40-P3：多选模式下点击 = 勾选/取消；否则进入详情
        card.setOnClickListener {
            if (isSelectionMode) {
                toggleBookSelection(book)
            } else {
                openDetailWithSharedCover(book, card.findViewById(R.id.bookCardCoverFrame))
            }
        }
        // P40-P3：长按进入多选并勾选当前项。
        // 原先长按是「更改状态」，移走后入口并未减少——状态胶囊（点击）与详情页都还能改状态。
        card.setOnLongClickListener {
            if (isSelectionMode) {
                toggleBookSelection(book)
            } else {
                enterSelectionMode(book)
            }
            true
        }
        // P40-P3：把 bookId 挂在卡片上，多选态刷新时按 tag 反查勾选状态
        card.tag = book.id
        applyCardSelectionVisual(card, book.id in selectedBookIds)
        ViewAnimationHelper.attachSpringTouch(card, 0.97f)
        swipeLayout.addView(card)

        swipeLayout.onSwipeRightTriggered = {
            handleQuickMarkReading(book)
        }
        swipeLayout.onSwipeLeftTriggered = {
            handleQuickTrash(book)
        }

        return swipeLayout
    }

    private fun handleQuickMarkReading(book: Book) {
        val oldStatus = book.status
        val updated = book.copy(status = BookStatus.READING)
        val undoCapsule = view?.findViewById<com.example.readtrace.widget.UndoCapsuleBar>(R.id.libraryUndoCapsule)
        // T2.6：写移入片段级单线程 executor（串行保证 undo 与标记不竞态），落盘后回主线程刷新
        quickWriteExecutor.execute {
            databaseHelper.updateBook(updated)
            view?.post { refreshLibrary(forceDbReload = true) }
        }
        undoCapsule?.showCapsule(
            message = "已标记《${book.title}》为在读",
            onUndo = {
                quickWriteExecutor.execute {
                    databaseHelper.updateBook(book.copy(status = oldStatus))
                    view?.post { refreshLibrary(forceDbReload = true) }
                }
            },
        )
    }

    private fun handleQuickTrash(book: Book) {
        val undoCapsule = view?.findViewById<com.example.readtrace.widget.UndoCapsuleBar>(R.id.libraryUndoCapsule)
        quickWriteExecutor.execute {
            databaseHelper.archiveBook(book.id)
            view?.post { refreshLibrary(forceDbReload = true) }
        }
        undoCapsule?.showCapsule(
            message = "已移入回收站《${book.title}》",
            onUndo = {
                quickWriteExecutor.execute {
                    databaseHelper.restoreBook(book.id)
                    view?.post { refreshLibrary(forceDbReload = true) }
                }
            },
        )
    }

    private fun createBookGridCard(book: Book): View {
        val card = LayoutInflater.from(requireContext()).inflate(R.layout.item_book_grid_card, null, false)
        val coverImg = card.findViewById<ImageView>(R.id.bookGridCoverImage)
        CoverImageHelper.loadCover(coverImg, book.coverUrl)

        card.findViewById<TextView>(R.id.bookGridMediaBadge).text = book.mediaType.emoji
        val statusPill = card.findViewById<TextView>(R.id.bookGridStatusPill)
        if (book.mediaType == MediaType.MUSIC) {
            statusPill.visibility = View.GONE
        } else {
            statusPill.visibility = View.VISIBLE
            statusPill.text = book.status.getDisplayName(book.mediaType)
            statusPill.setOnClickListener {
                showChangeStatusDialog(book)
            }
            ViewAnimationHelper.attachSpringTouch(statusPill, 0.92f)
        }
        card.findViewById<TextView>(R.id.bookGridTitle).text = book.title
        card.findViewById<TextView>(R.id.bookGridAuthor).text = book.author ?: getString(R.string.unknown_author)

        val ratingLabel = book.rating?.let {
            getString(R.string.rating_format, RATING_FORMAT.format(it))
        } ?: getString(R.string.unrated)
        card.findViewById<TextView>(R.id.bookGridRating).text = ratingLabel

        card.findViewById<TextView>(R.id.bookGridCategory).apply {
            val category = book.category?.trim()
            if (category.isNullOrEmpty()) {
                visibility = View.GONE
            } else {
                visibility = View.VISIBLE
                text = category
            }
        }

        val params = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        card.layoutParams = params
        // P40-P3：多选模式下点击 = 勾选/取消；否则进入详情
        card.setOnClickListener {
            if (isSelectionMode) {
                toggleBookSelection(book)
            } else {
                openDetailWithSharedCover(book, card.findViewById(R.id.bookGridCoverFrame))
            }
        }
        // P40-P3：长按进入多选并勾选当前项。
        // 原先长按是「更改状态」，移走后入口并未减少——状态胶囊（点击）与详情页都还能改状态。
        card.setOnLongClickListener {
            if (isSelectionMode) {
                toggleBookSelection(book)
            } else {
                enterSelectionMode(book)
            }
            true
        }
        // P40-P3：把 bookId 挂在卡片上，多选态刷新时按 tag 反查勾选状态
        card.tag = book.id
        applyCardSelectionVisual(card, book.id in selectedBookIds)
        ViewAnimationHelper.attachSpringTouch(card, 0.96f)
        return card
    }

    /**
     * 🏷️ 高质感作品状态切换对话框：自适应 5 大媒介类型，磨砂暗夜和纸质感，支持即时撤销
     */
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
        refreshCardSelectionVisuals(libraryBooksContainer)
    }

    /**
     * - 「设状态」：勾选 ≥1 部且**全部属于同一媒介类别**时点亮，跨类别或空选时置灰
     * - 「对比」：仅在**恰好**勾选 2 部时点亮，其余情况置灰
     */
    private fun updateSelectionBar() {
        val selectedBooks = resolveSelectedBooks()
        val batchMediaType = resolveBatchMediaType(selectedBooks)
        val canBatchStatus = selectedBooks.isNotEmpty() && batchMediaType != null

        selectionHintText.text = when {
            selectedBooks.isEmpty() -> "长按或点选作品"
            batchMediaType != null -> batchMediaType.displayName
            else -> "跨类别"
        }
        selectionHintText.visibility = if (isSelectionMode) View.VISIBLE else View.GONE

        btnBatchStatus.isEnabled = canBatchStatus
        btnBatchStatus.alpha = if (canBatchStatus) 1f else 0.42f
        btnBatchStatus.setBackgroundResource(
            if (canBatchStatus) R.drawable.bg_primary_button else R.drawable.bg_tag_outline_chip,
        )
        btnBatchStatus.setTextColor(
            com.example.readtrace.util.ThemeHelper.resolveColor(
                requireContext(),
                if (canBatchStatus) R.attr.rtAccentText else R.attr.rtMuted,
            ),
        )

        val compareReady = selectedBookIds.size == COMPARE_LIMIT
        btnMindprintCompare.isEnabled = compareReady
        btnMindprintCompare.alpha = if (compareReady) 1f else 0.42f
        btnMindprintCompare.setTextColor(
            com.example.readtrace.util.ThemeHelper.resolveColor(
                requireContext(),
                if (compareReady) R.attr.rtAccentText else R.attr.rtMuted,
            ),
        )
    }

    /**
     * 按勾选状态刷新已构建卡片的视觉。
     * 卡片以 `bookId` 作为 `tag`；网格模式下卡片嵌在 row 容器里，故需递归。
     */
    private fun refreshCardSelectionVisuals(container: ViewGroup) {
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            val id = child.tag as? Long
            if (id != null) {
                applyCardSelectionVisual(child, id in selectedBookIds)
            } else if (child is ViewGroup) {
                refreshCardSelectionVisuals(child)
            }
        }
    }

    /** 选中态：降透明度 + 轻微缩放。刻意不做描边，避免与已有的滑动菜单层叠冲突 */
    private fun applyCardSelectionVisual(card: View, selected: Boolean) {
        card.alpha = if (selected) 0.62f else 1f
        card.scaleX = if (selected) 0.96f else 1f
        card.scaleY = if (selected) 0.96f else 1f
    }

    /**
     * P40-P3：弹出双作品心智雷达叠合对比。
     *
     * 复用 [com.example.readtrace.widget.MindprintRadarView.setComparison]——
     * 该控件本就支持双组数据叠合（金曜金 = A、极光青 = B），此处只负责取数、
     * 填充标题与六维差值解读。
     *
     * **对比结束后自动退出多选**：弹窗的意图已达成，停留在多选态反而多余。
     */
    private fun showMindprintCompareDialog() {
        val ids = selectedBookIds.toList()
        if (ids.size != COMPARE_LIMIT) return

        val bookA = booksById[ids[0]] ?: return
        val bookB = booksById[ids[1]] ?: return

        val mpA = databaseHelper.getMindprint(bookA.id)
        val mpB = databaseHelper.getMindprint(bookB.id)

        val view = LayoutInflater.from(requireContext())
            .inflate(R.layout.dialog_mindprint_compare, null)

        view.findViewById<com.example.readtrace.widget.MindprintRadarView>(R.id.compareRadar)
            .setComparison(bookA.title, mpA, bookB.title, mpB, animate = true)

        view.findViewById<TextView>(R.id.compareTitleA).text = "A《${bookA.title}》"
        view.findViewById<TextView>(R.id.compareTitleB).text = "B《${bookB.title}》"

        renderComparisonDiff(
            view.findViewById(R.id.compareDiffContainer),
            bookA.title to mpA,
            bookB.title to mpB,
        )

        val dialog = android.app.Dialog(requireContext()).apply {
            setContentView(view)
            window?.setBackgroundDrawableResource(android.R.color.transparent)
            window?.setLayout(
                (resources.displayMetrics.widthPixels * 0.92f).toInt(),
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        view.findViewById<TextView>(R.id.btnCompareClose).setOnClickListener { dialog.dismiss() }
        dialog.setOnDismissListener { exitSelectionMode() }
        dialog.show()
    }

    /**
     * 六维差值解读：按**绝对差**倒序取前四条，标出谁更高。
     * 只展示差异显著的维度——六个都列反而看不出重点。
     */
    private fun renderComparisonDiff(
        container: LinearLayout,
        a: Pair<String, com.example.readtrace.model.BookMindprint>,
        b: Pair<String, com.example.readtrace.model.BookMindprint>,
    ) {
        container.removeAllViews()

        val dims = listOf(
            "思想深度" to (a.second.depthScore to b.second.depthScore),
            "文笔意境" to (a.second.artistryScore to b.second.artistryScore),
            "情感共鸣" to (a.second.emotionScore to b.second.emotionScore),
            "逻辑构架" to (a.second.logicScore to b.second.logicScore),
            "阅读阻力" to (a.second.difficultyScore to b.second.difficultyScore),
            "心灵治愈" to (a.second.healingScore to b.second.healingScore),
        ).sortedByDescending { kotlin.math.abs(it.second.first - it.second.second) }

        val density = resources.displayMetrics.density
        dims.take(4).forEach { (label, pair) ->
            val (va, vb) = pair
            val diff = va - vb
            val row = TextView(requireContext()).apply {
                text = buildString {
                    append(label)
                    append("   ")
                    append("%.1f".format(va))
                    append("  vs  ")
                    append("%.1f".format(vb))
                    append("      ")
                    append(if (diff >= 0) "▲ A 高 %.1f".format(kotlin.math.abs(diff))
                    else "▼ B 高 %.1f".format(kotlin.math.abs(diff)))
                }
                textSize = 12f
                setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(requireContext(), R.attr.rtInk))
                setPadding(0, (5 * density).toInt(), 0, (5 * density).toInt())
                alpha = 0.55f + (kotlin.math.abs(diff) / 10.0).coerceAtMost(1.0).toFloat() * 0.45f
            }
            container.addView(row)
        }
    }

    private fun showChangeStatusDialog(book: Book) {
        val statuses = STATUS_CHOICE_ORDER
        val choices = buildStatusChoices(book.mediaType, statuses)
        val selectedIndex = statuses.indexOf(book.status).takeIf { it >= 0 } ?: 0

        ElegantChoiceDialog.show(
            activity = requireActivity(),
            title = "更改作品状态 · 《${book.title}》",
            choices = choices,
            selectedIndex = selectedIndex,
        ) { which ->
            val newStatus = statuses.getOrNull(which) ?: return@show
            if (newStatus == book.status) return@show

            HapticFeedbackEngine.stampImpact(requireContext())

            val now = LocalDate.now().toString()
            val oldBook = book
            val updated = applyStatusToBook(book, newStatus, now)

            databaseHelper.updateBook(updated)
            refreshLibrary(forceDbReload = true)

            view?.findViewById<com.example.readtrace.widget.UndoCapsuleBar>(R.id.libraryUndoCapsule)
                ?.showCapsule(
                    message = "已将《${book.title}》标记为【${newStatus.getDisplayName(book.mediaType)}】",
                    onUndo = {
                        databaseHelper.updateBook(oldBook)
                        refreshLibrary(forceDbReload = true)
                    },
                )
        }
    }

    private fun showBatchChangeStatusDialog() {
        val selectedBooks = resolveSelectedBooks()
        if (selectedBooks.isEmpty()) return
        val mediaType = resolveBatchMediaType(selectedBooks)
        if (mediaType == null) {
            Toast.makeText(requireContext(), "请选择同一类别的作品后再批量设状态", Toast.LENGTH_SHORT).show()
            return
        }

        val statuses = STATUS_CHOICE_ORDER
        val choices = buildStatusChoices(mediaType, statuses)
        val commonStatus = selectedBooks.map { it.status }.distinct().singleOrNull()
        val selectedIndex = commonStatus?.let { statuses.indexOf(it).takeIf { idx -> idx >= 0 } }

        ElegantChoiceDialog.show(
            activity = requireActivity(),
            title = "批量设为（${mediaType.displayName} · ${selectedBooks.size} 部）",
            choices = choices,
            selectedIndex = selectedIndex,
        ) { which ->
            val newStatus = statuses.getOrNull(which) ?: return@show
            val statusLabel = newStatus.getDisplayName(mediaType)
            val now = LocalDate.now().toString()
            val changedOldBooks = selectedBooks.filter { it.status != newStatus }
            if (changedOldBooks.isEmpty()) {
                Toast.makeText(requireContext(), "所选作品已是【$statusLabel】", Toast.LENGTH_SHORT).show()
                return@show
            }
            val updates = buildBatchStatusUpdates(selectedBooks, newStatus, now)

            HapticFeedbackEngine.stampImpact(requireContext())
            exitSelectionMode()

            quickWriteExecutor.execute {
                databaseHelper.updateBooksStatusBatch(updates)
                view?.post { refreshLibrary(forceDbReload = true) }
            }

            view?.findViewById<com.example.readtrace.widget.UndoCapsuleBar>(R.id.libraryUndoCapsule)
                ?.showCapsule(
                    message = "已将 ${updates.size} 部${mediaType.displayName}设为【$statusLabel】",
                    onUndo = {
                        quickWriteExecutor.execute {
                            databaseHelper.updateBooksStatusBatch(changedOldBooks)
                            view?.post { refreshLibrary(forceDbReload = true) }
                        }
                    },
                )
        }
    }

    private fun buildStatusChoices(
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

    // ---------------------------------------------------------------- 📜 导出全息藏书长卷

    /** 当前筛选条件的可读摘要，展示于长卷副标题与分享文案 */
    private fun buildFilterSummary(): String {
        val parts = mutableListOf<String>()
        parts += selectedMediaType?.let { it.displayName } ?: "五媒介全景"
        selectedStatus?.let { parts += formatStatusLabel(it) }
        selectedRatingRange?.let { parts += "评分 ${it.label}" }
        selectedTag?.let { parts += "「$it」" }
        if (searchKeyword.isNotEmpty()) parts += "检索「$searchKeyword」"
        return parts.joinToString(" · ")
    }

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

        // 番剧分类标签白名单（用户偏好 2026-09-01）：
        // 只保留这些社团/制作人/类型标签，其余一律不展示在筛选条上。
        // 如需增删，直接修改本集合即可。
        private val ANIME_TAG_WHITELIST = setOf(
            "京阿尼",
            "麻枝准",
            "骨头社",
            "催泪",
            "治愈",
        )

        // 整页翻页：每页展示的作品数量
        private const val PAGE_SIZE = 20

        // P40-P3：心智对比上限。雷达叠合在语义上只能比较两部作品，故硬约束为 2
        private const val COMPARE_LIMIT = 2

        private val STATUS_CHOICE_ORDER = listOf(
            BookStatus.WISHLIST,
            BookStatus.READING,
            BookStatus.FINISHED,
            BookStatus.PAUSED,
            BookStatus.DROPPED,
        )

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
