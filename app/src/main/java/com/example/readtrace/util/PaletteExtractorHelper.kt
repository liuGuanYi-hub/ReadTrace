package com.example.readtrace.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import androidx.core.graphics.ColorUtils
import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * 封面色彩与沉浸海报主题引擎 (Palette & Full-Bleed Poster Theme Engine)
 * 采用轻量低内存缩放下采样 + 色彩直方图聚类，快速提取作品代表色，
 * 并生成整屏海报级高对比配色（自动区分亮底深字 / 深底浅字）。
 */
object PaletteExtractorHelper {

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val posterThemeCache = android.util.LruCache<String, DetailPosterTheme>(48)

    /** 同步读取已缓存的封面海报主题（复用时首帧即上色，零闪屏） */
    fun getCachedPosterTheme(coverPath: String?): DetailPosterTheme? {
        val key = coverPath?.trim().orEmpty()
        if (key.isEmpty()) return null
        return posterThemeCache.get(key)
    }

    data class PaletteResult(
        val primaryColor: Int,
        val secondaryColor: Int,
        val backgroundColor: Int,
        val isDarkTheme: Boolean,
    )

    /** 详情页全屏海报配色表：整页文字、发丝线、编号徽章、雷达与系统栏共用同一套对比度基准 */
    data class DetailPosterTheme(
        val canvasColor: Int,
        val canvasColorBottom: Int,
        val isLightCanvas: Boolean,
        val inkPrimary: Int,
        val inkSecondary: Int,
        val inkTertiary: Int,
        val dividerColor: Int,
        val chipStrokeColor: Int,
        val chipFillColor: Int,
        val accentBadgeBg: Int,
        val accentBadgeText: Int,
        val primaryButtonBg: Int,
        val primaryButtonText: Int,
        val dangerColor: Int,
        val radarWebColor: Int,
        val radarAxisColor: Int,
        val radarFillColor: Int,
        val radarStrokeColor: Int,
        val radarCompareColor: Int,
        val radarCompareFillColor: Int,
    )

    /**
     * 通过 CoverImageHelper 异步提取全源封面（本地文件 / 内置 assets / content:// / 网络缓存）的海报主题
     */
    fun extractPosterThemeAsync(
        context: Context,
        coverPath: String?,
        onResult: (DetailPosterTheme) -> Unit,
    ) {
        if (coverPath.isNullOrBlank()) {
            mainHandler.post { onResult(defaultPosterTheme(isNightFallback = false)) }
            return
        }
        val key = coverPath.trim()
        posterThemeCache.get(key)?.let { cached ->
            mainHandler.post { onResult(cached) }
            return
        }
        val appCtx = context.applicationContext
        CoverImageHelper.loadCoverBitmap(
            context = appCtx,
            path = coverPath,
            reqWidth = 96,
            reqHeight = 144,
        ) { bitmap ->
            AppExecutors.io.execute {
                val theme = if (bitmap != null && !bitmap.isRecycled) {
                    runCatching { extractPosterTheme(bitmap) }
                        .getOrDefault(defaultPosterTheme(isNightFallback = true))
                } else {
                    defaultPosterTheme(isNightFallback = true)
                }
                if (bitmap != null && !bitmap.isRecycled) {
                    posterThemeCache.put(key, theme)
                }
                mainHandler.post { onResult(theme) }
            }
        }
    }

    /** 默认中性海报主题（未加载到封面时兜底） */
    fun defaultPosterTheme(isNightFallback: Boolean): DetailPosterTheme =
        if (isNightFallback) {
            buildThemeFromCanvas(Color.parseColor("#131A1D"), Color.parseColor("#D8B05A"))
        } else {
            buildThemeFromCanvas(Color.parseColor("#ECEBE6"), Color.parseColor("#C88A2E"))
        }

    /** 从封面采样 Bitmap 推导整屏单色海报配色 */
    fun extractPosterTheme(bitmap: Bitmap): DetailPosterTheme {
        val sample = if (bitmap.width > 64 || bitmap.height > 96) {
            Bitmap.createScaledBitmap(bitmap, 48, 72, true)
        } else {
            bitmap
        }
        val shouldRecycle = sample !== bitmap
        return try {
            val width = sample.width
            val height = sample.height
            val pixels = IntArray(width * height)
            sample.getPixels(pixels, 0, width, 0, 0, width, height)

            val hsv = FloatArray(3)
            var darkCount = 0
            var lightNeutralCount = 0
            var vividCount = 0
            var sumVal = 0f

            // 按 18 个色相扇区聚合（20° 一档），同时累加重心饱和度与明度
            val hueWeights = FloatArray(18)
            val hueSatSum = FloatArray(18)
            val hueValSum = FloatArray(18)
            val hueCount = IntArray(18)

            // 二次量化兜底桶（用于判断主色系偏亮/偏暗）
            var totalR = 0L
            var totalG = 0L
            var totalB = 0L

            for (px in pixels) {
                val r = Color.red(px)
                val g = Color.green(px)
                val b = Color.blue(px)
                totalR += r
                totalG += g
                totalB += b

                Color.RGBToHSV(r, g, b, hsv)
                val h = hsv[0]
                val s = hsv[1]
                val v = hsv[2]
                sumVal += v

                if (v < 0.24f) darkCount++
                if (v > 0.84f && s < 0.16f) lightNeutralCount++

                if (s >= 0.20f && v in 0.14f..0.98f) {
                    vividCount++
                    val bin = ((h / 20f).toInt()).coerceIn(0, 17)
                    // 给鲜明但不死黑的颜色更高权重，让《上瘾》黄 / 《火旺》红都能准确胜出
                    val weight = (0.4f + s * 2.2f) * (0.45f + v * 0.65f)
                    hueWeights[bin] += weight
                    hueSatSum[bin] += s
                    hueValSum[bin] += v
                    hueCount[bin]++
                }
            }

            val total = pixels.size.coerceAtLeast(1)
            val darkRatio = darkCount.toFloat() / total
            val lightNeutralRatio = lightNeutralCount.toFloat() / total
            val vividRatio = vividCount.toFloat() / total
            val avgVal = sumVal / total

            // 找到权重最高的主色相，并尝试找一个反差足够大的次色相用于 01 高亮徽章
            var bestBin = -1
            var bestWeight = 0f
            for (i in 0 until 18) {
                if (hueWeights[i] > bestWeight) {
                    bestWeight = hueWeights[i]
                    bestBin = i
                }
            }

            val canvasColor: Int
            val accentHint: Int

            if (bestBin >= 0 && vividRatio >= 0.15f && hueCount[bestBin] > 0) {
                val domHue = (bestBin * 20f + 10f) % 360f
                val domSat = (hueSatSum[bestBin] / hueCount[bestBin]).coerceIn(0.22f, 0.90f)
                val domVal = (hueValSum[bestBin] / hueCount[bestBin]).coerceIn(0.15f, 0.98f)

                val isPinkRedOrMagenta = domHue >= 280f || domHue <= 25f
                val isWarmYellowOrLime = domHue in 38f..78f && domSat >= 0.40f && domVal >= 0.62f
                val isBrightPoster = !isPinkRedOrMagenta &&
                    (isWarmYellowOrLime || (domVal >= 0.72f && darkRatio < 0.30f && avgVal >= 0.52f))
                val isLightPastel = !isPinkRedOrMagenta &&
                    (domVal >= 0.58f && darkRatio < 0.25f && avgVal >= 0.58f)

                canvasColor = when {
                    isPinkRedOrMagenta -> {
                        // 红/粉/玫紫封面统一沉入深邃暗调（对标《人间椅子》深酒炭褐），杜绝整屏芭比粉/荧光紫
                        Color.HSVToColor(floatArrayOf(domHue, domSat.coerceIn(0.24f, 0.42f), 0.14f))
                    }
                    isWarmYellowOrLime -> {
                        // 对标《上瘾》：保留通透温暖的杂志明黄，适度收敛饱和度防刺眼
                        Color.HSVToColor(floatArrayOf(domHue, domSat.coerceIn(0.48f, 0.64f), domVal.coerceIn(0.90f, 0.95f)))
                    }
                    isBrightPoster || isLightPastel -> {
                        // 其余鲜明中浅色封面（蓝/绿/青/靛）：收紧饱和度营造克制的色纸质感，避免荧光糖果色
                        Color.HSVToColor(floatArrayOf(domHue, domSat.coerceIn(0.14f, 0.28f), 0.92f))
                    }
                    else -> {
                        // 深邃/浓烈暗调封面（如《火旺》《影之刃零》《进击的巨人》）：深色带色调的海报底
                        Color.HSVToColor(floatArrayOf(domHue, domSat.coerceIn(0.24f, 0.48f), 0.13f))
                    }
                }

                // 01 强调徽章色：亮黄配珊瑚红、亮蓝/绿配琥珀/朱红、深底配暖金/柔橙
                accentHint = pickEditorialAccent(domHue, isLightCanvasGuess = isBrightPoster || isLightPastel)
            } else {
                // 素色/黑白/高对比极简封面
                val isDarkCover = darkRatio > 0.36f || avgVal < 0.48f
                canvasColor = if (isDarkCover) {
                    Color.parseColor("#131A1D") // 对标《纳瓦尔宝典》深岩炭黑
                } else {
                    // 极轻微冷暖偏移的杂志纸色（对标《一个广告人的自白》）
                    val avgR = (totalR / total).toInt().coerceIn(0, 255)
                    val avgB = (totalB / total).toInt().coerceIn(0, 255)
                    if (avgB > avgR + 8) Color.parseColor("#E9ECEF") else Color.parseColor("#ECEBE6")
                }
                accentHint = if (isDarkCover) {
                    Color.parseColor("#D8B05A")
                } else {
                    if (lightNeutralRatio > 0.45f) Color.parseColor("#C78D32") else Color.parseColor("#C66B3D")
                }
            }

            buildThemeFromCanvas(canvasColor, accentHint)
        } finally {
            if (shouldRecycle && !sample.isRecycled) sample.recycle()
        }
    }

    private fun pickEditorialAccent(domHue: Float, isLightCanvasGuess: Boolean): Int {
        return if (isLightCanvasGuess) {
            when {
                domHue in 35f..95f -> Color.parseColor("#DC4636")   // 黄/绿纸底 → 珊瑚朱红
                domHue in 180f..255f -> Color.parseColor("#D95D39") // 浅蓝底 → 砖橘
                domHue in 0f..35f || domHue >= 325f -> Color.parseColor("#C44536") // 暖红/粉 → 深朱红
                else -> Color.parseColor("#B86B2B")                 // 其它 → 焦糖琥珀
            }
        } else {
            when {
                domHue in 340f..360f || domHue in 0f..25f -> Color.parseColor("#DFB25C") // 暗红底 → 暖金
                domHue in 185f..250f -> Color.parseColor("#E0A955")                      // 深海蓝 → 琥珀金
                domHue in 85f..170f -> Color.parseColor("#E2B35A")                       // 深苔绿 → 麦金
                else -> Color.parseColor("#D8B05A")                                      // 炭黑底 → 典藏金
            }
        }
    }

    private fun buildThemeFromCanvas(canvasColor: Int, preferredAccent: Int): DetailPosterTheme {
        // 按 WCAG 真实对比度比较深墨与柔白，杜绝中亮玫红/暖橙底误选低对比浅字
        val darkInkCandidate = ColorUtils.blendARGB(Color.parseColor("#161513"), canvasColor, 0.06f)
        val lightInkCandidate = ColorUtils.blendARGB(Color.parseColor("#F4F3EE"), canvasColor, 0.04f)
        val isLight = ColorUtils.calculateContrast(darkInkCandidate, canvasColor) >=
            ColorUtils.calculateContrast(lightInkCandidate, canvasColor)

        val hsv = FloatArray(3)
        Color.colorToHSV(canvasColor, hsv)
        // 底部极克制压暗 3%（近乎纯色整屏，只带来纸张/银幕自然微落差）
        val bottomHsv = hsv.clone()
        bottomHsv[2] = if (isLight) {
            (bottomHsv[2] - 0.035f).coerceAtLeast(0.72f)
        } else {
            (bottomHsv[2] - 0.03f).coerceAtLeast(0.05f)
        }
        val canvasBottom = Color.HSVToColor(bottomHsv)

        val inkPrimary = if (isLight) darkInkCandidate else lightInkCandidate
        val inkSecondary = ensureMinAlphaContrast(
            inkColor = inkPrimary,
            bgTop = canvasColor,
            bgBottom = canvasBottom,
            preferredAlpha = if (isLight) 0xC4 else 0xC6,
            minContrast = 4.5,
        )
        val inkTertiary = ensureMinAlphaContrast(
            inkColor = inkPrimary,
            bgTop = canvasColor,
            bgBottom = canvasBottom,
            preferredAlpha = if (isLight) 0x9E else 0x96,
            minContrast = 4.5,
        )
        val dividerColor = ColorUtils.setAlphaComponent(inkPrimary, if (isLight) 0x22 else 0x24)
        val chipStrokeColor = ColorUtils.setAlphaComponent(inkPrimary, if (isLight) 0x48 else 0x4A)
        val chipFillColor = ColorUtils.setAlphaComponent(inkPrimary, if (isLight) 0x10 else 0x16)

        val accentLum = ColorUtils.calculateLuminance(preferredAccent)
        val accentText = if (accentLum > 0.40) Color.parseColor("#171512") else Color.parseColor("#FFFFFF")

        // 主按钮在画布上清晰跳出，但不刺眼：亮底用深墨实底白字，深底用暖金/象牙实底深字
        val primaryBtnBg = if (isLight) inkPrimary else Color.parseColor("#F0EFEA")
        val primaryBtnText = if (isLight) Color.parseColor("#FFFFFF") else Color.parseColor("#141517")

        val dangerColor = if (isLight) Color.parseColor("#B92E27") else Color.parseColor("#FF7A70")

        // 雷达色：亮底用高对比强调色（避免浅色网线丢失），深底用暖金/高亮强调色
        val radarStroke = if (isLight) {
            if (ColorUtils.calculateContrast(preferredAccent, canvasColor) >= 2.2) preferredAccent else inkPrimary
        } else {
            preferredAccent
        }
        val radarFill = ColorUtils.setAlphaComponent(radarStroke, if (isLight) 0x38 else 0x44)
        val radarCompare = if (isLight) Color.parseColor("#2A5C8A") else Color.parseColor("#7AB8F5")
        val radarCompareFill = ColorUtils.setAlphaComponent(radarCompare, 0x30)

        return DetailPosterTheme(
            canvasColor = canvasColor,
            canvasColorBottom = canvasBottom,
            isLightCanvas = isLight,
            inkPrimary = inkPrimary,
            inkSecondary = inkSecondary,
            inkTertiary = inkTertiary,
            dividerColor = dividerColor,
            chipStrokeColor = chipStrokeColor,
            chipFillColor = chipFillColor,
            accentBadgeBg = preferredAccent,
            accentBadgeText = accentText,
            primaryButtonBg = primaryBtnBg,
            primaryButtonText = primaryBtnText,
            dangerColor = dangerColor,
            radarWebColor = ColorUtils.setAlphaComponent(inkPrimary, if (isLight) 0x28 else 0x30),
            radarAxisColor = ColorUtils.setAlphaComponent(inkPrimary, if (isLight) 0x1E else 0x26),
            radarFillColor = radarFill,
            radarStrokeColor = radarStroke,
            radarCompareColor = radarCompare,
            radarCompareFillColor = radarCompareFill,
        )
    }

    private fun ensureMinAlphaContrast(
        inkColor: Int,
        bgTop: Int,
        bgBottom: Int,
        preferredAlpha: Int,
        minContrast: Double,
    ): Int {
        var alpha = preferredAlpha.coerceIn(0, 255)
        while (alpha < 255) {
            val candidate = ColorUtils.setAlphaComponent(inkColor, alpha)
            val topContrast = ColorUtils.calculateContrast(ColorUtils.compositeColors(candidate, bgTop), bgTop)
            val bottomContrast = ColorUtils.calculateContrast(ColorUtils.compositeColors(candidate, bgBottom), bgBottom)
            if (min(topContrast, bottomContrast) >= minContrast) {
                return candidate
            }
            alpha = (alpha + 8).coerceAtMost(255)
        }
        return ColorUtils.setAlphaComponent(inkColor, 255)
    }

    /** 构建详情页全屏纯感渐变背景（上下仅 3% 微落差） */
    fun createPosterBackground(theme: DetailPosterTheme): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(theme.canvasColor, theme.canvasColorBottom),
        )
    }

    /**
     * 异步从图片文件路径提取调色板
     */
    fun extractFromPathAsync(
        imagePath: String?,
        onSuccess: (PaletteResult) -> Unit,
    ) {
        if (imagePath.isNullOrBlank()) {
            onSuccess(getDefaultFallbackPalette())
            return
        }

        AppExecutors.io.execute {
            val result = extractFromPath(imagePath)
            mainHandler.post { onSuccess(result) }
        }
    }

    /**
     * 同步提取（耗时一般 3~8ms）
     */
    fun extractFromPath(imagePath: String): PaletteResult {
        val file = File(imagePath)
        if (!file.exists() || !file.canRead()) {
            return getDefaultFallbackPalette()
        }

        return runCatching {
            val options = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            BitmapFactory.decodeFile(imagePath, options)

            // 下采样到 48x48 极小尺寸进行颜色提取，内存与耗时极低
            val targetSize = 48
            options.inSampleSize = calculateInSampleSize(options, targetSize, targetSize)
            options.inJustDecodeBounds = false
            options.inPreferredConfig = Bitmap.Config.RGB_565

            val sampledBitmap = BitmapFactory.decodeFile(imagePath, options)
                ?: return@runCatching getDefaultFallbackPalette()

            val palette = extractFromBitmap(sampledBitmap)
            if (!sampledBitmap.isRecycled) {
                sampledBitmap.recycle()
            }
            palette
        }.getOrDefault(getDefaultFallbackPalette())
    }

    /**
     * 从采样 Bitmap 中计算主要色彩
     */
    fun extractFromBitmap(bitmap: Bitmap): PaletteResult {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        var totalR = 0L
        var totalG = 0L
        var totalB = 0L
        var validCount = 0

        val colorBuckets = mutableMapOf<Int, Int>()

        for (pixel in pixels) {
            val r = Color.red(pixel)
            val g = Color.green(pixel)
            val b = Color.blue(pixel)

            // 过滤极度接近纯黑或纯白的高对比杂色
            val brightness = (0.299 * r + 0.587 * g + 0.114 * b)
            if (brightness < 20 || brightness > 240) continue

            // 色彩量化（取前 4 位高位）以合并相似颜色
            val quantized = Color.rgb(r and 0xF0, g and 0xF0, b and 0xF0)
            colorBuckets[quantized] = (colorBuckets[quantized] ?: 0) + 1

            totalR += r
            totalG += g
            totalB += b
            validCount++
        }

        if (validCount == 0 || colorBuckets.isEmpty()) {
            return getDefaultFallbackPalette()
        }

        // 挑选出现频次最高的两个主要色调
        val sortedColors = colorBuckets.toList().sortedByDescending { it.second }
        val primaryRaw = sortedColors.first().first
        val secondaryRaw = if (sortedColors.size > 1) sortedColors[1].first else sortedColors.first().first

        // 为深邃 UI 调优色彩（适度压暗并保留饱和度）
        val primary = tuneColorForAmbient(primaryRaw, targetAlpha = 0.55f)
        val secondary = tuneColorForAmbient(secondaryRaw, targetAlpha = 0.35f)
        val deepBackground = blendToDarkBase(primaryRaw)

        return PaletteResult(
            primaryColor = primary,
            secondaryColor = secondary,
            backgroundColor = deepBackground,
            isDarkTheme = true,
        )
    }

    /**
     * 构建双色极光漫射渐变 Drawable
     */
    fun createAuroraGradient(palette: PaletteResult): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                palette.primaryColor,
                palette.secondaryColor,
                palette.backgroundColor,
            ),
        ).apply {
            gradientType = GradientDrawable.LINEAR_GRADIENT
        }
    }

    private fun tuneColorForAmbient(color: Int, targetAlpha: Float): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        // 提升饱和度，限制明度为 0.30~0.60，营造电影感漫射氛围
        hsv[1] = min(1.0f, hsv[1] * 1.25f)
        hsv[2] = hsv[2].coerceIn(0.30f, 0.60f)
        val adjusted = Color.HSVToColor(hsv)
        val alphaInt = (targetAlpha.coerceIn(0f, 1f) * 255).toInt()
        return Color.argb(alphaInt, Color.red(adjusted), Color.green(adjusted), Color.blue(adjusted))
    }

    private fun blendToDarkBase(color: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        hsv[2] = 0.08f // 极暗底色 (8% 明度)
        return Color.HSVToColor(hsv)
    }

    private fun getDefaultFallbackPalette(): PaletteResult {
        return PaletteResult(
            primaryColor = Color.parseColor("#402B1B4D"),
            secondaryColor = Color.parseColor("#26192A4A"),
            backgroundColor = Color.parseColor("#0C0E14"),
            isDarkTheme = true,
        )
    }

    private fun calculateInSampleSize(
        options: BitmapFactory.Options,
        reqWidth: Int,
        reqHeight: Int,
    ): Int {
        val (height: Int, width: Int) = options.outHeight to options.outWidth
        var inSampleSize = 1
        if (height > reqHeight || width > reqWidth) {
            val halfHeight: Int = height / 2
            val halfWidth: Int = width / 2
            while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return max(1, inSampleSize)
    }
}