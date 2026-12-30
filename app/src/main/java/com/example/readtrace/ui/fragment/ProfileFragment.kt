package com.example.readtrace.ui.fragment

import android.content.Intent
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.Fragment
import com.example.readtrace.BackupActivity
import com.example.readtrace.BadgesActivity
import com.example.readtrace.R
import com.example.readtrace.TrashActivity
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.model.BookMindprint
import com.example.readtrace.ui.common.runOnSerial
import com.example.readtrace.util.AppThemeStyle
import com.example.readtrace.util.MilestoneBadgeHelper
import com.example.readtrace.util.QuietMode
import com.example.readtrace.util.ThemeHelper
import com.example.readtrace.util.ThemeTransitionPlayer
import com.example.readtrace.util.ViewAnimationHelper
import com.example.readtrace.widget.MindprintRadarView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ProfileFragment : Fragment() {

    private lateinit var databaseHelper: BookDatabaseHelper
    private lateinit var accountManager: com.example.readtrace.auth.CuratorAccountManager

    private lateinit var profileCuratorPassCard: com.example.readtrace.widget.CuratorPassCardView
    private lateinit var btnProfileAuthAction: TextView
    private lateinit var btnProfileSyncVault: View
    private lateinit var vProfileSyncDot: View
    private lateinit var tvProfileSyncStatusText: TextView
    private lateinit var btnProfileSyncNow: TextView

    private lateinit var profileSummaryText: TextView
    private lateinit var tvStatAnalyzedCount: TextView
    private lateinit var tvStatBadgeCount: TextView
    private lateinit var statBadgeCell: View

    private lateinit var annualPersonaPanel: View
    private lateinit var tvPersonaCountPill: TextView
    private lateinit var annualPersonaBadge: TextView
    private lateinit var annualPersonaDesc: TextView
    private lateinit var annualMindprintRadar: MindprintRadarView
    private lateinit var layoutPersonaMetrics: LinearLayout

    private lateinit var profileBadgePanel: View
    private lateinit var profileBadgeSummary: TextView
    private lateinit var profileBackupPanel: View
    private lateinit var profileTrashPanel: View

    private lateinit var profileScrollView: android.widget.ScrollView
    private var pendingScrollY: Int = 0
    private val accountListener: (com.example.readtrace.model.CuratorAccount?) -> Unit = { acc ->
        if (isAdded && acc != null && ::profileCuratorPassCard.isInitialized) {
            profileCuratorPassCard.bind(acc, accountManager.authStatus)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View? {
        return inflater.inflate(R.layout.fragment_profile, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        databaseHelper = BookDatabaseHelper.getInstance(requireContext())
        accountManager = com.example.readtrace.auth.CuratorAccountManager.getInstance(requireContext())

        profileScrollView = view.findViewById(R.id.profileScrollView)
        pendingScrollY = savedInstanceState?.getInt(KEY_PROFILE_SCROLL_Y, 0) ?: 0

        initViews(view)
        setupListeners()
        accountManager.addAccountListener(accountListener)

        // 切换全局主题或配置重建后恢复滚动位置，原地停在主题选择卡处
        if (pendingScrollY > 0) {
            val targetY = pendingScrollY
            pendingScrollY = 0
            profileScrollView.post {
                if (isAdded) profileScrollView.scrollTo(0, targetY)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::profileScrollView.isInitialized) {
            outState.putInt(KEY_PROFILE_SCROLL_Y, profileScrollView.scrollY)
        }
    }

    override fun onDestroyView() {
        if (::accountManager.isInitialized) {
            accountManager.removeAccountListener(accountListener)
        }
        super.onDestroyView()
    }

    override fun onResume() {
        super.onResume()
        view?.let { bindVersionInfo(it) }
        refreshProfileDataAsync()
    }

    /** 个人页聚合查询较重（年度人格跨表聚合），走全局串行队列并由 runOnSerial 判活回主线程 */
    private fun refreshProfileDataAsync() {
        runOnSerial(
            work = {
                val allBooks = databaseHelper.getCachedBooks()
                val persona = databaseHelper.getAnnualMindprintPersona()
                val badges = MilestoneBadgeHelper.calculateBadges(databaseHelper)
                Triple(allBooks, persona, badges)
            },
            then = { (allBooks, persona, badges) ->
                renderProfileData(allBooks, persona, badges)
            },
        )
    }

    private fun renderProfileData(
        allBooks: List<com.example.readtrace.model.Book>,
        persona: com.example.readtrace.model.ReadingPersona?,
        badges: List<com.example.readtrace.model.MilestoneBadge>,
    ) {
        val ctx = context ?: return
        val unlockedCount = badges.count { it.isUnlocked }

        profileSummaryText.text = allBooks.size.toString()
        tvStatAnalyzedCount.text = (persona?.finishedBooksCount ?: 0).toString()
        tvStatBadgeCount.text = "$unlockedCount/${badges.size}"
        profileBadgeSummary.text = "$unlockedCount / ${badges.size}"

        // 先对账云端会话：若 Token 失效或已切服但通行卡仍残留 CLOUD-*，立即恢复访客态
        com.example.readtrace.auth.CloudAuthManager.reconcileStaleCloudPass(ctx)
        // 渲染策展人通行卡与认证状态
        val account = accountManager.currentAccount ?: com.example.readtrace.model.CuratorAccount()
        val authStatus = accountManager.authStatus
        profileCuratorPassCard.bind(account, authStatus)

        btnProfileAuthAction.text = if (authStatus == com.example.readtrace.model.AuthStatus.AUTHENTICATED) {
            "账号"
        } else {
            "登录账号"
        }

        val isDark = ThemeHelper.isDarkMode(ctx)
        val cloudLoggedIn = com.example.readtrace.auth.CloudAuthManager.isLoggedIn(ctx)
        val dotColor: Int
        when {
            cloudLoggedIn -> {
                val cloudErr = com.example.readtrace.auth.CloudAuthManager.lastSyncError(ctx)
                val cloudSyncAt = com.example.readtrace.auth.CloudAuthManager.lastSyncAt(ctx)
                val cursor = com.example.readtrace.auth.CloudAuthManager.lastCursor(ctx)
                when {
                    !cloudErr.isNullOrBlank() -> {
                        dotColor = ContextCompat.getColor(ctx, R.color.readtrace_danger)
                        tvProfileSyncStatusText.text = "云端同步异常 · 点按查看"
                    }
                    cloudSyncAt > 0L -> {
                        dotColor = if (isDark) 0xFF63B3A3.toInt() else 0xFF2E6A5E.toInt()
                        val dateStr = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(cloudSyncAt))
                        tvProfileSyncStatusText.text = "已同步 · $dateStr · #$cursor"
                    }
                    else -> {
                        dotColor = if (isDark) 0xFFD4A054.toInt() else 0xFFC0862E.toInt()
                        tvProfileSyncStatusText.text = "云端已登录 · 点右侧同步"
                    }
                }
                btnProfileSyncNow.text = "同步"
            }
            account.lastSyncTime > 0L -> {
                dotColor = if (isDark) 0xFF63B3A3.toInt() else 0xFF2E6A5E.toInt()
                val dateStr = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(account.lastSyncTime))
                tvProfileSyncStatusText.text = "WebDAV · $dateStr"
                btnProfileSyncNow.text = "立即同步"
            }
            else -> {
                dotColor = ThemeHelper.resolveColor(ctx, R.attr.rtMuted)
                tvProfileSyncStatusText.text = "未开启云同步 · 登录邮箱同步"
                btnProfileSyncNow.text = "去开启"
            }
        }
        vProfileSyncDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(dotColor)
        }

        if (persona != null) {
            annualPersonaPanel.visibility = View.VISIBLE
            tvPersonaCountPill.text = "${persona.finishedBooksCount} 部"
            annualPersonaBadge.text = persona.personaTitle
            annualPersonaDesc.text = persona.personaDesc
            annualMindprintRadar.showVertexScores = false
            annualMindprintRadar.setMindprint(persona.avgMindprint, animate = false)
            renderPersonaMetricBars(persona.avgMindprint)
        } else {
            annualPersonaPanel.visibility = View.GONE
        }
    }

    /** 右侧六维指标栏：按分数突出最强两项，以 Apple Health 级细进度条提升可读性与层级 */
    private fun renderPersonaMetricBars(mindprint: BookMindprint) {
        val ctx = context ?: return
        val density = resources.displayMetrics.density
        fun dp(v: Float): Int = (v * density).toInt()

        val inkColor = ThemeHelper.resolveColor(ctx, R.attr.rtInk)
        val mutedColor = ThemeHelper.resolveColor(ctx, R.attr.rtMuted)
        val accentText = ThemeHelper.resolveColor(ctx, R.attr.rtAccentText)
        val trackColor = ColorUtils.setAlphaComponent(inkColor, if (ThemeHelper.isDarkMode(ctx)) 0x1F else 0x12)
        val secondaryBarColor = ColorUtils.setAlphaComponent(inkColor, if (ThemeHelper.isDarkMode(ctx)) 0x62 else 0x4D)

        val entries = listOf(
            "思想" to mindprint.depthScore.coerceIn(0.0, 10.0),
            "文笔" to mindprint.artistryScore.coerceIn(0.0, 10.0),
            "情感" to mindprint.emotionScore.coerceIn(0.0, 10.0),
            "逻辑" to mindprint.logicScore.coerceIn(0.0, 10.0),
            "门槛" to mindprint.difficultyScore.coerceIn(0.0, 10.0),
            "治愈" to mindprint.healingScore.coerceIn(0.0, 10.0),
        )
        val topThreshold = entries.map { it.second }.sortedDescending().getOrElse(1) { 10.0 }

        layoutPersonaMetrics.removeAllViews()
        entries.forEachIndexed { idx, (label, score) ->
            val isTop = score >= topThreshold && score > 0.0
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (idx > 0) topMargin = dp(8f)
                }
            }

            val topLine = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            topLine.addView(
                TextView(ctx).apply {
                    text = label
                    textSize = 12.5f
                    setTextColor(if (isTop) inkColor else mutedColor)
                    typeface = if (isTop) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.DEFAULT
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                },
            )
            topLine.addView(
                TextView(ctx).apply {
                    text = String.format(Locale.getDefault(), "%.1f", score)
                    textSize = 13.5f
                    fontFeatureSettings = "tnum"
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(if (isTop) accentText else inkColor)
                },
            )
            row.addView(topLine)

            val fraction = (score / 10.0).toFloat().coerceIn(0.05f, 1f)
            val track = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                weightSum = 1f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(3.5f),
                ).apply {
                    topMargin = dp(3.5f)
                }
                background = GradientDrawable().apply {
                    cornerRadius = dp(4f).toFloat()
                    setColor(trackColor)
                }
            }
            val barFill = View(ctx).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(4f).toFloat()
                    setColor(if (isTop) accentText else secondaryBarColor)
                }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, fraction)
            }
            val barSpacer = View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, (1f - fraction).coerceAtLeast(0f))
            }
            track.addView(barFill)
            track.addView(barSpacer)
            row.addView(track)
            layoutPersonaMetrics.addView(row)
        }
    }

    private fun initViews(view: View) {
        profileCuratorPassCard = view.findViewById(R.id.profileCuratorPassCard)
        btnProfileAuthAction = view.findViewById(R.id.btnProfileAuthAction)
        btnProfileSyncVault = view.findViewById(R.id.btnProfileSyncVault)
        vProfileSyncDot = view.findViewById(R.id.vProfileSyncDot)
        tvProfileSyncStatusText = view.findViewById(R.id.tvProfileSyncStatusText)
        btnProfileSyncNow = view.findViewById(R.id.btnProfileSyncNow)

        profileSummaryText = view.findViewById(R.id.profileSummaryText)
        tvStatAnalyzedCount = view.findViewById(R.id.tvStatAnalyzedCount)
        tvStatBadgeCount = view.findViewById(R.id.tvStatBadgeCount)
        statBadgeCell = view.findViewById(R.id.statBadgeCell)

        annualPersonaPanel = view.findViewById(R.id.annualPersonaPanel)
        tvPersonaCountPill = view.findViewById(R.id.tvPersonaCountPill)
        annualPersonaBadge = view.findViewById(R.id.annualPersonaBadge)
        annualPersonaDesc = view.findViewById(R.id.annualPersonaDesc)
        annualMindprintRadar = view.findViewById(R.id.annualMindprintRadar)
        layoutPersonaMetrics = view.findViewById(R.id.layoutPersonaMetrics)

        profileBadgePanel = view.findViewById(R.id.profileBadgePanel)
        profileBadgeSummary = view.findViewById(R.id.profileBadgeSummary)
        profileBackupPanel = view.findViewById(R.id.profileBackupPanel)
        profileTrashPanel = view.findViewById(R.id.profileTrashPanel)

        view.findViewById<ImageView>(R.id.ivProfileAppLogo)?.apply {
            val radiusPx = 8f * resources.displayMetrics.density
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, outline: Outline) {
                    outline.setRoundRect(0, 0, v.width, v.height, radiusPx)
                }
            }
            clipToOutline = true
        }

        bindVersionInfo(view)
        ViewAnimationHelper.attachSpringTouch(btnProfileAuthAction)
    }

    private fun bindVersionInfo(view: View) {
        val versionText = view.findViewById<TextView>(R.id.profileVersionText)
        val versionBadge = view.findViewById<TextView>(R.id.profileChangelogVersionBadge)
        val footerText = view.findViewById<TextView>(R.id.profileVersionBadge)
        runCatching {
            val info = requireContext().packageManager
                .getPackageInfo(requireContext().packageName, 0)
            info.versionName.orEmpty()
        }.onSuccess { ver ->
            val cachedNew = com.example.readtrace.update.AppUpdateManager.getCachedNewVersionLabel(requireContext())
            if (cachedNew != null) {
                versionBadge?.text = "发现新版 $cachedNew"
                versionBadge?.setTextColor(ThemeHelper.resolveColor(requireContext(), R.attr.rtAccentText))
            } else {
                versionBadge?.text = if (ver.isNotBlank()) "v$ver" else ""
                versionBadge?.setTextColor(ThemeHelper.resolveColor(requireContext(), R.attr.rtMuted))
            }
            versionText?.text = "本地优先"
            footerText?.text = if (ver.isNotBlank()) "阅痕 ReadTrace v$ver" else "阅痕 ReadTrace"
        }.onFailure {
            versionText?.text = "本地优先"
            footerText?.text = "阅痕 ReadTrace"
        }
    }

    private fun setupListeners() {
        val openAuthOrEdit = {
            val ctx = requireContext()
            when {
                com.example.readtrace.auth.CloudAuthManager.isLoggedIn(ctx) ->
                    startActivity(Intent(ctx, com.example.readtrace.ui.CloudAuthActivity::class.java))
                accountManager.authStatus == com.example.readtrace.model.AuthStatus.AUTHENTICATED ->
                    startActivity(Intent(ctx, com.example.readtrace.ui.CuratorProfileEditActivity::class.java))
                else ->
                    startActivity(Intent(ctx, com.example.readtrace.ui.CloudAuthActivity::class.java))
            }
        }

        btnProfileAuthAction.setOnClickListener { openAuthOrEdit() }
        profileCuratorPassCard.setOnClickListener { openAuthOrEdit() }

        // 点击文字区进入云端/WebDAV 控制台（避免误触）；点击右侧「同步」按钮才直接触发同步
        btnProfileSyncVault.setOnClickListener {
            val ctx = requireContext()
            if (com.example.readtrace.auth.CloudAuthManager.isLoggedIn(ctx)) {
                startActivity(Intent(ctx, com.example.readtrace.ui.CloudAuthActivity::class.java))
                return@setOnClickListener
            }
            val config = com.example.readtrace.sync.WebDavSyncEngine.loadConfig(ctx)
            if (config.isConfigured) {
                startActivity(Intent(ctx, com.example.readtrace.WebDavConfigActivity::class.java))
            } else {
                startActivity(Intent(ctx, com.example.readtrace.ui.CloudAuthActivity::class.java))
            }
        }
        btnProfileSyncNow.setOnClickListener {
            val ctx = requireContext()
            if (com.example.readtrace.auth.CloudAuthManager.isLoggedIn(ctx)) {
                btnProfileSyncNow.text = "同步中…"
                btnProfileSyncNow.isEnabled = false
                com.example.readtrace.sync.CloudSyncEngine.performSync(ctx) { result ->
                    if (isAdded) {
                        btnProfileSyncNow.isEnabled = true
                        btnProfileSyncNow.text = "同步"
                        android.widget.Toast.makeText(ctx, result.message, android.widget.Toast.LENGTH_SHORT).show()
                        refreshProfileDataAsync()
                    }
                }
                return@setOnClickListener
            }
            val config = com.example.readtrace.sync.WebDavSyncEngine.loadConfig(ctx)
            if (!config.isConfigured) {
                startActivity(Intent(ctx, com.example.readtrace.ui.CloudAuthActivity::class.java))
                return@setOnClickListener
            }
            btnProfileSyncNow.text = "同步中…"
            btnProfileSyncNow.isEnabled = false
            com.example.readtrace.sync.WebDavSyncEngine.performSync(ctx) { result ->
                if (isAdded) {
                    btnProfileSyncNow.isEnabled = true
                    btnProfileSyncNow.text = "立即同步"
                    android.widget.Toast.makeText(ctx, result.message, android.widget.Toast.LENGTH_SHORT).show()
                    if (result.success) {
                        refreshProfileDataAsync()
                    }
                }
            }
        }

        statBadgeCell.setOnClickListener {
            startActivity(BadgesActivity.createIntent(requireContext()))
        }

        view?.findViewById<View>(R.id.profileRecentPanel)?.setOnClickListener {
            com.example.readtrace.util.HapticFeedbackEngine.lightClick(requireContext())
            startActivity(com.example.readtrace.RecentCollectionsActivity.createIntent(requireContext()))
        }

        view?.findViewById<View>(R.id.profileFavoritesPanel)?.setOnClickListener {
            com.example.readtrace.util.HapticFeedbackEngine.lightClick(requireContext())
            startActivity(com.example.readtrace.CuratorFavoritesActivity.createIntent(requireContext()))
        }

        view?.findViewById<View>(R.id.profileChroniclePanel)?.setOnClickListener {
            startActivity(Intent(requireContext(), com.example.readtrace.AnnualChronicleStudioActivity::class.java))
        }

        profileBadgePanel.setOnClickListener {
            startActivity(BadgesActivity.createIntent(requireContext()))
        }

        profileBackupPanel.setOnClickListener {
            startActivity(Intent(requireContext(), BackupActivity::class.java))
        }

        profileTrashPanel.setOnClickListener {
            startActivity(Intent(requireContext(), TrashActivity::class.java))
        }

        val quietModeSwitch = view?.findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.switchQuietMode)
        quietModeSwitch?.isChecked = QuietMode.isQuiet()
        quietModeSwitch?.setOnCheckedChangeListener { _, isChecked ->
            QuietMode.setQuiet(requireContext(), isChecked)
        }

        view?.let { setupThemeStyleSelector(it) }

        view?.findViewById<View>(R.id.profileChangelogPanel)?.setOnClickListener {
            startActivity(com.example.readtrace.ChangelogActivity.createIntent(requireContext()))
        }

        view?.findViewById<View>(R.id.profileVersionPanel)?.setOnClickListener {
            com.example.readtrace.util.HapticFeedbackEngine.lightClick(requireContext())
            com.example.readtrace.ui.AboutAppBottomSheet.show(requireContext())
        }
    }

    /** 苹果式极简双色圆点胶囊主题切换器（3 列 × 2 行网格，每个选项直接预览该主题真实圆角与边框粗细） */
    private fun setupThemeStyleSelector(root: View) {
        val container = root.findViewById<LinearLayout>(R.id.themeStyleOptionsRow) ?: return
        val currentLabel = root.findViewById<TextView>(R.id.tvCurrentThemeStyle) ?: return
        val ctx = context ?: return
        val density = resources.displayMetrics.density
        fun dp(v: Float): Int = (v * density).toInt()

        val activeStyle = ThemeHelper.getThemeStyle(ctx)
        val isDark = ThemeHelper.isDarkMode(ctx)
        val accentTextColor = ThemeHelper.resolveColor(ctx, R.attr.rtAccentText)
        val inkColor = ThemeHelper.resolveColor(ctx, R.attr.rtInk)
        val mutedColor = ThemeHelper.resolveColor(ctx, R.attr.rtMuted)
        val softBgColor = ThemeHelper.resolveColor(ctx, R.attr.rtGlassSoft)
        val cardBgColor = ThemeHelper.resolveColor(ctx, R.attr.rtGlass)
        val hairlineColor = ThemeHelper.resolveColor(ctx, R.attr.rtDivider)

        currentLabel.text = activeStyle.displayName
        container.removeAllViews()
        container.orientation = LinearLayout.VERTICAL

        val columns = 3
        AppThemeStyle.entries.chunked(columns).forEachIndexed { rowIdx, rowItems ->
            val rowLayout = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (rowIdx > 0) topMargin = dp(8f)
                }
            }

            rowItems.forEachIndexed { colIdx, style ->
                val isSelected = style == activeStyle
                val pillCornerPx = if (style.previewCornerDp >= 900f) 999f * density else style.previewCornerDp * density
                val pillStrokePx = dp(if (isSelected) (style.previewStrokeDp + 0.6f) else style.previewStrokeDp).coerceAtLeast(1)
                val pill = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    isClickable = true
                    isFocusable = true
                    contentDescription = style.displayName
                    tag = "theme_style_${style.id}"
                    setPadding(dp(10f), dp(11f), dp(10f), dp(11f))
                    background = GradientDrawable().apply {
                        cornerRadius = pillCornerPx
                        setColor(if (isSelected) cardBgColor else softBgColor)
                        setStroke(pillStrokePx, if (isSelected) accentTextColor else hairlineColor)
                    }
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (colIdx > 0) marginStart = dp(8f)
                    }
                }

                // 双色微缩色块（底色 + 中心强调色），同步跟随该主题圆角语言
                val dotCornerPx = if (style.previewCornerDp >= 900f) 999f * density else (style.previewCornerDp * 0.45f) * density
                val dotContainer = FrameLayout(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(18f), dp(18f))
                    background = GradientDrawable().apply {
                        cornerRadius = dotCornerPx
                        setColor(if (isDark) style.previewNightBg else style.previewDayBg)
                        setStroke(1, hairlineColor)
                    }
                }
                dotContainer.addView(
                    View(ctx).apply {
                        layoutParams = FrameLayout.LayoutParams(dp(8f), dp(8f), Gravity.CENTER)
                        background = GradientDrawable().apply {
                            cornerRadius = dotCornerPx
                            setColor(if (isDark) style.previewNightAccent else style.previewDayAccent)
                        }
                    },
                )

                val nameView = TextView(ctx).apply {
                    text = style.shortName
                    textSize = 13f
                    maxLines = 1
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { marginStart = dp(6f) }
                    typeface = if (isSelected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    setTextColor(if (isSelected) (if (isDark) accentTextColor else inkColor) else mutedColor)
                }

                pill.addView(dotContainer)
                pill.addView(nameView)

                pill.setOnClickListener {
                    com.example.readtrace.util.HapticFeedbackEngine.lightClick(ctx)
                    if (style != activeStyle) {
                        ThemeTransitionPlayer.changeStyleFromScreenCenter(requireActivity(), style)
                    }
                }
                ViewAnimationHelper.attachSpringTouch(pill, 0.95f)
                rowLayout.addView(pill)
            }

            // 尾行若不足 3 列补透明占位，保持等宽对齐
            repeat(columns - rowItems.size) {
                rowLayout.addView(
                    View(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 0, 1f).apply {
                            marginStart = dp(8f)
                        }
                    },
                )
            }

            container.addView(rowLayout)
        }
    }

    companion object {
        private const val KEY_PROFILE_SCROLL_Y = "key_profile_scroll_y"
    }
}
