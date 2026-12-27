package com.example.readtrace.auth

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Log
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer

/**
 * 策展人自定义头像管理器：
 * - 零额外依赖：使用 Android 原生 `BitmapFactory` + `ExifInterface`；
 * - 客户端统一居中裁切为 256×256 并压缩为 ≤ 256 KB 的 JPEG；
 * - 离线优先：本地保存至 `filesDir/curator_avatar.jpg`，登录云端后自动与 `/auth/avatar` 双向同步。
 */
object CuratorAvatarManager {

    const val AVATAR_SIZE_PX = 256
    const val MAX_UPLOAD_BYTES = 262_144
    private const val FILE_NAME = "curator_avatar.jpg"
    private const val PREFS_NAME = "readtrace_curator_avatar"
    private const val KEY_LOCAL_UPDATED_AT = "local_avatar_updated_at"
    private const val INITIAL_QUALITY = 86
    private const val MIN_QUALITY = 45

    private val cacheLock = Any()

    @Volatile
    private var cachedBitmap: Bitmap? = null

    @Volatile
    private var cachedStamp: Long = -1L

    data class CropRect(val left: Int, val top: Int, val size: Int)

    /** 计算最大居中正方形裁剪区域（纯 JVM 可单测） */
    internal fun computeCenterCropRect(width: Int, height: Int): CropRect {
        val safeW = width.coerceAtLeast(1)
        val safeH = height.coerceAtLeast(1)
        val size = minOf(safeW, safeH)
        return CropRect(
            left = (safeW - size) / 2,
            top = (safeH - size) / 2,
            size = size,
        )
    }

    /** 计算降采样系数（2 的幂），避免大图直接 OOM（纯 JVM 可单测） */
    internal fun computeSampleSize(width: Int, height: Int, targetPx: Int = AVATAR_SIZE_PX): Int {
        val minEdge = minOf(width, height).coerceAtLeast(1)
        val wanted = (targetPx * 2).coerceAtLeast(1)
        var sample = 1
        while (minEdge / (sample * 2) >= wanted) {
            sample *= 2
        }
        return sample
    }

    fun avatarFile(context: Context): File = File(context.applicationContext.filesDir, FILE_NAME)

    fun hasLocalAvatar(context: Context): Boolean {
        val file = avatarFile(context)
        return file.exists() && file.length() > 0L
    }

    fun localUpdatedAt(context: Context): Long =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(KEY_LOCAL_UPDATED_AT, 0L)

    fun loadAvatarBitmap(context: Context): Bitmap? {
        val file = avatarFile(context)
        if (!file.exists() || file.length() <= 0L) {
            synchronized(cacheLock) {
                cachedBitmap = null
                cachedStamp = -1L
            }
            return null
        }
        val stamp = file.lastModified() * 31L + file.length()
        synchronized(cacheLock) {
            val current = cachedBitmap
            if (current != null && !current.isRecycled && cachedStamp == stamp) {
                return current
            }
            val decoded = runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
            cachedBitmap = decoded
            cachedStamp = if (decoded != null) stamp else -1L
            return decoded
        }
    }

    fun saveLocalBytes(context: Context, bytes: ByteArray, updatedAtMs: Long = System.currentTimeMillis()): Boolean {
        val appContext = context.applicationContext
        if (bytes.isEmpty() || bytes.size > MAX_UPLOAD_BYTES) return false
        val target = avatarFile(appContext)
        val tmp = File(target.parentFile, "$FILE_NAME.tmp")
        return runCatching {
            target.parentFile?.mkdirs()
            FileOutputStream(tmp).use { it.write(bytes) }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_LOCAL_UPDATED_AT, updatedAtMs)
                .apply()
            synchronized(cacheLock) {
                cachedBitmap = null
                cachedStamp = -1L
            }
            CuratorAccountManager.getInstance(appContext).notifyAvatarChanged()
            true
        }.getOrElse {
            runCatching { tmp.delete() }
            false
        }
    }

    fun clearLocalAvatar(context: Context) {
        val appContext = context.applicationContext
        runCatching { avatarFile(appContext).delete() }
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_LOCAL_UPDATED_AT)
            .apply()
        synchronized(cacheLock) {
            cachedBitmap = null
            cachedStamp = -1L
        }
        CuratorAccountManager.getInstance(appContext).notifyAvatarChanged()
    }

    private const val MAX_SOURCE_BYTES = 16 * 1024 * 1024
    private const val TAG = "CuratorAvatarManager"

    /** 读取相册图片 Uri → 单次读入内存（兼容 Android 16 Photo Picker）→ 纠正旋转 → 居中裁切 256×256 JPEG */
    fun decodeAndCompressAvatar(context: Context, uri: Uri): ByteArray? {
        val resolver = context.contentResolver
        return runCatching {
            val rawBytes = resolver.openInputStream(uri)?.use { stream ->
                readBounded(stream, MAX_SOURCE_BYTES)
            } ?: return null
            if (rawBytes.isEmpty()) return null
            decodeAndCompressBytes(rawBytes)
        }.onFailure {
            Log.w(TAG, "decodeAndCompressAvatar failed for $uri", it)
        }.getOrNull()
    }

    /** 解码并裁切压缩原始图片字节数组（不依赖 Uri 重开，可单测覆盖完整链路） */
    internal fun decodeAndCompressBytes(rawBytes: ByteArray): ByteArray? {
        return runCatching {
            if (rawBytes.isEmpty()) return null

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            // 注意：inJustDecodeBounds = true 时 decodeByteArray/decodeStream 契约恒返回 null，只能检查 outWidth/outHeight
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)

            val sampled: Bitmap
            val orientation: Int
            if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                orientation = runCatching {
                    ExifInterface(ByteArrayInputStream(rawBytes)).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL,
                    )
                }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, AVATAR_SIZE_PX)
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                sampled = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                    ?: return null
            } else {
                // 兼容 HEIC/AVIF 等 BitmapFactory 无法直接探测尺寸的格式（ImageDecoder 自动处理 EXIF 旋转）
                orientation = ExifInterface.ORIENTATION_NORMAL
                sampled = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(rawBytes))) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val sample = computeSampleSize(info.size.width, info.size.height, AVATAR_SIZE_PX)
                    if (sample > 1) decoder.setTargetSampleSize(sample)
                }
            }

            val oriented = applyExifOrientation(sampled, orientation)
            if (oriented !== sampled) sampled.recycle()

            val crop = computeCenterCropRect(oriented.width, oriented.height)
            val square = Bitmap.createBitmap(oriented, crop.left, crop.top, crop.size, crop.size)
            if (square !== oriented) oriented.recycle()

            val scaled = if (square.width != AVATAR_SIZE_PX || square.height != AVATAR_SIZE_PX) {
                Bitmap.createScaledBitmap(square, AVATAR_SIZE_PX, AVATAR_SIZE_PX, true).also {
                    if (it !== square) square.recycle()
                }
            } else {
                square
            }

            try {
                compressJpegUnderLimit(scaled, MAX_UPLOAD_BYTES)
            } finally {
                scaled.recycle()
            }
        }.onFailure {
            Log.w(TAG, "decodeAndCompressBytes failed", it)
        }.getOrNull()
    }

    private fun readBounded(stream: java.io.InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream(minOf(64 * 1024, maxBytes))
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun compressJpegUnderLimit(bitmap: Bitmap, maxBytes: Int): ByteArray? {
        var quality = INITIAL_QUALITY
        while (quality >= MIN_QUALITY) {
            val out = ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)) return null
            val bytes = out.toByteArray()
            if (bytes.size <= maxBytes) return bytes
            quality -= 10
        }
        return null
    }

    private fun applyExifOrientation(src: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return src
        }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }

    /** 生成透明底圆形裁切头像 Bitmap（供社区卡片与留言区单 View 零套娃展示本人头像） */
    fun createCircularBitmap(source: Bitmap): Bitmap {
        val size = minOf(source.width, source.height).coerceAtLeast(1)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        val radius = size / 2f
        canvas.drawCircle(radius, radius, radius, paint)
        paint.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_IN)
        val left = (source.width - size) / 2
        val top = (source.height - size) / 2
        canvas.drawBitmap(source, android.graphics.Rect(left, top, left + size, top + size), android.graphics.Rect(0, 0, size, size), paint)
        return out
    }
}
