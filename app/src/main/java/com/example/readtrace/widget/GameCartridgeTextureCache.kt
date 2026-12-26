package com.example.readtrace.widget

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader

/**
 * 典藏游戏卡带四套材质程序化底纹缓存（自 GameCartridgePosterView 抽出）。
 *
 * 缓存不可变底纹 Bitmap（每种材质全局仅生成一次），调用方按需包装为自己的
 * [BitmapShader]，既避免 `onDraw` 反复分配，也避免多渲染实例并发修改 shader matrix。
 */
internal object GameCartridgeTextureCache {

    private const val TEXTURE_SIZE = 192
    private val bitmapCache = mutableMapOf<GameCartridgePosterView.TextureKind, Bitmap>()

    fun createShader(kind: GameCartridgePosterView.TextureKind): BitmapShader {
        val bmp = synchronized(bitmapCache) {
            bitmapCache.getOrPut(kind) { buildTextureBitmap(kind) }
        }
        return BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    private fun buildTextureBitmap(kind: GameCartridgePosterView.TextureKind): Bitmap {
        val size = TEXTURE_SIZE
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        var seed = when (kind) {
            GameCartridgePosterView.TextureKind.BRUSHED_METAL -> 101L
            GameCartridgePosterView.TextureKind.SMOKED_PCB -> 211L
            GameCartridgePosterView.TextureKind.MATTE_SPECKLE -> 307L
            GameCartridgePosterView.TextureKind.SAND_GRAIN -> 401L
        }
        fun nextRand(): Float {
            seed = (seed * 6364136223846793005L + 1442695040888963407L)
            return ((seed ushr 33) and 0x7FFFFFL).toFloat() / 0x7FFFFFL.toFloat()
        }

        when (kind) {
            GameCartridgePosterView.TextureKind.BRUSHED_METAL -> {
                for (y in 0 until size step 2) {
                    val v = nextRand()
                    p.strokeWidth = if (v > 0.7f) 1.4f else 0.9f
                    p.color = if (v > 0.5f) {
                        Color.argb((12 + v * 16).toInt(), 255, 255, 255)
                    } else {
                        Color.argb((10 + (0.5f - v) * 20).toInt(), 45, 58, 76)
                    }
                    c.drawLine(0f, y.toFloat(), size.toFloat(), y.toFloat(), p)
                }
            }

            GameCartridgePosterView.TextureKind.SMOKED_PCB -> {
                // 隐约电路板走线与过孔
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.6f
                p.color = Color.argb(24, 150, 190, 230)
                val lines = arrayOf(
                    floatArrayOf(18f, 0f, 18f, 64f, 44f, 90f, 44f, 192f),
                    floatArrayOf(84f, 0f, 84f, 42f, 118f, 76f, 118f, 138f, 98f, 158f, 98f, 192f),
                    floatArrayOf(152f, 0f, 152f, 96f, 134f, 114f, 134f, 192f),
                    floatArrayOf(0f, 48f, 38f, 48f, 60f, 70f, 192f, 70f),
                    floatArrayOf(0f, 146f, 62f, 146f, 82f, 126f, 192f, 126f),
                )
                lines.forEach { pts ->
                    val path = Path()
                    path.moveTo(pts[0], pts[1])
                    var idx = 2
                    while (idx < pts.size) {
                        path.lineTo(pts[idx], pts[idx + 1])
                        idx += 2
                    }
                    c.drawPath(path, p)
                }
                p.style = Paint.Style.FILL
                p.color = Color.argb(30, 175, 210, 245)
                arrayOf(
                    44f to 90f, 118f to 76f, 98f to 158f, 134f to 114f,
                    60f to 70f, 82f to 126f, 18f to 64f, 152f to 96f,
                ).forEach { (vx, vy) -> c.drawCircle(vx, vy, 2.8f, p) }
                // 微弱颗粒
                repeat(450) {
                    val x = nextRand() * size
                    val y = nextRand() * size
                    p.color = Color.argb((nextRand() * 14).toInt(), 210, 228, 250)
                    c.drawPoint(x, y, p)
                }
            }

            GameCartridgePosterView.TextureKind.MATTE_SPECKLE -> {
                repeat(900) {
                    val x = nextRand() * size
                    val y = nextRand() * size
                    val light = nextRand() > 0.55f
                    p.color = if (light) {
                        Color.argb((nextRand() * 16).toInt(), 255, 252, 242)
                    } else {
                        Color.argb((nextRand() * 13).toInt(), 92, 74, 52)
                    }
                    c.drawRect(x, y, x + 1.5f, y + 1.5f, p)
                }
            }

            GameCartridgePosterView.TextureKind.SAND_GRAIN -> {
                repeat(1200) {
                    val x = nextRand() * size
                    val y = nextRand() * size
                    val warm = nextRand() > 0.62f
                    p.color = if (warm) {
                        Color.argb((nextRand() * 20).toInt(), 228, 184, 118)
                    } else {
                        Color.argb((nextRand() * 18).toInt(), 0, 0, 0)
                    }
                    c.drawRect(x, y, x + 1.4f, y + 1.4f, p)
                }
            }
        }

        return bmp
    }
}
