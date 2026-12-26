package com.example.readtrace.config

import android.content.Context
import com.example.readtrace.BuildConfig
import com.example.readtrace.data.UserPreferencesManager

/**
 * 全局特性开关（合规与上架降级中枢）。
 *
 * `PUBLIC_COMMUNITY_ENABLED` 默认跟随 `BuildConfig.PUBLIC_COMMUNITY_ENABLED`（可通过 Gradle 属性
 * `-PPUBLIC_COMMUNITY_ENABLED=false` 在国内商店首版提审包中一键关闭），并允许本地偏好覆盖。
 */
object FeatureFlags {

    /** 构建期默认值：国内首版上架时可设为 false 以隐藏 UGC 公开发布入口 */
    val PUBLIC_COMMUNITY_ENABLED: Boolean
        get() = BuildConfig.PUBLIC_COMMUNITY_ENABLED

    /** 统一判定入口：偏好覆盖优先于构建期开关 */
    fun shouldShowCommunityPublishEntry(
        buildEnabled: Boolean,
        preferenceOverride: Boolean?,
    ): Boolean = preferenceOverride ?: buildEnabled

    /** 运行时判定广场「发布」入口是否可见 */
    fun isPublicCommunityEnabled(context: Context): Boolean =
        shouldShowCommunityPublishEntry(
            buildEnabled = PUBLIC_COMMUNITY_ENABLED,
            preferenceOverride = UserPreferencesManager.getPublicCommunityOverride(context),
        )
}
