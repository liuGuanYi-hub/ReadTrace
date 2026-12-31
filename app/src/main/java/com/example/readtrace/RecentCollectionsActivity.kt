package com.example.readtrace

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.model.Book
import com.example.readtrace.model.MediaType
import com.example.readtrace.ui.common.runOnIo
import com.example.readtrace.util.CoverImageHelper
import com.example.readtrace.util.EditorialCoverJacketHelper
import com.example.readtrace.util.FloatingBack
import com.example.readtrace.util.RecentCollectionHelper
import com.example.readtrace.util.ThemeHelper
import com.example.readtrace.util.ViewAnimationHelper

/**
 * 近期收藏：按添加时间（`createdAt` 降序，`id` 降序兜底）分时段展示最近新收录的作品。
 */
class RecentCollectionsActivity : AppCompatActivity() {

    private lateinit var databaseHelper: BookDatabaseHelper
    private lateinit var subtitleText: TextView
    private lateinit var btnWindow7d: TextView
    private lateinit var btnWindow30d: TextView
    private lateinit var btnWindowAll: TextView
    private lateinit var filterContainer: LinearLayout
    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyView: TextView
    private lateinit var adapter: RecentAdapter

    private var allBooks: List<Book> = emptyList()
    private var selectedMedia: MediaType? = null
    private var selectedWindowDays: Int? = RecentCollectionHelper.DEFAULT_RECENT_DAYS

    private val filterOptions: List<Pair<String, MediaType?>> = listOf(
        "全部" to null,
        MediaType.BOOK.displayName to MediaType.BOOK,
        MediaType.ANIME.displayName to MediaType.ANIME,
        MediaType.MOVIE.displayName to MediaType.MOVIE,
        MediaType.GAME.displayName to MediaType.GAME,
        MediaType.MUSIC.displayName to MediaType.MUSIC,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        setContentView(R.layout.activity_recent_collections)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.recentRoot)) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        databaseHelper = BookDatabaseHelper.getInstance(this)
        subtitleText = findViewById(R.id.recentSubtitle)
        btnWindow7d = findViewById(R.id.btnWindow7d)
        btnWindow30d = findViewById(R.id.btnWindow30d)
        btnWindowAll = findViewById(R.id.btnWindowAll)
        filterContainer = findViewById(R.id.recentFilterContainer)
        recyclerView = findViewById(R.id.recentRecyclerView)
        emptyView = findViewById(R.id.recentEmptyView)

        btnWindow7d.setOnClickListener { selectWindow(7) }
        btnWindow30d.setOnClickListener { selectWindow(RecentCollectionHelper.DEFAULT_RECENT_DAYS) }
        btnWindowAll.setOnClickListener { selectWindow(null) }

        adapter = RecentAdapter { book ->
            startActivity(BookDetailActivity.createIntent(this, book.id))
        }
        recyclerView.layoutManager = LinearLayoutManager(this)
        recyclerView.adapter = adapter

        FloatingBack.install(this, lightInDayMode = true)
        updateWindowTabs()
        renderFilterChips()
    }

    private fun selectWindow(days: Int?) {
        selectedWindowDays = days
        updateWindowTabs()
        renderList()
    }

    private fun updateWindowTabs() {
        val onAccent = com.example.readtrace.util.ThemeHelper.resolveColor(this, R.attr.rtAccentText)
        val muted = com.example.readtrace.util.ThemeHelper.resolveColor(this, R.attr.rtMuted)
        listOf(
            btnWindow7d to 7,
            btnWindow30d to RecentCollectionHelper.DEFAULT_RECENT_DAYS,
            btnWindowAll to null,
        ).forEach { (view, days) ->
            val selected = selectedWindowDays == days
            view.setBackgroundResource(if (selected) R.drawable.bg_segmented_item_selected else 0)
            view.setTextColor(if (selected) onAccent else muted)
            view.typeface = if (selected) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
        }
    }

    override fun onResume() {
        super.onResume()
        loadRecentBooks()
    }

    private fun renderFilterChips() {
        filterContainer.removeAllViews()
        val density = resources.displayMetrics.density
        filterOptions.forEach { (label, mediaType) ->
            val isSelected = mediaType == selectedMedia
            val chip = TextView(this).apply {
                text = label
                textSize = 13f
                setPadding((14 * density).toInt(), (7 * density).toInt(), (14 * density).toInt(), (7 * density).toInt())
                setBackgroundResource(if (isSelected) R.drawable.bg_status_chip_selected else R.drawable.bg_status_pill)
                setTextColor(
                    com.example.readtrace.util.ThemeHelper.resolveColor(this@RecentCollectionsActivity, if (isSelected) R.attr.rtAccentText else R.attr.rtInk),
                )
                setOnClickListener {
                    selectedMedia = mediaType
                    renderFilterChips()
                    renderList()
                }
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = (8 * density).toInt()
            }
            filterContainer.addView(chip, lp)
        }
    }

    private fun loadRecentBooks() {
        runOnIo({
            databaseHelper.getCachedBooks()
        }) { books ->
            allBooks = books
            renderList()
        }
    }

    private fun renderList() {
        val grouped = RecentCollectionHelper.buildGroupedItems(
            allBooks,
            mediaFilter = selectedMedia,
            windowDays = selectedWindowDays,
        )
        val filteredCount = grouped.count { it is RecentCollectionHelper.ListItem.WorkRow }
        val windowText = when (selectedWindowDays) {
            7 -> "近 7 天新增"
            RecentCollectionHelper.DEFAULT_RECENT_DAYS -> "近 30 天新增"
            else -> "全部历史收录"
        }

        subtitleText.text = "$windowText $filteredCount 部 · 按添加时间倒序"

        if (grouped.isEmpty()) {
            recyclerView.visibility = View.GONE
            emptyView.visibility = View.VISIBLE
            emptyView.text = if (selectedWindowDays != null) {
                "${windowText}为空\n可切换至「全部」查看历史藏品"
            } else {
                "该分类下还没有收录作品\n先去藏库添加第一部吧"
            }
        } else {
            recyclerView.visibility = View.VISIBLE
            emptyView.visibility = View.GONE
            adapter.submitList(grouped)
        }
    }

    private class RecentAdapter(
        private val onClick: (Book) -> Unit,
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        private val items = mutableListOf<RecentCollectionHelper.ListItem>()

        fun submitList(newItems: List<RecentCollectionHelper.ListItem>) {
            val oldItems = items.toList()
            val diff = androidx.recyclerview.widget.DiffUtil.calculateDiff(
                object : androidx.recyclerview.widget.DiffUtil.Callback() {
                    override fun getOldListSize(): Int = oldItems.size
                    override fun getNewListSize(): Int = newItems.size
                    override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                        val a = oldItems[oldItemPosition]
                        val b = newItems[newItemPosition]
                        return when {
                            a is RecentCollectionHelper.ListItem.Header && b is RecentCollectionHelper.ListItem.Header ->
                                a.title == b.title
                            a is RecentCollectionHelper.ListItem.WorkRow && b is RecentCollectionHelper.ListItem.WorkRow ->
                                a.book.id == b.book.id
                            else -> false
                        }
                    }

                    override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                        oldItems[oldItemPosition] == newItems[newItemPosition]
                },
            )
            items.clear()
            items.addAll(newItems)
            diff.dispatchUpdatesTo(this)
        }

        override fun getItemViewType(position: Int): Int =
            when (items[position]) {
                is RecentCollectionHelper.ListItem.Header -> TYPE_HEADER
                is RecentCollectionHelper.ListItem.WorkRow -> TYPE_ROW
            }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return if (viewType == TYPE_HEADER) {
                HeaderVH(inflater.inflate(R.layout.item_recent_collection_header, parent, false))
            } else {
                RowVH(inflater.inflate(R.layout.item_recent_collection, parent, false), onClick)
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val item = items[position]) {
                is RecentCollectionHelper.ListItem.Header -> (holder as HeaderVH).bind(item)
                is RecentCollectionHelper.ListItem.WorkRow -> (holder as RowVH).bind(item)
            }
        }

        class HeaderVH(view: View) : RecyclerView.ViewHolder(view) {
            private val title: TextView = view.findViewById(R.id.recentHeaderTitle)
            private val count: TextView = view.findViewById(R.id.recentHeaderCount)

            fun bind(item: RecentCollectionHelper.ListItem.Header) {
                title.text = item.title
                count.text = "${item.count} 部"
            }
        }

        class RowVH(
            view: View,
            private val onClick: (Book) -> Unit,
        ) : RecyclerView.ViewHolder(view) {
            private val coverFrame: View = view.findViewById(R.id.recentCoverFrame)
            private val cover: ImageView = view.findViewById(R.id.recentCover)
            private val placeholder: View = view.findViewById(R.id.recentCoverPlaceholder)
            private val placeholderTitle: TextView = view.findViewById(R.id.recentPlaceholderTitle)
            private val placeholderRule: View = view.findViewById(R.id.recentPlaceholderRule)
            private val placeholderAuthor: TextView = view.findViewById(R.id.recentPlaceholderAuthor)
            private val title: TextView = view.findViewById(R.id.recentTitle)
            private val addedBadge: TextView = view.findViewById(R.id.recentAddedBadge)
            private val meta: TextView = view.findViewById(R.id.recentMeta)
            private val rating: TextView = view.findViewById(R.id.recentRating)
            private val status: TextView = view.findViewById(R.id.recentStatus)

            fun bind(item: RecentCollectionHelper.ListItem.WorkRow) {
                val book = item.book
                title.text = book.title
                addedBadge.text = item.timeLabel
                val authorPart = book.author?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                meta.text = "${book.mediaType.displayName}$authorPart"
                status.text = book.status.getDisplayName(book.mediaType)

                val score = book.rating
                if (score != null && score > 0.0) {
                    rating.visibility = View.VISIBLE
                    rating.text = String.format(java.util.Locale.getDefault(), "★ %.1f", score)
                } else {
                    rating.visibility = View.GONE
                }

                val ctx = itemView.context
                val isDark = ThemeHelper.isDarkMode(ctx)
                val cornerPx = 7.5f * ctx.resources.displayMetrics.density
                val palette = EditorialCoverJacketHelper.paletteFor(bindingAdapterPosition.coerceAtLeast(0), isDark)
                EditorialCoverJacketHelper.applyRoundedClip(coverFrame, cornerPx)
                placeholder.background = EditorialCoverJacketHelper.makeJacketBackground(
                    palette, isDark, cornerPx, (0.6f * ctx.resources.displayMetrics.density).toInt().coerceAtLeast(1),
                )
                placeholderTitle.text = book.title
                placeholderTitle.setTextColor(palette.inkColor)
                placeholderRule.setBackgroundColor(palette.inkColor)
                placeholderRule.alpha = 0.45f
                placeholderAuthor.text = book.author?.takeIf { it.isNotBlank() } ?: "收录"
                placeholderAuthor.setTextColor(palette.inkColor)
                placeholderAuthor.alpha = 0.72f
                CoverImageHelper.loadCover(cover, book.coverUrl, placeholder)

                itemView.setOnClickListener { onClick(book) }
                ViewAnimationHelper.attachSpringTouch(itemView)
            }
        }

        companion object {
            private const val TYPE_HEADER = 0
            private const val TYPE_ROW = 1
        }
    }

    companion object {
        fun createIntent(context: Context): Intent = Intent(context, RecentCollectionsActivity::class.java)
    }
}
