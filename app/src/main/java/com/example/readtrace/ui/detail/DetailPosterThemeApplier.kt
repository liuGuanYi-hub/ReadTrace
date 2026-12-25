package com.example.readtrace.ui.detail

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.WindowInsetsControllerCompat
import com.example.readtrace.R
import com.example.readtrace.util.PaletteExtractorHelper
import com.example.readtrace.widget.MindprintRadarView

/**
 * 作品详情页「动态海报主题着色与按钮样式」辅助（自 BookDetailActivity 抽出）。
 */
internal object DetailPosterThemeApplier {

    private fun dpToPx(activity: Activity, value: Int): Int =
        (value * activity.resources.displayMetrics.density).toInt()

    fun applyPosterTheme(
        activity: Activity,
        theme: PaletteExtractorHelper.DetailPosterTheme,
        accentTextColor: Int,
        radarColors: MindprintRadarView.RadarPosterColors,
        onUpdateFavoriteTint: (ImageView?) -> Unit,
        onSyncChromeStyles: () -> Unit,
    ) {
        val root = activity.findViewById<View>(R.id.detailRoot)
        root?.background = PaletteExtractorHelper.createPosterBackground(theme)

        val controller = WindowInsetsControllerCompat(activity.window, activity.window.decorView)
        controller.isAppearanceLightStatusBars = theme.isLightCanvas
        controller.isAppearanceLightNavigationBars = theme.isLightCanvas

        fun tintTagged(view: View) {
            when (view.tag) {
                "poster_ink" -> (view as? TextView)?.setTextColor(theme.inkPrimary)
                "poster_muted" -> (view as? TextView)?.setTextColor(theme.inkSecondary)
                "poster_tertiary" -> (view as? TextView)?.setTextColor(theme.inkTertiary)
                "poster_accent_text" -> (view as? TextView)?.setTextColor(accentTextColor)
                "poster_divider" -> view.setBackgroundColor(theme.dividerColor)
            }
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) tintTagged(view.getChildAt(i))
            }
        }
        root?.let { tintTagged(it) }

        val iconTint = ColorStateList.valueOf(theme.inkPrimary)
        activity.findViewById<ImageView>(R.id.detailBackButton)?.imageTintList = iconTint
        activity.findViewById<ImageView>(R.id.detailMoreButton)?.imageTintList = iconTint
        onUpdateFavoriteTint(activity.findViewById(R.id.btnToggleFavorite))

        activity.findViewById<TextView>(R.id.detailMediaBadge)?.apply {
            setTextColor(theme.inkPrimary)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(activity, 999).toFloat()
                setColor(Color.TRANSPARENT)
                setStroke(dpToPx(activity, 1), theme.chipStrokeColor)
            }
        }

        activity.findViewById<TextView>(R.id.detailRemoteRatingAdopt)?.apply {
            setTextColor(theme.inkPrimary)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(activity, 10).toFloat()
                setColor(theme.chipFillColor)
                setStroke(dpToPx(activity, 1), theme.dividerColor)
            }
        }

        applyActionButtonStyles(activity, theme)
        onSyncChromeStyles()

        activity.findViewById<MindprintRadarView>(R.id.detailMindprintRadar)
            ?.applyPosterColors(radarColors)
    }

    fun applyActionButtonStyles(
        activity: Activity,
        theme: PaletteExtractorHelper.DetailPosterTheme,
    ) {
        val readBtn = activity.findViewById<TextView>(R.id.detailRead3DButton) ?: return
        val quoteBtn = activity.findViewById<TextView>(R.id.detailQuotePosterButton) ?: return
        val isBook = readBtn.visibility != View.VISIBLE

        readBtn.setTextColor(theme.primaryButtonText)
        readBtn.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(activity, 999).toFloat()
            setColor(theme.primaryButtonBg)
        }

        if (isBook) {
            quoteBtn.setTextColor(theme.primaryButtonText)
            quoteBtn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(activity, 999).toFloat()
                setColor(theme.primaryButtonBg)
            }
        } else {
            quoteBtn.setTextColor(theme.inkPrimary)
            quoteBtn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(activity, 999).toFloat()
                setColor(Color.TRANSPARENT)
                setStroke(dpToPx(activity, 1), theme.chipStrokeColor)
            }
        }
    }
}
