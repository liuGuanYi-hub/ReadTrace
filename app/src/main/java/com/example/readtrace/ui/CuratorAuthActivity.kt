package com.example.readtrace.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.readtrace.R
import com.example.readtrace.auth.BiometricAuthHelper
import com.example.readtrace.auth.CuratorAccountManager
import com.example.readtrace.auth.WeChatAuthManager
import com.example.readtrace.model.AuthStatus
import com.example.readtrace.model.CuratorAccount
import com.example.readtrace.model.CuratorCardTheme
import com.example.readtrace.model.LoginType
import com.example.readtrace.util.FloatingBack
import com.example.readtrace.util.HapticFeedbackEngine
import com.example.readtrace.util.ViewAnimationHelper
import com.example.readtrace.widget.CuratorPassCardView

class CuratorAuthActivity : AppCompatActivity() {

    private lateinit var authPassPreviewCard: CuratorPassCardView
    private lateinit var layoutAvatarList: LinearLayout
    private lateinit var etCuratorNickname: EditText
    private lateinit var etCuratorEmail: EditText
    private lateinit var etCuratorBio: EditText
    private lateinit var layoutBiometricQuickLogin: View
    private lateinit var btnConfirmAuth: TextView
    private lateinit var btnContinueAsGuest: TextView
    private lateinit var layoutCloudEmailLogin: View
    private lateinit var tvCloudLoginHint: TextView
    private lateinit var layoutWeChatLogin: View
    private lateinit var layoutPhoneLogin: View
    private lateinit var tvWeChatLoginHint: TextView

    private var selectedAvatarKey: String = "default_yue"
    private var selectedTheme: CuratorCardTheme = CuratorCardTheme.PARCHMENT_WOOD
    private lateinit var accountManager: CuratorAccountManager

    /**
     * 微信授权结果回调
     *
     * 沙盒模式下 WXEntryActivity 通过 setResult 回传本地生成的档案；
     * 正式模式下微信客户端不会走这条链路，结果改由 onResume 消费 pendingOfficialCode。
     */
    private val weChatAuthLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) {
            Toast.makeText(this, "已取消微信授权", Toast.LENGTH_SHORT).show()
            return@registerForActivityResult
        }
        val data = result.data
        val nickname = data?.getStringExtra(WeChatAuthManager.RESULT_NICKNAME)
        if (data == null || nickname.isNullOrEmpty()) {
            // 正式模式回包：只带 code，没有用户资料
            Toast.makeText(this, "已收到微信授权凭证", Toast.LENGTH_SHORT).show()
            return@registerForActivityResult
        }
        val profile = WeChatAuthManager.WeChatProfile(
            nickname = nickname,
            avatarEmoji = data.getStringExtra(WeChatAuthManager.RESULT_AVATAR_EMOJI) ?: "阅",
            openId = data.getStringExtra(WeChatAuthManager.RESULT_OPEN_ID) ?: "",
            unionId = data.getStringExtra(WeChatAuthManager.RESULT_UNION_ID) ?: "",
        )
        completeWeChatLogin(profile)
    }

    /** 云端邮箱登录结果：成功后刷新通行证显示 */
    private val cloudAuthLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            refreshFromAccount()
            updateCloudEntryHint()
        }
    }

    /** 手机号速登结果：成功后刷新页，让通行证显示新的绑定状态 */
    private val phoneAuthLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            refreshFromAccount()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        com.example.readtrace.util.ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_curator_auth)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.curatorAuthRoot)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        accountManager = CuratorAccountManager.getInstance(this)

        initViews()
        FloatingBack.install(this, lightInDayMode = true)
        setupAvatarSelector()
        setupListeners()
        updatePreview()
        checkBiometricAvailability()
    }

    private fun initViews() {
        authPassPreviewCard = findViewById(R.id.authPassPreviewCard)
        layoutAvatarList = findViewById(R.id.layoutAvatarList)
        etCuratorNickname = findViewById(R.id.etCuratorNickname)
        etCuratorEmail = findViewById(R.id.etCuratorEmail)
        etCuratorBio = findViewById(R.id.etCuratorBio)
        layoutBiometricQuickLogin = findViewById(R.id.layoutBiometricQuickLogin)
        btnConfirmAuth = findViewById(R.id.btnConfirmAuth)
        btnContinueAsGuest = findViewById(R.id.btnContinueAsGuest)
        layoutCloudEmailLogin = findViewById(R.id.layoutCloudEmailLogin)
        tvCloudLoginHint = findViewById(R.id.tvCloudLoginHint)
        layoutWeChatLogin = findViewById(R.id.layoutWeChatLogin)
        layoutPhoneLogin = findViewById(R.id.layoutPhoneLogin)
        tvWeChatLoginHint = findViewById(R.id.tvWeChatLoginHint)

        if (accountManager.authStatus == AuthStatus.AUTHENTICATED) {
            refreshFromAccount()
        }

        listOfNotNull(
            btnConfirmAuth, btnContinueAsGuest,
            layoutBiometricQuickLogin, layoutCloudEmailLogin, layoutWeChatLogin, layoutPhoneLogin,
        ).forEach {
            ViewAnimationHelper.attachSpringTouch(it)
        }

        updateCloudEntryHint()
        updateWeChatEntryHint()
    }

    /** 用当前账号回填表单，第三方登录后用它刷新通行证与资料区 */
    private fun refreshFromAccount() {
        val current = accountManager.currentAccount ?: return
        if (accountManager.authStatus != AuthStatus.AUTHENTICATED) return
        etCuratorNickname.setText(current.nickname)
        etCuratorEmail.setText(current.email)
        etCuratorBio.setText(current.bio)
        selectedAvatarKey = current.avatarKey
        selectedTheme = current.cardTheme
        updatePreview()
    }

    private fun setupAvatarSelector() {
        // 头像卡片几何规格统一由 AvatarChipBuilder 维护，与档案定制页共用同一实现
        com.example.readtrace.util.AvatarChipBuilder.setup(
            this,
            layoutAvatarList,
            selectedAvatarKey,
        ) { key ->
            selectedAvatarKey = key
            setupAvatarSelector()
            updatePreview()
        }
    }

    private fun setupListeners() {
        btnContinueAsGuest.setOnClickListener { finish() }

        val textWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                updatePreview()
            }
            override fun afterTextChanged(s: Editable?) {}
        }

        etCuratorNickname.addTextChangedListener(textWatcher)
        etCuratorEmail.addTextChangedListener(textWatcher)
        etCuratorBio.addTextChangedListener(textWatcher)

        btnConfirmAuth.setOnClickListener {
            val nickname = etCuratorNickname.text.toString().trim()
            val email = etCuratorEmail.text.toString().trim()
            val bio = etCuratorBio.text.toString().trim()

            if (nickname.isEmpty()) {
                Toast.makeText(this, "请输入昵称", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            accountManager.login(
                email = if (email.isEmpty()) "local@readtrace.space" else email,
                nickname = nickname,
                avatarKey = selectedAvatarKey,
                onSuccess = { account ->
                    val updated = account.copy(bio = if (bio.isEmpty()) account.bio else bio, cardTheme = selectedTheme)
                    accountManager.updateAccount(updated)
                    HapticFeedbackEngine.stampImpact(this@CuratorAuthActivity)
                    Toast.makeText(this, "账号已保存", Toast.LENGTH_SHORT).show()
                    finish()
                }
            )
        }

        layoutCloudEmailLogin.setOnClickListener {
            cloudAuthLauncher.launch(Intent(this, CloudAuthActivity::class.java))
        }

        layoutWeChatLogin.setOnClickListener { startWeChatAuth() }

        layoutPhoneLogin.setOnClickListener {
            phoneAuthLauncher.launch(Intent(this, PhoneAuthActivity::class.java))
        }

        layoutBiometricQuickLogin.setOnClickListener {
            BiometricAuthHelper.authenticate(
                activity = this,
                title = "快捷身份验证",
                subtitle = "验证指纹或面容以解锁个人档案",
                onSuccess = {
                    Toast.makeText(this, "验证通过", Toast.LENGTH_SHORT).show()
                    finish()
                },
                onError = { _, err ->
                    Toast.makeText(this, "认证失败: $err", Toast.LENGTH_SHORT).show()
                }
            )
        }
    }

    private fun updatePreview() {
        val nickname = etCuratorNickname.text.toString().trim()
        val email = etCuratorEmail.text.toString().trim()
        val bio = etCuratorBio.text.toString().trim()

        // 已绑定第三方账号时，预览卡沿用绑定信息展示徽章与脱敏手机号
        val bound = accountManager.currentAccount
            ?.takeIf { accountManager.authStatus == AuthStatus.AUTHENTICATED }
        val isCloudBound = com.example.readtrace.auth.CloudAuthManager.isLoggedIn(this)
        val previewStatus = when {
            isCloudBound -> AuthStatus.AUTHENTICATED
            bound != null -> AuthStatus.AUTHENTICATED
            else -> AuthStatus.GUEST
        }

        val previewAccount = CuratorAccount(
            userId = accountManager.currentAccount?.userId ?: "RT-GUEST-2026",
            email = if (email.isEmpty()) "local@readtrace.space" else email,
            nickname = if (nickname.isEmpty()) (if (isCloudBound) "阅痕用户" else "本地访客") else nickname,
            bio = if (bio.isEmpty()) "记录看过的作品，也记录当时的自己。" else bio,
            avatarKey = selectedAvatarKey,
            curatorTitle = bound?.curatorTitle ?: if (isCloudBound) "云端同步账号" else "未绑定账号",
            cardTheme = selectedTheme,
            joinedDate = "2026-09-01",
            lastSyncTime = bound?.lastSyncTime ?: 0L,
            loginType = bound?.loginType ?: LoginType.MANUAL,
            wechatOpenId = bound?.wechatOpenId.orEmpty(),
            phoneMasked = bound?.phoneMasked.orEmpty(),
            thirdPartyAvatarEmoji = bound?.thirdPartyAvatarEmoji.orEmpty(),
        )
        authPassPreviewCard.bind(previewAccount, previewStatus)
    }

    // ------------------------------------------------------------------ 微信一键授权

    /**
     * 根据当前模式选择授权链路
     *
     * 沙盒模式直接调起本地模拟授权页；正式模式通过反射拉起微信客户端，
     * 成功后微信会把结果送到 WXEntryActivity，再由 onResume 消费。
     */
    private fun startWeChatAuth() {
        when (WeChatAuthManager.currentMode()) {
            WeChatAuthManager.Mode.SANDBOX -> {
                // T1.4：正式包不提供沙盒微信登录——明确告知而非静默走虚拟档案
                if (!com.example.readtrace.BuildConfig.DEBUG) {
                    Toast.makeText(this, "微信登录暂不可用，请改用手机号速登", Toast.LENGTH_LONG).show()
                    return
                }
                weChatAuthLauncher.launch(WeChatAuthManager.buildSandboxAuthIntent(this))
            }
            WeChatAuthManager.Mode.OFFICIAL -> {
                when (val result = WeChatAuthManager.launchOfficialAuth(this)) {
                    WeChatAuthManager.LaunchResult.Sent -> {
                        Toast.makeText(this, "正在唤起微信…", Toast.LENGTH_SHORT).show()
                    }
                    is WeChatAuthManager.LaunchResult.Failed -> {
                        Toast.makeText(this, result.reason, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    /** 用微信档案完成登录并写入通行证 */
    private fun completeWeChatLogin(profile: WeChatAuthManager.WeChatProfile) {
        accountManager.login(
            email = "wechat@readtrace.space",
            nickname = profile.nickname,
            avatarKey = "default_yue",
            loginType = LoginType.WECHAT,
            wechatOpenId = profile.openId,
            thirdPartyAvatarEmoji = profile.avatarEmoji,
            curatorTitle = "已绑定微信",
            onSuccess = { account ->
                accountManager.updateAccount(
                    account.copy(
                        bio = "微信 ${WeChatAuthManager.maskOpenId(profile.openId)} · 仅保存在本机。"
                    )
                )
                HapticFeedbackEngine.stampImpact(this)
                Toast.makeText(this, "微信授权成功", Toast.LENGTH_SHORT).show()
                refreshFromAccount()
                finish()
            }
        )
    }

    private fun updateCloudEntryHint() {
        tvCloudLoginHint.text = if (com.example.readtrace.auth.CloudAuthManager.isLoggedIn(this)) {
            "已连接 ${com.example.readtrace.auth.CloudAuthManager.currentEmail(this)} · 点按管理同步"
        } else {
            "与 Web 电脑端双向增量同步"
        }
    }

    /** 副标题区分沙盒与正式模式，正式包未配置 AppID 时隐藏沙盒入口 */
    private fun updateWeChatEntryHint() {
        when (WeChatAuthManager.currentMode()) {
            WeChatAuthManager.Mode.SANDBOX -> {
                if (!com.example.readtrace.BuildConfig.DEBUG) {
                    layoutWeChatLogin.visibility = View.GONE
                } else {
                    layoutWeChatLogin.visibility = View.VISIBLE
                    tvWeChatLoginHint.text = "仅调试模式 · 沙盒模拟授权（未配置 AppID）"
                }
            }
            WeChatAuthManager.Mode.OFFICIAL -> {
                layoutWeChatLogin.visibility = View.VISIBLE
                tvWeChatLoginHint.text = "使用微信昵称与头像"
            }
        }
    }

    /**
     * 正式模式下微信的回调不走 ActivityResult，而是系统拉起 WXEntryActivity，
     * 因此在这里消费它暂存下来的 code。
     */
    override fun onResume() {
        super.onResume()
        updateCloudEntryHint()
        val code = WeChatAuthManager.consumePendingOfficialCode()
        if (!code.isNullOrEmpty()) {
            handleOfficialWeChatCode(code)
        }
    }

    /**
     * 处理正式模式的授权 code
     *
     * 换取用户资料需要服务端参与（用 code 换 access_token 再拉用户信息），
     * 本项目是纯本地应用、没有自建服务端，所以这里明确告知用户当前能力的边界，
     * 用本地档案兜底完成登录，而不是假装拿到了真实微信昵称。
     */
    private fun handleOfficialWeChatCode(code: String) {
        val profile = WeChatAuthManager.parseOfficialProfile(code)
            ?: WeChatAuthManager.generateSandboxProfile()
        Toast.makeText(
            this,
            "已收到微信授权凭证，本地应用暂无法换取昵称头像，已生成互联档案",
            Toast.LENGTH_LONG
        ).show()
        completeWeChatLogin(profile)
    }

    private fun checkBiometricAvailability() {
        if (BiometricAuthHelper.isBiometricAvailable(this)) {
            layoutBiometricQuickLogin.visibility = View.VISIBLE
        } else {
            layoutBiometricQuickLogin.visibility = View.GONE
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }
}
