package com.example.readtrace.auth

import com.example.readtrace.model.AuthSession

/**
 * 服务端账号鉴权抽象协议（零行为变更，为接入 `server/` Spring Boot 后端预留统一接口）。
 *
 * 与 `docs/增量同步与账号API契约.md` 定义的最小接口一一对应：
 * - `POST /auth/otp/send`
 * - `POST /auth/otp/verify`
 * - `POST /auth/refresh`
 * - `POST /auth/logout`
 * - `DELETE /auth/account`
 */
interface RemoteAuthProvider {

    sealed class Result<out T> {
        data class Success<T>(val data: T) : Result<T>()
        data class Failure(val errorCode: String, val message: String) : Result<Nothing>()
    }

    data class OtpDispatchInfo(
        val sent: Boolean,
        val cooldownSeconds: Long,
        val expiresInSeconds: Long,
    )

    fun requestEmailOtp(email: String, purpose: String = "login"): Result<OtpDispatchInfo>

    fun verifyEmailOtp(email: String, code: String, deviceName: String): Result<AuthSession>

    fun refreshSession(refreshToken: String): Result<AuthSession>

    fun logout(accessToken: String): Result<Unit>

    fun deleteAccount(accessToken: String): Result<Unit>
}

/**
 * 默认本地离线占位实现：当前版本仍以游客本地模式与沙盒认证运行，
 * UI 层零大改，待后端域名上线后注入 HTTP 实现即可切换真账号体系。
 */
object LocalOnlyRemoteAuthProvider : RemoteAuthProvider {

    override fun requestEmailOtp(email: String, purpose: String): RemoteAuthProvider.Result<RemoteAuthProvider.OtpDispatchInfo> =
        RemoteAuthProvider.Result.Failure("NOT_CONNECTED", "尚未接入云端账号服务，当前为本地访客模式")

    override fun verifyEmailOtp(email: String, code: String, deviceName: String): RemoteAuthProvider.Result<AuthSession> =
        RemoteAuthProvider.Result.Failure("NOT_CONNECTED", "尚未接入云端账号服务，当前为本地访客模式")

    override fun refreshSession(refreshToken: String): RemoteAuthProvider.Result<AuthSession> =
        RemoteAuthProvider.Result.Failure("NOT_CONNECTED", "尚未接入云端账号服务")

    override fun logout(accessToken: String): RemoteAuthProvider.Result<Unit> =
        RemoteAuthProvider.Result.Success(Unit)

    override fun deleteAccount(accessToken: String): RemoteAuthProvider.Result<Unit> =
        RemoteAuthProvider.Result.Failure("NOT_CONNECTED", "本地访客无云端账号，请在「备份与迁移」清空设备数据")
}

/**
 * 端云鉴权与同步客户端统一装配入口。
 *
 * 默认读取 `BuildConfig.CLOUD_BASE_URL`（在未入库用户级 `gradle.properties` 或 `-PCLOUD_BASE_URL=...` 注入）：
 * 留空时严格保持 [LocalOnlyRemoteAuthProvider] 离线游客体验，填写合法 `http(s)://` 地址后自动切换至
 * [HttpRemoteAuthProvider] 与 [com.example.readtrace.sync.RemoteSyncClient]。
 */
object RemoteAuthProviders {

    private fun normalizeBaseUrl(raw: String?): String? {
        val trimmed = raw?.trim()?.trimEnd('/').orEmpty()
        if (trimmed.isEmpty()) return null
        return if (trimmed.startsWith("https://", ignoreCase = true) || trimmed.startsWith("http://", ignoreCase = true)) {
            trimmed
        } else {
            null
        }
    }

    fun isCloudConfigured(baseUrl: String? = com.example.readtrace.BuildConfig.CLOUD_BASE_URL): Boolean =
        normalizeBaseUrl(baseUrl) != null

    fun resolve(baseUrl: String? = com.example.readtrace.BuildConfig.CLOUD_BASE_URL): RemoteAuthProvider {
        val normalized = normalizeBaseUrl(baseUrl) ?: return LocalOnlyRemoteAuthProvider
        return HttpRemoteAuthProvider(normalized)
    }

    fun syncClient(baseUrl: String? = com.example.readtrace.BuildConfig.CLOUD_BASE_URL): com.example.readtrace.sync.RemoteSyncClient? {
        val normalized = normalizeBaseUrl(baseUrl) ?: return null
        return com.example.readtrace.sync.RemoteSyncClient(normalized)
    }
}
