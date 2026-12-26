package com.example.readtrace

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookMindprint
import com.example.readtrace.model.MediaType
import com.example.readtrace.ui.bottomsheet.WorkPickerBottomSheet
import com.example.readtrace.ui.common.runOnIo
import com.example.readtrace.util.CoverImageHelper
import com.example.readtrace.util.FloatingBack
import com.example.readtrace.util.GyroscopeParallaxHelper
import com.example.readtrace.util.HapticFeedbackEngine
import com.example.readtrace.util.MotionTokens
import com.example.readtrace.util.PaletteExtractorHelper
import com.example.readtrace.util.SpatialAudioEngine
import com.example.readtrace.util.ThemeHelper
import com.example.readtrace.util.ViewAnimationHelper
import com.example.readtrace.widget.GameCartridgePosterView
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import kotlin.math.min

class GameCartridgePosterActivity : AppCompatActivity() {

    private lateinit var rootView: View
    private lateinit var cartridgeAmbientBg: ImageView
    private lateinit var cartridgeStageWrapper: FrameLayout
    private lateinit var cartridgeStage: FrameLayout
    private lateinit var databaseHelper: BookDatabaseHelper
    private lateinit var gameCartridgePosterView: GameCartridgePosterView
    private lateinit var layoutCartridgeThemeChips: LinearLayout
    private lateinit var tvCartridgeHint: TextView
    private lateinit var cartridgeCompactBar: View
    private lateinit var btnOpenControlPanel: View
    private lateinit var btnCloseControlPanel: View
    private lateinit var controlPanelScrim: View
    private lateinit var cartridgeControlPanel: View
    private lateinit var layoutFaceSwitch: LinearLayout
    private lateinit var btnFaceFront: TextView
    private lateinit var btnFaceBack: TextView
    private lateinit var layoutExportMode: LinearLayout
    private lateinit var btnExportSingle: TextView
    private lateinit var btnExportDual: TextView

    private val prefs by lazy { getSharedPreferences("cartridge_cover_offset", MODE_PRIVATE) }

    private var gameId: Long = -1
    private var currentGame: Book? = null
    private var currentMindprint: BookMindprint? = null
    private var studioAccentColor: Int = Color.parseColor("#3B5578")
    private var exportDualSide: Boolean = true
    private var exportInProgress: Boolean = false
    private var isControlPanelOpen: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContentView(R.layout.activity_game_cartridge_poster)

        rootView = findViewById(R.id.cartridgePosterRoot)
        ViewCompat.setOnApplyWindowInsetsListener(rootView) { view, insets ->
            val systemBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        databaseHelper = BookDatabaseHelper.getInstance(this)
        gameId = intent.getLongExtra(EXTRA_GAME_ID, -1)

        initViews()
        restoreSavedTheme()
        applyStudioBackground(studioAccentColor)
        loadData()
        buildThemeSwatches()
        updateFaceSwitchUi(gameCartridgePosterView.isShowingBack)
        updateExportModeUi()
        setupDynamicStageSizing()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isControlPanelOpen) {
                    setControlPanelOpen(false, animate = true)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        val gyroscopeHelper = GyroscopeParallaxHelper(this)
        // 统一绑定到整个舞台容器，卡带本体与反光完全同步
        gyroscopeHelper.bind3DParallax(cartridgeStage, maxRotation = 9f, maxTranslation = 8f)
        gyroscopeHelper.setOnTiltChangedListener { pitch, roll ->
            gameCartridgePosterView.updateTilt(pitch, roll)
        }
        gyroscopeHelper.bindLifecycle(lifecycle)
    }

    private fun initViews() {
        cartridgeAmbientBg = findViewById(R.id.cartridgeAmbientBg)
        cartridgeStageWrapper = findViewById(R.id.cartridgeStageWrapper)
        cartridgeStage = findViewById(R.id.cartridgeStage)
        gameCartridgePosterView = findViewById(R.id.gameCartridgePosterView)
        layoutCartridgeThemeChips = findViewById(R.id.layoutCartridgeThemeChips)
        tvCartridgeHint = findViewById(R.id.tvCartridgeHint)
        cartridgeCompactBar = findViewById(R.id.cartridgeCompactBar)
        btnOpenControlPanel = findViewById(R.id.btnOpenControlPanel)
        btnCloseControlPanel = findViewById(R.id.btnCloseControlPanel)
        controlPanelScrim = findViewById(R.id.controlPanelScrim)
        cartridgeControlPanel = findViewById(R.id.cartridgeControlPanel)
        layoutFaceSwitch = findViewById(R.id.layoutFaceSwitch)
        btnFaceFront = findViewById(R.id.btnFaceFront)
        btnFaceBack = findViewById(R.id.btnFaceBack)
        layoutExportMode = findViewById(R.id.layoutExportMode)
        btnExportSingle = findViewById(R.id.btnExportSingle)
        btnExportDual = findViewById(R.id.btnExportDual)

        layoutFaceSwitch.background = pillBg(Color.argb(150, 17, 21, 30), Color.argb(58, 255, 255, 255))
        layoutExportMode.background = pillBg(Color.argb(28, 255, 255, 255), Color.argb(38, 255, 255, 255))
        cartridgeControlPanel.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            val r = dpToPx(24f).toFloat()
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            setColor(Color.parseColor("#F012161F"))
            setStroke(dpToPx(0.8f), Color.argb(46, 255, 255, 255))
        }

        FloatingBack.install(this)

        val btnSwitchGame = findViewById<View>(R.id.btnSwitchGame)
        btnSwitchGame.setOnClickListener { showGamePickerDialog() }
        findViewById<View>(R.id.btnShareCartridgeImage).setOnClickListener { exportAndShareCartridge() }
        findViewById<View>(R.id.btnSaveCartridgeAlbum).setOnClickListener { saveCartridgeToAlbum() }

        btnFaceFront.setOnClickListener { gameCartridgePosterView.setShowingBack(false, animate = true) }
        btnFaceBack.setOnClickListener { gameCartridgePosterView.setShowingBack(true, animate = true) }

        btnOpenControlPanel.setOnClickListener { setControlPanelOpen(true, animate = true) }
        btnCloseControlPanel.setOnClickListener { setControlPanelOpen(false, animate = true) }
        controlPanelScrim.setOnClickListener { setControlPanelOpen(false, animate = true) }

        btnExportSingle.setOnClickListener {
            exportDualSide = false
            prefs.edit().putBoolean(KEY_EXPORT_DUAL, false).apply()
            updateExportModeUi()
        }
        btnExportDual.setOnClickListener {
            exportDualSide = true
            prefs.edit().putBoolean(KEY_EXPORT_DUAL, true).apply()
            updateExportModeUi()
        }
        exportDualSide = prefs.getBoolean(KEY_EXPORT_DUAL, true)

        gameCartridgePosterView.onCartridgeSnapListener = {
            HapticFeedbackEngine.cartridgeSnap(this)
            SpatialAudioEngine.playCartridgeSnap()
        }
        gameCartridgePosterView.onFaceChangedListener = { showingBack ->
            updateFaceSwitchUi(showingBack)
        }
        gameCartridgePosterView.onCoverOffsetChanged = { focalX, focalY ->
            currentGame?.let { g ->
                prefs.edit().putString("focal_${g.id}", "$focalX,$focalY").apply()
            }
        }

        listOf(
            btnSwitchGame,
            btnFaceFront,
            btnFaceBack,
            btnOpenControlPanel,
            btnCloseControlPanel,
            btnExportSingle,
            btnExportDual,
            findViewById(R.id.btnShareCartridgeImage),
            findViewById(R.id.btnSaveCartridgeAlbum),
        ).forEach { ViewAnimationHelper.attachSpringTouch(it) }
    }

    /** 铺满可用宽高，让卡带像一张全面屏壁纸一样呼吸在屏幕里（内部自动夹紧至 [MIN_WALLPAPER_ASPECT..CARTRIDGE_ASPECT]） */
    private fun setupDynamicStageSizing() {
        cartridgeStageWrapper.doOnLayout { wrapper ->
            val availW = (wrapper.width - wrapper.paddingLeft - wrapper.paddingRight).toFloat()
            val availH = (wrapper.height - wrapper.paddingTop - wrapper.paddingBottom).toFloat()
            if (availW <= 0f || availH <= 0f) return@doOnLayout

            val lp = cartridgeStage.layoutParams
            val targetW = availW.toInt()
            val targetH = availH.toInt()
            if (lp.width != targetW || lp.height != targetH) {
                lp.width = targetW
                lp.height = targetH
                cartridgeStage.layoutParams = lp
            }
        }
    }

    /** 展开 / 收起底部材质与导出抽屉，并联动舞台缩放让出预览空间 */
    private fun setControlPanelOpen(open: Boolean, animate: Boolean) {
        if (open == isControlPanelOpen && animate) return
        isControlPanelOpen = open

        val panelShift = if (cartridgeControlPanel.height > 0) {
            cartridgeControlPanel.height.toFloat()
        } else {
            dpToPx(240f).toFloat()
        }
        val stageShiftUp = -dpToPx(94f).toFloat()

        if (!animate) {
            cartridgeControlPanel.visibility = if (open) View.VISIBLE else View.GONE
            cartridgeControlPanel.translationY = if (open) 0f else panelShift
            cartridgeControlPanel.alpha = if (open) 1f else 0f
            controlPanelScrim.visibility = if (open) View.VISIBLE else View.GONE
            controlPanelScrim.alpha = if (open) 1f else 0f
            cartridgeCompactBar.visibility = if (open) View.GONE else View.VISIBLE
            cartridgeStageWrapper.scaleX = if (open) 0.72f else 1f
            cartridgeStageWrapper.scaleY = if (open) 0.72f else 1f
            cartridgeStageWrapper.translationY = if (open) stageShiftUp else 0f
            return
        }

        if (open) {
            controlPanelScrim.visibility = View.VISIBLE
            cartridgeControlPanel.visibility = View.VISIBLE
            cartridgeControlPanel.alpha = 0f
            cartridgeControlPanel.translationY = panelShift
            cartridgeControlPanel.post {
                val actualShift = cartridgeControlPanel.height.toFloat().coerceAtLeast(dpToPx(200f).toFloat())
                cartridgeControlPanel.translationY = actualShift
                cartridgeControlPanel.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .setDuration(MotionTokens.Duration.EMPHASIS)
                    .setInterpolator(MotionTokens.Easing.ENTER)
                    .start()
            }
            controlPanelScrim.animate()
                .alpha(1f)
                .setDuration(MotionTokens.Duration.STANDARD)
                .start()
            cartridgeCompactBar.animate()
                .alpha(0f)
                .setDuration(MotionTokens.Duration.QUICK)
                .withEndAction { if (isControlPanelOpen) cartridgeCompactBar.visibility = View.GONE }
                .start()
            cartridgeStageWrapper.animate()
                .scaleX(0.72f)
                .scaleY(0.72f)
                .translationY(stageShiftUp)
                .setDuration(MotionTokens.Duration.EMPHASIS)
                .setInterpolator(MotionTokens.Easing.ENTER)
                .start()
        } else {
            val actualShift = cartridgeControlPanel.height.toFloat().coerceAtLeast(panelShift)
            cartridgeControlPanel.animate()
                .translationY(actualShift)
                .alpha(0f)
                .setDuration(MotionTokens.Duration.STANDARD)
                .setInterpolator(MotionTokens.Easing.EXIT)
                .withEndAction { if (!isControlPanelOpen) cartridgeControlPanel.visibility = View.GONE }
                .start()
            controlPanelScrim.animate()
                .alpha(0f)
                .setDuration(MotionTokens.Duration.STANDARD)
                .withEndAction { if (!isControlPanelOpen) controlPanelScrim.visibility = View.GONE }
                .start()
            cartridgeCompactBar.visibility = View.VISIBLE
            cartridgeCompactBar.alpha = 0f
            cartridgeCompactBar.animate()
                .alpha(1f)
                .setDuration(MotionTokens.Duration.STANDARD)
                .start()
            cartridgeStageWrapper.animate()
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .setDuration(MotionTokens.Duration.EMPHASIS)
                .setInterpolator(MotionTokens.Easing.ENTER)
                .start()
        }
    }

    private fun restoreSavedTheme() {
        val savedName = prefs.getString(KEY_THEME, null)
        val matched = GameCartridgePosterView.CartridgeTheme.values().firstOrNull { it.name == savedName }
        if (matched != null) {
            gameCartridgePosterView.setTheme(matched)
        }
    }

    private fun showGamePickerDialog() {
        val games = databaseHelper.getBooks().filter { it.mediaType == MediaType.GAME }
        if (games.isEmpty()) {
            Toast.makeText(this, "藏库中暂无已录入的游戏作品", Toast.LENGTH_SHORT).show()
            return
        }

        WorkPickerBottomSheet.show(
            fragmentManager = supportFragmentManager,
            title = "选择要生成卡带的游戏",
            works = games,
            selectedWorkId = gameId,
            onSelected = { selected ->
                if (selected.id != gameId) {
                    gameId = selected.id
                    HapticFeedbackEngine.cartridgeSnap(this)
                    SpatialAudioEngine.playCartridgeSnap()
                    gameCartridgePosterView.setShowingBack(false, animate = false)
                    loadData()
                    Toast.makeText(this, "已切换为《${selected.title}》", Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    private fun loadData() {
        if (gameId <= 0) {
            val fallbackGame = databaseHelper.getBooks().firstOrNull { it.mediaType == MediaType.GAME }
            if (fallbackGame != null) {
                gameId = fallbackGame.id
            } else {
                Toast.makeText(this, "未找到游戏数据，请先在藏库添加游戏", Toast.LENGTH_SHORT).show()
                finish()
                return
            }
        }

        val loadedGame = databaseHelper.getBook(gameId)
        if (loadedGame == null) {
            Toast.makeText(this, "游戏数据未找到", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        currentGame = loadedGame
        currentMindprint = databaseHelper.getMindprint(gameId)

        val savedFocal = prefs.getString("focal_${loadedGame.id}", null)
            ?.split(",")
            ?.mapNotNull { it.toFloatOrNull() }
        val hasSaved = savedFocal != null && savedFocal.size >= 2

        gameCartridgePosterView.setData(
            game = loadedGame,
            mindprint = currentMindprint,
            theme = gameCartridgePosterView.getTheme(),
            hasSavedFocal = hasSaved,
        )
        if (savedFocal != null && savedFocal.size >= 2) {
            gameCartridgePosterView.coverFocalX = savedFocal[0]
            gameCartridgePosterView.coverFocalY = savedFocal[1]
        }

        // 从游戏封面提取代表色，并铺设超低采样柔焦封面底图，消除边缘空带
        val coverPath = loadedGame.coverUrl
        val requestedId = loadedGame.id
        if (!coverPath.isNullOrBlank()) {
            CoverImageHelper.loadCoverBitmap(this, coverPath, 48, 72) { bmp ->
                if (isFinishing || isDestroyed || currentGame?.id != requestedId) return@loadCoverBitmap
                if (bmp != null && !bmp.isRecycled) {
                    val soft = Bitmap.createScaledBitmap(bmp, 18, 28, true)
                    cartridgeAmbientBg.setImageBitmap(soft)
                } else {
                    cartridgeAmbientBg.setImageDrawable(null)
                }
            }
        } else {
            cartridgeAmbientBg.setImageDrawable(null)
        }
        val cached = PaletteExtractorHelper.getCachedPosterTheme(coverPath)
        if (cached != null) {
            studioAccentColor = cached.accentBadgeBg
            applyStudioBackground(studioAccentColor)
        } else {
            PaletteExtractorHelper.extractPosterThemeAsync(this, coverPath) { posterTheme ->
                if (isFinishing || isDestroyed || currentGame?.id != requestedId) return@extractPosterThemeAsync
                studioAccentColor = posterTheme.accentBadgeBg
                applyStudioBackground(studioAccentColor)
            }
        }
    }

    private fun applyStudioBackground(accent: Int) {
        val baseTop = ColorUtils.blendARGB(Color.parseColor("#11141B"), accent, 0.16f)
        val baseBottom = ColorUtils.blendARGB(Color.parseColor("#0A0C11"), accent, 0.08f)
        val spotCenter = ColorUtils.blendARGB(Color.parseColor("#2A3140"), accent, 0.34f)

        val base = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(baseTop, baseBottom))
        val spot = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            setGradientCenter(0.5f, 0.46f)
            gradientRadius = resources.displayMetrics.widthPixels * 0.85f
            colors = intArrayOf(
                ColorUtils.setAlphaComponent(spotCenter, 136),
                Color.TRANSPARENT,
            )
        }
        rootView.background = LayerDrawable(arrayOf(base, spot))
    }

    private fun updateFaceSwitchUi(showingBack: Boolean) {
        val activeBg = pillBg(Color.argb(64, 255, 255, 255), Color.argb(78, 255, 255, 255))
        btnFaceFront.background = if (!showingBack) activeBg else null
        btnFaceBack.background = if (showingBack) activeBg else null
        btnFaceFront.setTextColor(if (!showingBack) Color.WHITE else Color.parseColor("#9AA6B8"))
        btnFaceBack.setTextColor(if (showingBack) Color.WHITE else Color.parseColor("#9AA6B8"))

        tvCartridgeHint.text = if (!showingBack) {
            "轻点翻面 · 拖动封面调整构图 · 双击复位"
        } else {
            "轻点翻回正面 · 六维心智档案"
        }
    }

    private fun updateExportModeUi() {
        val activeBg = pillBg(Color.argb(56, 255, 255, 255), Color.argb(72, 255, 255, 255))
        btnExportSingle.background = if (!exportDualSide) activeBg else null
        btnExportDual.background = if (exportDualSide) activeBg else null
        btnExportSingle.setTextColor(if (!exportDualSide) Color.WHITE else Color.parseColor("#8E99AB"))
        btnExportDual.setTextColor(if (exportDualSide) Color.WHITE else Color.parseColor("#8E99AB"))
    }

    private fun buildThemeSwatches() {
        layoutCartridgeThemeChips.removeAllViews()
        val accent = ThemeHelper.resolveColor(this, R.attr.rtAccent, Color.parseColor("#C9A050"))
        val selectedTheme = gameCartridgePosterView.getTheme()

        GameCartridgePosterView.CartridgeTheme.values().forEach { theme ->
            val isSelected = theme == selectedTheme

            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dpToPx(4f), dpToPx(2f), dpToPx(4f), dpToPx(2f))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            // 外层选中环
            val ring = FrameLayout(this).apply {
                val sizeW = dpToPx(58f)
                val sizeH = dpToPx(42f)
                layoutParams = LinearLayout.LayoutParams(sizeW, sizeH)
                setPadding(dpToPx(3f), dpToPx(3f), dpToPx(3f), dpToPx(3f))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dpToPx(11f).toFloat()
                    setColor(if (isSelected) ColorUtils.setAlphaComponent(accent, 42) else Color.TRANSPARENT)
                    setStroke(
                        dpToPx(if (isSelected) 1.6f else 0.8f),
                        if (isSelected) accent else Color.argb(46, 255, 255, 255),
                    )
                }
            }

            // 微缩实体卡带色块
            val miniShell = FrameLayout(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                )
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(theme.shellColors[0], theme.swatchCenterColor, theme.shellColors[2]),
                ).apply {
                    cornerRadius = dpToPx(8f).toFloat()
                }
            }

            val miniPlate = View(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    dpToPx(30f),
                    dpToPx(13f),
                    Gravity.CENTER,
                ).apply {
                    bottomMargin = dpToPx(2f)
                }
                background = GradientDrawable().apply {
                    cornerRadius = dpToPx(2.5f).toFloat()
                    setColor(theme.frontPlateColor)
                    setStroke(dpToPx(0.8f), ColorUtils.setAlphaComponent(theme.frontAccentColor, 175))
                }
            }

            val miniPins = View(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    dpToPx(28f),
                    dpToPx(3.5f),
                    Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
                ).apply {
                    bottomMargin = dpToPx(2.5f)
                }
                background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    theme.pinColors,
                ).apply {
                    cornerRadius = dpToPx(1.5f).toFloat()
                }
            }

            miniShell.addView(miniPlate)
            miniShell.addView(miniPins)
            ring.addView(miniShell)

            val label = TextView(this).apply {
                text = theme.displayName
                textSize = 11.5f
                setTextColor(if (isSelected) Color.WHITE else Color.parseColor("#9BA6B8"))
                typeface = if (isSelected) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = dpToPx(5f)
                }
            }

            container.addView(ring)
            container.addView(label)
            container.setOnClickListener {
                if (gameCartridgePosterView.getTheme() != theme) {
                    gameCartridgePosterView.setTheme(theme)
                    prefs.edit().putString(KEY_THEME, theme.name).apply()
                    HapticFeedbackEngine.cartridgeSnap(this)
                    SpatialAudioEngine.playCartridgeSnap()
                    buildThemeSwatches()
                }
            }
            ViewAnimationHelper.attachSpringTouch(container)
            layoutCartridgeThemeChips.addView(container)
        }
    }

    private fun exportAndShareCartridge() {
        if (exportInProgress) return
        exportInProgress = true
        val title = currentGame?.title.orEmpty()
        val dual = exportDualSide
        val accent = studioAccentColor
        val snapshot = gameCartridgePosterView.captureExportSnapshot()

        Toast.makeText(this, if (dual) "正在生成双面典藏卡带..." else "正在生成卡带海报...", Toast.LENGTH_SHORT).show()
        runOnIo(
            work = {
                runCatching {
                    val bitmap = GameCartridgePosterView.renderExportBitmap(snapshot, dualSide = dual, studioAccentColor = accent)
                    try {
                        val cacheFile = File(cacheDir, "readtrace_cartridge_${System.currentTimeMillis()}.png")
                        FileOutputStream(cacheFile).use { out ->
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                        }
                        cacheFile
                    } finally {
                        if (!bitmap.isRecycled) bitmap.recycle()
                    }
                }
            },
            then = { result ->
                exportInProgress = false
                result.onSuccess { cacheFile ->
                    val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", cacheFile)
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "image/png"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, "《阅痕》游戏卡带")
                        putExtra(Intent.EXTRA_TEXT, "《$title》典藏卡带 · 阅痕 ReadTrace")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(shareIntent, "分享卡带"))
                }.onFailure {
                    Toast.makeText(this, "导出分享失败: ${it.message}", Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    private fun saveCartridgeToAlbum() {
        if (exportInProgress) return
        exportInProgress = true
        val dual = exportDualSide
        val accent = studioAccentColor
        val snapshot = gameCartridgePosterView.captureExportSnapshot()

        Toast.makeText(this, if (dual) "正在保存双面典藏卡带..." else "正在保存卡带海报...", Toast.LENGTH_SHORT).show()
        runOnIo(
            work = {
                runCatching {
                    val bitmap = GameCartridgePosterView.renderExportBitmap(snapshot, dualSide = dual, studioAccentColor = accent)
                    try {
                        val filename = "ReadTrace_Cartridge_${System.currentTimeMillis()}.png"
                        var fos: OutputStream? = null
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            val resolver = contentResolver
                            val contentValues = ContentValues().apply {
                                put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
                                put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/ReadTrace")
                            }
                            val imageUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
                            if (imageUri != null) {
                                fos = resolver.openOutputStream(imageUri)
                            }
                        } else {
                            val imagesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES).toString() + "/ReadTrace"
                            val file = File(imagesDir)
                            if (!file.exists()) file.mkdirs()
                            fos = FileOutputStream(File(imagesDir, filename))
                        }
                        fos?.use {
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                        } ?: error("无法打开相册写入流")
                    } finally {
                        if (!bitmap.isRecycled) bitmap.recycle()
                    }
                }
            },
            then = { result ->
                exportInProgress = false
                result.onSuccess {
                    val label = if (dual) "双面典藏卡带" else "卡带海报"
                    Toast.makeText(this, "已保存$label 至相册 (Pictures/ReadTrace)", Toast.LENGTH_LONG).show()
                }.onFailure {
                    Toast.makeText(this, "保存相册失败: ${it.message}", Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    private fun pillBg(fillColor: Int, strokeColor: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(999f).toFloat()
            setColor(fillColor)
            setStroke(dpToPx(0.8f), strokeColor)
        }

    private fun dpToPx(dp: Float): Int = (dp * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        const val EXTRA_GAME_ID = "extra_game_id"
        private const val KEY_THEME = "selected_cartridge_theme"
        private const val KEY_EXPORT_DUAL = "export_dual_side"

        fun createIntent(context: Context, gameId: Long): Intent {
            return Intent(context, GameCartridgePosterActivity::class.java).apply {
                putExtra(EXTRA_GAME_ID, gameId)
            }
        }
    }
}
