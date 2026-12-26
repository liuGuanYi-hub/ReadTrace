package com.example.readtrace.auth

import com.example.readtrace.model.AuthSession

/**
 * 服务端账号鉴权抽象协议（与 `server/` Spring Boot 3 后端 `/auth` 契约一致）。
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

    data class CloudUserProfile(
        val id: Long,
        val email: String,
        val nickname: String?,
        val avatarKey: String?,
        val bio: String?,
        val hasPassword: Boolean,
        val profileUpdatedAtEpochMs: Long?,
        val avatarUpdatedAtEpochMs: Long? = null,
    )

    data class DeviceSession(
        val id: Long,
        val deviceName: String,
        val createdAtEpochMs: Long,
        val expiresAtEpochMs: Long,
        val current: Boolean,
    )

    data class AuthBundle(
        val session: AuthSession,
        val profile: CloudUserProfile,
    )

    fun requestEmailOtp(email: String, purpose: String = "login"): Result<OtpDispatchInfo>

    fun verifyEmailOtp(email: String, code: String, deviceName: String): Result<AuthSession>

    fun registerWithPassword(
        email: String,
        password: String,
        inviteCode: String,
        nickname: String?,
        deviceName: String,
    ): Result<AuthBundle> = Result.Failure("NOT_CONNECTED", "尚未接入云端账号服务")

    fun loginWithPassword(
        email: String,
        password: String,
        deviceName: String,
    ): Result<AuthBundle> = Result.Failure("NOT_CONNECTED", "尚未接入云端账号服务")

    fun setPassword(
        accessToken: String,
        currentPassword: String?,
        newPassword: String,
    ): Result<Unit> = Result.Failure("NOT_CONNECTED", "尚未接入云端账号服务")

    fun getProfile(accessToken: String): Result<CloudUserProfile> =
        Result.Failure("NOT_CONNECTED", "尚未接入云端账号服务")

    fun updateProfile(
        accessToken: String,
        nickname: String?,
        avatarKey: String?,
        bio: String?,
    ): Result<CloudUserProfile> = Result.Failure("NOT_CONNECTED", "尚未接入云端账号服务")

    fun uploadAvatar(
        accessToken: String,
        imageBytes: ByteArray,
        contentType: String = "image/jpeg",
    ): Result<CloudUserProfile> = Result.Failure("NOT_CONNECTED", "尚未接入云端账号服务")

    fun downloadAvatar(accessToken: String): Result<ByteArray?> =
        Result.Failure("NOT_CONNECTED", "尚未接入云端账号服务")

    fun deleteAvatar(accessToken: String): Result<CloudUserProfile> =
        Result.Failure("NOT_CONNECTED", "尚未接入云端账号服务")

    fun listSessions(accessToken: String): Result<List<DeviceSession>> =
        Result.Failure("NOT_CONNECTED", "尚未接入云端账号服务")

    fun revokeSession(accessToken: String, sessionId: Long): Result<Unit> =
        Result.Failure("NOT_CONNECTED", "尚未接入云端账号服务")

    fun refreshSession(refreshToken: String): Result<AuthSession>

    fun logout(accessToken: String): Result<Unit>

    fun deleteAccount(accessToken: String): Result<Unit>
}

/**
 * 默认本地离线占位实现。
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
