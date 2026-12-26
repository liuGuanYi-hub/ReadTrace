package com.example.readtrace.auth

import com.example.readtrace.auth.RemoteAuthProvider.OtpDispatchInfo
import com.example.readtrace.auth.RemoteAuthProvider.Result
import com.example.readtrace.model.AuthSession
import com.example.readtrace.model.AuthStatus
import com.example.readtrace.model.CuratorAccount
import com.example.readtrace.model.LoginType
import com.example.readtrace.util.NetClient
import org.json.JSONObject
import java.nio.charset.StandardCharsets

/**
 * 生产级服务端鉴权客户端（基于统一零依赖 [NetClient]）。
 *
 * 与 `server/` Spring Boot 后端及 `docs/增量同步与账号API契约.md` 一一对应；
 * 默认仍由 `LocalOnlyRemoteAuthProvider` 保持游客离线体验，待域名上线后注入本实现即可切换。
 */
class HttpRemoteAuthProvider(
    private val baseUrl: String,
) : RemoteAuthProvider {

    private fun url(path: String): String = baseUrl.trim().trimEnd('/') + path

    private fun postJson(path: String, body: JSONObject, bearerToken: String? = null): NetClient.Response {
        val headers = buildMap {
            put("Accept", "application/json")
            if (!bearerToken.isNullOrBlank()) put("Authorization", "Bearer $bearerToken")
        }
        return NetClient.postBytes(
            url = url(path),
            bytes = body.toString().toByteArray(StandardCharsets.UTF_8),
            contentType = "application/json; charset=UTF-8",
            headers = headers,
            readErrorBody = true,
        )
    }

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
        return parseAuthSession(resp.bodyText)
    }

    override fun refreshSession(refreshToken: String): Result<AuthSession> {
        val resp = postJson(
            "/auth/refresh",
            JSONObject().put("refreshToken", refreshToken.trim()),
        )
        if (!resp.isSuccess) return toFailure(resp)
        return parseAuthSession(resp.bodyText)
    }

    override fun logout(accessToken: String): Result<Unit> {
        val resp = postJson("/auth/logout", JSONObject(), bearerToken = accessToken)
        return if (resp.isSuccess) Result.Success(Unit) else toFailure(resp)
    }

    override fun deleteAccount(accessToken: String): Result<Unit> {
        val resp = NetClient.request(
            method = "DELETE",
            url = url("/auth/account"),
            headers = mapOf(
                "Authorization" to "Bearer $accessToken",
                "Accept" to "application/json",
            ),
            readErrorBody = true,
        )
        return if (resp.isSuccess) Result.Success(Unit) else toFailure(resp)
    }

    private fun parseAuthSession(raw: String): Result<AuthSession> = runCatching {
        val json = JSONObject(raw)
        val access = json.getString("accessToken")
        val refresh = json.getString("refreshToken")
        val userObj = json.getJSONObject("user")
        val email = userObj.optString("email", "")
        val account = CuratorAccount(
            userId = "CLOUD-${userObj.optLong("id", 0L)}",
            email = email,
            nickname = email.substringBefore('@').ifBlank { "阅痕用户" },
            bio = "云端同步账号",
            loginType = LoginType.MANUAL,
        )
        Result.Success(
            AuthSession(
                status = AuthStatus.AUTHENTICATED,
                token = access,
                refreshToken = refresh,
                account = account,
            ),
        )
    }.getOrElse { Result.Failure("PARSE_ERROR", "登录态响应解析失败") }

    private fun <T> toFailure(resp: NetClient.Response): Result<T> {
        val parsed = runCatching { JSONObject(resp.bodyText) }.getOrNull()
        val code = parsed?.optString("error")?.takeIf { it.isNotBlank() }
            ?: if (resp.code == -1) "NETWORK_ERROR" else "HTTP_${resp.code}"
        val message = parsed?.optString("message")?.takeIf { it.isNotBlank() }
            ?: resp.errorMessage
            ?: "请求失败 (HTTP ${resp.code})"
        return Result.Failure(code, message)
    }
}
