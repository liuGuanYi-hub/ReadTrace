package com.example.readtrace.auth

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CuratorAvatarManagerTest {

    @Test
    fun computeCenterCropRectHandlesLandscapePortraitAndSquare() {
        assertEquals(
            CuratorAvatarManager.CropRect(left = 200, top = 0, size = 600),
            CuratorAvatarManager.computeCenterCropRect(1000, 600),
        )
        assertEquals(
            CuratorAvatarManager.CropRect(left = 0, top = 300, size = 800),
            CuratorAvatarManager.computeCenterCropRect(800, 1400),
        )
        assertEquals(
            CuratorAvatarManager.CropRect(left = 0, top = 0, size = 256),
            CuratorAvatarManager.computeCenterCropRect(256, 256),
        )
    }

    @Test
    fun computeSampleSizeProducesPowerOfTwoDownsampling() {
        assertEquals(1, CuratorAvatarManager.computeSampleSize(300, 300, 256))
        assertEquals(2, CuratorAvatarManager.computeSampleSize(1200, 1600, 256))
        assertEquals(4, CuratorAvatarManager.computeSampleSize(3000, 4000, 256))
        assertEquals(8, CuratorAvatarManager.computeSampleSize(6000, 8000, 256))
    }

    @Test
    fun decodeAndCompressBytesReturnsValidJpegEvenWhenJustDecodeBoundsReturnsNull() {
        val src = Bitmap.createBitmap(320, 200, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(223, 178, 92))
        }
        val pngBytes = ByteArrayOutputStream().use { out ->
            assertTrue(src.compress(Bitmap.CompressFormat.PNG, 100, out))
            out.toByteArray()
        }
        src.recycle()

        val jpeg = CuratorAvatarManager.decodeAndCompressBytes(pngBytes)
        assertNotNull("inJustDecodeBounds=true 返回 null 不应提前退出，必须成功输出压缩 JPEG", jpeg)
        assertTrue(jpeg!!.size <= CuratorAvatarManager.MAX_UPLOAD_BYTES)
        assertEquals(0xFF.toByte(), jpeg[0])
        assertEquals(0xD8.toByte(), jpeg[1])
    }
}
