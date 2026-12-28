package com.example.readtrace.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.readtrace.BuildConfig
import com.example.readtrace.R
import com.example.readtrace.auth.CloudAuthManager
import com.example.readtrace.auth.CuratorAccountManager
import com.example.readtrace.auth.CuratorAvatarManager
import com.example.readtrace.auth.RemoteAuthProvider
import com.example.readtrace.auth.RemoteAuthProviders
import com.example.readtrace.model.AuthStatus
import com.example.readtrace.model.CuratorAccount
import com.example.readtrace.sync.CloudSyncEngine
import com.example.readtrace.sync.RemoteSyncClient
import com.example.readtrace.util.AvatarChipBuilder
import com.example.readtrace.util.PixelAvatarHelper
import com.example.readtrace.util.ElegantConfirmDialog
import com.example.readtrace.util.FloatingBack
import com.example.readtrace.util.HapticFeedbackEngine
import com.example.readtrace.util.ThemeHelper
import com.example.readtrace.util.ViewAnimationHelper
import com.example.readtrace.widget.CuratorPassCardView
import com.example.readtrace.widget.OtpInputView
import com.example.readtrace.widget.SealStampView
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 云端账号与增量同步控制台（遵循 `DESIGN.md` 素墨温纸 / 曜炭古铜 v3 规范）。
 *
 * 默认展示「密码登录」（个人自用免域名验信），「验证码登录」为第二下划线 Tab，
 * 「凭邀请码开通」与后端连接/冷启动检测均收口为低干扰次级入口与底部弹窗。
 */
class CloudAuthActivity : AppCompatActivity() {

    private lateinit var tvTopBarTitle: TextView
    private lateinit var btnToggleConnDrawer: View
    private lateinit var vConnStatusDot: View
    private lateinit var tvCloudConnSummary: TextView

    private lateinit var spacerAuthTop: View
    private lateinit var spacerAuthBottom: View
    private lateinit var layoutAuthHero: View
    private lateinit var authSealStamp: SealStampView
    private lateinit var tvCloudCardTitle: TextView
    private lateinit var tvCloudCardSubtitle: TextView
    private lateinit var layoutCloudStatusBanner: View
    private lateinit var pbCloudWakeProgress: ProgressBar
    private lateinit var pbCloudWakeBar: ProgressBar
    private lateinit var tvCloudStatusBanner: TextView
    private lateinit var btnCloudBannerRetry: TextView
    private lateinit var layoutAuthFooter: View

    // 未登录视图
    private lateinit var layoutCloudLoginSection: LinearLayout
    private lateinit var layoutAuthTabRow: View
    private lateinit var tabCloudPassword: View
    private lateinit var tvTabPassword: TextView
    private lateinit var indicatorTabPassword: View
    private lateinit var tabCloudOtp: View
    private lateinit var tvTabOtp: TextView
    private lateinit var indicatorTabOtp: View
    private lateinit var panelCloudPassword: LinearLayout
    private lateinit var panelCloudOtp: LinearLayout
    private lateinit var panelCloudRegister: LinearLayout
    private lateinit var layoutRegToggleFooter: View
    private lateinit var btnOpenRegisterPanel: TextView
    private lateinit var btnBackToLoginFromReg: TextView

    private lateinit var etPwEmail: EditText
    private lateinit var etPwPassword: EditText
    private lateinit var btnTogglePwLoginEye: ImageView
    private lateinit var btnCloudPwLogin: TextView
    private lateinit var btnForgotPwHint: TextView

    private lateinit var etCloudEmail: EditText
    private lateinit var btnCloudSendOtp: TextView
    private lateinit var layoutCloudOtpSection: LinearLayout
    private lateinit var cloudOtpInputView: OtpInputView
    private lateinit var btnCloudVerifyLogin: TextView

    private lateinit var etRegInvite: EditText
    private lateinit var etRegNickname: EditText
    private lateinit var etRegEmail: EditText
    private lateinit var etRegPassword: EditText
    private lateinit var btnToggleRegPwEye: ImageView
    private lateinit var btnCloudRegister: TextView

    private lateinit var btnOpenLocalCuratorAuth: TextView

    // 已登录视图
    private lateinit var layoutCloudLoggedInSection: LinearLayout
    private lateinit var cloudPassPreviewCard: CuratorPassCardView
    private lateinit var tvScopeBooksCount: TextView
    private lateinit var tvScopeNotesCount: TextView
    private lateinit var tvScopeExhibitionsCount: TextView
    private lateinit var tvScopePrefsState: TextView
    private lateinit var tvCloudSyncDetail: TextView
    private lateinit var btnCloudSyncNow: TextView
    private lateinit var cloudAvatarPreviewWrap: View
    private lateinit var tvCloudAvatarGlyph: TextView
    private lateinit var ivCloudAvatarPreview: ImageView
    private lateinit var btnCloudPickAvatar: TextView
    private lateinit var btnCloudRemoveAvatar: TextView
    private lateinit var layoutCloudAvatarPresets: LinearLayout
    private lateinit var etCloudNickname: EditText
    private lateinit var etCloudBio: EditText
    private lateinit var btnCloudSaveProfile: TextView
    private lateinit var btnRefreshSessions: TextView
    private lateinit var layoutSessionsList: LinearLayout
    private lateinit var btnRefreshShares: TextView
    private lateinit var layoutShareLinksList: LinearLayout
    private lateinit var tvCloudPwHeading: TextView
    private lateinit var layoutCurrentPasswordWrap: View
    private lateinit var etCurrentPassword: EditText
    private lateinit var btnToggleCurPwEye: ImageView
    private lateinit var etNewPassword: EditText
    private lateinit var btnToggleNewPwEye: ImageView
    private lateinit var btnCloudSavePassword: TextView
    private lateinit var btnCloudLogout: TextView
    private lateinit var btnCloudDeleteAccount: TextView

    private var activeTab: Int = TAB_PASSWORD
    private var selectedAvatarKey: String = "default_yue"
    private var connSheet: BottomSheetDialog? = null
    private var connState: ConnState = ConnState.UNCONFIGURED
    private var prewarmGen: Int = 0
    private var prewarmStartMs: Long = 0L
    private var prewarmTickRunnable: Runnable? = null
    private var isAuthRequestInFlight: Boolean = false
    private var activeRetryAction: (() -> Unit)? = null
    private var lastBannerWasRetryableError: Boolean = false

    private val pickAvatarLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri: Uri? ->
        if (uri != null) uploadSelectedAvatar(uri)
    }

    private val handler = Handler(Looper.getMainLooper())
    private var countdownTimer: CountDownTimer? = null
    private var slowTimerRunnable: Runnable? = null
    private var slowStartMs: Long = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_cloud_auth)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.cloudAuthInsetContainer)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        FloatingBack.install(this, lightInDayMode = true)
        initViews()
        bindListeners()
        switchAuthTab(TAB_PASSWORD)
        CloudAuthManager.reconcileStaleCloudPass(this)
        renderState()
        restoreCooldownIfNeeded()
        prewarmCloudIfConfigured()
    }

    private fun initViews() {
        tvTopBarTitle = findViewById(R.id.tvTopBarTitle)
        btnToggleConnDrawer = findViewById(R.id.btnToggleConnDrawer)
        vConnStatusDot = findViewById(R.id.vConnStatusDot)
        tvCloudConnSummary = findViewById(R.id.tvCloudConnSummary)

        spacerAuthTop = findViewById(R.id.spacerAuthTop)
        spacerAuthBottom = findViewById(R.id.spacerAuthBottom)
        layoutAuthHero = findViewById(R.id.layoutAuthHero)
        authSealStamp = findViewById(R.id.authSealStamp)
        tvCloudCardTitle = findViewById(R.id.tvCloudCardTitle)
        tvCloudCardSubtitle = findViewById(R.id.tvCloudCardSubtitle)
        layoutCloudStatusBanner = findViewById(R.id.layoutCloudStatusBanner)
        pbCloudWakeProgress = findViewById(R.id.pbCloudWakeProgress)
        pbCloudWakeBar = findViewById(R.id.pbCloudWakeBar)
        tvCloudStatusBanner = findViewById(R.id.tvCloudStatusBanner)
        btnCloudBannerRetry = findViewById(R.id.btnCloudBannerRetry)
        layoutAuthFooter = findViewById(R.id.layoutAuthFooter)

        layoutCloudLoginSection = findViewById(R.id.layoutCloudLoginSection)
        layoutAuthTabRow = findViewById(R.id.layoutAuthTabRow)
        tabCloudPassword = findViewById(R.id.tabCloudPassword)
        tvTabPassword = findViewById(R.id.tvTabPassword)
        indicatorTabPassword = findViewById(R.id.indicatorTabPassword)
        tabCloudOtp = findViewById(R.id.tabCloudOtp)
        tvTabOtp = findViewById(R.id.tvTabOtp)
        indicatorTabOtp = findViewById(R.id.indicatorTabOtp)
        panelCloudPassword = findViewById(R.id.panelCloudPassword)
        panelCloudOtp = findViewById(R.id.panelCloudOtp)
        panelCloudRegister = findViewById(R.id.panelCloudRegister)
        layoutRegToggleFooter = findViewById(R.id.layoutRegToggleFooter)
        btnOpenRegisterPanel = findViewById(R.id.btnOpenRegisterPanel)
        btnBackToLoginFromReg = findViewById(R.id.btnBackToLoginFromReg)

        etPwEmail = findViewById(R.id.etPwEmail)
        etPwPassword = findViewById(R.id.etPwPassword)
        btnTogglePwLoginEye = findViewById(R.id.btnTogglePwLoginEye)
        btnCloudPwLogin = findViewById(R.id.btnCloudPwLogin)
        btnForgotPwHint = findViewById(R.id.btnForgotPwHint)

        etCloudEmail = findViewById(R.id.etCloudEmail)
        btnCloudSendOtp = findViewById(R.id.btnCloudSendOtp)
        layoutCloudOtpSection = findViewById(R.id.layoutCloudOtpSection)
        cloudOtpInputView = findViewById(R.id.cloudOtpInputView)
        btnCloudVerifyLogin = findViewById(R.id.btnCloudVerifyLogin)

        etRegInvite = findViewById(R.id.etRegInvite)
        etRegNickname = findViewById(R.id.etRegNickname)
        etRegEmail = findViewById(R.id.etRegEmail)
        etRegPassword = findViewById(R.id.etRegPassword)
        btnToggleRegPwEye = findViewById(R.id.btnToggleRegPwEye)
        btnCloudRegister = findViewById(R.id.btnCloudRegister)

        btnOpenLocalCuratorAuth = findViewById(R.id.btnOpenLocalCuratorAuth)

        layoutCloudLoggedInSection = findViewById(R.id.layoutCloudLoggedInSection)
        cloudPassPreviewCard = findViewById(R.id.cloudPassPreviewCard)
        tvScopeBooksCount = findViewById(R.id.tvScopeBooksCount)
        tvScopeNotesCount = findViewById(R.id.tvScopeNotesCount)
        tvScopeExhibitionsCount = findViewById(R.id.tvScopeExhibitionsCount)
        tvScopePrefsState = findViewById(R.id.tvScopePrefsState)
        tvCloudSyncDetail = findViewById(R.id.tvCloudSyncDetail)
        btnCloudSyncNow = findViewById(R.id.btnCloudSyncNow)
        cloudAvatarPreviewWrap = findViewById(R.id.cloudAvatarPreviewWrap)
        tvCloudAvatarGlyph = findViewById(R.id.tvCloudAvatarGlyph)
        ivCloudAvatarPreview = findViewById(R.id.ivCloudAvatarPreview)
        btnCloudPickAvatar = findViewById(R.id.btnCloudPickAvatar)
        btnCloudRemoveAvatar = findViewById(R.id.btnCloudRemoveAvatar)
        layoutCloudAvatarPresets = findViewById(R.id.layoutCloudAvatarPresets)
        etCloudNickname = findViewById(R.id.etCloudNickname)
        etCloudBio = findViewById(R.id.etCloudBio)
        btnCloudSaveProfile = findViewById(R.id.btnCloudSaveProfile)

        cloudAvatarPreviewWrap.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setOval(0, 0, v.width, v.height)
            }
        }
        cloudAvatarPreviewWrap.clipToOutline = true
        btnRefreshSessions = findViewById(R.id.btnRefreshSessions)
        layoutSessionsList = findViewById(R.id.layoutSessionsList)
        btnRefreshShares = findViewById(R.id.btnRefreshShares)
        layoutShareLinksList = findViewById(R.id.layoutShareLinksList)
        tvCloudPwHeading = findViewById(R.id.tvCloudPwHeading)
        layoutCurrentPasswordWrap = findViewById(R.id.layoutCurrentPasswordWrap)
        etCurrentPassword = findViewById(R.id.etCurrentPassword)
        btnToggleCurPwEye = findViewById(R.id.btnToggleCurPwEye)
        etNewPassword = findViewById(R.id.etNewPassword)
        btnToggleNewPwEye = findViewById(R.id.btnToggleNewPwEye)
        btnCloudSavePassword = findViewById(R.id.btnCloudSavePassword)
        btnCloudLogout = findViewById(R.id.btnCloudLogout)
        btnCloudDeleteAccount = findViewById(R.id.btnCloudDeleteAccount)

        authSealStamp.bind("阅", SealStampView.Tier.BRONZE, unlocked = true)
        connState = if (CloudAuthManager.isConfigured(this)) ConnState.CHECKING else ConnState.UNCONFIGURED
        updateConnSummary(CloudAuthManager.activeBaseUrl(this))

        val lastEmail = CloudAuthManager.lastInputEmail(this)
        if (lastEmail.isNotEmpty()) {
            etPwEmail.setText(lastEmail)
            etCloudEmail.setText(lastEmail)
            etRegEmail.setText(lastEmail)
        }

        listOf(
            btnToggleConnDrawer, btnCloudSendOtp, btnCloudVerifyLogin, btnCloudPwLogin,
            btnCloudRegister, btnCloudSyncNow, btnCloudPickAvatar, btnCloudRemoveAvatar,
            btnCloudSaveProfile, btnCloudSavePassword, btnCloudLogout,
        ).forEach { ViewAnimationHelper.attachSpringTouch(it) }
    }

    private fun bindListeners() {
        tabCloudPassword.setOnClickListener { switchAuthTab(TAB_PASSWORD) }
        tabCloudOtp.setOnClickListener { switchAuthTab(TAB_OTP) }
        btnOpenRegisterPanel.setOnClickListener { switchAuthTab(TAB_REGISTER) }
        btnBackToLoginFromReg.setOnClickListener { switchAuthTab(TAB_PASSWORD) }

        bindPasswordToggle(etPwPassword, btnTogglePwLoginEye)
        bindPasswordToggle(etRegPassword, btnToggleRegPwEye)
        bindPasswordToggle(etCurrentPassword, btnToggleCurPwEye)
        bindPasswordToggle(etNewPassword, btnToggleNewPwEye)

        btnForgotPwHint.setOnClickListener {
            switchAuthTab(TAB_OTP)
            showBanner("请使用邮箱验证码登录，登录后可在「登录密码」处重设密码", isError = false)
            etCloudEmail.requestFocus()
        }

        btnOpenLocalCuratorAuth.setOnClickListener {
            startActivity(Intent(this, CuratorAuthActivity::class.java))
        }

        btnToggleConnDrawer.setOnClickListener { showConnectionSheet() }

        btnCloudBannerRetry.setOnClickListener {
            val action = activeRetryAction ?: return@setOnClickListener
            action()
        }

        btnCloudSendOtp.setOnClickListener { performSendOtp() }

        cloudOtpInputView.onComplete = { code -> verifyOtp(code) }
        btnCloudVerifyLogin.setOnClickListener {
            val code = cloudOtpInputView.getCode().trim()
            if (code.length != 6) {
                showBanner("请输入完整的 6 位验证码", isError = true)
                return@setOnClickListener
            }
            verifyOtp(code)
        }

        btnCloudPwLogin.setOnClickListener { performPasswordLogin() }

        btnCloudRegister.setOnClickListener { performRegister() }

        btnCloudSyncNow.setOnClickListener {
            if (!ensureServerConfigured()) return@setOnClickListener
            triggerSync()
        }

        btnCloudPickAvatar.setOnClickListener {
            pickAvatarLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }

        btnCloudRemoveAvatar.setOnClickListener {
            setActionEnabled(btnCloudRemoveAvatar, false)
            CloudAuthManager.deleteAvatar(this) { res ->
                if (isFinishing || isDestroyed) return@deleteAvatar
                setActionEnabled(btnCloudRemoveAvatar, true)
                when (res) {
                    is RemoteAuthProvider.Result.Success -> {
                        HapticFeedbackEngine.lightClick(this)
                        Toast.makeText(this, "已恢复像素头像", Toast.LENGTH_SHORT).show()
                        showBanner("已恢复像素头像", isError = false)
                        renderState()
                    }
                    is RemoteAuthProvider.Result.Failure -> {
                        Toast.makeText(this, "移除头像失败：${res.message}", Toast.LENGTH_SHORT).show()
                        showBanner("移除头像失败：${res.message}", isError = true)
                    }
                }
            }
        }

        btnCloudSaveProfile.setOnClickListener {
            val nickname = etCloudNickname.text.toString().trim().ifEmpty { null }
            val bio = etCloudBio.text.toString().trim().ifEmpty { null }
            btnCloudSaveProfile.isEnabled = false
            CloudAuthManager.updateProfile(this, nickname, selectedAvatarKey, bio) { res ->
                if (isFinishing || isDestroyed) return@updateProfile
                btnCloudSaveProfile.isEnabled = true
                when (res) {
                    is RemoteAuthProvider.Result.Success -> {
                        HapticFeedbackEngine.lightClick(this)
                        showBanner("云端个人资料已更新", isError = false)
                        renderState()
                    }
                    is RemoteAuthProvider.Result.Failure -> showBanner("保存资料失败：${res.message}", isError = true)
                }
            }
        }

        btnRefreshSessions.setOnClickListener { loadSessions() }
        btnRefreshShares.setOnClickListener { loadShareLinks() }

        btnCloudSavePassword.setOnClickListener {
            val currentPw = if (CloudAuthManager.hasPassword(this)) etCurrentPassword.text.toString() else null
            val newPw = etNewPassword.text.toString()
            if (newPw.length < 8) {
                showBanner("新密码长度至少 8 位", isError = true)
                return@setOnClickListener
            }
            btnCloudSavePassword.isEnabled = false
            CloudAuthManager.setPassword(this, currentPw, newPw) { res ->
                if (isFinishing || isDestroyed) return@setPassword
                btnCloudSavePassword.isEnabled = true
                when (res) {
                    is RemoteAuthProvider.Result.Success -> {
                        etCurrentPassword.setText("")
                        etNewPassword.setText("")
                        showBanner("登录密码已保存", isError = false)
                        renderState()
                    }
                    is RemoteAuthProvider.Result.Failure -> showBanner("更新密码失败：${res.message}", isError = true)
                }
            }
        }

        btnCloudLogout.setOnClickListener {
            CloudAuthManager.logout(this) {
                if (isFinishing || isDestroyed) return@logout
                Toast.makeText(this, "已退出云账号，本机作品与笔记完整保留", Toast.LENGTH_SHORT).show()
                setResult(Activity.RESULT_OK)
                renderState()
                showBanner("已退出云账号，本机作品与笔记完整保留", isError = false)
            }
        }

        btnCloudDeleteAccount.setOnClickListener {
            ElegantConfirmDialog.show(
                activity = this,
                title = "注销云端账号？",
                message = "将彻底删除云端的账号、会话与全部同步记录（不可恢复）。本机 SQLite 作品与笔记仍会保留。",
                confirmText = "确认注销",
                isDanger = true,
                onConfirm = {
                    startWakeHintTimer()
                    CloudAuthManager.deleteAccount(this) { result ->
                        stopWakeHintTimer()
                        if (isFinishing || isDestroyed) return@deleteAccount
                        when (result) {
                            is RemoteAuthProvider.Result.Success -> {
                                showBanner("云端账号与同步数据已清空，本机数据已保留", isError = false)
                                setResult(Activity.RESULT_OK)
                                renderState()
                            }
                            is RemoteAuthProvider.Result.Failure -> showBanner("注销失败：${result.message}", isError = true)
                        }
                    }
                },
            )
        }
    }

    private fun switchAuthTab(tab: Int) {
        val currentEmail = when (activeTab) {
            TAB_OTP -> etCloudEmail.text.toString().trim()
            TAB_REGISTER -> etRegEmail.text.toString().trim()
            else -> etPwEmail.text.toString().trim()
        }
        if (currentEmail.isNotEmpty()) {
            listOf(etPwEmail, etCloudEmail, etRegEmail).forEach { field ->
                if (field.text.toString().trim() != currentEmail) field.setText(currentEmail)
            }
        }
        activeTab = tab

        val activeInk = ThemeHelper.resolveColor(this, R.attr.rtInk)
        val mutedInk = ThemeHelper.resolveColor(this, R.attr.rtMuted)

        val pwActive = tab == TAB_PASSWORD
        val otpActive = tab == TAB_OTP
        val regActive = tab == TAB_REGISTER

        layoutAuthTabRow.visibility = if (regActive) View.GONE else View.VISIBLE
        layoutRegToggleFooter.visibility = if (regActive) View.GONE else View.VISIBLE

        panelCloudPassword.visibility = if (pwActive) View.VISIBLE else View.GONE
        panelCloudOtp.visibility = if (otpActive) View.VISIBLE else View.GONE
        panelCloudRegister.visibility = if (regActive) View.VISIBLE else View.GONE

        tvTabPassword.setTextColor(if (pwActive) activeInk else mutedInk)
        tvTabPassword.typeface = if (pwActive) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        indicatorTabPassword.visibility = if (pwActive) View.VISIBLE else View.INVISIBLE

        tvTabOtp.setTextColor(if (otpActive) activeInk else mutedInk)
        tvTabOtp.typeface = if (otpActive) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        indicatorTabOtp.visibility = if (otpActive) View.VISIBLE else View.INVISIBLE

        tvCloudCardTitle.text = "阅痕"
        tvCloudCardSubtitle.text = when (tab) {
            TAB_OTP -> "免密验证码登录 · 首次验证自动建号"
            TAB_REGISTER -> "凭内测邀请码创建个人云端账号"
            else -> "与电脑端静谧同步藏库与随想"
        }
        if (!isAuthRequestInFlight) hideBanner()
    }

    private fun showConnectionSheet(initialError: String? = null) {
        if (isFinishing || isDestroyed) return
        connSheet?.dismiss()

        val dialog = BottomSheetDialog(this, R.style.Theme_ReadTrace_BottomSheetDialog)
        val sheetView = layoutInflater.inflate(R.layout.dialog_cloud_conn_sheet, null)
        dialog.setContentView(sheetView)

        val tvUrlLabel = sheetView.findViewById<TextView>(R.id.tvSheetBaseUrlLabel)
        val etUrl = sheetView.findViewById<EditText>(R.id.etSheetBaseUrl)
        val tvStatus = sheetView.findViewById<TextView>(R.id.tvSheetWakeStatus)
        val btnWake = sheetView.findViewById<TextView>(R.id.btnSheetWakeUp)
        val btnSave = sheetView.findViewById<TextView>(R.id.btnSheetSaveUrl)

        val currentUrl = CloudAuthManager.activeBaseUrl(this)
        val lockUrl = !BuildConfig.DEBUG && currentUrl.isNotEmpty()
        tvUrlLabel.visibility = if (lockUrl) View.GONE else View.VISIBLE
        etUrl.visibility = if (lockUrl) View.GONE else View.VISIBLE
        btnSave.text = if (lockUrl) "关闭" else "保存并关闭"
        etUrl.setText(currentUrl)

        if (!initialError.isNullOrBlank()) {
            tvStatus.visibility = View.VISIBLE
            tvStatus.text = initialError
            tvStatus.setTextColor(ContextCompat.getColor(this, R.color.readtrace_danger))
        }

        fun applyUrlInput(): Boolean {
            if (lockUrl) return true
            val raw = etUrl.text.toString().trim()
            if (raw.isEmpty()) {
                tvStatus.visibility = View.VISIBLE
                tvStatus.text = "请输入后端服务地址（例如 https://xxx.onrender.com）"
                tvStatus.setTextColor(ContextCompat.getColor(this, R.color.readtrace_danger))
                return false
            }
            val prevUrl = CloudAuthManager.activeBaseUrl(this)
            if (!CloudAuthManager.saveBaseUrlOverride(this, raw)) {
                tvStatus.visibility = View.VISIBLE
                tvStatus.text = "正式包仅支持 https:// 地址（调试包可使用 http://）"
                tvStatus.setTextColor(ContextCompat.getColor(this, R.color.readtrace_danger))
                return false
            }
            val nextUrl = CloudAuthManager.activeBaseUrl(this)
            val changed = prevUrl.isNotEmpty() && !CloudAuthManager.isSameServerUrl(prevUrl, nextUrl)
            if (changed) {
                connState = if (nextUrl.isBlank()) ConnState.UNCONFIGURED else ConnState.CHECKING
                updateConnSummary(nextUrl)
                renderState()
                showBanner("已切换云端地址，请使用该服务的账号重新登录", isError = false)
                prewarmCloudIfConfigured()
            } else {
                updateConnSummary(nextUrl)
            }
            return true
        }

        btnWake.setOnClickListener {
            if (!applyUrlInput()) return@setOnClickListener
            val gen = ++prewarmGen
            stopPrewarmTicker()
            connState = ConnState.CHECKING
            updateConnSummary(CloudAuthManager.activeBaseUrl(this))
            setActionEnabled(btnWake, false)
            tvStatus.visibility = View.VISIBLE
            tvStatus.setTextColor(ThemeHelper.resolveColor(this, R.attr.rtMuted))
            tvStatus.text = "正在检测 / 唤醒云端服务…"
            CloudAuthManager.healthCheck(this) { ok, msg, elapsedMs ->
                if (isFinishing || isDestroyed || gen != prewarmGen) return@healthCheck
                setActionEnabled(btnWake, true)
                connState = if (ok) ConnState.ONLINE else ConnState.OFFLINE
                updateConnSummary(CloudAuthManager.activeBaseUrl(this))
                val sec = String.format(Locale.getDefault(), "%.1f", elapsedMs / 1000.0)
                tvStatus.text = if (ok) "$msg · 耗时 ${sec}s" else msg
                tvStatus.setTextColor(
                    if (ok) ThemeHelper.resolveColor(this, R.attr.rtAccentText)
                    else ContextCompat.getColor(this, R.color.readtrace_danger),
                )
            }
        }

        btnSave.setOnClickListener {
            if (!lockUrl && etUrl.text.toString().trim().isNotEmpty() && !applyUrlInput()) {
                return@setOnClickListener
            }
            dialog.dismiss()
        }

        connSheet = dialog
        dialog.setOnDismissListener {
            if (connSheet === dialog) connSheet = null
        }
        dialog.show()
    }

    private fun ensureServerConfigured(): Boolean {
        val url = CloudAuthManager.activeBaseUrl(this)
        if (url.isBlank()) {
            showConnectionSheet("请先填写云端后端地址后再继续")
            return false
        }
        updateConnSummary(url)
        return true
    }

    private fun updateConnSummary(url: String, elapsedSec: Int? = null) {
        val effectiveState = if (url.isBlank()) ConnState.UNCONFIGURED else connState
        val isDark = ThemeHelper.isDarkMode(this)
        val dotColor = when (effectiveState) {
            ConnState.UNCONFIGURED, ConnState.CHECKING -> if (isDark) 0xFFD4A054.toInt() else 0xFFC0862E.toInt()
            ConnState.OFFLINE -> ContextCompat.getColor(this, R.color.readtrace_danger)
            ConnState.ONLINE -> if (isDark) 0xFF63B3A3.toInt() else 0xFF2E6A5E.toInt()
        }
        vConnStatusDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(dotColor)
        }
        tvCloudConnSummary.text = resolveConnStateLabel(effectiveState, url, BuildConfig.DEBUG, elapsedSec)
    }

    private fun prewarmCloudIfConfigured() {
        val url = CloudAuthManager.activeBaseUrl(this)
        if (url.isBlank()) {
            connState = ConnState.UNCONFIGURED
            updateConnSummary(url)
            return
        }
        val gen = ++prewarmGen
        stopPrewarmTicker()
        connState = ConnState.CHECKING
        prewarmStartMs = System.currentTimeMillis()
        updateConnSummary(url)

        val ticker = object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed || gen != prewarmGen || connState != ConnState.CHECKING) return
                val sec = wakeProgressSeconds(System.currentTimeMillis() - prewarmStartMs)
                updateConnSummary(CloudAuthManager.activeBaseUrl(this@CloudAuthActivity), elapsedSec = sec)
                handler.postDelayed(this, 1000L)
            }
        }
        prewarmTickRunnable = ticker
        handler.postDelayed(ticker, 3000L)

        CloudAuthManager.healthCheck(this) { ok, _, _ ->
            if (isFinishing || isDestroyed || gen != prewarmGen) return@healthCheck
            stopPrewarmTicker()
            connState = if (ok) ConnState.ONLINE else ConnState.OFFLINE
            updateConnSummary(CloudAuthManager.activeBaseUrl(this))
            if (ok && lastBannerWasRetryableError && !isAuthRequestInFlight) {
                showBanner("云端服务已唤醒，可以继续操作了", isError = false)
            }
        }
    }

    private fun stopPrewarmTicker() {
        prewarmTickRunnable?.let { handler.removeCallbacks(it) }
        prewarmTickRunnable = null
    }

    private fun markServerResult(errorCode: String?, errorMessage: String?) {
        connState = if (errorCode == null && errorMessage == null) {
            ConnState.ONLINE
        } else if (isRetryableCloudError(errorCode, errorMessage)) {
            ConnState.OFFLINE
        } else {
            ConnState.ONLINE
        }
        updateConnSummary(CloudAuthManager.activeBaseUrl(this))
    }

    private fun performSendOtp() {
        if (!ensureServerConfigured()) return
        val email = etCloudEmail.text.toString().trim()
        if (email.isEmpty() || !email.contains('@')) {
            showBanner("请填写有效的邮箱地址", isError = true)
            return
        }
        CloudAuthManager.saveLastInputEmail(this, email)
        isAuthRequestInFlight = true
        setActionEnabled(btnCloudSendOtp, false)
        showBanner("正在发送验证码…", isError = false, showProgress = true)
        startWakeHintTimer()
        CloudAuthManager.requestOtp(this, email) { result ->
            isAuthRequestInFlight = false
            stopWakeHintTimer()
            if (isFinishing || isDestroyed) return@requestOtp
            when (result) {
                is RemoteAuthProvider.Result.Success -> {
                    markServerResult(null, null)
                    layoutCloudOtpSection.visibility = View.VISIBLE
                    cloudOtpInputView.clear()
                    cloudOtpInputView.requestInputFocus()
                    startCountdown(result.data.cooldownSeconds.toInt().coerceAtLeast(1))
                    showBanner("验证码已发送至邮箱（5 分钟内有效）", isError = false)
                }
                is RemoteAuthProvider.Result.Failure -> {
                    setActionEnabled(btnCloudSendOtp, true)
                    markServerResult(result.errorCode, result.message)
                    val retry = if (isRetryableCloudError(result.errorCode, result.message)) {
                        { performSendOtp() }
                    } else {
                        null
                    }
                    showBanner("发送失败：${result.message}", isError = true, onRetry = retry)
                }
            }
        }
    }

    private fun performPasswordLogin() {
        if (!ensureServerConfigured()) return
        val email = etPwEmail.text.toString().trim()
        val password = etPwPassword.text.toString()
        if (!email.contains('@') || password.isEmpty()) {
            showBanner("请填写邮箱和登录密码", isError = true)
            return
        }
        CloudAuthManager.saveLastInputEmail(this, email)
        isAuthRequestInFlight = true
        setActionEnabled(btnCloudPwLogin, false)
        showBanner("正在登录…", isError = false, showProgress = true)
        startWakeHintTimer()
        CloudAuthManager.loginWithPassword(this, email, password) { result ->
            isAuthRequestInFlight = false
            stopWakeHintTimer()
            if (isFinishing || isDestroyed) return@loginWithPassword
            setActionEnabled(btnCloudPwLogin, true)
            when (result) {
                is RemoteAuthProvider.Result.Success -> {
                    markServerResult(null, null)
                    onLoginSucceeded("密码登录成功，正在执行首次双向同步…")
                }
                is RemoteAuthProvider.Result.Failure -> {
                    markServerResult(result.errorCode, result.message)
                    val retry = if (isRetryableCloudError(result.errorCode, result.message)) {
                        { performPasswordLogin() }
                    } else {
                        null
                    }
                    showBanner("登录失败：${result.message}", isError = true, onRetry = retry)
                }
            }
        }
    }

    private fun performRegister() {
        if (!ensureServerConfigured()) return
        val invite = etRegInvite.text.toString().trim()
        val nickname = etRegNickname.text.toString().trim().ifEmpty { null }
        val email = etRegEmail.text.toString().trim()
        val password = etRegPassword.text.toString()
        if (invite.isEmpty() || !email.contains('@') || password.length < 8) {
            showBanner("请填写邀请码、邮箱和至少 8 位密码", isError = true)
            return
        }
        CloudAuthManager.saveLastInputEmail(this, email)
        isAuthRequestInFlight = true
        setActionEnabled(btnCloudRegister, false)
        showBanner("正在创建账号…", isError = false, showProgress = true)
        startWakeHintTimer()
        CloudAuthManager.registerWithPassword(this, email, password, invite, nickname) { result ->
            isAuthRequestInFlight = false
            stopWakeHintTimer()
            if (isFinishing || isDestroyed) return@registerWithPassword
            setActionEnabled(btnCloudRegister, true)
            when (result) {
                is RemoteAuthProvider.Result.Success -> {
                    markServerResult(null, null)
                    onLoginSucceeded("账号创建成功，正在同步数据…")
                }
                is RemoteAuthProvider.Result.Failure -> {
                    markServerResult(result.errorCode, result.message)
                    val retry = if (isRetryableCloudError(result.errorCode, result.message)) {
                        { performRegister() }
                    } else {
                        null
                    }
                    showBanner("注册失败：${result.message}", isError = true, onRetry = retry)
                }
            }
        }
    }

    private fun bindPasswordToggle(editText: EditText, toggleIcon: ImageView) {
        var visible = false
        toggleIcon.setOnClickListener {
            visible = !visible
            val selection = editText.selectionEnd.coerceAtLeast(0)
            editText.inputType = if (visible) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            } else {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            editText.setSelection(selection.coerceAtMost(editText.text.length))
            toggleIcon.setImageResource(if (visible) R.drawable.ic_eye_off_line else R.drawable.ic_eye_line)
        }
    }

    private fun setActionEnabled(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        view.alpha = if (enabled) 1f else 0.52f
    }

    private fun verifyOtp(code: String) {
        if (!ensureServerConfigured()) return
        val email = etCloudEmail.text.toString().trim()
        if (email.isEmpty() || !email.contains('@')) {
            showBanner("请先填写有效的邮箱地址", isError = true)
            return
        }
        CloudAuthManager.saveLastInputEmail(this, email)
        isAuthRequestInFlight = true
        setActionEnabled(btnCloudVerifyLogin, false)
        showBanner("正在验证并登录…", isError = false, showProgress = true)
        startWakeHintTimer()
        CloudAuthManager.verifyOtp(this, email, code) { result ->
            isAuthRequestInFlight = false
            stopWakeHintTimer()
            if (isFinishing || isDestroyed) return@verifyOtp
            setActionEnabled(btnCloudVerifyLogin, true)
            when (result) {
                is RemoteAuthProvider.Result.Success -> {
                    markServerResult(null, null)
                    onLoginSucceeded("登录成功，正在执行首次双向同步…")
                }
                is RemoteAuthProvider.Result.Failure -> {
                    markServerResult(result.errorCode, result.message)
                    cloudOtpInputView.flashError()
                    cloudOtpInputView.clear()
                    val retry = if (isRetryableCloudError(result.errorCode, result.message)) {
                        { verifyOtp(code) }
                    } else {
                        null
                    }
                    showBanner("验证失败：${result.message}", isError = true, onRetry = retry)
                }
            }
        }
    }

    private fun onLoginSucceeded(msg: String) {
        HapticFeedbackEngine.stampImpact(this)
        setResult(Activity.RESULT_OK)
        renderState()
        showBanner(msg, isError = false, showProgress = true)
        triggerSync()
    }

    private fun triggerSync() {
        isAuthRequestInFlight = true
        setActionEnabled(btnCloudSyncNow, false)
        btnCloudSyncNow.text = "同步中…"
        startWakeHintTimer("正在双向同步藏库至云端（首次全量可能需数十秒")
        CloudSyncEngine.performSync(this) { result ->
            isAuthRequestInFlight = false
            stopWakeHintTimer()
            if (isFinishing || isDestroyed) return@performSync
            setActionEnabled(btnCloudSyncNow, true)
            btnCloudSyncNow.text = "立即双向同步"
            val retryable = !result.success && isRetryableCloudError(null, result.message)
            if (result.success) {
                markServerResult(null, null)
            } else if (retryable) {
                markServerResult("NETWORK_ERROR", result.message)
            }
            showBanner(result.message, isError = !result.success, onRetry = if (retryable) ({ triggerSync() }) else null)
            renderState()
        }
    }

    private fun loadSessions() {
        layoutSessionsList.removeAllViews()
        layoutSessionsList.addView(emptyHint("正在加载登录设备…"))

        CloudAuthManager.listSessions(this) { res ->
            if (isFinishing || isDestroyed) return@listSessions
            layoutSessionsList.removeAllViews()
            when (res) {
                is RemoteAuthProvider.Result.Success -> {
                    if (res.data.isEmpty()) {
                        layoutSessionsList.addView(emptyHint("暂无活跃设备"))
                        return@listSessions
                    }
                    val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                    res.data.forEachIndexed { idx, s ->
                        if (idx > 0) {
                            layoutSessionsList.addView(
                                View(this).apply {
                                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
                                    setBackgroundColor(ThemeHelper.resolveColor(this@CloudAuthActivity, R.attr.rtDivider))
                                },
                            )
                        }
                        val row = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(0, dp(10), 0, dp(10))
                        }
                        val metaCol = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        }
                        metaCol.addView(
                            TextView(this).apply {
                                text = if (s.current) "${s.deviceName} · 当前设备" else s.deviceName
                                textSize = 13.5f
                                typeface = Typeface.DEFAULT_BOLD
                                setTextColor(ThemeHelper.resolveColor(this@CloudAuthActivity, R.attr.rtInk))
                            },
                        )
                        metaCol.addView(
                            TextView(this).apply {
                                text = "登录于 ${fmt.format(Date(s.createdAtEpochMs))}"
                                textSize = 11.5f
                                setTextColor(ThemeHelper.resolveColor(this@CloudAuthActivity, R.attr.rtMuted))
                            },
                        )
                        row.addView(metaCol)

                        if (!s.current) {
                            val kickBtn = TextView(this).apply {
                                text = "下线"
                                textSize = 12.5f
                                typeface = Typeface.DEFAULT_BOLD
                                setTextColor(ContextCompat.getColor(this@CloudAuthActivity, R.color.readtrace_danger))
                                setPadding(dp(10), dp(6), dp(6), dp(6))
                                isClickable = true
                                isFocusable = true
                                setOnClickListener {
                                    CloudAuthManager.revokeSession(this@CloudAuthActivity, s.id) { revRes ->
                                        if (isFinishing || isDestroyed) return@revokeSession
                                        if (revRes is RemoteAuthProvider.Result.Success) {
                                            showBanner("已将 ${s.deviceName} 下线", isError = false)
                                            loadSessions()
                                        } else if (revRes is RemoteAuthProvider.Result.Failure) {
                                            showBanner("下线失败：${revRes.message}", isError = true)
                                        }
                                    }
                                }
                            }
                            row.addView(kickBtn)
                        }
                        layoutSessionsList.addView(row)
                    }
                }
                is RemoteAuthProvider.Result.Failure -> {
                    layoutSessionsList.addView(emptyHint("加载失败：${res.message}"))
                }
            }
        }
    }

    private fun loadShareLinks() {
        layoutShareLinksList.removeAllViews()
        val client = RemoteAuthProviders.syncClient(CloudAuthManager.activeBaseUrl(this)) ?: run {
            layoutShareLinksList.addView(emptyHint("未配置云端后端"))
            return
        }
        layoutShareLinksList.addView(emptyHint("正在加载分享链接…"))
        com.example.readtrace.util.AppExecutors.io.execute {
            val first = client.listShareLinks(CloudAuthManager.accessToken(this))
            val res = if (first is RemoteSyncClient.Result.Failure && first.httpCode == 401 && CloudAuthManager.refreshSessionSync(this)) {
                client.listShareLinks(CloudAuthManager.accessToken(this))
            } else {
                first
            }
            com.example.readtrace.util.AppExecutors.onMain {
                if (isFinishing || isDestroyed) return@onMain
                layoutShareLinksList.removeAllViews()
                when (res) {
                    is RemoteSyncClient.Result.Success -> {
                        if (res.data.isEmpty()) {
                            layoutShareLinksList.addView(emptyHint("暂无分享链接，可在展厅详情页点击「分享」生成"))
                            return@onMain
                        }
                        res.data.forEachIndexed { idx, link ->
                            if (idx > 0) {
                                layoutShareLinksList.addView(
                                    View(this).apply {
                                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
                                        setBackgroundColor(ThemeHelper.resolveColor(this@CloudAuthActivity, R.attr.rtDivider))
                                    },
                                )
                            }
                            val row = LinearLayout(this).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                setPadding(0, dp(10), 0, dp(10))
                            }
                            val meta = LinearLayout(this).apply {
                                orientation = LinearLayout.VERTICAL
                                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                            }
                            meta.addView(
                                TextView(this).apply {
                                    text = link.title
                                    textSize = 13.5f
                                    typeface = Typeface.DEFAULT_BOLD
                                    setTextColor(ThemeHelper.resolveColor(this@CloudAuthActivity, R.attr.rtInk))
                                },
                            )
                            val stateText = when {
                                link.revoked -> "已撤销"
                                link.expired -> "已过期"
                                else -> "有效中"
                            }
                            meta.addView(
                                TextView(this).apply {
                                    text = "${link.shareType} · $stateText · 阅览 ${link.viewCount} 次"
                                    textSize = 11.5f
                                    setTextColor(ThemeHelper.resolveColor(this@CloudAuthActivity, R.attr.rtMuted))
                                },
                            )
                            row.addView(meta)
                            if (!link.revoked) {
                                val revokeBtn = TextView(this).apply {
                                    text = "撤销"
                                    textSize = 12.5f
                                    typeface = Typeface.DEFAULT_BOLD
                                    setTextColor(ContextCompat.getColor(this@CloudAuthActivity, R.color.readtrace_danger))
                                    setPadding(dp(10), dp(6), dp(6), dp(6))
                                    isClickable = true
                                    isFocusable = true
                                    setOnClickListener {
                                        com.example.readtrace.util.AppExecutors.io.execute {
                                            val r = client.revokeShareLink(CloudAuthManager.accessToken(this@CloudAuthActivity), link.id)
                                            com.example.readtrace.util.AppExecutors.onMain {
                                                if (isFinishing || isDestroyed) return@onMain
                                                if (r is RemoteSyncClient.Result.Success) {
                                                    showBanner("已撤销分享「${link.title}」", isError = false)
                                                    loadShareLinks()
                                                } else if (r is RemoteSyncClient.Result.Failure) {
                                                    showBanner("撤销失败：${r.message}", isError = true)
                                                }
                                            }
                                        }
                                    }
                                }
                                row.addView(revokeBtn)
                            }
                            layoutShareLinksList.addView(row)
                        }
                    }
                    is RemoteSyncClient.Result.Failure -> layoutShareLinksList.addView(emptyHint("加载失败：${res.message}"))
                }
            }
        }
    }

    private fun emptyHint(msg: String): TextView = TextView(this).apply {
        text = msg
        textSize = 12f
        setTextColor(ThemeHelper.resolveColor(this@CloudAuthActivity, R.attr.rtMuted))
        setPadding(0, dp(6), 0, dp(6))
    }

    private fun renderState() {
        val loggedIn = CloudAuthManager.isLoggedIn(this)
        tvTopBarTitle.visibility = if (loggedIn) View.VISIBLE else View.INVISIBLE
        layoutAuthHero.visibility = if (loggedIn) View.GONE else View.VISIBLE
        layoutCloudLoginSection.visibility = if (loggedIn) View.GONE else View.VISIBLE
        layoutRegToggleFooter.visibility = if (loggedIn || activeTab == TAB_REGISTER) View.GONE else View.VISIBLE
        spacerAuthTop.visibility = if (loggedIn) View.GONE else View.VISIBLE
        spacerAuthBottom.visibility = if (loggedIn) View.GONE else View.VISIBLE
        layoutCloudLoggedInSection.visibility = if (loggedIn) View.VISIBLE else View.GONE
        btnOpenLocalCuratorAuth.visibility = if (loggedIn) View.GONE else View.VISIBLE

        if (loggedIn) {
            val email = CloudAuthManager.currentEmail(this)
            val nickname = CloudAuthManager.currentNickname(this).ifBlank { email.substringBefore('@').ifBlank { "阅痕用户" } }
            val bio = CloudAuthManager.currentBio(this).ifBlank { "已绑定云端同步账号" }
            val account = CuratorAccountManager.getInstance(this).currentAccount ?: CuratorAccount(
                userId = CloudAuthManager.currentUserId(this),
                email = email,
                nickname = nickname,
                bio = bio,
                avatarKey = CloudAuthManager.currentAvatarKey(this),
                curatorTitle = "云端同步账号",
            )
            cloudPassPreviewCard.bind(account.copy(email = email, nickname = nickname, bio = bio), AuthStatus.AUTHENTICATED)

            selectedAvatarKey = CloudAuthManager.currentAvatarKey(this)
            bindCloudAvatarPreview(account.copy(avatarKey = selectedAvatarKey))
            etCloudNickname.setText(CloudAuthManager.currentNickname(this))
            etCloudBio.setText(CloudAuthManager.currentBio(this))

            val hasPw = CloudAuthManager.hasPassword(this)
            tvCloudPwHeading.text = if (hasPw) "修改登录密码" else "设置登录密码"
            layoutCurrentPasswordWrap.visibility = if (hasPw) View.VISIBLE else View.GONE

            val lastAt = CloudAuthManager.lastSyncAt(this)
            val timeStr = if (lastAt > 0L) {
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(lastAt))
            } else {
                "尚未同步"
            }
            val err = CloudAuthManager.lastSyncError(this)
            val summary = CloudAuthManager.lastSyncSummary(this).ifBlank { "点击下方按钮执行首次双向同步" }
            tvCloudSyncDetail.text = buildString {
                append("上次同步：").append(timeStr).append('\n')
                append("同步游标：#").append(CloudAuthManager.lastCursor(this@CloudAuthActivity)).append('\n')
                append(if (err.isNullOrBlank()) summary else "最近异常：$err")
            }
            com.example.readtrace.util.AppExecutors.io.execute {
                val counts = CloudSyncEngine.readScopeCounts(this)
                com.example.readtrace.util.AppExecutors.onMain {
                    if (isFinishing || isDestroyed) return@onMain
                    tvScopeBooksCount.text = counts.books.toString()
                    tvScopeNotesCount.text = counts.notes.toString()
                    tvScopeExhibitionsCount.text = counts.exhibitions.toString()
                    tvScopePrefsState.text = if (counts.preferencesSynced) "已同步" else "待同步"
                }
            }
            loadSessions()
            loadShareLinks()
        }
    }

    private fun startWakeHintTimer(prefix: String = "正在唤醒云端服务（免费实例冷启动通常需要 30～60 秒") {
        stopWakeHintTimer()
        slowStartMs = System.currentTimeMillis()
        val runnable = object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed) return
                val sec = wakeProgressSeconds(System.currentTimeMillis() - slowStartMs)
                showBanner(
                    "$prefix，已等待 ${sec}s / ${WAKE_TIMEOUT_SECONDS}s），请稍候…",
                    isError = false,
                    showProgress = true,
                    progressSec = sec,
                )
                handler.postDelayed(this, 1000L)
            }
        }
        slowTimerRunnable = runnable
        handler.postDelayed(runnable, 2500L)
    }

    private fun stopWakeHintTimer() {
        slowTimerRunnable?.let { handler.removeCallbacks(it) }
        slowTimerRunnable = null
    }

    private fun startCountdown(seconds: Int) {
        countdownTimer?.cancel()
        setActionEnabled(btnCloudSendOtp, false)
        countdownTimer = object : CountDownTimer(seconds * 1000L, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                val remain = (millisUntilFinished / 1000L).toInt().coerceAtLeast(1)
                btnCloudSendOtp.text = "${remain}s 后可重新发送"
            }

            override fun onFinish() {
                setActionEnabled(btnCloudSendOtp, true)
                btnCloudSendOtp.text = "重新发送验证码"
            }
        }.start()
    }

    private fun restoreCooldownIfNeeded() {
        val remain = CloudAuthManager.remainingOtpCooldownSeconds(this)
        if (remain > 0) startCountdown(remain)
    }

    private fun hideBanner() {
        activeRetryAction = null
        lastBannerWasRetryableError = false
        pbCloudWakeProgress.visibility = View.GONE
        pbCloudWakeBar.visibility = View.GONE
        btnCloudBannerRetry.visibility = View.GONE
        layoutCloudStatusBanner.visibility = View.GONE
    }

    private fun showBanner(
        message: String,
        isError: Boolean,
        showProgress: Boolean = false,
        progressSec: Int? = null,
        onRetry: (() -> Unit)? = null,
    ) {
        activeRetryAction = onRetry
        lastBannerWasRetryableError = isError && onRetry != null
        layoutCloudStatusBanner.visibility = View.VISIBLE
        pbCloudWakeProgress.visibility = if (showProgress) View.VISIBLE else View.GONE
        if (progressSec != null) {
            pbCloudWakeBar.visibility = View.VISIBLE
            pbCloudWakeBar.max = WAKE_TIMEOUT_SECONDS
            pbCloudWakeBar.progress = progressSec.coerceIn(0, WAKE_TIMEOUT_SECONDS)
        } else {
            pbCloudWakeBar.visibility = View.GONE
        }
        btnCloudBannerRetry.visibility = if (onRetry != null) View.VISIBLE else View.GONE
        tvCloudStatusBanner.text = message
        val color = if (isError) {
            ContextCompat.getColor(this, R.color.readtrace_danger)
        } else {
            ThemeHelper.resolveColor(this, R.attr.rtInk)
        }
        tvCloudStatusBanner.setTextColor(color)
    }

    private fun bindCloudAvatarPreview(account: CuratorAccount) {
        val bitmap = CuratorAvatarManager.loadAvatarBitmap(this)
        val ringColor = ThemeHelper.resolveColor(this, R.attr.rtDivider)
        val fillColor = ThemeHelper.resolveColor(this, R.attr.rtGlassSoft)
        tvCloudAvatarGlyph.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fillColor)
            setStroke(dp(1), ringColor)
        }
        if (bitmap != null) {
            ivCloudAvatarPreview.setImageBitmap(bitmap)
            ivCloudAvatarPreview.visibility = View.VISIBLE
            tvCloudAvatarGlyph.visibility = View.GONE
            btnCloudRemoveAvatar.visibility = View.VISIBLE
        } else {
            ivCloudAvatarPreview.setImageDrawable(
                PixelAvatarHelper.createCircularDrawable(
                    context = this,
                    rawKeyOrGlyph = selectedAvatarKey,
                    fallbackSeed = account.nickname,
                    sizeDp = 54,
                ),
            )
            ivCloudAvatarPreview.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(fillColor)
                setStroke(dp(1), ringColor)
            }
            ivCloudAvatarPreview.setPadding(dp(1), dp(1), dp(1), dp(1))
            ivCloudAvatarPreview.visibility = View.VISIBLE
            tvCloudAvatarGlyph.visibility = View.GONE
            tvCloudAvatarGlyph.text = ""
            btnCloudRemoveAvatar.visibility = View.GONE
        }
        AvatarChipBuilder.setup(this, layoutCloudAvatarPresets, selectedAvatarKey) { key ->
            selectedAvatarKey = key
            bindCloudAvatarPreview(account.copy(avatarKey = key))
            cloudPassPreviewCard.bind(account.copy(avatarKey = key), AuthStatus.AUTHENTICATED)
            if (CuratorAvatarManager.hasLocalAvatar(this)) {
                Toast.makeText(this, "已选像素头像（移除自定义照片后生效，记得点「保存资料」）", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "已预览像素头像，点下方「保存资料」同步至云端", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun uploadSelectedAvatar(uri: Uri) {
        setActionEnabled(btnCloudPickAvatar, false)
        Toast.makeText(this, "正在处理并上传头像…", Toast.LENGTH_SHORT).show()
        showBanner("正在处理并上传头像…", isError = false)
        com.example.readtrace.util.AppExecutors.io.execute {
            val bytes = CuratorAvatarManager.decodeAndCompressAvatar(this, uri)
            com.example.readtrace.util.AppExecutors.onMain {
                if (isFinishing || isDestroyed) return@onMain
                if (bytes == null) {
                    setActionEnabled(btnCloudPickAvatar, true)
                    Toast.makeText(this, "无法读取或压缩所选图片，请换一张重试", Toast.LENGTH_SHORT).show()
                    showBanner("无法读取或压缩所选图片，请换一张 JPG/PNG/WebP 重试", isError = true)
                    return@onMain
                }
                CloudAuthManager.uploadAvatar(this, bytes, "image/jpeg") { res ->
                    if (isFinishing || isDestroyed) return@uploadAvatar
                    setActionEnabled(btnCloudPickAvatar, true)
                    when (res) {
                        is RemoteAuthProvider.Result.Success -> {
                            HapticFeedbackEngine.stampImpact(this)
                            Toast.makeText(this, "头像已上传并同步至云端", Toast.LENGTH_SHORT).show()
                            showBanner("头像已上传并同步至云端", isError = false)
                            renderState()
                        }
                        is RemoteAuthProvider.Result.Failure -> {
                            Toast.makeText(this, "上传头像失败：${res.message}", Toast.LENGTH_LONG).show()
                            showBanner("上传头像失败：${res.message}", isError = true)
                        }
                    }
                }
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        connSheet?.dismiss()
        connSheet = null
        stopPrewarmTicker()
        stopWakeHintTimer()
        countdownTimer?.cancel()
        countdownTimer = null
        super.onDestroy()
    }

    internal enum class ConnState {
        UNCONFIGURED,
        CHECKING,
        ONLINE,
        OFFLINE,
    }

    companion object {
        private const val TAB_PASSWORD = 0
        private const val TAB_OTP = 1
        private const val TAB_REGISTER = 2
        internal const val WAKE_TIMEOUT_SECONDS = 65

        internal fun wakeProgressSeconds(elapsedMs: Long): Int =
            (elapsedMs / 1000L).toInt().coerceIn(1, WAKE_TIMEOUT_SECONDS)

        internal fun resolveConnStateLabel(
            state: ConnState,
            url: String,
            isDebug: Boolean,
            elapsedSec: Int? = null,
        ): String {
            if (url.isBlank() || state == ConnState.UNCONFIGURED) return "配置后端"
            return when (state) {
                ConnState.CHECKING -> if (elapsedSec != null && elapsedSec > 0) "唤醒中 ${elapsedSec}s" else "唤醒中…"
                ConnState.OFFLINE -> if (isDebug) "连接异常" else "暂未连通"
                ConnState.ONLINE -> if (isDebug) {
                    url.removePrefix("https://").removePrefix("http://")
                } else {
                    "云端在线"
                }
                ConnState.UNCONFIGURED -> "配置后端"
            }
        }

        internal fun isRetryableCloudError(errorCode: String?, message: String?): Boolean {
            if (errorCode in setOf("NETWORK_ERROR", "HTTP_408", "HTTP_502", "HTTP_503", "HTTP_504")) {
                return true
            }
            val msg = message.orEmpty()
            return msg.contains("超时") ||
                msg.contains("中断") ||
                msg.contains("唤醒") ||
                msg.contains("休眠") ||
                msg.contains("暂无法连接") ||
                msg.contains("无法解析")
        }
    }
}
