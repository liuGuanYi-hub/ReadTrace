package com.example.readtrace.community.ui

import android.os.Bundle
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.readtrace.R
import com.example.readtrace.community.repository.CommunityRepository
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.model.Book
import com.example.readtrace.model.CuratorAccount
import com.example.readtrace.util.DimensionalScoringEngine
import com.example.readtrace.util.FloatingBack
import com.example.readtrace.util.PixelAvatarHelper

class PublishExhibitionActivity : AppCompatActivity() {

    private lateinit var databaseHelper: BookDatabaseHelper
    private lateinit var authorInput: EditText
    private lateinit var titleInput: EditText
    private lateinit var descInput: EditText
    private lateinit var avatarSelect: TextView
    private lateinit var selectedCountView: TextView
    private lateinit var booksContainer: LinearLayout
    private lateinit var submitBtn: TextView

    private val allLocalBooks = mutableListOf<Book>()
    private val selectedBooks = mutableListOf<Book>()
    private val avatarKeys = CuratorAccount.PRESET_AVATARS.map { it.key }
    private var avatarIndex = 7 // 默认「夜枭」像素头像
    private var currentAvatar = avatarKeys[avatarIndex]

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_publish_exhibition)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.publishRoot)) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        databaseHelper = BookDatabaseHelper.getInstance(this)
        if (!com.example.readtrace.config.FeatureFlags.isPublicCommunityEnabled(this)) {
            Toast.makeText(this, "当前版本暂未开放公开发布功能", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        bindViews()
        loadLocalBooks()
    }

    private fun bindViews() {
        authorInput = findViewById(R.id.publishAuthorInput)
        titleInput = findViewById(R.id.publishTitleInput)
        descInput = findViewById(R.id.publishDescInput)
        avatarSelect = findViewById(R.id.publishAvatarSelect)
        selectedCountView = findViewById(R.id.publishSelectedCount)
        booksContainer = findViewById(R.id.publishBooksContainer)
        submitBtn = findViewById(R.id.publishSubmitBtn)

        FloatingBack.install(this, lightInDayMode = true)

        fun bindAvatarPreview() {
            avatarSelect.text = ""
            avatarSelect.setPadding(0, 0, 0, 0)
            avatarSelect.background = PixelAvatarHelper.createCircularDrawable(
                context = this,
                rawKeyOrGlyph = currentAvatar,
                sizeDp = 44,
            )
            avatarSelect.contentDescription = "点击切换像素头像"
        }
        bindAvatarPreview()
        avatarSelect.setOnClickListener {
            avatarIndex = (avatarIndex + 1) % avatarKeys.size
            currentAvatar = avatarKeys[avatarIndex]
            bindAvatarPreview()
        }

        submitBtn.setOnClickListener {
            submitExhibition()
        }
    }

    private fun loadLocalBooks() {
        allLocalBooks.clear()
        allLocalBooks.addAll(databaseHelper.getBooksForList())

        booksContainer.removeAllViews()
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        if (allLocalBooks.isEmpty()) {
            val empty = TextView(this).apply {
                text = "你的藏库暂无书籍，先去添加或导入一些作品吧！"
                textSize = 13f
                setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(context, R.attr.rtMuted))
                setPadding(dp(6), dp(10), dp(6), dp(10))
            }
            booksContainer.addView(empty)
            return
        }

        allLocalBooks.forEach { book ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                setBackgroundResource(R.drawable.bg_glass_panel_soft)
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(6) }

            val checkBox = CheckBox(this).apply {
                isChecked = false
                setOnCheckedChangeListener { _, isChecked ->
                    if (isChecked) {
                        if (!selectedBooks.contains(book)) selectedBooks.add(book)
                    } else {
                        selectedBooks.remove(book)
                    }
                    updateSelectedCount()
                }
            }

            val titleView = TextView(this).apply {
                text = "${book.mediaType.emoji} ${book.title}"
                textSize = 14f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(context, R.attr.rtInk))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val metaView = TextView(this).apply {
                val ratingText = book.rating?.takeIf { it > 0.0 }
                    ?.let { DimensionalScoringEngine.formatScore(it) } ?: "-"
                text = "${book.category ?: "精选"} · ★$ratingText"
                textSize = 12f
                setTextColor(com.example.readtrace.util.ThemeHelper.resolveColor(context, R.attr.rtMuted))
            }

            row.addView(checkBox)
            row.addView(titleView)
            row.addView(metaView)

            row.setOnClickListener {
                checkBox.isChecked = !checkBox.isChecked
            }

            booksContainer.addView(row, lp)
        }
    }

    private fun updateSelectedCount() {
        selectedCountView.text = "已选 ${selectedBooks.size} 本"
    }

    private fun submitExhibition() {
        val title = titleInput.text.toString().trim()
        if (title.isEmpty()) {
            titleInput.error = "请输入书单标题"
            titleInput.requestFocus()
            return
        }

        if (selectedBooks.isEmpty()) {
            Toast.makeText(this, "请至少选择 1 部作品", Toast.LENGTH_SHORT).show()
            return
        }

        val authorName = authorInput.text.toString().trim().ifBlank { "本地访客" }
        val desc = descInput.text.toString().trim().ifBlank { "整理了一组喜欢的作品。" }
        val tags = selectedBooks.mapNotNull { it.category?.trim() }.filter { it.isNotEmpty() }.distinct()

        CommunityRepository.publishExhibition(
            authorName = authorName,
            authorAvatar = currentAvatar,
            title = title,
            description = desc,
            books = selectedBooks.toList(),
            tags = tags,
            featuredTheme = "星空漫想",
            context = this,
        )

        Toast.makeText(this, "已发布到广场", Toast.LENGTH_LONG).show()
        finish()
    }

    override fun onDestroy() {
        super.onDestroy()
    }
}
