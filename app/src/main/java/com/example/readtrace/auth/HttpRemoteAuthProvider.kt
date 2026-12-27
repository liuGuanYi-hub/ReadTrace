package com.example.readtrace.auth

import com.example.readtrace.auth.RemoteAuthProvider.AuthBundle
import com.example.readtrace.auth.RemoteAuthProvider.CloudUserProfile
import com.example.readtrace.auth.RemoteAuthProvider.DeviceSession
import com.example.readtrace.auth.RemoteAuthProvider.OtpDispatchInfo
import com.example.readtrace.auth.RemoteAuthProvider.Result
import com.example.readtrace.model.AuthSession
import com.example.readtrace.model.AuthStatus
import com.example.readtrace.model.CuratorAccount
import com.example.readtrace.model.LoginType
import com.example.readtrace.util.NetClient
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets

/**
 * 生产级服务端鉴权客户端（基于统一零依赖 [NetClient]）。
 */
class HttpRemoteAuthProvider(
    private val baseUrl: String,
) : RemoteAuthProvider {

    private fun url(path: String): String = baseUrl.trim().trimEnd('/') + path

    private fun headers(bearerToken: String? = null): Map<String, String> = buildMap {
        put("Accept", "application/json")
        if (!bearerToken.isNullOrBlank()) put("Authorization", "Bearer $bearerToken")
    }

    private fun sendJson(
        method: String,
        path: String,
        body: JSONObject,
        bearerToken: String? = null,
    ): NetClient.Response = NetClient.request(
        method = method,
        url = url(path),
        headers = headers(bearerToken) + ("Content-Type" to "application/json; charset=UTF-8"),
        bodyBytes = body.toString().toByteArray(StandardCharsets.UTF_8),
        connectTimeoutMs = NetClient.CLOUD_CONNECT_TIMEOUT_MS,
        readTimeoutMs = NetClient.CLOUD_READ_TIMEOUT_MS,
        readErrorBody = true,
    )

    private fun postJson(path: String, body: JSONObject, bearerToken: String? = null): NetClient.Response =
        NetClient.postBytes(
            url = url(path),
            bytes = body.toString().toByteArray(StandardCharsets.UTF_8),
            contentType = "application/json; charset=UTF-8",
            headers = headers(bearerToken),
            connectTimeoutMs = NetClient.CLOUD_CONNECT_TIMEOUT_MS,
            readTimeoutMs = NetClient.CLOUD_READ_TIMEOUT_MS,
            readErrorBody = true,
        )

    override fun requestEmailOtp(email: String, purpose: String): Result<OtpDispatchInfo> {
        val resp = postJson(
            "/auth/otp/send",
            JSONObject().put("email", email.trim()).put("purpose", purpose),
        )
        if (!resp.isSuccess) return toFailure(resp)
        return runCatching {
            val json = JSONObject(resp.bodyText)
            Result.Success(
                OtpDispatchInfo(
                    sent = json.optBoolean("sent", true),
                    cooldownSeconds = json.optLong("cooldownSeconds", 60L),
                    expiresInSeconds = json.optLong("expiresInSeconds", 300L),
                ),
            )
        }.getOrElse { Result.Failure("PARSE_ERROR", "服务端响应解析失败") }
    }

    override fun verifyEmailOtp(email: String, code: String, deviceName: String): Result<AuthSession> {
        val resp = postJson(
            "/auth/otp/verify",
            JSONObject()
                .put("email", email.trim())
                .put("code", code.trim())
                .put("purpose", "login")
                .put("deviceName", deviceName.trim()),
        )
        if (!resp.isSuccess) return toFailure(resp)
        return when (val bundle = parseAuthBundle(resp.bodyText)) {
            is Result.Success -> Result.Success(bundle.data.session)
            is Result.Failure -> bundle
        }
    }

    override fun registerWithPassword(
        email: String,
        password: String,
        inviteCode: String,
        nickname: String?,
        deviceName: String,
    ): Result<AuthBundle> {
        val body = JSONObject()
            .put("email", email.trim())
            .put("password", password)
            .put("inviteCode", inviteCode.trim())
            .put("deviceName", deviceName.trim())
        if (!nickname.isNullOrBlank()) body.put("nickname", nickname.trim())
        val resp = postJson("/auth/register/password", body)
        return if (resp.isSuccess) parseAuthBundle(resp.bodyText) else toFailure(resp)
    }

    override fun loginWithPassword(
        email: String,
        password: String,
        deviceName: String,
    ): Result<AuthBundle> {
        val resp = postJson(
            "/auth/login/password",
            JSONObject()
                .put("email", email.trim())
                .put("password", password)
                .put("deviceName", deviceName.trim()),
        )
        return if (resp.isSuccess) parseAuthBundle(resp.bodyText) else toFailure(resp)
    }

    override fun setPassword(accessToken: String, currentPassword: String?, newPassword: String): Result<Unit> {
        val body = JSONObject().put("newPassword", newPassword)
        if (!currentPassword.isNullOrEmpty()) body.put("currentPassword", currentPassword)
        val resp = postJson("/auth/password/set", body, bearerToken = accessToken)
        return if (resp.isSuccess) Result.Success(Unit) else toFailure(resp)
    }

    override fun getProfile(accessToken: String): Result<CloudUserProfile> {
        val resp = NetClient.get(
            url = url("/auth/me"),
            headers = headers(accessToken),
            connectTimeoutMs = NetClient.CLOUD_CONNECT_TIMEOUT_MS,
            readTimeoutMs = NetClient.CLOUD_READ_TIMEOUT_MS,
            readErrorBody = true,
        )
        if (!resp.isSuccess) return toFailure(resp)
        return runCatching { Result.Success(parseUserProfile(JSONObject(resp.bodyText))) }
            .getOrElse { Result.Failure("PARSE_ERROR", "用户资料解析失败") }
    }

    override fun updateProfile(
        accessToken: String,
        nickname: String?,
        avatarKey: String?,
        bio: String?,
    ): Result<CloudUserProfile> {
        val body = JSONObject().apply {
            if (nickname.isNullOrBlank()) put("nickname", JSONObject.NULL) else put("nickname", nickname.trim())
            if (avatarKey.isNullOrBlank()) put("avatarKey", JSONObject.NULL) else put("avatarKey", avatarKey.trim())
            if (bio.isNullOrBlank()) put("bio", JSONObject.NULL) else put("bio", bio.trim())
        }
        val resp = sendJson("PUT", "/auth/profile", body, bearerToken = accessToken)
        if (!resp.isSuccess) return toFailure(resp)
        return runCatching { Result.Success(parseUserProfile(JSONObject(resp.bodyText))) }
            .getOrElse { Result.Failure("PARSE_ERROR", "用户资料响应解析失败") }
    }

    override fun uploadAvatar(
        accessToken: String,
        imageBytes: ByteArray,
        contentType: String,
    ): Result<CloudUserProfile> {
        val resp = NetClient.request(
            method = "PUT",
            url = url("/auth/avatar"),
            headers = headers(accessToken) + ("Content-Type" to contentType),
            bodyBytes = imageBytes,
            connectTimeoutMs = NetClient.CLOUD_CONNECT_TIMEOUT_MS,
            readTimeoutMs = NetClient.CLOUD_READ_TIMEOUT_MS,
            readBody = true,
            readErrorBody = true,
        )
        if (!resp.isSuccess) return toFailure(resp)
        return runCatching { Result.Success(parseUserProfile(JSONObject(resp.bodyText))) }
            .getOrElse { Result.Failure("PARSE_ERROR", "头像上传响应解析失败") }
    }

    override fun downloadAvatar(accessToken: String): Result<ByteArray?> {
        val resp = NetClient.get(
            url = url("/auth/avatar"),
            headers = mapOf(
                "Authorization" to "Bearer $accessToken",
                "Accept" to "image/*",
            ),
            connectTimeoutMs = NetClient.CLOUD_CONNECT_TIMEOUT_MS,
            readTimeoutMs = NetClient.CLOUD_READ_TIMEOUT_MS,
            acceptGzip = false,
            readErrorBody = true,
        )
        if (resp.code == 404) return Result.Success(null)
        if (!resp.isSuccess) return toFailure(resp)
        return Result.Success(resp.bodyBytes)
    }

    override fun deleteAvatar(accessToken: String): Result<CloudUserProfile> {
        val resp = NetClient.request(
            method = "DELETE",
            url = url("/auth/avatar"),
            headers = headers(accessToken),
            connectTimeoutMs = NetClient.CLOUD_CONNECT_TIMEOUT_MS,
            readTimeoutMs = NetClient.CLOUD_READ_TIMEOUT_MS,
            readBody = true,
            readErrorBody = true,
        )
        if (!resp.isSuccess) return toFailure(resp)
        return runCatching { Result.Success(parseUserProfile(JSONObject(resp.bodyText))) }
            .getOrElse { Result.Failure("PARSE_ERROR", "头像删除响应解析失败") }
    }

    override fun listSessions(accessToken: String): Result<List<DeviceSession>> {
        val resp = NetClient.get(
            url = url("/auth/sessions"),
            headers = headers(accessToken),
            connectTimeoutMs = NetClient.CLOUD_CONNECT_TIMEOUT_MS,
            readTimeoutMs = NetClient.CLOUD_READ_TIMEOUT_MS,
            readErrorBody = true,
        )
        if (!resp.isSuccess) return toFailure(resp)
        return runCatching {
            val arr = JSONObject(resp.bodyText).optJSONArray("sessions") ?: JSONArray()
            val list = buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        DeviceSession(
                            id = obj.getLong("id"),
                            deviceName = obj.optString("deviceName").ifBlank { "未知设备" },
                            createdAtEpochMs = obj.optLong("createdAtEpochMs", 0L),
                            expiresAtEpochMs = obj.optLong("expiresAtEpochMs", 0L),
                            current = obj.optBoolean("current", false),
                        ),
                    )
                }
            }
            Result.Success(list)
        }.getOrElse { Result.Failure("PARSE_ERROR", "设备列表解析失败") }
    }

    override fun revokeSession(accessToken: String, sessionId: Long): Result<Unit> {
        val resp = NetClient.request(
            method = "DELETE",
            url = url("/auth/sessions/$sessionId"),
            headers = headers(accessToken),
            connectTimeoutMs = NetClient.CLOUD_CONNECT_TIMEOUT_MS,
            readTimeoutMs = NetClient.CLOUD_READ_TIMEOUT_MS,
            readErrorBody = true,
        )
        return if (resp.isSuccess) Result.Success(Unit) else toFailure(resp)
    }

    override fun refreshSession(refreshToken: String): Result<AuthSession> {
        val resp = postJson("/auth/refresh", JSONObject().put("refreshToken", refreshToken.trim()))
        if (!resp.isSuccess) return toFailure(resp)
        return when (val bundle = parseAuthBundle(resp.bodyText)) {
            is Result.Success -> Result.Success(bundle.data.session)
            is Result.Failure -> bundle
        }
    }

    override fun logout(accessToken: String): Result<Unit> {
        val resp = postJson("/auth/logout", JSONObject(), bearerToken = accessToken)
        return if (resp.isSuccess) Result.Success(Unit) else toFailure(resp)
    }

    override fun deleteAccount(accessToken: String): Result<Unit> {
        val resp = NetClient.request(
            method = "DELETE",
            url = url("/auth/account"),
            headers = headers(accessToken),
            connectTimeoutMs = NetClient.CLOUD_CONNECT_TIMEOUT_MS,
            readTimeoutMs = NetClient.CLOUD_READ_TIMEOUT_MS,
            readErrorBody = true,
        )
        return if (resp.isSuccess) Result.Success(Unit) else toFailure(resp)
    }

    private fun parseAuthBundle(raw: String): Result<AuthBundle> = runCatching {
        val json = JSONObject(raw)
        val access = json.getString("accessToken")
        val refresh = json.getString("refreshToken")
        val profile = parseUserProfile(json.getJSONObject("user"))
        val account = CuratorAccount(
            userId = "CLOUD-${profile.id}",
            email = profile.email,
            nickname = profile.nickname?.takeIf { it.isNotBlank() }
                ?: profile.email.substringBefore('@').ifBlank { "阅痕用户" },
            bio = profile.bio?.takeIf { it.isNotBlank() } ?: "云端同步账号",
            avatarKey = profile.avatarKey?.takeIf { it.isNotBlank() } ?: "default_yue",
            curatorTitle = "云端同步账号",
            loginType = LoginType.MANUAL,
        )
        Result.Success(
            AuthBundle(
                session = AuthSession(
                    status = AuthStatus.AUTHENTICATED,
                    token = access,
                    refreshToken = refresh,
                    account = account,
                ),
                profile = profile,
            ),
        )
    }.getOrElse { Result.Failure("PARSE_ERROR", "登录态响应解析失败") }

    private fun parseUserProfile(obj: JSONObject): CloudUserProfile = CloudUserProfile(
        id = obj.optLong("id", 0L),
        email = obj.optString("email", ""),
        nickname = if (obj.has("nickname") && !obj.isNull("nickname")) obj.optString("nickname").takeIf { it.isNotBlank() } else null,
        avatarKey = if (obj.has("avatarKey") && !obj.isNull("avatarKey")) obj.optString("avatarKey").takeIf { it.isNotBlank() } else null,
        bio = if (obj.has("bio") && !obj.isNull("bio")) obj.optString("bio").takeIf { it.isNotBlank() } else null,
        hasPassword = obj.optBoolean("hasPassword", false),
        profileUpdatedAtEpochMs = if (obj.has("profileUpdatedAtEpochMs") && !obj.isNull("profileUpdatedAtEpochMs")) {
            obj.optLong("profileUpdatedAtEpochMs")
        } else {
            null
        },
        avatarUpdatedAtEpochMs = if (obj.has("avatarUpdatedAtEpochMs") && !obj.isNull("avatarUpdatedAtEpochMs")) {
            obj.optLong("avatarUpdatedAtEpochMs")
        } else {
            null
        },
    )

    private fun <T> toFailure(resp: NetClient.Response): Result<T> {
        val parsed = runCatching { JSONObject(resp.bodyText) }.getOrNull()
        val code = parsed?.optString("error")?.takeIf { it.isNotBlank() }
            ?: if (resp.code == -1) "NETWORK_ERROR" else "HTTP_${resp.code}"
        val message = parsed?.optString("message")?.takeIf { it.isNotBlank() }
            ?: if (resp.code == -1) NetClient.friendlyCloudNetworkError(resp.errorMessage) else resp.errorMessage
            ?: "请求失败 (HTTP ${resp.code})"
        return Result.Failure(code, message)
    }
}
