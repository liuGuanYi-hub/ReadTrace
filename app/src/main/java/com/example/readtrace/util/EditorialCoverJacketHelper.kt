package com.example.readtrace.util

import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.readtrace.model.Book
import java.util.Locale

/**
 * 画刊风封面书衣单一真源组件（统一展厅详情、广场三联、顶部精选叠放卡与 2.5D 展台）。
 */
object EditorialCoverJacketHelper {

    data class JacketPalette(val gradientColors: IntArray, val inkColor: Int)

    private val dayPalettes = listOf(
        JacketPalette(intArrayOf(0xFFEAE3D5.toInt(), 0xFFD9CBB4.toInt()), 0xFF3E3529.toInt()),
        JacketPalette(intArrayOf(0xFFE0E6E0.toInt(), 0xFFC8D3C8.toInt()), 0xFF28362B.toInt()),
        JacketPalette(intArrayOf(0xFFE5DFDA.toInt(), 0xFFD1C5BC.toInt()), 0xFF3B3028.toInt()),
        JacketPalette(intArrayOf(0xFFDDE3EA.toInt(), 0xFFC5CFDC.toInt()), 0xFF253240.toInt()),
    )

    private val nightPalettes = listOf(
        JacketPalette(intArrayOf(0xFF332D24.toInt(), 0xFF211C16.toInt()), 0xFFE6D6BA.toInt()),
        JacketPalette(intArrayOf(0xFF24312C.toInt(), 0xFF17201C.toInt()), 0xFFCDE0D5.toInt()),
        JacketPalette(intArrayOf(0xFF2F2826.toInt(), 0xFF1D1817.toInt()), 0xFFE2CFC7.toInt()),
        JacketPalette(intArrayOf(0xFF232B34.toInt(), 0xFF151A20.toInt()), 0xFFCBD8E6.toInt()),
    )

    private val showcaseDarkPalettes = listOf(
        JacketPalette(intArrayOf(0xFF3A3226.toInt(), 0xFF1D1812.toInt()), 0xFFEAD9BC.toInt()),
        JacketPalette(intArrayOf(0xFF23342D.toInt(), 0xFF121C18.toInt()), 0xFFCDE3D6.toInt()),
        JacketPalette(intArrayOf(0xFF332928.toInt(), 0xFF191313.toInt()), 0xFFE6D1CA.toInt()),
        JacketPalette(intArrayOf(0xFF242E3A.toInt(), 0xFF121820.toInt()), 0xFFCCDBE9.toInt()),
    )

    fun paletteFor(index: Int, isDark: Boolean): JacketPalette {
        val list = if (isDark) nightPalettes else dayPalettes
        return list[Math.floorMod(index, list.size)]
    }

    fun showcaseDarkPaletteFor(index: Int): JacketPalette =
        showcaseDarkPalettes[Math.floorMod(index, showcaseDarkPalettes.size)]

    fun makeJacketBackground(
        palette: JacketPalette,
        isDark: Boolean,
        cornerRadiusPx: Float,
        strokeWidthPx: Int = 1,
    ): GradientDrawable = GradientDrawable(GradientDrawable.Orientation.TL_BR, palette.gradientColors).apply {
        cornerRadius = cornerRadiusPx
        if (strokeWidthPx > 0) {
            setStroke(strokeWidthPx, if (isDark) 0x24FFFFFF else 0x1A1E1D1B)
        }
    }

    fun makeIndexBadgeBackground(isDark: Boolean, cornerRadiusPx: Float): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = cornerRadiusPx
            setColor(Color.argb(if (isDark) 172 else 148, 22, 20, 18))
        }

    fun applyRoundedClip(view: View, cornerRadiusPx: Float) {
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, cornerRadiusPx)
            }
        }
        view.clipToOutline = true
    }

    fun buildCoverFrame(
        context: Context,
        book: Book,
        index: Int,
        isDark: Boolean,
        resolvedCoverUrl: String?,
        widthPx: Int,
        heightPx: Int,
        cornerDp: Float = 9f,
        showIndexBadge: Boolean = true,
    ): FrameLayout {
        val density = context.resources.displayMetrics.density
        fun dp(v: Float): Int = (v * density).toInt()
        val cornerPx = dp(cornerDp).toFloat()
        val palette = paletteFor(index, isDark)

        val frame = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(widthPx, heightPx)
            elevation = dp(1.5f).toFloat()
            applyRoundedClip(this, cornerPx)
        }

        val placeholder = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            background = makeJacketBackground(palette, isDark, cornerPx, dp(0.6f).coerceAtLeast(1))
        }
        placeholder.addView(
            TextView(context).apply {
                text = book.title
                textSize = if (showIndexBadge) 11.2f else 9.5f
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                setTextColor(palette.inkColor)
                gravity = Gravity.CENTER
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
            },
        )
        placeholder.addView(
            View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(if (showIndexBadge) 14f else 10f), dp(1f)).apply {
                    topMargin = dp(5f)
                    bottomMargin = dp(4f)
                }
                setBackgroundColor(palette.inkColor)
                alpha = 0.45f
            },
        )
        placeholder.addView(
            TextView(context).apply {
                text = book.author?.takeIf { it.isNotBlank() } ?: "精选"
                textSize = if (showIndexBadge) 9f else 7.8f
                setTextColor(palette.inkColor)
                alpha = 0.72f
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
        )

        val coverImg = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        if (!resolvedCoverUrl.isNullOrBlank()) {
            CoverImageHelper.loadCover(coverImg, resolvedCoverUrl, placeholderView = placeholder)
        }

        frame.addView(placeholder)
        frame.addView(coverImg)

        if (showIndexBadge) {
            frame.addView(
                TextView(context).apply {
                    text = String.format(Locale.US, "%02d", index + 1)
                    textSize = 9f
                    setTextColor(Color.WHITE)
                    letterSpacing = 0.06f
                    setPadding(dp(4.5f), dp(1f), dp(4.5f), dp(1f))
                    background = makeIndexBadgeBackground(isDark, dp(4.5f).toFloat())
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP or Gravity.START,
                    ).apply { setMargins(dp(5f), dp(5f), 0, 0) }
                },
            )
        }
        return frame
    }
}
