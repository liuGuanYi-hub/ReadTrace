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
 * 全局四套视觉主题风格：
 * 1. 柔雾蓝（默认，iOS 灰白/OLED 纯黑）
 * 2. 宣纸苔绿（旧版书卷风）
 * 3. 素纸墨炭（独立书店风，实心炭墨主按钮 + 朱砂点缀）
 * 4. 雾瓷靛蓝（低饱和普鲁士靛蓝）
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
) {
    MIST_BLUE(
        id = 1,
        shortName = "柔雾蓝",
        displayName = "1 · 柔雾蓝",
        overlayResId = 0,
        previewDayBg = Color.parseColor("#F2F2F7"),
        previewDayAccent = Color.parseColor("#007AFF"),
        previewNightBg = Color.parseColor("#000000"),
        previewNightAccent = Color.parseColor("#0A84FF"),
    ),
    MOSS(
        id = 2,
        shortName = "苔绿",
        displayName = "2 · 宣纸苔绿",
        overlayResId = R.style.ThemeOverlay_ReadTrace_Moss,
        previewDayBg = Color.parseColor("#F5F2EB"),
        previewDayAccent = Color.parseColor("#3A6348"),
        previewNightBg = Color.parseColor("#121412"),
        previewNightAccent = Color.parseColor("#5E9E71"),
    ),
    INK_PAPER(
        id = 3,
        shortName = "墨炭",
        displayName = "3 · 素纸墨炭",
        overlayResId = R.style.ThemeOverlay_ReadTrace_InkPaper,
        previewDayBg = Color.parseColor("#F4F2EC"),
        previewDayAccent = Color.parseColor("#1E1D1B"),
        previewNightBg = Color.parseColor("#0E0D0C"),
        previewNightAccent = Color.parseColor("#EAE5DC"),
    ),
    PRUSSIAN(
        id = 4,
        shortName = "靛蓝",
        displayName = "4 · 雾瓷靛蓝",
        overlayResId = R.style.ThemeOverlay_ReadTrace_Prussian,
        previewDayBg = Color.parseColor("#F1F2F4"),
        previewDayAccent = Color.parseColor("#2B4469"),
        previewNightBg = Color.parseColor("#0D1117"),
        previewNightAccent = Color.parseColor("#6C95C9"),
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
