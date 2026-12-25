package com.example.readtrace.model

import java.io.Serializable

/**
 * 策展人通行证卡面主题
 */
enum class CuratorCardTheme(
    val title: String,
    val primaryColorHex: String,
    val surfaceGradientStart: String,
    val surfaceGradientEnd: String,
    val accentColorHex: String,
) {
    OBSIDIAN_GOLD("曜墨金", "#C9A050", "#242220", "#141312", "#C9A050"),
    AURORA_EMERALD("青黛墨", "#5E9E71", "#1B2420", "#101613", "#7FB28C"),
    COSMIC_SAPPHIRE("深靛石", "#7A8CA3", "#1C222B", "#11151B", "#94A7BD"),
    PARCHMENT_WOOD("宣纸和墨", "#8C5B34", "#FAF7F0", "#EFEAE0", "#8C5B34"),
}

/**
 * 策展人艺术头像选项
 */
data class AvatarOption(
    val key: String,
    val name: String,
    val emoji: String,
    val description: String,
)

/**
 * 策展人通行证绑定的登录方式
 *
 * - [MANUAL] 手写入驻：本地自由填写昵称邮箱，无第三方绑定
 * - [WECHAT] 微信互联：微信 OpenID 绑定，可作为跨端恢复凭证
 * - [PHONE] 手机号速登：脱敏手机号绑定，可作为跨端恢复凭证
 */
enum class LoginType(
    val label: String,
    val badge: String,
    val isBound: Boolean,
) {
    MANUAL("本地使用", "", false),
    WECHAT("微信登录", "", true),
    PHONE("手机号登录", "", true),
}

/**
 * 策展人账号数据模型
 */
data class CuratorAccount(
    val userId: String = "RT-${(1000..9999).random()}-2026",
    val email: String = "",
    val nickname: String = "本地访客",
    val bio: String = "仅保存在本机，未绑定账号",
    val avatarKey: String = "default_yue",
    val curatorTitle: String = "个人档案",
    val cardTheme: CuratorCardTheme = CuratorCardTheme.PARCHMENT_WOOD,
    val joinedDate: String = "2026-09-01",
    val lastSyncTime: Long = 0L,
    val isBiometricEnabled: Boolean = false,
    val totalCurations: Int = 0,
    // v1.1.0 多维认证扩展字段
    val loginType: LoginType = LoginType.MANUAL,
    val wechatOpenId: String = "",
    val phoneMasked: String = "",
    val thirdPartyAvatarEmoji: String = "",
) : Serializable {

    /**
     * 展示用头像 emoji：第三方登录优先使用第三方头像，否则回退预设艺术头像
     */
    fun displayAvatarEmoji(): String {
        val raw = thirdPartyAvatarEmoji.ifBlank { getAvatarOption(avatarKey).emoji }
        return com.example.readtrace.util.SealGlyphHelper.resolveAvatarGlyph(raw, "阅")
    }

    /**
     * 通行卡绑定徽章
     *
     * 只展示脱敏后的标识：微信取 OpenID 头尾各 4 位，手机号本身就是脱敏串。
     * 完整凭证不进入任何 UI 文案，避免在截图、录屏场景泄露。
     */
    fun bindingBadge(): String {
        return when (loginType) {
            LoginType.WECHAT -> if (wechatOpenId.length > 10) {
                "微信 ${wechatOpenId.take(4)}****${wechatOpenId.takeLast(4)}"
            } else {
                "已绑微信"
            }
            LoginType.PHONE -> "手机 ${phoneMasked.ifBlank { "已绑定" }}"
            LoginType.MANUAL -> ""
        }
    }

    companion object {
        val PRESET_AVATARS = listOf(
            AvatarOption("default_yue", "默认", "阅", "简约单字"),
            AvatarOption("book_reader", "书页", "书", "阅读记录"),
            AvatarOption("film_director", "胶片", "影", "电影观影"),
            AvatarOption("vintage_turntable", "黑胶", "音", "音乐专辑"),
            AvatarOption("pixel_knight", "手柄", "游", "游戏记录"),
            AvatarOption("scroll_scholar", "笔记", "记", "摘录随想"),
            AvatarOption("sakura_otaku", "樱花", "樱", "动画番剧"),
            AvatarOption("philosophy_owl", "猫头鹰", "枭", "夜间阅读"),
            AvatarOption("aurora_prism", "微光", "光", "日常心情"),
            AvatarOption("origami_bird", "飞鸟", "羽", "轻松阅读"),
            AvatarOption("time_capsule", "沙漏", "时", "时间记录"),
            AvatarOption("coffee_cup", "咖啡", "茶", "静心片刻"),
        )

        fun getAvatarOption(key: String): AvatarOption {
            return PRESET_AVATARS.find { it.key == key } ?: PRESET_AVATARS[0]
        }
    }
}
