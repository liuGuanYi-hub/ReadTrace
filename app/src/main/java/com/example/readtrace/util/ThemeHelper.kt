package com.example.readtrace.util

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import androidx.annotation.AttrRes
import androidx.annotation.ColorInt
import androidx.annotation.StyleRes
import androidx.appcompat.app.AppCompatDelegate
import com.example.readtrace.R
import com.example.readtrace.data.UserPreferencesManager

/**
 * 全局六套个性化大主题（同时改变配色、圆角几何与边框语言）：
 * 1. 素墨画刊（默认：温纸/曜炭 + 20dp 柔圆 + 0.5dp 发丝边）
 * 2. 和纸手帐（宣纸苔绿 + 8dp 邮票微方 + 1.0dp 书页描边）
 * 3. 纸媒报刊（旧报墨炭朱砂 + 2dp 印刷直角 + 1.2dp 实线墨框）
 * 4. 胶片暗房（暖褐放映琥珀 + 10dp 画幅圆角 + 0.8dp 铜金边）
 * 5. 赛博终端（冷黑青绿荧光 + 0dp 绝对直角 + 1.5dp 硬核框线）
 * 6. 柔雾极光（冰蓝雾紫/星夜极光 + 26dp 超大圆角 + 0.6dp 柔光边）
 */
enum class AppThemeStyle(
    val id: Int,
    val shortName: String,
    val displayName: String,
    @param:StyleRes val overlayResId: Int,
    @param:ColorInt val previewDayBg: Int,
    @param:ColorInt val previewDayAccent: Int,
    @param:ColorInt val previewNightBg: Int,
    @param:ColorInt val previewNightAccent: Int,
    val previewCornerDp: Float = 12f,
    val previewStrokeDp: Float = 0.8f,
) {
    MIST_BLUE(
        id = 1,
        shortName = "素墨",
        displayName = "1 · 素墨画刊",
        overlayResId = 0,
        previewDayBg = Color.parseColor("#F2F0EB"),
        previewDayAccent = Color.parseColor("#2C2A27"),
        previewNightBg = Color.parseColor("#0F0E0D"),
        previewNightAccent = Color.parseColor("#D4B074"),
        previewCornerDp = 12f,
        previewStrokeDp = 0.6f,
    ),
    MOSS(
        id = 2,
        shortName = "手帐",
        displayName = "2 · 和纸手帐",
        overlayResId = R.style.ThemeOverlay_ReadTrace_Moss,
        previewDayBg = Color.parseColor("#F5F2EB"),
        previewDayAccent = Color.parseColor("#3A6348"),
        previewNightBg = Color.parseColor("#121412"),
        previewNightAccent = Color.parseColor("#5E9E71"),
        previewCornerDp = 6f,
        previewStrokeDp = 1.0f,
    ),
    INK_PAPER(
        id = 3,
        shortName = "报刊",
        displayName = "3 · 纸媒报刊",
        overlayResId = R.style.ThemeOverlay_ReadTrace_InkPaper,
        previewDayBg = Color.parseColor("#F4EFE6"),
        previewDayAccent = Color.parseColor("#B34D34"),
        previewNightBg = Color.parseColor("#100E0C"),
        previewNightAccent = Color.parseColor("#EAE5DC"),
        previewCornerDp = 2f,
        previewStrokeDp = 1.2f,
    ),
    PRUSSIAN(
        id = 4,
        shortName = "胶片",
        displayName = "4 · 胶片暗房",
        overlayResId = R.style.ThemeOverlay_ReadTrace_Prussian,
        previewDayBg = Color.parseColor("#F2EAE0"),
        previewDayAccent = Color.parseColor("#8A5428"),
        previewNightBg = Color.parseColor("#15100C"),
        previewNightAccent = Color.parseColor("#DFAA5C"),
        previewCornerDp = 8f,
        previewStrokeDp = 0.9f,
    ),
    TERMINAL(
        id = 5,
        shortName = "终端",
        displayName = "5 · 赛博终端",
        overlayResId = R.style.ThemeOverlay_ReadTrace_Terminal,
        previewDayBg = Color.parseColor("#EAF0EE"),
        previewDayAccent = Color.parseColor("#007063"),
        previewNightBg = Color.parseColor("#080C0C"),
        previewNightAccent = Color.parseColor("#2CE6C5"),
        previewCornerDp = 0f,
        previewStrokeDp = 1.4f,
    ),
    AURORA(
        id = 6,
        shortName = "极光",
        displayName = "6 · 柔雾极光",
        overlayResId = R.style.ThemeOverlay_ReadTrace_Aurora,
        previewDayBg = Color.parseColor("#ECF1FA"),
        previewDayAccent = Color.parseColor("#4B6EA8"),
        previewNightBg = Color.parseColor("#0B0F1B"),
        previewNightAccent = Color.parseColor("#8BAEFF"),
        previewCornerDp = 999f,
        previewStrokeDp = 0.6f,
    );

    companion object {
        fun fromId(id: Int): AppThemeStyle = entries.firstOrNull { it.id == id } ?: MIST_BLUE
    }
}

object ThemeHelper {

    fun applyTheme(context: Context) {
        AppCompatDelegate.setDefaultNightMode(UserPreferencesManager.getNightMode(context))
    }

    fun getThemeStyle(context: Context): AppThemeStyle =
        AppThemeStyle.fromId(UserPreferencesManager.getThemeStyleId(context))

    /** 在 Activity 的 onActivityPreCreated / setContentView 之前叠加全局主题风格 */
    fun applyPaletteOverlay(activity: Activity) {
        val style = getThemeStyle(activity)
        if (style.overlayResId != 0) {
            activity.theme.applyStyle(style.overlayResId, true)
        }
    }

    fun setThemeStyle(activity: Activity, style: AppThemeStyle) {
        if (getThemeStyle(activity) == style) return
        UserPreferencesManager.setThemeStyleId(activity, style.id)
        activity.recreate()
    }

    /** 解析当前主题属性颜色（用于 Kotlin 代码动态设色，随 1/2/3/4 实时联动） */
    @ColorInt
    fun resolveColor(context: Context, @AttrRes attrRes: Int, @ColorInt fallback: Int = Color.TRANSPARENT): Int {
        val tv = TypedValue()
        return if (context.theme.resolveAttribute(attrRes, tv, true)) {
            if (tv.resourceId != 0) context.getColor(tv.resourceId) else tv.data
        } else {
            fallback
        }
    }

    fun isDarkMode(context: Context): Boolean {
        val mode = getNightMode(context)
        return if (mode == AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM) {
            (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        } else {
            mode == AppCompatDelegate.MODE_NIGHT_YES
        }
    }

    fun getNightMode(context: Context): Int = UserPreferencesManager.getNightMode(context)

    fun toggleDarkMode(context: Context): Boolean {
        val currentDark = isDarkMode(context)
        val newMode = if (currentDark) AppCompatDelegate.MODE_NIGHT_NO else AppCompatDelegate.MODE_NIGHT_YES
        UserPreferencesManager.setNightMode(context, newMode)
        AppCompatDelegate.setDefaultNightMode(newMode)
        return !currentDark
    }
}
