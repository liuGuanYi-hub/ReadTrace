package com.example.readtrace.sync

import com.example.readtrace.util.NetClient
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * 轻量 WebDAV 客户端（已收敛至统一 [NetClient]）。
 * 支持 ETag 读取、`If-None-Match`（304 零流量）、`If-Match` / `If-None-Match: *` 乐观锁（412 防覆盖）
 * 以及二进制 `.json.gz` 读写。
 */
object WebDavClient {

    data class Config(
        val serverUrl: String,
        val username: String,
        val password: String,
    )

    data class WebDavResult(
        val success: Boolean,
        val httpCode: Int,
        val body: String?,
        val message: String? = null,
        val etag: String? = null,
        val notModified: Boolean = false,
        val rawBytes: ByteArray? = null,
    ) {
        /** HTTP 412 Precondition Failed：远端 ETag 已变化，需重拉合并后重试 */
        val isPreconditionFailed: Boolean get() = httpCode == 412
    }

    private const val CONNECT_TIMEOUT = 15_000
    private const val READ_TIMEOUT = 30_000

    private fun authHeaders(config: Config): Map<String, String> = mapOf(
        "Authorization" to "Basic " + Base64.getEncoder().encodeToString(
            "${config.username}:${config.password}".toByteArray(StandardCharsets.UTF_8),
        ),
    )

    private fun normalizeUrl(serverUrl: String, path: String): String {
        val base = serverUrl.trim().trimEnd('/')
        val file = path.trim().trimStart('/')
        return "$base/$file"
    }

    private fun conditionalHeaders(
        config: Config,
        ifMatchEtag: String?,
        ifNoneMatchStar: Boolean,
    ): Map<String, String> = buildMap {
        putAll(authHeaders(config))
        when {
            !ifMatchEtag.isNullOrBlank() -> put("If-Match", ifMatchEtag)
            ifNoneMatchStar -> put("If-None-Match", "*")
        }
    }

    fun putText(
        config: Config,
        path: String,
        content: String,
        ifMatchEtag: String? = null,
        ifNoneMatchStar: Boolean = false,
    ): WebDavResult = putBytes(
        config = config,
        path = path,
        bytes = content.toByteArray(StandardCharsets.UTF_8),
        contentType = "application/json; charset=utf-8",
        ifMatchEtag = ifMatchEtag,
        ifNoneMatchStar = ifNoneMatchStar,
    )

    fun putBytes(
        config: Config,
        path: String,
        bytes: ByteArray,
        contentType: String = "application/gzip",
        ifMatchEtag: String? = null,
        ifNoneMatchStar: Boolean = false,
    ): WebDavResult {
        val resp = NetClient.putBytes(
            url = normalizeUrl(config.serverUrl, path),
            bytes = bytes,
            contentType = contentType,
            headers = conditionalHeaders(config, ifMatchEtag, ifNoneMatchStar),
            connectTimeoutMs = CONNECT_TIMEOUT,
            readTimeoutMs = READ_TIMEOUT,
        )
        val msg = when {
            resp.isSuccess -> null
            resp.isPreconditionFailed -> "远端文件已被其他设备更新 (HTTP 412)"
            resp.code == -1 -> resp.errorMessage
            else -> "HTTP ${resp.code}"
        }
        return WebDavResult(
            success = resp.isSuccess,
            httpCode = resp.code,
            body = null,
            message = msg,
            etag = resp.etag,
        )
    }

    fun getText(
        config: Config,
        path: String,
        ifNoneMatchEtag: String? = null,
    ): WebDavResult {
        val headers = buildMap {
            putAll(authHeaders(config))
            if (!ifNoneMatchEtag.isNullOrBlank()) put("If-None-Match", ifNoneMatchEtag)
        }
        val resp = NetClient.get(
            url = normalizeUrl(config.serverUrl, path),
            headers = headers,
            connectTimeoutMs = CONNECT_TIMEOUT,
            readTimeoutMs = READ_TIMEOUT,
            acceptGzip = false,
        )
        return when {
            resp.isNotModified -> WebDavResult(true, resp.code, null, etag = resp.etag ?: ifNoneMatchEtag, notModified = true)
            resp.code == 404 -> WebDavResult(true, resp.code, null)
            resp.isSuccess -> WebDavResult(true, resp.code, resp.bodyText, etag = resp.etag, rawBytes = resp.bodyBytes)
            resp.code == -1 -> WebDavResult(false, -1, null, resp.errorMessage)
            else -> WebDavResult(false, resp.code, null, "HTTP ${resp.code}", etag = resp.etag)
        }
    }

    fun getBytes(
        config: Config,
        path: String,
        ifNoneMatchEtag: String? = null,
    ): WebDavResult {
        val headers = buildMap {
            putAll(authHeaders(config))
            if (!ifNoneMatchEtag.isNullOrBlank()) put("If-None-Match", ifNoneMatchEtag)
        }
        val resp = NetClient.get(
            url = normalizeUrl(config.serverUrl, path),
            headers = headers,
            connectTimeoutMs = CONNECT_TIMEOUT,
            readTimeoutMs = READ_TIMEOUT,
            acceptGzip = false,
        )
        return when {
            resp.isNotModified -> WebDavResult(true, resp.code, null, etag = resp.etag ?: ifNoneMatchEtag, notModified = true)
            resp.code == 404 -> WebDavResult(true, resp.code, null)
            resp.isSuccess -> WebDavResult(true, resp.code, null, etag = resp.etag, rawBytes = resp.bodyBytes)
            resp.code == -1 -> WebDavResult(false, -1, null, resp.errorMessage)
            else -> WebDavResult(false, resp.code, null, "HTTP ${resp.code}", etag = resp.etag)
        }
    }

    fun head(config: Config, path: String): WebDavResult {
        val resp = NetClient.head(
            url = normalizeUrl(config.serverUrl, path),
            headers = authHeaders(config),
            connectTimeoutMs = CONNECT_TIMEOUT,
            readTimeoutMs = READ_TIMEOUT,
        )
        return when {
            resp.code == 404 -> WebDavResult(true, resp.code, null)
            resp.isSuccess -> WebDavResult(true, resp.code, null, etag = resp.etag)
            resp.code == -1 -> WebDavResult(false, -1, null, resp.errorMessage)
            else -> WebDavResult(false, resp.code, null, "HTTP ${resp.code}", etag = resp.etag)
        }
    }

    fun makeCollection(config: Config, path: String): WebDavResult {
        val resp = NetClient.request(
            method = "MKCOL",
            url = normalizeUrl(config.serverUrl, path),
            headers = authHeaders(config),
            connectTimeoutMs = CONNECT_TIMEOUT,
            readTimeoutMs = READ_TIMEOUT,
            readBody = false,
        )
        return WebDavResult(resp.isSuccess || resp.code == 405, resp.code, null, resp.errorMessage)
    }

    fun testConnection(config: Config): WebDavResult =
        getText(config, "/readtrace/manifest.json")
}
