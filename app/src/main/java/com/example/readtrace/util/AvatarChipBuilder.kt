package com.example.readtrace.util

import android.content.Context
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.readtrace.R
import com.example.readtrace.model.CuratorAccount

/**
 * 复古像素头像选择卡片构建器 (AvatarChipBuilder)
 *
 * 档案定制页与云端账号页共用的头像选择流实现，统一展示 16×16 锐利像素头像。
 */
object AvatarChipBuilder {

    private const val CARD_WIDTH_DP = 64
    private const val CARD_HEIGHT_DP = 76
    private const val AVATAR_SIZE_DP = 36
    private const val CARD_PADDING_DP = 8
    private const val CARD_SPACING_DP = 8
    private const val NAME_TOP_MARGIN_DP = 5

    fun setup(
        context: Context,
        container: LinearLayout,
        selectedKey: String,
        onSelected: (String) -> Unit,
    ) {
        container.removeAllViews()
        val density = context.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        CuratorAccount.PRESET_AVATARS.forEachIndexed { index, avatar ->
            val isSelected = avatar.key == selectedKey
            val itemView = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                val pad = dp(CARD_PADDING_DP)
                setPadding(pad, pad, pad, pad)
                layoutParams = LinearLayout.LayoutParams(dp(CARD_WIDTH_DP), dp(CARD_HEIGHT_DP)).apply {
                    if (index > 0) marginStart = dp(CARD_SPACING_DP)
                }
                isClickable = true
                isFocusable = true
                setBackgroundResource(
                    if (isSelected) R.drawable.bg_avatar_chip_selected else R.drawable.bg_avatar_chip_normal,
                )
                setOnClickListener { onSelected(avatar.key) }
            }

            val avatarPx = dp(AVATAR_SIZE_DP)
            val ivAvatar = ImageView(context).apply {
                contentDescription = avatar.name
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageBitmap(
                    PixelAvatarHelper.createBitmap(
                        context = context,
                        rawKeyOrGlyph = avatar.key,
                        sizePx = avatarPx.coerceAtLeast(64),
                        cornerRadiusPx = (dp(9).toFloat() / avatarPx) * avatarPx.coerceAtLeast(64),
                    ),
                )
                layoutParams = LinearLayout.LayoutParams(avatarPx, avatarPx)
            }
            val tvName = TextView(context).apply {
                text = avatar.name
                textSize = 10.5f
                maxLines = 1
                setTextColor(
                    ThemeHelper.resolveColor(context, if (isSelected) R.attr.rtAccentText else R.attr.rtMuted),
                )
                gravity = Gravity.CENTER
                setPadding(0, dp(NAME_TOP_MARGIN_DP), 0, 0)
            }
            itemView.addView(ivAvatar)
            itemView.addView(tvName)
            container.addView(itemView)
        }
    }
}
