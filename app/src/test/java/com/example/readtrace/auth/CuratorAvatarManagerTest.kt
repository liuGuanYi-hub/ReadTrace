package com.example.readtrace.auth

import org.junit.Assert.assertEquals
import org.junit.Test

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
}
