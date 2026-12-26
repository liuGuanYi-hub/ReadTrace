package com.example.readtrace.ui.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.example.readtrace.model.AudioTrackItem

/**
 * 音频焦点、拔耳机防外放（AUDIO_BECOMING_NOISY）与试听计时控制器。
 * 从 [com.example.readtrace.VinylCassettePlayerActivity] 抽离，集中管理生命周期释放顺序。
 */
class AudioFocusAndPreviewTimerController(
    private val context: Context,
    private val audioManager: AudioManager,
    private val handler: Handler,
    private val isPlayingProvider: () -> Boolean,
    private val onPauseForFocus: () -> Unit,
    private val onResumeForFocus: () -> Unit,
    private val onStopForFocusLoss: () -> Unit,
    private val onDuckVolumeChanged: (Float) -> Unit,
    private val currentTrackProvider: () -> AudioTrackItem?,
    private val onPreviewLimitReached: (limitSeconds: Int) -> Unit,
    private val onSeekPreviewToStart: () -> Unit,
) {
    private var audioFocusRequest: AudioFocusRequest? = null
    private var focusResumeOnGain = false
    private var duckedVolume = false
    private var noisyReceiverRegistered = false

    private var previewActive = false
    private var previewElapsedMs = 0L
    private var previewResumeAtMs = 0L

    private val previewStopRunnable = Runnable {
        if (!previewActive) return@Runnable
        previewActive = false
        val track = currentTrackProvider()
        val secs = if (track != null && CloudTrackPlaybackHelper.isVipPreviewTrack(track)) 30 else 15
        onPreviewLimitReached(secs)
    }

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                focusResumeOnGain = false
                duckedVolume = false
                abandonAudioFocus()
                onStopForFocusLoss()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (isPlayingProvider()) {
                    focusResumeOnGain = true
                    onPauseForFocus()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (isPlayingProvider()) {
                    duckedVolume = true
                    onDuckVolumeChanged(0.18f)
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (duckedVolume) {
                    duckedVolume = false
                    onDuckVolumeChanged(1f)
                } else if (focusResumeOnGain) {
                    focusResumeOnGain = false
                    onResumeForFocus()
                }
            }
        }
    }

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && isPlayingProvider()) {
                focusResumeOnGain = false
                onPauseForFocus()
            }
        }
    }

    fun requestAudioFocus(): Boolean {
        val request = audioFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setOnAudioFocusChangeListener(audioFocusChangeListener)
            .build()
            .also { audioFocusRequest = it }
        return audioManager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    fun abandonAudioFocus() {
        audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
    }

    fun setNoisyReceiverActive(active: Boolean) {
        if (active && !noisyReceiverRegistered) {
            ContextCompat.registerReceiver(
                context,
                becomingNoisyReceiver,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            noisyReceiverRegistered = true
        } else if (!active && noisyReceiverRegistered) {
            runCatching { context.unregisterReceiver(becomingNoisyReceiver) }
            noisyReceiverRegistered = false
        }
    }

    fun startPreviewTimer(track: AudioTrackItem, resetElapsed: Boolean = false) {
        if (resetElapsed) previewElapsedMs = 0L
        previewActive = true
        previewResumeAtMs = SystemClock.elapsedRealtime()
        val remaining = (CloudTrackPlaybackHelper.previewLimitFor(track) - previewElapsedMs).coerceAtLeast(0L)
        handler.removeCallbacks(previewStopRunnable)
        handler.postDelayed(previewStopRunnable, remaining)
    }

    fun pausePreviewTimer() {
        if (previewActive) {
            previewElapsedMs += SystemClock.elapsedRealtime() - previewResumeAtMs
            handler.removeCallbacks(previewStopRunnable)
        }
    }

    /** 试听时间耗尽后再按播放：通知调用方归零并从头重放 */
    fun resumePreviewTimerIfAny() {
        val track = currentTrackProvider() ?: return
        if (!CloudTrackPlaybackHelper.isNeteasePreviewTrack(track)) return
        if (previewElapsedMs >= CloudTrackPlaybackHelper.previewLimitFor(track)) {
            previewElapsedMs = 0L
            onSeekPreviewToStart()
        }
        startPreviewTimer(track)
    }

    fun resetPreviewTimer() {
        handler.removeCallbacks(previewStopRunnable)
        previewActive = false
        previewElapsedMs = 0L
    }

    /** 页面销毁时的统一释放顺序：先取消定时器，再注销广播，最后归还音频焦点与标志位 */
    fun release() {
        resetPreviewTimer()
        setNoisyReceiverActive(false)
        abandonAudioFocus()
        focusResumeOnGain = false
        duckedVolume = false
    }
}
