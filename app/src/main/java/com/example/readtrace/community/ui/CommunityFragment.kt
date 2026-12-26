package com.example.readtrace.community.ui

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.example.readtrace.R
import com.example.readtrace.community.repository.CommunityRepository
import com.example.readtrace.config.FeatureFlags
import com.example.readtrace.ui.common.runOnIo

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

        val inflater = LayoutInflater.from(ctx)
        exhibitions.forEach { exhibition ->
            val item = inflater.inflate(R.layout.item_community_exhibition, exhibitionsContainer, false)

            item.findViewById<TextView>(R.id.exhibitionAuthorAvatar).text = com.example.readtrace.util.SealGlyphHelper.resolveAvatarGlyph(exhibition.authorAvatar, exhibition.authorName.trim().take(1).ifEmpty { "阅" })
            item.findViewById<TextView>(R.id.exhibitionAuthorName).text = exhibition.authorName
            item.findViewById<TextView>(R.id.exhibitionDate).text = exhibition.createdAt
            item.findViewById<TextView>(R.id.exhibitionTitle).text = exhibition.title
            item.findViewById<TextView>(R.id.exhibitionDesc).text = exhibition.themeDescription

            val tagsText = if (exhibition.tags.isNotEmpty()) {
                exhibition.tags.joinToString(" ") { "#$it" }
            } else ""
            item.findViewById<TextView>(R.id.exhibitionTags).text = tagsText

            val likeBtn = item.findViewById<TextView>(R.id.exhibitionLikeBtn)
            fun bindLikeState(liked: Boolean) {
                val iconRes = if (liked) R.drawable.ic_heart_filled else R.drawable.ic_heart_outline
                val icon = ContextCompat.getDrawable(ctx, iconRes)?.mutate()
                val sizePx = (15 * resources.displayMetrics.density).toInt()
                icon?.setBounds(0, 0, sizePx, sizePx)
                likeBtn.setCompoundDrawablesRelative(icon, null, null, null)
                likeBtn.text = if (liked) "已喜欢" else "喜欢"
                likeBtn.setTextColor(
                    com.example.readtrace.util.ThemeHelper.resolveColor(ctx, if (liked) R.attr.rtGoldAccent else R.attr.rtInk),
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
                val sizePx = (15 * resources.displayMetrics.density).toInt()
                commentIcon?.setBounds(0, 0, sizePx, sizePx)
                setCompoundDrawablesRelative(commentIcon, null, null, null)
                text = "${exhibition.commentCount}"
                setOnClickListener {
                    startActivity(ExhibitionDetailActivity.createIntent(ctx, exhibition.id))
                }
            }

            // 展品微缩胶囊流
            val booksContainer = item.findViewById<LinearLayout>(R.id.exhibitionBooksContainer)
            booksContainer.removeAllViews()
            val density = resources.displayMetrics.density
            fun dp(v: Int) = (v * density).toInt()
            exhibition.curatedBooks.take(3).forEach { book ->
                val pill = TextView(ctx).apply {
                    text = "${book.mediaType.emoji} ${book.title} ★${book.rating?.div(2.0) ?: "-"}"
                    textSize = 11f
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    setBackgroundResource(R.drawable.bg_status_pill)
                    setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(ctx, R.attr.rtInk))
                }
                val p = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = dp(6) }
                booksContainer.addView(pill, p)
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
