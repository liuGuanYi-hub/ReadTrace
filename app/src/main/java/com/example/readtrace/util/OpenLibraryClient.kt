package com.example.readtrace.util

import android.content.Context
import android.util.Log
import com.example.readtrace.model.BangumiSubject
import com.example.readtrace.model.MediaType
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Open Library 开放书籍搜索与封面客户端（外文书 / 冷门书补全源）。
 *
 * - 零第三方依赖、免登录、无 API Key，复用统一 [NetClient] 与 [RequestPacer]；
 * - 搜索结果 24h 磁盘缓存，封面直链 `covers.openlibrary.org`；
 * - 所有失败一律返回 null，由调用方静默降级。
 */
object OpenLibraryClient {

    private const val TAG = "OpenLibraryClient"
    const val SOURCE_OPENLIBRARY = "openlibrary"

    private const val SEARCH_BASE = "https://openlibrary.org/search.json"
    private const val COVER_BASE = "https://covers.openlibrary.org/b"
    private const val UA = "ReadTrace/1.0 (Android; github.com/liuGuanYi-hub/ReadTrace)"
    private const val CONNECT_TIMEOUT_MS = 7_000
    private const val READ_TIMEOUT_MS = 10_000
    private const val CACHE_DIR = "openlibrary_cache"
    private const val CACHE_TTL_MS = 24L * 60 * 60 * 1000
    private const val CACHE_MAX_FILES = 24
    private const val REQUEST_INTERVAL_MS = 350L

    private val pacer = RequestPacer(REQUEST_INTERVAL_MS)

    /** 搜索外文书（必须在后台线程调用，cache-first 24h） */
    fun fetchSearchSync(
        context: Context,
        keyword: String,
        forceRefresh: Boolean = false,
        limit: Int = 12,
    ): SourcePage? {
        val kw = keyword.trim()
        if (kw.isEmpty()) return SourcePage(emptyList(), fromCache = false)
        val appCtx = context.applicationContext
        val key = md5Hex("ol:search|${kw.lowercase()}|$limit")
        if (!forceRefresh) {
            readCache(appCtx, key)?.let { return SourcePage(it, fromCache = true) }
        }
        val encoded = URLEncoder.encode(kw, StandardCharsets.UTF_8.name()).replace("+", "%20")
        val url = "$SEARCH_BASE?q=$encoded&limit=$limit&fields=key,title,author_name,first_publish_year,cover_i,isbn,subject"
        pacer.pace()
        val resp = NetClient.get(
            url = url,
            headers = mapOf("User-Agent" to UA, "Accept" to "application/json"),
            connectTimeoutMs = CONNECT_TIMEOUT_MS,
            readTimeoutMs = READ_TIMEOUT_MS,
            acceptGzip = true,
        )
        if (!resp.isSuccess) {
            Log.w(TAG, "HTTP ${resp.code} for $kw")
            readCache(appCtx, key)?.let { return SourcePage(it, fromCache = true) }
            return null
        }
        val items = parseSearchJson(resp.bodyText)
        if (items == null) {
            readCache(appCtx, key)?.let { return SourcePage(it, fromCache = true) }
            return null
        }
        if (items.isNotEmpty()) writeCache(appCtx, key, items)
        return SourcePage(items, fromCache = false)
    }

    /** 供封面补抓器调用：按书名与作者查找封面大图直链（后台线程调用） */
    fun searchCoverUrlSync(title: String, author: String = ""): String? {
        val kw = listOf(title.trim(), author.trim()).filter { it.isNotEmpty() }.joinToString(" ")
        if (kw.isEmpty()) return null
        val encoded = URLEncoder.encode(kw, StandardCharsets.UTF_8.name()).replace("+", "%20")
        val url = "$SEARCH_BASE?q=$encoded&limit=5&fields=title,cover_i,isbn"
        pacer.pace()
        val resp = NetClient.get(
            url = url,
            headers = mapOf("User-Agent" to UA, "Accept" to "application/json"),
            connectTimeoutMs = CONNECT_TIMEOUT_MS,
            readTimeoutMs = READ_TIMEOUT_MS,
            acceptGzip = true,
        )
        if (!resp.isSuccess) return null
        val docs = runCatching { JSONObject(resp.bodyText).optJSONArray("docs") }.getOrNull() ?: return null
        var fallback: String? = null
        val target = title.trim().lowercase()
        for (i in 0 until docs.length()) {
            val doc = docs.optJSONObject(i) ?: continue
            val cover = coverUrlOf(doc) ?: continue
            val docTitle = doc.optString("title").trim().lowercase()
            if (docTitle == target) return cover
            if (fallback == null) fallback = cover
        }
        return fallback
    }

    /** 纯函数解析 Open Library 搜索 JSON（供单测覆盖） */
    fun parseSearchJson(jsonText: String): List<BangumiSubject>? = runCatching {
        val docs = JSONObject(jsonText).optJSONArray("docs") ?: return@runCatching emptyList()
        buildList {
            for (i in 0 until docs.length()) {
                val doc = docs.optJSONObject(i) ?: continue
                val title = doc.optString("title").trim()
                if (title.isEmpty()) continue
                val workKey = doc.optString("key").trim()
                val workId = workKey.substringAfterLast('/').removePrefix("OL").removeSuffix("W")
                    .toLongOrNull()
                    ?: workKey.ifEmpty { title }.hashCode().toLong().and(0x7fffffffL)
                val authors = doc.optJSONArray("author_name")?.let { arr ->
                    buildList {
                        for (j in 0 until minOf(3, arr.length())) {
                            arr.optString(j).trim().takeIf { it.isNotEmpty() }?.let(::add)
                        }
                    }.joinToString(" / ").takeIf { it.isNotEmpty() }
                }
                val year = doc.optInt("first_publish_year", 0).takeIf { it > 0 }?.toString()
                val tags = doc.optJSONArray("subject")?.let { arr ->
                    buildList {
                        for (j in 0 until minOf(3, arr.length())) {
                            arr.optString(j).trim().takeIf { it.isNotEmpty() && it.length <= 20 }?.let(::add)
                        }
                    }
                }.orEmpty()
                add(
                    BangumiSubject(
                        id = workId,
                        name = title,
                        nameCn = title,
                        coverUrl = coverUrlOf(doc),
                        summary = null,
                        ratingScore = null,
                        date = year,
                        tags = tags,
                        creator = authors,
                        subjectType = MediaType.BOOK.ordinal,
                        source = SOURCE_OPENLIBRARY,
                    ),
                )
            }
        }
    }.getOrNull()

    private fun coverUrlOf(doc: JSONObject): String? {
        val coverId = doc.optLong("cover_i", 0L)
        if (coverId > 0L) return "$COVER_BASE/id/$coverId-L.jpg?default=false"
        val isbnArr = doc.optJSONArray("isbn") ?: return null
        for (i in 0 until minOf(3, isbnArr.length())) {
            val isbn = isbnArr.optString(i).trim()
            if (isbn.length == 10 || isbn.length == 13) {
                return "$COVER_BASE/isbn/$isbn-L.jpg?default=false"
            }
        }
        return null
    }

    private fun readCache(context: Context, key: String): List<BangumiSubject>? = runCatching {
        val file = File(File(context.filesDir, CACHE_DIR).apply { if (!exists()) mkdirs() }, "$key.json")
        if (!file.exists() || file.length() == 0L) return@runCatching null
        val root = JSONObject(file.readText(StandardCharsets.UTF_8))
        if (System.currentTimeMillis() - root.optLong("ts", 0L) > CACHE_TTL_MS) return@runCatching null
        val arr = root.optJSONArray("data") ?: return@runCatching null
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    BangumiSubject(
                        id = o.optLong("id"),
                        name = o.optString("name"),
                        nameCn = o.optString("nameCn").takeIf { it.isNotBlank() },
                        coverUrl = o.optString("cover").takeIf { it.isNotBlank() },
                        date = o.optString("date").takeIf { it.isNotBlank() },
                        creator = o.optString("creator").takeIf { it.isNotBlank() },
                        source = SOURCE_OPENLIBRARY,
                    ),
                )
            }
        }.takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun writeCache(context: Context, key: String, subjects: List<BangumiSubject>) {
        runCatching {
            val dir = File(context.filesDir, CACHE_DIR).apply { if (!exists()) mkdirs() }
            val arr = org.json.JSONArray()
            subjects.forEach { s ->
                arr.put(
                    JSONObject().apply {
                        put("id", s.id)
                        put("name", s.name)
                        put("nameCn", s.nameCn ?: "")
                        put("cover", s.coverUrl ?: "")
                        put("date", s.date ?: "")
                        put("creator", s.creator ?: "")
                    },
                )
            }
            val payload = JSONObject().put("ts", System.currentTimeMillis()).put("data", arr)
            File(dir, "$key.json").writeText(payload.toString(), StandardCharsets.UTF_8)
            val files = dir.listFiles()?.takeIf { it.size > CACHE_MAX_FILES } ?: return@runCatching
            files.sortedBy { it.lastModified() }
                .take(files.size - CACHE_MAX_FILES)
                .forEach { runCatching { it.delete() } }
        }
    }

    private fun md5Hex(input: String): String =
        MessageDigest.getInstance("MD5").digest(input.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
