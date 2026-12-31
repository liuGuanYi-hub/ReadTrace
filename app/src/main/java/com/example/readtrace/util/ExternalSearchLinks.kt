package com.example.readtrace.util

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.example.readtrace.model.MediaType
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * 外部作品网站外跳链接构建器（合规浏览器打开，避免客户端直抓豆瓣触发 403 风控）。
 */
object ExternalSearchLinks {

    enum class Site(val label: String) {
        DOUBAN("豆瓣"),
        BANGUMI("Bangumi"),
        OPEN_LIBRARY("Open Library"),
    }

    private fun encode(text: String): String =
        URLEncoder.encode(text.trim(), StandardCharsets.UTF_8.name()).replace("+", "%20")

    fun buildSearchUrl(site: Site, keyword: String, mediaType: MediaType): String {
        val kw = keyword.trim()
        val encoded = encode(kw)
        return when (site) {
            Site.DOUBAN -> when (mediaType) {
                MediaType.BOOK -> if (kw.isEmpty()) "https://book.douban.com/" else "https://search.douban.com/book/subject_search?search_text=$encoded"
                MediaType.MUSIC -> if (kw.isEmpty()) "https://music.douban.com/" else "https://search.douban.com/music/subject_search?search_text=$encoded"
                MediaType.MOVIE, MediaType.ANIME -> if (kw.isEmpty()) "https://movie.douban.com/" else "https://search.douban.com/movie/subject_search?search_text=$encoded"
                MediaType.GAME -> if (kw.isEmpty()) "https://www.douban.com/game/" else "https://www.douban.com/search?cat=3114&q=$encoded"
            }

            Site.BANGUMI -> {
                val cat = when (mediaType) {
                    MediaType.BOOK -> 1
                    MediaType.ANIME -> 2
                    MediaType.MUSIC -> 3
                    MediaType.GAME -> 4
                    MediaType.MOVIE -> 6
                }
                if (kw.isEmpty()) "https://bgm.tv/" else "https://bgm.tv/subject_search/$encoded?cat=$cat"
            }

            Site.OPEN_LIBRARY ->
                if (kw.isEmpty()) "https://openlibrary.org/" else "https://openlibrary.org/search?q=$encoded"
        }
    }

    /** 若条目本身带有对应来源 ID 则直达条目页，否则按标题跳站内搜索 */
    fun buildSubjectUrl(
        site: Site,
        title: String,
        mediaType: MediaType,
        sourceType: String? = null,
        sourceId: String? = null,
    ): String {
        val sid = sourceId?.trim().orEmpty()
        val src = sourceType?.trim()?.lowercase().orEmpty()
        if (sid.isNotEmpty() && sid.all(Char::isDigit)) {
            if (site == Site.BANGUMI && src == "bangumi") {
                return "https://bgm.tv/subject/$sid"
            }
            if (site == Site.DOUBAN && src == DoubanClient.SOURCE_DOUBAN) {
                val host = when (mediaType) {
                    MediaType.BOOK -> "book"
                    MediaType.MUSIC -> "music"
                    MediaType.MOVIE, MediaType.ANIME -> "movie"
                    MediaType.GAME -> "www"
                }
                return if (host == "www") {
                    "https://www.douban.com/game/$sid/"
                } else {
                    "https://$host.douban.com/subject/$sid/"
                }
            }
        }
        return buildSearchUrl(site, title, mediaType)
    }

    fun availableSitesFor(mediaType: MediaType): List<Site> = when (mediaType) {
        MediaType.BOOK -> listOf(Site.DOUBAN, Site.BANGUMI, Site.OPEN_LIBRARY)
        else -> listOf(Site.DOUBAN, Site.BANGUMI)
    }

    fun openUrl(context: Context, url: String): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    }.onFailure {
        Toast.makeText(context, "未找到可打开链接的浏览器", Toast.LENGTH_SHORT).show()
    }.getOrDefault(false)
}
