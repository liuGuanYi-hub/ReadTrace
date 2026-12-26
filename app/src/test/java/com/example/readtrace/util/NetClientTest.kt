package com.example.readtrace.util

import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPOutputStream

class NetClientTest {

    private lateinit var server: HttpServer
    private lateinit var baseUrl: String

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/gzip") { ex ->
            val payload = """{"ok":true,"msg":"你好阅痕"}""".toByteArray(StandardCharsets.UTF_8)
            val gz = ByteArrayOutputStream().also { out ->
                GZIPOutputStream(out).use { it.write(payload) }
            }.toByteArray()
            ex.responseHeaders.add("Content-Encoding", "gzip")
            ex.responseHeaders.add("ETag", "\"gz-1\"")
            ex.sendResponseHeaders(200, gz.size.toLong())
            ex.responseBody.use { it.write(gz) }
            ex.close()
        }
        server.createContext("/sse") { ex ->
            val body = "data: {\"chunk\":1}\n\ndata: {\"chunk\":2}\n\ndata: [DONE]\n\n"
                .toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
            ex.close()
        }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    @Test
    fun get_decompressesGzipAndExposesCaseInsensitiveEtag() {
        val resp = NetClient.get("$baseUrl/gzip", acceptGzip = true)
        assertTrue(resp.isSuccess)
        assertEquals("\"gz-1\"", resp.etag)
        assertEquals("""{"ok":true,"msg":"你好阅痕"}""", resp.bodyText)
    }

    @Test
    fun postStreamLines_streamsEventsUntilDone() {
        val lines = mutableListOf<String>()
        val code = NetClient.postStreamLines(
            url = "$baseUrl/sse",
            bodyBytes = "{}".toByteArray(StandardCharsets.UTF_8),
        ) { line ->
            if (line.startsWith("data:")) {
                val payload = line.removePrefix("data:").trim()
                if (payload == "[DONE]") return@postStreamLines false
                lines += payload
            }
            true
        }
        assertEquals(200, code)
        assertEquals(listOf("""{"chunk":1}""", """{"chunk":2}"""), lines)
    }
}
