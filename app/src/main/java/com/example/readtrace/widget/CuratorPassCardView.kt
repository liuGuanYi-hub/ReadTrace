package com.example.readtrace.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.readtrace.R
import com.example.readtrace.auth.CuratorAvatarManager
import com.example.readtrace.model.AuthStatus
import com.example.readtrace.model.CuratorAccount
import com.example.readtrace.model.CuratorCardTheme
import com.example.readtrace.util.AppThemeStyle
import com.example.readtrace.util.PixelAvatarHelper
import com.example.readtrace.util.ThemeHelper
import com.example.readtrace.util.ViewAnimationHelper

/**
 * 3D 全息先锋策展人通行证卡片 (Curator Holographic Pass)
 * 具备四色主题渐变着色、防伪编号、星系雷达徽记与极光光泽
 */
class CuratorPassCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(1.2f)
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(0.8f)
    }
    private val cardBounds = RectF()
    private val glowPath = Path()
    private var cardCornerRadius = dpToPx(18f)

    /**
     * onDraw 热路径缓存：解析后的主题色、圆角几何与背景渐变。
     * 同时监听 [AppThemeStyle] 与日/夜间模式切换，确保大主题变更时个人档案卡同步变身。
     */
    private var cachedTheme: CuratorCardTheme? = null
    private var cachedAppStyle: AppThemeStyle? = null
    private var cachedNightMode: Boolean? = null
    private var cachedGradient: LinearGradient? = null
    private var cachedGradientWidth = 0
    private var cachedGradientHeight = 0
    private var cachedStartColor = Color.BLACK
    private var cachedEndColor = Color.BLACK
    private var cachedAccentColor = Color.BLACK
    private var cachedStrokeColor = STROKE_LIGHT

    /** 顶部高光微弧线用的两个上圆角矩形，改为复用以免每帧新建 */
    private val arcRightRect = RectF()
    private val arcLeftRect = RectF()

    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun resolveDimenAttr(attrRes: Int, fallbackDp: Float): Float {
        val tv = android.util.TypedValue()
        return if (context.theme.resolveAttribute(attrRes, tv, true)) {
            tv.getDimension(resources.displayMetrics).coerceAtLeast(0f)
        } else {
            dpToPx(fallbackDp)
        }
    }

    /** 默认「羊皮和纸」卡面跟随全局大主题日/夜语义色；其余显式卡面保持自身配色但同步大主题圆角与描边 */
    private fun useLightPalette(theme: CuratorCardTheme): Boolean =
        theme == CuratorCardTheme.PARCHMENT_WOOD && !isNightMode()

    private fun refreshThemeCache() {
        val theme = currentAccount.cardTheme
        val appStyle = ThemeHelper.getThemeStyle(context)
        val isNight = isNightMode()
        if (theme != cachedTheme || appStyle != cachedAppStyle || isNight != cachedNightMode) {
            cachedTheme = theme
            cachedAppStyle = appStyle
            cachedNightMode = isNight
            cardCornerRadius = resolveDimenAttr(R.attr.rtCardFeaturedRadius, 18f)
            strokePaint.strokeWidth = resolveDimenAttr(R.attr.rtCardStrokeWidth, 1.0f).coerceAtLeast(dpToPx(0.7f))

            if (theme == CuratorCardTheme.PARCHMENT_WOOD) {
                val fallbackStart = if (isNight) NIGHT_PARCHMENT_START else 0xFFFFFFFF.toInt()
                val fallbackEnd = if (isNight) NIGHT_PARCHMENT_END else 0xFFF7F4ED.toInt()
                val fallbackAccent = if (isNight) NIGHT_PARCHMENT_ACCENT else 0xFF2C2A27.toInt()
                cachedStartColor = ThemeHelper.resolveColor(context, R.attr.rtCardPaperFeaturedStart, fallbackStart)
                cachedEndColor = ThemeHelper.resolveColor(context, R.attr.rtCardPaperFeaturedEnd, fallbackEnd)
                cachedAccentColor = ThemeHelper.resolveColor(context, R.attr.rtAccentText, fallbackAccent)
                cachedStrokeColor = ThemeHelper.resolveColor(
                    context,
                    R.attr.rtGlassStroke,
                    if (isNight) STROKE_LIGHT else STROKE_DARK,
                )
            } else {
                cachedStartColor = Color.parseColor(theme.surfaceGradientStart)
                cachedEndColor = Color.parseColor(theme.surfaceGradientEnd)
                cachedAccentColor = Color.parseColor(theme.accentColorHex)
                cachedStrokeColor = STROKE_LIGHT
            }
            cachedGradient = null
        }
        if (cachedGradient == null || cachedGradientWidth != width || cachedGradientHeight != height) {
            cachedGradientWidth = width
            cachedGradientHeight = height
            cachedGradient = LinearGradient(
                0f, 0f, width.toFloat(), height.toFloat(),
                cachedStartColor, cachedEndColor, Shader.TileMode.CLAMP,
            )
        }
    }

    private val tvHeader: TextView
    private val avatarContainer: FrameLayout
    private val tvAvatar: TextView
    private val ivAvatar: ImageView
    private val vAvatarRing: View
    private val tvNickname: TextView
    private val tvTitle: TextView
    private val tvBindingBadge: TextView
    private val tvPassId: TextView
    private val tvBio: TextView
    private val tvSyncStatus: TextView
    private val tvJoinedDate: TextView
    /** 票头分隔线：顶栏文字与主体之间的横线，随主题明暗反色 */
    private val headerDivider: View

    private var currentAccount: CuratorAccount = CuratorAccount()
    private var currentAuthStatus: AuthStatus = AuthStatus.GUEST

    init {
        setWillNotDraw(false)
        ViewAnimationHelper.attachSpringTouch(this)

        // 内部布局构建：顶部收窄，让票头文字贴近卡面上边线，形成上边线+分隔线的票据头布局
        val contentLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpToPx(18f).toInt(), dpToPx(10f).toInt(), dpToPx(18f).toInt(), dpToPx(18f).toInt())
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }

        // 顶栏：通行证标题 + 防伪编号
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tvHeader = TextView(context).apply {
            text = "READTRACE · 个人档案"
            textSize = 10f
            letterSpacing = 0.14f
            setTextColor(0x80FFFFFF.toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        tvPassId = TextView(context).apply {
            text = "#RT-8848-2026"
            textSize = 10.5f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(0xC0FFFFFF.toInt())
        }
        headerRow.addView(tvHeader)
        headerRow.addView(tvPassId)
        contentLayout.addView(headerRow)

        // 票头下分隔线：与顶栏文字组成「上边线 / 文字 / 分隔线」的票据头布局
        headerDivider = View(context).apply {
            val mTop = dpToPx(7f).toInt()
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dpToPx(1f).toInt()).apply {
                topMargin = mTop
            }
        }
        contentLayout.addView(headerDivider)

        // 中间主体：头像 + 昵称 + 阶位徽徽
        val middleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val topMargin = dpToPx(12f).toInt()
            setPadding(0, topMargin, 0, 0)
        }
        val avatarSize = dpToPx(52f).toInt()
        avatarContainer = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(avatarSize, avatarSize).apply {
                marginEnd = dpToPx(14f).toInt()
            }
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, outline: android.graphics.Outline) {
                    outline.setOval(0, 0, v.width, v.height)
                }
            }
            clipToOutline = true
        }
        tvAvatar = TextView(context).apply {
            text = "阅"
            textSize = 22f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            gravity = Gravity.CENTER
            setBackgroundColor(0x1AFFFFFF.toInt())
        }
        // 头像圆角背景
        val avatarBg = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(0x20FFFFFF.toInt())
            setStroke(dpToPx(1f).toInt(), 0x40FFFFFF.toInt())
        }
        tvAvatar.background = avatarBg
        ivAvatar = ImageView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = "个人头像"
            visibility = GONE
        }
        vAvatarRing = View(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            isClickable = false
            isFocusable = false
        }
        avatarContainer.addView(tvAvatar)
        avatarContainer.addView(ivAvatar)
        avatarContainer.addView(vAvatarRing)

        val infoCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        tvNickname = TextView(context).apply {
            text = "本地访客"
            textSize = 18f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }
        tvTitle = TextView(context).apply {
            text = "未绑定账号"
            textSize = 11.5f
            setTextColor(0xE0C9A050.toInt())
            val mTop = dpToPx(3f).toInt()
            setPadding(0, mTop, 0, 0)
        }
        tvBindingBadge = TextView(context).apply {
            text = ""
            textSize = 9.5f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(0x99FFFFFF.toInt())
            letterSpacing = 0.06f
            val mTop = dpToPx(2f).toInt()
            setPadding(0, mTop, 0, 0)
            visibility = GONE
        }
        infoCol.addView(tvNickname)
        infoCol.addView(tvTitle)
        infoCol.addView(tvBindingBadge)
        middleRow.addView(avatarContainer)
        middleRow.addView(infoCol)
        contentLayout.addView(middleRow)

        // 策展签名座右铭
        tvBio = TextView(context).apply {
            text = "仅保存在本机，未绑定账号"
            textSize = 12f
            setTextColor(0xB0FFFFFF.toInt())
            maxLines = 2
            val mTop = dpToPx(12f).toInt()
            setPadding(0, mTop, 0, 0)
        }
        contentLayout.addView(tvBio)

        // 底部栏：同步状态 + 加入日期
        val footerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val mTop = dpToPx(14f).toInt()
            setPadding(0, mTop, 0, 0)
        }
        tvSyncStatus = TextView(context).apply {
            text = "○ 仅本地保存"
            textSize = 10.5f
            setTextColor(0x80FFFFFF.toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        tvJoinedDate = TextView(context).apply {
            text = "SINCE 2026.09"
            textSize = 10f
            letterSpacing = 0.1f
            setTextColor(0x70FFFFFF.toInt())
        }
        footerRow.addView(tvSyncStatus)
        footerRow.addView(tvJoinedDate)
        contentLayout.addView(footerRow)

        addView(contentLayout)
    }

    fun bind(account: CuratorAccount, status: AuthStatus) {
        currentAccount = account
        currentAuthStatus = status
        applyTextPalette(account.cardTheme)

        val avatarBitmap = CuratorAvatarManager.loadAvatarBitmap(context)
        if (avatarBitmap != null) {
            ivAvatar.setImageBitmap(avatarBitmap)
            ivAvatar.visibility = VISIBLE
            tvAvatar.visibility = GONE
        } else {
            val sizePx = dpToPx(52f).toInt().coerceAtLeast(96)
            val cornerPx = if (account.cardTheme == CuratorCardTheme.PARCHMENT_WOOD) {
                val r = resolveDimenAttr(R.attr.rtCoverRadius, 26f)
                if (r >= dpToPx(12f)) sizePx / 2f else (r / dpToPx(52f)) * sizePx
            } else {
                sizePx / 2f
            }
            ivAvatar.setImageDrawable(
                PixelAvatarHelper.createRoundedDrawable(
                    context = context,
                    rawKeyOrGlyph = account.avatarKey,
                    fallbackSeed = account.nickname,
                    sizePx = sizePx,
                    cornerRadiusPx = cornerPx,
                ),
            )
            ivAvatar.visibility = VISIBLE
            tvAvatar.visibility = GONE
        }
        tvNickname.text = account.nickname

        // 绑定徽章只在第三方登录时出现，手写入驻时保持卡面干净
        val badge = account.bindingBadge()
        tvBindingBadge.visibility = if (badge.isBlank()) GONE else VISIBLE
        tvBindingBadge.text = badge
        tvTitle.text = if (status == AuthStatus.AUTHENTICATED) account.curatorTitle else "未绑定账号"
        tvPassId.text = "#${account.userId}"
        tvBio.text = account.bio
        tvJoinedDate.text = "SINCE ${account.joinedDate.replace("-", ".")}"

        tvSyncStatus.text = when (status) {
            AuthStatus.AUTHENTICATED -> "● 已同步"
            AuthStatus.SYNCING -> "● 正在同步..."
            AuthStatus.GUEST -> "○ 仅本地保存"
        }
        val light = useLightPalette(account.cardTheme)
        val syncColor = when (status) {
            AuthStatus.AUTHENTICATED -> Color.parseColor(if (light) "#2E6A5E" else "#63B3A3")
            AuthStatus.SYNCING -> Color.parseColor(if (light) "#8C5B34" else "#D4B074")
            AuthStatus.GUEST -> Color.parseColor(if (light) "#6B6860" else "#9C978E")
        }
        tvSyncStatus.setTextColor(syncColor)

        invalidate()
    }

    /**
     * 默认卡面跟随当前大主题语义色（文字、分隔线、头像圈同步联动）；
     * 其余显式深色定制卡面保持浅色文字观感。
     */
    private fun applyTextPalette(theme: CuratorCardTheme) {
        if (theme == CuratorCardTheme.PARCHMENT_WOOD) {
            val isNight = isNightMode()
            val inkColor = ThemeHelper.resolveColor(context, R.attr.rtInk, if (isNight) 0xFFF5F3EE.toInt() else 0xFF1A1917.toInt())
            val mutedColor = ThemeHelper.resolveColor(context, R.attr.rtMuted, if (isNight) 0xFF9C978E.toInt() else 0xFF6B6860.toInt())
            val accentText = ThemeHelper.resolveColor(context, R.attr.rtAccentText, if (isNight) 0xFFDFBF88.toInt() else 0xFF2C2A27.toInt())
            val accentTint = ThemeHelper.resolveColor(context, R.attr.rtAccentTintBg, if (isNight) 0x24FFFFFF else 0x14000000)
            val dividerColor = ThemeHelper.resolveColor(context, R.attr.rtDivider, if (isNight) 0x1FFFFFFF else 0x181E1D1B)
            val strokeColor = ThemeHelper.resolveColor(context, R.attr.rtGlassStroke, if (isNight) 0x38FFFFFF else 0x381E1D1B)
            val avatarCorner = resolveDimenAttr(R.attr.rtCoverRadius, 26f)
            val isCircular = avatarCorner >= dpToPx(12f)

            tvHeader.setTextColor(mutedColor)
            tvPassId.setTextColor(mutedColor)
            headerDivider.background = android.graphics.drawable.ColorDrawable(dividerColor)
            tvNickname.setTextColor(inkColor)
            tvTitle.setTextColor(accentText)
            tvBindingBadge.setTextColor(mutedColor)
            tvBio.setTextColor(mutedColor)
            tvJoinedDate.setTextColor(mutedColor)
            tvAvatar.setTextColor(accentText)

            val shapeRadius = if (isCircular) dpToPx(26f) else avatarCorner
            avatarContainer.outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, outline: android.graphics.Outline) {
                    if (isCircular) outline.setOval(0, 0, v.width, v.height)
                    else outline.setRoundRect(0, 0, v.width, v.height, shapeRadius)
                }
            }
            avatarContainer.clipToOutline = true

            tvAvatar.background = android.graphics.drawable.GradientDrawable().apply {
                if (isCircular) shape = android.graphics.drawable.GradientDrawable.OVAL
                else cornerRadius = shapeRadius
                setColor(accentTint)
                setStroke(dpToPx(0.9f).toInt(), strokeColor)
            }
            vAvatarRing.background = android.graphics.drawable.GradientDrawable().apply {
                if (isCircular) shape = android.graphics.drawable.GradientDrawable.OVAL
                else cornerRadius = shapeRadius
                setColor(Color.TRANSPARENT)
                setStroke(dpToPx(0.9f).toInt(), strokeColor)
            }
            return
        }

        val light = useLightPalette(theme)
        tvHeader.setTextColor(Color.parseColor(if (light) "#8A8478" else "#80FFFFFF"))
        tvPassId.setTextColor(Color.parseColor(if (light) "#6B6860" else "#B8FFFFFF"))
        headerDivider.background = android.graphics.drawable.ColorDrawable(
            Color.parseColor(if (light) "#181E1D1B" else "#1FFFFFFF"),
        )
        tvNickname.setTextColor(if (light) 0xFF1A1917.toInt() else 0xFFF5F3EE.toInt())
        tvTitle.setTextColor(Color.parseColor(if (light) "#7A542F" else "#DFBF88"))
        tvBindingBadge.setTextColor(Color.parseColor(if (light) "#6B6860" else "#9C978E"))
        tvBio.setTextColor(Color.parseColor(if (light) "#545049" else "#B5B0A6"))
        tvJoinedDate.setTextColor(Color.parseColor(if (light) "#8A8478" else "#8A8478"))
        tvAvatar.setTextColor(Color.parseColor(if (light) "#6E4B2B" else "#EFE6D5"))
        tvAvatar.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(Color.parseColor(if (light) "#148C5B34" else "#1FFFFFFF"))
            setStroke(dpToPx(0.9f).toInt(), Color.parseColor(if (light) "#388C5B34" else "#2EFFFFFF"))
        }
        vAvatarRing.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(Color.TRANSPARENT)
            setStroke(dpToPx(0.9f).toInt(), Color.parseColor(if (light) "#388C5B34" else "#38FFFFFF"))
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cardBounds.set(dpToPx(2f), dpToPx(2f), w - dpToPx(2f), h - dpToPx(2f))
    }

    override fun onDraw(canvas: Canvas) {
        refreshThemeCache()
        val r = cardCornerRadius.coerceAtMost(minOf(cardBounds.width(), cardBounds.height()) * 0.5f)

        // 绘制卡面背景线性渐变（随当前大主题实时变身）
        cardPaint.shader = cachedGradient
        canvas.drawRoundRect(cardBounds, r, r, cardPaint)

        // 绘制边框（同步大主题描边粗细与颜色）
        strokePaint.color = cachedStrokeColor
        canvas.drawRoundRect(cardBounds, r, r, strokePaint)

        // 绘制顶部高光微弧线：直角主题（0dp）直接绘制平直顶光条，避免零半径 addArc 退化
        glowPaint.color = cachedAccentColor
        glowPaint.alpha = 120
        val hlLeft = cardBounds.left + dpToPx(1f)
        val hlTop = cardBounds.top + dpToPx(1f)
        val hlRight = cardBounds.right - dpToPx(1f)
        glowPath.rewind()
        if (r < 1f) {
            glowPath.moveTo(hlLeft, hlTop)
            glowPath.lineTo(hlRight, hlTop)
        } else {
            arcRightRect.set(hlRight - 2 * r, hlTop, hlRight, hlTop + 2 * r)
            arcLeftRect.set(hlLeft, hlTop, hlLeft + 2 * r, hlTop + 2 * r)
            glowPath.moveTo(hlLeft + r, hlTop)
            glowPath.lineTo(hlRight - r, hlTop)
            glowPath.addArc(arcRightRect, -90f, 90f)
            glowPath.addArc(arcLeftRect, 180f, 90f)
        }
        canvas.drawPath(glowPath, glowPaint)

        super.onDraw(canvas)
    }

    private fun dpToPx(dp: Float): Float {
        return dp * resources.displayMetrics.density
    }

    companion object {
        // T2.9：onDraw 热路径描边色常量化（不再每帧 parseColor）
        private val STROKE_DARK = 0x1C1E1D1B.toInt()
        private val STROKE_LIGHT = 0x1FFFFFFF.toInt()
        private val NIGHT_PARCHMENT_START = 0xFF23211E.toInt()
        private val NIGHT_PARCHMENT_END = 0xFF171513.toInt()
        private val NIGHT_PARCHMENT_ACCENT = 0xFFD4B074.toInt()
    }
}
