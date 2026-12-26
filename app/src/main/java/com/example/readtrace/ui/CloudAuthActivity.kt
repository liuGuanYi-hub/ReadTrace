package com.example.readtrace.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.readtrace.BuildConfig
import com.example.readtrace.R
import com.example.readtrace.auth.CloudAuthManager
import com.example.readtrace.auth.CuratorAccountManager
import com.example.readtrace.auth.RemoteAuthProvider
import com.example.readtrace.model.AuthStatus
import com.example.readtrace.model.CuratorAccount
import com.example.readtrace.sync.CloudSyncEngine
import com.example.readtrace.util.ElegantConfirmDialog
import com.example.readtrace.util.FloatingBack
import com.example.readtrace.util.HapticFeedbackEngine
import com.example.readtrace.util.ThemeHelper
import com.example.readtrace.util.ViewAnimationHelper
import com.example.readtrace.widget.CuratorPassCardView
import com.example.readtrace.widget.OtpInputView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 云端账号与增量同步控制台（遵循 `DESIGN.md` 动态主题 Token 与零双重内边距规范）。
 *
 * 覆盖：邮箱验证码 / 密码登录 / 邀请码注册、冷启动唤醒提示、通行证资料编辑、
 * 登录设备列表与下线、设置或修改密码、退出与注销。
 */
class CloudAuthActivity : AppCompatActivity() {

    private lateinit var tvCloudStatusBanner: TextView

    // 未登录视图
    private lateinit var layoutCloudLoginSection: LinearLayout
    private lateinit var tvCloudCardTitle: TextView
    private lateinit var tvCloudCardSubtitle: TextView
    private lateinit var tabCloudOtp: TextView
    private lateinit var tabCloudPassword: TextView
    private lateinit var tabCloudRegister: TextView
    private lateinit var panelCloudOtp: LinearLayout
    private lateinit var panelCloudPassword: LinearLayout
    private lateinit var panelCloudRegister: LinearLayout

    private lateinit var etCloudEmail: EditText
    private lateinit var btnCloudSendOtp: TextView
    private lateinit var layoutCloudOtpSection: LinearLayout
    private lateinit var cloudOtpInputView: OtpInputView
    private lateinit var btnCloudVerifyLogin: TextView

    private lateinit var etPwEmail: EditText
    private lateinit var etPwPassword: EditText
    private lateinit var btnTogglePwLoginEye: ImageView
    private lateinit var btnCloudPwLogin: TextView
    private lateinit var btnForgotPwHint: TextView

    private lateinit var etRegInvite: EditText
    private lateinit var etRegNickname: EditText
    private lateinit var etRegEmail: EditText
    private lateinit var etRegPassword: EditText
    private lateinit var btnToggleRegPwEye: ImageView
    private lateinit var btnCloudRegister: TextView

    private lateinit var btnToggleConnDrawer: View
    private lateinit var tvCloudConnSummary: TextView
    private lateinit var tvCloudConnActionLabel: TextView
    private lateinit var layoutCloudConnDrawer: LinearLayout
    private lateinit var etCloudBaseUrl: EditText
    private lateinit var btnCloudWakeUp: TextView
    private lateinit var tvCloudWakeStatus: TextView
    private lateinit var btnOpenLocalCuratorAuth: TextView

    // 已登录视图
    private lateinit var layoutCloudLoggedInSection: LinearLayout
    private lateinit var cloudPassPreviewCard: CuratorPassCardView
    private lateinit var tvCloudSyncDetail: TextView
    private lateinit var btnCloudSyncNow: TextView
    private lateinit var etCloudNickname: EditText
    private lateinit var etCloudBio: EditText
    private lateinit var btnCloudSaveProfile: TextView
    private lateinit var btnRefreshSessions: TextView
    private lateinit var layoutSessionsList: LinearLayout
    private lateinit var tvCloudPwHeading: TextView
    private lateinit var layoutCurrentPasswordWrap: View
    private lateinit var etCurrentPassword: EditText
    private lateinit var btnToggleCurPwEye: ImageView
    private lateinit var etNewPassword: EditText
    private lateinit var btnToggleNewPwEye: ImageView
    private lateinit var btnCloudSavePassword: TextView
    private lateinit var btnCloudLogout: TextView
    private lateinit var btnCloudDeleteAccount: TextView

    private var activeTab: Int = TAB_OTP

    private val handler = Handler(Looper.getMainLooper())
    private var countdownTimer: CountDownTimer? = null
    private var slowTimerRunnable: Runnable? = null
    private var slowStartMs: Long = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_cloud_auth)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.cloudAuthRoot)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        FloatingBack.install(this, lightInDayMode = true)
        initViews()
        bindListeners()
        switchAuthTab(TAB_OTP)
        renderState()
        restoreCooldownIfNeeded()
    }

    private fun initViews() {
        tvCloudStatusBanner = findViewById(R.id.tvCloudStatusBanner)

        layoutCloudLoginSection = findViewById(R.id.layoutCloudLoginSection)
        tvCloudCardTitle = findViewById(R.id.tvCloudCardTitle)
        tvCloudCardSubtitle = findViewById(R.id.tvCloudCardSubtitle)
        tabCloudOtp = findViewById(R.id.tabCloudOtp)
        tabCloudPassword = findViewById(R.id.tabCloudPassword)
        tabCloudRegister = findViewById(R.id.tabCloudRegister)
        panelCloudOtp = findViewById(R.id.panelCloudOtp)
        panelCloudPassword = findViewById(R.id.panelCloudPassword)
        panelCloudRegister = findViewById(R.id.panelCloudRegister)

        etCloudEmail = findViewById(R.id.etCloudEmail)
        btnCloudSendOtp = findViewById(R.id.btnCloudSendOtp)
        layoutCloudOtpSection = findViewById(R.id.layoutCloudOtpSection)
        cloudOtpInputView = findViewById(R.id.cloudOtpInputView)
        btnCloudVerifyLogin = findViewById(R.id.btnCloudVerifyLogin)

        etPwEmail = findViewById(R.id.etPwEmail)
        etPwPassword = findViewById(R.id.etPwPassword)
        btnTogglePwLoginEye = findViewById(R.id.btnTogglePwLoginEye)
        btnCloudPwLogin = findViewById(R.id.btnCloudPwLogin)
        btnForgotPwHint = findViewById(R.id.btnForgotPwHint)

        etRegInvite = findViewById(R.id.etRegInvite)
        etRegNickname = findViewById(R.id.etRegNickname)
        etRegEmail = findViewById(R.id.etRegEmail)
        etRegPassword = findViewById(R.id.etRegPassword)
        btnToggleRegPwEye = findViewById(R.id.btnToggleRegPwEye)
        btnCloudRegister = findViewById(R.id.btnCloudRegister)

        btnToggleConnDrawer = findViewById(R.id.btnToggleConnDrawer)
        tvCloudConnSummary = findViewById(R.id.tvCloudConnSummary)
        tvCloudConnActionLabel = findViewById(R.id.tvCloudConnActionLabel)
        layoutCloudConnDrawer = findViewById(R.id.layoutCloudConnDrawer)
        etCloudBaseUrl = findViewById(R.id.etCloudBaseUrl)
        btnCloudWakeUp = findViewById(R.id.btnCloudWakeUp)
        tvCloudWakeStatus = findViewById(R.id.tvCloudWakeStatus)
        btnOpenLocalCuratorAuth = findViewById(R.id.btnOpenLocalCuratorAuth)

        layoutCloudLoggedInSection = findViewById(R.id.layoutCloudLoggedInSection)
        cloudPassPreviewCard = findViewById(R.id.cloudPassPreviewCard)
        tvCloudSyncDetail = findViewById(R.id.tvCloudSyncDetail)
        btnCloudSyncNow = findViewById(R.id.btnCloudSyncNow)
        etCloudNickname = findViewById(R.id.etCloudNickname)
        etCloudBio = findViewById(R.id.etCloudBio)
        btnCloudSaveProfile = findViewById(R.id.btnCloudSaveProfile)
        btnRefreshSessions = findViewById(R.id.btnRefreshSessions)
        layoutSessionsList = findViewById(R.id.layoutSessionsList)
        tvCloudPwHeading = findViewById(R.id.tvCloudPwHeading)
        layoutCurrentPasswordWrap = findViewById(R.id.layoutCurrentPasswordWrap)
        etCurrentPassword = findViewById(R.id.etCurrentPassword)
        btnToggleCurPwEye = findViewById(R.id.btnToggleCurPwEye)
        etNewPassword = findViewById(R.id.etNewPassword)
        btnToggleNewPwEye = findViewById(R.id.btnToggleNewPwEye)
        btnCloudSavePassword = findViewById(R.id.btnCloudSavePassword)
        btnCloudLogout = findViewById(R.id.btnCloudLogout)
        btnCloudDeleteAccount = findViewById(R.id.btnCloudDeleteAccount)

        val currentUrl = CloudAuthManager.activeBaseUrl(this)
        etCloudBaseUrl.setText(currentUrl)
        updateConnSummary(currentUrl)
        if (!BuildConfig.DEBUG && currentUrl.isNotEmpty()) {
            // 正式包已内置线上地址时，不向普通用户暴露域名编辑框，仅保留服务唤醒检测
            etCloudBaseUrl.visibility = View.GONE
            tvCloudConnSummary.text = "云端同步服务"
            tvCloudConnActionLabel.text = "服务检测"
        } else if (currentUrl.isEmpty()) {
            layoutCloudConnDrawer.visibility = View.VISIBLE
        }

        val lastEmail = CloudAuthManager.lastInputEmail(this)
        if (lastEmail.isNotEmpty()) {
            etCloudEmail.setText(lastEmail)
            etPwEmail.setText(lastEmail)
            etRegEmail.setText(lastEmail)
        }

        listOf(
            btnCloudSendOtp, btnCloudVerifyLogin, btnCloudPwLogin, btnCloudRegister,
            btnCloudWakeUp, btnCloudSyncNow, btnCloudSaveProfile, btnCloudSavePassword, btnCloudLogout,
        ).forEach { ViewAnimationHelper.attachSpringTouch(it) }
    }

    private fun bindListeners() {
        tabCloudOtp.setOnClickListener { switchAuthTab(TAB_OTP) }
        tabCloudPassword.setOnClickListener { switchAuthTab(TAB_PASSWORD) }
        tabCloudRegister.setOnClickListener { switchAuthTab(TAB_REGISTER) }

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

        btnToggleConnDrawer.setOnClickListener {
            layoutCloudConnDrawer.visibility =
                if (layoutCloudConnDrawer.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        btnCloudWakeUp.setOnClickListener {
            if (!saveUrlFromInput()) return@setOnClickListener
            setActionEnabled(btnCloudWakeUp, false)
            tvCloudWakeStatus.text = "检测中…"
            startWakeHintTimer()
            CloudAuthManager.healthCheck(this) { ok, msg, elapsedMs ->
                stopWakeHintTimer()
                if (isFinishing || isDestroyed) return@healthCheck
                setActionEnabled(btnCloudWakeUp, true)
                val sec = String.format(Locale.getDefault(), "%.1f", elapsedMs / 1000.0)
                tvCloudWakeStatus.text = if (ok) "$msg · ${sec}s" else msg
                showBanner(if (ok) "云端服务已就绪（耗时 ${sec}s）" else msg, isError = !ok)
            }
        }

        btnCloudSendOtp.setOnClickListener {
            if (!saveUrlFromInput()) return@setOnClickListener
            val email = etCloudEmail.text.toString().trim()
            if (email.isEmpty() || !email.contains('@')) {
                showBanner("请填写有效的邮箱地址", isError = true)
                return@setOnClickListener
            }
            CloudAuthManager.saveLastInputEmail(this, email)
            setActionEnabled(btnCloudSendOtp, false)
            showBanner("正在发送验证码…", isError = false)
            startWakeHintTimer()
            CloudAuthManager.requestOtp(this, email) { result ->
                stopWakeHintTimer()
                if (isFinishing || isDestroyed) return@requestOtp
                when (result) {
                    is RemoteAuthProvider.Result.Success -> {
                        layoutCloudOtpSection.visibility = View.VISIBLE
                        cloudOtpInputView.clear()
                        cloudOtpInputView.requestInputFocus()
                        startCountdown(result.data.cooldownSeconds.toInt().coerceAtLeast(1))
                        showBanner("验证码已发送至邮箱（5 分钟内有效）", isError = false)
                    }
                    is RemoteAuthProvider.Result.Failure -> {
                        setActionEnabled(btnCloudSendOtp, true)
                        showBanner("发送失败：${result.message}", isError = true)
                    }
                }
            }
        }

        cloudOtpInputView.onComplete = { code -> verifyOtp(code) }
        btnCloudVerifyLogin.setOnClickListener {
            val code = cloudOtpInputView.getCode().trim()
            if (code.length != 6) {
                showBanner("请输入完整的 6 位验证码", isError = true)
                return@setOnClickListener
            }
            verifyOtp(code)
        }

        btnCloudPwLogin.setOnClickListener {
            if (!saveUrlFromInput()) return@setOnClickListener
            val email = etPwEmail.text.toString().trim()
            val password = etPwPassword.text.toString()
            if (!email.contains('@') || password.isEmpty()) {
                showBanner("请填写邮箱和登录密码", isError = true)
                return@setOnClickListener
            }
            CloudAuthManager.saveLastInputEmail(this, email)
            setActionEnabled(btnCloudPwLogin, false)
            showBanner("正在登录…", isError = false)
            startWakeHintTimer()
            CloudAuthManager.loginWithPassword(this, email, password) { result ->
                stopWakeHintTimer()
                if (isFinishing || isDestroyed) return@loginWithPassword
                setActionEnabled(btnCloudPwLogin, true)
                when (result) {
                    is RemoteAuthProvider.Result.Success -> onLoginSucceeded("密码登录成功，正在执行首次双向同步…")
                    is RemoteAuthProvider.Result.Failure -> showBanner("登录失败：${result.message}", isError = true)
                }
            }
        }

        btnCloudRegister.setOnClickListener {
            if (!saveUrlFromInput()) return@setOnClickListener
            val invite = etRegInvite.text.toString().trim()
            val nickname = etRegNickname.text.toString().trim().ifEmpty { null }
            val email = etRegEmail.text.toString().trim()
            val password = etRegPassword.text.toString()
            if (invite.isEmpty() || !email.contains('@') || password.length < 8) {
                showBanner("请填写邀请码、邮箱和至少 8 位密码", isError = true)
                return@setOnClickListener
            }
            CloudAuthManager.saveLastInputEmail(this, email)
            setActionEnabled(btnCloudRegister, false)
            showBanner("正在创建账号…", isError = false)
            startWakeHintTimer()
            CloudAuthManager.registerWithPassword(this, email, password, invite, nickname) { result ->
                stopWakeHintTimer()
                if (isFinishing || isDestroyed) return@registerWithPassword
                setActionEnabled(btnCloudRegister, true)
                when (result) {
                    is RemoteAuthProvider.Result.Success -> onLoginSucceeded("账号创建成功，正在同步数据…")
                    is RemoteAuthProvider.Result.Failure -> showBanner("注册失败：${result.message}", isError = true)
                }
            }
        }

        btnCloudSyncNow.setOnClickListener {
            if (!saveUrlFromInput()) return@setOnClickListener
            triggerSync()
        }

        btnCloudSaveProfile.setOnClickListener {
            val nickname = etCloudNickname.text.toString().trim().ifEmpty { null }
            val bio = etCloudBio.text.toString().trim().ifEmpty { null }
            btnCloudSaveProfile.isEnabled = false
            CloudAuthManager.updateProfile(this, nickname, CloudAuthManager.currentAvatarKey(this), bio) { res ->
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
            TAB_PASSWORD -> etPwEmail.text.toString().trim()
            TAB_REGISTER -> etRegEmail.text.toString().trim()
            else -> etCloudEmail.text.toString().trim()
        }
        if (currentEmail.isNotEmpty()) {
            listOf(etCloudEmail, etPwEmail, etRegEmail).forEach { field ->
                if (field.text.toString().trim() != currentEmail) field.setText(currentEmail)
            }
        }
        activeTab = tab

        val activeBg = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(ThemeHelper.resolveColor(this@CloudAuthActivity, R.attr.rtGlass))
        }
        val activeInk = ThemeHelper.resolveColor(this, R.attr.rtInk)
        val mutedInk = ThemeHelper.resolveColor(this, R.attr.rtMuted)

        listOf(tabCloudOtp to TAB_OTP, tabCloudPassword to TAB_PASSWORD, tabCloudRegister to TAB_REGISTER).forEach { (view, id) ->
            val selected = id == tab
            view.background = if (selected) activeBg else null
            view.setTextColor(if (selected) activeInk else mutedInk)
            view.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        panelCloudOtp.visibility = if (tab == TAB_OTP) View.VISIBLE else View.GONE
        panelCloudPassword.visibility = if (tab == TAB_PASSWORD) View.VISIBLE else View.GONE
        panelCloudRegister.visibility = if (tab == TAB_REGISTER) View.VISIBLE else View.GONE

        when (tab) {
            TAB_PASSWORD -> {
                tvCloudCardTitle.text = "登录阅痕"
                tvCloudCardSubtitle.text = "使用邮箱与已设置的密码登录"
            }
            TAB_REGISTER -> {
                tvCloudCardTitle.text = "注册阅痕"
                tvCloudCardSubtitle.text = "凭内测邀请码创建并同步云端账号"
            }
            else -> {
                tvCloudCardTitle.text = "登录阅痕"
                tvCloudCardSubtitle.text = "未注册邮箱将自动创建云端账号"
            }
        }
        tvCloudStatusBanner.visibility = View.GONE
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
        if (!saveUrlFromInput()) return
        val email = etCloudEmail.text.toString().trim()
        if (email.isEmpty() || !email.contains('@')) {
            showBanner("请先填写有效的邮箱地址", isError = true)
            return
        }
        CloudAuthManager.saveLastInputEmail(this, email)
        setActionEnabled(btnCloudVerifyLogin, false)
        showBanner("正在验证并登录…", isError = false)
        startWakeHintTimer()
        CloudAuthManager.verifyOtp(this, email, code) { result ->
            stopWakeHintTimer()
            if (isFinishing || isDestroyed) return@verifyOtp
            setActionEnabled(btnCloudVerifyLogin, true)
            when (result) {
                is RemoteAuthProvider.Result.Success -> onLoginSucceeded("登录成功，正在执行首次双向同步…")
                is RemoteAuthProvider.Result.Failure -> {
                    cloudOtpInputView.flashError()
                    cloudOtpInputView.clear()
                    showBanner("验证失败：${result.message}", isError = true)
                }
            }
        }
    }

    private fun onLoginSucceeded(msg: String) {
        HapticFeedbackEngine.stampImpact(this)
        setResult(Activity.RESULT_OK)
        // renderState() 在已登录态会自动调用一次 loadSessions()，避免重复请求
        renderState()
        showBanner(msg, isError = false)
        triggerSync()
    }

    private fun triggerSync() {
        setActionEnabled(btnCloudSyncNow, false)
        btnCloudSyncNow.text = "同步中…"
        startWakeHintTimer()
        CloudSyncEngine.performSync(this) { result ->
            stopWakeHintTimer()
            if (isFinishing || isDestroyed) return@performSync
            setActionEnabled(btnCloudSyncNow, true)
            btnCloudSyncNow.text = "立即双向同步"
            showBanner(result.message, isError = !result.success)
            renderState()
        }
    }

    private fun loadSessions() {
        layoutSessionsList.removeAllViews()
        val loading = TextView(this).apply {
            text = "正在加载登录设备…"
            textSize = 12f
            setTextColor(ThemeHelper.resolveColor(this@CloudAuthActivity, R.attr.rtMuted))
            setPadding(0, dp(6), 0, dp(6))
        }
        layoutSessionsList.addView(loading)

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

    private fun emptyHint(msg: String): TextView = TextView(this).apply {
        text = msg
        textSize = 12f
        setTextColor(ThemeHelper.resolveColor(this@CloudAuthActivity, R.attr.rtMuted))
        setPadding(0, dp(6), 0, dp(6))
    }

    private fun saveUrlFromInput(): Boolean {
        if (!BuildConfig.DEBUG && CloudAuthManager.activeBaseUrl(this).isNotEmpty()) {
            return true
        }
        val raw = etCloudBaseUrl.text.toString().trim()
        if (raw.isEmpty()) {
            layoutCloudConnDrawer.visibility = View.VISIBLE
            showBanner("请先展开下方「配置 / 唤醒」填写云端后端地址", isError = true)
            return false
        }
        if (!CloudAuthManager.saveBaseUrlOverride(this, raw)) {
            layoutCloudConnDrawer.visibility = View.VISIBLE
            showBanner("正式包仅支持 https:// 地址（调试包可使用 http://）", isError = true)
            return false
        }
        updateConnSummary(CloudAuthManager.activeBaseUrl(this))
        return true
    }

    private fun updateConnSummary(url: String) {
        if (!BuildConfig.DEBUG && url.isNotBlank()) {
            tvCloudConnSummary.text = "云端同步服务"
            return
        }
        tvCloudConnSummary.text = if (url.isBlank()) {
            "后端地址未设置"
        } else {
            url.removePrefix("https://").removePrefix("http://")
        }
    }

    private fun renderState() {
        val loggedIn = CloudAuthManager.isLoggedIn(this)
        layoutCloudLoginSection.visibility = if (loggedIn) View.GONE else View.VISIBLE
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
            loadSessions()
        }
    }

    private fun startWakeHintTimer() {
        stopWakeHintTimer()
        slowStartMs = System.currentTimeMillis()
        val runnable = object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed) return
                val sec = ((System.currentTimeMillis() - slowStartMs) / 1000L).coerceAtLeast(1L)
                showBanner("正在唤醒云端服务（免费实例冷启动通常需要 30～60 秒，已等待 ${sec}s），请稍候…", isError = false)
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

    private fun showBanner(message: String, isError: Boolean) {
        tvCloudStatusBanner.visibility = View.VISIBLE
        tvCloudStatusBanner.text = message
        val color = if (isError) {
            ContextCompat.getColor(this, R.color.readtrace_danger)
        } else {
            ThemeHelper.resolveColor(this, R.attr.rtInk)
        }
        tvCloudStatusBanner.setTextColor(color)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        stopWakeHintTimer()
        countdownTimer?.cancel()
        countdownTimer = null
        super.onDestroy()
    }

    companion object {
        private const val TAB_OTP = 0
        private const val TAB_PASSWORD = 1
        private const val TAB_REGISTER = 2
    }
}
