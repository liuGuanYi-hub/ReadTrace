package com.example.readtrace

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookMindprint
import com.example.readtrace.util.CoverImageHelper
import com.example.readtrace.util.HapticFeedbackEngine
import com.example.readtrace.util.SpatialAudioEngine
import com.example.readtrace.util.ViewAnimationHelper
import com.example.readtrace.widget.GameCartridgePosterView
import com.example.readtrace.util.FloatingBack
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

class GameCartridgePosterActivity : AppCompatActivity() {

    private lateinit var databaseHelper: BookDatabaseHelper
    private lateinit var gameCartridgePosterView: GameCartridgePosterView

    private val offsetPrefs by lazy { getSharedPreferences("cartridge_cover_offset", MODE_PRIVATE) }
    private lateinit var layoutCartridgeThemeChips: LinearLayout
    private lateinit var tvCartridgeSummary: TextView

    private var gameId: Long = -1
    private var currentGame: Book? = null
    private var currentMindprint: BookMindprint? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContentView(R.layout.activity_game_cartridge_poster)

        // 系统栏避让统一交给根布局按 WindowInsets 处理，顶栏只保留对称的视觉留白
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.cartridgePosterRoot)) { view, insets ->
            val systemBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        databaseHelper = BookDatabaseHelper.getInstance(this)
        gameId = intent.getLongExtra(EXTRA_GAME_ID, -1)

        initViews()
        loadData()
        buildThemeChips()

        val gyroscopeHelper = com.example.readtrace.util.GyroscopeParallaxHelper(this)
        gyroscopeHelper.bind3DParallax(gameCartridgePosterView, maxRotation = 12f, maxTranslation = 16f)
        gyroscopeHelper.bindLifecycle(lifecycle)
    }

    private fun initViews() {
        gameCartridgePosterView = findViewById(R.id.gameCartridgePosterView)
        layoutCartridgeThemeChips = findViewById(R.id.layoutCartridgeThemeChips)
        tvCartridgeSummary = findViewById(R.id.tvCartridgeSummary)

        FloatingBack.install(this)
        val btnSwitchGame = findViewById<View>(R.id.btnSwitchGame)
        btnSwitchGame?.setOnClickListener { showGamePickerDialog() }
        findViewById<View>(R.id.btnCartridgeShareTop).setOnClickListener { exportAndShareCartridge() }
        findViewById<View>(R.id.btnShareCartridgeImage).setOnClickListener { exportAndShareCartridge() }
        findViewById<View>(R.id.btnSaveCartridgeAlbum).setOnClickListener { saveCartridgeToAlbum() }

        gameCartridgePosterView.onCartridgeClickListener = {
            HapticFeedbackEngine.cartridgeSnap(this)
            SpatialAudioEngine.playCartridgeSnap()
        }

        // 封面取景偏移按作品持久化（P37-F5：拖拽调整，导出同偏移）
        gameCartridgePosterView.onCoverOffsetChanged = { focalX, focalY ->
            currentGame?.let { g ->
                offsetPrefs.edit().putString("focal_${g.id}", "$focalX,$focalY").apply()
            }
        }

        listOfNotNull<View>(
            btnSwitchGame,
            findViewById(R.id.btnCartridgeShareTop),
            findViewById(R.id.btnShareCartridgeImage),
            findViewById(R.id.btnSaveCartridgeAlbum),
        ).forEach { ViewAnimationHelper.attachSpringTouch(it) }
    }

    private fun showGamePickerDialog() {
        val games = databaseHelper.getBooks().filter { it.mediaType == com.example.readtrace.model.MediaType.GAME }
        if (games.isEmpty()) {
            Toast.makeText(this, "藏库中暂无已录入的游戏作品", Toast.LENGTH_SHORT).show()
            return
        }

        com.example.readtrace.ui.bottomsheet.WorkPickerBottomSheet.show(
            fragmentManager = supportFragmentManager,
            title = "选择要生成卡带的游戏",
            works = games,
            selectedWorkId = gameId,
            onSelected = { selected ->
                if (selected.id != gameId) {
                    gameId = selected.id
                    HapticFeedbackEngine.cartridgeSnap(this)
                    SpatialAudioEngine.playCartridgeSnap()
                    loadData()
                    Toast.makeText(this, "已切换为《${selected.title}》", Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    private fun loadData() {
        if (gameId <= 0) {
            val fallbackGame = databaseHelper.getBooks().firstOrNull { it.mediaType == com.example.readtrace.model.MediaType.GAME }
            if (fallbackGame != null) {
                gameId = fallbackGame.id
            } else {
                Toast.makeText(this, "未找到游戏数据，请先在藏库添加游戏", Toast.LENGTH_SHORT).show()
                finish()
                return
            }
        }

        currentGame = databaseHelper.getBook(gameId)
        if (currentGame == null) {
            Toast.makeText(this, "游戏数据未找到", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        currentMindprint = databaseHelper.getMindprint(gameId)
        gameCartridgePosterView.setData(currentGame!!, currentMindprint, gameCartridgePosterView.getTheme())
        // 恢复该作品上次保存的封面取景偏移
        offsetPrefs.getString("focal_${currentGame!!.id}", null)?.split(",")?.mapNotNull { it.toFloatOrNull() }?.let { f ->
            gameCartridgePosterView.coverFocalX = f.getOrNull(0) ?: 0.5f
            gameCartridgePosterView.coverFocalY = f.getOrNull(1) ?: 0.5f
        }
        tvCartridgeSummary.text = "《${currentGame!!.title}》· 通关纪念卡带"
    }

    private fun buildThemeChips() {
        layoutCartridgeThemeChips.removeAllViews()
        GameCartridgePosterView.CartridgeTheme.values().forEach { theme ->
            val isSelected = theme == gameCartridgePosterView.getTheme()
            val chip = TextView(this).apply {
                text = theme.displayName
                textSize = 13f
                setPadding(dpToPx(12f), dpToPx(6f), dpToPx(12f), dpToPx(6f))
                setBackgroundResource(if (isSelected) R.drawable.bg_solid_chip_selected else R.drawable.bg_dark_chip)
                setTextColor(if (isSelected) com.example.readtrace.util.ThemeHelper.resolveColor(context, R.attr.rtOnAccent) else Color.parseColor("#E2E8F0"))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    marginEnd = dpToPx(8f)
                }

                setOnClickListener {
                    gameCartridgePosterView.setTheme(theme)
                    buildThemeChips()
                }
            }
            ViewAnimationHelper.attachSpringTouch(chip)
            layoutCartridgeThemeChips.addView(chip)
        }
    }

    private fun exportAndShareCartridge() {
        runCatching {
            Toast.makeText(this, "正在生成游戏卡带海报...", Toast.LENGTH_SHORT).show()
            val bitmap = gameCartridgePosterView.create1080pPosterBitmap()
            val cacheFile = File(cacheDir, "readtrace_cartridge_${System.currentTimeMillis()}.png")
            FileOutputStream(cacheFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }

            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", cacheFile)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "《阅痕》游戏卡带")
                putExtra(Intent.EXTRA_TEXT, "《${currentGame?.title}》通关纪念 · 阅痕游戏卡带")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(shareIntent, "分享卡带"))
        }.onFailure {
            Toast.makeText(this, "导出分享失败: ${it.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveCartridgeToAlbum() {
        runCatching {
            val bitmap = gameCartridgePosterView.create1080pPosterBitmap()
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
                val image = File(imagesDir, filename)
                fos = FileOutputStream(image)
            }

            fos?.use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                Toast.makeText(this, "✨ 已成功保存卡带至相册 (Pictures/ReadTrace)", Toast.LENGTH_LONG).show()
            } ?: Toast.makeText(this, "无法打开相册写入流", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(this, "保存相册失败: ${it.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun dpToPx(dp: Float): Int = (dp * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        const val EXTRA_GAME_ID = "extra_game_id"

        fun createIntent(context: Context, gameId: Long): Intent {
            return Intent(context, GameCartridgePosterActivity::class.java).apply {
                putExtra(EXTRA_GAME_ID, gameId)
            }
        }
    }
}
