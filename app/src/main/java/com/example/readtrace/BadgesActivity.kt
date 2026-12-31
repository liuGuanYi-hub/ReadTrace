package com.example.readtrace

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.model.MilestoneBadge
import com.example.readtrace.util.FloatingBack
import com.example.readtrace.util.HapticFeedbackEngine
import com.example.readtrace.util.MilestoneBadgeHelper
import com.example.readtrace.util.MotionTokens
import com.example.readtrace.util.ThemeHelper
import com.example.readtrace.util.ViewAnimationHelper
import com.example.readtrace.widget.SealProgressRingView
import com.example.readtrace.widget.SealStampView

/**
 * 成就勋章（藏书印谱）展示页：
 * 顶部圆环总览 + 按「卷帙 / 笔札 / 藏界」三组陈列的双列篆印展柜。
 */
class BadgesActivity : AppCompatActivity() {

    private lateinit var databaseHelper: BookDatabaseHelper
    private lateinit var overallRing: SealProgressRingView
    private lateinit var overallHeadline: TextView
    private lateinit var overallPrompt: TextView
    private lateinit var dimensionSummary: TextView
    private lateinit var badgesContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_badges)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.badgesRoot)) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        databaseHelper = BookDatabaseHelper.getInstance(this)
        overallRing = findViewById(R.id.badgeOverallRing)
        overallHeadline = findViewById(R.id.badgeOverallHeadline)
        overallPrompt = findViewById(R.id.badgeOverallPrompt)
        dimensionSummary = findViewById(R.id.badgeDimensionSummary)
        badgesContainer = findViewById(R.id.badgesContainer)

        FloatingBack.install(this, lightInDayMode = true)

        renderBadges()

        ViewAnimationHelper.playPageEnter(
            view = findViewById(R.id.badgesContent),
            savedInstanceState = savedInstanceState,
        )
    }

    private fun renderBadges() {
        badgesContainer.removeAllViews()
        val badges = MilestoneBadgeHelper.calculateBadges(databaseHelper)
        val unlockedCount = badges.count { it.isUnlocked }
        val totalCount = badges.size

        overallRing.setProgress(unlockedCount, totalCount, animate = true)

        if (unlockedCount == totalCount && totalCount > 0) {
            overallHeadline.text = getString(R.string.badges_summary_all_done)
            overallPrompt.text = getString(R.string.badges_prompt_all_done)
        } else {
            overallHeadline.text = getString(R.string.badges_summary_progress, unlockedCount, totalCount)
            overallPrompt.text = getString(R.string.badges_prompt_remaining, (totalCount - unlockedCount).coerceAtLeast(0))
        }

        val groups = listOf(
            Triple("阅读数量", "卷帙", badges.filter { it.category == "阅读数量" }),
            Triple("摘录笔记", "笔札", badges.filter { it.category == "摘录笔记" }),
            Triple("收藏广度", "藏界", badges.filter { it.category == "收藏广度" }),
        ).filter { it.third.isNotEmpty() }

        dimensionSummary.text = groups.joinToString("  ·  ") { (_, shortName, items) ->
            "$shortName ${items.count { it.isUnlocked }}/${items.size}"
        }

        val inflater = LayoutInflater.from(this)
        var cardOrder = 0
        groups.forEachIndexed { groupIdx, (_, sectionName, items) ->
            badgesContainer.addView(buildSectionHeader(sectionName, items, isFirst = groupIdx == 0))

            // 奇数枚（如 3 枚）时先排前 2 枚为双列，最后 1 枚作全宽压轴印记，避免留空孤槽
            val pairItems = if (items.size % 2 == 1 && items.size >= 3) items.dropLast(1) else items
            val featuredItem = if (items.size % 2 == 1 && items.size >= 3) items.last() else null

            pairItems.chunked(2).forEachIndexed { rowIdx, pair ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        if (rowIdx > 0) topMargin = dp(10)
                    }
                }
                pair.forEachIndexed { colIdx, badge ->
                    val card = inflater.inflate(R.layout.item_badge_card, row, false)
                    bindCard(card, badge, isFeatured = false)
                    (card.layoutParams as LinearLayout.LayoutParams).apply {
                        if (colIdx == 0 && pair.size == 2) marginEnd = dp(5)
                        if (colIdx == 1) marginStart = dp(5)
                    }
                    animateCardIn(card, cardOrder++)
                    row.addView(card)
                }
                if (pair.size == 1) {
                    row.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f).apply { marginStart = dp(5) })
                }
                badgesContainer.addView(row)
            }

            if (featuredItem != null) {
                val card = inflater.inflate(R.layout.item_badge_featured, badgesContainer, false)
                bindCard(card, featuredItem, isFeatured = true)
                animateCardIn(card, cardOrder++)
                badgesContainer.addView(card)
            }
        }
    }

    private fun buildSectionHeader(title: String, items: List<MilestoneBadge>, isFirst: Boolean): View {
        val inkColor = ThemeHelper.resolveColor(this, R.attr.rtInk)
        val mutedColor = ThemeHelper.resolveColor(this, R.attr.rtMuted)
        val dividerColor = ColorUtils.setAlphaComponent(inkColor, 0x18)

        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(if (isFirst) 14 else 22)
                bottomMargin = dp(10)
                marginStart = dp(2)
                marginEnd = dp(2)
            }

            addView(TextView(context).apply {
                text = title
                textSize = 14.5f
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                letterSpacing = 0.08f
                setTextColor(inkColor)
            })

            addView(View(context).apply {
                setBackgroundColor(dividerColor)
            }, LinearLayout.LayoutParams(0, dp(1), 1f).apply {
                marginStart = dp(10)
                marginEnd = dp(10)
            })

            addView(TextView(context).apply {
                text = "${items.count { it.isUnlocked }} / ${items.size}"
                textSize = 12f
                setTextColor(mutedColor)
                letterSpacing = 0.04f
            })
        }
    }

    private fun bindCard(card: View, badge: MilestoneBadge, isFeatured: Boolean) {
        val tier = resolveTier(badge.id)
        val isDark = ThemeHelper.isDarkMode(this)
        val tierColor = if (isDark) tier.darkColor else tier.lightColor
        val mutedColor = ThemeHelper.resolveColor(this, R.attr.rtMuted)

        card.findViewById<SealStampView>(R.id.badgeSealView)
            .bind(badge.iconEmoji, tier, badge.isUnlocked)
        card.findViewById<TextView>(R.id.badgeTitle).text = badge.title

        if (isFeatured) {
            card.findViewById<TextView>(R.id.badgeDescription).text = badge.description
        }

        val tierLabel = card.findViewById<TextView>(R.id.badgeTierLabel)
        val progressBar = card.findViewById<ProgressBar>(R.id.badgeProgressBar)

        if (badge.isUnlocked) {
            tierLabel.text = getString(R.string.badge_tier_sealed, tier.label)
            tierLabel.setTextColor(tierColor)
            progressBar.visibility = View.GONE
            card.alpha = 1f
        } else {
            tierLabel.text = "${badge.currentProgress} / ${badge.maxProgress}"
            tierLabel.setTextColor(mutedColor)
            val pct = if (badge.maxProgress > 0) (badge.currentProgress * 100) / badge.maxProgress else 0
            progressBar.progress = pct
            progressBar.visibility = View.VISIBLE
            card.alpha = 0.88f
        }

        card.setOnClickListener {
            ViewAnimationHelper.playCardBounce(it)
            HapticFeedbackEngine.lightClick(this)
        }
    }

    private fun resolveTier(badgeId: String): SealStampView.Tier = when (badgeId) {
        "finish_1", "notes_1", "books_10" -> SealStampView.Tier.CINNABAR
        "finish_5", "notes_10", "categories_3" -> SealStampView.Tier.PINE
        "finish_10" -> SealStampView.Tier.BRONZE
        "finish_30", "notes_50", "high_rating_5" -> SealStampView.Tier.GOLD
        else -> SealStampView.Tier.CINNABAR
    }

    private fun animateCardIn(view: View, index: Int) {
        val targetAlpha = view.alpha
        view.alpha = 0f
        view.translationY = dp(10).toFloat()
        view.animate()
            .alpha(targetAlpha)
            .translationY(0f)
            .setStartDelay(40L + index * 35L)
            .setDuration(MotionTokens.Duration.STANDARD)
            .setInterpolator(MotionTokens.Easing.ENTER)
            .start()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        fun createIntent(context: Context): Intent =
            Intent(context, BadgesActivity::class.java)
    }
}
