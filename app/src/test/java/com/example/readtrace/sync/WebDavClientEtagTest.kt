package com.example.readtrace.sync

import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets

/**
 * 使用 JDK 内置 HttpServer 验证 WebDavClient 的 ETag 条件读写与 HTTP 412 冲突检测。
 */
class WebDavClientEtagTest {

    private lateinit var server: HttpServer
    private lateinit var config: WebDavClient.Config

    @Volatile
    private var currentEtag = "\"v1\""

    @Volatile
    private var currentBody = """{"works":[]}"""

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/readtrace/backup.json") { exchange ->
            when (exchange.requestMethod) {
                "GET" -> {
                    val inm = exchange.requestHeaders.getFirst("If-None-Match")
                    if (inm != null && inm == currentEtag) {
                        exchange.responseHeaders.add("ETag", currentEtag)
                        exchange.sendResponseHeaders(304, -1)
                    } else {
                        val bytes = currentBody.toByteArray(StandardCharsets.UTF_8)
                        exchange.responseHeaders.add("ETag", currentEtag)
                        exchange.sendResponseHeaders(200, bytes.size.toLong())
                        exchange.responseBody.use { it.write(bytes) }
                    }
                }
                "HEAD" -> {
                    exchange.responseHeaders.add("ETag", currentEtag)
                    exchange.sendResponseHeaders(200, -1)
                }
                "PUT" -> {
                    val ifMatch = exchange.requestHeaders.getFirst("If-Match")
                    val ifNoneMatch = exchange.requestHeaders.getFirst("If-None-Match")
                    val incoming = exchange.requestBody.readBytes().toString(StandardCharsets.UTF_8)
                    val conflict = (ifMatch != null && ifMatch != currentEtag) ||
                        (ifNoneMatch == "*" && currentBody.isNotEmpty())
                    if (conflict) {
                        exchange.responseHeaders.add("ETag", currentEtag)
                        exchange.sendResponseHeaders(412, -1)
                    } else {
                        currentBody = incoming
                        currentEtag = "\"v2\""
                        exchange.responseHeaders.add("ETag", currentEtag)
                        exchange.sendResponseHeaders(204, -1)
                    }
                }
                else -> exchange.sendResponseHeaders(405, -1)
            }
            exchange.close()
        }
        server.start()
        config = WebDavClient.Config(
            serverUrl = "http://127.0.0.1:${server.address.port}",
            username = "tester",
            password = "dummy-password",
        )
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    @Test
    fun getText_returnsEtagAndHandles304NotModified() {
        val first = WebDavClient.getText(config, "/readtrace/backup.json")
        assertTrue(first.success)
        assertEquals(200, first.httpCode)
        assertEquals("\"v1\"", first.etag)
        assertFalse(first.notModified)

        val second = WebDavClient.getText(config, "/readtrace/backup.json", ifNoneMatchEtag = first.etag)
        assertTrue(second.success)
        assertEquals(304, second.httpCode)
        assertTrue(second.notModified)
        assertNull(second.body)
        assertEquals("\"v1\"", second.etag)
    }

    @Test
    fun putText_enforcesIfMatchAndIfNoneMatchStar() {
        // If-None-Match: * 当远端已存在文件时必须返回 412
        val createConflict = WebDavClient.putText(
            config = config,
            path = "/readtrace/backup.json",
            content = """{"works":[{"title":"新"}]}""",
            ifNoneMatchStar = true,
        )
        assertFalse(createConflict.success)
        assertTrue(createConflict.isPreconditionFailed)

        // 过期 ETag 返回 412
        val stalePut = WebDavClient.putText(
            config = config,
            path = "/readtrace/backup.json",
            content = """{"works":[{"title":"过期"}]}""",
            ifMatchEtag = "\"v0\"",
        )
        assertFalse(stalePut.success)
        assertTrue(stalePut.isPreconditionFailed)

        // 匹配 ETag 上传成功并返回新 ETag
        val okPut = WebDavClient.putText(
            config = config,
            path = "/readtrace/backup.json",
            content = """{"works":[{"title":"更新"}]}""",
            ifMatchEtag = "\"v1\"",
        )
        assertTrue(okPut.success)
        assertEquals("\"v2\"", okPut.etag)

        val headRes = WebDavClient.head(config, "/readtrace/backup.json")
        assertTrue(headRes.success)
        assertEquals("\"v2\"", headRes.etag)
    }
}
