package com.example.readtrace.ui

import android.app.Activity
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.readtrace.R
import com.example.readtrace.auth.CloudAuthManager
import com.example.readtrace.auth.RemoteAuthProvider
import com.example.readtrace.sync.CloudSyncEngine
import com.example.readtrace.util.ElegantConfirmDialog
import com.example.readtrace.util.FloatingBack
import com.example.readtrace.util.HapticFeedbackEngine
import com.example.readtrace.util.ThemeHelper
import com.example.readtrace.util.ViewAnimationHelper
import com.example.readtrace.widget.OtpInputView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 云端账号邮箱验证码登录与增量同步控制台。
 *
 * 对接 `server/` Spring Boot 3 后端的 `/health`、`/auth` 与 `/sync` 接口：
 * - 令牌经 [CloudAuthManager] + `SecurePrefs`（AndroidKeyStore AES-256-GCM）加密存储；
 * - 兼容 Render 等免费实例冷启动：请求超过 2.5s 自动提示正在唤醒云端服务并计时。
 */
class CloudAuthActivity : AppCompatActivity() {

    private lateinit var etCloudBaseUrl: EditText
    private lateinit var btnCloudWakeUp: TextView
    private lateinit var tvCloudWakeStatus: TextView

    private lateinit var layoutCloudLoginSection: LinearLayout
    private lateinit var etCloudEmail: EditText
    private lateinit var btnCloudSendOtp: TextView
    private lateinit var layoutCloudOtpSection: LinearLayout
    private lateinit var cloudOtpInputView: OtpInputView
    private lateinit var btnCloudVerifyLogin: TextView

    private lateinit var layoutCloudLoggedInSection: LinearLayout
    private lateinit var tvCloudAccountEmail: TextView
    private lateinit var tvCloudAccountMeta: TextView
    private lateinit var tvCloudSyncDetail: TextView
    private lateinit var btnCloudSyncNow: TextView
    private lateinit var btnCloudLogout: TextView
    private lateinit var btnCloudDeleteAccount: TextView

    private lateinit var tvCloudStatusBanner: TextView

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
        renderState()
        restoreCooldownIfNeeded()
    }

    private fun initViews() {
        etCloudBaseUrl = findViewById(R.id.etCloudBaseUrl)
        btnCloudWakeUp = findViewById(R.id.btnCloudWakeUp)
        tvCloudWakeStatus = findViewById(R.id.tvCloudWakeStatus)

        layoutCloudLoginSection = findViewById(R.id.layoutCloudLoginSection)
        etCloudEmail = findViewById(R.id.etCloudEmail)
        btnCloudSendOtp = findViewById(R.id.btnCloudSendOtp)
        layoutCloudOtpSection = findViewById(R.id.layoutCloudOtpSection)
        cloudOtpInputView = findViewById(R.id.cloudOtpInputView)
        btnCloudVerifyLogin = findViewById(R.id.btnCloudVerifyLogin)

        layoutCloudLoggedInSection = findViewById(R.id.layoutCloudLoggedInSection)
        tvCloudAccountEmail = findViewById(R.id.tvCloudAccountEmail)
        tvCloudAccountMeta = findViewById(R.id.tvCloudAccountMeta)
        tvCloudSyncDetail = findViewById(R.id.tvCloudSyncDetail)
        btnCloudSyncNow = findViewById(R.id.btnCloudSyncNow)
        btnCloudLogout = findViewById(R.id.btnCloudLogout)
        btnCloudDeleteAccount = findViewById(R.id.btnCloudDeleteAccount)

        tvCloudStatusBanner = findViewById(R.id.tvCloudStatusBanner)

        etCloudBaseUrl.setText(CloudAuthManager.activeBaseUrl(this))

        listOf(btnCloudWakeUp, btnCloudSendOtp, btnCloudVerifyLogin, btnCloudSyncNow, btnCloudLogout).forEach {
            ViewAnimationHelper.attachSpringTouch(it)
        }
    }

    private fun bindListeners() {
        btnCloudWakeUp.setOnClickListener {
            if (!saveUrlFromInput()) return@setOnClickListener
            btnCloudWakeUp.isEnabled = false
            tvCloudWakeStatus.text = "检测中…"
            startWakeHintTimer()
            CloudAuthManager.healthCheck(this) { ok, msg, elapsedMs ->
                stopWakeHintTimer()
                if (isFinishing || isDestroyed) return@healthCheck
                btnCloudWakeUp.isEnabled = true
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
            btnCloudSendOtp.isEnabled = false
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
                        btnCloudSendOtp.isEnabled = true
                        showBanner("发送失败：${result.message}", isError = true)
                    }
                }
            }
        }

        cloudOtpInputView.onComplete = { code -> verifyAndLogin(code) }
        btnCloudVerifyLogin.setOnClickListener {
            val code = cloudOtpInputView.getCode().trim()
            if (code.length != 6) {
                showBanner("请输入完整的 6 位验证码", isError = true)
                return@setOnClickListener
            }
            verifyAndLogin(code)
        }

        btnCloudSyncNow.setOnClickListener {
            if (!saveUrlFromInput()) return@setOnClickListener
            triggerSync()
        }

        btnCloudLogout.setOnClickListener {
            CloudAuthManager.logout(this) {
                if (isFinishing || isDestroyed) return@logout
                Toast.makeText(this, "已退出云账号，本机作品与笔记完整保留", Toast.LENGTH_SHORT).show()
                setResult(Activity.RESULT_OK)
                renderState()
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
                            is RemoteAuthProvider.Result.Failure -> {
                                showBanner("注销失败：${result.message}", isError = true)
                            }
                        }
                    }
                },
            )
        }
    }

    private fun verifyAndLogin(code: String) {
        if (!saveUrlFromInput()) return
        val email = etCloudEmail.text.toString().trim()
        if (email.isEmpty() || !email.contains('@')) {
            showBanner("请先填写有效的邮箱地址", isError = true)
            return
        }
        btnCloudVerifyLogin.isEnabled = false
        showBanner("正在验证并登录…", isError = false)
        startWakeHintTimer()
        CloudAuthManager.verifyOtp(this, email, code) { result ->
            stopWakeHintTimer()
            if (isFinishing || isDestroyed) return@verifyOtp
            btnCloudVerifyLogin.isEnabled = true
            when (result) {
                is RemoteAuthProvider.Result.Success -> {
                    HapticFeedbackEngine.stampImpact(this)
                    setResult(Activity.RESULT_OK)
                    renderState()
                    showBanner("登录成功，正在执行首次双向同步…", isError = false)
                    triggerSync()
                }
                is RemoteAuthProvider.Result.Failure -> {
                    cloudOtpInputView.flashError()
                    cloudOtpInputView.clear()
                    showBanner("验证失败：${result.message}", isError = true)
                }
            }
        }
    }

    private fun triggerSync() {
        btnCloudSyncNow.isEnabled = false
        btnCloudSyncNow.text = "同步中…"
        startWakeHintTimer()
        CloudSyncEngine.performSync(this) { result ->
            stopWakeHintTimer()
            if (isFinishing || isDestroyed) return@performSync
            btnCloudSyncNow.isEnabled = true
            btnCloudSyncNow.text = "立即双向同步"
            showBanner(result.message, isError = !result.success)
            renderState()
        }
    }

    private fun saveUrlFromInput(): Boolean {
        val raw = etCloudBaseUrl.text.toString().trim()
        if (raw.isEmpty()) {
            showBanner("请先填写云端后端地址（如 https://你的服务.onrender.com）", isError = true)
            return false
        }
        if (!CloudAuthManager.saveBaseUrlOverride(this, raw)) {
            showBanner("正式包仅支持 https:// 地址（调试包可使用 http://）", isError = true)
            return false
        }
        return true
    }

    private fun renderState() {
        val loggedIn = CloudAuthManager.isLoggedIn(this)
        layoutCloudLoginSection.visibility = if (loggedIn) View.GONE else View.VISIBLE
        layoutCloudLoggedInSection.visibility = if (loggedIn) View.VISIBLE else View.GONE
        if (loggedIn) {
            tvCloudAccountEmail.text = CloudAuthManager.currentEmail(this).ifBlank { "已登录云端账号" }
            tvCloudAccountMeta.text = "账号编号 ${CloudAuthManager.currentUserId(this)} · 令牌已加密存储"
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
        btnCloudSendOtp.isEnabled = false
        countdownTimer = object : CountDownTimer(seconds * 1000L, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                val remain = (millisUntilFinished / 1000L).toInt().coerceAtLeast(1)
                btnCloudSendOtp.text = "${remain}s 后可重新发送"
            }

            override fun onFinish() {
                btnCloudSendOtp.isEnabled = true
                btnCloudSendOtp.text = "重新发送验证码"
            }
        }.start()
    }

    private fun restoreCooldownIfNeeded() {
        val remain = CloudAuthManager.remainingOtpCooldownSeconds(this)
        if (remain > 0) {
            startCountdown(remain)
        }
    }

    private fun showBanner(message: String, isError: Boolean) {
        tvCloudStatusBanner.visibility = View.VISIBLE
        tvCloudStatusBanner.text = message
        val color = if (isError) {
            androidx.core.content.ContextCompat.getColor(this, R.color.readtrace_danger)
        } else {
            ThemeHelper.resolveColor(this, R.attr.rtInk)
        }
        tvCloudStatusBanner.setTextColor(color)
    }

    override fun onDestroy() {
        stopWakeHintTimer()
        countdownTimer?.cancel()
        countdownTimer = null
        super.onDestroy()
    }
}
