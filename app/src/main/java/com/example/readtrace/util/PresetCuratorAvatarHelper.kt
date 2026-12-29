package com.example.readtrace.util

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import com.example.readtrace.R
import com.example.readtrace.auth.CuratorAvatarManager

/**
 * 内置策展人 / 测试用户专属圆形插画头像映射器。
 *
 * 展示优先级：
 * 1. 用户本人发布的展厅 / 留言（isOwnEntry = true）：优先使用自定义上传照片，否则回退用户选择的复古像素头像；
 * 2. 内置种子或远端 CMS 展厅 / 留言（isOwnEntry = false）：优先使用本映射器中的专属圆形插画头像，
 *    未收录的未知昵称自动回退至 [PixelAvatarHelper] 像素头像。
 */
object PresetCuratorAvatarHelper {

    private val AUTHOR_NAME_TO_DRAWABLE: Map<String, Int> = mapOf(
        "林间" to R.drawable.avatar_curator_linjian,
        "林栖阁主" to R.drawable.avatar_curator_linjian,
        "墨白" to R.drawable.avatar_curator_mobai,
        "墨白书童" to R.drawable.avatar_curator_mobai,
        "秋水" to R.drawable.avatar_curator_qiushui,
        "秋水寻光" to R.drawable.avatar_curator_qiushui,
        "阿海" to R.drawable.avatar_curator_ahai,
        "沧海一粟" to R.drawable.avatar_curator_ahai,
        "阿川" to R.drawable.avatar_curator_achuan,
        "晚风" to R.drawable.avatar_curator_wanfeng,
        "夜航灯塔" to R.drawable.avatar_curator_yehang,
    )

    internal val ALL_PRESET_DRAWABLES: Set<Int> = AUTHOR_NAME_TO_DRAWABLE.values.toSet()

    @DrawableRes
    fun resolveDrawableRes(authorName: String?): Int? {
        val key = authorName?.trim().orEmpty()
        if (key.isEmpty()) return null
        return AUTHOR_NAME_TO_DRAWABLE[key]
    }

    fun loadDrawable(context: Context, authorName: String?): Drawable? {
        val resId = resolveDrawableRes(authorName) ?: return null
        return ContextCompat.getDrawable(context, resId)
    }

    /**
     * 统一解析社区展厅与留言的圆形头像 Drawable。
     */
    fun resolveCommunityAvatarDrawable(
        context: Context,
        isOwnEntry: Boolean,
        rawKeyOrGlyph: String?,
        authorName: String,
        pixelSizeDp: Int,
    ): Drawable {
        if (isOwnEntry) {
            val ownAvatar = CuratorAvatarManager.loadAvatarBitmap(context)
            if (ownAvatar != null) {
                return BitmapDrawable(
                    context.resources,
                    CuratorAvatarManager.createCircularBitmap(ownAvatar),
                )
            }
            return PixelAvatarHelper.createCircularDrawable(
                context = context,
                rawKeyOrGlyph = rawKeyOrGlyph,
                fallbackSeed = authorName,
                sizeDp = pixelSizeDp,
            )
        }
        return loadDrawable(context, authorName)
            ?: PixelAvatarHelper.createCircularDrawable(
                context = context,
                rawKeyOrGlyph = rawKeyOrGlyph,
                fallbackSeed = authorName,
                sizeDp = pixelSizeDp,
            )
    }
}
