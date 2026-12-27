package com.example.readtrace

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.readtrace.auth.CuratorAccountManager
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.model.Book
import com.example.readtrace.model.MediaType
import com.example.readtrace.ui.common.runOnIo
import com.example.readtrace.util.CoverImageHelper
import com.example.readtrace.util.FloatingBack
import com.example.readtrace.util.HapticFeedbackEngine
import com.example.readtrace.util.SpatialAudioEngine
import com.example.readtrace.util.ThemeHelper
import com.example.readtrace.util.ViewAnimationHelper
import com.example.readtrace.widget.CulturalPassportView
import com.example.readtrace.widget.MindprintRadarView
import java.io.File
import java.io.FileOutputStream

class CulturalPassportActivity : AppCompatActivity() {

    private lateinit var databaseHelper: BookDatabaseHelper
    private lateinit var culturalPassportView: CulturalPassportView
    private lateinit var passportScrollView: ScrollView
    private lateinit var tabPassportAnimeWrap: View
    private lateinit var tabPassportGameWrap: View
    private lateinit var tabPassportAnime: TextView
    private lateinit var tabPassportGame: TextView
    private lateinit var tabUnderlineAnime: View
    private lateinit var tabUnderlineGame: View

    private var allBooks: List<Book> = emptyList()
    private var currentTab: MediaType = MediaType.ANIME
    private var isExportingPassport = false

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        val isDark = ThemeHelper.isDarkMode(this)
        val barStyle = if (isDark) {
            SystemBarStyle.dark(Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        }
        enableEdgeToEdge(
            statusBarStyle = barStyle,
            navigationBarStyle = barStyle,
        )
        setContentView(R.layout.activity_cultural_passport)

        // 响应入口传入的初始标签（例如从游戏详情页打开时直接定位到游戏通关）
        currentTab = resolveInitialTab(intent.getStringExtra(EXTRA_TAB))

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.passportRoot)) { view, insets ->
            val systemBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        databaseHelper = BookDatabaseHelper.getInstance(this)
        initViews()
        applyTabStyles()
        loadData()
    }

    private fun initViews() {
        culturalPassportView = findViewById(R.id.culturalPassportView)
        passportScrollView = findViewById(R.id.passportScrollView)
        tabPassportAnimeWrap = findViewById(R.id.tabPassportAnimeWrap)
        tabPassportGameWrap = findViewById(R.id.tabPassportGameWrap)
        tabPassportAnime = findViewById(R.id.tabPassportAnime)
        tabPassportGame = findViewById(R.id.tabPassportGame)
        tabUnderlineAnime = findViewById(R.id.tabUnderlineAnime)
        tabUnderlineGame = findViewById(R.id.tabUnderlineGame)

        val accentColor = ThemeHelper.resolveColor(this, R.attr.rtAccentText)
        val underlineBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = resources.displayMetrics.density * 2f
            setColor(accentColor)
        }
        tabUnderlineAnime.background = underlineBg
        tabUnderlineGame.background = underlineBg.constantState?.newDrawable()?.mutate() ?: underlineBg

        val holderName = CuratorAccountManager.getInstance(this).currentAccount
            ?.nickname
            ?.takeIf { it.isNotBlank() }
            ?: "本地访客"
        culturalPassportView.setHolderName(holderName)

        FloatingBack.install(this, lightInDayMode = true)
        findViewById<View>(R.id.btnPassportExportTop).setOnClickListener { exportAndSharePassport() }

        tabPassportAnimeWrap.setOnClickListener { switchTab(MediaType.ANIME) }
        tabPassportGameWrap.setOnClickListener { switchTab(MediaType.GAME) }

        culturalPassportView.onStampClickListener = { book, _, _ ->
            HapticFeedbackEngine.stampImpact(this)
            SpatialAudioEngine.playStampThud()
            window.decorView.postDelayed({
                if (!isFinishing && !isDestroyed) {
                    showStampDetailDialog(book)
                }
            }, 260L)
        }

        listOfNotNull<View>(
            findViewById(R.id.btnPassportExportTop),
            tabPassportAnimeWrap,
            tabPassportGameWrap,
        ).forEach { ViewAnimationHelper.attachSpringTouch(it) }
    }

    private fun loadData() {
        runOnIo({ databaseHelper.getBooksForList() }) { books ->
            allBooks = books
            culturalPassportView.setData(allBooks, currentTab)

            val animeCount = allBooks.count { it.mediaType == MediaType.ANIME }
            val gameCount = allBooks.count { it.mediaType == MediaType.GAME }

            tabPassportAnime.text = "追番入境  $animeCount"
            tabPassportGame.text = "游戏通关  $gameCount"

            passportScrollView.post {
                passportScrollView.scrollTo(0, 0)
            }
        }
    }

    private fun switchTab(tab: MediaType) {
        if (currentTab == tab) return
        currentTab = tab
        applyTabStyles()
        culturalPassportView.setTab(tab)
        passportScrollView.post {
            passportScrollView.scrollTo(0, 0)
        }
    }

    private fun applyTabStyles() {
        val isAnime = currentTab == MediaType.ANIME
        val activeInk = ThemeHelper.resolveColor(this, R.attr.rtInk)
        val mutedInk = ThemeHelper.resolveColor(this, R.attr.rtMuted)

        tabPassportAnime.setTextColor(if (isAnime) activeInk else mutedInk)
        tabPassportAnime.typeface = if (isAnime) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        tabUnderlineAnime.visibility = if (isAnime) View.VISIBLE else View.INVISIBLE

        tabPassportGame.setTextColor(if (!isAnime) activeInk else mutedInk)
        tabPassportGame.typeface = if (!isAnime) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        tabUnderlineGame.visibility = if (!isAnime) View.VISIBLE else View.INVISIBLE
    }

    private fun showStampDetailDialog(book: Book) {
        val dialog = Dialog(this)
        val view = layoutInflater.inflate(R.layout.dialog_book_hologram_peek, null)
        dialog.setContentView(view)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.90).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )

        val coverImage = view.findViewById<ImageView>(R.id.peekCoverImage)
        val titleText = view.findViewById<TextView>(R.id.peekBookTitle)
        val authorText = view.findViewById<TextView>(R.id.peekBookAuthor)
        val mediaBadge = view.findViewById<TextView>(R.id.peekMediaBadge)
        val statusBadge = view.findViewById<TextView>(R.id.peekStatusBadge)
        val ratingText = view.findViewById<TextView>(R.id.peekRating)
        val radarView = view.findViewById<MindprintRadarView>(R.id.peekMindprintRadar)
        val btnDetail = view.findViewById<View>(R.id.peekActionDetail)

        CoverImageHelper.loadCover(coverImage, book.coverUrl)
        mediaBadge.text = book.mediaType.emoji
        titleText.text = book.title
        authorText.text = "${book.category.orEmpty()} · ${book.author.orEmpty()}"
        statusBadge.text = book.status.getDisplayName(book.mediaType)
        ratingText.text = book.rating?.let { "★ ${String.format(java.util.Locale.US, "%.1f", it)}" } ?: "未评分"

        val mp = databaseHelper.getMindprint(book.id)
        radarView.setMindprint(mp, animate = false)

        btnDetail.setOnClickListener {
            dialog.dismiss()
            startActivity(BookDetailActivity.createIntent(this, book.id))
        }

        view.findViewById<View>(R.id.peekActionPoster).setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun exportAndSharePassport() {
        if (isExportingPassport) return
        isExportingPassport = true
        val exportBtn = findViewById<View>(R.id.btnPassportExportTop)
        exportBtn?.isEnabled = false
        val label = if (currentTab == MediaType.ANIME) "追番入境录" else "游戏通关录"
        Toast.makeText(this, "正在后台生成护照长图...", Toast.LENGTH_SHORT).show()
        val snapshotItems = allBooks.toList()
        val snapshotTab = currentTab

        runOnIo({
            var bitmap: Bitmap? = null
            try {
                bitmap = culturalPassportView.exportUltraHdPassportBitmap(snapshotItems, snapshotTab)
                val cacheFile = File(cacheDir, "readtrace_passport_${System.currentTimeMillis()}.png")
                FileOutputStream(cacheFile).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                Result.success(cacheFile)
            } catch (e: Throwable) {
                Result.failure(e)
            } finally {
                bitmap?.takeIf { !it.isRecycled }?.recycle()
            }
        }) { result ->
            isExportingPassport = false
            exportBtn?.isEnabled = true
            result.onSuccess { cacheFile ->
                runCatching {
                    val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", cacheFile)
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "image/png"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, "《阅痕》作品护照")
                        putExtra(Intent.EXTRA_TEXT, "我的《阅痕》$label")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(shareIntent, "分享作品护照"))
                }.onFailure {
                    Toast.makeText(this, "导出分享失败: ${it.message}", Toast.LENGTH_SHORT).show()
                }
            }.onFailure {
                Toast.makeText(this, "导出分享失败: ${it.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    companion object {
        private const val EXTRA_TAB = "extra_tab"

        internal fun resolveInitialTab(rawTab: String?): MediaType =
            if (rawTab == MediaType.GAME.name) MediaType.GAME else MediaType.ANIME

        fun createIntent(context: Context, initialTab: MediaType = MediaType.ANIME): Intent {
            return Intent(context, CulturalPassportActivity::class.java).apply {
                putExtra(EXTRA_TAB, initialTab.name)
            }
        }
    }
}
