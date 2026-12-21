package com.example.readtrace

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.model.Book
import com.example.readtrace.util.CoverImageHelper
import com.example.readtrace.util.GyroscopeParallaxHelper
import com.example.readtrace.util.HapticFeedbackEngine
import com.example.readtrace.util.SonicHapticMatrix
import com.example.readtrace.widget.DioramaBoxView
import com.example.readtrace.widget.EditorialBadgeView
import com.example.readtrace.widget.ExLibrisStampView
import com.example.readtrace.util.FloatingBack
import java.io.File
import java.io.FileOutputStream

/**
 * 📜 典藏藏书票与生成式艺术工坊 (Ex-Libris Generative Studio Activity)
 * 对标 One Page Love / Land-book 瑞士排版海报与欧洲古籍藏书票。
 */
class ExLibrisStudioActivity : AppCompatActivity() {

    private lateinit var databaseHelper: BookDatabaseHelper
    private lateinit var exLibrisStampView: ExLibrisStampView
    private lateinit var dioramaStampContainer: DioramaBoxView
    private lateinit var studioBadge: EditorialBadgeView
    private lateinit var etCustomQuote: EditText

    private var currentBook: Book? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContentView(R.layout.activity_ex_libris_studio)

        // 系统栏避让：本页此前完全没有处理 insets，顶栏直接压在状态栏下面，
        // 标题会和时间、信号图标叠在一起。与其他纪念模块页面统一交给根布局处理。
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.studioRoot)) { view, insets ->
            val systemBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        databaseHelper = BookDatabaseHelper.getInstance(this)
        initViews()
        setupDioramaGyroscope()
        loadBookData()
    }

    private fun setupDioramaGyroscope() {
        val gyro = GyroscopeParallaxHelper(this)
        gyro.bindLifecycle(lifecycle)
        gyro.setOnTiltChangedListener { pitch, roll ->
            dioramaStampContainer.setGyroscopeTilt(pitch, roll)
        }
    }

    private fun initViews() {
        exLibrisStampView = findViewById(R.id.exLibrisStampView)
        dioramaStampContainer = findViewById(R.id.dioramaStampContainer)
        studioBadge = findViewById(R.id.studioBadge)
        etCustomQuote = findViewById(R.id.etCustomQuote)

        studioBadge.setBadgeContent("EX-LIBRIS", "#C8A265")

        FloatingBack.install(this)

        val btnSwitch = findViewById<android.widget.TextView>(R.id.btnSwitchExLibrisBook)
        btnSwitch?.setTextColor(com.example.readtrace.util.ThemeHelper.getThemeStyle(this).previewNightAccent)
        btnSwitch?.setOnClickListener {
            val allBooks = databaseHelper.getBooks()
            if (allBooks.isEmpty()) {
                Toast.makeText(this, "书库中暂无藏书数据", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            com.example.readtrace.ui.bottomsheet.WorkPickerBottomSheet.show(
                fragmentManager = supportFragmentManager,
                title = "选择要定制藏书票的作品",
                works = allBooks,
                selectedWorkId = currentBook?.id,
                onSelected = { book ->
                    currentBook = book
                    HapticFeedbackEngine.pageTurnRustle(this)
                    loadBookData()
                    Toast.makeText(this, "已切换为《${book.title}》", Toast.LENGTH_SHORT).show()
                },
            )
        }
        com.example.readtrace.util.ViewAnimationHelper.attachSpringTouch(btnSwitch)

        // 主题滤镜切换
        val btnParchment = findViewById<TextView>(R.id.btnThemeParchment)
        val btnMidnight = findViewById<TextView>(R.id.btnThemeMidnight)
        val btnWoodcut = findViewById<TextView>(R.id.btnThemeWoodcut)

        btnParchment?.setOnClickListener {
            SonicHapticMatrix.playParchmentRustle(this)
            exLibrisStampView.currentTheme = ExLibrisStampView.Theme.PARCHMENT
            updateThemeButtonsUI()
        }
        btnMidnight?.setOnClickListener {
            SonicHapticMatrix.playParchmentRustle(this)
            exLibrisStampView.currentTheme = ExLibrisStampView.Theme.MIDNIGHT
            updateThemeButtonsUI()
        }
        btnWoodcut?.setOnClickListener {
            SonicHapticMatrix.playParchmentRustle(this)
            exLibrisStampView.currentTheme = ExLibrisStampView.Theme.WOODCUT
            updateThemeButtonsUI()
        }
        updateThemeButtonsUI()

        // 箴言即时编辑
        etCustomQuote.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                exLibrisStampView.quoteText = s?.toString() ?: ""
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        // 4K 海报导出与分享
        findViewById<View>(R.id.btnExportExLibrisPoster)?.setOnClickListener {
            exportAndSharePoster()
        }
    }

    private fun loadBookData() {
        val bookId = intent.getLongExtra(EXTRA_BOOK_ID, -1L)
        currentBook = if (bookId != -1L) {
            databaseHelper.getBook(bookId)
        } else {
            databaseHelper.getBooks().firstOrNull()
        }

        val customQuote = intent.getStringExtra("extra_custom_quote")
        currentBook?.let { book ->
            exLibrisStampView.bookTitle = book.title
            exLibrisStampView.authorName = book.author ?: "未知创作者"
            exLibrisStampView.serialNumber = "#EXL-${System.currentTimeMillis() % 100000} // NO.${book.id}"
            val quoteToUse = customQuote?.takeIf { it.isNotBlank() } ?: book.shortComment
            if (!quoteToUse.isNullOrBlank()) {
                exLibrisStampView.quoteText = quoteToUse
                etCustomQuote.setText(quoteToUse)
            }
            CoverImageHelper.loadCoverBitmap(this, book.coverUrl) { bmp ->
                exLibrisStampView.coverBitmap = bmp
            }
        }
    }

    private fun exportAndSharePoster() {
        SonicHapticMatrix.playWaxSealThud(this)
        try {
            val bitmap = exLibrisStampView.createHighResBitmap()
            val cachePath = File(cacheDir, "posters")
            cachePath.mkdirs()
            val file = File(cachePath, "ex_libris_${System.currentTimeMillis()}.png")
            val stream = FileOutputStream(file)
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            stream.close()

            val contentUri: Uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(shareIntent, "分享藏书票"))
        } catch (e: Exception) {
            Toast.makeText(this, "导出失败: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateThemeButtonsUI() {
        val btnParchment = findViewById<TextView>(R.id.btnThemeParchment)
        val btnMidnight = findViewById<TextView>(R.id.btnThemeMidnight)
        val btnWoodcut = findViewById<TextView>(R.id.btnThemeWoodcut)
        val current = exLibrisStampView.currentTheme

        val isParchment = current == ExLibrisStampView.Theme.PARCHMENT
        btnParchment?.setBackgroundResource(if (isParchment) R.drawable.bg_solid_chip_selected else R.drawable.bg_dark_chip)
        btnParchment?.setTextColor(if (isParchment) com.example.readtrace.util.ThemeHelper.resolveColor(this, R.attr.rtOnAccent) else Color.parseColor("#D1D1D6"))

        val isMidnight = current == ExLibrisStampView.Theme.MIDNIGHT
        btnMidnight?.setBackgroundResource(if (isMidnight) R.drawable.bg_solid_chip_selected else R.drawable.bg_dark_chip)
        btnMidnight?.setTextColor(if (isMidnight) com.example.readtrace.util.ThemeHelper.resolveColor(this, R.attr.rtOnAccent) else Color.parseColor("#D1D1D6"))

        val isWoodcut = current == ExLibrisStampView.Theme.WOODCUT
        btnWoodcut?.setBackgroundResource(if (isWoodcut) R.drawable.bg_solid_chip_selected else R.drawable.bg_dark_chip)
        btnWoodcut?.setTextColor(if (isWoodcut) com.example.readtrace.util.ThemeHelper.resolveColor(this, R.attr.rtOnAccent) else Color.parseColor("#D1D1D6"))
    }

    companion object {
        private const val EXTRA_BOOK_ID = "extra_book_id"

        fun createIntent(context: Context, bookId: Long): Intent {
            return Intent(context, ExLibrisStudioActivity::class.java).apply {
                putExtra(EXTRA_BOOK_ID, bookId)
            }
        }
    }
}
