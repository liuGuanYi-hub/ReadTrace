package com.example.readtrace.util

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPInputStream

/**
 * 全应用零依赖统一 HTTP 客户端（收口 11 个文件中分散的 45 处裸 `HttpURLConnection`）。
 *
 * 特性：
 * - 统一连接/读取超时、UTF-8 编解码、响应头大小写无关读取与 `ETag` 解析；
 * - 可选 `Accept-Encoding: gzip` 自动解压；
 * - 强制在 `finally` 中 `disconnect()`，杜绝连接泄漏；
 * - 提供流式文件下载 `downloadToFile`，避免大图/音频整体缓冲进堆内存。
 */
object NetClient {

    const val DEFAULT_CONNECT_TIMEOUT_MS = 10_000
    const val DEFAULT_READ_TIMEOUT_MS = 20_000

    /** 云端免费实例（如 Render Free）休眠后冷启动通常需 30～60s，鉴权与同步使用更宽容超时 */
    const val CLOUD_CONNECT_TIMEOUT_MS = 20_000
    const val CLOUD_READ_TIMEOUT_MS = 65_000

    /** 将底层超时/断连等英文异常文案转换为可读中文提示 */
    fun friendlyCloudNetworkError(rawMessage: String?): String {
        val msg = rawMessage?.trim().orEmpty()
        val lower = msg.lowercase()
        return when {
            lower.contains("timeout") || lower.contains("timed out") ->
                "云端服务响应超时（免费实例刚唤醒可能需 30～60 秒），请稍后重试"
            lower.contains("unexpected end of stream") || lower.contains("eofexception") ->
                "云端连接中途中断（免费实例可能正在重启或休眠），请再试一次"
            lower.contains("unable to resolve host") || lower.contains("unknownhost") ->
                "无法解析云端域名，请检查网络连接"
            lower.contains("failed to connect") || lower.contains("connection refused") ->
                "暂无法连接云端服务，请稍后重试"
            msg.isNotEmpty() -> msg
            else -> "网络请求失败，请稍后重试"
        }
    }

    data class Response(
        val code: Int,
        val bodyBytes: ByteArray = ByteArray(0),
        val headers: Map<String, String> = emptyMap(),
        val errorMessage: String? = null,
    ) {
        val isSuccess: Boolean get() = code in 200..299
        val isNotModified: Boolean get() = code == 304
        val isPreconditionFailed: Boolean get() = code == 412

        val bodyText: String
            get() = if (bodyBytes.isEmpty()) "" else String(bodyBytes, StandardCharsets.UTF_8)

        fun header(name: String): String? {
            headers[name]?.let { return it }
            val lower = name.lowercase()
            return headers.entries.firstOrNull { it.key.lowercase() == lower }?.value
        }

        val etag: String?
            get() = header("ETag")?.trim()?.takeIf { it.isNotEmpty() }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Response) return false
            return code == other.code && bodyBytes.contentEquals(other.bodyBytes) &&
                headers == other.headers && errorMessage == other.errorMessage
        }

        override fun hashCode(): Int {
            var result = code
            result = 31 * result + bodyBytes.contentHashCode()
            result = 31 * result + headers.hashCode()
            result = 31 * result + (errorMessage?.hashCode() ?: 0)
            return result
        }
    }

    /** 通用 HTTP 请求；任何网络异常返回 `code = -1` 且填充 `errorMessage`，绝不抛出未捕获异常 */
    fun request(
        method: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        bodyBytes: ByteArray? = null,
        connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
        followRedirects: Boolean = true,
        acceptGzip: Boolean = false,
        readBody: Boolean = true,
        readErrorBody: Boolean = false,
    ): Response {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = followRedirects
                useCaches = false
                if (acceptGzip && headers.keys.none { it.equals("Accept-Encoding", ignoreCase = true) }) {
                    setRequestProperty("Accept-Encoding", "gzip")
                }
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
                if (bodyBytes != null) {
                    doOutput = true
                    outputStream.use { it.write(bodyBytes) }
                }
            }
            val code = conn.responseCode
            val respHeaders = linkedMapOf<String, String>()
            conn.headerFields?.forEach { (k, vals) ->
                if (k != null && !vals.isNullOrEmpty()) {
                    respHeaders[k] = vals.first()
                }
            }
            val bytes = when {
                !readBody || code == 204 || code == 304 || code == 404 -> ByteArray(0)
                code in 200..299 -> readPossiblyGzipped(conn.inputStream, conn.contentEncoding)
                readErrorBody -> conn.errorStream?.let { readPossiblyGzipped(it, conn.contentEncoding) } ?: ByteArray(0)
                else -> ByteArray(0)
            }
            Response(code = code, bodyBytes = bytes, headers = respHeaders)
        } catch (t: Throwable) {
            Response(code = -1, errorMessage = t.message ?: t.javaClass.simpleName)
        } finally {
            conn?.disconnect()
        }
    }

    fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
        connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
        followRedirects: Boolean = true,
        acceptGzip: Boolean = true,
        readErrorBody: Boolean = false,
    ): Response = request(
        method = "GET",
        url = url,
        headers = headers,
        connectTimeoutMs = connectTimeoutMs,
        readTimeoutMs = readTimeoutMs,
        followRedirects = followRedirects,
        acceptGzip = acceptGzip,
        readErrorBody = readErrorBody,
    )

    fun head(
        url: String,
        headers: Map<String, String> = emptyMap(),
        connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
    ): Response = request(
        method = "HEAD",
        url = url,
        headers = headers,
        connectTimeoutMs = connectTimeoutMs,
        readTimeoutMs = readTimeoutMs,
        readBody = false,
    )

    fun putBytes(
        url: String,
        bytes: ByteArray,
        contentType: String,
        headers: Map<String, String> = emptyMap(),
        connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
    ): Response = request(
        method = "PUT",
        url = url,
        headers = headers + ("Content-Type" to contentType),
        bodyBytes = bytes,
        connectTimeoutMs = connectTimeoutMs,
        readTimeoutMs = readTimeoutMs,
        readBody = false,
    )

    fun postBytes(
        url: String,
        bytes: ByteArray,
        contentType: String,
        headers: Map<String, String> = emptyMap(),
        connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
        readErrorBody: Boolean = true,
    ): Response = request(
        method = "POST",
        url = url,
        headers = headers + ("Content-Type" to contentType),
        bodyBytes = bytes,
        connectTimeoutMs = connectTimeoutMs,
        readTimeoutMs = readTimeoutMs,
        acceptGzip = true,
        readErrorBody = readErrorBody,
    )

    /** 流式下载至目标文件（先写临时文件再原子重命名），失败时返回 false 且清理残片 */
    fun downloadToFile(
        url: String,
        destFile: File,
        headers: Map<String, String> = emptyMap(),
        connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
        minBytes: Long = 1L,
    ): Boolean {
        var conn: HttpURLConnection? = null
        val tmp = File(destFile.parentFile, "${destFile.name}.tmp")
        return try {
            destFile.parentFile?.mkdirs()
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = true
                useCaches = false
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            if (conn.responseCode !in 200..299) return false
            conn.inputStream.use { input ->
                FileOutputStream(tmp).use { output ->
                    input.copyTo(output, bufferSize = 16 * 1024)
                }
            }
            if (tmp.length() < minBytes) {
                tmp.delete()
                return false
            }
            if (destFile.exists()) destFile.delete()
            tmp.renameTo(destFile)
        } catch (_: Throwable) {
            tmp.delete()
            false
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * 流式 POST（供 SSE / AI 聊天补全使用）：按行实时回调响应流，避免长连接空闲超时或整包缓冲。
     * 返回 HTTP 状态码（网络异常返回 -1）。
     */
    fun postStreamLines(
        url: String,
        bodyBytes: ByteArray,
        headers: Map<String, String> = emptyMap(),
        connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
        onLine: (String) -> Boolean,
    ): Int {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                doOutput = true
                doInput = true
                useCaches = false
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
                outputStream.use { it.write(bodyBytes) }
            }
            val code = conn.responseCode
            if (code == 200) {
                conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (!onLine(line)) break
                    }
                }
            }
            code
        } catch (_: Throwable) {
            -1
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun readPossiblyGzipped(stream: InputStream?, contentEncoding: String?): ByteArray {
        if (stream == null) return ByteArray(0)
        val wrapped = if (contentEncoding?.contains("gzip", ignoreCase = true) == true) {
            GZIPInputStream(stream)
        } else {
            stream
        }
        return wrapped.use { input ->
            val out = ByteArrayOutputStream()
            input.copyTo(out, bufferSize = 16 * 1024)
            out.toByteArray()
        }
    }
}
