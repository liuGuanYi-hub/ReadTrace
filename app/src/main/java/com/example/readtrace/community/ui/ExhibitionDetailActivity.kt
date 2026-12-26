package com.example.readtrace.community.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.readtrace.R
import com.example.readtrace.auth.CloudAuthManager
import com.example.readtrace.auth.RemoteAuthProviders
import com.example.readtrace.community.model.CommunityExhibition
import com.example.readtrace.community.repository.CommunityRepository
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.sync.RemoteSyncClient
import com.example.readtrace.ui.CloudAuthActivity
import com.example.readtrace.util.AppExecutors
import com.example.readtrace.util.CoverImageHelper
import com.example.readtrace.util.DimensionalScoringEngine
import com.example.readtrace.util.FloatingBack
import com.example.readtrace.util.HapticFeedbackEngine
import com.example.readtrace.util.ThemeHelper
import com.example.readtrace.util.ViewAnimationHelper
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

class ExhibitionDetailActivity : AppCompatActivity() {

    private lateinit var detailAvatar: TextView
    private lateinit var detailAuthor: TextView
    private lateinit var detailDate: TextView
    private lateinit var detailTitle: TextView
    private lateinit var detailDesc: TextView
    private lateinit var detailTagsRow: LinearLayout
    private lateinit var detailWorksCountPill: TextView
    private lateinit var detailLikeBtn: TextView
    private lateinit var booksListContainer: LinearLayout
    private lateinit var commentsContainer: LinearLayout
    private lateinit var commentInput: EditText
    private lateinit var commentSendBtn: TextView

    private var exhibition: CommunityExhibition? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_exhibition_detail)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.exhibitionDetailRoot)) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        val exhibitionId = intent.getStringExtra(EXTRA_EXHIBITION_ID).orEmpty()
        exhibition = CommunityRepository.getExhibitionById(exhibitionId)
        if (exhibition == null) {
            Toast.makeText(this, "展览不存在", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        bindViews()
        renderExhibitionInfo()
        renderBooksList()
        renderComments()
    }

    private fun bindViews() {
        detailAvatar = findViewById(R.id.detailAvatar)
        detailAuthor = findViewById(R.id.detailAuthor)
        detailDate = findViewById(R.id.detailDate)
        detailTitle = findViewById(R.id.detailTitle)
        detailDesc = findViewById(R.id.detailDesc)
        detailTagsRow = findViewById(R.id.detailTagsRow)
        detailWorksCountPill = findViewById(R.id.detailWorksCountPill)
        detailLikeBtn = findViewById(R.id.detailLikeBtn)
        booksListContainer = findViewById(R.id.detailBooksListContainer)
        commentsContainer = findViewById(R.id.detailCommentsContainer)
        commentInput = findViewById(R.id.commentInput)
        commentSendBtn = findViewById(R.id.commentSendBtn)

        FloatingBack.install(this, lightInDayMode = true)

        findViewById<View>(R.id.detail3DExploreBtn).setOnClickListener {
            val ex = exhibition ?: return@setOnClickListener
            startActivity(CommunityGalleryActivity.createIntent(this, ex.id))
        }

        findViewById<View>(R.id.detailShareBtn).setOnClickListener {
            val ex = exhibition ?: return@setOnClickListener
            createExhibitionShareLink(ex)
        }

        detailLikeBtn.setOnClickListener {
            val ex = exhibition ?: return@setOnClickListener
            CommunityRepository.toggleLike(ex.id, this)
            updateLikeButton(ex.isLiked)
        }

        commentSendBtn.setOnClickListener {
            val ex = exhibition ?: return@setOnClickListener
            val content = commentInput.text.toString().trim()
            if (content.isEmpty()) {
                Toast.makeText(this, "请输入评论内容", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            CommunityRepository.addComment(ex.id, "本地访客", content, this)
            commentInput.setText("")
            Toast.makeText(this, "留言已发送", Toast.LENGTH_SHORT).show()
            renderComments()
        }
    }

    private fun createExhibitionShareLink(ex: CommunityExhibition) {
        if (!CloudAuthManager.isLoggedIn(this)) {
            Toast.makeText(this, "请先登录云端账号后再生成在线分享链接", Toast.LENGTH_SHORT).show()
            startActivity(Intent(this, CloudAuthActivity::class.java))
            return
        }
        val baseUrl = CloudAuthManager.activeBaseUrl(this)
        val client = RemoteAuthProviders.syncClient(baseUrl) ?: return
        val snapshot = JSONObject().apply {
            put("authorName", ex.authorName)
            put("themeDescription", ex.themeDescription)
            put("tags", JSONArray(ex.tags))
            put(
                "curatedBooks",
                JSONArray().apply {
                    ex.curatedBooks.forEach { b ->
                        put(
                            JSONObject().apply {
                                put("title", b.title)
                                put("author", b.author.orEmpty())
                                put("category", b.category.orEmpty())
                                if (b.rating != null) put("rating", b.rating)
                                val safeCover = b.coverUrl?.trim()?.takeIf {
                                    it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
                                }
                                if (safeCover != null) put("coverUrl", safeCover)
                                put("shortComment", b.shortComment.orEmpty())
                                put("review", b.review.orEmpty())
                            },
                        )
                    }
                },
            )
        }
        Toast.makeText(this, "正在生成只读分享链接…", Toast.LENGTH_SHORT).show()
        AppExecutors.io.execute {
            val first = client.createShareLink(
                accessToken = CloudAuthManager.accessToken(this),
                shareType = "exhibition",
                targetSyncId = ex.id,
                title = ex.title,
                snapshotJson = snapshot,
            )
            val res = if (first is RemoteSyncClient.Result.Failure && first.httpCode == 401 && CloudAuthManager.refreshSessionSync(this)) {
                client.createShareLink(
                    accessToken = CloudAuthManager.accessToken(this),
                    shareType = "exhibition",
                    targetSyncId = ex.id,
                    title = ex.title,
                    snapshotJson = snapshot,
                )
            } else {
                first
            }
            AppExecutors.onMain {
                if (isFinishing || isDestroyed) return@onMain
                when (res) {
                    is RemoteSyncClient.Result.Success -> {
                        val fullUrl = baseUrl.trimEnd('/') + res.data.sharePath
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                        cm?.setPrimaryClip(android.content.ClipData.newPlainText("ReadTrace Share", fullUrl))
                        Toast.makeText(this, "已复制只读链接（可在「云端账号」随时撤销）", Toast.LENGTH_LONG).show()
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, "阅痕展厅｜${ex.title}\n$fullUrl")
                        }
                        startActivity(Intent.createChooser(shareIntent, "分享展厅只读链接"))
                    }
                    is RemoteSyncClient.Result.Failure -> {
                        Toast.makeText(this, "生成失败：${res.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun renderExhibitionInfo() {
        val ex = exhibition ?: return
        detailAvatar.text = com.example.readtrace.util.SealGlyphHelper.resolveAvatarGlyph(ex.authorAvatar, ex.authorName.trim().take(1).ifEmpty { "阅" })
        detailAuthor.text = ex.authorName
        detailDate.text = "发布于 ${ex.createdAt} · 已收录 ${curatedDaysLabel(ex.createdAt)}"
        detailTitle.text = ex.title
        detailDesc.text = ex.themeDescription
        detailWorksCountPill.text = "${ex.curatedBooks.size} 部"
        updateLikeButton(ex.isLiked)

        detailTagsRow.removeAllViews()
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val tags = ex.tags.filter { it.isNotBlank() }.take(5)
        detailTagsRow.visibility = if (tags.isEmpty()) View.GONE else View.VISIBLE
        tags.forEach { tag ->
            detailTagsRow.addView(
                TextView(this).apply {
                    text = "# $tag"
                    textSize = 11f
                    setTextColor(ThemeHelper.resolveColor(this@ExhibitionDetailActivity, R.attr.rtMuted))
                    setBackgroundResource(R.drawable.bg_status_pill)
                    setPadding(dp(9), dp(3), dp(9), dp(3))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { marginEnd = dp(6) }
                },
            )
        }
    }

    private fun updateLikeButton(liked: Boolean) {
        detailLikeBtn.text = if (liked) "已喜欢" else "喜欢"
        detailLikeBtn.setBackgroundResource(if (liked) R.drawable.bg_auth_primary_btn else R.drawable.bg_secondary_button)
        detailLikeBtn.setTextColor(
            ThemeHelper.resolveColor(this, if (liked) R.attr.rtPrimaryBtnText else R.attr.rtInk),
        )
    }

    /**
     * V3：把「策展于某日」补成「已收录 N 天」——这是**完全真实**的数据（直接从 createdAt 推算），
     * 用来替代原先那些无法溯源的社交证明数字。解析失败时退化为「—」，不抛异常。
     */
    private fun curatedDaysLabel(createdAt: String): String = runCatching {
        val dt = LocalDateTime.parse(createdAt, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        "${ChronoUnit.DAYS.between(dt, LocalDateTime.now()).coerceAtLeast(0)} 天"
    }.getOrDefault("—")

    private fun renderBooksList() {
        booksListContainer.removeAllViews()
        val density = resources.displayMetrics.density
        fun dp(v: Float): Int = (v * density).toInt()
        val inflater = LayoutInflater.from(this)
        val isDark = ThemeHelper.isDarkMode(this)

        val ex = exhibition ?: return
        val cachedBooks = BookDatabaseHelper.getInstance(this).getCachedBooks()
        val localCoversByTitle = cachedBooks.asSequence()
            .mapNotNull { b ->
                val url = b.coverUrl?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                b.title.trim() to url
            }
            .toMap()
        val savedTitles = cachedBooks.map { it.title.trim().lowercase(Locale.ROOT) }.toMutableSet()

        // 典雅书衣渐变色板（无封面图时呈现画册级排印封面）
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

        val cornerRadiusPx = dp(9f).toFloat()

        // 展厅作品数为策展小集合（通常 ≤10 部），加单次渲染上限防止极端数据膨胀
        ex.curatedBooks.take(MAX_RENDERED_BOOKS).forEachIndexed { idx, book ->
            val card = inflater.inflate(R.layout.item_exhibition_work_card, booksListContainer, false)
            val coverFrame = card.findViewById<View>(R.id.workCoverFrame)
            val coverPlaceholder = card.findViewById<View>(R.id.workCoverPlaceholder)
            val placeholderTitle = card.findViewById<TextView>(R.id.workPlaceholderTitle)
            val placeholderRule = card.findViewById<View>(R.id.workPlaceholderRule)
            val placeholderAuthor = card.findViewById<TextView>(R.id.workPlaceholderAuthor)
            val coverImage = card.findViewById<ImageView>(R.id.workCoverImage)
            val indexBadge = card.findViewById<TextView>(R.id.workIndexBadge)
            val titleView = card.findViewById<TextView>(R.id.workTitle)
            val ratingView = card.findViewById<TextView>(R.id.workRating)
            val metaView = card.findViewById<TextView>(R.id.workMeta)
            val quoteContainer = card.findViewById<View>(R.id.workQuoteContainer)
            val quoteView = card.findViewById<TextView>(R.id.workQuote)
            val saveBtn = card.findViewById<TextView>(R.id.workSaveBtn)

            // 封面容器圆角裁切
            coverFrame.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, cornerRadiusPx)
                }
            }
            coverFrame.clipToOutline = true

            // 典雅书衣排印兜底
            val (gradColors, inkColor) = (if (isDark) editionPalettesNight else editionPalettesDay)[idx % 4]
            coverPlaceholder.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, gradColors).apply {
                cornerRadius = cornerRadiusPx
                setStroke(dp(0.6f).coerceAtLeast(1), if (isDark) 0x22FFFFFF else 0x1A1E1D1B)
            }
            placeholderTitle.text = book.title
            placeholderTitle.setTextColor(inkColor)
            placeholderRule.setBackgroundColor(inkColor)
            placeholderRule.alpha = 0.45f
            placeholderAuthor.text = book.author?.takeIf { it.isNotBlank() } ?: "精选"
            placeholderAuthor.setTextColor(inkColor)
            placeholderAuthor.alpha = 0.72f

            // 加载真实封面（优先本机缓存，无缝回退典雅书衣）
            val resolvedCover = book.coverUrl?.takeIf { it.isNotBlank() }
                ?: localCoversByTitle[book.title.trim()]
            if (!resolvedCover.isNullOrBlank()) {
                CoverImageHelper.loadCover(coverImage, resolvedCover, placeholderView = coverPlaceholder)
            } else {
                coverImage.setImageDrawable(null)
                coverImage.visibility = View.GONE
                coverPlaceholder.visibility = View.VISIBLE
            }

            // 左上角半透明编号徽章
            indexBadge.text = String.format(Locale.US, "%02d", idx + 1)
            indexBadge.background = GradientDrawable().apply {
                cornerRadius = dp(5f).toFloat()
                setColor(Color.argb(if (isDark) 168 else 148, 22, 20, 18))
            }

            titleView.text = book.title
            val score = book.rating
            if (score != null && score > 0.0) {
                ratingView.visibility = View.VISIBLE
                ratingView.text = "★ ${DimensionalScoringEngine.formatScore(score)}"
            } else {
                ratingView.visibility = View.GONE
            }

            val metaParts = listOfNotNull(
                book.author?.takeIf { it.isNotBlank() } ?: "未知创作者",
                book.category?.takeIf { it.isNotBlank() },
                book.mediaType.displayName,
            )
            metaView.text = metaParts.joinToString(" · ")

            val commentText = book.shortComment?.trim()?.takeIf { it.isNotEmpty() }
                ?: book.review?.trim()?.takeIf { it.isNotEmpty() }
            if (commentText != null) {
                quoteContainer.visibility = View.VISIBLE
                quoteView.text = commentText
            } else {
                quoteContainer.visibility = View.GONE
            }

            // 点击封面直达 2.5D 沉浸展台
            coverFrame.setOnClickListener {
                HapticFeedbackEngine.lightClick(this)
                startActivity(CommunityGalleryActivity.createIntent(this, ex.id))
            }

            // 「收入书架」与「已在藏库」状态联动
            val normTitle = book.title.trim().lowercase(Locale.ROOT)
            fun bindSaveState(alreadySaved: Boolean) {
                if (alreadySaved) {
                    saveBtn.text = "✓ 已在藏库"
                    saveBtn.setBackgroundResource(R.drawable.bg_status_pill)
                    saveBtn.setTextColor(ThemeHelper.resolveColor(this@ExhibitionDetailActivity, R.attr.rtMuted))
                    saveBtn.isEnabled = false
                } else {
                    saveBtn.text = "+ 收入书架"
                    saveBtn.setBackgroundResource(R.drawable.bg_auth_primary_btn)
                    saveBtn.setTextColor(ThemeHelper.resolveColor(this@ExhibitionDetailActivity, R.attr.rtPrimaryBtnText))
                    saveBtn.isEnabled = true
                }
            }
            bindSaveState(normTitle in savedTitles)
            saveBtn.setOnClickListener {
                if (normTitle in savedTitles) return@setOnClickListener
                val saved = CommunityRepository.saveBookToLocalShelf(this@ExhibitionDetailActivity, book)
                if (saved) {
                    HapticFeedbackEngine.stampImpact(this@ExhibitionDetailActivity)
                    savedTitles.add(normTitle)
                    bindSaveState(true)
                    Toast.makeText(this@ExhibitionDetailActivity, "已将《${book.title}》收入藏库", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@ExhibitionDetailActivity, "已在藏库中或转存失败", Toast.LENGTH_SHORT).show()
                }
            }
            ViewAnimationHelper.attachSpringTouch(saveBtn)
            booksListContainer.addView(card)
        }
    }

    private fun renderComments() {
        commentsContainer.removeAllViews()
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val ex = exhibition ?: return
        val comments = CommunityRepository.getComments(ex.id)
        if (comments.isEmpty()) {
            val empty = TextView(this).apply {
                text = "暂无留言"
                textSize = 13f
                setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(context, R.attr.rtMuted))
                setPadding(dp(8), dp(8), dp(8), dp(8))
            }
            commentsContainer.addView(empty)
            return
        }

        // 留言区按最近上限渲染，避免超长展览留言列表撑爆 ScrollView 布局测量
        comments.take(MAX_RENDERED_COMMENTS).forEach { comment ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_glass_panel_soft)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(8) }

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }

            val avatar = TextView(this).apply {
                text = com.example.readtrace.util.SealGlyphHelper.resolveAvatarGlyph(comment.userAvatar, comment.userName.trim().take(1).ifEmpty { "阅" })
                textSize = 14f
            }
            val name = TextView(this).apply {
                text = comment.userName
                textSize = 12f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(context, R.attr.rtInk))
                setPadding(dp(6), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val date = TextView(this).apply {
                text = comment.createdAt
                textSize = 11f
                setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(context, R.attr.rtMuted))
            }
            row.addView(avatar)
            row.addView(name)
            row.addView(date)
            card.addView(row)

            val body = TextView(this).apply {
                text = comment.content
                textSize = 13f
                setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(context, R.attr.rtInk))
                setPadding(0, 8, 0, 0)
            }
            card.addView(body)

            commentsContainer.addView(card, lp)
        }
    }

    companion object {
        private const val EXTRA_EXHIBITION_ID = "com.example.readtrace.extra.EXHIBITION_ID"
        private const val MAX_RENDERED_BOOKS = 60
        private const val MAX_RENDERED_COMMENTS = 80

        fun createIntent(context: Context, exhibitionId: String): Intent =
            Intent(context, ExhibitionDetailActivity::class.java).apply {
                putExtra(EXTRA_EXHIBITION_ID, exhibitionId)
            }
    }
}
