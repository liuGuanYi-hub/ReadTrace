package com.example.readtrace.ui.detail

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.View
import android.widget.Toast
import androidx.core.content.FileProvider
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookMindprint
import com.example.readtrace.model.WidgetCardTheme
import com.example.readtrace.util.ElegantConfirmDialog
import com.example.readtrace.util.PaletteExtractorHelper
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 作品详情页海报/微卡导出器（自 BookDetailActivity 抽离）。
 * 封装时间轴长图渲染保存分享与 1080×1080 六维心智锁屏微卡导出。
 */
internal object DetailPosterExporter {

    fun captureTimelineBitmap(timelineView: View, bgColor: Int): Bitmap {
        val maxDimension = 4096f
        val rawHeight = timelineView.height.toFloat()
        val scale = if (rawHeight > maxDimension) maxDimension / rawHeight else 1.0f
        val targetWidth = (timelineView.width * scale).toInt().coerceAtLeast(1)
        val targetHeight = (timelineView.height * scale).toInt().coerceAtLeast(1)

        val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(bgColor)
        if (scale < 1.0f) {
            canvas.scale(scale, scale)
        }
        canvas.save()
        timelineView.draw(canvas)
        canvas.restore()
        return bitmap
    }

    fun savePngToGallery(activity: Activity, bitmap: Bitmap, filename: String): Boolean {
        var success = false
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = activity.contentResolver
                val contentValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
                    put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/ReadTrace")
                }
                val imageUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
                if (imageUri != null) {
                    resolver.openOutputStream(imageUri)?.use { fos ->
                        success = bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
                    }
                }
            } else {
                val imagesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES).toString() + "/ReadTrace"
                val dir = File(imagesDir)
                if (!dir.exists()) dir.mkdirs()
                FileOutputStream(File(dir, filename)).use { fos ->
                    success = bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
                }
            }
        }.onFailure { android.util.Log.w("DetailPosterExporter", "保存时间轴长图失败", it) }
        return success
    }

    fun promptShareTimeline(
        activity: Activity,
        bookTitle: String,
        bitmap: Bitmap,
        posterTheme: PaletteExtractorHelper.DetailPosterTheme,
    ) {
        ElegantConfirmDialog.show(
            activity = activity,
            title = "时间轴长图已生成",
            message = "心路长图已保存至系统相册，是否立即分享？",
            confirmText = "立即分享",
            cancelText = "稍后再说",
            isDanger = false,
            posterTheme = posterTheme,
            onConfirm = { shareTimelineBitmap(activity, bookTitle, bitmap) },
        )
    }

    fun shareTimelineBitmap(activity: Activity, bookTitle: String, bitmap: Bitmap) {
        if (bitmap.isRecycled) {
            Toast.makeText(activity, "图片已释放，请重新点击导出", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val cachePath = File(activity.cacheDir, "images")
            cachePath.mkdirs()
            val file = File(cachePath, "share_timeline.png")
            FileOutputStream(file).use { stream ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            }
            val contentUri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, contentUri)
                putExtra(Intent.EXTRA_SUBJECT, "《$bookTitle》心路历程 · 阅痕 ReadTrace")
                putExtra(Intent.EXTRA_TEXT, "我在《$bookTitle》留下的阅读记录。")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivity(Intent.createChooser(shareIntent, "分享心路长图"))
        } catch (e: Exception) {
            android.util.Log.w("DetailPosterExporter", "分享时间轴长图失败", e)
            Toast.makeText(activity, "分享长图失败", Toast.LENGTH_SHORT).show()
        }
    }

    fun exportMindprintWidgetCard(
        activity: Activity,
        book: Book,
        mindprint: BookMindprint,
        theme: WidgetCardTheme = WidgetCardTheme.ALABASTER_PAPER,
    ) {
        try {
            val width = 1080
            val height = 1080
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)

            canvas.drawColor(theme.bgColor)

            val cardRect = RectF(48f, 48f, width - 48f, height - 48f)
            val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = theme.cardBgColor
                style = Paint.Style.FILL
            }
            canvas.drawRoundRect(cardRect, 44f, 44f, cardPaint)

            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = theme.strokeColor
                style = Paint.Style.STROKE
                strokeWidth = 3f
            }
            canvas.drawRoundRect(cardRect, 44f, 44f, strokePaint)

            val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = theme.accentColor
                textSize = 30f
                isFakeBoldText = true
            }
            canvas.drawText("阅痕 · 作品微卡", 96f, 126f, headerPaint)

            val subHeaderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = theme.textMutedColor
                textSize = 24f
                textAlign = Paint.Align.RIGHT
            }
            val dateStr = SimpleDateFormat("yyyy.MM.dd", Locale.getDefault()).format(Date())
            canvas.drawText(dateStr, width - 96f, 126f, subHeaderPaint)

            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = theme.textPrimaryColor
                textSize = 46f
                isFakeBoldText = true
            }
            val shortTitle = if (book.title.length > 12) book.title.take(11) + "…" else book.title
            canvas.drawText("《$shortTitle》", 96f, 210f, titlePaint)

            val authorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = theme.textMutedColor
                textSize = 28f
            }
            val authorStr = "${book.mediaType.emoji} ${book.author ?: "未知作者"} · ${book.category ?: "精选"}"
            canvas.drawText(authorStr, 96f, 260f, authorPaint)

            val badgeBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = theme.pillBgColor
                style = Paint.Style.FILL
            }
            val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = theme.accentColor
                textSize = 24f
                isFakeBoldText = true
            }

            canvas.drawRoundRect(RectF(96f, 310f, 520f, 368f), 18f, 18f, badgeBoxPaint)
            canvas.drawText("深度 ${mindprint.depthScore} · 文笔 ${mindprint.artistryScore}", 114f, 348f, badgeTextPaint)

            canvas.drawRoundRect(RectF(96f, 388f, 520f, 446f), 18f, 18f, badgeBoxPaint)
            canvas.drawText("情感 ${mindprint.emotionScore} · 逻辑 ${mindprint.logicScore}", 114f, 426f, badgeTextPaint)

            canvas.drawRoundRect(RectF(96f, 466f, 520f, 524f), 18f, 18f, badgeBoxPaint)
            canvas.drawText("门槛 ${mindprint.difficultyScore} · 治愈 ${mindprint.healingScore}", 114f, 504f, badgeTextPaint)

            val quoteContent = book.shortComment?.takeIf { it.isNotBlank() }
                ?: book.review?.takeIf { it.isNotBlank() }
                ?: "暂无短评"
            val quotePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = theme.textMutedColor
                textSize = 26f
            }
            val qLine = if (quoteContent.length > 16) quoteContent.take(15) + "…" else quoteContent
            canvas.drawText("短评：", 96f, 600f, badgeTextPaint)
            canvas.drawText(qLine, 96f, 646f, quotePaint)

            val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = theme.textMutedColor
                textSize = 22f
                letterSpacing = 0.1f
            }
            canvas.drawText("READTRACE · ${theme.name}", 96f, 980f, footerPaint)

            // 右侧六维心智雷达
            val radarCenterX = 780f
            val radarCenterY = 560f
            val radarRadius = 210f

            val webPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = theme.radarWebColor
                style = Paint.Style.STROKE
                strokeWidth = 2.5f
            }
            val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = theme.radarAxisColor
                style = Paint.Style.STROKE
                strokeWidth = 2.5f
            }
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = theme.radarFillColor
                style = Paint.Style.FILL
            }
            val strokeRadarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = theme.radarStrokeColor
                style = Paint.Style.STROKE
                strokeWidth = 5f
            }
            val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = theme.radarDotColor
                style = Paint.Style.FILL
            }
            val labelRadarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = theme.textPrimaryColor
                textSize = 24f
                textAlign = Paint.Align.CENTER
                isFakeBoldText = true
            }

            val scores = floatArrayOf(
                mindprint.depthScore.toFloat(),
                mindprint.artistryScore.toFloat(),
                mindprint.emotionScore.toFloat(),
                mindprint.logicScore.toFloat(),
                mindprint.difficultyScore.toFloat(),
                mindprint.healingScore.toFloat(),
            )
            val labels = arrayOf("思想", "文笔", "情感", "逻辑", "门槛", "治愈")

            for (level in 1..4) {
                val r = radarRadius * (level / 4f)
                val path = Path()
                for (i in 0 until 6) {
                    val angle = (Math.PI / 3 * i - Math.PI / 2).toFloat()
                    val px = radarCenterX + r * Math.cos(angle.toDouble()).toFloat()
                    val py = radarCenterY + r * Math.sin(angle.toDouble()).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
                canvas.drawPath(path, webPaint)
            }

            for (i in 0 until 6) {
                val angle = (Math.PI / 3 * i - Math.PI / 2).toFloat()
                val ax = radarCenterX + radarRadius * Math.cos(angle.toDouble()).toFloat()
                val ay = radarCenterY + radarRadius * Math.sin(angle.toDouble()).toFloat()
                canvas.drawLine(radarCenterX, radarCenterY, ax, ay, axisPaint)

                val lx = radarCenterX + (radarRadius + 44f) * Math.cos(angle.toDouble()).toFloat()
                val ly = radarCenterY + (radarRadius + 44f) * Math.sin(angle.toDouble()).toFloat() + 8f
                canvas.drawText(labels[i], lx, ly, labelRadarPaint)
            }

            val polyPath = Path()
            for (i in 0 until 6) {
                val angle = (Math.PI / 3 * i - Math.PI / 2).toFloat()
                val r = radarRadius * (scores[i] / 10f).coerceIn(0.1f, 1f)
                val px = radarCenterX + r * Math.cos(angle.toDouble()).toFloat()
                val py = radarCenterY + r * Math.sin(angle.toDouble()).toFloat()
                if (i == 0) polyPath.moveTo(px, py) else polyPath.lineTo(px, py)
            }
            polyPath.close()
            canvas.drawPath(polyPath, fillPaint)
            canvas.drawPath(polyPath, strokeRadarPaint)

            for (i in 0 until 6) {
                val angle = (Math.PI / 3 * i - Math.PI / 2).toFloat()
                val r = radarRadius * (scores[i] / 10f).coerceIn(0.1f, 1f)
                val px = radarCenterX + r * Math.cos(angle.toDouble()).toFloat()
                val py = radarCenterY + r * Math.sin(angle.toDouble()).toFloat()
                canvas.drawCircle(px, py, 9f, dotPaint)
            }

            val bookName = book.title.replace(" ", "_")
            val filename = "ReadTrace_Widget_${theme.name}_${bookName}_${System.currentTimeMillis()}.png"
            var fos: OutputStream? = null
            var imageUri: Uri? = null

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = activity.contentResolver
                val contentValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
                    put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/ReadTrace")
                }
                imageUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
                if (imageUri != null) {
                    fos = resolver.openOutputStream(imageUri)
                }
            } else {
                val imagesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES).toString() + "/ReadTrace"
                val dir = File(imagesDir)
                if (!dir.exists()) dir.mkdirs()
                val imgFile = File(imagesDir, filename)
                fos = FileOutputStream(imgFile)
                imageUri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", imgFile)
            }

            if (fos != null && imageUri != null) {
                fos.use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
                Toast.makeText(activity, "已导出「${theme.displayName}」锁屏微卡至相册", Toast.LENGTH_SHORT).show()
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, imageUri)
                    putExtra(Intent.EXTRA_TEXT, "《${book.title}》的「${theme.displayName}」评分卡片。")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                activity.startActivity(Intent.createChooser(shareIntent, "分享「${theme.displayName}」锁屏微卡"))
            } else {
                Toast.makeText(activity, "保存微卡失败，请重试", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            android.util.Log.w("DetailPosterExporter", "生成锁屏微卡失败", e)
            Toast.makeText(activity, "生成微卡异常: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
}
