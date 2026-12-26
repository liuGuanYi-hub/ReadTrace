package com.example.readtrace

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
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
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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
import com.example.readtrace.util.SpatialAudioEngine
import com.example.readtrace.util.ThemeHelper
import com.example.readtrace.util.ViewAnimationHelper
import com.example.readtrace.widget.MovieTicketPosterView
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/**
 * 复古电影票根（全面屏壁纸级沉浸展台 + 默认收起的主题/导出抽屉）。
 */
class MovieTicketPosterActivity : AppCompatActivity() {

    private lateinit var databaseHelper: BookDatabaseHelper
    private lateinit var ticketAmbientBg: ImageView
    private lateinit var ticketStageWrapper: FrameLayout
    private lateinit var ticketStage: FrameLayout
    private lateinit var movieTicketPosterView: MovieTicketPosterView
    private lateinit var layoutTicketThemeChips: LinearLayout
    private lateinit var btnToggleTicketTear: TextView
    private lateinit var ticketCompactBar: View
    private lateinit var ticketScrim: View
    private lateinit var ticketControlPanel: View

    private var movieId: Long = -1
    private var currentMovie: Book? = null
    private var currentMindprint: BookMindprint? = null
    private var isPanelOpen: Boolean = false
    private var exportInProgress: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContentView(R.layout.activity_movie_ticket_poster)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.ticketPosterRoot)) { view, insets ->
            val systemBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        databaseHelper = BookDatabaseHelper.getInstance(this)
        movieId = intent.getLongExtra(EXTRA_MOVIE_ID, -1)

        initViews()
        loadData()
        buildThemeChips()

        val gyroscopeHelper = GyroscopeParallaxHelper(this)
        gyroscopeHelper.bind3DParallax(ticketStage, maxRotation = 8f, maxTranslation = 8f)
        gyroscopeHelper.bindLifecycle(lifecycle)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isPanelOpen) {
                    setControlPanelOpen(false)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    private fun initViews() {
        ticketAmbientBg = findViewById(R.id.ticketAmbientBg)
        ticketStageWrapper = findViewById(R.id.ticketStageWrapper)
        ticketStage = findViewById(R.id.ticketStage)
        movieTicketPosterView = findViewById(R.id.movieTicketPosterView)
        layoutTicketThemeChips = findViewById(R.id.layoutTicketThemeChips)
        btnToggleTicketTear = findViewById(R.id.btnToggleTicketTear)
        ticketCompactBar = findViewById(R.id.ticketCompactBar)
        ticketScrim = findViewById(R.id.ticketScrim)
        ticketControlPanel = findViewById(R.id.ticketControlPanel)

        ticketControlPanel.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            val r = dpToPx(24f).toFloat()
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            setColor(Color.parseColor("#F2141318"))
            setStroke(dpToPx(0.8f), Color.argb(46, 255, 255, 255))
        }

        FloatingBack.install(this)

        val btnSwitchMovie = findViewById<View>(R.id.btnSwitchMovie)
        val btnOpenPanel = findViewById<View>(R.id.btnOpenTicketPanel)
        val btnClosePanel = findViewById<View>(R.id.btnCloseTicketPanel)
        val btnShare = findViewById<View>(R.id.btnShareTicketImage)
        val btnSave = findViewById<View>(R.id.btnSaveTicketAlbum)

        btnSwitchMovie.setOnClickListener { showMoviePickerDialog() }
        btnOpenPanel.setOnClickListener { setControlPanelOpen(true) }
        btnClosePanel.setOnClickListener { setControlPanelOpen(false) }
        ticketScrim.setOnClickListener { setControlPanelOpen(false) }
        btnShare.setOnClickListener { exportAndShareTicket() }
        btnSave.setOnClickListener { saveTicketToAlbum() }

        btnToggleTicketTear.setOnClickListener {
            movieTicketPosterView.toggleTear(animate = true)
        }

        movieTicketPosterView.onTicketTearListener = { isTorn, _, _ ->
            if (isTorn) {
                HapticFeedbackEngine.ticketTearRipped(this)
                SpatialAudioEngine.playTicketTear()
                btnToggleTicketTear.text = "复原票根"
            } else {
                HapticFeedbackEngine.cartridgeSnap(this)
                SpatialAudioEngine.playCartridgeSnap()
                btnToggleTicketTear.text = "模拟撕票"
            }
        }

        listOf(btnSwitchMovie, btnOpenPanel, btnClosePanel, btnShare, btnSave, btnToggleTicketTear)
            .forEach { ViewAnimationHelper.attachSpringTouch(it) }
    }

    private fun setControlPanelOpen(open: Boolean) {
        if (open == isPanelOpen) return
        isPanelOpen = open
        val stageShiftUp = -dpToPx(86f).toFloat()

        if (open) {
            ticketScrim.visibility = View.VISIBLE
            ticketControlPanel.visibility = View.VISIBLE
            ticketControlPanel.alpha = 0f
            ticketControlPanel.post {
                val shift = ticketControlPanel.height.toFloat().coerceAtLeast(dpToPx(180f).toFloat())
                ticketControlPanel.translationY = shift
                ticketControlPanel.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .setDuration(MotionTokens.Duration.EMPHASIS)
                    .setInterpolator(MotionTokens.Easing.ENTER)
                    .start()
            }
            ticketScrim.animate().alpha(1f).setDuration(MotionTokens.Duration.STANDARD).start()
            ticketCompactBar.animate()
                .alpha(0f)
                .setDuration(MotionTokens.Duration.QUICK)
                .withEndAction { if (isPanelOpen) ticketCompactBar.visibility = View.GONE }
                .start()
            ticketStageWrapper.animate()
                .scaleX(0.74f)
                .scaleY(0.74f)
                .translationY(stageShiftUp)
                .setDuration(MotionTokens.Duration.EMPHASIS)
                .setInterpolator(MotionTokens.Easing.ENTER)
                .start()
        } else {
            val shift = ticketControlPanel.height.toFloat().coerceAtLeast(dpToPx(180f).toFloat())
            ticketControlPanel.animate()
                .translationY(shift)
                .alpha(0f)
                .setDuration(MotionTokens.Duration.STANDARD)
                .setInterpolator(MotionTokens.Easing.EXIT)
                .withEndAction { if (!isPanelOpen) ticketControlPanel.visibility = View.GONE }
                .start()
            ticketScrim.animate()
                .alpha(0f)
                .setDuration(MotionTokens.Duration.STANDARD)
                .withEndAction { if (!isPanelOpen) ticketScrim.visibility = View.GONE }
                .start()
            ticketCompactBar.visibility = View.VISIBLE
            ticketCompactBar.alpha = 0f
            ticketCompactBar.animate().alpha(1f).setDuration(MotionTokens.Duration.STANDARD).start()
            ticketStageWrapper.animate()
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .setDuration(MotionTokens.Duration.EMPHASIS)
                .setInterpolator(MotionTokens.Easing.ENTER)
                .start()
        }
    }

    private fun showMoviePickerDialog() {
        val movies = databaseHelper.getBooks().filter { it.mediaType == MediaType.MOVIE }
        if (movies.isEmpty()) {
            Toast.makeText(this, "藏库中暂无已录入的电影作品", Toast.LENGTH_SHORT).show()
            return
        }

        WorkPickerBottomSheet.show(
            fragmentManager = supportFragmentManager,
            title = "选择要生成票根的电影",
            works = movies,
            selectedWorkId = movieId,
            onSelected = { selected ->
                if (selected.id != movieId) {
                    movieId = selected.id
                    HapticFeedbackEngine.ticketTearRipped(this)
                    SpatialAudioEngine.playCartridgeSnap()
                    loadData()
                }
            },
        )
    }

    private fun loadData() {
        if (movieId <= 0) {
            val fallbackMovie = databaseHelper.getBooks().firstOrNull { it.mediaType == MediaType.MOVIE }
            if (fallbackMovie != null) {
                movieId = fallbackMovie.id
            } else {
                Toast.makeText(this, "未找到电影数据，请先在藏库添加影视", Toast.LENGTH_SHORT).show()
                finish()
                return
            }
        }

        val loaded = databaseHelper.getBook(movieId)
        if (loaded == null) {
            Toast.makeText(this, "电影数据未找到", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        currentMovie = loaded
        currentMindprint = databaseHelper.getMindprint(movieId)
        movieTicketPosterView.setData(loaded, currentMindprint, movieTicketPosterView.getTheme())

        val requestedId = loaded.id
        if (!loaded.coverUrl.isNullOrBlank()) {
            CoverImageHelper.loadCoverBitmap(this, loaded.coverUrl, 48, 72) { bmp ->
                if (isFinishing || isDestroyed || currentMovie?.id != requestedId) return@loadCoverBitmap
                if (bmp != null && !bmp.isRecycled) {
                    ticketAmbientBg.setImageBitmap(Bitmap.createScaledBitmap(bmp, 18, 28, true))
                } else {
                    ticketAmbientBg.setImageDrawable(null)
                }
            }
        } else {
            ticketAmbientBg.setImageDrawable(null)
        }
    }

    private fun buildThemeChips() {
        layoutTicketThemeChips.removeAllViews()
        val onAccent = ThemeHelper.resolveColor(this, R.attr.rtOnAccent)
        MovieTicketPosterView.TicketTheme.values().forEach { theme ->
            val isSelected = theme == movieTicketPosterView.getTheme()
            val chip = TextView(this).apply {
                text = theme.displayName
                textSize = 12.5f
                gravity = Gravity.CENTER
                setPadding(dpToPx(8f), dpToPx(9f), dpToPx(8f), dpToPx(9f))
                setBackgroundResource(if (isSelected) R.drawable.bg_solid_chip_selected else R.drawable.bg_dark_chip)
                setTextColor(if (isSelected) onAccent else Color.parseColor("#D1D1D6"))
                typeface = if (isSelected) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = if (theme != MovieTicketPosterView.TicketTheme.values().last()) dpToPx(8f) else 0
                }
                setOnClickListener {
                    movieTicketPosterView.setTheme(theme)
                    buildThemeChips()
                }
            }
            ViewAnimationHelper.attachSpringTouch(chip)
            layoutTicketThemeChips.addView(chip)
        }
    }

    private fun exportAndShareTicket() {
        if (exportInProgress) return
        exportInProgress = true
        val title = currentMovie?.title.orEmpty()
        val snapshot = movieTicketPosterView.captureExportSnapshot()
        Toast.makeText(this, "正在生成 1080P 复古电影票根...", Toast.LENGTH_SHORT).show()
        runOnIo(
            work = {
                runCatching {
                    val bitmap = MovieTicketPosterView.renderExportBitmap(snapshot)
                    try {
                        val cacheFile = File(cacheDir, "readtrace_ticket_${System.currentTimeMillis()}.png")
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
                        putExtra(Intent.EXTRA_SUBJECT, "《阅痕》复古电影票根")
                        putExtra(Intent.EXTRA_TEXT, "《$title》电影票根 · 阅痕")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(shareIntent, "分享电影票根"))
                }.onFailure {
                    Toast.makeText(this, "导出分享失败: ${it.message}", Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    private fun saveTicketToAlbum() {
        if (exportInProgress) return
        exportInProgress = true
        val snapshot = movieTicketPosterView.captureExportSnapshot()
        Toast.makeText(this, "正在保存复古电影票根...", Toast.LENGTH_SHORT).show()
        runOnIo(
            work = {
                runCatching {
                    val bitmap = MovieTicketPosterView.renderExportBitmap(snapshot)
                    try {
                        val filename = "ReadTrace_Ticket_${System.currentTimeMillis()}.png"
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
                    Toast.makeText(this, "已成功保存电影票根至相册 (Pictures/ReadTrace)", Toast.LENGTH_LONG).show()
                }.onFailure {
                    Toast.makeText(this, "保存相册失败: ${it.message}", Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    private fun dpToPx(dp: Float): Int = (dp * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        const val EXTRA_MOVIE_ID = "extra_movie_id"

        fun createIntent(context: Context, movieId: Long): Intent {
            return Intent(context, MovieTicketPosterActivity::class.java).apply {
                putExtra(EXTRA_MOVIE_ID, movieId)
            }
        }
    }
}
