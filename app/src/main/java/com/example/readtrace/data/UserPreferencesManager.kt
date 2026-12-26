package com.example.readtrace.data

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import com.example.readtrace.model.MediaType
import com.example.readtrace.sync.CloudSyncEngine

/**
 * 🎛️ 全局用户偏好集中管理器 (UserPreferencesManager)
 *
 * 统一收口散落各处的 SharedPreferences 访问：
 * - readtrace_prefs       → 视图模式（书架/各媒介 Hub 的网格开关）
 * - readtrace_theme_prefs → 夜间模式
 * - readtrace_version_prefs → What's New 上次展示版本
 *
 * 内部仍按原文件名路由：历史数据零迁移、零破坏；
 *策展人账号 / 播放器 / 预置种子等单归属偏好仍保留在各域管理器内部。
 */
object UserPreferencesManager {

    private const val PREFS_MAIN = "readtrace_prefs"
    private const val PREFS_THEME = "readtrace_theme_prefs"
    private const val PREFS_VERSION = "readtrace_version_prefs"

    private const val KEY_PREFIX_GRID_LIBRARY = "pref_is_grid_view_library"
    private const val KEY_PREFIX_GRID_HUB = "pref_is_grid_view_hub_"
    private const val KEY_NIGHT_MODE = "night_mode"
    private const val KEY_THEME_STYLE = "theme_style_id"
    private const val KEY_LAST_SHOWN_VERSION = "key_last_shown_version"
    private const val KEY_PRIVACY_CONSENT_ACCEPTED = "privacy_consent_accepted"

    // --- 🌗 夜间模式与全局主题风格 (readtrace_theme_prefs) ---

    fun getNightMode(context: Context): Int =
        context.getSharedPreferences(PREFS_THEME, Context.MODE_PRIVATE)
            .getInt(KEY_NIGHT_MODE, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)

    fun setNightMode(context: Context, mode: Int) {
        context.getSharedPreferences(PREFS_THEME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_NIGHT_MODE, mode)
            .apply()
        notifySettingsChanged(context)
    }

    /** 全局主题风格编号：1=素墨温纸（默认），2=宣纸苔绿，3=素纸墨炭，4=雾石茶灰 */
    fun getThemeStyleId(context: Context): Int =
        context.getSharedPreferences(PREFS_THEME, Context.MODE_PRIVATE)
            .getInt(KEY_THEME_STYLE, 1)

    fun setThemeStyleId(context: Context, styleId: Int) {
        context.getSharedPreferences(PREFS_THEME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_THEME_STYLE, styleId)
            .apply()
        notifySettingsChanged(context)
    }

    // --- 🤫 安静模式 (readtrace_prefs) ---

    private const val KEY_QUIET_MODE = "quiet_mode"

    /**
     * 安静模式：关掉震动、拟音与常驻流动动画。
     * **默认开启**——气质基线是「空灵 · 宁静 · 舒服」，安静是默认态而非可选项。
     */
    fun isQuietMode(context: Context): Boolean =
        context.getSharedPreferences(PREFS_MAIN, Context.MODE_PRIVATE)
            .getBoolean(KEY_QUIET_MODE, true)

    fun setQuietMode(context: Context, quiet: Boolean) {
        context.getSharedPreferences(PREFS_MAIN, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_QUIET_MODE, quiet)
            .apply()
        notifySettingsChanged(context)
    }

    // --- 🗂️ 视图模式 (readtrace_prefs) ---

    fun isLibraryGridView(context: Context): Boolean =
        context.getSharedPreferences(PREFS_MAIN, Context.MODE_PRIVATE)
            .getBoolean(KEY_PREFIX_GRID_LIBRARY, false)

    fun setLibraryGridView(context: Context, isGrid: Boolean) {
        context.getSharedPreferences(PREFS_MAIN, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PREFIX_GRID_LIBRARY, isGrid)
            .apply()
        notifySettingsChanged(context)
    }

    fun isHubGridView(context: Context, mediaType: MediaType): Boolean =
        context.getSharedPreferences(PREFS_MAIN, Context.MODE_PRIVATE)
            .getBoolean(KEY_PREFIX_GRID_HUB + mediaType.databaseValue, false)

    fun setHubGridView(context: Context, mediaType: MediaType, isGrid: Boolean) {
        context.getSharedPreferences(PREFS_MAIN, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PREFIX_GRID_HUB + mediaType.databaseValue, isGrid)
            .apply()
        notifySettingsChanged(context)
    }

    private fun notifySettingsChanged(context: Context) {
        if (!CloudSyncEngine.isApplyingRemotePreferences) {
            runCatching { CloudSyncEngine.notifyLocalDataChanged(context) }
        }
    }

    // --- 📜 版本纪要 (readtrace_version_prefs) ---

    fun getLastShownVersion(context: Context): String =
        context.getSharedPreferences(PREFS_VERSION, Context.MODE_PRIVATE)
            .getString(KEY_LAST_SHOWN_VERSION, "").orEmpty()

    fun setLastShownVersion(context: Context, versionName: String) {
        context.getSharedPreferences(PREFS_VERSION, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_SHOWN_VERSION, versionName)
            .apply()
    }

    // --- 🛡️ WebDAV 同步配置 (readtrace_webdav_prefs) ---

    private const val PREFS_WEBDAV = "readtrace_webdav_prefs"
    private const val KEY_WEBDAV_SERVER = "webdav_server"
    private const val KEY_WEBDAV_USER = "webdav_user"
    private const val KEY_WEBDAV_PASSWORD = "webdav_password"
    private const val SECURE_KEY_WEBDAV_PASSWORD = "webdav_password"
    private const val KEY_WEBDAV_LAST_SYNC = "webdav_last_sync_at"
    private const val KEY_WEBDAV_AUTO_SYNC = "webdav_auto_sync_enabled"
    private const val KEY_WEBDAV_LAST_SYNC_ERROR = "webdav_last_sync_error"

    fun getWebDavServer(context: Context): String =
        context.getSharedPreferences(PREFS_WEBDAV, Context.MODE_PRIVATE)
            .getString(KEY_WEBDAV_SERVER, "").orEmpty()

    fun setWebDavServer(context: Context, server: String) {
        context.getSharedPreferences(PREFS_WEBDAV, Context.MODE_PRIVATE)
            .edit().putString(KEY_WEBDAV_SERVER, server).apply()
    }

    fun getWebDavUser(context: Context): String =
        context.getSharedPreferences(PREFS_WEBDAV, Context.MODE_PRIVATE)
            .getString(KEY_WEBDAV_USER, "").orEmpty()

    fun setWebDavUser(context: Context, user: String) {
        context.getSharedPreferences(PREFS_WEBDAV, Context.MODE_PRIVATE)
            .edit().putString(KEY_WEBDAV_USER, user).apply()
    }

    /** P38-G13：密码改走 AndroidKeyStore 加密仓；首次读取时把旧版本明文迁入并抹掉痕迹 */
    fun getWebDavPassword(context: Context): String {
        val secure = SecurePrefs.get(context, SECURE_KEY_WEBDAV_PASSWORD)
        if (secure.isNotEmpty()) return secure

        val legacy = context.getSharedPreferences(PREFS_WEBDAV, Context.MODE_PRIVATE)
            .getString(KEY_WEBDAV_PASSWORD, "").orEmpty()
        if (legacy.isNotEmpty()) {
            SecurePrefs.put(context, SECURE_KEY_WEBDAV_PASSWORD, legacy)
            context.getSharedPreferences(PREFS_WEBDAV, Context.MODE_PRIVATE)
                .edit().remove(KEY_WEBDAV_PASSWORD).apply()
        }
        return legacy
    }

    fun setWebDavPassword(context: Context, password: String) {
        SecurePrefs.put(context, SECURE_KEY_WEBDAV_PASSWORD, password)
        // 无论如何都清掉旧字段，防加密写入失败时明文残留
        context.getSharedPreferences(PREFS_WEBDAV, Context.MODE_PRIVATE)
            .edit().remove(KEY_WEBDAV_PASSWORD).apply()
    }

    fun getWebDavLastSyncAt(context: Context): Long =
        context.getSharedPreferences(PREFS_WEBDAV, Context.MODE_PRIVATE)
            .getLong(KEY_WEBDAV_LAST_SYNC, 0L)

    fun setWebDavLastSyncAt(context: Context, timestamp: Long) {
        context.getSharedPreferences(PREFS_WEBDAV, Context.MODE_PRIVATE)
            .edit().putLong(KEY_WEBDAV_LAST_SYNC, timestamp).apply()
    }

    /** 最近一次自动同步的失败原因（null=上次同步成功）；静默失败从此可追溯（P38-G1） */
    fun setWebDavLastSyncError(context: Context, message: String?) {
        context.getSharedPreferences(PREFS_WEBDAV, Context.MODE_PRIVATE)
            .edit().putString(KEY_WEBDAV_LAST_SYNC_ERROR, message).apply()
    }

    fun getWebDavLastSyncError(context: Context): String? =
        context.getSharedPreferences(PREFS_WEBDAV, Context.MODE_PRIVATE)
            .getString(KEY_WEBDAV_LAST_SYNC_ERROR, null)

    fun isWebDavAutoSyncEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_WEBDAV, Context.MODE_PRIVATE)
            .getBoolean(KEY_WEBDAV_AUTO_SYNC, true)

    fun setWebDavAutoSyncEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_WEBDAV, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_WEBDAV_AUTO_SYNC, enabled).apply()
    }

    // --- 🤖 AI 助手配置 (readtrace_ai_prefs) ---

    private const val PREFS_AI = "readtrace_ai_prefs"
    private const val KEY_AI_API_KEY = "ai_api_key"
    private const val SECURE_KEY_AI_API_KEY = "ai_api_key"
    private const val KEY_AI_BASE_URL = "ai_base_url"
    private const val KEY_AI_MODEL = "ai_model"
    private const val KEY_AI_USE_CLOUD_PROXY = "ai_use_cloud_proxy"

    /** 可选走云端 `/ai/chat/completions` 安全代理（默认关闭，API Key 不进 APK） */
    fun isAiCloudProxyEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_AI, Context.MODE_PRIVATE)
            .getBoolean(KEY_AI_USE_CLOUD_PROXY, false)

    fun setAiCloudProxyEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_AI, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AI_USE_CLOUD_PROXY, enabled).apply()
    }

    /** 默认接入 B.AI 聚合网关（OpenAI 兼容），任何同协议中转站均可在设置里改填 */
    const val DEFAULT_AI_BASE_URL = "https://api.b.ai/v1"

    /** 默认模型：实测四个免费模型中唯一一个长耗时流式请求仍能完整回包且史实准确的 */
    const val DEFAULT_AI_MODEL = "glm-5.3-flash"

    /** AI Key 价值高于普通凭据（以 Bearer 头发出、可计费），与 WebDAV 密码同款改走 AndroidKeyStore 加密仓；
     *  首次读取时把旧版本明文迁入并抹掉痕迹 */
    fun getAiApiKey(context: Context): String {
        val secure = SecurePrefs.get(context, SECURE_KEY_AI_API_KEY)
        if (secure.isNotEmpty()) return secure

        val legacy = context.getSharedPreferences(PREFS_AI, Context.MODE_PRIVATE)
            .getString(KEY_AI_API_KEY, "").orEmpty()
        if (legacy.isNotEmpty()) {
            SecurePrefs.put(context, SECURE_KEY_AI_API_KEY, legacy)
            context.getSharedPreferences(PREFS_AI, Context.MODE_PRIVATE)
                .edit().remove(KEY_AI_API_KEY).apply()
        }
        return legacy
    }

    fun setAiApiKey(context: Context, key: String) {
        SecurePrefs.put(context, SECURE_KEY_AI_API_KEY, key.trim())
        // 无论如何都清掉旧字段，防加密写入失败时明文残留
        context.getSharedPreferences(PREFS_AI, Context.MODE_PRIVATE)
            .edit().remove(KEY_AI_API_KEY).apply()
    }

    fun getAiBaseUrl(context: Context): String =
        context.getSharedPreferences(PREFS_AI, Context.MODE_PRIVATE)
            .getString(KEY_AI_BASE_URL, DEFAULT_AI_BASE_URL).orEmpty().ifBlank { DEFAULT_AI_BASE_URL }

    fun setAiBaseUrl(context: Context, url: String) {
        context.getSharedPreferences(PREFS_AI, Context.MODE_PRIVATE)
            .edit().putString(KEY_AI_BASE_URL, url.trim()).apply()
    }

    fun getAiModel(context: Context): String =
        context.getSharedPreferences(PREFS_AI, Context.MODE_PRIVATE)
            .getString(KEY_AI_MODEL, DEFAULT_AI_MODEL).orEmpty().ifBlank { DEFAULT_AI_MODEL }

    fun setAiModel(context: Context, model: String) {
        context.getSharedPreferences(PREFS_AI, Context.MODE_PRIVATE)
            .edit().putString(KEY_AI_MODEL, model.trim()).apply()
    }

    // --- 隐私政策同意门控 (readtrace_prefs) ---

    fun isPrivacyConsentAccepted(context: Context): Boolean =
        context.getSharedPreferences(PREFS_MAIN, Context.MODE_PRIVATE)
            .getBoolean(KEY_PRIVACY_CONSENT_ACCEPTED, false)

    fun setPrivacyConsentAccepted(context: Context, accepted: Boolean) {
        context.getSharedPreferences(PREFS_MAIN, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PRIVACY_CONSENT_ACCEPTED, accepted)
            .apply()
    }

    /** 纯判定：仅在用户明确同意隐私政策后才允许启动期自动联网 */
    internal fun shouldAllowStartupNetwork(consentAccepted: Boolean): Boolean = consentAccepted

    // --- 特性开关偏好覆盖 (readtrace_prefs) ---

    private const val KEY_PUBLIC_COMMUNITY_OVERRIDE = "feature_public_community_override"

    /** 返回 null 表示未显式覆盖，沿用 BuildConfig.PUBLIC_COMMUNITY_ENABLED */
    fun getPublicCommunityOverride(context: Context): Boolean? {
        val prefs = context.getSharedPreferences(PREFS_MAIN, Context.MODE_PRIVATE)
        return if (prefs.contains(KEY_PUBLIC_COMMUNITY_OVERRIDE)) {
            prefs.getBoolean(KEY_PUBLIC_COMMUNITY_OVERRIDE, true)
        } else {
            null
        }
    }

    fun setPublicCommunityOverride(context: Context, enabled: Boolean?) {
        val editor = context.getSharedPreferences(PREFS_MAIN, Context.MODE_PRIVATE).edit()
        if (enabled == null) {
            editor.remove(KEY_PUBLIC_COMMUNITY_OVERRIDE)
        } else {
            editor.putBoolean(KEY_PUBLIC_COMMUNITY_OVERRIDE, enabled)
        }
        editor.apply()
    }
}
