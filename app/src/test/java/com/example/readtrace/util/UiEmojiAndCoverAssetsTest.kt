package com.example.readtrace.util

import android.app.Application
import android.content.Context
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.model.MediaType
import com.example.readtrace.model.TimelineEventType
import com.example.readtrace.model.WidgetCardTheme
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UiEmojiAndCoverAssetsTest {

    private val colorfulEmojiRegex = Regex(
        "[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{2300}-\\x{23FF}\\x{2B00}-\\x{2BFF}\\x{25B6}\\x{25C0}]"
    )

    private fun resolveProjectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../$relativePath"),
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Cannot locate $relativePath from cwd=${File(".").absolutePath}")
    }

    @Test
    fun `cover_cdn_map routes all entries through readtrace-content with fallback map and cross-platform mirrors`() {
        val mapFile = resolveProjectFile("src/main/assets/cover_cdn_map.json")
        val fallbackFile = resolveProjectFile("src/main/assets/cover_fallback_map.json")
        val json = JSONObject(mapFile.readText(Charsets.UTF_8))
        val fbJson = JSONObject(fallbackFile.readText(Charsets.UTF_8))

        val cdnPrefix = "https://cdn.jsdelivr.net/gh/liuGuanYi-hub/readtrace-content@main/covers/"
        val badReadtraceUrls = mutableListOf<String>()
        val mappedStems = mutableSetOf<String>()
        for (key in json.keys()) {
            val url = json.getString(key)
            val base = key.removePrefix(CoverImageHelper.LAN_COVER_KEY_PREFIX)
            mappedStems += base.substringBeforeLast('.', base)
            if (!url.startsWith(cdnPrefix)) {
                badReadtraceUrls += "$key -> $url"
            }
        }

        val badFallbackUrls = mutableListOf<String>()
        for (key in fbJson.keys()) {
            val url = fbJson.getString(key)
            if (!url.startsWith("https://")) {
                badFallbackUrls += "$key -> $url"
            }
        }

        val presetRefRegex = Regex("""covers/[A-Za-z0-9_.\-]+""")
        val missingPresetKeys = mutableListOf<String>()
        listOf("src/main/assets/preset_all.json", "src/main/assets/seed_finished_books.json").forEach { rel ->
            val file = resolveProjectFile(rel)
            presetRefRegex.findAll(file.readText(Charsets.UTF_8)).map { it.value }.toSet().forEach { ref ->
                val base = ref.removePrefix(CoverImageHelper.LAN_COVER_KEY_PREFIX)
                val stem = base.substringBeforeLast('.', base)
                if (!json.has(ref) && stem !in mappedStems) missingPresetKeys += "$rel:$ref"
            }
        }

        val mirrors = CoverImageHelper.mirrorVariants("${cdnPrefix}bgm_100449_d101j.webp")
        assertTrue("Expected 6 cross-platform mirror URLs, got ${mirrors.size}: $mirrors", mirrors.size == 6)
        assertTrue("Expected Statically mirror", mirrors.any { it.startsWith("https://cdn.statically.io/gh/") })
        assertTrue("Expected GitHub Raw mirror", mirrors.any { it.startsWith("https://raw.githubusercontent.com/") })

        assertTrue("Expected >= 377 unified CDN entries, found ${json.length()}", json.length() >= 377)
        assertTrue("Expected >= 117 original-platform fallback entries, found ${fbJson.length()}", fbJson.length() >= 117)
        assertTrue("Non-unified CDN URLs found: $badReadtraceUrls", badReadtraceUrls.isEmpty())
        assertTrue("Invalid fallback URLs found: $badFallbackUrls", badFallbackUrls.isEmpty())
        assertTrue("Missing preset cover keys in cover_cdn_map.json: $missingPresetKeys", missingPresetKeys.isEmpty())
    }

    @Test
    fun `core UI enums and vibe chips contain no colorful emojis`() {
        val checkedValues = buildList {
            MediaType.entries.forEach { add("MediaType.${it.name}" to it.emoji) }
            TimelineEventType.entries.forEach { add("TimelineEventType.${it.name}" to it.icon) }
            WidgetCardTheme.entries.forEach { add("WidgetCardTheme.${it.name}" to it.displayName) }
            CircadianLightingEngine.CircadianPhase.entries.forEach { add("CircadianPhase.${it.name}" to it.emoji) }
            ThoughtPolisherEngine.PolishingStyle.entries.forEach { add("PolishingStyle.${it.name}" to it.displayName) }
            MediaType.entries.forEach { media ->
                VibeChipEngine.getVibeChips(media).forEach { chip ->
                    add("VibeChip.${media.name}.${chip.tag}" to chip.chipText)
                    add("VibeChipEmoji.${media.name}.${chip.tag}" to chip.emoji)
                }
            }
        }

        val violations = checkedValues.filter { (_, text) -> colorfulEmojiRegex.containsMatchIn(text) }
        assertTrue("Found unexpected colorful emojis: $violations", violations.isEmpty())
    }

    @Test
    fun `milestone badges use non-empty single-character seal labels without emojis`() {
        val context: Context = RuntimeEnvironment.getApplication()
        val helper = BookDatabaseHelper.getInstance(context)
        val badges = MilestoneBadgeHelper.calculateBadges(helper)
        assertEquals(10, badges.size)
        badges.forEach { badge ->
            assertTrue("Badge ${badge.id} iconEmoji should not be blank", badge.iconEmoji.isNotBlank())
            assertTrue(
                "Badge ${badge.id} iconEmoji should not contain emoji: ${badge.iconEmoji}",
                !colorfulEmojiRegex.containsMatchIn(badge.iconEmoji),
            )
        }
    }

    @Test
    fun `seal glyph helper falls back emoji avatars and preset curator avatars stay emoji free`() {
        assertEquals("小", SealGlyphHelper.resolveCharacterGlyph("👤", "小王子"))
        assertEquals("玫", SealGlyphHelper.resolveCharacterGlyph("🌹", "玫瑰"))
        assertEquals("狐", SealGlyphHelper.resolveCharacterGlyph("狐", "狐狸"))
        assertEquals("·", SealGlyphHelper.resolveCharacterGlyph("🎭", ""))
        assertEquals("阅", SealGlyphHelper.resolveAvatarGlyph("🌊"))
        assertEquals("书", SealGlyphHelper.resolveAvatarGlyph("书"))
        assertEquals("百", SealGlyphHelper.resolveCoverMonogram("《百年孤独》", "书"))
        assertEquals("D", SealGlyphHelper.resolveCoverMonogram("dune", "书"))
        assertEquals("番", SealGlyphHelper.resolveCoverMonogram("   「」 ", "番"))

        com.example.readtrace.model.CuratorAccount.PRESET_AVATARS.forEach { opt ->
            assertTrue("Preset avatar ${opt.key} should not be blank", opt.emoji.isNotBlank())
            assertTrue(
                "Preset avatar ${opt.key} should not contain emoji: ${opt.emoji}",
                !colorfulEmojiRegex.containsMatchIn(opt.emoji),
            )
        }
    }

    @Test
    fun `community defaults and book character location defaults contain no colorful emojis`() {
        val defaultChar = com.example.readtrace.model.BookCharacter(bookId = 1L, name = "小王子")
        val defaultLoc = com.example.readtrace.model.BookLocation(bookId = 1L, name = "B-612 小行星")
        val defaultEx = com.example.readtrace.community.model.CommunityExhibition(
            id = "ex-t",
            authorName = "测试",
            title = "标题",
            themeDescription = "描述",
            curatedBooks = emptyList(),
            createdAt = "2026-12-25 00:00",
        )
        val defaultComment = com.example.readtrace.community.model.CommunityComment(
            id = "c-t",
            exhibitionId = "ex-t",
            userName = "测试",
            content = "内容",
            createdAt = "2026-12-25 00:00",
        )
        val values = buildList {
            add("BookCharacter.avatarEmoji" to defaultChar.avatarEmoji)
            add("BookLocation.locationType" to defaultLoc.locationType)
            add("CommunityExhibition.authorAvatar" to defaultEx.authorAvatar)
            add("CommunityComment.userAvatar" to defaultComment.userAvatar)
            add("resolveAvatarGlyph(satellite)" to SealGlyphHelper.resolveAvatarGlyph("🛰️", "林"))
            add("resolveCharacterGlyph(blank)" to SealGlyphHelper.resolveCharacterGlyph(defaultChar.avatarEmoji, defaultChar.name))
        }
        val violations = values.filter { (_, text) -> colorfulEmojiRegex.containsMatchIn(text) }.toMutableList()
        // Direct source scan avoids order-dependent singleton pollution from CommunityRemoteMergeTest.
        // Monochrome typographic symbols (★☆✦✓♪▸▾✕❝➔) are intentionally allowed as non-emoji UI glyphs.
        val allowedMono = setOf('★', '☆', '✦', '✓', '♪', '▸', '▾', '✕', '❝', '➔')
        listOf(
            "src/main/java/com/example/readtrace/community/repository/CommunityRepository.kt",
            "src/main/java/com/example/readtrace/community/ui/PublishExhibitionActivity.kt",
            "src/main/java/com/example/readtrace/ui/CuratorAuthActivity.kt",
            "src/main/java/com/example/readtrace/auth/WeChatAuthManager.kt",
            "src/main/java/com/example/readtrace/data/PresetSeedManager.kt",
            "src/main/java/com/example/readtrace/data/PresetBookRichSeeder.kt",
            "src/main/java/com/example/readtrace/data/dao/BookDao.kt",
            "src/main/java/com/example/readtrace/util/BackupHelper.kt",
        ).forEach { rel ->
            val file = resolveProjectFile(rel)
            file.readLines(Charsets.UTF_8).forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) return@forEachIndexed
                if (colorfulEmojiRegex.findAll(line).any { m -> m.value.any { it !in allowedMono } }) {
                    violations += "$rel:${idx + 1}" to trimmed
                }
            }
        }
        assertTrue("Found colorful emojis in defaults/seeds: $violations", violations.isEmpty())
    }

    @Test
    fun `preset_all json character avatars contain no colorful emojis`() {
        val presetFile = resolveProjectFile("src/main/assets/preset_all.json")
        val root = JSONObject(presetFile.readText(Charsets.UTF_8))
        val works = root.getJSONArray("works")
        val violations = mutableListOf<String>()
        var charCount = 0

        for (i in 0 until works.length()) {
            val work = works.getJSONObject(i)
            val title = work.optString("title", "#$i")
            val characters = work.optJSONArray("characters") ?: continue
            for (j in 0 until characters.length()) {
                val ch = characters.getJSONObject(j)
                val name = ch.optString("name", "")
                val avatar = ch.optString("avatarEmoji", "")
                charCount++
                if (avatar.isBlank() || colorfulEmojiRegex.containsMatchIn(avatar)) {
                    violations += "$title/$name -> '$avatar'"
                }
            }
        }

        assertTrue("Expected preset characters to be non-empty", charCount > 1000)
        assertTrue("Found blank or colorful emoji avatarEmoji in preset_all.json: $violations", violations.isEmpty())
    }

    @Test
    fun `preset_all json contains no colorful emojis in locations or reading sessions`() {
        val presetFile = resolveProjectFile("src/main/assets/preset_all.json")
        val root = JSONObject(presetFile.readText(Charsets.UTF_8))
        val works = root.getJSONArray("works")
        val violations = mutableListOf<String>()
        var locationCount = 0
        var sessionCount = 0

        for (i in 0 until works.length()) {
            val work = works.getJSONObject(i)
            val title = work.optString("title", "#$i")
            work.optJSONArray("locations")?.let { locations ->
                for (j in 0 until locations.length()) {
                    val loc = locations.getJSONObject(j)
                    locationCount++
                    val name = loc.optString("name", "")
                    val locType = loc.optString("locationType", "")
                    if (colorfulEmojiRegex.containsMatchIn(name)) {
                        violations += "$title/location.name -> '$name'"
                    }
                    if (colorfulEmojiRegex.containsMatchIn(locType)) {
                        violations += "$title/location.locationType -> '$locType'"
                    }
                }
            }
            work.optJSONArray("sessions")?.let { sessions ->
                for (j in 0 until sessions.length()) {
                    val session = sessions.getJSONObject(j)
                    sessionCount++
                    val thought = session.optString("thought", "")
                    if (colorfulEmojiRegex.containsMatchIn(thought)) {
                        violations += "$title/session.thought -> '$thought'"
                    }
                }
            }
        }

        assertTrue("Expected preset locations to be non-empty", locationCount > 0)
        assertTrue("Expected preset sessions to be non-empty", sessionCount > 0)
        assertTrue("Found colorful emojis in preset_all.json locations/sessions: $violations", violations.isEmpty())
    }

    @Test
    fun `all asset json files contain no colorful emojis`() {
        val assetsDir = resolveProjectFile("src/main/assets")
        val jsonFiles = assetsDir.listFiles { f -> f.isFile && f.extension.equals("json", ignoreCase = true) }
            ?.sortedBy { it.name }
            .orEmpty()
        assertTrue("Expected asset JSON files to exist", jsonFiles.size >= 7)

        val violations = mutableListOf<String>()
        jsonFiles.forEach { file ->
            file.readLines(Charsets.UTF_8).forEachIndexed { idx, line ->
                if (colorfulEmojiRegex.containsMatchIn(line)) {
                    violations += "${file.name}:${idx + 1} -> ${line.trim().take(120)}"
                }
            }
        }
        assertTrue("Found colorful emojis in asset JSON files: $violations", violations.isEmpty())
    }
}
