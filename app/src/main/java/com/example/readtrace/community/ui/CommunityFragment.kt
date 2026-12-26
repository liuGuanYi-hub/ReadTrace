package com.example.readtrace.community.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.example.readtrace.R
import com.example.readtrace.community.repository.CommunityRepository
import com.example.readtrace.config.FeatureFlags
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.ui.common.runOnIo
import com.example.readtrace.util.CoverImageHelper
import com.example.readtrace.util.DimensionalScoringEngine
import com.example.readtrace.util.ThemeHelper
import java.util.Locale

/**
 * 阅痕云端展览广场 Fragment。
 *
 * 既作为底部导航第 3 个 Tab 常驻于 MainActivity（showBackInset = false），
 * 也由独立入口 CommunityActivity 承载（showBackInset = true，为左上角悬浮返回球留白）。
 */
class CommunityFragment : Fragment() {

    private lateinit var searchInput: EditText
    private lateinit var categoriesContainer: LinearLayout
    private lateinit var featuredContainer: LinearLayout
    private lateinit var exhibitionsContainer: LinearLayout
    private lateinit var emptyView: TextView
    private lateinit var featuredSection: LinearLayout

    private var selectedCategory: String = "全部"
    private var searchQuery: String = ""

    private val categories = listOf("全部", "哲学", "科幻", "悬疑", "治愈", "历史", "小说", "影视", "游戏")

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        return inflater.inflate(R.layout.activity_community, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        bindViews(view)
        applyBackInsetIfNeeded(view)
        setupListeners(view)
        renderCategoryTabs()
    }

    override fun onResume() {
        super.onResume()
        refreshData()
    }

    private fun bindViews(view: View) {
        searchInput = view.findViewById(R.id.communitySearchInput)
        categoriesContainer = view.findViewById(R.id.communityCategoriesContainer)
        featuredContainer = view.findViewById(R.id.featuredContainer)
        exhibitionsContainer = view.findViewById(R.id.exhibitionsContainer)
        emptyView = view.findViewById(R.id.communityEmptyView)
        featuredSection = view.findViewById(R.id.featuredSection)
    }

    private fun applyBackInsetIfNeeded(view: View) {
        val showBackInset = arguments?.getBoolean(ARG_SHOW_BACK_INSET, false) ?: false
        val headerTextContainer = view.findViewById<View>(R.id.communityHeaderTextContainer)
        val lp = headerTextContainer?.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        lp.marginStart = if (showBackInset) (48 * resources.displayMetrics.density).toInt() else 0
        headerTextContainer.layoutParams = lp
    }

    private fun setupListeners(view: View) {
        // 用户主动点刷新 → 强刷（跳过 24h 缓存 TTL 与版本号判断）
        view.findViewById<View>(R.id.communityRefreshBtn).setOnClickListener {
            refreshData(forceRefresh = true)
        }
        val publishBtn = view.findViewById<View>(R.id.publishFab)
        val publishVisible = FeatureFlags.isPublicCommunityEnabled(requireContext())
        publishBtn.visibility = if (publishVisible) View.VISIBLE else View.GONE
        publishBtn.setOnClickListener {
            if (!FeatureFlags.isPublicCommunityEnabled(requireContext())) return@setOnClickListener
            startActivity(Intent(requireContext(), PublishExhibitionActivity::class.java))
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                searchQuery = s?.toString()?.trim().orEmpty()
                renderExhibitionsList()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun renderCategoryTabs() {
        val ctx = context ?: return
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        categoriesContainer.removeAllViews()
        categories.forEach { category ->
            val textView = TextView(ctx).apply {
                text = category
                textSize = 13f
                setPadding(dp(14), dp(6), dp(14), dp(6))
                val isSelected = category == selectedCategory
                setBackgroundResource(if (isSelected) R.drawable.bg_status_chip_selected else R.drawable.bg_status_pill)
                setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(ctx, if (isSelected) R.attr.rtAccentText else R.attr.rtInk))
                setOnClickListener {
                    selectedCategory = category
                    renderCategoryTabs()
                    renderExhibitionsList()
                }
            }
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = dp(8) }
            categoriesContainer.addView(textView, params)
        }
    }

    /**
     * 刷新社区内容。
     *
     * 先用本地数据（内置种子 / 磁盘缓存）立即渲染，保证界面马上有内容；
     * 随后在后台向内容仓库拉取远端策展内容，成功应用后再重绘一次。
     *
     * @param forceRefresh 用户主动点刷新时传 true，跳过 24h 缓存 TTL 与版本号判断
     */
    private fun refreshData(forceRefresh: Boolean = false) {
        if (!isAdded || view == null) return
        val appContext = requireContext().applicationContext
        renderFeaturedExhibitions()
        renderExhibitionsList()

        runOnIo({
            runCatching {
                CommunityRepository.fetchRemoteExhibitionsSync(appContext, forceRefresh)
            }.getOrNull()
        }) { remote ->
            if (remote == null) return@runOnIo
            // 合并只能在主线程做：memoryExhibitions 同时被渲染路径遍历
            val applied = runCatching {
                CommunityRepository.applyRemoteExhibitions(remote, appContext, forceRefresh)
            }.getOrDefault(false)
            if (!applied) return@runOnIo

            renderFeaturedExhibitions()
            renderExhibitionsList()
        }
    }

    private fun renderFeaturedExhibitions() {
        val ctx = context ?: return
        featuredContainer.removeAllViews()
        val featured = CommunityRepository.getFeaturedExhibitions()
        if (featured.isEmpty() || searchQuery.isNotEmpty() || selectedCategory != "全部") {
            featuredSection.visibility = View.GONE
            return
        }
        featuredSection.visibility = View.VISIBLE

        val inflater = LayoutInflater.from(ctx)
        featured.forEach { exhibition ->
            val card = inflater.inflate(R.layout.item_community_featured, featuredContainer, false)
            card.findViewById<TextView>(R.id.featuredAvatar).text = com.example.readtrace.util.SealGlyphHelper.resolveAvatarGlyph(exhibition.authorAvatar, exhibition.authorName.trim().take(1).ifEmpty { "阅" })
            card.findViewById<TextView>(R.id.featuredAuthor).text = exhibition.authorName
            // V3：改口径为编辑部推荐指数（真实策展评价，非社交证明）。
            card.findViewById<TextView>(R.id.featuredLikes).text = "✦ 编辑部推荐 ${exhibition.likeCount}"
            card.findViewById<TextView>(R.id.featuredTitle).text = exhibition.title
            card.findViewById<TextView>(R.id.featuredDesc).text = exhibition.themeDescription

            card.setOnClickListener {
                startActivity(CommunityGalleryActivity.createIntent(ctx, exhibition.id))
            }
            featuredContainer.addView(card)
        }
    }

    private fun renderExhibitionsList() {
        val ctx = context ?: return
        exhibitionsContainer.removeAllViews()
        val exhibitions = CommunityRepository.getExhibitions(selectedCategory, searchQuery)

        if (exhibitions.isEmpty()) {
            emptyView.visibility = View.VISIBLE
            return
        }
        emptyView.visibility = View.GONE

        val isDark = ThemeHelper.isDarkMode(ctx)
        val localCoversByTitle = BookDatabaseHelper.getInstance(ctx).getCachedBooks()
            .asSequence()
            .mapNotNull { b ->
                val url = b.coverUrl?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                b.title.trim() to url
            }
            .toMap()
        val editionPalettesDay = listOf(
            intArrayOf(0xFFEAE3D5.toInt(), 0xFFD9CBB4.toInt()) to 0xFF3E3529.toInt(),
            intArrayOf(0xFFE0E6E0.toInt(), 0xFFC8D3C8.toInt()) to 0xFF28362B.toInt(),
            intArrayOf(0xFFE5DFDA.toInt(), 0xFFD1C5BC.toInt()) to 0xFF3B3028.toInt(),
            intArrayOf(0xFFDDE3EA.toInt(), 0xFFC5CFDC.toInt()) to 0xFF253240.toInt(),
        )
        val editionPalettesNight = listOf(
            intArrayOf(0xFF332D24.toInt(), 0xFF211C16.toInt()) to 0xFFE6D6BA.toInt(),
            intArrayOf(0xFF24312C.toInt(), 0xFF17201C.toInt()) to 0xFFCDE0D5.toInt(),
            intArrayOf(0xFF2F2826.toInt(), 0xFF1D1817.toInt()) to 0xFFE2CFC7.toInt(),
            intArrayOf(0xFF232B34.toInt(), 0xFF151A20.toInt()) to 0xFFCBD8E6.toInt(),
        )
        val density = resources.displayMetrics.density
        fun dp(v: Float): Int = (v * density).toInt()
        val cornerPx = dp(9f).toFloat()
        val inkDefault = ThemeHelper.resolveColor(ctx, R.attr.rtInk)
        val mutedDefault = ThemeHelper.resolveColor(ctx, R.attr.rtMuted)
        val goldText = ContextCompat.getColor(ctx, R.color.readtrace_gold_text)

        val inflater = LayoutInflater.from(ctx)
        exhibitions.forEach { exhibition ->
            val item = inflater.inflate(R.layout.item_community_exhibition, exhibitionsContainer, false)

            item.findViewById<TextView>(R.id.exhibitionAuthorAvatar).text = com.example.readtrace.util.SealGlyphHelper.resolveAvatarGlyph(exhibition.authorAvatar, exhibition.authorName.trim().take(1).ifEmpty { "阅" })
            item.findViewById<TextView>(R.id.exhibitionAuthorName).text = exhibition.authorName
            item.findViewById<TextView>(R.id.exhibitionDate).text = "${exhibition.createdAt} · ${exhibition.curatedBooks.size} 部"
            item.findViewById<TextView>(R.id.exhibitionTitle).text = exhibition.title
            item.findViewById<TextView>(R.id.exhibitionDesc).text = exhibition.themeDescription

            val tagsText = if (exhibition.tags.isNotEmpty()) {
                exhibition.tags.joinToString("  ") { "#$it" }
            } else ""
            item.findViewById<TextView>(R.id.exhibitionTags).text = tagsText

            val likeBtn = item.findViewById<TextView>(R.id.exhibitionLikeBtn)
            fun bindLikeState(liked: Boolean) {
                val iconRes = if (liked) R.drawable.ic_heart_filled else R.drawable.ic_heart_outline
                val icon = ContextCompat.getDrawable(ctx, iconRes)?.mutate()
                val sizePx = dp(14f)
                icon?.setBounds(0, 0, sizePx, sizePx)
                likeBtn.setCompoundDrawablesRelative(icon, null, null, null)
                likeBtn.text = if (liked) "已喜欢" else "喜欢"
                likeBtn.setTextColor(
                    ThemeHelper.resolveColor(ctx, if (liked) R.attr.rtGoldAccent else R.attr.rtInk),
                )
            }
            // V3：共鸣是纯状态，不再展示无法溯源的数字
            bindLikeState(exhibition.isLiked)
            likeBtn.setOnClickListener {
                CommunityRepository.toggleLike(exhibition.id, ctx)
                bindLikeState(exhibition.isLiked)
            }

            item.findViewById<TextView>(R.id.exhibitionCommentBtn).apply {
                val commentIcon = ContextCompat.getDrawable(ctx, R.drawable.ic_comment_line)?.mutate()
                val sizePx = dp(14f)
                commentIcon?.setBounds(0, 0, sizePx, sizePx)
                setCompoundDrawablesRelative(commentIcon, null, null, null)
                text = "${exhibition.commentCount}"
                setOnClickListener {
                    startActivity(ExhibitionDetailActivity.createIntent(ctx, exhibition.id))
                }
            }

            // 横向三联迷你封面画刊条（真实封面优先 + 典雅书衣排印兜底 + 编号角标）
            val booksContainer = item.findViewById<LinearLayout>(R.id.exhibitionBooksContainer)
            booksContainer.removeAllViews()
            val previewBooks = exhibition.curatedBooks.take(3)
            for (slotIdx in 0 until 3) {
                val slot = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (slotIdx > 0) marginStart = dp(10f)
                    }
                }
                val book = previewBooks.getOrNull(slotIdx)
                if (book == null) {
                    slot.visibility = View.INVISIBLE
                    booksContainer.addView(slot)
                    continue
                }
                val coverFrame = FrameLayout(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(128f))
                    elevation = dp(1.5f).toFloat()
                    outlineProvider = object : ViewOutlineProvider() {
                        override fun getOutline(v: View, outline: Outline) {
                            outline.setRoundRect(0, 0, v.width, v.height, cornerPx)
                        }
                    }
                    clipToOutline = true
                }
                val (gradColors, jacketInk) = (if (isDark) editionPalettesNight else editionPalettesDay)[slotIdx % 4]
                val placeholder = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
                    layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
                    background = GradientDrawable(GradientDrawable.Orientation.TL_BR, gradColors).apply {
                        cornerRadius = cornerPx
                        setStroke(dp(0.6f).coerceAtLeast(1), if (isDark) 0x22FFFFFF else 0x1A1E1D1B)
                    }
                }
                placeholder.addView(
                    TextView(ctx).apply {
                        text = book.title
                        textSize = 11.5f
                        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                        setTextColor(jacketInk)
                        gravity = Gravity.CENTER
                        maxLines = 3
                        ellipsize = TextUtils.TruncateAt.END
                    },
                )
                placeholder.addView(
                    View(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(14f), dp(1f)).apply {
                            topMargin = dp(6f)
                            bottomMargin = dp(4f)
                        }
                        setBackgroundColor(jacketInk)
                        alpha = 0.45f
                    },
                )
                placeholder.addView(
                    TextView(ctx).apply {
                        text = book.author?.takeIf { it.isNotBlank() } ?: "精选"
                        textSize = 9f
                        setTextColor(jacketInk)
                        alpha = 0.72f
                        gravity = Gravity.CENTER
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    },
                )
                val coverImg = ImageView(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    visibility = View.GONE
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                val resolvedCover = book.coverUrl?.takeIf { it.isNotBlank() } ?: localCoversByTitle[book.title.trim()]
                if (!resolvedCover.isNullOrBlank()) {
                    CoverImageHelper.loadCover(coverImg, resolvedCover, placeholderView = placeholder)
                }
                val badge = TextView(ctx).apply {
                    text = String.format(Locale.US, "%02d", slotIdx + 1)
                    textSize = 9f
                    setTextColor(Color.WHITE)
                    letterSpacing = 0.06f
                    setPadding(dp(4.5f), dp(1f), dp(4.5f), dp(1f))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(4.5f).toFloat()
                        setColor(Color.argb(if (isDark) 172 else 148, 22, 20, 18))
                    }
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP or Gravity.START,
                    ).apply { setMargins(dp(5f), dp(5f), 0, 0) }
                }
                coverFrame.addView(placeholder)
                coverFrame.addView(coverImg)
                coverFrame.addView(badge)
                slot.addView(coverFrame)

                slot.addView(
                    TextView(ctx).apply {
                        text = book.title
                        textSize = 11.5f
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setTextColor(inkDefault)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            topMargin = dp(6f)
                        }
                    },
                )
                val metaText = if (book.rating != null && book.rating > 0.0) {
                    "★ ${DimensionalScoringEngine.formatScore(book.rating)}"
                } else {
                    book.mediaType.displayName
                }
                slot.addView(
                    TextView(ctx).apply {
                        text = metaText
                        textSize = 10.5f
                        setTextColor(if (book.rating != null && book.rating > 0.0) goldText else mutedDefault)
                        maxLines = 1
                    },
                )
                booksContainer.addView(slot)
            }

            // 点击 2.5D 展台漫游
            item.findViewById<View>(R.id.exhibition3DBadge).setOnClickListener {
                startActivity(CommunityGalleryActivity.createIntent(ctx, exhibition.id))
            }

            // 点击卡片进入展览详情
            item.setOnClickListener {
                startActivity(ExhibitionDetailActivity.createIntent(ctx, exhibition.id))
            }

            exhibitionsContainer.addView(item)
        }
    }

    companion object {
        private const val ARG_SHOW_BACK_INSET = "arg_show_back_inset"

        fun newInstance(showBackInset: Boolean = false): CommunityFragment {
            return CommunityFragment().apply {
                arguments = Bundle().apply {
                    putBoolean(ARG_SHOW_BACK_INSET, showBackInset)
                }
            }
        }
    }
}
