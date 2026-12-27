package com.example.readtrace.auth

import android.content.Context
import android.os.Build
import com.example.readtrace.BuildConfig
import com.example.readtrace.auth.RemoteAuthProvider.CloudUserProfile
import com.example.readtrace.auth.RemoteAuthProvider.DeviceSession
import com.example.readtrace.data.SecurePrefs
import com.example.readtrace.model.AuthSession
import com.example.readtrace.model.CuratorCardTheme
import com.example.readtrace.model.LoginType
import com.example.readtrace.sync.CloudSyncEngine
import com.example.readtrace.util.AppExecutors
import com.example.readtrace.util.NetClient
import org.json.JSONObject

/**
 * 云端账号会话管理器（令牌走 [SecurePrefs] AndroidKeyStore AES-256-GCM 加密）。
 * 支持邮箱验证码、邮箱密码登录、邀请码注册、云端个人资料同步与登录设备管理。
 */
object CloudAuthManager {

    private const val PREFS_CLOUD = "readtrace_cloud_prefs"
    private const val KEY_BASE_URL = "cloud_base_url_override"
    private const val KEY_EMAIL = "cloud_email"
    private const val KEY_USER_ID = "cloud_user_id"
    private const val KEY_NICKNAME = "cloud_nickname"
    private const val KEY_AVATAR_KEY = "cloud_avatar_key"
    private const val KEY_AVATAR_UPDATED_AT = "cloud_avatar_updated_at"
    private const val KEY_BIO = "cloud_bio"
    private const val KEY_HAS_PASSWORD = "cloud_has_password"
    private const val KEY_LAST_SYNC_AT = "cloud_last_sync_at"
    private const val KEY_LAST_CURSOR = "cloud_last_cursor"
    private const val KEY_LAST_SYNC_ERROR = "cloud_last_sync_error"
    private const val KEY_LAST_SYNC_SUMMARY = "cloud_last_sync_summary"
    private const val KEY_LAST_OTP_SENT_AT = "cloud_last_otp_sent_at"
    private const val KEY_LAST_INPUT_EMAIL = "cloud_last_input_email"

    private const val SECURE_ACCESS_TOKEN = "cloud_access_token"
    private const val SECURE_REFRESH_TOKEN = "cloud_refresh_token"
    const val OTP_COOLDOWN_SECONDS = 60L

    internal fun shouldRefreshForErrorCode(errorCode: String?): Boolean =
        errorCode == "HTTP_401" || errorCode == "UNAUTHORIZED" || errorCode == "TOKEN_EXPIRED"

    internal fun isRefreshTokenInvalid(errorCode: String?): Boolean =
        errorCode == "HTTP_401" ||
            errorCode == "UNAUTHORIZED" ||
            errorCode == "INVALID_REFRESH_TOKEN" ||
            errorCode == "REFRESH_TOKEN_EXPIRED"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_CLOUD, Context.MODE_PRIVATE)

    fun normalizeUrl(raw: String?): String {
        val trimmed = raw?.trim()?.trimEnd('/').orEmpty()
        if (trimmed.isEmpty()) return ""
        val validScheme = trimmed.startsWith("https://", ignoreCase = true) ||
            (BuildConfig.DEBUG && trimmed.startsWith("http://", ignoreCase = true))
        return if (validScheme) trimmed else ""
    }

    internal fun isSameServerUrl(a: String?, b: String?): Boolean {
        val na = a?.trim()?.trimEnd('/').orEmpty().lowercase()
        val nb = b?.trim()?.trimEnd('/').orEmpty().lowercase()
        return na == nb
    }

    fun activeBaseUrl(context: Context): String {
        val override = prefs(context).getString(KEY_BASE_URL, "").orEmpty().trim()
        return normalizeUrl(override.ifBlank { BuildConfig.CLOUD_BASE_URL })
    }

    fun saveBaseUrlOverride(context: Context, rawUrl: String): Boolean {
        val appContext = context.applicationContext
        val prevUrl = activeBaseUrl(appContext)
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) {
            prefs(appContext).edit().remove(KEY_BASE_URL).apply()
            val nextUrl = activeBaseUrl(appContext)
            if (prevUrl.isNotEmpty() && !isSameServerUrl(prevUrl, nextUrl)) {
                invalidateSessionForServerChange(appContext)
            }
            return true
        }
        val normalized = normalizeUrl(trimmed)
        if (normalized.isEmpty()) return false
        prefs(appContext).edit().putString(KEY_BASE_URL, normalized).apply()
        if (prevUrl.isNotEmpty() && !isSameServerUrl(prevUrl, normalized)) {
            invalidateSessionForServerChange(appContext)
        }
        return true
    }

    /**
     * 当云端 Token 缺失/失效但本地通行卡仍残留 `CLOUD-*` 账号状态时，
     * 立即清理残留云端元数据并将通行卡恢复为访客态，杜绝假 `#CLOUD-1 / ● 已同步` 误导。
     */
    fun reconcileStaleCloudPass(context: Context): Boolean {
        val appContext = context.applicationContext
        if (isLoggedIn(appContext)) return false
        val manager = CuratorAccountManager.getInstance(appContext)
        val hasStalePass = manager.currentAccount?.userId?.startsWith("CLOUD-") == true
        val hasStaleMeta = currentUserId(appContext).isNotBlank() ||
            lastSyncAt(appContext) > 0L ||
            lastCursor(appContext) > 0L ||
            !lastSyncError(appContext).isNullOrBlank() ||
            lastSyncSummary(appContext).isNotBlank()
        if (!hasStalePass && !hasStaleMeta) return false
        invalidateSessionForServerChange(appContext)
        return true
    }

    private fun invalidateSessionForServerChange(context: Context) {
        clearLocalCloudSession(context)
        CloudSyncEngine.clearSyncState(context)
        resetCloudPassIfBound(context)
    }

    private fun resetCloudPassIfBound(context: Context) {
        val appContext = context.applicationContext
        val action = {
            val manager = CuratorAccountManager.getInstance(appContext)
            if (manager.currentAccount?.userId?.startsWith("CLOUD-") == true) {
                manager.logout()
            }
        }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            action()
        } else {
            AppExecutors.onMain(action)
        }
    }

    fun isConfigured(context: Context): Boolean = activeBaseUrl(context).isNotEmpty()
    fun accessToken(context: Context): String = SecurePrefs.get(context.applicationContext, SECURE_ACCESS_TOKEN)
    fun refreshToken(context: Context): String = SecurePrefs.get(context.applicationContext, SECURE_REFRESH_TOKEN)

    fun isLoggedIn(context: Context): Boolean =
        isConfigured(context) && accessToken(context).isNotBlank() && refreshToken(context).isNotBlank()

    fun currentEmail(context: Context): String = prefs(context).getString(KEY_EMAIL, "").orEmpty()
    fun lastInputEmail(context: Context): String =
        prefs(context).getString(KEY_LAST_INPUT_EMAIL, "").orEmpty().ifBlank { currentEmail(context) }

    fun saveLastInputEmail(context: Context, email: String) {
        val trimmed = email.trim()
        if (trimmed.isNotEmpty()) prefs(context).edit().putString(KEY_LAST_INPUT_EMAIL, trimmed).apply()
    }
    fun currentUserId(context: Context): String = prefs(context).getString(KEY_USER_ID, "").orEmpty()
    fun currentNickname(context: Context): String = prefs(context).getString(KEY_NICKNAME, "").orEmpty()
    fun currentAvatarKey(context: Context): String = prefs(context).getString(KEY_AVATAR_KEY, "default_yue").orEmpty().ifBlank { "default_yue" }
    fun currentAvatarUpdatedAt(context: Context): Long = prefs(context).getLong(KEY_AVATAR_UPDATED_AT, 0L)
    fun currentBio(context: Context): String = prefs(context).getString(KEY_BIO, "").orEmpty()
    fun hasPassword(context: Context): Boolean = prefs(context).getBoolean(KEY_HAS_PASSWORD, false)

    fun lastSyncAt(context: Context): Long = prefs(context).getLong(KEY_LAST_SYNC_AT, 0L)
    fun lastCursor(context: Context): Long = prefs(context).getLong(KEY_LAST_CURSOR, 0L)
    fun lastSyncError(context: Context): String? = prefs(context).getString(KEY_LAST_SYNC_ERROR, null)
    fun lastSyncSummary(context: Context): String = prefs(context).getString(KEY_LAST_SYNC_SUMMARY, "").orEmpty()

    fun updateSyncStats(
        context: Context,
        cursor: Long,
        summary: String,
        error: String?,
        timestampMs: Long = System.currentTimeMillis(),
    ) {
        prefs(context).edit().apply {
            putLong(KEY_LAST_CURSOR, cursor)
            putString(KEY_LAST_SYNC_SUMMARY, summary)
            putString(KEY_LAST_SYNC_ERROR, error)
            if (error == null) putLong(KEY_LAST_SYNC_AT, timestampMs)
            apply()
        }
    }

    fun remainingOtpCooldownSeconds(context: Context, nowMs: Long = System.currentTimeMillis()): Int {
        val lastAt = prefs(context).getLong(KEY_LAST_OTP_SENT_AT, 0L)
        if (lastAt <= 0L) return 0
        val remain = OTP_COOLDOWN_SECONDS - ((nowMs - lastAt) / 1000L)
        return if (remain > 0L) remain.toInt() else 0
    }

    fun healthCheck(context: Context, onComplete: (Boolean, String, Long) -> Unit) {
        val appContext = context.applicationContext
        val baseUrl = activeBaseUrl(appContext)
        if (baseUrl.isEmpty()) {
            onComplete(false, "请先填写有效的 HTTPS 后端地址", 0L)
            return
        }
        val t0 = System.currentTimeMillis()
        AppExecutors.io.execute {
            val resp = NetClient.get(
                url = "$baseUrl/health",
                headers = mapOf("Accept" to "application/json"),
                connectTimeoutMs = NetClient.CLOUD_CONNECT_TIMEOUT_MS,
                readTimeoutMs = NetClient.CLOUD_READ_TIMEOUT_MS,
                readErrorBody = true,
            )
            val elapsedMs = System.currentTimeMillis() - t0
            if (resp.isSuccess) {
                val service = runCatching { JSONObject(resp.bodyText).optString("service", "ok") }.getOrDefault("ok")
                AppExecutors.onMain { onComplete(true, "在线（$service）", elapsedMs) }
            } else {
                val msg = if (resp.code == -1) {
                    NetClient.friendlyCloudNetworkError(resp.errorMessage)
                } else {
                    resp.errorMessage ?: "HTTP ${resp.code}"
                }
                AppExecutors.onMain { onComplete(false, "暂未连通：$msg", elapsedMs) }
            }
        }
    }

    fun requestOtp(
        context: Context,
        email: String,
        onComplete: (RemoteAuthProvider.Result<RemoteAuthProvider.OtpDispatchInfo>) -> Unit,
    ) {
        val appContext = context.applicationContext
        val provider = RemoteAuthProviders.resolve(activeBaseUrl(appContext))
        AppExecutors.io.execute {
            val result = provider.requestEmailOtp(email.trim(), purpose = "login")
            if (result is RemoteAuthProvider.Result.Success) {
                prefs(appContext).edit().putLong(KEY_LAST_OTP_SENT_AT, System.currentTimeMillis()).apply()
            }
            AppExecutors.onMain { onComplete(result) }
        }
    }

    fun verifyOtp(
        context: Context,
        email: String,
        code: String,
        onComplete: (RemoteAuthProvider.Result<AuthSession>) -> Unit,
    ) {
        val appContext = context.applicationContext
        val provider = RemoteAuthProviders.resolve(activeBaseUrl(appContext))
        AppExecutors.io.execute {
            val result = provider.verifyEmailOtp(email.trim(), code.trim(), deviceLabel())
            if (result is RemoteAuthProvider.Result.Success) {
                val session = result.data
                val acc = session.account
                saveTokensAndMeta(
                    appContext,
                    session.token.orEmpty(),
                    session.refreshToken.orEmpty(),
                    email = acc?.email.orEmpty().ifBlank { email.trim() },
                    userId = acc?.userId.orEmpty(),
                    nickname = acc?.nickname.orEmpty(),
                    avatarKey = acc?.avatarKey.orEmpty(),
                    bio = acc?.bio.orEmpty(),
                    hasPassword = null,
                )
                // 静默补拉最新云端资料（包含 hasPassword / bio / avatarUpdatedAtEpochMs 等扩展字段）
                val me = runCatching { provider.getProfile(session.token.orEmpty()) }.getOrNull()
                if (me is RemoteAuthProvider.Result.Success) {
                    saveProfileMeta(appContext, me.data)
                    syncAvatarFromProfileSync(appContext, provider, me.data)
                }
                AppExecutors.onMain {
                    syncCuratorPass(appContext)
                    onComplete(result)
                }
            } else {
                AppExecutors.onMain { onComplete(result) }
            }
        }
    }

    fun registerWithPassword(
        context: Context,
        email: String,
        password: String,
        inviteCode: String,
        nickname: String?,
        onComplete: (RemoteAuthProvider.Result<AuthSession>) -> Unit,
    ) {
        val appContext = context.applicationContext
        val provider = RemoteAuthProviders.resolve(activeBaseUrl(appContext))
        AppExecutors.io.execute {
            when (val res = provider.registerWithPassword(email.trim(), password, inviteCode.trim(), nickname, deviceLabel())) {
                is RemoteAuthProvider.Result.Success -> {
                    val b = res.data
                    saveTokensAndMeta(
                        appContext,
                        b.session.token.orEmpty(),
                        b.session.refreshToken.orEmpty(),
                        email = b.profile.email,
                        userId = "CLOUD-${b.profile.id}",
                        nickname = b.profile.nickname.orEmpty(),
                        avatarKey = b.profile.avatarKey.orEmpty(),
                        bio = b.profile.bio.orEmpty(),
                        hasPassword = b.profile.hasPassword,
                    )
                    syncAvatarFromProfileSync(appContext, provider, b.profile)
                    AppExecutors.onMain {
                        syncCuratorPass(appContext)
                        onComplete(RemoteAuthProvider.Result.Success(b.session))
                    }
                }
                is RemoteAuthProvider.Result.Failure -> AppExecutors.onMain { onComplete(res) }
            }
        }
    }

    fun loginWithPassword(
        context: Context,
        email: String,
        password: String,
        onComplete: (RemoteAuthProvider.Result<AuthSession>) -> Unit,
    ) {
        val appContext = context.applicationContext
        val provider = RemoteAuthProviders.resolve(activeBaseUrl(appContext))
        AppExecutors.io.execute {
            when (val res = provider.loginWithPassword(email.trim(), password, deviceLabel())) {
                is RemoteAuthProvider.Result.Success -> {
                    val b = res.data
                    saveTokensAndMeta(
                        appContext,
                        b.session.token.orEmpty(),
                        b.session.refreshToken.orEmpty(),
                        email = b.profile.email,
                        userId = "CLOUD-${b.profile.id}",
                        nickname = b.profile.nickname.orEmpty(),
                        avatarKey = b.profile.avatarKey.orEmpty(),
                        bio = b.profile.bio.orEmpty(),
                        hasPassword = b.profile.hasPassword,
                    )
                    syncAvatarFromProfileSync(appContext, provider, b.profile)
                    AppExecutors.onMain {
                        syncCuratorPass(appContext)
                        onComplete(RemoteAuthProvider.Result.Success(b.session))
                    }
                }
                is RemoteAuthProvider.Result.Failure -> AppExecutors.onMain { onComplete(res) }
            }
        }
    }

    fun refreshProfile(context: Context, onComplete: (RemoteAuthProvider.Result<CloudUserProfile>) -> Unit) {
        val appContext = context.applicationContext
        val provider = RemoteAuthProviders.resolve(activeBaseUrl(appContext))
        AppExecutors.io.execute {
            val res = callWithRefresh(appContext) { token -> provider.getProfile(token) }
            if (res is RemoteAuthProvider.Result.Success) {
                saveProfileMeta(appContext, res.data)
                syncAvatarFromProfileSync(appContext, provider, res.data)
                AppExecutors.onMain {
                    syncCuratorPass(appContext)
                    onComplete(res)
                }
            } else {
                AppExecutors.onMain { onComplete(res) }
            }
        }
    }

    fun updateProfile(
        context: Context,
        nickname: String?,
        avatarKey: String?,
        bio: String?,
        onComplete: (RemoteAuthProvider.Result<CloudUserProfile>) -> Unit,
    ) {
        val appContext = context.applicationContext
        val provider = RemoteAuthProviders.resolve(activeBaseUrl(appContext))
        AppExecutors.io.execute {
            val res = callWithRefresh(appContext) { token -> provider.updateProfile(token, nickname, avatarKey, bio) }
            if (res is RemoteAuthProvider.Result.Success) {
                saveProfileMeta(appContext, res.data)
                AppExecutors.onMain {
                    syncCuratorPass(appContext)
                    onComplete(res)
                }
            } else {
                AppExecutors.onMain { onComplete(res) }
            }
        }
    }

    fun uploadAvatar(
        context: Context,
        imageBytes: ByteArray,
        contentType: String = "image/jpeg",
        onComplete: (RemoteAuthProvider.Result<CloudUserProfile>) -> Unit,
    ) {
        val appContext = context.applicationContext
        val provider = RemoteAuthProviders.resolve(activeBaseUrl(appContext))
        AppExecutors.io.execute {
            val res = callWithRefresh(appContext) { token -> provider.uploadAvatar(token, imageBytes, contentType) }
            if (res is RemoteAuthProvider.Result.Success) {
                val ts = res.data.avatarUpdatedAtEpochMs ?: System.currentTimeMillis()
                CuratorAvatarManager.saveLocalBytes(appContext, imageBytes, ts)
                prefs(appContext).edit().putLong(KEY_AVATAR_UPDATED_AT, ts).apply()
                saveProfileMeta(appContext, res.data)
                AppExecutors.onMain {
                    syncCuratorPass(appContext)
                    onComplete(res)
                }
            } else {
                AppExecutors.onMain { onComplete(res) }
            }
        }
    }

    fun deleteAvatar(
        context: Context,
        onComplete: (RemoteAuthProvider.Result<CloudUserProfile>) -> Unit,
    ) {
        val appContext = context.applicationContext
        val provider = RemoteAuthProviders.resolve(activeBaseUrl(appContext))
        AppExecutors.io.execute {
            val res = callWithRefresh(appContext) { token -> provider.deleteAvatar(token) }
            if (res is RemoteAuthProvider.Result.Success) {
                CuratorAvatarManager.clearLocalAvatar(appContext)
                prefs(appContext).edit().putLong(KEY_AVATAR_UPDATED_AT, 0L).apply()
                saveProfileMeta(appContext, res.data)
                AppExecutors.onMain {
                    syncCuratorPass(appContext)
                    onComplete(res)
                }
            } else {
                AppExecutors.onMain { onComplete(res) }
            }
        }
    }

    private fun syncAvatarFromProfileSync(
        context: Context,
        provider: RemoteAuthProvider,
        profile: CloudUserProfile,
    ) {
        val remoteTs = profile.avatarUpdatedAtEpochMs ?: 0L
        val localSyncedTs = currentAvatarUpdatedAt(context)
        if (remoteTs <= 0L) {
            if (localSyncedTs > 0L) {
                CuratorAvatarManager.clearLocalAvatar(context)
                prefs(context).edit().putLong(KEY_AVATAR_UPDATED_AT, 0L).apply()
            }
            return
        }
        if (remoteTs == localSyncedTs && CuratorAvatarManager.hasLocalAvatar(context)) {
            return
        }
        val dl = callWithRefresh(context) { token -> provider.downloadAvatar(token) }
        if (dl is RemoteAuthProvider.Result.Success) {
            val bytes = dl.data
            if (bytes != null && bytes.isNotEmpty()) {
                if (CuratorAvatarManager.saveLocalBytes(context, bytes, remoteTs)) {
                    prefs(context).edit().putLong(KEY_AVATAR_UPDATED_AT, remoteTs).apply()
                }
            } else {
                CuratorAvatarManager.clearLocalAvatar(context)
                prefs(context).edit().putLong(KEY_AVATAR_UPDATED_AT, 0L).apply()
            }
        }
    }

    fun setPassword(
        context: Context,
        currentPassword: String?,
        newPassword: String,
        onComplete: (RemoteAuthProvider.Result<Unit>) -> Unit,
    ) {
        val appContext = context.applicationContext
        val provider = RemoteAuthProviders.resolve(activeBaseUrl(appContext))
        AppExecutors.io.execute {
            val res = callWithRefresh(appContext) { token -> provider.setPassword(token, currentPassword, newPassword) }
            if (res is RemoteAuthProvider.Result.Success) {
                prefs(appContext).edit().putBoolean(KEY_HAS_PASSWORD, true).apply()
            }
            AppExecutors.onMain { onComplete(res) }
        }
    }

    fun listSessions(context: Context, onComplete: (RemoteAuthProvider.Result<List<DeviceSession>>) -> Unit) {
        val appContext = context.applicationContext
        val provider = RemoteAuthProviders.resolve(activeBaseUrl(appContext))
        AppExecutors.io.execute {
            val res = callWithRefresh(appContext) { token -> provider.listSessions(token) }
            AppExecutors.onMain { onComplete(res) }
        }
    }

    fun revokeSession(context: Context, sessionId: Long, onComplete: (RemoteAuthProvider.Result<Unit>) -> Unit) {
        val appContext = context.applicationContext
        val provider = RemoteAuthProviders.resolve(activeBaseUrl(appContext))
        AppExecutors.io.execute {
            val res = callWithRefresh(appContext) { token -> provider.revokeSession(token, sessionId) }
            AppExecutors.onMain { onComplete(res) }
        }
    }

    /** 供 [CloudSyncEngine] 在遇到 HTTP 401 时同步刷新一次令牌（调用方须已在 IO 线程） */
    fun refreshSessionSync(context: Context): Boolean {
        val appContext = context.applicationContext
        val refresh = refreshToken(appContext)
        if (refresh.isBlank()) return false
        val provider = RemoteAuthProviders.resolve(activeBaseUrl(appContext))
        return when (val result = provider.refreshSession(refresh)) {
            is RemoteAuthProvider.Result.Success -> {
                val nextAccess = result.data.token.orEmpty()
                val nextRefresh = result.data.refreshToken.orEmpty()
                if (nextAccess.isBlank() || nextRefresh.isBlank()) return false
                SecurePrefs.put(appContext, SECURE_ACCESS_TOKEN, nextAccess)
                SecurePrefs.put(appContext, SECURE_REFRESH_TOKEN, nextRefresh)
                true
            }
            is RemoteAuthProvider.Result.Failure -> {
                if (isRefreshTokenInvalid(result.errorCode)) {
                    invalidateSessionForServerChange(appContext)
                }
                false
            }
        }
    }

    fun logout(context: Context, onComplete: () -> Unit) {
        val appContext = context.applicationContext
        val token = accessToken(appContext)
        val provider = RemoteAuthProviders.resolve(activeBaseUrl(appContext))
        AppExecutors.io.execute {
            if (token.isNotBlank()) runCatching { provider.logout(token) }
            invalidateSessionForServerChange(appContext)
            AppExecutors.onMain { onComplete() }
        }
    }

    fun deleteAccount(context: Context, onComplete: (RemoteAuthProvider.Result<Unit>) -> Unit) {
        val appContext = context.applicationContext
        val provider = RemoteAuthProviders.resolve(activeBaseUrl(appContext))
        AppExecutors.io.execute {
            val result = callWithRefresh(appContext) { token -> provider.deleteAccount(token) }
            if (result is RemoteAuthProvider.Result.Success) {
                invalidateSessionForServerChange(appContext)
                AppExecutors.onMain { onComplete(result) }
            } else {
                AppExecutors.onMain { onComplete(result) }
            }
        }
    }

    private fun <T> callWithRefresh(
        context: Context,
        block: (String) -> RemoteAuthProvider.Result<T>,
    ): RemoteAuthProvider.Result<T> {
        val first = block(accessToken(context))
        if (first is RemoteAuthProvider.Result.Failure && shouldRefreshForErrorCode(first.errorCode) && refreshSessionSync(context)) {
            return block(accessToken(context))
        }
        return first
    }

    private fun saveTokensAndMeta(
        context: Context,
        access: String,
        refresh: String,
        email: String,
        userId: String,
        nickname: String,
        avatarKey: String,
        bio: String,
        hasPassword: Boolean?,
    ) {
        SecurePrefs.put(context, SECURE_ACCESS_TOKEN, access)
        SecurePrefs.put(context, SECURE_REFRESH_TOKEN, refresh)
        prefs(context).edit().apply {
            putString(KEY_EMAIL, email)
            putString(KEY_USER_ID, userId)
            putString(KEY_NICKNAME, nickname)
            putString(KEY_AVATAR_KEY, avatarKey.ifBlank { "default_yue" })
            putString(KEY_BIO, bio)
            if (hasPassword != null) putBoolean(KEY_HAS_PASSWORD, hasPassword)
            remove(KEY_LAST_SYNC_ERROR)
            apply()
        }
    }

    private fun saveProfileMeta(context: Context, profile: CloudUserProfile) {
        prefs(context).edit().apply {
            putString(KEY_EMAIL, profile.email)
            putString(KEY_USER_ID, "CLOUD-${profile.id}")
            putString(KEY_NICKNAME, profile.nickname.orEmpty())
            putString(KEY_AVATAR_KEY, profile.avatarKey.orEmpty().ifBlank { "default_yue" })
            putString(KEY_BIO, profile.bio.orEmpty())
            putBoolean(KEY_HAS_PASSWORD, profile.hasPassword)
            apply()
        }
    }

    private fun syncCuratorPass(context: Context) {
        val manager = CuratorAccountManager.getInstance(context)
        val prev = manager.currentAccount
        val email = currentEmail(context)
        val nickname = currentNickname(context).ifBlank { email.substringBefore('@').ifBlank { "阅痕用户" } }
        val bio = currentBio(context).ifBlank { "已绑定云端同步账号" }
        val avatarKey = currentAvatarKey(context)
        val userId = currentUserId(context)
        manager.login(
            email = email,
            nickname = nickname,
            avatarKey = avatarKey,
            loginType = LoginType.MANUAL,
            curatorTitle = "云端同步账号",
        ) { created ->
            manager.updateAccount(
                created.copy(
                    userId = userId.ifBlank { created.userId },
                    cardTheme = prev?.cardTheme ?: CuratorCardTheme.PARCHMENT_WOOD,
                    bio = bio,
                ),
            )
        }
    }

    private fun deviceLabel(): String =
        "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android" }

    private fun clearLocalCloudSession(context: Context) {
        SecurePrefs.remove(context, SECURE_ACCESS_TOKEN)
        SecurePrefs.remove(context, SECURE_REFRESH_TOKEN)
        prefs(context).edit()
            .remove(KEY_EMAIL)
            .remove(KEY_USER_ID)
            .remove(KEY_NICKNAME)
            .remove(KEY_AVATAR_KEY)
            .remove(KEY_AVATAR_UPDATED_AT)
            .remove(KEY_BIO)
            .remove(KEY_HAS_PASSWORD)
            .remove(KEY_LAST_SYNC_AT)
            .remove(KEY_LAST_CURSOR)
            .remove(KEY_LAST_SYNC_ERROR)
            .remove(KEY_LAST_SYNC_SUMMARY)
            .apply()
        CuratorAvatarManager.clearLocalAvatar(context)
    }
}
