package com.example.readtrace.community.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.example.readtrace.BookDetailActivity
import com.example.readtrace.R
import com.example.readtrace.community.model.CommunityExhibition
import com.example.readtrace.community.repository.CommunityRepository
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.model.Book
import com.example.readtrace.util.CoverImageHelper
import com.example.readtrace.util.DimensionalScoringEngine
import com.example.readtrace.util.ElegantConfirmDialog
import com.example.readtrace.util.FloatingBack
import com.example.readtrace.util.GyroscopeParallaxHelper
import com.example.readtrace.util.HapticFeedbackEngine
import com.example.readtrace.util.ViewAnimationHelper
import com.example.readtrace.widget.DioramaBoxView
import java.util.Locale
import kotlin.math.abs

/**
 * 社区策展 2.5D/2D 空间展台：
 * 彻底取代旧版 OpenGL 3D 旋转书盒，采用横向磁吸 Diorama 标本盒展台 + 陀螺仪视差 + 真实封面/排版兜底。
 */
class CommunityGalleryActivity : AppCompatActivity() {

    enum class ShowcaseTheme(
        val themeKey: String,
        val shortLabel: String,
        val topColor: Int,
        val bottomColor: Int,
        val haloColor: Int,
    ) {
        STARLIGHT("星空漫想", "星空", 0xFF1D2B54.toInt(), 0xFF070C18.toInt(), 0x4D6D8CFF),
        WARM_WOOD("暖木书房", "暖木", 0xFF422A18.toInt(), 0xFF110B07.toInt(), 0x4DD9A462),
        ZEN_OASIS("禅意绿洲", "禅意", 0xFF1D3E32.toInt(), 0xFF08130F.toInt(), 0x4D68B89B),
    }

    private lateinit var rootView: View
    private lateinit var ambientBackdrop: View
    private lateinit var stageSpotlight: View
    private lateinit var showcaseRecycler: RecyclerView
    private lateinit var galleryTitle: TextView
    private lateinit var galleryAuthor: TextView
    private lateinit var showcaseCounter: TextView
    private lateinit var themeBtn: TextView
    private lateinit var focusCard: View
    private lateinit var focusTitle: TextView
    private lateinit var focusAuthor: TextView
    private lateinit var focusMediaBadge: TextView
    private lateinit var focusRating: TextView
    private lateinit var focusComment: TextView
    private lateinit var openDetailBtn: TextView
    private lateinit var saveLocalBtn: TextView

    private val snapHelper = PagerSnapHelper()
    private lateinit var layoutManager: LinearLayoutManager
    private lateinit var gyroscopeHelper: GyroscopeParallaxHelper

    private var exhibition: CommunityExhibition? = null
    private var curatedBooks: List<Book> = emptyList()
    private val localBooksByTitle = mutableMapOf<String, Long>()
    private var currentFocusedIndex: Int = 0
    private var currentThemeIndex: Int = 0
    private val themes = ShowcaseTheme.entries

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContentView(R.layout.activity_community_gallery)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.communityGalleryRoot)) { view, insets ->
            val systemBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        val exhibitionId = intent.getStringExtra(EXTRA_EXHIBITION_ID).orEmpty()
        exhibition = CommunityRepository.getExhibitionById(exhibitionId)
        val books = exhibition?.curatedBooks.orEmpty()
        if (exhibition == null || books.isEmpty()) {
            Toast.makeText(this, "展台数据不存在", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        curatedBooks = books

        bindViews()
        setupShowcaseStage()
        setupGyroscope()
    }

    private fun bindViews() {
        rootView = findViewById(R.id.communityGalleryRoot)
        ambientBackdrop = findViewById(R.id.communityAmbientBackdrop)
        stageSpotlight = findViewById(R.id.communityStageSpotlight)
        showcaseRecycler = findViewById(R.id.communityShowcaseRecycler)
        galleryTitle = findViewById(R.id.communityGalleryTitle)
        galleryAuthor = findViewById(R.id.communityGalleryAuthor)
        showcaseCounter = findViewById(R.id.communityShowcaseCounter)
        themeBtn = findViewById(R.id.communityGalleryThemeBtn)
        focusCard = findViewById(R.id.communityFocusCard)
        focusTitle = findViewById(R.id.communityFocusTitle)
        focusAuthor = findViewById(R.id.communityFocusAuthor)
        focusMediaBadge = findViewById(R.id.communityFocusMediaBadge)
        focusRating = findViewById(R.id.communityFocusRating)
        focusComment = findViewById(R.id.communityFocusComment)
        openDetailBtn = findViewById(R.id.communityOpenDetailBtn)
        saveLocalBtn = findViewById(R.id.communitySaveLocalBtn)

        refreshLocalBooksMap()

        val ex = exhibition ?: run {
            finish()
            return
        }
        galleryTitle.text = ex.title
        galleryAuthor.text = "策展人：${ex.authorName} · ${curatedBooks.size} 件藏品"
        currentThemeIndex = themes.indexOfFirst { it.themeKey == ex.featuredTheme }.coerceAtLeast(0)
        applyShowcaseTheme(themes[currentThemeIndex])

        FloatingBack.install(this)

        themeBtn.setOnClickListener {
            HapticFeedbackEngine.lightClick(this)
            currentThemeIndex = (currentThemeIndex + 1) % themes.size
            applyShowcaseTheme(themes[currentThemeIndex])
        }

        openDetailBtn.setOnClickListener {
            val focusedBook = curatedBooks.getOrNull(currentFocusedIndex) ?: return@setOnClickListener
            openOrSaveAndOpenDetail(focusedBook)
        }

        focusCard.setOnClickListener {
            val focusedBook = curatedBooks.getOrNull(currentFocusedIndex) ?: return@setOnClickListener
            openOrSaveAndOpenDetail(focusedBook)
        }

        saveLocalBtn.setOnClickListener {
            val focusedBook = curatedBooks.getOrNull(currentFocusedIndex) ?: return@setOnClickListener
            val existingId = localBooksByTitle[normKey(focusedBook.title)]
            if (existingId != null) {
                startActivity(BookDetailActivity.createIntent(this, existingId))
                return@setOnClickListener
            }
            HapticFeedbackEngine.stampImpact(this)
            val saved = CommunityRepository.saveBookToLocalShelf(this, focusedBook)
            if (saved) {
                refreshLocalBooksMap()
                updateFocusCard(currentFocusedIndex)
                Toast.makeText(this, "已将《${focusedBook.title}》收入你的本地藏库", Toast.LENGTH_SHORT).show()
            } else {
                refreshLocalBooksMap()
                updateFocusCard(currentFocusedIndex)
                Toast.makeText(this, "已在你的藏库中或转存失败", Toast.LENGTH_SHORT).show()
            }
        }

        ViewAnimationHelper.attachSpringTouch(themeBtn)
        ViewAnimationHelper.attachSpringTouch(openDetailBtn)
        ViewAnimationHelper.attachSpringTouch(saveLocalBtn)
    }

    private fun refreshLocalBooksMap() {
        localBooksByTitle.clear()
        BookDatabaseHelper.getInstance(this).getCachedBooks().forEach { b ->
            localBooksByTitle[normKey(b.title)] = b.id
        }
    }

    private fun normKey(title: String): String = title.trim().lowercase(Locale.ROOT)

    private fun openOrSaveAndOpenDetail(book: Book) {
        HapticFeedbackEngine.lightClick(this)
        val existingId = localBooksByTitle[normKey(book.title)]
        if (existingId != null) {
            startActivity(BookDetailActivity.createIntent(this, existingId))
            return
        }
        ElegantConfirmDialog.show(
            activity = this,
            title = "查看《${book.title}》详情",
            message = "这部作品尚未加入你的本地藏库。是否先收入藏库并直接打开完整档案？",
            confirmText = "收入并打开",
            cancelText = "再看看",
            onConfirm = {
                val saved = CommunityRepository.saveBookToLocalShelf(this, book)
                refreshLocalBooksMap()
                updateFocusCard(currentFocusedIndex)
                val targetId = localBooksByTitle[normKey(book.title)]
                if (targetId != null) {
                    startActivity(BookDetailActivity.createIntent(this, targetId))
                } else if (!saved) {
                    Toast.makeText(this, "转存失败，请稍后重试", Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    private fun applyShowcaseTheme(theme: ShowcaseTheme) {
        themeBtn.text = theme.shortLabel
        rootView.setBackgroundColor(theme.bottomColor)
        ambientBackdrop.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(theme.topColor, theme.bottomColor),
        )
        stageSpotlight.background = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = 190f * resources.displayMetrics.density
            colors = intArrayOf(theme.haloColor, Color.TRANSPARENT)
        }
    }

    private fun setupShowcaseStage() {
        val localCoversByTitle = BookDatabaseHelper.getInstance(this)
            .getCachedBooks()
            .asSequence()
            .mapNotNull { book ->
                val url = book.coverUrl?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                book.title.trim() to url
            }
            .toMap()

        layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        showcaseRecycler.layoutManager = layoutManager
        snapHelper.attachToRecyclerView(showcaseRecycler)

        val adapter = ShowcaseAdapter(
            books = curatedBooks,
            localCoversByTitle = localCoversByTitle,
            onCardTap = { pos ->
                if (pos != currentFocusedIndex) {
                    showcaseRecycler.smoothScrollToPosition(pos)
                } else {
                    curatedBooks.getOrNull(pos)?.let { openOrSaveAndOpenDetail(it) }
                }
            },
        )
        showcaseRecycler.adapter = adapter

        // 动态留白让首尾展台也能居中停靠，同时左右露出相邻展品边缘
        showcaseRecycler.post {
            val cardWidthPx = (272f * resources.displayMetrics.density).toInt()
            val sidePadding = ((showcaseRecycler.width - cardWidthPx) / 2).coerceAtLeast(0)
            showcaseRecycler.setPadding(sidePadding, 0, sidePadding, 0)
            updateCarouselTransforms()
        }

        showcaseRecycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                updateCarouselTransforms()
            }

            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    val snapped = snapHelper.findSnapView(layoutManager) ?: return
                    val pos = layoutManager.getPosition(snapped)
                    if (pos in curatedBooks.indices && pos != currentFocusedIndex) {
                        currentFocusedIndex = pos
                        updateFocusCard(pos)
                        resetInactiveDioramas(pos)
                    }
                }
            }
        })

        updateFocusCard(0)
    }

    private fun setupGyroscope() {
        gyroscopeHelper = GyroscopeParallaxHelper(this)
        gyroscopeHelper.bindLifecycle(lifecycle)
        gyroscopeHelper.setOnTiltChangedListener { pitch, roll ->
            val holder = showcaseRecycler.findViewHolderForAdapterPosition(currentFocusedIndex)
                as? ShowcaseAdapter.ViewHolder
            holder?.dioramaBox?.setGyroscopeTilt(pitch, roll)
        }
    }

    private fun updateCarouselTransforms() {
        val recyclerCenter = showcaseRecycler.width / 2f
        if (recyclerCenter <= 0f) return

        for (i in 0 until showcaseRecycler.childCount) {
            val child = showcaseRecycler.getChildAt(i) ?: continue
            val childCenter = (child.left + child.right) / 2f
            val distanceRatio = (abs(recyclerCenter - childCenter) / recyclerCenter).coerceIn(0f, 1f)
            val scale = 1.0f - distanceRatio * 0.12f
            val alpha = 1.0f - distanceRatio * 0.42f
            child.scaleX = scale
            child.scaleY = scale
            child.alpha = alpha
        }
    }

    private fun resetInactiveDioramas(activePos: Int) {
        for (i in 0 until showcaseRecycler.childCount) {
            val child = showcaseRecycler.getChildAt(i) ?: continue
            val pos = showcaseRecycler.getChildAdapterPosition(child)
            if (pos != activePos) {
                (showcaseRecycler.getChildViewHolder(child) as? ShowcaseAdapter.ViewHolder)
                    ?.dioramaBox?.resetTiltImmediate()
            }
        }
    }

    private fun updateFocusCard(position: Int) {
        val book = curatedBooks.getOrNull(position) ?: return
        showcaseCounter.text = "${position + 1} / ${curatedBooks.size}"
        focusTitle.text = book.title
        focusAuthor.text = "${book.author ?: "未知作者"} · ${book.category ?: "精选"}"
        focusMediaBadge.text = book.mediaType.displayName

        val score = book.rating
        if (score != null && score > 0.0) {
            focusRating.visibility = View.VISIBLE
            focusRating.text = "★ ${DimensionalScoringEngine.formatScore(score)}"
        } else {
            focusRating.visibility = View.GONE
        }

        val commentText = book.shortComment?.trim()?.takeIf { it.isNotEmpty() }
            ?: book.review?.trim()?.takeIf { it.isNotEmpty() }
            ?: book.description?.trim()?.takeIf { it.isNotEmpty() }
            ?: "暂无短评"
        focusComment.text = "“$commentText”"

        val savedInShelf = localBooksByTitle.containsKey(normKey(book.title))
        saveLocalBtn.text = if (savedInShelf) "✓ 已在藏库" else "收入我的藏库"
        openDetailBtn.text = if (savedInShelf) "打开完整档案" else "查看作品详情"
    }

    private class ShowcaseAdapter(
        private val books: List<Book>,
        private val localCoversByTitle: Map<String, String>,
        private val onCardTap: (Int) -> Unit,
    ) : RecyclerView.Adapter<ShowcaseAdapter.ViewHolder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_community_showcase_card, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val book = books[position]
            val resolvedCover = book.coverUrl?.takeIf { it.isNotBlank() }
                ?: localCoversByTitle[book.title.trim()]
            holder.bind(book, position, books.size, resolvedCover, onCardTap)
        }

        override fun getItemCount(): Int = books.size

        class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            val dioramaBox: DioramaBoxView = itemView.findViewById(R.id.showcaseDioramaBox)
            private val indexBadge: TextView = itemView.findViewById(R.id.showcaseIndexBadge)
            private val mediaChip: TextView = itemView.findViewById(R.id.showcaseMediaChip)
            private val floorGlow: View = itemView.findViewById(R.id.showcaseFloorGlow)
            private val coverImage: ImageView = itemView.findViewById(R.id.showcaseCoverImage)
            private val coverPlaceholder: View = itemView.findViewById(R.id.showcaseCoverPlaceholder)
            private val placeholderTitle: TextView = itemView.findViewById(R.id.showcasePlaceholderTitle)
            private val placeholderAuthor: TextView = itemView.findViewById(R.id.showcasePlaceholderAuthor)

            fun bind(
                book: Book,
                position: Int,
                total: Int,
                coverUrl: String?,
                onCardTap: (Int) -> Unit,
            ) {
                dioramaBox.allowParentIntercept = true
                dioramaBox.resetTiltImmediate()

                val palettes = listOf(
                    intArrayOf(0xFF3A3226.toInt(), 0xFF1D1812.toInt()) to 0xFFEAD9BC.toInt(),
                    intArrayOf(0xFF23342D.toInt(), 0xFF121C18.toInt()) to 0xFFCDE3D6.toInt(),
                    intArrayOf(0xFF332928.toInt(), 0xFF191313.toInt()) to 0xFFE6D1CA.toInt(),
                    intArrayOf(0xFF242E3A.toInt(), 0xFF121820.toInt()) to 0xFFCCDBE9.toInt(),
                )
                val (gradColors, inkColor) = palettes[position % palettes.size]
                coverPlaceholder.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, gradColors)
                placeholderTitle.setTextColor(inkColor)
                placeholderAuthor.setTextColor(inkColor)
                placeholderAuthor.alpha = 0.78f

                floorGlow.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    gradientType = GradientDrawable.RADIAL_GRADIENT
                    gradientRadius = 88f * itemView.resources.displayMetrics.density
                    colors = intArrayOf(0x8A000000.toInt(), Color.TRANSPARENT)
                }

                indexBadge.text = String.format(Locale.US, "%02d / %02d", position + 1, total)
                val categoryText = book.category?.takeIf { it.isNotBlank() }
                mediaChip.text = if (categoryText != null) {
                    "${book.mediaType.displayName} · $categoryText"
                } else {
                    book.mediaType.displayName
                }

                placeholderTitle.text = "《${book.title}》"
                placeholderAuthor.text = book.author?.takeIf { it.isNotBlank() } ?: "精选"

                if (!coverUrl.isNullOrBlank()) {
                    CoverImageHelper.loadCover(coverImage, coverUrl, placeholderView = coverPlaceholder)
                } else {
                    coverImage.setImageDrawable(null)
                    coverImage.visibility = View.GONE
                    coverPlaceholder.visibility = View.VISIBLE
                }

                dioramaBox.setOnClickListener {
                    val pos = bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) onCardTap(pos)
                }
            }
        }
    }

    companion object {
        private const val EXTRA_EXHIBITION_ID = "com.example.readtrace.extra.EXHIBITION_ID"

        fun createIntent(context: Context, exhibitionId: String): Intent =
            Intent(context, CommunityGalleryActivity::class.java).apply {
                putExtra(EXTRA_EXHIBITION_ID, exhibitionId)
            }
    }
}
