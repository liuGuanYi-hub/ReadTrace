package com.example.readtrace.util

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PixelAvatarHelperTest {

    private val allowedChars = setOf('.', 'c', 'o', 'p', 's', 'a', 'h')

    @Test
    fun allPresetAvatarsHaveValid16x16Sprites() {
        val presetKeys = CuratorAccountKeys.keys()
        assertEquals(12, presetKeys.size)
        assertEquals(presetKeys.toSet(), PixelAvatarHelper.SPRITES.keys)

        PixelAvatarHelper.SPRITES.forEach { (key, rows) ->
            assertEquals("Sprite $key must have 16 rows", PixelAvatarHelper.GRID_SIZE, rows.size)
            rows.forEachIndexed { rowIdx, row ->
                assertEquals(
                    "Sprite $key row $rowIdx must have 16 cols",
                    PixelAvatarHelper.GRID_SIZE,
                    row.length,
                )
                row.forEach { ch ->
                    assertTrue(
                        "Sprite $key contains invalid pixel char '$ch'",
                        ch in allowedChars,
                    )
                }
            }
        }
    }

    @Test
    fun resolvesKeysLegacyGlyphsAndDeterministicFallback() {
        assertEquals("pixel_knight", PixelAvatarHelper.resolveKey("pixel_knight"))
        assertEquals("default_yue", PixelAvatarHelper.resolveKey("阅"))
        assertEquals("book_reader", PixelAvatarHelper.resolveKey("书"))
        assertEquals("film_director", PixelAvatarHelper.resolveKey("影"))
        assertEquals("vintage_turntable", PixelAvatarHelper.resolveKey("音"))
        assertEquals("pixel_knight", PixelAvatarHelper.resolveKey("游"))
        assertEquals("philosophy_owl", PixelAvatarHelper.resolveKey("枭"))
        assertEquals("aurora_prism", PixelAvatarHelper.resolveKey("月"))
        assertEquals("origami_bird", PixelAvatarHelper.resolveKey("叶"))
        assertEquals("default_yue", PixelAvatarHelper.resolveKey("", ""))

        val first = PixelAvatarHelper.resolveKey("未知昵称", "方源")
        val second = PixelAvatarHelper.resolveKey("未知昵称", "方源")
        assertEquals(first, second)
        assertTrue(first in PixelAvatarHelper.SPRITE_KEYS)
    }

    @Test
    fun palettesAndBitmapsWorkAcrossAllSixThemes() {
        val ctx = RuntimeEnvironment.getApplication()
        AppThemeStyle.values().forEach { style ->
            listOf(false, true).forEach { isDark ->
                PixelAvatarHelper.SPRITE_KEYS.forEach { key ->
                    val p = PixelAvatarHelper.resolvePalette(key, isDark = isDark, style = style)
                    assertEquals(0xFF, (p.bg ushr 24) and 0xFF)
                    assertEquals(0xFF, (p.primary ushr 24) and 0xFF)
                    assertEquals(0xFF, (p.accent ushr 24) and 0xFF)
                    assertEquals(0xFF, (p.ink ushr 24) and 0xFF)
                    assertNotEquals("bg and ink must differ for $key $style $isDark", p.bg, p.ink)
                }
            }
        }

        val bmp = PixelAvatarHelper.createBitmap(ctx, "philosophy_owl", sizePx = 96, cornerRadiusPx = 48f)
        assertEquals(96, bmp.width)
        assertEquals(96, bmp.height)
    }

    private object CuratorAccountKeys {
        fun keys(): List<String> = com.example.readtrace.model.CuratorAccount.PRESET_AVATARS.map { it.key }
    }
}
