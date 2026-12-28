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
import com.example.readtrace.auth.CuratorAvatarManager
import com.example.readtrace.community.repository.CommunityRepository
import com.example.readtrace.config.FeatureFlags
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.ui.common.runOnIo
import com.example.readtrace.util.CoverImageHelper
import com.example.readtrace.util.DimensionalScoringEngine
import com.example.readtrace.util.EditorialCoverJacketHelper
import com.example.readtrace.util.PixelAvatarHelper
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
        CommunityRepository.ensureLoaded(appContext)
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

        val isDark = ThemeHelper.isDarkMode(ctx)
        val localCoversByTitle = readLocalCoversByTitle(ctx)
        val density = resources.displayMetrics.density
        fun dp(v: Float): Int = (v * density).toInt()

        val inflater = LayoutInflater.from(ctx)
        featured.forEach { exhibition ->
            val card = inflater.inflate(R.layout.item_community_featured, featuredContainer, false)
            card.findViewById<TextView>(R.id.featuredAvatar).apply {
                val ownAvatar = if (CommunityRepository.isUserExhibition(exhibition.id)) CuratorAvatarManager.loadAvatarBitmap(ctx) else null
                setPadding(0, 0, 0, 0)
                includeFontPadding = false
                text = ""
                background = if (ownAvatar != null) {
                    android.graphics.drawable.BitmapDrawable(
                        resources,
                        CuratorAvatarManager.createCircularBitmap(ownAvatar),
                    )
                } else {
                    PixelAvatarHelper.createCircularDrawable(
                        context = ctx,
                        rawKeyOrGlyph = exhibition.authorAvatar,
                        fallbackSeed = exhibition.authorName,
                        sizeDp = 22,
                    )
                }
            }
            card.findViewById<TextView>(R.id.featuredAuthor).text = exhibition.authorName
            // V3：改口径为编辑部推荐指数（真实策展评价，非社交证明）。
            card.findViewById<TextView>(R.id.featuredLikes).text = "✦ 推荐 ${exhibition.likeCount}"
            card.findViewById<TextView>(R.id.featuredTitle).text = exhibition.title
            card.findViewById<TextView>(R.id.featuredDesc).text = exhibition.themeDescription

            val miniHost = card.findViewById<FrameLayout>(R.id.featuredMiniCoversHost)
            miniHost.removeAllViews()
            val preview = exhibition.curatedBooks.take(2)
            preview.getOrNull(1)?.let { second ->
                val url = second.coverUrl?.takeIf { it.isNotBlank() } ?: localCoversByTitle[second.title.trim()]
                val back = EditorialCoverJacketHelper.buildCoverFrame(
                    context = ctx,
                    book = second,
                    index = 1,
                    isDark = isDark,
                    resolvedCoverUrl = url,
                    widthPx = dp(56f),
                    heightPx = dp(82f),
                    cornerDp = 7f,
                    showIndexBadge = false,
                ).apply {
                    rotation = 7f
                    elevation = dp(1f).toFloat()
                    layoutParams = FrameLayout.LayoutParams(dp(56f), dp(82f), Gravity.TOP or Gravity.END).apply {
                        topMargin = dp(4f)
                    }
                }
                miniHost.addView(back)
            }
            preview.getOrNull(0)?.let { first ->
                val url = first.coverUrl?.takeIf { it.isNotBlank() } ?: localCoversByTitle[first.title.trim()]
                val front = EditorialCoverJacketHelper.buildCoverFrame(
                    context = ctx,
                    book = first,
                    index = 0,
                    isDark = isDark,
                    resolvedCoverUrl = url,
                    widthPx = dp(58f),
                    heightPx = dp(86f),
                    cornerDp = 7f,
                    showIndexBadge = false,
                ).apply {
                    rotation = if (preview.size > 1) -4f else 0f
                    elevation = dp(4f).toFloat()
                    layoutParams = FrameLayout.LayoutParams(
                        dp(58f),
                        dp(86f),
                        if (preview.size > 1) Gravity.BOTTOM or Gravity.START else Gravity.CENTER,
                    ).apply {
                        if (preview.size > 1) bottomMargin = dp(4f)
                    }
                }
                miniHost.addView(front)
            }

            card.setOnClickListener {
                startActivity(CommunityGalleryActivity.createIntent(ctx, exhibition.id))
            }
            featuredContainer.addView(card)
        }
    }

    private fun readLocalCoversByTitle(ctx: android.content.Context): Map<String, String> =
        BookDatabaseHelper.getInstance(ctx).getCachedBooks()
            .asSequence()
            .mapNotNull { b ->
                val url = b.coverUrl?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                b.title.trim() to url
            }
            .toMap()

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
        val localCoversByTitle = readLocalCoversByTitle(ctx)
        val density = resources.displayMetrics.density
        fun dp(v: Float): Int = (v * density).toInt()
        val inkDefault = ThemeHelper.resolveColor(ctx, R.attr.rtInk)
        val mutedDefault = ThemeHelper.resolveColor(ctx, R.attr.rtMuted)
        val goldText = ContextCompat.getColor(ctx, R.color.readtrace_gold_text)

        val inflater = LayoutInflater.from(ctx)
        exhibitions.forEach { exhibition ->
            val item = inflater.inflate(R.layout.item_community_exhibition, exhibitionsContainer, false)

            val ownAvatar = if (CommunityRepository.isUserExhibition(exhibition.id)) CuratorAvatarManager.loadAvatarBitmap(ctx) else null
            item.findViewById<TextView>(R.id.exhibitionAuthorAvatar).apply {
                text = ""
                setPadding(0, 0, 0, 0)
                background = if (ownAvatar != null) {
                    android.graphics.drawable.BitmapDrawable(
                        resources,
                        CuratorAvatarManager.createCircularBitmap(ownAvatar),
                    )
                } else {
                    PixelAvatarHelper.createCircularDrawable(
                        context = ctx,
                        rawKeyOrGlyph = exhibition.authorAvatar,
                        fallbackSeed = exhibition.authorName,
                        sizeDp = 36,
                    )
                }
            }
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
                val resolvedCover = book.coverUrl?.takeIf { it.isNotBlank() } ?: localCoversByTitle[book.title.trim()]
                val coverFrame = EditorialCoverJacketHelper.buildCoverFrame(
                    context = ctx,
                    book = book,
                    index = slotIdx,
                    isDark = isDark,
                    resolvedCoverUrl = resolvedCover,
                    widthPx = LinearLayout.LayoutParams.MATCH_PARENT,
                    heightPx = dp(128f),
                    cornerDp = 9f,
                    showIndexBadge = true,
                )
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
