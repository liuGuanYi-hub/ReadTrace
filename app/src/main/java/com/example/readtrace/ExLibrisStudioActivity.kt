package com.example.readtrace

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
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
import com.example.readtrace.ui.bottomsheet.WorkPickerBottomSheet
import com.example.readtrace.util.CoverImageHelper
import com.example.readtrace.util.FloatingBack
import com.example.readtrace.util.GyroscopeParallaxHelper
import com.example.readtrace.util.HapticFeedbackEngine
import com.example.readtrace.util.MotionTokens
import com.example.readtrace.util.SonicHapticMatrix
import com.example.readtrace.util.ThemeHelper
import com.example.readtrace.util.ViewAnimationHelper
import com.example.readtrace.widget.ExLibrisStampView
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

/**
 * 典藏藏书票工坊（全面屏壁纸级沉浸展台 + 默认收起的版画/金句编辑抽屉）。
 */
class ExLibrisStudioActivity : AppCompatActivity() {

    private lateinit var databaseHelper: BookDatabaseHelper
    private lateinit var exLibrisAmbientBg: ImageView
    private lateinit var exLibrisStageWrapper: FrameLayout
    private lateinit var exLibrisStage: FrameLayout
    private lateinit var exLibrisStampView: ExLibrisStampView
    private lateinit var etCustomQuote: EditText
    private lateinit var exLibrisCompactBar: View
    private lateinit var exLibrisScrim: View
    private lateinit var exLibrisControlPanel: View

    private val exportExecutor = Executors.newSingleThreadExecutor()
    private var currentBook: Book? = null
    private var isPanelOpen: Boolean = false
    private var exportInProgress: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContentView(R.layout.activity_ex_libris_studio)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.studioRoot)) { view, insets ->
            val systemBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        databaseHelper = BookDatabaseHelper.getInstance(this)
        initViews()
        setupGyroscope()
        loadBookData()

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

    override fun onDestroy() {
        exportExecutor.shutdown()
        super.onDestroy()
    }

    private fun setupGyroscope() {
        val gyro = GyroscopeParallaxHelper(this)
        gyro.bind3DParallax(exLibrisStage, maxRotation = 7f, maxTranslation = 6f)
        gyro.bindLifecycle(lifecycle)
    }

    private fun initViews() {
        exLibrisAmbientBg = findViewById(R.id.exLibrisAmbientBg)
        exLibrisStageWrapper = findViewById(R.id.exLibrisStageWrapper)
        exLibrisStage = findViewById(R.id.exLibrisStage)
        exLibrisStampView = findViewById(R.id.exLibrisStampView)
        etCustomQuote = findViewById(R.id.etCustomQuote)
        exLibrisCompactBar = findViewById(R.id.exLibrisCompactBar)
        exLibrisScrim = findViewById(R.id.exLibrisScrim)
        exLibrisControlPanel = findViewById(R.id.exLibrisControlPanel)

        exLibrisControlPanel.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            val r = dpToPx(24f).toFloat()
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            setColor(Color.parseColor("#F212161F"))
            setStroke(dpToPx(0.8f), Color.argb(46, 255, 255, 255))
        }

        FloatingBack.install(this)

        val btnSwitch = findViewById<View>(R.id.btnSwitchExLibrisBook)
        btnSwitch.setOnClickListener {
            val allBooks = databaseHelper.getBooks()
            if (allBooks.isEmpty()) {
                Toast.makeText(this, "书库中暂无藏书数据", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            WorkPickerBottomSheet.show(
                fragmentManager = supportFragmentManager,
                title = "选择要定制藏书票的作品",
                works = allBooks,
                selectedWorkId = currentBook?.id,
                onSelected = { book ->
                    currentBook = book
                    HapticFeedbackEngine.pageTurnRustle(this)
                    applyBook(book, customQuote = null)
                    Toast.makeText(this, "已切换为《${book.title}》", Toast.LENGTH_SHORT).show()
                },
            )
        }

        val btnOpen = findViewById<View>(R.id.btnOpenExLibrisPanel)
        val btnClose = findViewById<View>(R.id.btnCloseExLibrisPanel)
        val btnQuickExport = findViewById<View>(R.id.btnQuickExportExLibris)
        val btnExport = findViewById<View>(R.id.btnExportExLibrisPoster)

        btnOpen.setOnClickListener { setControlPanelOpen(true) }
        btnClose.setOnClickListener { setControlPanelOpen(false) }
        exLibrisScrim.setOnClickListener { setControlPanelOpen(false) }
        btnQuickExport.setOnClickListener { exportAndSharePoster() }
        btnExport.setOnClickListener { exportAndSharePoster() }

        val btnParchment = findViewById<TextView>(R.id.btnThemeParchment)
        val btnMidnight = findViewById<TextView>(R.id.btnThemeMidnight)
        val btnWoodcut = findViewById<TextView>(R.id.btnThemeWoodcut)

        btnParchment.setOnClickListener {
            SonicHapticMatrix.playParchmentRustle(this)
            exLibrisStampView.currentTheme = ExLibrisStampView.Theme.PARCHMENT
            updateThemeButtonsUI()
        }
        btnMidnight.setOnClickListener {
            SonicHapticMatrix.playParchmentRustle(this)
            exLibrisStampView.currentTheme = ExLibrisStampView.Theme.MIDNIGHT
            updateThemeButtonsUI()
        }
        btnWoodcut.setOnClickListener {
            SonicHapticMatrix.playParchmentRustle(this)
            exLibrisStampView.currentTheme = ExLibrisStampView.Theme.WOODCUT
            updateThemeButtonsUI()
        }
        updateThemeButtonsUI()

        etCustomQuote.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                exLibrisStampView.quoteText = s?.toString() ?: ""
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        listOf(btnSwitch, btnOpen, btnClose, btnQuickExport, btnExport, btnParchment, btnMidnight, btnWoodcut)
            .forEach { ViewAnimationHelper.attachSpringTouch(it) }
    }

    private fun setControlPanelOpen(open: Boolean) {
        if (open == isPanelOpen) return
        isPanelOpen = open
        val stageShiftUp = -dpToPx(98f).toFloat()

        if (open) {
            exLibrisScrim.visibility = View.VISIBLE
            exLibrisControlPanel.visibility = View.VISIBLE
            exLibrisControlPanel.alpha = 0f
            exLibrisControlPanel.post {
                val shift = exLibrisControlPanel.height.toFloat().coerceAtLeast(dpToPx(240f).toFloat())
                exLibrisControlPanel.translationY = shift
                exLibrisControlPanel.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .setDuration(MotionTokens.Duration.EMPHASIS)
                    .setInterpolator(MotionTokens.Easing.ENTER)
                    .start()
            }
            exLibrisScrim.animate().alpha(1f).setDuration(MotionTokens.Duration.STANDARD).start()
            exLibrisCompactBar.animate()
                .alpha(0f)
                .setDuration(MotionTokens.Duration.QUICK)
                .withEndAction { if (isPanelOpen) exLibrisCompactBar.visibility = View.GONE }
                .start()
            exLibrisStageWrapper.animate()
                .scaleX(0.68f)
                .scaleY(0.68f)
                .translationY(stageShiftUp)
                .setDuration(MotionTokens.Duration.EMPHASIS)
                .setInterpolator(MotionTokens.Easing.ENTER)
                .start()
        } else {
            val shift = exLibrisControlPanel.height.toFloat().coerceAtLeast(dpToPx(240f).toFloat())
            exLibrisControlPanel.animate()
                .translationY(shift)
                .alpha(0f)
                .setDuration(MotionTokens.Duration.STANDARD)
                .setInterpolator(MotionTokens.Easing.EXIT)
                .withEndAction { if (!isPanelOpen) exLibrisControlPanel.visibility = View.GONE }
                .start()
            exLibrisScrim.animate()
                .alpha(0f)
                .setDuration(MotionTokens.Duration.STANDARD)
                .withEndAction { if (!isPanelOpen) exLibrisScrim.visibility = View.GONE }
                .start()
            exLibrisCompactBar.visibility = View.VISIBLE
            exLibrisCompactBar.alpha = 0f
            exLibrisCompactBar.animate().alpha(1f).setDuration(MotionTokens.Duration.STANDARD).start()
            exLibrisStageWrapper.animate()
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .setDuration(MotionTokens.Duration.EMPHASIS)
                .setInterpolator(MotionTokens.Easing.ENTER)
                .start()
        }
    }

    private fun loadBookData() {
        val bookId = intent.getLongExtra(EXTRA_BOOK_ID, -1L)
        val book = if (bookId != -1L) {
            databaseHelper.getBook(bookId)
        } else {
            databaseHelper.getBooks().firstOrNull()
        } ?: return
        currentBook = book
        applyBook(book, customQuote = intent.getStringExtra("extra_custom_quote"))
    }

    private fun applyBook(book: Book, customQuote: String?) {
        exLibrisStampView.bookTitle = book.title
        exLibrisStampView.authorName = book.author ?: "未知创作者"
        exLibrisStampView.serialNumber = "#EXL-${book.id.toString().padStart(4, '0')} // READTRACE"
        val quoteToUse = customQuote?.takeIf { it.isNotBlank() } ?: book.shortComment.orEmpty()
        exLibrisStampView.quoteText = quoteToUse
        etCustomQuote.setText(quoteToUse)

        val requestedId = book.id
        CoverImageHelper.loadCoverBitmap(this, book.coverUrl, 720, 1080) { bmp ->
            if (isFinishing || isDestroyed || currentBook?.id != requestedId) return@loadCoverBitmap
            exLibrisStampView.coverBitmap = bmp
            if (bmp != null && !bmp.isRecycled) {
                exLibrisAmbientBg.setImageBitmap(Bitmap.createScaledBitmap(bmp, 18, 28, true))
            } else {
                exLibrisAmbientBg.setImageDrawable(null)
            }
        }
    }

    private fun exportAndSharePoster() {
        if (exportInProgress) return
        exportInProgress = true
        SonicHapticMatrix.playWaxSealThud(this)
        val bitmap = runCatching { exLibrisStampView.createHighResBitmap() }.getOrElse {
            exportInProgress = false
            Toast.makeText(this, "导出失败: ${it.message}", Toast.LENGTH_SHORT).show()
            return
        }
        exportExecutor.execute {
            val result = runCatching {
                val cachePath = File(cacheDir, "posters").apply { mkdirs() }
                val file = File(cachePath, "ex_libris_${System.currentTimeMillis()}.png")
                FileOutputStream(file).use { stream ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
                }
                file
            }
            if (!bitmap.isRecycled) bitmap.recycle()
            runOnUiThread {
                exportInProgress = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { file ->
                    val contentUri: Uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "image/png"
                        putExtra(Intent.EXTRA_STREAM, contentUri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(shareIntent, "分享藏书票"))
                }.onFailure {
                    Toast.makeText(this, "导出失败: ${it.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun updateThemeButtonsUI() {
        val current = exLibrisStampView.currentTheme
        val onAccent = ThemeHelper.resolveColor(this, R.attr.rtOnAccent)
        listOf(
            R.id.btnThemeParchment to ExLibrisStampView.Theme.PARCHMENT,
            R.id.btnThemeMidnight to ExLibrisStampView.Theme.MIDNIGHT,
            R.id.btnThemeWoodcut to ExLibrisStampView.Theme.WOODCUT,
        ).forEach { (id, theme) ->
            val btn = findViewById<TextView>(id) ?: return@forEach
            val selected = current == theme
            btn.setBackgroundResource(if (selected) R.drawable.bg_solid_chip_selected else R.drawable.bg_dark_chip)
            btn.setTextColor(if (selected) onAccent else Color.parseColor("#D1D1D6"))
            btn.typeface = if (selected) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
        }
    }

    private fun dpToPx(dp: Float): Int = (dp * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        private const val EXTRA_BOOK_ID = "extra_book_id"

        fun createIntent(context: Context, bookId: Long): Intent {
            return Intent(context, ExLibrisStudioActivity::class.java).apply {
                putExtra(EXTRA_BOOK_ID, bookId)
            }
        }
    }
}
