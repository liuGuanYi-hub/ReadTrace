package com.example.readtrace.ui.player

import android.app.Activity
import android.widget.Toast
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.model.AudioTrackItem
import com.example.readtrace.model.Book
import com.example.readtrace.util.NeteasePreviewHelper

/**
 * 黑胶唱机「在线试听直链检索、回退匹配与落库」协调器（自 VinylCassettePlayerActivity 抽出）。
 */
internal object NeteasePreviewCoordinator {

    private val PAREN_SUFFIX_REGEX = Regex("[（(].*?[)）]")

    fun fetchPreview(
        activity: Activity,
        work: Book,
        seq: Int,
        isSeqCurrent: (Int) -> Boolean,
        onFetchingChanged: (Boolean) -> Unit,
        onPreviewFound: (Book, NeteasePreviewHelper.PreviewResult) -> Unit,
        onNotFound: () -> Unit,
    ) {
        if (work.sourceType == "netease" && !work.sourceId.isNullOrBlank()) {
            val directId = work.sourceId.toLongOrNull() ?: -1L
            if (directId > 0) {
                val cleanTitle = work.title.replace(PAREN_SUFFIX_REGEX, "").trim()
                val directTrack = NeteasePreviewHelper.PlaylistTrack(
                    id = directId,
                    name = cleanTitle,
                    artists = work.author ?: "",
                    album = "",
                )
                NeteasePreviewHelper.fetchTrackStreamResult(activity, directTrack) { result ->
                    if (!isSeqCurrent(seq) || activity.isDestroyed) {
                        if (!activity.isDestroyed) onFetchingChanged(isSeqCurrent(seq))
                        return@fetchTrackStreamResult
                    }
                    if (result != null && result.streamUrl.isNotBlank()) {
                        onPreviewFound(work, result)
                        return@fetchTrackStreamResult
                    }
                    performSearch(activity, work, seq, isSeqCurrent, onFetchingChanged, onPreviewFound, onNotFound)
                }
                return
            }
        }
        performSearch(activity, work, seq, isSeqCurrent, onFetchingChanged, onPreviewFound, onNotFound)
    }

    private fun performSearch(
        activity: Activity,
        work: Book,
        seq: Int,
        isSeqCurrent: (Int) -> Boolean,
        onFetchingChanged: (Boolean) -> Unit,
        onPreviewFound: (Book, NeteasePreviewHelper.PreviewResult) -> Unit,
        onNotFound: () -> Unit,
    ) {
        Toast.makeText(activity, "正在为《${work.title}》联网检索试听片段...", Toast.LENGTH_SHORT).show()
        NeteasePreviewHelper.fetchPlayablePreview(activity, work.title, work.author) { result ->
            if (!isSeqCurrent(seq) || activity.isDestroyed) {
                onFetchingChanged(false)
                return@fetchPlayablePreview
            }
            onFetchingChanged(false)
            if (result == null) {
                Toast.makeText(activity, "《${work.title}》暂无可播放试听源", Toast.LENGTH_LONG).show()
                onNotFound()
                return@fetchPlayablePreview
            }
            onPreviewFound(work, result)
        }
    }

    fun persistPreviewTrack(
        databaseHelper: BookDatabaseHelper,
        work: Book,
        result: NeteasePreviewHelper.PreviewResult,
        isOnlineCachedTrack: (AudioTrackItem) -> Boolean,
    ): List<AudioTrackItem> {
        databaseHelper.getAudioTracks(work.id).forEach { old ->
            if (isOnlineCachedTrack(old)) {
                databaseHelper.deleteAudioTrack(old.id)
            }
        }
        val order = databaseHelper.getAudioTracks(work.id).size
        val suffix = when {
            result.isFullSong -> "完整播放"
            result.isVip -> "30s VIP 试听"
            else -> "15s 试听"
        }
        databaseHelper.insertAudioTrack(
            AudioTrackItem(
                bookId = work.id,
                trackOrder = order,
                title = "${result.songName} · $suffix",
                fileUri = result.streamUrl,
            ),
        )
        return databaseHelper.getAudioTracks(work.id)
    }
}
