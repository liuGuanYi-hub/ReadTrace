package com.example.readtrace.sync

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * 轻量 WebDAV 客户端 (WebDavClient)
 *
 * 标准 WebDAV 协议最小子集（HEAD/GET/PUT/MKCOL），兼容坚果云、Nextcloud、
 * 群晖/威联通 NAS、阿里云盘 WebDAV 等实现。
 * 支持 ETag 读取、`If-None-Match` 条件拉取（304 零流量）与 `If-Match` / `If-None-Match: *`
 * 乐观锁条件上传（HTTP 412 防多端旧全量覆盖新数据）。
 * 仅使用 JDK HttpURLConnection，零第三方依赖；Basic 认证 + 超时保护。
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
    ) {
        /** HTTP 412 Precondition Failed：远端 ETag 已变化，需重拉合并后重试 */
        val isPreconditionFailed: Boolean get() = httpCode == 412
    }

    private const val CONNECT_TIMEOUT = 15_000
    private const val READ_TIMEOUT = 30_000

    private fun basicAuthHeader(config: Config): String =
        "Basic " + Base64.getEncoder().encodeToString(
            "${config.username}:${config.password}".toByteArray(StandardCharsets.UTF_8),
        )

    private fun normalizeUrl(serverUrl: String, path: String): String {
        val base = serverUrl.trim().trimEnd('/')
        val file = path.trim().trimStart('/')
        return "$base/$file"
    }

    private fun open(config: Config, path: String, method: String): HttpURLConnection {
        val conn = URL(normalizeUrl(config.serverUrl, path)).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = CONNECT_TIMEOUT
        conn.readTimeout = READ_TIMEOUT
        conn.setRequestProperty("Authorization", basicAuthHeader(config))
        return conn
    }

    /**
     * PUT 上传文本。
     * @param ifMatchEtag 非空时附加 `If-Match` 请求头，远端已被他人修改则返回 412
     * @param ifNoneMatchStar 为 true 且 [ifMatchEtag] 为空时附加 `If-None-Match: *`，防止覆盖刚被创建的首份文件
     */
    fun putText(
        config: Config,
        path: String,
        content: String,
        ifMatchEtag: String? = null,
        ifNoneMatchStar: Boolean = false,
    ): WebDavResult = runCatching {
        val conn = open(config, path, "PUT")
        try {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            when {
                !ifMatchEtag.isNullOrBlank() -> conn.setRequestProperty("If-Match", ifMatchEtag)
                ifNoneMatchStar -> conn.setRequestProperty("If-None-Match", "*")
            }
            conn.outputStream.use { it.write(content.toByteArray(StandardCharsets.UTF_8)) }
            val code = conn.responseCode
            val etag = conn.getHeaderField("ETag")?.trim()?.takeIf { it.isNotEmpty() }
            val ok = code in 200..299
            val msg = when {
                ok -> null
                code == 412 -> "远端文件已被其他设备更新 (HTTP 412)"
                else -> "HTTP $code"
            }
            WebDavResult(success = ok, httpCode = code, body = null, message = msg, etag = etag)
        } finally {
            conn.disconnect()
        }
    }.getOrElse { WebDavResult(false, -1, null, it.message) }

    /**
     * GET 下载文本；404 视为远端不存在（success=true, body=null）；
     * 携带 [ifNoneMatchEtag] 且返回 304 时表示未变更（success=true, notModified=true）。
     */
    fun getText(
        config: Config,
        path: String,
        ifNoneMatchEtag: String? = null,
    ): WebDavResult = runCatching {
        val conn = open(config, path, "GET")
        try {
            if (!ifNoneMatchEtag.isNullOrBlank()) {
                conn.setRequestProperty("If-None-Match", ifNoneMatchEtag)
            }
            val code = conn.responseCode
            val etag = conn.getHeaderField("ETag")?.trim()?.takeIf { it.isNotEmpty() }
            when {
                code == 304 -> WebDavResult(
                    success = true,
                    httpCode = code,
                    body = null,
                    etag = etag ?: ifNoneMatchEtag,
                    notModified = true,
                )
                code == 404 -> WebDavResult(true, code, null, etag = null)
                code in 200..299 -> {
                    val body = BufferedReader(
                        InputStreamReader(conn.inputStream, StandardCharsets.UTF_8),
                    ).use { it.readText() }
                    WebDavResult(true, code, body, etag = etag)
                }
                else -> WebDavResult(false, code, null, "HTTP $code", etag = etag)
            }
        } finally {
            conn.disconnect()
        }
    }.getOrElse { WebDavResult(false, -1, null, it.message) }

    /** HEAD 查询远端元信息（主要用于 PUT 响应未带 ETag 时补读最新 ETag） */
    fun head(config: Config, path: String): WebDavResult = runCatching {
        val conn = open(config, path, "HEAD")
        try {
            val code = conn.responseCode
            val etag = conn.getHeaderField("ETag")?.trim()?.takeIf { it.isNotEmpty() }
            when {
                code == 404 -> WebDavResult(true, code, null)
                code in 200..299 -> WebDavResult(true, code, null, etag = etag)
                else -> WebDavResult(false, code, null, "HTTP $code", etag = etag)
            }
        } finally {
            conn.disconnect()
        }
    }.getOrElse { WebDavResult(false, -1, null, it.message) }

    /** MKCOL 创建远端目录（已存在视为成功） */
    fun makeCollection(config: Config, path: String): WebDavResult = runCatching {
        val conn = open(config, path, "MKCOL")
        try {
            val code = conn.responseCode
            WebDavResult(code in 200..299 || code == 405, code, null)
        } finally {
            conn.disconnect()
        }
    }.getOrElse { WebDavResult(false, -1, null, it.message) }

    /** 连通性测试：尝试读取清单文件（404 也算连通） */
    fun testConnection(config: Config): WebDavResult =
        getText(config, "/readtrace/manifest.json")
}
