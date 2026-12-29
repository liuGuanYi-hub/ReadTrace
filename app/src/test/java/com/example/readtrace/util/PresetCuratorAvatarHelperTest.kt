package com.example.readtrace.util

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import com.example.readtrace.R
import com.example.readtrace.auth.CuratorAvatarManager
import com.example.readtrace.community.repository.CommunityRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PresetCuratorAvatarHelperTest {

    @Test
    fun allBuiltInAndRemoteTestCuratorsResolveToDistinctDrawables() {
        assertEquals(7, PresetCuratorAvatarHelper.ALL_PRESET_DRAWABLES.size)
        assertEquals(R.drawable.avatar_curator_linjian, PresetCuratorAvatarHelper.resolveDrawableRes("林间"))
        assertEquals(R.drawable.avatar_curator_linjian, PresetCuratorAvatarHelper.resolveDrawableRes(" 林栖阁主 "))
        assertEquals(R.drawable.avatar_curator_mobai, PresetCuratorAvatarHelper.resolveDrawableRes("墨白"))
        assertEquals(R.drawable.avatar_curator_mobai, PresetCuratorAvatarHelper.resolveDrawableRes("墨白书童"))
        assertEquals(R.drawable.avatar_curator_qiushui, PresetCuratorAvatarHelper.resolveDrawableRes("秋水"))
        assertEquals(R.drawable.avatar_curator_qiushui, PresetCuratorAvatarHelper.resolveDrawableRes("秋水寻光"))
        assertEquals(R.drawable.avatar_curator_ahai, PresetCuratorAvatarHelper.resolveDrawableRes("阿海"))
        assertEquals(R.drawable.avatar_curator_ahai, PresetCuratorAvatarHelper.resolveDrawableRes("沧海一粟"))
        assertEquals(R.drawable.avatar_curator_achuan, PresetCuratorAvatarHelper.resolveDrawableRes("阿川"))
        assertEquals(R.drawable.avatar_curator_wanfeng, PresetCuratorAvatarHelper.resolveDrawableRes("晚风"))
        assertEquals(R.drawable.avatar_curator_yehang, PresetCuratorAvatarHelper.resolveDrawableRes("夜航灯塔"))
        assertNull(PresetCuratorAvatarHelper.resolveDrawableRes("未知书友"))
        assertNull(PresetCuratorAvatarHelper.resolveDrawableRes("   "))

        val ctx = RuntimeEnvironment.getApplication()
        PresetCuratorAvatarHelper.ALL_PRESET_DRAWABLES.forEach { resId ->
            assertNotNull("Drawable $resId must load cleanly", androidx.core.content.ContextCompat.getDrawable(ctx, resId))
        }
    }

    @Test
    fun avatarPriorityKeepsUploadedPhotoHighestAndPresetAbovePixel() {
        val ctx = RuntimeEnvironment.getApplication()
        CuratorAvatarManager.clearLocalAvatar(ctx)
        try {
            // 1. 内置测试用户（非本人）优先使用专属插画头像而非像素头像
            val presetDrawable = PresetCuratorAvatarHelper.resolveCommunityAvatarDrawable(
                context = ctx,
                isOwnEntry = false,
                rawKeyOrGlyph = "星",
                authorName = "林间",
                pixelSizeDp = 36,
            ) as BitmapDrawable
            val expectedLinjian = androidx.core.content.ContextCompat.getDrawable(
                ctx,
                R.drawable.avatar_curator_linjian,
            ) as BitmapDrawable
            val pixelLinjian = PixelAvatarHelper.createCircularDrawable(ctx, "星", "林间", 36) as BitmapDrawable
            assertEquals(expectedLinjian.bitmap.width, presetDrawable.bitmap.width)
            assertEquals(expectedLinjian.bitmap.height, presetDrawable.bitmap.height)
            assertTrue("Preset curator avatar should match avatar_curator_linjian", presetDrawable.bitmap.sameAs(expectedLinjian.bitmap))
            assertFalse("Preset curator avatar should differ from pixel fallback", presetDrawable.bitmap.sameAs(pixelLinjian.bitmap))

            // 2. 未知远端策展人回退到像素头像
            val fallbackDrawable = PresetCuratorAvatarHelper.resolveCommunityAvatarDrawable(
                context = ctx,
                isOwnEntry = false,
                rawKeyOrGlyph = "🛰️",
                authorName = "未知远端策展人",
                pixelSizeDp = 36,
            ) as BitmapDrawable
            val expectedPixel = PixelAvatarHelper.createCircularDrawable(ctx, "🛰️", "未知远端策展人", 36) as BitmapDrawable
            assertEquals(
                expectedPixel.bitmap.getPixel(expectedPixel.bitmap.width / 2, expectedPixel.bitmap.height / 2),
                fallbackDrawable.bitmap.getPixel(fallbackDrawable.bitmap.width / 2, fallbackDrawable.bitmap.height / 2),
            )
            assertTrue(fallbackDrawable.bitmap.sameAs(expectedPixel.bitmap))

            // 3. 用户本人发布（未上传照片）即使撞名「林间」也应保留所选像素头像
            val ownPixel = PresetCuratorAvatarHelper.resolveCommunityAvatarDrawable(
                context = ctx,
                isOwnEntry = true,
                rawKeyOrGlyph = "philosophy_owl",
                authorName = "林间",
                pixelSizeDp = 36,
            ) as BitmapDrawable
            val expectedOwl = PixelAvatarHelper.createCircularDrawable(ctx, "philosophy_owl", "林间", 36) as BitmapDrawable
            assertEquals(
                expectedOwl.bitmap.getPixel(expectedOwl.bitmap.width / 2, expectedOwl.bitmap.height / 2),
                ownPixel.bitmap.getPixel(ownPixel.bitmap.width / 2, ownPixel.bitmap.height / 2),
            )
            assertTrue(ownPixel.bitmap.sameAs(expectedOwl.bitmap))

            // 4. 用户本人上传自定义照片后，照片优先级最高（96x96 与像素兜底 64x64 尺寸不同，避免 Legacy Shadow 全 0 混淆）
            val customColor = Color.rgb(210, 48, 66)
            val src = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply { eraseColor(customColor) }
            val jpegBytes = ByteArrayOutputStream().use { out ->
                src.compress(Bitmap.CompressFormat.JPEG, 95, out)
                out.toByteArray()
            }
            src.recycle()
            CuratorAvatarManager.saveLocalBytes(ctx, jpegBytes)

            val ownPhoto = PresetCuratorAvatarHelper.resolveCommunityAvatarDrawable(
                context = ctx,
                isOwnEntry = true,
                rawKeyOrGlyph = "philosophy_owl",
                authorName = "林间",
                pixelSizeDp = 36,
            ) as BitmapDrawable
            val loadedAvatar = CuratorAvatarManager.loadAvatarBitmap(ctx)
            assertNotNull("Saved custom avatar must decode cleanly", loadedAvatar)
            val expectedCircular = CuratorAvatarManager.createCircularBitmap(loadedAvatar!!)
            assertEquals(96, expectedCircular.width)
            assertEquals(expectedCircular.width, ownPhoto.bitmap.width)
            assertEquals(expectedCircular.height, ownPhoto.bitmap.height)
            assertTrue("Custom photo avatar should match circular uploaded bitmap", ownPhoto.bitmap.sameAs(expectedCircular))
            assertFalse("Custom photo avatar should override pixel fallback", ownPhoto.bitmap.sameAs(ownPixel.bitmap))
            assertFalse("Custom photo avatar should override preset curator avatar", ownPhoto.bitmap.sameAs(presetDrawable.bitmap))
        } finally {
            CuratorAvatarManager.clearLocalAvatar(ctx)
        }
    }

    @Test
    fun linjianSeedExhibitionAndCommentUseConsistentFallbackKey() {
        CommunityRepository.resetForTest()
        val ex = CommunityRepository.getExhibitionById("ex-001")
        val comment = CommunityRepository.getComments("ex-001").firstOrNull { it.id == "c-2" }
        assertNotNull(ex)
        assertNotNull(comment)
        assertEquals("林间", ex!!.authorName)
        assertEquals("林间", comment!!.userName)
        assertEquals(ex.authorAvatar, comment.userAvatar)
    }
}
