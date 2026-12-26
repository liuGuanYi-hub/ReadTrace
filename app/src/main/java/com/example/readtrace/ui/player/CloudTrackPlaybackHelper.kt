package com.example.readtrace.ui.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.fragment.app.FragmentManager
import com.example.readtrace.R
import com.example.readtrace.model.AudioTrackItem
import com.example.readtrace.ui.bottomsheet.CloudMusicPickerBottomSheet
import com.example.readtrace.util.AppExecutors
import com.example.readtrace.util.NeteasePreviewHelper
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.abs

/**
 * 云端歌单与音轨播放无状态辅助类。
 * 集中收敛曲目类型判定、试听时长上限、星空占位封面解码、播放器创建/异步释放与云歌单选择器构建。
 */
object CloudTrackPlaybackHelper {

    /** 免费曲目试听片段的限播时长（约 15 秒） */
    const val PREVIEW_LIMIT_MS = 15_000L

    /** 会员曲目兜底试听片段的限播时长（约 30 秒） */
    const val PREVIEW_LIMIT_VIP_MS = 30_000L

    private val CLOUD_LYRIC_PLACEHOLDERS = listOf(
        "“把耳朵交给夜色，让星星替我们记住这段旋律。”",
        "“银河不语，音符自有回声。”",
        "“在云端的每一拍，都是夜空写给我们的信。”",
        "“唱针落下，星光亮起。”",
        "“旋律穿过大气层，落在今夜的窗台。”",
    )

    @Volatile
    private var starfieldCoverCache: Bitmap? = null

    /** 曲目是否为在线试听（外链带时间戳，失效后应删除重取） */
    fun isNeteasePreviewTrack(track: AudioTrackItem): Boolean =
        track.title.endsWith("15s 试听") || track.title.endsWith("30s VIP 试听")

    /** 曲目是否为在线缓存直链（含「完整播放」缓存）：直链现取现用会过期，失效后应删除重取 */
    fun isOnlineCachedTrack(track: AudioTrackItem): Boolean =
        isNeteasePreviewTrack(track) || track.fileUri.startsWith("http")

    /** 曲目是否为会员歌兜底试听（限播 30 秒） */
    fun isVipPreviewTrack(track: AudioTrackItem): Boolean =
        track.title.endsWith("30s VIP 试听")

    fun previewLimitFor(track: AudioTrackItem): Long =
        if (isVipPreviewTrack(track)) PREVIEW_LIMIT_VIP_MS else PREVIEW_LIMIT_MS

    fun pickPlaceholderLyric(trackName: String): String =
        CLOUD_LYRIC_PLACEHOLDERS[abs(trackName.hashCode()) % CLOUD_LYRIC_PLACEHOLDERS.size]

    fun formatMs(ms: Long): String {
        val totalSec = ms.coerceAtLeast(0L) / 1000L
        return String.format(Locale.US, "%02d:%02d", totalSec / 60L, totalSec % 60L)
    }

    fun buildNeteaseSearchUrl(title: String, author: String?): String {
        val query = NeteasePreviewHelper.buildNeteaseSearchQuery(title, author)
        return "https://music.163.com/#/search/s/?s=${URLEncoder.encode(query, "UTF-8")}&type=1"
    }

    fun formatCloudTrackInfo(track: NeteasePreviewHelper.PlaylistTrack, index: Int, total: Int): String =
        "—— 正在播放 ${index + 1}/$total · ${track.name}" +
            if (track.artists.isNotBlank()) " - ${track.artists}" else ""

    /** 高级星空占位封面：解码内置 WebP 素材并缓存，避免重复分配位图 */
    fun starfieldCoverBitmap(context: Context, size: Int = 480): Bitmap {
        starfieldCoverCache?.let { if (!it.isRecycled) return it }
        val bmp = createBitmap(size, size)
        val canvas = Canvas(bmp)
        ContextCompat.getDrawable(context, R.drawable.cover_starfield_premium)?.let { d ->
            d.setBounds(0, 0, size, size)
            d.draw(canvas)
        }
        starfieldCoverCache = bmp
        return bmp
    }

    fun createMusicMediaPlayer(): MediaPlayer = MediaPlayer().apply {
        setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build(),
        )
        // 起播音量强制复位：防止焦点闪避(duck)等遗留的低音量状态带进新会话
        setVolume(1f, 1f)
    }

    /** 同步解绑全部回调，随后在 IO 线程安全释放底层解码管线，避免主线程 IPC 阻塞 */
    fun releaseMediaPlayerAsync(oldPlayer: MediaPlayer?) {
        if (oldPlayer == null) return
        runCatching { oldPlayer.setOnPreparedListener(null) }
        runCatching { oldPlayer.setOnErrorListener(null) }
        runCatching { oldPlayer.setOnCompletionListener(null) }
        runCatching { oldPlayer.setOnInfoListener(null) }
        runCatching { oldPlayer.setOnBufferingUpdateListener(null) }
        runCatching { oldPlayer.setOnSeekCompleteListener(null) }
        AppExecutors.io.execute {
            runCatching { if (oldPlayer.isPlaying) oldPlayer.stop() }
            runCatching { oldPlayer.reset() }
            runCatching { oldPlayer.release() }
        }
    }

    fun showCloudQueuePicker(
        fragmentManager: FragmentManager,
        tracks: List<NeteasePreviewHelper.PlaylistTrack>,
        currentIndex: Int,
        onSelected: (Int) -> Unit,
    ) {
        val items = tracks.mapIndexed { i, t ->
            CloudMusicPickerBottomSheet.PickerItem(
                id = t.id,
                title = t.name,
                subtitle = "${i + 1}. ${t.artists.ifBlank { "未知歌手" }}",
                emoji = if (i == currentIndex) "▸" else "♪",
            )
        }
        CloudMusicPickerBottomSheet.show(
            fragmentManager = fragmentManager,
            title = "当前播放队列（${currentIndex + 1}/${tracks.size}）",
            items = items,
            onSelected = onSelected,
        )
    }

    fun loadAndShowCloudTrackList(
        context: Context,
        fragmentManager: FragmentManager,
        playlist: NeteasePreviewHelper.UserPlaylist,
        isAlive: () -> Boolean,
        onTrackSelected: (tracks: List<NeteasePreviewHelper.PlaylistTrack>, index: Int) -> Unit,
    ) {
        Toast.makeText(context, "正在载入《${playlist.name}》...", Toast.LENGTH_SHORT).show()
        NeteasePreviewHelper.fetchPlaylistTracks(context, playlist.id) { tracks ->
            if (!isAlive()) return@fetchPlaylistTracks
            if (tracks.isNullOrEmpty()) {
                Toast.makeText(context, "《${playlist.name}》没有可读曲目", Toast.LENGTH_LONG).show()
                return@fetchPlaylistTracks
            }
            val items = tracks.mapIndexed { i, t ->
                val artist = t.artists.ifBlank { "" }
                CloudMusicPickerBottomSheet.PickerItem(
                    id = t.id,
                    title = t.name,
                    subtitle = if (artist.isNotBlank()) "${i + 1}. $artist" else "${i + 1}. 未知艺术家",
                    emoji = "♪",
                )
            }
            CloudMusicPickerBottomSheet.show(
                fragmentManager = fragmentManager,
                title = "《${playlist.name}》共 ${tracks.size} 首",
                items = items,
                onSelected = { which -> onTrackSelected(tracks, which) },
            )
        }
    }
}
