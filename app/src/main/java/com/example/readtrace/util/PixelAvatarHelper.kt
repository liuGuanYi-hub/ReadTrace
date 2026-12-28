package com.example.readtrace.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import com.example.readtrace.model.CuratorAccount
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * 零外部依赖的 16×16 复古像素头像生成器。
 *
 * - 内置 12 款与 [CuratorAccount.PRESET_AVATARS] 一一对应的 16×16 像素精灵；
 * - 配色随全局 6 套 [AppThemeStyle] 与日/夜间模式自动协调，保持克制书卷气；
 * - 最近邻放大（isFilterBitmap = false）保证边缘如老式掌机/画刊版画般锐利；
 * - 兼容历史上持久化为单个汉字的社区展厅/留言头像字段，统一映射为确定性像素头像。
 */
object PixelAvatarHelper {

    const val GRID_SIZE = 16

    /** 纯 JVM 可单测的像素精灵定义：16 行 × 16 列 */
    internal data class SpritePalette(
        val bg: Int,
        val bgCorner: Int,
        val primary: Int,
        val secondary: Int,
        val accent: Int,
        val highlight: Int,
        val ink: Int,
    )

    internal val SPRITE_KEYS: List<String> = listOf(
        "default_yue",
        "book_reader",
        "film_director",
        "vintage_turntable",
        "pixel_knight",
        "scroll_scholar",
        "sakura_otaku",
        "philosophy_owl",
        "aurora_prism",
        "origami_bird",
        "time_capsule",
        "coffee_cup",
    )

    /**
     * 像素字符含义：
     * `.` 背景   `c` 四角/底纹   `o` 轮廓/深墨
     * `p` 主体   `s` 次体/阴影   `a` 点缀色   `h` 高光/纸白
     */
    internal val SPRITES: Map<String, List<String>> = mapOf(
        // 1. 打开的精装书 + 金色书签（默认）
        "default_yue" to listOf(
            "................",
            "................",
            "................",
            "..oooooooooooo..",
            ".ohhhhhoahhhhho.",
            ".ohppphohppphho.",
            ".ohhhhhoahhhhho.",
            ".ohppphohppphho.",
            ".ohhhhhoahhhhho.",
            ".ohppphohhhhhho.",
            ".ohhhhhoahhhhho.",
            ".osssssosssssso.",
            "..oooooooooooo..",
            ".......ooa......",
            ".......a.a......",
            "................",
        ),
        // 2. 叠放典籍
        "book_reader" to listOf(
            "................",
            "................",
            "...oooooooooo...",
            "..oaaaaaaaaaao..",
            "..ohhhhhhhhhho..",
            "..oooooooooooo..",
            ".oooooooooooo...",
            "oppppppppppppo..",
            "ohhhhhhhhhhhho..",
            "oooooooooooooo..",
            "..ooooooooooooo.",
            ".osssssssssssso.",
            ".ohhhhhhhhhhhho.",
            "..oooooooooooo..",
            "................",
            "................",
        ),
        // 3. 复古场记板
        "film_director" to listOf(
            "................",
            "................",
            "..oooooooooooo..",
            ".oohhoohhoohhoo.",
            ".ohhoohhoohhooo.",
            "..oooooooooooo..",
            "..osssssssssso..",
            "..oohhhhhhhhoo..",
            "..ospppsssppoo..",
            "..osssssssssso..",
            "..oshhhhhhhhso..",
            "..osssaaaassso..",
            "..osssssssssso..",
            "..oooooooooooo..",
            "................",
            "................",
        ),
        // 4. 黑胶唱片
        "vintage_turntable" to listOf(
            "................",
            ".....oooooo.....",
            "...ooossssooo...",
            "..oosssoosssoo..",
            ".oosssoooosssoo.",
            ".osssoaaaaoosso.",
            ".ossoahhhhaosso.",
            ".ossoahoohaosso.",
            ".ossoahoohaosso.",
            ".ossoahhhhaosso.",
            ".osssoaaaaoosso.",
            ".oosssoooosssoo.",
            "..oosssoosssoo..",
            "...ooossssooo...",
            ".....oooooo.....",
            "................",
        ),
        // 5. 复古掌机手柄
        "pixel_knight" to listOf(
            "................",
            "................",
            "................",
            "...oooooooooo...",
            "..oppppppppppo..",
            ".oppohppppahppo.",
            ".opooohppahhppo.",
            ".oppohppppahppo.",
            ".oppppppppppppo.",
            ".opppoooooopppo.",
            ".oppoosssssoopo.",
            "..oo........oo..",
            "................",
            "................",
            "................",
            "................",
        ),
        // 6. 墨水瓶与羽毛笔
        "scroll_scholar" to listOf(
            "................",
            "..........ooo...",
            ".........ohhho..",
            "........ohhpho..",
            ".......ohhpho...",
            "......ohhppho...",
            ".....ohhoooo....",
            "....ohooo.......",
            "...ooo..oooo....",
            "........osoo....",
            ".......oppppo...",
            ".......opahpo...",
            ".......oppppo...",
            ".......osssso...",
            "........oooo....",
            "................",
        ),
        // 7. 克制五瓣樱花（花瓣粉白、花蕊金黄）
        "sakura_otaku" to listOf(
            "................",
            "......oooo......",
            ".....ohpppo.....",
            ".....oppppo.....",
            "..oo..oppo..oo..",
            ".oppo..oo..oppo.",
            ".ophppoaaooppph.",
            "..oppaoaaaoppo..",
            "...oooaaoooo....",
            "...opphppphpo...",
            "..oppph..ohppo..",
            "..opppo..opppo..",
            "...ooo....ooo...",
            "................",
            "................",
            "................",
        ),
        // 8. 守夜猫头鹰（双耳与双眼对称）
        "philosophy_owl" to listOf(
            "................",
            "..oo........oo..",
            "..opoooooooooo..",
            "..opppsssspppo..",
            "..opohhoohhopo..",
            "..opohaoohahpo..",
            "..opohhoohhopo..",
            "..opppoaaopppo..",
            "..osssooosssso..",
            "..osppppppppso..",
            "..osspahhapsso..",
            "..osspphhppsso..",
            "...osssssssso...",
            "....oaa..aao....",
            "................",
            "................",
        ),
        // 9. 新月与微星
        "aurora_prism" to listOf(
            "................",
            "...........h....",
            "..........hah...",
            "......oo...h....",
            "....oohao.......",
            "...ohhaao.......",
            "..ohhaaao..o....",
            "..ohaaao..oha...",
            "..ohaaao...o....",
            "..ohhaaao.......",
            "...ohhaaaoo.....",
            "....oohaaaaoo...",
            "......oooooo....",
            "...h............",
            "................",
            "................",
        ),
        // 10. 折纸飞鹤
        "origami_bird" to listOf(
            "................",
            "..........oo....",
            ".........ohao...",
            "........ohho....",
            ".......ohho.....",
            "..oo...ohho.....",
            ".ohho.ohhso..o..",
            ".ohhhohhsssooho.",
            "..ohhhhsssshhho.",
            "...ohsssssssho..",
            "....ossssssso...",
            ".....osssso.....",
            "....ohho.oo.....",
            "...ohho.........",
            "................",
            "................",
        ),
        // 11. 古铜沙漏
        "time_capsule" to listOf(
            "................",
            "..oooooooooooo..",
            "..oaaaaaaaaaao..",
            "...oohhhhhhoo...",
            "...ohhaaaahho...",
            "....ohaaaaho....",
            ".....ohaaho.....",
            "......oaho......",
            "......oaho......",
            ".....oh..ho.....",
            "....ohhaahho....",
            "...ohhaaaahho...",
            "...oohaaaaaho...",
            "..oaaaaaaaaaao..",
            "..oooooooooooo..",
            "................",
        ),
        // 12. 温热茶杯
        "coffee_cup" to listOf(
            "................",
            ".....h...h......",
            "....h...h.......",
            ".....h...h......",
            "................",
            "..oooooooooo....",
            "..ohhhhhhhhhooo.",
            "..ohppppppphoho.",
            "..ohppppppphoho.",
            "..ohppaaapphooo.",
            "..ohsssssssho...",
            "..ossssssssso...",
            "...ooooooooo....",
            "..ooooooooooo...",
            "..oaaaaaaaaao...",
            "................",
        ),
    )

    private val LEGACY_CHAR_TO_KEY: Map<String, String> = mapOf(
        "阅" to "default_yue",
        "书" to "book_reader",
        "影" to "film_director",
        "音" to "vintage_turntable",
        "游" to "pixel_knight",
        "记" to "scroll_scholar",
        "樱" to "sakura_otaku",
        "枭" to "philosophy_owl",
        "光" to "aurora_prism",
        "羽" to "origami_bird",
        "时" to "time_capsule",
        "茶" to "coffee_cup",
        // 社区内置展厅与留言的旧单字映射
        "叶" to "origami_bird",
        "草" to "sakura_otaku",
        "星" to "aurora_prism",
        "月" to "aurora_prism",
        "海" to "aurora_prism",
        "灯" to "time_capsule",
        "画" to "scroll_scholar",
        "川" to "origami_bird",
    )

    private val bitmapCache = ConcurrentHashMap<String, Bitmap>()

    /**
     * 将任意 key / 旧单字印记 / 作者名稳定解析为 12 款精灵 key 之一（绝不返回空或单字）。
     */
    fun resolveKey(rawKeyOrGlyph: String?, fallbackSeed: String = ""): String {
        val raw = rawKeyOrGlyph?.trim().orEmpty()
        if (raw in SPRITES) return raw
        LEGACY_CHAR_TO_KEY[raw]?.let { return it }
        val seed = fallbackSeed.trim().ifEmpty { raw }
        if (seed.isEmpty()) return SPRITE_KEYS[0]
        return SPRITE_KEYS[abs(seed.hashCode()) % SPRITE_KEYS.size]
    }

    /** 按大主题、日夜模式与精灵序号生成克制、高辨识度的复古像素调色板 */
    internal fun resolvePalette(
        key: String,
        isDark: Boolean,
        style: AppThemeStyle,
    ): SpritePalette {
        val spriteIdx = SPRITE_KEYS.indexOf(key).coerceAtLeast(0)
        // 每款精灵有 4 组温和书卷底色轮换，避免广场同屏清一色同底
        val slot = spriteIdx % 4

        val (bg, corner) = when (style) {
            AppThemeStyle.MIST_BLUE -> if (isDark) {
                when (slot) {
                    0 -> 0xFF28231D.toInt() to 0xFF332C24.toInt()
                    1 -> 0xFF1F2A26.toInt() to 0xFF283731.toInt()
                    2 -> 0xFF2B2322.toInt() to 0xFF382D2B.toInt()
                    else -> 0xFF202731.toInt() to 0xFF29323E.toInt()
                }
            } else {
                when (slot) {
                    0 -> 0xFFEFE8DA.toInt() to 0xFFE5DAC4.toInt()
                    1 -> 0xFFE2EAE4.toInt() to 0xFFD4E0D8.toInt()
                    2 -> 0xFFEFE4E0.toInt() to 0xFFE3D2CC.toInt()
                    else -> 0xFFE2E8F0.toInt() to 0xFFD3DCE8.toInt()
                }
            }
            AppThemeStyle.MOSS -> if (isDark) {
                when (slot) {
                    0 -> 0xFF1E2922.toInt() to 0xFF27362C.toInt()
                    1 -> 0xFF262A20.toInt() to 0xFF313729.toInt()
                    2 -> 0xFF242B27.toInt() to 0xFF2E3832.toInt()
                    else -> 0xFF2A261E.toInt() to 0xFF363126.toInt()
                }
            } else {
                when (slot) {
                    0 -> 0xFFE3ECE2.toInt() to 0xFFD3E1D1.toInt()
                    1 -> 0xFFEBEBD9.toInt() to 0xFFDFDFC5.toInt()
                    2 -> 0xFFE0EAE5.toInt() to 0xFFD0DFD7.toInt()
                    else -> 0xFFF0E9DA.toInt() to 0xFFE4DAC4.toInt()
                }
            }
            AppThemeStyle.INK_PAPER -> if (isDark) {
                when (slot) {
                    0 -> 0xFF232323.toInt() to 0xFF2E2E2E.toInt()
                    1 -> 0xFF1F2124.toInt() to 0xFF2B2E33.toInt()
                    2 -> 0xFF262523.toInt() to 0xFF32302D.toInt()
                    else -> 0xFF222426.toInt() to 0xFF2E3134.toInt()
                }
            } else {
                when (slot) {
                    0 -> 0xFFEBEAE6.toInt() to 0xFFDFDDD7.toInt()
                    1 -> 0xFFE5E6E8.toInt() to 0xFFD8DADE.toInt()
                    2 -> 0xFFEEECE7.toInt() to 0xFFE2DFD8.toInt()
                    else -> 0xFFE6E6E2.toInt() to 0xFFDADAD4.toInt()
                }
            }
            AppThemeStyle.PRUSSIAN -> if (isDark) {
                when (slot) {
                    0 -> 0xFF2B2218.toInt() to 0xFF382C1F.toInt()
                    1 -> 0xFF29201A.toInt() to 0xFF362922.toInt()
                    2 -> 0xFF24241C.toInt() to 0xFF313126.toInt()
                    else -> 0xFF2E2219.toInt() to 0xFF3B2C21.toInt()
                }
            } else {
                when (slot) {
                    0 -> 0xFFF2E6D2.toInt() to 0xFFE7D6BB.toInt()
                    1 -> 0xFFF0DFD1.toInt() to 0xFFE4CCB8.toInt()
                    2 -> 0xFFECE6D3.toInt() to 0xFFDFD6BD.toInt()
                    else -> 0xFFF3E2CE.toInt() to 0xFFE7D0B6.toInt()
                }
            }
            AppThemeStyle.TERMINAL -> if (isDark) {
                when (slot) {
                    0 -> 0xFF102422.toInt() to 0xFF16322F.toInt()
                    1 -> 0xFF122129.toInt() to 0xFF192E3A.toInt()
                    2 -> 0xFF14261E.toInt() to 0xFF1C3529.toInt()
                    else -> 0xFF1A2128.toInt() to 0xFF232D37.toInt()
                }
            } else {
                when (slot) {
                    0 -> 0xFFDCEEEB.toInt() to 0xFFC7E3DF.toInt()
                    1 -> 0xFFDDE8EF.toInt() to 0xFFC7D9E4.toInt()
                    2 -> 0xFFDEF0E6.toInt() to 0xFFC8E3D4.toInt()
                    else -> 0xFFE1E8EE.toInt() to 0xFFCDD8E2.toInt()
                }
            }
            AppThemeStyle.AURORA -> if (isDark) {
                when (slot) {
                    0 -> 0xFF1E2236.toInt() to 0xFF282E47.toInt()
                    1 -> 0xFF1D2733.toInt() to 0xFF273545.toInt()
                    2 -> 0xFF262135.toInt() to 0xFF332D47.toInt()
                    else -> 0xFF1F2A33.toInt() to 0xFF293844.toInt()
                }
            } else {
                when (slot) {
                    0 -> 0xFFE3E7F5.toInt() to 0xFFD2D8EE.toInt()
                    1 -> 0xFFE0ECF2.toInt() to 0xFFCCE0EA.toInt()
                    2 -> 0xFFEAE5F3.toInt() to 0xFFDAD2E9.toInt()
                    else -> 0xFFE2ECF0.toInt() to 0xFFCFE0E7.toInt()
                }
            }
        }

        val (primary, secondary, accent) = when (key) {
            "default_yue" -> Triple(0xFF4A6B62.toInt(), 0xFFD3C7B2.toInt(), 0xFFC89646.toInt())
            "book_reader" -> Triple(0xFF53755B.toInt(), 0xFF8C6B4F.toInt(), 0xFFC88B44.toInt())
            "film_director" -> Triple(0xFF4C5663.toInt(), 0xFF6B7280.toInt(), 0xFFC47A42.toInt())
            "vintage_turntable" -> Triple(0xFF2D2B2A.toInt(), 0xFF484440.toInt(), 0xFFD4A254.toInt())
            "pixel_knight" -> Triple(0xFF4D6478.toInt(), 0xFF8C9AA6.toInt(), 0xFFC45B4D.toInt())
            "scroll_scholar" -> Triple(0xFF5C6B7C.toInt(), 0xFF4B5563.toInt(), 0xFFC89646.toInt())
            "sakura_otaku" -> Triple(0xFFC98A95.toInt(), 0xFF9F6773.toInt(), 0xFFD9A85B.toInt())
            "philosophy_owl" -> Triple(0xFF7B634E.toInt(), 0xFF5A483A.toInt(), 0xFFD4A24E.toInt())
            "aurora_prism" -> Triple(0xFF6D7B9B.toInt(), 0xFF4C5670.toInt(), 0xFFE2B862.toInt())
            "origami_bird" -> Triple(0xFF7A8B99.toInt(), 0xFFC8D2DC.toInt(), 0xFFC9795E.toInt())
            "time_capsule" -> Triple(0xFF8B6A47.toInt(), 0xFF6A4E33.toInt(), 0xFFD9AD5B.toInt())
            else -> Triple(0xFF8D6E52.toInt(), 0xFF6B523C.toInt(), 0xFFC29058.toInt())
        }

        val highlight = if (isDark) 0xFFF3EFE6.toInt() else 0xFFFFFDF9.toInt()
        val ink = when (style) {
            AppThemeStyle.TERMINAL -> if (isDark) 0xFF0A1413.toInt() else 0xFF152927.toInt()
            AppThemeStyle.AURORA -> if (isDark) 0xFF121521.toInt() else 0xFF23283A.toInt()
            else -> if (isDark) 0xFF141210.toInt() else 0xFF24211E.toInt()
        }
        val effectiveAccent = when {
            style == AppThemeStyle.TERMINAL && isDark -> 0xFF45D4B8.toInt()
            style == AppThemeStyle.INK_PAPER -> if (isDark) 0xFFD6D2C8.toInt() else 0xFF3E3B36.toInt()
            else -> accent
        }
        val effectivePrimary = if (style == AppThemeStyle.INK_PAPER) {
            if (isDark) 0xFF8E8A82.toInt() else 0xFF5A5650.toInt()
        } else {
            primary
        }

        return SpritePalette(
            bg = bg,
            bgCorner = corner,
            primary = effectivePrimary,
            secondary = secondary,
            accent = effectiveAccent,
            highlight = highlight,
            ink = ink,
        )
    }

    /** 构造 16×16 原始位图（无圆角裁切） */
    private fun createRawSpriteBitmap(key: String, palette: SpritePalette): Bitmap {
        val rows = SPRITES[key] ?: SPRITES.getValue(SPRITE_KEYS[0])
        val bmp = Bitmap.createBitmap(GRID_SIZE, GRID_SIZE, Bitmap.Config.ARGB_8888)
        for (y in 0 until GRID_SIZE) {
            val row = rows[y]
            for (x in 0 until GRID_SIZE) {
                val color = when (row[x]) {
                    'c' -> palette.bgCorner
                    'o' -> palette.ink
                    'p' -> palette.primary
                    's' -> palette.secondary
                    'a' -> palette.accent
                    'h' -> palette.highlight
                    else -> palette.bg
                }
                bmp.setPixel(x, y, color)
            }
        }
        return bmp
    }

    /**
     * 生成带圆角或正圆裁切的锐利像素头像位图。
     *
     * @param sizePx 输出像素边长
     * @param cornerRadiusPx 圆角半径（>= sizePx / 2f 时为正圆）
     */
    fun createBitmap(
        context: Context,
        rawKeyOrGlyph: String?,
        fallbackSeed: String = "",
        sizePx: Int = 96,
        cornerRadiusPx: Float = sizePx / 2f,
    ): Bitmap {
        val key = resolveKey(rawKeyOrGlyph, fallbackSeed)
        val isDark = ThemeHelper.isDarkMode(context)
        val style = ThemeHelper.getThemeStyle(context)
        val safeSize = sizePx.coerceIn(32, 256)
        val safeCorner = cornerRadiusPx.coerceIn(0f, safeSize / 2f)
        val cacheKey = "$key|${style.name}|$isDark|$safeSize|${safeCorner.toInt()}"
        bitmapCache[cacheKey]?.let { if (!it.isRecycled) return it }

        if (bitmapCache.size > 64) {
            bitmapCache.clear()
        }

        val palette = resolvePalette(key, isDark, style)
        val raw = createRawSpriteBitmap(key, palette)
        val out = Bitmap.createBitmap(safeSize, safeSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val clipPath = Path().apply {
            val rect = RectF(0f, 0f, safeSize.toFloat(), safeSize.toFloat())
            if (safeCorner >= safeSize / 2f - 0.5f) {
                addOval(rect, Path.Direction.CW)
            } else {
                addRoundRect(rect, safeCorner, safeCorner, Path.Direction.CW)
            }
        }
        canvas.save()
        canvas.clipPath(clipPath)
        val paint = Paint().apply {
            isFilterBitmap = false
            isAntiAlias = false
            isDither = false
        }
        canvas.drawBitmap(raw, Rect(0, 0, GRID_SIZE, GRID_SIZE), Rect(0, 0, safeSize, safeSize), paint)
        canvas.restore()
        raw.recycle()

        bitmapCache[cacheKey] = out
        return out
    }

    /** 生成正圆像素头像 Drawable（适合 TextView/View 背景与 ImageView） */
    fun createCircularDrawable(
        context: Context,
        rawKeyOrGlyph: String?,
        fallbackSeed: String = "",
        sizeDp: Int = 40,
    ): Drawable {
        val px = (sizeDp * context.resources.displayMetrics.density).toInt().coerceAtLeast(64)
        val bmp = createBitmap(context, rawKeyOrGlyph, fallbackSeed, sizePx = px, cornerRadiusPx = px / 2f)
        return BitmapDrawable(context.resources, bmp).apply {
            isFilterBitmap = false
        }
    }

    /** 生成指定圆角像素头像 Drawable（如通行证卡片随主题圆角联动） */
    fun createRoundedDrawable(
        context: Context,
        rawKeyOrGlyph: String?,
        fallbackSeed: String = "",
        sizePx: Int = 128,
        cornerRadiusPx: Float = sizePx / 2f,
    ): Drawable {
        val bmp = createBitmap(context, rawKeyOrGlyph, fallbackSeed, sizePx = sizePx, cornerRadiusPx = cornerRadiusPx)
        return BitmapDrawable(context.resources, bmp).apply {
            isFilterBitmap = false
        }
    }
}
