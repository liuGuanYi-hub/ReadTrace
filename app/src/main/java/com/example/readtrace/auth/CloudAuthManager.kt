package com.example.readtrace.auth

import android.content.Context
import android.os.Build
import com.example.readtrace.BuildConfig
import com.example.readtrace.data.SecurePrefs
import com.example.readtrace.model.CuratorCardTheme
import com.example.readtrace.model.LoginType
import com.example.readtrace.sync.CloudSyncEngine
import com.example.readtrace.util.AppExecutors
import com.example.readtrace.util.NetClient
import org.json.JSONObject

/**
 * 云端账号会话管理器（复用 [SecurePrefs] AndroidKeyStore AES-256-GCM 加密存令牌）。
 *
 * 与本地 [CuratorAccountManager] 解耦共存：
 * - 不登录云账号时，游客本地体验与 WebDAV 备份 100% 不受影响；
 * - 后端地址默认读 `BuildConfig.CLOUD_BASE_URL`，也支持在云登录页填入自定义 HTTPS 地址（无硬编码私人域名）。
 */
object CloudAuthManager {

    private const val PREFS_CLOUD = "readtrace_cloud_prefs"
    private const val KEY_BASE_URL = "cloud_base_url_override"
    private const val KEY_EMAIL = "cloud_email"
    private const val KEY_USER_ID = "cloud_user_id"
    private const val KEY_LAST_SYNC_AT = "cloud_last_sync_at"
    private const val KEY_LAST_CURSOR = "cloud_last_cursor"
    private const val KEY_LAST_SYNC_ERROR = "cloud_last_sync_error"
    private const val KEY_LAST_SYNC_SUMMARY = "cloud_last_sync_summary"
    private const val KEY_LAST_OTP_SENT_AT = "cloud_last_otp_sent_at"

    private const val SECURE_ACCESS_TOKEN = "cloud_access_token"
    private const val SECURE_REFRESH_TOKEN = "cloud_refresh_token"
    const val OTP_COOLDOWN_SECONDS = 60L

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_CLOUD, Context.MODE_PRIVATE)

    fun normalizeUrl(raw: String?): String {
        val trimmed = raw?.trim()?.trimEnd('/').orEmpty()
        if (trimmed.isEmpty()) return ""
        val validScheme = trimmed.startsWith("https://", ignoreCase = true) ||
            (BuildConfig.DEBUG && trimmed.startsWith("http://", ignoreCase = true))
        return if (validScheme) trimmed else ""
    }

    fun activeBaseUrl(context: Context): String {
        val override = prefs(context).getString(KEY_BASE_URL, "").orEmpty().trim()
        val chosen = override.ifBlank { BuildConfig.CLOUD_BASE_URL }
        return normalizeUrl(chosen)
    }

    fun saveBaseUrlOverride(context: Context, rawUrl: String): Boolean {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) {
            prefs(context).edit().remove(KEY_BASE_URL).apply()
            return true
        }
        val normalized = normalizeUrl(trimmed)
        if (normalized.isEmpty()) return false
        prefs(context).edit().putString(KEY_BASE_URL, normalized).apply()
        return true
    }

    fun isConfigured(context: Context): Boolean = activeBaseUrl(context).isNotEmpty()

    fun accessToken(context: Context): String = SecurePrefs.get(context.applicationContext, SECURE_ACCESS_TOKEN)

    fun refreshToken(context: Context): String = SecurePrefs.get(context.applicationContext, SECURE_REFRESH_TOKEN)

    fun isLoggedIn(context: Context): Boolean =
        isConfigured(context) && accessToken(context).isNotBlank() && refreshToken(context).isNotBlank()

    fun currentEmail(context: Context): String = prefs(context).getString(KEY_EMAIL, "").orEmpty()

    fun currentUserId(context: Context): String = prefs(context).getString(KEY_USER_ID, "").orEmpty()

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
                readErrorBody = true,
            )
            val elapsedMs = System.currentTimeMillis() - t0
            if (resp.isSuccess) {
                val service = runCatching { JSONObject(resp.bodyText).optString("service", "ok") }.getOrDefault("ok")
                AppExecutors.onMain { onComplete(true, "在线（$service）", elapsedMs) }
            } else {
                val msg = resp.errorMessage ?: "HTTP ${resp.code}"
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
        onComplete: (RemoteAuthProvider.Result<com.example.readtrace.model.AuthSession>) -> Unit,
    ) {
        val appContext = context.applicationContext
        val provider = RemoteAuthProviders.resolve(activeBaseUrl(appContext))
        val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android" }
        AppExecutors.io.execute {
            val result = provider.verifyEmailOtp(email.trim(), code.trim(), deviceName)
            if (result is RemoteAuthProvider.Result.Success) {
                val session = result.data
                val access = session.token.orEmpty()
                val refresh = session.refreshToken.orEmpty()
                val account = session.account
                SecurePrefs.put(appContext, SECURE_ACCESS_TOKEN, access)
                SecurePrefs.put(appContext, SECURE_REFRESH_TOKEN, refresh)
                prefs(appContext).edit()
                    .putString(KEY_EMAIL, account?.email.orEmpty().ifBlank { email.trim() })
                    .putString(KEY_USER_ID, account?.userId.orEmpty())
                    .remove(KEY_LAST_SYNC_ERROR)
                    .apply()

                // 同步更新通行卡显示资料（保留已有头像/主题）
                AppExecutors.onMain {
                    val manager = CuratorAccountManager.getInstance(appContext)
                    val prev = manager.currentAccount
                    val nickname = prev?.nickname?.takeIf {
                        it.isNotBlank() && it != "本地访客"
                    } ?: account?.nickname ?: "阅痕用户"
                    manager.login(
                        email = account?.email.orEmpty().ifBlank { email.trim() },
                        nickname = nickname,
                        avatarKey = prev?.avatarKey ?: "default_yue",
                        loginType = LoginType.MANUAL,
                        curatorTitle = "云端同步账号",
                    ) { created ->
                        manager.updateAccount(
                            created.copy(
                                userId = account?.userId.orEmpty().ifBlank { created.userId },
                                cardTheme = prev?.cardTheme ?: CuratorCardTheme.PARCHMENT_WOOD,
                                bio = prev?.bio?.takeIf {
                                    it.isNotBlank() && !it.contains("未绑定账号")
                                } ?: "已绑定云端同步账号",
                            ),
                        )
                    }
                    onComplete(result)
                }
            } else {
                AppExecutors.onMain { onComplete(result) }
            }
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
                if (result.errorCode == "HTTP_401" || result.errorCode == "UNAUTHORIZED" || result.errorCode == "INVALID_REFRESH_TOKEN") {
                    clearLocalCloudSession(appContext)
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
            if (token.isNotBlank()) {
                runCatching { provider.logout(token) }
            }
            clearLocalCloudSession(appContext)
            CloudSyncEngine.clearSyncState(appContext)
            AppExecutors.onMain {
                val manager = CuratorAccountManager.getInstance(appContext)
                if (manager.currentAccount?.userId?.startsWith("CLOUD-") == true) {
                    manager.logout()
                }
                onComplete()
            }
        }
    }

    fun deleteAccount(context: Context, onComplete: (RemoteAuthProvider.Result<Unit>) -> Unit) {
        val appContext = context.applicationContext
        val token = accessToken(appContext)
        val provider = RemoteAuthProviders.resolve(activeBaseUrl(appContext))
        AppExecutors.io.execute {
            var result = provider.deleteAccount(token)
            if (result is RemoteAuthProvider.Result.Failure && result.errorCode == "HTTP_401" && refreshSessionSync(appContext)) {
                result = provider.deleteAccount(accessToken(appContext))
            }
            if (result is RemoteAuthProvider.Result.Success) {
                clearLocalCloudSession(appContext)
                CloudSyncEngine.clearSyncState(appContext)
                AppExecutors.onMain {
                    val manager = CuratorAccountManager.getInstance(appContext)
                    if (manager.currentAccount?.userId?.startsWith("CLOUD-") == true) {
                        manager.logout()
                    }
                    onComplete(result)
                }
            } else {
                AppExecutors.onMain { onComplete(result) }
            }
        }
    }

    private fun clearLocalCloudSession(context: Context) {
        SecurePrefs.remove(context, SECURE_ACCESS_TOKEN)
        SecurePrefs.remove(context, SECURE_REFRESH_TOKEN)
        prefs(context).edit()
            .remove(KEY_EMAIL)
            .remove(KEY_USER_ID)
            .remove(KEY_LAST_SYNC_AT)
            .remove(KEY_LAST_CURSOR)
            .remove(KEY_LAST_SYNC_ERROR)
            .remove(KEY_LAST_SYNC_SUMMARY)
            .apply()
    }
}
