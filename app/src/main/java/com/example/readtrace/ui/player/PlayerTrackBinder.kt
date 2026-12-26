package com.example.readtrace.ui.player

import android.app.Activity
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.FragmentManager
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.model.Book
import com.example.readtrace.model.MediaType
import com.example.readtrace.model.ReadingSession
import com.example.readtrace.ui.bottomsheet.WorkPickerBottomSheet
import com.example.readtrace.util.AppExecutors
import com.example.readtrace.util.CoverImageHelper
import com.example.readtrace.util.NeteasePreviewHelper
import com.example.readtrace.widget.CassetteDeckView
import com.example.readtrace.widget.VinylTurntableView
import java.time.LocalDate

/**
 * 唱机/磁带卡面渲染、封面异步加载、选曲弹窗与销毁期伴读会话归属辅助。
 * 从 [com.example.readtrace.VinylCassettePlayerActivity] 抽离，保持 Activity 聚焦于播放状态机。
 */
object PlayerTrackBinder {

    fun renderCloudTrackMeta(
        track: NeteasePreviewHelper.PlaylistTrack,
        index: Int,
        total: Int,
        tvPlayerSubtitle: TextView,
        tvTrackArtistInfo: TextView,
        vinylTurntableView: VinylTurntableView,
        cassetteDeckView: CassetteDeckView,
    ) {
        val artist = track.artists.ifBlank { "未知歌手" }
        tvPlayerSubtitle.text = "《${track.name}》· $artist"
        tvTrackArtistInfo.text = CloudTrackPlaybackHelper.formatCloudTrackInfo(track, index, total)
        vinylTurntableView.trackTitle = track.name
        vinylTurntableView.artistName = artist
        cassetteDeckView.trackTitle = track.name
        cassetteDeckView.artistName = artist
    }

    fun renderLocalTrack(
        activity: Activity,
        databaseHelper: BookDatabaseHelper,
        track: Book,
        isCassetteMode: Boolean,
        tvPlayerTitle: TextView,
        tvPlayerSubtitle: TextView,
        tvQuoteLyrics: TextView,
        tvTrackArtistInfo: TextView,
        vinylTurntableView: VinylTurntableView,
        cassetteDeckView: CassetteDeckView,
        isStillCurrent: (Long) -> Boolean,
    ) {
        tvPlayerTitle.text = if (isCassetteMode) "80s 复古磁带卡座" else "拟真黑胶唱机"
        tvPlayerSubtitle.text = "《${track.title}》· Hi-Res 模拟声场"
        tvQuoteLyrics.text = if (!track.shortComment.isNullOrBlank()) {
            "“${track.shortComment}”"
        } else {
            "“把所有的不安塞进夜色深处，在美妙的旋律里独自起舞。”"
        }
        tvTrackArtistInfo.text = "—— ${track.author ?: "未知创作者"} 《${track.title}》"
        vinylTurntableView.trackTitle = track.title
        vinylTurntableView.artistName = track.author ?: "声音宇宙"
        cassetteDeckView.trackTitle = track.title
        cassetteDeckView.artistName = track.author ?: "声音宇宙"

        if (!track.coverUrl.isNullOrBlank()) {
            CoverImageHelper.loadCoverBitmap(activity, track.coverUrl) { bmp ->
                if (isStillCurrent(track.id)) vinylTurntableView.coverBitmap = bmp
            }
            return
        }
        val neteaseId = if (track.sourceType == "netease") track.sourceId?.toLongOrNull() ?: -1L else -1L
        if (neteaseId > 0L) {
            NeteasePreviewHelper.fetchSongPicUrl(neteaseId) { picUrl ->
                if (picUrl.isNullOrBlank() || activity.isDestroyed) return@fetchSongPicUrl
                if (isStillCurrent(track.id)) {
                    CoverImageHelper.loadCoverBitmap(activity, picUrl) { bmp ->
                        if (isStillCurrent(track.id)) vinylTurntableView.coverBitmap = bmp
                    }
                }
                AppExecutors.single.execute {
                    databaseHelper.getBook(track.id)?.let { b ->
                        if (b.coverUrl.isNullOrBlank()) databaseHelper.updateBook(b.copy(coverUrl = picUrl))
                    }
                }
            }
        } else {
            vinylTurntableView.coverBitmap = CloudTrackPlaybackHelper.starfieldCoverBitmap(activity)
        }
    }

    fun showLocalWorkPicker(
        activity: Activity,
        fragmentManager: FragmentManager,
        databaseHelper: BookDatabaseHelper,
        selectedWorkId: Long?,
        onPicked: (playlist: List<Book>, index: Int, work: Book) -> Unit,
    ) {
        val allBooks = databaseHelper.getBooksForList()
        val allMusic = allBooks.filter { it.mediaType == MediaType.MUSIC }.ifEmpty { allBooks }
        WorkPickerBottomSheet.show(
            fragmentManager = fragmentManager,
            title = "选择播放音乐与原声",
            works = allMusic,
            selectedWorkId = selectedWorkId,
            onSelected = { track ->
                val idx = allMusic.indexOfFirst { it.id == track.id }
                if (idx != -1) {
                    onPicked(allMusic, idx, track)
                    Toast.makeText(activity, "正在播放: 《${track.title}》", Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    /** 销毁时归属伴读时长：云歌单曲目按 netease+sourceId 反查，查不到不误记入其他作品 */
    fun recordListeningSessionIfEligible(
        databaseHelper: BookDatabaseHelper,
        elapsedMinutes: Int,
        cloudTrack: NeteasePreviewHelper.PlaylistTrack?,
        localBook: Book?,
    ) {
        if (elapsedMinutes < 1) return
        val targetBook = if (cloudTrack != null) {
            databaseHelper.findBookBySource("netease", cloudTrack.id.toString())?.let {
                databaseHelper.getBook(it.id)
            }
        } else {
            localBook
        } ?: return
        databaseHelper.insertReadingSession(
            ReadingSession(
                bookId = targetBook.id,
                durationMinutes = elapsedMinutes,
                thought = "伴读沉浸 ${elapsedMinutes} 分钟 · 拟真黑胶唱机",
                createdAt = LocalDate.now().toString(),
            ),
        )
    }
}
