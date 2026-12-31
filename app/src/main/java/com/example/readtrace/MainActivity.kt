package com.example.readtrace

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.ImageViewCompat
import androidx.fragment.app.Fragment
import com.example.readtrace.community.ui.CommunityFragment
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
import com.example.readtrace.ui.fragment.HubFragment
import com.example.readtrace.ui.fragment.LibraryFragment
import com.example.readtrace.ui.fragment.MemoirFragment
import com.example.readtrace.ui.fragment.ProfileFragment
import com.example.readtrace.util.MotionTokens
import com.example.readtrace.util.ViewAnimationHelper
import com.example.readtrace.widget.FluidSpotlightNavBar

class MainActivity : AppCompatActivity() {

    private lateinit var tabHub: LinearLayout
    private lateinit var navIndicator: View
    private lateinit var tabLibrary: LinearLayout
    private lateinit var tabPlaza: LinearLayout
    private lateinit var tabMemoir: LinearLayout
    private lateinit var tabProfile: LinearLayout

    private lateinit var tabHubLabel: TextView
    private lateinit var tabLibraryLabel: TextView
    private lateinit var tabPlazaLabel: TextView
    private lateinit var tabMemoirLabel: TextView
    private lateinit var tabProfileLabel: TextView

    private lateinit var tabHubIcon: ImageView
    private lateinit var tabLibraryIcon: ImageView
    private lateinit var tabPlazaIcon: ImageView
    private lateinit var tabMemoirIcon: ImageView
    private lateinit var tabProfileIcon: ImageView

    private val fragments = mutableMapOf<Int, Fragment>()
    private var currentTabIndex = TAB_HUB
    private var hasPositionedIndicator = false

    override fun onCreate(savedInstanceState: Bundle?) {
        com.example.readtrace.util.ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.mainRoot)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, 0)
            // 底部导航改为贴底通栏后，手势条高度由导航栏自己让出来，
            // 否则最下面一截导航会被系统手势区压住
            findViewById<View>(R.id.bottomNavBarShell)?.setPadding(0, 0, 0, systemBars.bottom)
            insets
        }

        initTabs()
        setupBackPressHandler()

        val targetTab = intent.getIntExtra(EXTRA_TAB_INDEX, -1)
        if (targetTab in 0..4) {
            currentTabIndex = targetTab
            selectTab(targetTab, force = true)
        } else if (savedInstanceState != null) {
            currentTabIndex = savedInstanceState.getInt(KEY_TAB_INDEX, TAB_HUB)
            for (i in 0..4) {
                val f = supportFragmentManager.findFragmentByTag("tag_tab_$i")
                if (f != null) {
                    fragments[i] = f
                }
            }
            selectTab(currentTabIndex, force = true)
        } else {
            selectTab(TAB_HUB, force = true)
        }

        // 🏛️ 极简画刊 · 人文微缩呼吸启动揭幕系统（冷启动展示，支持全屏瞬切跳过）
        com.example.readtrace.ui.EditorialSplashOverlay.showIfColdLaunch(
            this,
            findViewById(R.id.mainRoot),
            savedInstanceState
        )
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val targetTab = intent.getIntExtra(EXTRA_TAB_INDEX, -1)
        if (targetTab in 0..4) {
            selectTab(targetTab)
        }
    }

    override fun onResume() {
        super.onResume()
        com.example.readtrace.update.AppUpdateManager.cleanupStaleApksIfVersionChanged(this)
        val waitingConsent = com.example.readtrace.ui.PrivacyConsentDialog.showIfNeeded(this) {
            com.example.readtrace.sync.WebDavSyncEngine.performAutoSyncIfDue(this)
            com.example.readtrace.work.ContentRefreshWorker.schedule(this)
            com.example.readtrace.ui.WhatsNewBottomSheet.showIfUpdated(this)
            com.example.readtrace.ui.AppUpdateDialog.checkSilentlyIfDue(this)
        }
        if (!waitingConsent) {
            com.example.readtrace.ui.WhatsNewBottomSheet.showIfUpdated(this)
            com.example.readtrace.sync.WebDavSyncEngine.pullIfForegroundDue(this)
            com.example.readtrace.sync.CloudSyncEngine.pullIfForegroundDue(this)
            com.example.readtrace.ui.AppUpdateDialog.checkSilentlyIfDue(this)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_TAB_INDEX, currentTabIndex)
    }

    private fun initTabs() {
        tabHub = findViewById(R.id.tabHub)
        tabLibrary = findViewById(R.id.tabLibrary)
        tabPlaza = findViewById(R.id.tabPlaza)
        tabMemoir = findViewById(R.id.tabMemoir)
        tabProfile = findViewById(R.id.tabProfile)

        tabHubLabel = findViewById(R.id.tabHubLabel)
        tabLibraryLabel = findViewById(R.id.tabLibraryLabel)
        tabPlazaLabel = findViewById(R.id.tabPlazaLabel)
        tabMemoirLabel = findViewById(R.id.tabMemoirLabel)
        tabProfileLabel = findViewById(R.id.tabProfileLabel)

        tabHubIcon = findViewById(R.id.tabHubIcon)
        tabLibraryIcon = findViewById(R.id.tabLibraryIcon)
        tabPlazaIcon = findViewById(R.id.tabPlazaIcon)
        tabMemoirIcon = findViewById(R.id.tabMemoirIcon)
        tabProfileIcon = findViewById(R.id.tabProfileIcon)

        tabHub.setOnClickListener { if (currentTabIndex != TAB_HUB) selectTab(TAB_HUB) }
        tabLibrary.setOnClickListener { if (currentTabIndex != TAB_LIBRARY) selectTab(TAB_LIBRARY) }
        tabPlaza.setOnClickListener { if (currentTabIndex != TAB_PLAZA) selectTab(TAB_PLAZA) }
        tabMemoir.setOnClickListener { if (currentTabIndex != TAB_MEMOIR) selectTab(TAB_MEMOIR) }
        tabProfile.setOnClickListener { if (currentTabIndex != TAB_PROFILE) selectTab(TAB_PROFILE) }

        listOf(tabHub, tabLibrary, tabPlaza, tabMemoir, tabProfile).forEach {
            ViewAnimationHelper.attachSpringTouch(it, 0.92f)
        }

        navIndicator = findViewById(R.id.navIndicator)
        val bottomNavBarShell = findViewById<FluidSpotlightNavBar>(R.id.bottomNavBarShell)
        bottomNavBarShell?.onTabSelectedListener = { tabIndex ->
            if (tabIndex != currentTabIndex) selectTab(tabIndex)
        }

        // 布局完成或尺寸变化后立即同步指示胶囊位置与宽度（首帧即显示，避免冷启动白字压白底）
        findViewById<View>(R.id.bottomNavBar)?.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            val widthChanged = (right - left) != (oldRight - oldLeft)
            if (widthChanged || !hasPositionedIndicator) {
                moveNavIndicator(currentTabIndex, animate = false)
            }
        }
        tabHub.post { moveNavIndicator(currentTabIndex, animate = false) }
    }

    /** 滑动选中指示胶囊：弹性移动到目标 Tab 下方并严格中心对齐 */
    private fun moveNavIndicator(index: Int, animate: Boolean) {
        if (!::navIndicator.isInitialized) return
        val tab = when (index) {
            TAB_HUB -> tabHub
            TAB_LIBRARY -> tabLibrary
            TAB_PLAZA -> tabPlaza
            TAB_MEMOIR -> tabMemoir
            else -> tabProfile
        }
        val applyPosition = {
            val lp = navIndicator.layoutParams as? FrameLayout.LayoutParams
            val insetX = dp(5)
            val targetWidth = tab.width - insetX * 2
            if (lp != null && targetWidth > 0) {
                if (lp.width != targetWidth) {
                    lp.width = targetWidth
                    navIndicator.layoutParams = lp
                }
                // 计算 Tab 在导航外壳中的真实几何中心 X
                val bottomNavBar = tab.parent as? View
                val tabCenterXInShell = (bottomNavBar?.x ?: 0f) + tab.x + tab.width / 2f
                // 让指示胶囊的几何中心与 Tab / 图标几何中心严格对齐，并减除 lp.leftMargin
                val targetX = tabCenterXInShell - targetWidth / 2f - lp.leftMargin
                if (animate && hasPositionedIndicator) {
                    navIndicator.animate()
                        .cancel()
                    navIndicator.animate()
                        .translationX(targetX)
                        .setDuration(MotionTokens.Duration.EMPHASIS)
                        // 指示胶囊吸附：一点克制的过冲让"吸附"有手感
                        .setInterpolator(MotionTokens.Easing.EMPHASIS)
                        .start()
                } else {
                    navIndicator.animate().cancel()
                    navIndicator.translationX = targetX
                }
                hasPositionedIndicator = true
            }
        }
        if (tab.width > 0) {
            applyPosition()
        } else {
            tab.post {
                if (!::navIndicator.isInitialized) return@post
                applyPosition()
            }
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /** 从主页等入口切换到「藏库」Tab 并预选指定媒介分类 */
    fun openLibraryWithMedia(mediaType: MediaType) {
        selectTab(TAB_LIBRARY)
        val libraryFragment = fragments[TAB_LIBRARY] as? LibraryFragment
        libraryFragment?.applyMediaFilter(mediaType)
    }

    /** 从主页「数据总览」等入口切换到「藏库」Tab 并按状态重置筛选（可选展开筛选抽屉） */
    fun openLibraryWithOverviewFilter(status: BookStatus? = null, expandFilterDrawer: Boolean = false) {
        selectTab(TAB_LIBRARY)
        val libraryFragment = fragments[TAB_LIBRARY] as? LibraryFragment
        libraryFragment?.applyOverviewFilter(status, expandFilterDrawer)
    }

    private fun selectTab(index: Int, force: Boolean = false) {
        val existingTarget = fragments[index] ?: supportFragmentManager.findFragmentByTag("tag_tab_$index")
        // 已停留在当前可见 Tab 时直接忽略，避免重复触发显示/隐藏与淡入刷新闪动
        if (!force && index == currentTabIndex && existingTarget != null && existingTarget.isAdded && !existingTarget.isHidden) {
            return
        }

        val transaction = supportFragmentManager.beginTransaction()

        // 1. 隐藏所有非目标 Tab Fragment，杜绝任何页面穿透叠影
        for (i in 0..4) {
            val f = fragments[i] ?: supportFragmentManager.findFragmentByTag("tag_tab_$i")
            if (f != null && i != index && f.isAdded) {
                transaction.hide(f)
            }
        }

        // 2. 获取或创建目标 Fragment 并显示
        var targetFragment = fragments[index] ?: supportFragmentManager.findFragmentByTag("tag_tab_$index")
        if (targetFragment == null) {
            targetFragment = createFragment(index)
            fragments[index] = targetFragment
            transaction.add(R.id.fragmentContainer, targetFragment, "tag_tab_$index")
        } else {
            fragments[index] = targetFragment
            if (!targetFragment.isAdded) {
                transaction.add(R.id.fragmentContainer, targetFragment, "tag_tab_$index")
            } else {
                transaction.show(targetFragment)
            }
        }

        transaction.commitAllowingStateLoss()
        currentTabIndex = index
        updateTabStyles(index)
        moveNavIndicator(index, animate = true)

        // 目标页淡入上浮转场
        targetFragment.view?.let { v ->
            v.alpha = 0f
            v.translationY = 14f * resources.displayMetrics.density
            v.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(MotionTokens.Duration.STANDARD)
                .setInterpolator(MotionTokens.Easing.ENTER)
                .start()
        }
    }

    /** 首屏动画结束后逐个预热其余底部页（add+hide），消除首次切换时的布局膨胀卡顿 */
    private fun preloadRemainingTabs() {
        val remaining = listOf(TAB_LIBRARY, TAB_PLAZA, TAB_MEMOIR, TAB_PROFILE).filter { it != currentTabIndex }
        remaining.forEachIndexed { idx, index ->
            window.decorView.postDelayed({
                if (index == currentTabIndex) return@postDelayed
                val existing = fragments[index] ?: supportFragmentManager.findFragmentByTag("tag_tab_$index")
                if (existing != null && existing.isAdded) return@postDelayed
                val f = createFragment(index)
                fragments[index] = f
                supportFragmentManager.beginTransaction()
                    .add(R.id.fragmentContainer, f, "tag_tab_$index")
                    .hide(f)
                    .commitAllowingStateLoss()
            }, idx * 400L)
        }
    }

    private fun createFragment(index: Int): Fragment {
        return when (index) {
            TAB_HUB -> HubFragment()
            TAB_LIBRARY -> LibraryFragment()
            TAB_PLAZA -> CommunityFragment.newInstance(showBackInset = false)
            TAB_MEMOIR -> MemoirFragment()
            TAB_PROFILE -> ProfileFragment()
            else -> HubFragment()
        }
    }

    private fun updateTabStyles(selectedIndex: Int) {
        data class TabItem(val layout: LinearLayout, val icon: ImageView, val label: TextView, val index: Int)
        val tabViews = listOf(
            TabItem(tabHub, tabHubIcon, tabHubLabel, TAB_HUB),
            TabItem(tabLibrary, tabLibraryIcon, tabLibraryLabel, TAB_LIBRARY),
            TabItem(tabPlaza, tabPlazaIcon, tabPlazaLabel, TAB_PLAZA),
            TabItem(tabMemoir, tabMemoirIcon, tabMemoirLabel, TAB_MEMOIR),
            TabItem(tabProfile, tabProfileIcon, tabProfileLabel, TAB_PROFILE),
        )

        val activeColor = com.example.readtrace.util.ThemeHelper.resolveColor(this, R.attr.rtOnAccent)
        val mutedColor = com.example.readtrace.util.ThemeHelper.resolveColor(this, R.attr.rtMuted)

        tabViews.forEach { tab ->
            val isSelected = tab.index == selectedIndex
            val color = if (isSelected) activeColor else mutedColor
            tab.layout.isSelected = isSelected
            tab.layout.setBackgroundResource(0)
            tab.label.setTextColor(color)
            tab.label.typeface = if (isSelected) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
            tab.label.alpha = if (isSelected) 1f else 0.78f
            tab.icon.alpha = if (isSelected) 1f else 0.78f
            ImageViewCompat.setImageTintList(tab.icon, ColorStateList.valueOf(color))
        }
    }

    private fun setupBackPressHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentTabIndex != TAB_HUB) {
                    selectTab(TAB_HUB)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    companion object {
        private const val KEY_TAB_INDEX = "key_current_tab_index"
        const val TAB_HUB = 0
        const val TAB_LIBRARY = 1
        const val TAB_PLAZA = 2
        const val TAB_MEMOIR = 3
        const val TAB_PROFILE = 4
        const val EXTRA_TAB_INDEX = "extra_tab_index"
    }
}
