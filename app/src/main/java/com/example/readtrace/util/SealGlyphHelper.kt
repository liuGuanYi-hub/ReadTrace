package com.example.readtrace.util

/**
 * 单字印记回退工具：
 * 渲染层将空白或含彩色图形 Emoji 的旧数据徽章（如 preset_all.json 的 1100+ 条角色 avatarEmoji）
 * 统一回退为克制的单字衬线印记，不改写数据库与历史备份文件。
 */
object SealGlyphHelper {

    private val colorfulEmojiRegex = Regex(
        "[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{2300}-\\x{23FF}\\x{2B00}-\\x{2BFF}\\x{25B6}\\x{25C0}\\x{FE0F}\\x{200D}]"
    )

    fun containsColorfulEmoji(text: String): Boolean = colorfulEmojiRegex.containsMatchIn(text)

    /** 角色徽记渲染：空白或含彩色 Emoji 时回退角色名首字，保留用户手动输入的自定义单字/符号 */
    fun resolveCharacterGlyph(rawEmoji: String, characterName: String): String {
        val trimmed = rawEmoji.trim()
        return if (trimmed.isEmpty() || containsColorfulEmoji(trimmed)) {
            characterName.trim().take(1).ifEmpty { "·" }
        } else {
            trimmed
        }
    }

    /** 馆长头像渲染：空白或含彩色 Emoji 时回退至默认单字（如「阅」），不改动持久化字段 */
    fun resolveAvatarGlyph(rawAvatar: String, fallback: String = "阅"): String {
        val trimmed = rawAvatar.trim()
        return if (trimmed.isEmpty() || containsColorfulEmoji(trimmed)) fallback else trimmed
    }

    /** 封面占位印记：跳过前导引号/书名号等标点取首字，无有效字符时回退媒介印记 */
    fun resolveCoverMonogram(title: String, mediaFallback: String): String {
        val first = title.trim().firstOrNull { it.isLetterOrDigit() }
        return when {
            first != null -> first.uppercaseChar().toString()
            else -> mediaFallback.trim().take(1).ifEmpty { "阅" }
        }
    }
}
