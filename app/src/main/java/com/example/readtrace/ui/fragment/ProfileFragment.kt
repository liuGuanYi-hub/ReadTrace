package com.example.readtrace.ui.fragment

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.example.readtrace.BackupActivity
import com.example.readtrace.BadgesActivity
import com.example.readtrace.R
import com.example.readtrace.TrashActivity
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.ui.common.runOnSerial
import com.example.readtrace.util.MilestoneBadgeHelper
import com.example.readtrace.util.QuietMode
import com.example.readtrace.util.ViewAnimationHelper
import com.example.readtrace.widget.MindprintRadarView

class ProfileFragment : Fragment() {

    private lateinit var databaseHelper: BookDatabaseHelper
    private lateinit var accountManager: com.example.readtrace.auth.CuratorAccountManager

    private lateinit var profileCuratorPassCard: com.example.readtrace.widget.CuratorPassCardView
    private lateinit var btnProfileAuthAction: TextView
    private lateinit var btnProfileSyncVault: View
    private lateinit var tvProfileSyncStatusText: TextView
    private lateinit var btnProfileSyncNow: TextView

    private lateinit var profileSummaryText: TextView
    private lateinit var annualPersonaPanel: View
    private lateinit var annualPersonaBadge: TextView
    private lateinit var annualPersonaDesc: TextView
    private lateinit var annualMindprintRadar: MindprintRadarView

    private lateinit var profileBadgePanel: View
    private lateinit var profileBadgeSummary: TextView
    private lateinit var profileBackupPanel: View
    private lateinit var profileTrashPanel: View

    private lateinit var profileScrollView: android.widget.ScrollView
    private var pendingScrollY: Int = 0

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

    override fun onResume() {
        super.onResume()
        refreshProfileDataAsync()
    }

    /** 个人页聚合查询较重（年度人格跨表聚合），走全局串行队列并由 runOnSerial 判活回主线程 */
    private fun refreshProfileDataAsync() {
        runOnSerial(
            work = {
                val allBooks = databaseHelper.getCachedBooks()
                val persona = databaseHelper.getAnnualMindprintPersona()
                allBooks to persona
            },
            then = { (allBooks, persona) ->
                renderProfileData(allBooks, persona)
            },
        )
    }

    private fun renderProfileData(allBooks: List<com.example.readtrace.model.Book>, persona: com.example.readtrace.model.ReadingPersona?) {
        profileSummaryText.text = "共 ${allBooks.size} 部藏品"

        // 渲染策展人通行卡与认证状态
        val account = accountManager.currentAccount ?: com.example.readtrace.model.CuratorAccount()
        val authStatus = accountManager.authStatus
        profileCuratorPassCard.bind(account, authStatus)

        btnProfileAuthAction.text = if (authStatus == com.example.readtrace.model.AuthStatus.AUTHENTICATED) {
            "账号设置"
        } else {
            "登录账号"
        }

        val ctx = context ?: return@renderProfileData
        val cloudLoggedIn = com.example.readtrace.auth.CloudAuthManager.isLoggedIn(ctx)
        if (cloudLoggedIn) {
            val cloudErr = com.example.readtrace.auth.CloudAuthManager.lastSyncError(ctx)
            val cloudSyncAt = com.example.readtrace.auth.CloudAuthManager.lastSyncAt(ctx)
            val cursor = com.example.readtrace.auth.CloudAuthManager.lastCursor(ctx)
            tvProfileSyncStatusText.text = when {
                !cloudErr.isNullOrBlank() -> "云端同步异常 · 点按重试"
                cloudSyncAt > 0L -> {
                    val dateStr = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(cloudSyncAt))
                    "云端同步 · $dateStr · #$cursor"
                }
                else -> "云端已登录 · 点按首次同步"
            }
            btnProfileSyncNow.text = "同步"
        } else if (account.lastSyncTime > 0L) {
            val dateStr = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(account.lastSyncTime))
            tvProfileSyncStatusText.text = "WebDAV 同步 · $dateStr"
            btnProfileSyncNow.text = "立即同步"
        } else {
            tvProfileSyncStatusText.text = "未开启云同步 · 点按登录邮箱同步"
            btnProfileSyncNow.text = "去开启"
        }

        if (persona != null) {
            annualPersonaPanel.visibility = View.VISIBLE
            annualPersonaBadge.text = persona.personaTitle
            annualPersonaDesc.text = "${persona.personaDesc}（已统计 ${persona.finishedBooksCount} 部作品）"
            annualMindprintRadar.setMindprint(persona.avgMindprint, animate = false)
        } else {
            annualPersonaPanel.visibility = View.GONE
        }

        val badges = MilestoneBadgeHelper.calculateBadges(databaseHelper)
        val unlockedCount = badges.count { it.isUnlocked }
        profileBadgeSummary.text = "已解锁 $unlockedCount / ${badges.size} 枚成就"
    }

    private fun initViews(view: View) {
        profileCuratorPassCard = view.findViewById(R.id.profileCuratorPassCard)
        btnProfileAuthAction = view.findViewById(R.id.btnProfileAuthAction)
        btnProfileSyncVault = view.findViewById(R.id.btnProfileSyncVault)
        tvProfileSyncStatusText = view.findViewById(R.id.tvProfileSyncStatusText)
        btnProfileSyncNow = view.findViewById(R.id.btnProfileSyncNow)

        profileSummaryText = view.findViewById(R.id.profileSummaryText)
        annualPersonaPanel = view.findViewById(R.id.annualPersonaPanel)
        annualPersonaBadge = view.findViewById(R.id.annualPersonaBadge)
        annualPersonaDesc = view.findViewById(R.id.annualPersonaDesc)
        annualMindprintRadar = view.findViewById(R.id.annualMindprintRadar)

        profileBadgePanel = view.findViewById(R.id.profileBadgePanel)
        profileBadgeSummary = view.findViewById(R.id.profileBadgeSummary)
        profileBackupPanel = view.findViewById(R.id.profileBackupPanel)
        profileTrashPanel = view.findViewById(R.id.profileTrashPanel)
        val profileChangelogPanel = view.findViewById<View>(R.id.profileChangelogPanel)
        profileChangelogPanel?.setOnClickListener {
            startActivity(com.example.readtrace.ChangelogActivity.createIntent(requireContext()))
        }
        bindVersionInfo(view)

        listOfNotNull(btnProfileAuthAction, btnProfileSyncVault).forEach {
            ViewAnimationHelper.attachSpringTouch(it)
        }
    }

    /** v4.2.15：版本信息展示（PackageManager 读取，不依赖 BuildConfig） */
    private fun bindVersionInfo(view: View) {
        val versionText = view.findViewById<TextView>(R.id.profileVersionText)
        // 版本演进纪要入口徽章：动态读真实 versionName，XML 里的占位文本不作真值
        val versionBadge = view.findViewById<TextView>(R.id.profileChangelogVersionBadge)
        val aboutBadge = view.findViewById<TextView>(R.id.profileVersionBadge)
        runCatching {
            val info = requireContext().packageManager
                .getPackageInfo(requireContext().packageName, 0)
            Triple("阅痕 ReadTrace v${info.versionName} · 本地存储", "v${info.versionName}", "v${info.versionName}")
        }.onSuccess { (text, badge, abBadge) ->
            versionText.text = text
            versionBadge?.text = badge
            aboutBadge?.text = abBadge
        }.onFailure {
            versionText.text = "阅痕 ReadTrace · 本地存储"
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

        btnProfileSyncVault.setOnClickListener {
            val ctx = requireContext()
            if (com.example.readtrace.auth.CloudAuthManager.isLoggedIn(ctx)) {
                btnProfileSyncNow.text = "同步中..."
                com.example.readtrace.sync.CloudSyncEngine.performSync(ctx) { result ->
                    if (isAdded) {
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
            btnProfileSyncNow.text = "同步中..."
            com.example.readtrace.sync.WebDavSyncEngine.performSync(ctx) { result ->
                if (isAdded) {
                    btnProfileSyncNow.text = "立即同步"
                    android.widget.Toast.makeText(ctx, result.message, android.widget.Toast.LENGTH_SHORT).show()
                    if (result.success) {
                        refreshProfileDataAsync()
                    }
                }
            }
        }
        btnProfileSyncVault.setOnLongClickListener {
            val ctx = requireContext()
            if (com.example.readtrace.auth.CloudAuthManager.isLoggedIn(ctx)) {
                startActivity(Intent(ctx, com.example.readtrace.ui.CloudAuthActivity::class.java))
            } else {
                startActivity(Intent(ctx, com.example.readtrace.WebDavConfigActivity::class.java))
            }
            true
        }

        // 近期收藏入口
        val profileRecentPanel = view?.findViewById<View>(R.id.profileRecentPanel)
        profileRecentPanel?.setOnClickListener {
            com.example.readtrace.util.HapticFeedbackEngine.lightClick(requireContext())
            startActivity(com.example.readtrace.RecentCollectionsActivity.createIntent(requireContext()))
        }

        // P28 我的最爱跨媒介心选展厅
        view?.findViewById<View>(R.id.profileFavoritesPanel)?.setOnClickListener {
            com.example.readtrace.util.HapticFeedbackEngine.lightClick(requireContext())
            startActivity(com.example.readtrace.CuratorFavoritesActivity.createIntent(requireContext()))
        }

        // P12 策展人年度精神年鉴入口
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

        // 安静模式：先设状态、再挂监听，避免初始化时把偏好回写一遍
        val quietModeSwitch = view?.findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.switchQuietMode)
        quietModeSwitch?.isChecked = QuietMode.isQuiet()
        quietModeSwitch?.setOnCheckedChangeListener { _, isChecked ->
            QuietMode.setQuiet(requireContext(), isChecked)
        }

        view?.let { setupThemeStyleSelector(it) }

        val profileChangelogPanel = view?.findViewById<View>(R.id.profileChangelogPanel)
        profileChangelogPanel?.setOnClickListener {
            startActivity(com.example.readtrace.ChangelogActivity.createIntent(requireContext()))
        }

        val profileVersionPanel = view?.findViewById<View>(R.id.profileVersionPanel)
        profileVersionPanel?.setOnClickListener {
            com.example.readtrace.util.HapticFeedbackEngine.lightClick(requireContext())
            com.example.readtrace.ui.AboutAppBottomSheet.show(requireContext())
        }

        listOfNotNull<View>(
            profileRecentPanel,
            profileBadgePanel, profileBackupPanel, profileTrashPanel,
            profileChangelogPanel, profileVersionPanel
        ).forEach { ViewAnimationHelper.attachSpringTouch(it) }
    }

    /** 构建并绑定 1/2/3/4 四套全局主题风格选择卡，实时预览当前日/夜间配色 */
    private fun setupThemeStyleSelector(root: View) {
        val row = root.findViewById<android.widget.LinearLayout>(R.id.themeStyleOptionsRow) ?: return
        val currentLabel = root.findViewById<TextView>(R.id.tvCurrentThemeStyle) ?: return
        val ctx = context ?: return
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val activeStyle = com.example.readtrace.util.ThemeHelper.getThemeStyle(ctx)
        val isDark = com.example.readtrace.util.ThemeHelper.isDarkMode(ctx)
        val accentColor = com.example.readtrace.util.ThemeHelper.resolveColor(ctx, R.attr.rtAccent)
        val accentTextColor = com.example.readtrace.util.ThemeHelper.resolveColor(ctx, R.attr.rtAccentText)
        val mutedColor = com.example.readtrace.util.ThemeHelper.resolveColor(ctx, R.attr.rtMuted)
        val strokeIdleColor = com.example.readtrace.util.ThemeHelper.resolveColor(ctx, R.attr.rtGlassStroke)
        val inputBgColor = com.example.readtrace.util.ThemeHelper.resolveColor(ctx, R.attr.rtInputBg)

        currentLabel.text = activeStyle.displayName
        row.removeAllViews()

        com.example.readtrace.util.AppThemeStyle.entries.forEachIndexed { idx, style ->
            val isSelected = style == activeStyle
            val card = android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                isClickable = true
                isFocusable = true
                contentDescription = style.displayName
                tag = "theme_style_${style.id}"
                setPadding(dp(6), dp(6), dp(6), dp(8))
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(if (isSelected) android.graphics.Color.argb(26, android.graphics.Color.red(accentColor), android.graphics.Color.green(accentColor), android.graphics.Color.blue(accentColor)) else inputBgColor)
                    setStroke(dp(if (isSelected) 2 else 1), if (isSelected) accentColor else strokeIdleColor)
                }
                layoutParams = android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = dp(8)
                }
            }

            // 微缩双色预览块（背景底色 + 主强调色胶囊条）
            val swatch = android.widget.FrameLayout(ctx).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(32),
                )
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(if (isDark) style.previewNightBg else style.previewDayBg)
                    setStroke(1, strokeIdleColor)
                }
            }
            val bar = View(ctx).apply {
                layoutParams = android.widget.FrameLayout.LayoutParams(dp(24), dp(8), android.view.Gravity.CENTER).apply {
                    topMargin = dp(4)
                }
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(999).toFloat()
                    setColor(if (isDark) style.previewNightAccent else style.previewDayAccent)
                }
            }
            swatch.addView(bar)

            val numView = TextView(ctx).apply {
                text = String.format(java.util.Locale.getDefault(), "%d", style.id)
                textSize = 13f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(if (isSelected) accentTextColor else com.example.readtrace.util.ThemeHelper.resolveColor(ctx, R.attr.rtInk))
                gravity = android.view.Gravity.CENTER
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(6) }
            }

            val nameView = TextView(ctx).apply {
                text = style.shortName
                textSize = 11f
                maxLines = 1
                typeface = if (isSelected) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
                setTextColor(if (isSelected) accentTextColor else mutedColor)
                gravity = android.view.Gravity.CENTER
            }

            card.addView(swatch)
            card.addView(numView)
            card.addView(nameView)

            card.setOnClickListener {
                com.example.readtrace.util.HapticFeedbackEngine.lightClick(ctx)
                if (style != activeStyle) {
                    com.example.readtrace.util.ThemeTransitionPlayer.changeStyleFromScreenCenter(requireActivity(), style)
                }
            }
            ViewAnimationHelper.attachSpringTouch(card, 0.94f)
            row.addView(card)
        }
    }

    companion object {
        private const val KEY_PROFILE_SCROLL_Y = "key_profile_scroll_y"
    }

}
