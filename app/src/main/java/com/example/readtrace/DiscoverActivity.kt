package com.example.readtrace

import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.model.BangumiSubject
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
import com.example.readtrace.util.BangumiApiClient
import com.example.readtrace.util.CoverImageHelper
import com.example.readtrace.util.DoubanClient
import com.example.readtrace.util.ExternalSearchLinks
import com.example.readtrace.util.FloatingBack
import com.example.readtrace.util.HapticFeedbackEngine
import com.example.readtrace.util.MotionTokens
import com.example.readtrace.util.NeteaseClient
import com.example.readtrace.util.OpenLibraryClient
import com.example.readtrace.util.RankRepository
import com.example.readtrace.util.SteamClient
import com.example.readtrace.ui.CuratedShelfAdapter
import com.example.readtrace.util.CuratedShelf
import com.example.readtrace.util.CuratedShelfRepository
import com.example.readtrace.util.ShelfFilter
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.bottomsheet.BottomSheetDialog
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * 🔍 发现页（v4.2.14 外部导入最小闭环）
 *
 * Bangumi 官方开放 API 搜索 + 一键添加至纪念：
 * - 空关键词 = 按 Bangumi 排行（rank）展示热门作品，关键词 = match 搜索；
 * - 双层查重：source_id 精确命中显示「已收藏」角标并禁止重复添加；
 *   title + media_type 模糊命中弹「可能已存在」提示但不强拦；
 * - 导入只填客观骨架字段（标题/创作者/在线封面/简介/远程评分/标签），
 *   个人评分、感想、日期等全部留白，由用户在详情页慢慢补全。
 */
class DiscoverActivity : AppCompatActivity() {

    private lateinit var databaseHelper: BookDatabaseHelper
    private lateinit var searchInput: EditText
    private lateinit var searchButton: View
    private lateinit var loadingView: View
    private lateinit var emptyContainer: View
    private lateinit var emptyView: TextView
    private lateinit var emptyOpenOpenLibrary: View
    private lateinit var gridView: RecyclerView
    private lateinit var modeTitle: TextView
    private lateinit var sourceNote: TextView
    private lateinit var swipeRefresh: androidx.swiperefreshlayout.widget.SwipeRefreshLayout
    private lateinit var clearSearchButton: View
    private lateinit var adapter: SubjectAdapter
    private lateinit var batchButton: TextView
    private lateinit var batchBar: View
    private lateinit var batchConfirm: TextView
    private lateinit var shelfRecycler: RecyclerView
    private lateinit var shelfAdapter: CuratedShelfAdapter
    private var activeCuratedShelf: CuratedShelf? = null
    private lateinit var secondaryFilterScroll: View
    private lateinit var secondaryFilterGroup: android.widget.LinearLayout
    private var activeShelfAllSubjects: List<BangumiSubject> = emptyList()
    private var activeCuratedFilterId: String = "all"

    private var selectedMediaType: MediaType = MediaType.BOOK
    private var existingBooks: List<Book> = emptyList()

    // v4.2.23 分页会话状态：会话令牌 + 是否还有下一页 + 是否正在加载
    private var sessionToken: Long = 0L
    private var hasMore: Boolean = true
    private var isLoadingPage: Boolean = false

    // v4.2.24 批量多选：选中条目集合（键 = "来源:id"，源隔离防跨源误判）
    private val selectedKeys = LinkedHashSet<String>()
    private var selectionMode = false

    private val mediaChips = mutableListOf<Pair<TextView, MediaType>>()
    private val searchHandler = Handler(Looper.getMainLooper())
    private val searchRunnable = Runnable { performSearch() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_discover)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.discoverRoot)) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        databaseHelper = BookDatabaseHelper.getInstance(this)
        selectedMediaType = MediaType.fromDatabaseValue(
            intent.getStringExtra(EXTRA_MEDIA_TYPE),
        )

        FloatingBack.install(this, lightInDayMode = true)

        searchInput = findViewById(R.id.discoverSearchInput)
        searchButton = findViewById(R.id.discoverSearchButton)
        loadingView = findViewById(R.id.discoverLoading)
        emptyContainer = findViewById(R.id.discoverEmptyContainer)
        emptyView = findViewById(R.id.discoverEmpty)
        emptyOpenOpenLibrary = findViewById(R.id.discoverEmptyOpenOpenLibrary)
        gridView = findViewById(R.id.discoverGrid)
        modeTitle = findViewById(R.id.discoverModeTitle)
        sourceNote = findViewById(R.id.discoverSourceNote)
        swipeRefresh = findViewById(R.id.discoverSwipe)
        clearSearchButton = findViewById(R.id.discoverClearSearch)
        batchButton = findViewById(R.id.discoverBatchButton)
        batchBar = findViewById(R.id.discoverBatchBar)
        batchConfirm = findViewById(R.id.discoverBatchConfirm)
        shelfRecycler = findViewById(R.id.discoverShelfRecycler)
        secondaryFilterScroll = findViewById(R.id.discoverSecondaryFilterScroll)
        secondaryFilterGroup = findViewById(R.id.discoverSecondaryFilterGroup)

        // v4.2.15 下拉刷新：强制跳过缓存联网更新；顶部内容可见时才允许触发
        swipeRefresh.setOnRefreshListener {
            val shelf = activeCuratedShelf
            if (shelf != null) {
                selectCuratedShelf(shelf)
            } else {
                performSearch(forceRefresh = true)
            }
        }
        var appBarVerticalOffset = 0
        val discoverAppBar = findViewById<com.google.android.material.appbar.AppBarLayout>(R.id.discoverAppBar)
        discoverAppBar.addOnOffsetChangedListener { _, verticalOffset ->
            appBarVerticalOffset = verticalOffset
        }
        swipeRefresh.setOnChildScrollUpCallback { _, _ ->
            appBarVerticalOffset != 0 || gridView.canScrollVertically(-1)
        }

        setupShelfBanner()
        setupMediaChips()

        adapter = SubjectAdapter(
            onItemClicked = { subject, position ->
                android.util.Log.d("DiscoverBatch", "click pos=$position sel=$selectionMode title=${subject.displayTitle}")
                if (selectionMode) {
                    // 批量模式：纯视觉快速勾选，不触发马达振动
                    toggleSelection(subject, position)
                } else {
                    HapticFeedbackEngine.cartridgeSnap(this)
                    openSubjectPreview(subject)
                }
            },
            onItemLongClicked = { subject, position ->
                android.util.Log.d("DiscoverBatch", "longclick pos=$position sel=$selectionMode owned=${isOwned(subject)} title=${subject.displayTitle}")
                // 长按进入批量模式并选中该条目（已收藏条目不可选，无马达振动）
                if (!selectionMode) enterSelectionMode()
                if (!isOwned(subject)) toggleSelection(subject, position)
                true
            },
            onQuickAdd = { subject -> quickAddSubject(subject) },
        )
        val gridLayoutManager = GridLayoutManager(this, 2)
        // 页脚（加载中/没有更多）横跨双列
        gridLayoutManager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int =
                if (adapter.isFooterPosition(position)) gridLayoutManager.spanCount else 1
        }
        gridView.layoutManager = gridLayoutManager
        gridView.adapter = adapter

        // v4.2.23 无限滚动：接近底部自动加载下一页
        gridView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0) return
                val layoutManager = recyclerView.layoutManager as? GridLayoutManager ?: return
                val lastVisible = layoutManager.findLastVisibleItemPosition()
                if (lastVisible >= layoutManager.itemCount - 6) loadNextPage()
            }
        })

        searchButton.setOnClickListener {
            HapticFeedbackEngine.lightClick(this)
            performSearch()
        }
        searchInput.setOnEditorActionListener { _, _, _ ->
            performSearch()
            true
        }
        // v4.2.15：输入防抖自动搜索（500ms），不必每次都点按钮
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchHandler.removeCallbacks(searchRunnable)
                searchHandler.postDelayed(searchRunnable, SEARCH_DEBOUNCE_MS)
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        // 清空输入立刻回到热门榜单
        findViewById<View>(R.id.discoverClearSearch).setOnClickListener {
            searchInput.setText("")
            HapticFeedbackEngine.lightClick(this)
            performSearch()
        }
        emptyView.setOnClickListener {
            HapticFeedbackEngine.lightClick(this)
            performSearch(forceRefresh = true)
        }
        findViewById<View>(R.id.discoverEmptyOpenDouban).setOnClickListener {
            HapticFeedbackEngine.lightClick(this)
            val kw = searchInput.text?.toString()?.trim().orEmpty()
            ExternalSearchLinks.openUrl(
                this,
                ExternalSearchLinks.buildSearchUrl(ExternalSearchLinks.Site.DOUBAN, kw, selectedMediaType),
            )
        }
        findViewById<View>(R.id.discoverEmptyOpenBangumi).setOnClickListener {
            HapticFeedbackEngine.lightClick(this)
            val kw = searchInput.text?.toString()?.trim().orEmpty()
            ExternalSearchLinks.openUrl(
                this,
                ExternalSearchLinks.buildSearchUrl(ExternalSearchLinks.Site.BANGUMI, kw, selectedMediaType),
            )
        }
        emptyOpenOpenLibrary.setOnClickListener {
            HapticFeedbackEngine.lightClick(this)
            val kw = searchInput.text?.toString()?.trim().orEmpty()
            ExternalSearchLinks.openUrl(
                this,
                ExternalSearchLinks.buildSearchUrl(ExternalSearchLinks.Site.OPEN_LIBRARY, kw, selectedMediaType),
            )
        }

        // v4.2.24 批量纪念：入口 / 全选 / 取消 / 确认（批量操作完全静音无震动）
        batchButton.setOnClickListener {
            enterSelectionMode()
        }
        findViewById<View>(R.id.discoverBatchSelectAll)?.setOnClickListener {
            toggleSelectAll()
        }
        findViewById<View>(R.id.discoverBatchCancel).setOnClickListener {
            exitSelectionMode()
        }
        batchConfirm.setOnClickListener { confirmBatch() }

        // 批量模式下返回键先退出选择，而不是直接离开页面
        onBackPressedDispatcher.addCallback(this) {
            if (selectionMode) {
                exitSelectionMode()
            } else {
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        }

        refreshExistingBooks()
        val defaultShelf = CuratedShelfRepository.getShelves().find { it.mediaType == selectedMediaType }
        if (defaultShelf != null) {
            selectCuratedShelf(defaultShelf)
        } else {
            performSearch()
        }
    }

    override fun onDestroy() {
        searchHandler.removeCallbacks(searchRunnable)
        if (sessionToken != 0L) RankRepository.discardSession(sessionToken)
        super.onDestroy()
    }

    private fun setupShelfBanner() {
        val shelves = CuratedShelfRepository.getShelves()
        shelfAdapter = CuratedShelfAdapter(shelves) { shelf, isSelected ->
            HapticFeedbackEngine.lightClick(this)
            if (isSelected) {
                selectCuratedShelf(shelf)
            } else {
                activeCuratedShelf = null
                secondaryFilterScroll.visibility = View.GONE
                performSearch()
            }
        }
        shelfRecycler.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        shelfRecycler.adapter = shelfAdapter
    }

    private fun selectCuratedShelf(shelf: CuratedShelf) {
        activeCuratedShelf = shelf
        shelfAdapter.setSelectedShelf(shelf.id)

        // 联动同步更新分类 Tab 选中态（不触发重复网络搜索）
        if (selectedMediaType != shelf.mediaType) {
            selectedMediaType = shelf.mediaType
            updateMediaChips()
        }

        // 终止原有网络会话与游标
        if (sessionToken != 0L) {
            RankRepository.discardSession(sessionToken)
            sessionToken = 0L
        }
        hasMore = false
        isLoadingPage = false
        if (!searchInput.text.isNullOrEmpty()) {
            searchInput.setText("")
        }

        selectionMode = false
        selectedKeys.clear()
        batchBar.visibility = View.GONE
        batchButton.visibility = View.VISIBLE
        loadingView.visibility = View.GONE
        swipeRefresh.isRefreshing = false

        val subjects = CuratedShelfRepository.loadShelfSubjects(this, shelf)
        activeShelfAllSubjects = subjects
        activeCuratedFilterId = "all"
        setupSecondaryFilters(shelf, subjects)
        secondaryFilterScroll.visibility = View.VISIBLE
        applyCuratedFilter(shelf, subjects)
    }

    private fun setupSecondaryFilters(shelf: CuratedShelf, allSubjects: List<BangumiSubject>) {
        secondaryFilterGroup.removeAllViews()
        val filters = CuratedShelfRepository.getFiltersForShelf(shelf.id)
        val density = resources.displayMetrics.density
        val padH = (12 * density).toInt()
        val padV = (5 * density).toInt()
        val marginEnd = (8 * density).toInt()

        filters.forEach { filter ->
            val count = if (filter.id == "all") allSubjects.size else allSubjects.count(filter.predicate)
            val chip = TextView(this).apply {
                text = "${filter.label} ($count)"
                textSize = 11.5f
                setPadding(padH, padV, padH, padV)
                val lp = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    this.marginEnd = marginEnd
                }
                layoutParams = lp
                updateFilterChipStyle(this, filter.id == activeCuratedFilterId)
                setOnClickListener {
                    if (activeCuratedFilterId == filter.id) return@setOnClickListener
                    HapticFeedbackEngine.lightClick(this@DiscoverActivity)
                    activeCuratedFilterId = filter.id
                    refreshFilterChipsUI(filters)
                    applyCuratedFilter(shelf, allSubjects)
                }
            }
            secondaryFilterGroup.addView(chip)
        }
    }

    private fun refreshFilterChipsUI(filters: List<ShelfFilter>) {
        for (i in 0 until secondaryFilterGroup.childCount) {
            val view = secondaryFilterGroup.getChildAt(i) as? TextView ?: continue
            val filter = filters.getOrNull(i) ?: continue
            updateFilterChipStyle(view, filter.id == activeCuratedFilterId)
        }
    }

    private fun updateFilterChipStyle(chip: TextView, isSelected: Boolean) {
        if (isSelected) {
            chip.setBackgroundResource(R.drawable.bg_status_chip_selected)
            chip.setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(this, R.attr.rtAccentText))
            chip.paint.isFakeBoldText = true
        } else {
            chip.setBackgroundResource(R.drawable.bg_status_chip)
            chip.setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(this, R.attr.rtMuted))
            chip.paint.isFakeBoldText = false
        }
    }

    private fun applyCuratedFilter(shelf: CuratedShelf, allSubjects: List<BangumiSubject>) {
        val filters = CuratedShelfRepository.getFiltersForShelf(shelf.id)
        val activeFilter = filters.find { it.id == activeCuratedFilterId } ?: filters.first()
        val filtered = if (activeFilter.id == "all") allSubjects else allSubjects.filter(activeFilter.predicate)

        if (filtered.isEmpty()) {
            emptyContainer.visibility = View.VISIBLE
            emptyOpenOpenLibrary.visibility = if (selectedMediaType == MediaType.BOOK) View.VISIBLE else View.GONE
            gridView.visibility = View.GONE
            emptyView.text = "该分类下暂无作品"
            adapter.submitList(emptyList())
        } else {
            emptyContainer.visibility = View.GONE
            gridView.visibility = View.VISIBLE
            adapter.submitList(filtered)
            adapter.setFooterState(FOOTER_END)
            gridView.scrollToPosition(0)
        }

        modeTitle.text = if (activeFilter.id == "all") {
            "${shelf.title} (${allSubjects.size}部)"
        } else {
            "${activeFilter.label} (${filtered.size}/${allSubjects.size}部)"
        }
        sourceNote.text = "离线精选"
    }

    private fun setupMediaChips() {
        mediaChips += listOf(
            findViewById<TextView>(R.id.discoverMediaTypeBook) to MediaType.BOOK,
            findViewById<TextView>(R.id.discoverMediaTypeAnime) to MediaType.ANIME,
            findViewById<TextView>(R.id.discoverMediaTypeMovie) to MediaType.MOVIE,
            findViewById<TextView>(R.id.discoverMediaTypeGame) to MediaType.GAME,
            findViewById<TextView>(R.id.discoverMediaTypeMusic) to MediaType.MUSIC,
        )
        mediaChips.forEach { (chip, media) ->
            chip.setOnClickListener {
                if (selectedMediaType == media && activeCuratedShelf == null) return@setOnClickListener
                selectedMediaType = media
                if (activeCuratedShelf != null) {
                    activeCuratedShelf = null
                    shelfAdapter.setSelectedShelf(null)
                    secondaryFilterScroll.visibility = View.GONE
                }
                HapticFeedbackEngine.lightClick(this)
                updateMediaChips()
                performSearch()
            }
        }
        updateMediaChips()
    }

    private fun updateMediaChips() {
        mediaChips.forEach { (chip, media) ->
            val isSelected = media == selectedMediaType
            chip.setBackgroundResource(
                if (isSelected) R.drawable.bg_status_chip_selected else android.R.color.transparent,
            )
            chip.setTextColor(
                com.example.readtrace.util.ThemeHelper.resolveColor(this, if (isSelected) R.attr.rtAccentText else R.attr.rtInk),
            )
            chip.paint.isFakeBoldText = isSelected
        }
    }

    private fun performSearch(forceRefresh: Boolean = false) {
        val keyword = searchInput.text?.toString()?.trim().orEmpty()
        if (keyword.isNotEmpty() && activeCuratedShelf != null) {
            activeCuratedShelf = null
            shelfAdapter.setSelectedShelf(null)
            secondaryFilterScroll.visibility = View.GONE
        }
        if (activeCuratedShelf == null) {
            secondaryFilterScroll.visibility = View.GONE
        }
        // v4.2.24：切分类/新搜索时重置批量选择态，防止跨会话残留选中
        selectionMode = false
        selectedKeys.clear()
        batchBar.visibility = View.GONE
        batchButton.visibility = View.VISIBLE
        loadingView.visibility = View.VISIBLE
        emptyContainer.visibility = View.GONE
        gridView.visibility = View.GONE
        modeTitle.text = if (keyword.isEmpty()) {
            getString(R.string.discover_mode_rank) + " · " + selectedMediaType.displayName
        } else {
            getString(R.string.discover_mode_search, keyword)
        }
        clearSearchButton.visibility = if (keyword.isEmpty()) View.GONE else View.VISIBLE
        // v4.2.23：重置分页会话（旧会话作废，防陈旧回调串扰），从第 0 页重新加载
        if (sessionToken != 0L) RankRepository.discardSession(sessionToken)
        sessionToken = RankRepository.startSession(selectedMediaType, keyword)
        hasMore = true
        adapter.submitList(emptyList())
        loadNextPage(forceRefresh)
    }

    /** 加载会话下一页：无限滚动、下拉刷新与首次进入共用此入口 */
    private fun loadNextPage(forceRefresh: Boolean = false) {
        if (activeCuratedShelf != null) return
        if (isLoadingPage || !hasMore) return
        isLoadingPage = true
        if (adapter.itemDataCount() > 0) {
            adapter.setFooterState(FOOTER_LOADING)
        }
        RankRepository.loadPage(this, sessionToken, forceRefresh) { result ->
            isLoadingPage = false
            swipeRefresh.isRefreshing = false
            loadingView.visibility = View.GONE
            if (result == null || result.items.isEmpty()) {
                hasMore = false
                if (adapter.itemDataCount() == 0) {
                    emptyContainer.visibility = View.VISIBLE
                    emptyOpenOpenLibrary.visibility = if (selectedMediaType == MediaType.BOOK) View.VISIBLE else View.GONE
                    gridView.visibility = View.GONE
                    // 交互优化：区分「网络失败」与「确实没有数据」
                    emptyView.text = if (result == null) {
                        getString(R.string.discover_empty_network_error)
                    } else {
                        getString(R.string.discover_empty)
                    }
                    sourceNote.text = getString(R.string.discover_source_note)
                } else {
                    adapter.setFooterState(FOOTER_END)
                }
                updateModeTitle()
                return@loadPage
            }
            sourceNote.text = result.sourceNote.ifEmpty { getString(R.string.discover_source_note) }
            adapter.appendItems(result.items)
            hasMore = result.hasMore
            adapter.setFooterState(if (hasMore) FOOTER_NONE else FOOTER_END)
            emptyContainer.visibility = View.GONE
            gridView.visibility = View.VISIBLE
            updateModeTitle()
        }
    }

    private fun updateModeTitle() {
        val keyword = searchInput.text?.toString()?.trim().orEmpty()
        modeTitle.text = buildString {
            append(
                if (keyword.isEmpty()) {
                    // 榜单模式带当前分类名，如「🔥 热门榜单 · 番剧」
                    getString(R.string.discover_mode_rank) + " · " + selectedMediaType.displayName
                } else {
                    getString(R.string.discover_mode_search, keyword)
                },
            )
            val count = adapter.itemDataCount()
            if (count > 0) append(" · 已加载 $count 部")
        }
    }

    private fun refreshExistingBooks() {
        existingBooks = databaseHelper.getBooksForList()
    }

    /** 第一层精确 + 第二层模糊的组合判定，供列表角标使用 */
    private fun isOwned(subject: BangumiSubject): Boolean {
        if (existingBooks.any { it.sourceType == subject.source && it.sourceId == subject.id.toString() }) {
            return true
        }
        return existingBooks.any {
            it.mediaType == selectedMediaType &&
                it.title.equals(subject.displayTitle.trim(), ignoreCase = true)
        }
    }

    /** 选中键：来源:id（不同源 id 体系互相独立，必须带源隔离） */
    private fun keyOf(subject: BangumiSubject): String = "${subject.source}:${subject.id}"

    // ---------------------------------------------------------------- v4.2.24 批量多选

    private fun enterSelectionMode() {
        if (selectionMode) return
        selectionMode = true
        batchBar.visibility = View.VISIBLE
        batchButton.visibility = View.GONE
        updateBatchBar()
        adapter.notifyItemRangeChanged(0, adapter.itemDataCount())
    }

    private fun exitSelectionMode() {
        selectionMode = false
        selectedKeys.clear()
        batchBar.visibility = View.GONE
        batchButton.visibility = View.VISIBLE
        adapter.notifyItemRangeChanged(0, adapter.itemDataCount())
    }

    private fun toggleSelection(subject: BangumiSubject, position: Int) {
        if (isOwned(subject)) {
            android.util.Log.d("DiscoverBatch", "toggle skip owned: ${subject.displayTitle}")
            return
        }
        val key = keyOf(subject)
        if (!selectedKeys.remove(key)) selectedKeys.add(key)
        android.util.Log.d("DiscoverBatch", "toggle $key size=${selectedKeys.size}")
        updateBatchBar()
        adapter.notifyItemChanged(position)
    }

    private fun toggleSelectAll() {
        val currentItems = adapter.itemsSnapshot()
        val selectable = currentItems.filter { !isOwned(it) }
        if (selectable.isEmpty()) return
        val allSelected = selectable.all { keyOf(it) in selectedKeys }
        if (allSelected) {
            selectedKeys.clear()
        } else {
            selectable.forEach { selectedKeys.add(keyOf(it)) }
        }
        updateBatchBar()
        adapter.notifyItemRangeChanged(0, adapter.itemDataCount())
    }

    private fun updateBatchBar() {
        val count = selectedKeys.size
        batchConfirm.text = getString(R.string.discover_batch_confirm, count)
        batchConfirm.isEnabled = count > 0 && !isBatchSubmitting
        batchConfirm.alpha = if (count > 0 && !isBatchSubmitting) 1f else 0.5f

        val currentItems = adapter.itemsSnapshot()
        val selectable = currentItems.filter { !isOwned(it) }
        val allSelected = selectable.isNotEmpty() && selectable.all { keyOf(it) in selectedKeys }
        findViewById<TextView>(R.id.discoverBatchSelectAll)?.text = if (allSelected) "全清" else "全选"
    }

    /** 批量确认：一键极速建库引导与进度沉淀 (P39 Phase 4) */
    private var isBatchSubmitting = false

    private fun confirmBatch() {
        if (selectedKeys.isEmpty() || isBatchSubmitting) return
        isBatchSubmitting = true
        batchConfirm.isEnabled = false
        batchConfirm.alpha = 0.5f
        batchConfirm.text = "正在入库…"

        val selectedSnapshot = HashSet(selectedKeys)
        val candidateSubjects = adapter.itemsSnapshot().filter { keyOf(it) in selectedSnapshot }

        // 调起极速建库弹窗
        val dialog = android.app.Dialog(this).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            setContentView(R.layout.dialog_fast_library_onboarding)
            setCancelable(false)
            setCanceledOnTouchOutside(false)
            window?.apply {
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
                setLayout((resources.displayMetrics.widthPixels * 0.90f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
                setGravity(android.view.Gravity.CENTER)
            }
        }

        val layoutProgress = dialog.findViewById<View>(R.id.layoutImportProgress)
        val layoutSuccess = dialog.findViewById<View>(R.id.layoutImportSuccess)
        val progressBar = dialog.findViewById<android.widget.ProgressBar>(R.id.importProgressBar)
        val progressCount = dialog.findViewById<TextView>(R.id.importProgressCount)
        val progressCurrentTitle = dialog.findViewById<TextView>(R.id.importProgressCurrentTitle)

        progressBar.max = candidateSubjects.size
        progressBar.progress = 0
        progressCount.text = "已处理 0 / ${candidateSubjects.size} 部"
        progressCurrentTitle.text = "正在分析作品骨架与来源…"

        dialog.show()

        lifecycleScope.launch(Dispatchers.IO) {
            // 1. 按 source 分组进行单批批量 SQL 查重（含已删除作品，防回收站复活）
            val sourceGroups = candidateSubjects.groupBy { it.source }
            val existingSourceIdsMap = mutableMapOf<String, Set<String>>()
            for ((source, list) in sourceGroups) {
                existingSourceIdsMap[source] = databaseHelper.findExistingSourceIds(source, list.map { it.id.toString() })
            }

            // 2. 内存比对与 Book 模型构建
            val toInsert = mutableListOf<Book>()
            val insertedTitles = mutableSetOf<String>()
            var skipped = 0

            candidateSubjects.forEachIndexed { index, subject ->
                val title = subject.displayTitle.trim()
                val sourceAlreadyOwned = existingSourceIdsMap[subject.source]?.contains(subject.id.toString()) == true
                val titleOwned = existingBooks.any { it.mediaType == selectedMediaType && it.title.equals(title, ignoreCase = true) }
                val batchDuplicate = insertedTitles.any { it.equals(title, ignoreCase = true) }

                if (sourceAlreadyOwned || titleOwned || batchDuplicate) {
                    skipped++
                } else {
                    toInsert += buildImportedBook(subject, BookStatus.FINISHED)
                    insertedTitles += title
                }

                // 适当微延迟与平滑进度刷新（给予用户流式索引的科技韵律感）
                if (candidateSubjects.size <= 30) {
                    kotlinx.coroutines.delay(12)
                } else if (index % 4 == 0) {
                    kotlinx.coroutines.delay(8)
                }

                withContext(Dispatchers.Main) {
                    progressBar.progress = index + 1
                    progressCount.text = "已处理 ${index + 1} / ${candidateSubjects.size} 部"
                    progressCurrentTitle.text = "正在索引《$title》…"
                }
            }

            // 3. 预编译单事务批量入库
            withContext(Dispatchers.Main) {
                progressCurrentTitle.text = "正在写入本地 SQLite 藏库…"
            }
            if (toInsert.isNotEmpty()) {
                databaseHelper.insertBooksBatch(toInsert)
            }

            // 统计聚合指标
            val importedCount = toInsert.size
            val avgRating = toInsert.mapNotNull { it.remoteRating }.takeIf { it.isNotEmpty() }?.average() ?: 8.6
            val topTags = toInsert.flatMap { it.tags }
                .groupBy { it }
                .mapValues { it.value.size }
                .entries
                .sortedByDescending { it.value }
                .take(4)
                .map { it.key }
                .joinToString(" · ")
                .ifBlank { selectedMediaType.displayName }

            // 4. 回到主线程展示建库完成成果卡片
            withContext(Dispatchers.Main) {
                refreshExistingBooks()
                isBatchSubmitting = false
                dialog.setCancelable(true)
                dialog.setCanceledOnTouchOutside(true)

                // 切换到完成阶段并伴随微光进入动画
                layoutProgress.visibility = View.GONE
                layoutSuccess.visibility = View.VISIBLE
                layoutSuccess.alpha = 0f
                layoutSuccess.translationY = 24f
                layoutSuccess.animate().alpha(1f).translationY(0f)
                    .setDuration(MotionTokens.Duration.EMPHASIS)
                    .setInterpolator(MotionTokens.Easing.ENTER)
                    .start()

                HapticFeedbackEngine.stampImpact(this@DiscoverActivity)

                dialog.findViewById<TextView>(R.id.importSuccessSubtitle).text =
                    "已成功收录 $importedCount 部作品 · 跳过已拥有 $skipped 部"
                dialog.findViewById<TextView>(R.id.importStatRating).text =
                    String.format(java.util.Locale.getDefault(), "%.1f / 10.0", avgRating)
                dialog.findViewById<TextView>(R.id.importStatMediaType).text =
                    "${selectedMediaType.displayName} ($importedCount 部)"
                dialog.findViewById<TextView>(R.id.importStatTags).text = topTags

                dialog.findViewById<View>(R.id.btnGoToLibrary).setOnClickListener {
                    dialog.dismiss()
                    exitSelectionMode()
                    val intent = Intent(this@DiscoverActivity, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        putExtra(MainActivity.EXTRA_TAB_INDEX, MainActivity.TAB_LIBRARY)
                    }
                    startActivity(intent)
                    finish()
                }

                dialog.findViewById<View>(R.id.btnStayInDiscover).setOnClickListener {
                    dialog.dismiss()
                    exitSelectionMode()
                }

                dialog.setOnDismissListener {
                    exitSelectionMode()
                }
            }
        }
    }

    /** 卡片「＋」快捷添加：免弹窗直接纪念为已看 */
    private fun quickAddSubject(subject: BangumiSubject) {
        if (isOwned(subject) || selectionMode) return
        HapticFeedbackEngine.stampImpact(this)
        insertImportedSubject(subject, BookStatus.FINISHED)
        Toast.makeText(this, R.string.discover_import_success, Toast.LENGTH_SHORT).show()
    }

    /** 预览弹窗简介来源标注：与条目实际来源一致（多源后不再一律写 Bangumi） */
    private fun previewSourceLabel(source: String?): String = when (source) {
        "bangumi" -> getString(R.string.discover_summary_source_bangumi)
        DoubanClient.SOURCE_DOUBAN -> getString(R.string.discover_summary_source_douban)
        SteamClient.SOURCE_STEAM -> getString(R.string.discover_summary_source_steam)
        NeteaseClient.SOURCE_NETEASE -> getString(R.string.discover_summary_source_netease)
        OpenLibraryClient.SOURCE_OPENLIBRARY -> getString(R.string.discover_summary_source_openlibrary)
        else -> getString(R.string.discover_summary_source_generic)
    }

    private fun openSubjectPreview(subject: BangumiSubject) {
        val dialog = BottomSheetDialog(this, R.style.Theme_ReadTrace_BottomSheetDialog)
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_subject_preview, null)
        dialog.setContentView(view)

        val cover = view.findViewById<ImageView>(R.id.previewCover)
        val coverPlaceholder = view.findViewById<FrameLayout>(R.id.previewCoverPlaceholder)
        val titleView = view.findViewById<TextView>(R.id.previewTitle)
        val originalView = view.findViewById<TextView>(R.id.previewOriginalName)
        val metaView = view.findViewById<TextView>(R.id.previewMeta)
        val summaryView = view.findViewById<TextView>(R.id.previewSummary)
        val duplicateHint = view.findViewById<TextView>(R.id.previewDuplicateHint)
        val addButton = view.findViewById<TextView>(R.id.previewAddButton)

        titleView.text = subject.displayTitle
        originalView.text = if (subject.displayTitle != subject.name) subject.name else ""
        val ratingLabel = when (subject.source) {
            "bangumi" -> "Bangumi 评分"
            DoubanClient.SOURCE_DOUBAN -> "豆瓣评分"
            else -> "全站评分"
        }
        metaView.text = buildString {
            subject.ratingScore?.let { append("★ $ratingLabel ${String.format(java.util.Locale.US, "%.1f", it)}") }
            subject.date?.takeIf { it.isNotBlank() }?.let {
                if (isNotEmpty()) append(" · ")
                append(it)
            }
        }.ifEmpty { null } ?: getString(R.string.discover_no_meta)
        summaryView.text = subject.summary ?: getString(R.string.discover_summary_loading)
        view.findViewById<TextView>(R.id.previewSourceNote).text = previewSourceLabel(subject.source)
        view.findViewById<View>(R.id.previewOpenDouban).setOnClickListener {
            HapticFeedbackEngine.lightClick(this)
            ExternalSearchLinks.openUrl(
                this,
                ExternalSearchLinks.buildSubjectUrl(
                    ExternalSearchLinks.Site.DOUBAN,
                    subject.displayTitle,
                    selectedMediaType,
                    subject.source,
                    subject.id.toString(),
                ),
            )
        }
        view.findViewById<View>(R.id.previewOpenBangumi).setOnClickListener {
            HapticFeedbackEngine.lightClick(this)
            ExternalSearchLinks.openUrl(
                this,
                ExternalSearchLinks.buildSubjectUrl(
                    ExternalSearchLinks.Site.BANGUMI,
                    subject.displayTitle,
                    selectedMediaType,
                    subject.source,
                    subject.id.toString(),
                ),
            )
        }
        if (selectedMediaType == MediaType.BOOK) {
            view.findViewById<View>(R.id.previewOpenLibraryDot).visibility = View.VISIBLE
            view.findViewById<View>(R.id.previewOpenLibrary).apply {
                visibility = View.VISIBLE
                setOnClickListener {
                    HapticFeedbackEngine.lightClick(this@DiscoverActivity)
                    ExternalSearchLinks.openUrl(
                        this@DiscoverActivity,
                        ExternalSearchLinks.buildSearchUrl(
                            ExternalSearchLinks.Site.OPEN_LIBRARY,
                            subject.displayTitle,
                            selectedMediaType,
                        ),
                    )
                }
            }
        }
        subject.tags.take(3).let { tags ->
            if (tags.isNotEmpty()) {
                metaView.text = "${metaView.text} · ${tags.joinToString(" / ")}"
            }
        }

        // 详情增强：按条目真实来源分派（修复此前非游戏/音乐一律拿 Bangumi ID 问豆瓣的错位缺陷）
        var enrichedCreator: String? = null
        var enrichedSummary: String? = null
        val fetchDetail: (BangumiSubject?) -> Unit = { detail ->
            if (detail != null && dialog.isShowing) {
                enrichedCreator = detail.creator
                enrichedSummary = detail.summary
                detail.creator?.let { creator ->
                    metaView.text = "${metaView.text}\n${selectedMediaType.creatorLabel}：$creator"
                }
                detail.summary?.takeIf { it.isNotBlank() }?.let { full ->
                    summaryView.text = full
                }
            }
        }
        when (subject.source) {
            "bangumi" -> BangumiApiClient.getSubjectDetail(subject.id, onResult = fetchDetail)
            DoubanClient.SOURCE_DOUBAN -> DoubanClient.getSubjectDetail(subject, selectedMediaType, onResult = fetchDetail)
            SteamClient.SOURCE_STEAM -> SteamClient.getSubjectDetail(subject, onResult = fetchDetail)
            NeteaseClient.SOURCE_NETEASE -> NeteaseClient.getSubjectDetail(subject, onResult = fetchDetail)
            else -> {
                if (subject.summary.isNullOrBlank()) {
                    summaryView.text = "暂无简介，可点击上方「在豆瓣 / Bangumi 查看」或稍后在详情页补全"
                }
            }
        }

        // 在线封面直接走既有加载链路（内存 LRU + 磁盘缓存 + 占位图兜底）
        subject.coverUrl?.let {
            CoverImageHelper.loadCover(cover, it, coverPlaceholder)
            coverPlaceholder.findViewById<TextView>(R.id.previewCoverPlaceholderEmoji)
                .text = selectedMediaType.emoji
        } ?: run {
            cover.visibility = View.GONE
            coverPlaceholder.visibility = View.VISIBLE
            coverPlaceholder.findViewById<TextView>(R.id.previewCoverPlaceholderEmoji)
                .text = selectedMediaType.emoji
            // v4.2.23 封面补全：封面缺失（豆瓣风控/字段缺失）时用标题走 Bangumi 官方接口搜一次，
            // 请求量随用户打开预览的行为自然受限，不做批量补抓
            BangumiApiClient.searchSubjects(this, subject.displayTitle, selectedMediaType) { matches, _ ->
                if (!dialog.isShowing) return@searchSubjects
                val best = matches?.firstOrNull { it.coverUrl != null }
                if (best != null) {
                    cover.visibility = View.VISIBLE
                    coverPlaceholder.visibility = View.GONE
                    CoverImageHelper.loadCover(cover, best.coverUrl, coverPlaceholder)
                    if (enrichedSummary == null) {
                        best.summary?.takeIf { it.isNotBlank() }?.let {
                            enrichedSummary = it
                            summaryView.text = it
                        }
                    }
                }
            }
        }

        // 状态选择：添加时必选（默认想读）
        val statusChips = listOf(
            view.findViewById<TextView>(R.id.previewStatusWishlist) to BookStatus.WISHLIST,
            view.findViewById<TextView>(R.id.previewStatusReading) to BookStatus.READING,
            view.findViewById<TextView>(R.id.previewStatusFinished) to BookStatus.FINISHED,
            view.findViewById<TextView>(R.id.previewStatusPaused) to BookStatus.PAUSED,
            view.findViewById<TextView>(R.id.previewStatusDropped) to BookStatus.DROPPED,
        )
        var selectedStatus = BookStatus.WISHLIST
        statusChips.forEach { (chip, status) ->
            chip.text = selectedMediaType.getStatusLabel(status)
            chip.setOnClickListener {
                selectedStatus = status
                HapticFeedbackEngine.lightClick(this)
                statusChips.forEach { (c, s) ->
                    val isSelected = s == selectedStatus
                    c.setBackgroundResource(
                        if (isSelected) R.drawable.bg_status_chip_selected else android.R.color.transparent,
                    )
                    c.setTextColor(
                        com.example.readtrace.util.ThemeHelper.resolveColor(this, if (isSelected) R.attr.rtAccentText else R.attr.rtInk),
                    )
                }
            }
        }

        // 双层查重决定按钮与提示形态
        val exactMatch = existingBooks.firstOrNull {
            it.sourceType == subject.source && it.sourceId == subject.id.toString()
        }
        if (exactMatch != null) {
            addButton.text = getString(R.string.discover_already_owned)
            addButton.isEnabled = false
            addButton.alpha = 0.5f
        } else {
            val fuzzy = databaseHelper.findBooksByTitleLike(subject.displayTitle, selectedMediaType)
                .filter { it.id != exactMatch?.id }
            if (fuzzy.isNotEmpty()) {
                duplicateHint.visibility = View.VISIBLE
                duplicateHint.text = getString(
                    R.string.discover_duplicate_hint,
                    fuzzy.first().title,
                )
            }
        }

        addButton.setOnClickListener {
            if (!addButton.isEnabled) return@setOnClickListener
            HapticFeedbackEngine.stampImpact(this)
            // 详情增强优先：拉到 infobox 创作者与完整简介则覆盖搜索结果里的占位值
            val enriched = subject.copy(
                creator = enrichedCreator ?: subject.creator,
                summary = enrichedSummary ?: subject.summary,
            )
            insertImportedSubject(enriched, selectedStatus)
            Toast.makeText(this, R.string.discover_import_success, Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }

        dialog.show()
    }

    /** 落库：只填客观骨架字段，个人字段全部留白（导入的是骨架，纪念才是灵魂） */
    private fun insertImportedSubject(subject: BangumiSubject, status: BookStatus) {
        databaseHelper.insertBook(buildImportedBook(subject, status))
        refreshExistingBooks()
        // 列表角标即时刷新
        adapter.notifyItemRangeChanged(0, adapter.itemDataCount())
    }

    /** 导入条目 → 藏库 Book 的骨架构造（单条添加与批量纪念共用） */
    private fun buildImportedBook(subject: BangumiSubject, status: BookStatus): Book = Book(
        title = subject.displayTitle.trim(),
        author = subject.creator,
        coverUrl = subject.coverUrl, // 纯在线源：直接存源站 CDN 地址
        category = subject.date,
        status = status,
        mediaType = selectedMediaType,
        tags = subject.tags.take(3),
        sourceType = subject.source,
        sourceId = subject.id.toString(),
        remoteRating = subject.ratingScore,
        description = subject.summary,
        startDate = if (status == BookStatus.READING || status == BookStatus.FINISHED) {
            LocalDate.now().toString()
        } else {
            null
        },
        finishDate = if (status == BookStatus.FINISHED) LocalDate.now().toString() else null,
    )

    // ---------------------------------------------------------------- 列表适配器

    private inner class SubjectAdapter(
        private val onItemClicked: (BangumiSubject, Int) -> Unit,
        private val onItemLongClicked: (BangumiSubject, Int) -> Boolean,
        private val onQuickAdd: (BangumiSubject) -> Unit,
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        private val items = mutableListOf<BangumiSubject>()
        private var footerState = FOOTER_NONE

        /** 批量纪念遍历时取快照，避免遍历中列表被改动 */
        fun itemsSnapshot(): List<BangumiSubject> = items.toList()

        fun submitList(newItems: List<BangumiSubject>) {
            val oldItems = items.toList()
            if (footerState != FOOTER_NONE) {
                footerState = FOOTER_NONE
                notifyItemRemoved(oldItems.size)
            }
            val diff = androidx.recyclerview.widget.DiffUtil.calculateDiff(
                object : androidx.recyclerview.widget.DiffUtil.Callback() {
                    override fun getOldListSize(): Int = oldItems.size
                    override fun getNewListSize(): Int = newItems.size
                    override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                        keyOf(oldItems[oldItemPosition]) == keyOf(newItems[newItemPosition])
                    override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                        oldItems[oldItemPosition] == newItems[newItemPosition]
                },
            )
            items.clear()
            items.addAll(newItems)
            diff.dispatchUpdatesTo(this)
        }

        /** v4.2.23 分页追加：只在尾部插入新条目，不重建整表 */
        fun appendItems(newItems: List<BangumiSubject>) {
            if (newItems.isEmpty()) return
            val insertStart = items.size
            items.addAll(newItems)
            notifyItemRangeInserted(insertStart, newItems.size)
        }

        /** 页脚态切换：NONE=无页脚，LOADING=加载中，END=没有更多 */
        fun setFooterState(state: Int) {
            if (footerState == state) return
            val hadFooter = footerState != FOOTER_NONE
            val willHaveFooter = state != FOOTER_NONE
            footerState = state
            when {
                !hadFooter && willHaveFooter -> notifyItemInserted(items.size)
                hadFooter && !willHaveFooter -> notifyItemRemoved(items.size)
                hadFooter && willHaveFooter -> notifyItemChanged(items.size)
            }
        }

        fun itemDataCount(): Int = items.size

        fun isFooterPosition(position: Int): Boolean =
            footerState != FOOTER_NONE && position == items.size

        override fun getItemViewType(position: Int): Int =
            if (isFooterPosition(position)) VIEW_TYPE_FOOTER else VIEW_TYPE_ITEM

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            if (viewType == VIEW_TYPE_FOOTER) {
                val footerView = TextView(parent.context).apply {
                    layoutParams = RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    gravity = android.view.Gravity.CENTER
                    textSize = 12f
                    val verticalPad = (20 * parent.context.resources.displayMetrics.density).toInt()
                    setPadding(0, verticalPad, 0, verticalPad)
                    setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(parent.context, R.attr.rtMuted))
                }
                return FooterViewHolder(footerView)
            }
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_discover_subject, parent, false)
            return SubjectViewHolder(view)
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (holder) {
                is FooterViewHolder -> holder.bind(footerState, items.size)
                is SubjectViewHolder -> holder.bind(items[position])
            }
        }

        override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
            super.onViewRecycled(holder)
            if (holder is SubjectViewHolder) {
                holder.stopShimmer()
            }
        }

        override fun getItemCount(): Int = items.size + if (footerState != FOOTER_NONE) 1 else 0

        private inner class FooterViewHolder(private val textView: TextView) : RecyclerView.ViewHolder(textView) {
            fun bind(state: Int, loadedCount: Int) {
                textView.text = when (state) {
                    FOOTER_LOADING -> "正在加载更多作品…"
                    FOOTER_END -> "没有更多了 · 已加载 $loadedCount 部"
                    else -> ""
                }
            }
        }

        inner class SubjectViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            private val cover = itemView.findViewById<ImageView>(R.id.itemDiscoverCover)
            private val placeholder = itemView.findViewById<FrameLayout>(R.id.itemDiscoverPlaceholder)
            private val placeholderEmoji = itemView.findViewById<TextView>(R.id.itemDiscoverPlaceholderEmoji)
            private val shimmerOverlay = itemView.findViewById<View?>(R.id.itemDiscoverShimmerOverlay)
            private var shimmerAnimator: android.animation.ObjectAnimator? = null
            private val ratingView = itemView.findViewById<TextView>(R.id.itemDiscoverRating)
            private val ownedBadge = itemView.findViewById<TextView>(R.id.itemDiscoverOwnedBadge)
            private val titleView = itemView.findViewById<TextView>(R.id.itemDiscoverTitle)
            private val dateView = itemView.findViewById<TextView>(R.id.itemDiscoverDate)
            private val quickAdd = itemView.findViewById<TextView>(R.id.itemDiscoverQuickAdd)
            private val selectedRing = itemView.findViewById<TextView>(R.id.itemDiscoverSelectedRing)
            private val selectOverlay = itemView.findViewById<View>(R.id.itemDiscoverSelectOverlay)

            init {
                itemView.setOnClickListener {
                    val pos = bindingAdapterPosition
                    android.util.Log.d("DiscoverBatch", "holder click pos=$pos inItems=${pos in items.indices}")
                    if (pos in items.indices) onItemClicked(items[pos], pos)
                }
                itemView.setOnLongClickListener {
                    val pos = bindingAdapterPosition
                    android.util.Log.d("DiscoverBatch", "holder longclick pos=$pos")
                    if (pos in items.indices) onItemLongClicked(items[pos], pos) else false
                }
                quickAdd.setOnClickListener {
                    val pos = bindingAdapterPosition
                    if (pos in items.indices) onQuickAdd(items[pos])
                }
            }

            fun bind(subject: BangumiSubject) {
                titleView.text = subject.displayTitle
                dateView.text = subject.date ?: selectedMediaType.displayName
                subject.ratingScore?.let {
                    ratingView.text = "★ ${String.format(java.util.Locale.US, "%.1f", it)}"
                    ratingView.visibility = View.VISIBLE
                } ?: run { ratingView.visibility = View.GONE }
                placeholderEmoji.text = selectedMediaType.emoji
                startShimmer()
                CoverImageHelper.loadCover(cover, subject.coverUrl, placeholder)
                val owned = isOwned(subject)
                ownedBadge.visibility = if (owned) View.VISIBLE else View.GONE
                // 「＋」快捷添加：已收藏或批量选择模式下隐藏，避免与点选冲突
                quickAdd.visibility = if (!owned && !selectionMode) View.VISIBLE else View.GONE

                val isSelected = selectionMode && keyOf(subject) in selectedKeys
                selectOverlay?.visibility = if (isSelected) View.VISIBLE else View.GONE

                if (selectionMode && !owned) {
                    selectedRing.visibility = View.VISIBLE
                    if (isSelected) {
                        selectedRing.setBackgroundResource(R.drawable.bg_checkbox_selected)
                        selectedRing.text = "✓"
                    } else {
                        selectedRing.setBackgroundResource(R.drawable.bg_checkbox_unselected)
                        selectedRing.text = ""
                    }
                    itemView.alpha = 1.0f
                } else if (selectionMode && owned) {
                    selectedRing.visibility = View.GONE
                    itemView.alpha = 0.45f
                } else {
                    selectedRing.visibility = View.GONE
                    itemView.alpha = 1.0f
                }
            }

            private fun startShimmer() {
                shimmerOverlay?.let { view ->
                    view.visibility = View.VISIBLE
                    if (shimmerAnimator == null) {
                        shimmerAnimator = android.animation.ObjectAnimator.ofFloat(view, "alpha", 0.2f, 0.85f).apply {
                            duration = 700L
                            repeatMode = android.animation.ValueAnimator.REVERSE
                            repeatCount = android.animation.ValueAnimator.INFINITE
                        }
                    }
                    if (shimmerAnimator?.isRunning != true) {
                        shimmerAnimator?.start()
                    }
                }
            }

            fun stopShimmer() {
                shimmerAnimator?.cancel()
                shimmerOverlay?.visibility = View.GONE
            }
        }
    }

    companion object {
        private const val EXTRA_MEDIA_TYPE = "extra_media_type"
        private const val SEARCH_DEBOUNCE_MS = 500L
        private const val VIEW_TYPE_ITEM = 0
        private const val VIEW_TYPE_FOOTER = 1

        // 列表页脚三态
        const val FOOTER_NONE = 0
        const val FOOTER_LOADING = 1
        const val FOOTER_END = 2

        fun start(from: AppCompatActivity, mediaType: MediaType) {
            from.startActivity(
                Intent(from, DiscoverActivity::class.java)
                    .putExtra(EXTRA_MEDIA_TYPE, mediaType.databaseValue),
            )
        }
    }
}
