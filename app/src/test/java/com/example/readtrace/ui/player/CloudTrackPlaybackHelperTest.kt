package com.example.readtrace.ui.player

import com.example.readtrace.model.AudioTrackItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudTrackPlaybackHelperTest {

    private fun track(title: String, uri: String) = AudioTrackItem(
        id = 1L,
        bookId = 1L,
        trackOrder = 0,
        title = title,
        fileUri = uri,
        durationMs = 0L,
    )

    @Test
    fun previewTrackClassificationAndLimits() {
        val t15 = track("晴る · 15s 试听", "https://example.com/15.mp3")
        val tVip = track("晴る · 30s VIP 试听", "https://example.com/30.mp3")
        val tFullHttp = track("晴る · 完整版", "https://example.com/full.mp3")
        val tLocal = track("黑胶转录", "content://media/audio/1")

        assertTrue(CloudTrackPlaybackHelper.isNeteasePreviewTrack(t15))
        assertTrue(CloudTrackPlaybackHelper.isOnlineCachedTrack(t15))
        assertFalse(CloudTrackPlaybackHelper.isVipPreviewTrack(t15))
        assertEquals(15_000L, CloudTrackPlaybackHelper.previewLimitFor(t15))

        assertTrue(CloudTrackPlaybackHelper.isNeteasePreviewTrack(tVip))
        assertTrue(CloudTrackPlaybackHelper.isVipPreviewTrack(tVip))
        assertEquals(30_000L, CloudTrackPlaybackHelper.previewLimitFor(tVip))

        assertFalse(CloudTrackPlaybackHelper.isNeteasePreviewTrack(tFullHttp))
        assertTrue(CloudTrackPlaybackHelper.isOnlineCachedTrack(tFullHttp))

        assertFalse(CloudTrackPlaybackHelper.isNeteasePreviewTrack(tLocal))
        assertFalse(CloudTrackPlaybackHelper.isOnlineCachedTrack(tLocal))
    }

    @Test
    fun formatMsAndPlaceholderLyricWorkDeterministically() {
        assertEquals("00:00", CloudTrackPlaybackHelper.formatMs(-500L))
        assertEquals("00:00", CloudTrackPlaybackHelper.formatMs(0L))
        assertEquals("03:45", CloudTrackPlaybackHelper.formatMs(225_000L))

        val a = CloudTrackPlaybackHelper.pickPlaceholderLyric("星河")
        val b = CloudTrackPlaybackHelper.pickPlaceholderLyric("星河")
        assertEquals(a, b)
        assertTrue(a.isNotBlank())
    }
}
