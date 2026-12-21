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

        initViews(view)
        setupListeners()
    }

    private val refreshExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val refreshHandler = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onResume() {
        super.onResume()
        refreshProfileDataAsync()
    }

    /** 个人页聚合查询较重（年度人格跨表聚合），移至后台线程，渲染回主线程 */
    private fun refreshProfileDataAsync() {
        refreshExecutor.execute {
            val allBooks = databaseHelper.getCachedBooks()
            val persona = databaseHelper.getAnnualMindprintPersona()
            refreshHandler.post {
                if (!isAdded || view == null) return@post
                renderProfileData(allBooks, persona)
            }
        }
    }

    private fun renderProfileData(allBooks: List<com.example.readtrace.model.Book>, persona: com.example.readtrace.model.ReadingPersona?) {
        profileSummaryText.text = "已沉淀 ${allBooks.size} 部文化藏品 · 记录心智演化轨迹"

        // 渲染策展人通行卡与认证状态
        val account = accountManager.currentAccount ?: com.example.readtrace.model.CuratorAccount()
        val authStatus = accountManager.authStatus
        profileCuratorPassCard.bind(account, authStatus)

        btnProfileAuthAction.text = if (authStatus == com.example.readtrace.model.AuthStatus.AUTHENTICATED) {
            "⚙️ 通行证"
        } else {
            "✦ 策展人入驻"
        }

        if (account.lastSyncTime > 0L) {
            val dateStr = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(account.lastSyncTime))
            tvProfileSyncStatusText.text = "☁️ 云端保险库 · 上次同步: $dateStr"
        } else {
            tvProfileSyncStatusText.text = "☁️ 云端保险库 · 离线优先就绪"
        }

        if (persona != null) {
            annualPersonaPanel.visibility = View.VISIBLE
            annualPersonaBadge.text = persona.personaTitle
            annualPersonaDesc.text = "${persona.personaDesc}（已深度量化分析 ${persona.finishedBooksCount} 部作品）"
            annualMindprintRadar.setMindprint(persona.avgMindprint, animate = false)
        } else {
            annualPersonaPanel.visibility = View.GONE
        }

        val badges = MilestoneBadgeHelper.calculateBadges(databaseHelper)
        val unlockedCount = badges.count { it.isUnlocked }
        profileBadgeSummary.text = "已解锁 $unlockedCount / ${badges.size} 枚专属精神荣誉勋章"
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
            Triple("阅痕 ReadTrace v${info.versionName} · 纯本地掌控", "v${info.versionName}", "v${info.versionName}")
        }.onSuccess { (text, badge, abBadge) ->
            versionText.text = text
            versionBadge?.text = badge
            aboutBadge?.text = abBadge
        }.onFailure {
            versionText.text = "阅痕 ReadTrace · 纯本地掌控"
        }
    }

    private fun setupListeners() {
        val openAuthOrEdit = {
            if (accountManager.authStatus == com.example.readtrace.model.AuthStatus.AUTHENTICATED) {
                startActivity(Intent(requireContext(), com.example.readtrace.ui.CuratorProfileEditActivity::class.java))
            } else {
                startActivity(Intent(requireContext(), com.example.readtrace.ui.CuratorAuthActivity::class.java))
            }
        }

        btnProfileAuthAction.setOnClickListener { openAuthOrEdit() }
        profileCuratorPassCard.setOnClickListener { openAuthOrEdit() }

        btnProfileSyncVault.setOnClickListener {
            val config = com.example.readtrace.sync.WebDavSyncEngine.loadConfig(requireContext())
            if (!config.isConfigured) {
                android.widget.Toast.makeText(requireContext(), "🛡️ 请先配置 WebDAV 云端保险库", android.widget.Toast.LENGTH_SHORT).show()
                startActivity(Intent(requireContext(), com.example.readtrace.WebDavConfigActivity::class.java))
                return@setOnClickListener
            }
            btnProfileSyncNow.text = "⏳ 同步中..."
            com.example.readtrace.sync.WebDavSyncEngine.performSync(requireContext()) { result ->
                if (isAdded) {
                    btnProfileSyncNow.text = "🔄 立即同步"
                    android.widget.Toast.makeText(requireContext(), result.message, android.widget.Toast.LENGTH_SHORT).show()
                    if (result.success) {
                        refreshProfileDataAsync()
                    }
                }
            }
        }
        btnProfileSyncVault.setOnLongClickListener {
            startActivity(Intent(requireContext(), com.example.readtrace.WebDavConfigActivity::class.java))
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

}
