package com.example.readtrace.ui.player

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.readtrace.R
import com.example.readtrace.util.LrcParser
import com.example.readtrace.util.LyricEntry
import com.example.readtrace.util.NeteasePreviewHelper

/**
 * 黑胶唱机「云端歌词抓取 / 同步高亮 / 列表适配器」辅助（自 VinylCassettePlayerActivity 抽出）。
 */
internal object LyricSyncController {

    private val PAREN_SUFFIX_REGEX = Regex("[（(].*?[)）]")

    fun fetchLyrics(
        activity: Activity,
        cloudTrackId: Long?,
        cloudTrackName: String?,
        sourceType: String?,
        sourceId: String?,
        localTitle: String?,
        localAuthor: String?,
        isStillActive: () -> Boolean,
        onLoaded: (lrcText: String?, displayTitle: String) -> Unit,
    ) {
        if (cloudTrackId != null && cloudTrackName != null) {
            NeteasePreviewHelper.fetchSongLyric(cloudTrackId) { lrcText ->
                if (isStillActive() && !activity.isDestroyed) {
                    onLoaded(lrcText, cloudTrackName)
                }
            }
            return
        }

        val title = localTitle ?: return
        val songId = if (sourceType == "netease") sourceId?.toLongOrNull() else null
        if (songId != null && songId > 0) {
            NeteasePreviewHelper.fetchSongLyric(songId) { lrcText ->
                if (!isStillActive() || activity.isDestroyed) return@fetchSongLyric
                if (!lrcText.isNullOrBlank()) {
                    onLoaded(lrcText, title)
                } else {
                    val cleanTitle = title.replace(PAREN_SUFFIX_REGEX, "").trim()
                    NeteasePreviewHelper.fetchSongLyricBySearch(cleanTitle, localAuthor) { searchLrc ->
                        if (isStillActive() && !activity.isDestroyed) {
                            onLoaded(searchLrc, title)
                        }
                    }
                }
            }
        } else {
            val cleanTitle = title.replace(PAREN_SUFFIX_REGEX, "").trim()
            NeteasePreviewHelper.fetchSongLyricBySearch(cleanTitle, localAuthor) { lrcText ->
                if (isStillActive() && !activity.isDestroyed) {
                    onLoaded(lrcText, title)
                }
            }
        }
    }

    fun applyLoadedLyric(
        lrcText: String?,
        trackTitle: String,
        fallbackQuote: String?,
        rvLyrics: RecyclerView,
        tvLyricsState: TextView,
        onLineClick: (LyricEntry, Int) -> Unit,
    ): List<LyricEntry> {
        val parsed = LrcParser.parse(lrcText)
        if (parsed.isNotEmpty()) {
            tvLyricsState.visibility = View.GONE
            rvLyrics.visibility = View.VISIBLE
            rvLyrics.adapter = VinylLyricsAdapter(parsed, -1, onLineClick)
        } else {
            tvLyricsState.visibility = View.VISIBLE
            rvLyrics.visibility = View.GONE
            tvLyricsState.text = if (!fallbackQuote.isNullOrBlank()) {
                "“$fallbackQuote”\n\n(纯音乐或暂无同步滚动歌词)\n轻触任意处返回唱机"
            } else {
                "《$trackTitle》\n\n(纯音乐或暂无同步滚动歌词)\n轻触任意处返回唱机"
            }
        }
        return parsed
    }

    fun findActiveLyricIndex(entries: List<LyricEntry>, positionMs: Long): Int {
        var lo = 0
        var hi = entries.lastIndex
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (entries[mid].timeMs <= positionMs) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }

    fun updateHighlight(
        entries: List<LyricEntry>,
        oldIndex: Int,
        targetIndex: Int,
        rvLyrics: RecyclerView,
        tvQuoteLyrics: TextView,
        shouldScroll: Boolean,
    ) {
        val adapter = rvLyrics.adapter as? VinylLyricsAdapter
        if (adapter != null) {
            adapter.highlightIndex = targetIndex
            if (oldIndex in entries.indices) adapter.notifyItemChanged(oldIndex)
            adapter.notifyItemChanged(targetIndex)
            if (shouldScroll) {
                val lm = rvLyrics.layoutManager as? LinearLayoutManager
                val offset = (rvLyrics.height / 2).coerceAtLeast(100) - 40
                lm?.scrollToPositionWithOffset(targetIndex, offset)
            }
        }
        if (targetIndex in entries.indices) {
            tvQuoteLyrics.text = "“${entries[targetIndex].text}”"
        }
    }
}

class VinylLyricsAdapter(
    private val items: List<LyricEntry>,
    var highlightIndex: Int = -1,
    private val onItemClick: (LyricEntry, Int) -> Unit,
) : RecyclerView.Adapter<VinylLyricsAdapter.ViewHolder>() {

    class ViewHolder(val tv: TextView) : RecyclerView.ViewHolder(tv)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val tv = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_vinyl_lyric_line, parent, false) as TextView
        return ViewHolder(tv)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        holder.tv.text = item.text
        val isHighlighted = position == highlightIndex
        if (isHighlighted) {
            holder.tv.setTextColor(Color.parseColor("#FFF4D0"))
            holder.tv.textSize = 16.5f
            holder.tv.typeface = Typeface.DEFAULT_BOLD
            holder.tv.alpha = 1.0f
        } else {
            holder.tv.setTextColor(Color.parseColor("#80C0A87A"))
            holder.tv.textSize = 14f
            holder.tv.typeface = Typeface.DEFAULT
            holder.tv.alpha = 0.65f
        }
        holder.itemView.setOnClickListener { onItemClick(item, position) }
    }

    override fun getItemCount(): Int = items.size
}
