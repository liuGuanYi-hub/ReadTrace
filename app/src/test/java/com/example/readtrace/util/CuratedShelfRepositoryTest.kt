package com.example.readtrace.util

import com.example.readtrace.model.BangumiSubject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class CuratedShelfRepositoryTest {

    @Test
    fun testShelvesMetadata() {
        val shelves = CuratedShelfRepository.getShelves()
        assertEquals("精选策展应包含 5 大主题榜单", 5, shelves.size)

        val shelfIds = shelves.map { it.id }.toSet()
        assertTrue("应包含豆瓣电影 250", shelfIds.contains("shelf_movie_douban250"))
        assertTrue("应包含豆瓣读书 250", shelfIds.contains("shelf_book_douban250"))
        assertTrue("应包含 Steam 历史好评神作", shelfIds.contains("shelf_game_steam_top"))
        assertTrue("应包含 Bangumi 殿堂番剧", shelfIds.contains("shelf_anime_bangumi_top"))
        assertTrue("应包含滚石 500 黑胶", shelfIds.contains("shelf_music_rolling_stone"))

        shelves.forEach { shelf ->
            assertTrue("展牌标题不应为空", shelf.title.isNotBlank())
            assertTrue("展牌徽章不应为空", shelf.badge.isNotBlank())
            assertTrue("资产路径应位于 curated/ 下", shelf.assetFileName.startsWith("curated/"))
        }
    }

    @Test
    fun testSecondaryFiltersCoverage() {
        val shelves = CuratedShelfRepository.getShelves()
        shelves.forEach { shelf ->
            val filters = CuratedShelfRepository.getFiltersForShelf(shelf.id)
            assertTrue("每个展架应至少配置 3 个二级筛选流派", filters.size >= 3)
            assertEquals("首个筛选胶囊应为'全部'", "全部", filters.first().label)

            // 验证「全部」的谓词恒为 true
            val dummySubject = BangumiSubject(
                id = 100L,
                name = "测试作品",
                nameCn = "测试作品中文名",
                coverUrl = null,
                summary = "简介说明",
                ratingScore = 9.5,
                date = "2024-01-01"
            )
            assertTrue("全部过滤器应当命中任意作品", filters.first().predicate(dummySubject))
        }
    }

    @Test
    fun testOfflineCuratedJsonAssetsCompleteness() {
        // 在 Gradle JVM 单元测试运行时，相对路径通常为工程根目录或 app 子目录
        val candidateDirs = listOf(
            File("src/main/assets/curated"),
            File("app/src/main/assets/curated")
        )
        val curatedDir = candidateDirs.firstOrNull { it.exists() && it.isDirectory }
        assertNotNull("应当能够定位到 assets/curated 离线策展目录", curatedDir)

        val shelves = CuratedShelfRepository.getShelves()
        var totalSubjectsCount = 0

        val assetsDir = curatedDir!!.parentFile!!
        val coversDir = File(assetsDir, "covers")
        val cdnMapFile = File(assetsDir, "cover_cdn_map.json")
        val cdnMapJson = org.json.JSONObject(cdnMapFile.readText(Charsets.UTF_8))
        val localBases = coversDir.listFiles().orEmpty()
            .filter { it.isFile && it.length() > 0 }
            .map { it.name.substringBeforeLast('.') }
            .toSet()
        val steamAppIdRegex = Regex("""steam_(\d+)_""")
        val normRegex = Regex("""[\s()（）·:：\-—_,.，。!！?？'"]+""")

        shelves.forEach { shelf ->
            val jsonFile = File(curatedDir, shelf.assetFileName.removePrefix("curated/"))
            assertTrue("数据包 ${jsonFile.name} 应当存在", jsonFile.exists())

            val content = jsonFile.readText(Charsets.UTF_8)
            val jsonArray = JSONArray(content)
            assertTrue("数据包 ${jsonFile.name} 内容不应为空", jsonArray.length() > 0)
            totalSubjectsCount += jsonArray.length()

            val seenIds = mutableSetOf<Long>()
            val seenTitles = mutableSetOf<String>()
            val seenSteamIds = mutableSetOf<String>()
            val seenCoverUrls = mutableSetOf<String>()

            for (i in 0 until jsonArray.length()) {
                val item = jsonArray.getJSONObject(i)
                val id = item.optLong("id")
                assertTrue("${jsonFile.name}[$i] 应包含合法 id", id > 0)
                assertTrue("${jsonFile.name} 存在重复 id=$id", seenIds.add(id))

                val name = item.optString("name", "")
                val nameCn = item.optString("name_cn", "")
                val displayName = nameCn.ifBlank { name }
                assertTrue("${jsonFile.name}[$i] 应包含非空名称", displayName.isNotBlank())
                val normTitle = normRegex.replace(displayName.lowercase(), "")
                assertTrue("${jsonFile.name} 存在重复规范化标题=$displayName", seenTitles.add(normTitle))

                val coverUrl = item.optString("cover_url", "").trim()
                assertTrue("${jsonFile.name}[$i] ($displayName) 封面键不应为空", coverUrl.isNotBlank())
                assertTrue("${jsonFile.name} 存在重复封面=$coverUrl", seenCoverUrls.add(coverUrl))
                if (coverUrl.startsWith("covers/")) {
                    val fileName = coverUrl.removePrefix("covers/")
                    val base = fileName.substringBeforeLast('.')
                    assertTrue(
                        "${jsonFile.name}[$i] 本地封面缺失且无 CDN 映射: $coverUrl",
                        base in localBases || cdnMapJson.has(coverUrl),
                    )
                } else {
                    assertTrue(
                        "${jsonFile.name}[$i] 非本地封面应为合法 http(s) 链接: $coverUrl",
                        coverUrl.startsWith("https://") || coverUrl.startsWith("http://"),
                    )
                }
                steamAppIdRegex.find(coverUrl)?.groupValues?.get(1)?.let { appId ->
                    assertTrue("${jsonFile.name} 存在重复 Steam AppID=$appId", seenSteamIds.add(appId))
                }

                if (i < 5) {
                    assertTrue("每部作品应具备客观评分", item.optDouble("rating_score", 0.0) > 0.0)
                }
            }
        }

        // 已去除重复条目：豆瓣读书《1984》(1010002) 与 Steam《Hollow Knight》(9000019)
        assertEquals("5 大策展主题榜单离线作品总数应精确为 334 部", 334, totalSubjectsCount)
    }
}
