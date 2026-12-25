package com.example.readtrace.ui.player

import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.readtrace.ui.bottomsheet.CloudMusicPickerBottomSheet
import com.example.readtrace.R
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
import com.example.readtrace.ui.common.runOnSerial
import com.example.readtrace.util.ElegantFormDialog
import com.example.readtrace.util.NeteasePreviewHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.abs

/**
 * 黑胶唱机「云端歌单挑选 / 曲目入库 / 会员 Cookie 绑定」辅助（自 VinylCassettePlayerActivity 抽出）。
 */
internal object CloudPlaylistImportHelper {

    fun showCloudPlaylistPicker(
        activity: AppCompatActivity,
        databaseHelper: BookDatabaseHelper,
        onPlayPlaylist: (NeteasePreviewHelper.UserPlaylist) -> Unit,
        onImported: (targetBookId: Long?) -> Unit,
    ) {
        if (!NeteasePreviewHelper.isBound(activity)) {
            Toast.makeText(activity, "请先绑定网易云会员 Cookie（长按右侧搜索键）", Toast.LENGTH_LONG).show()
            showVipBindingDialog(activity)
            return
        }
        Toast.makeText(activity, "正在载入我的歌单...", Toast.LENGTH_SHORT).show()
        NeteasePreviewHelper.fetchUserPlaylists(activity) { playlists ->
            if (activity.isDestroyed) return@fetchUserPlaylists
            if (playlists.isNullOrEmpty()) {
                Toast.makeText(activity, "未读到自创歌单，请确认 Cookie 有效或已重新登录", Toast.LENGTH_LONG).show()
                return@fetchUserPlaylists
            }
            val items = playlists.mapIndexed { index, pl ->
                CloudMusicPickerBottomSheet.PickerItem(
                    id = pl.id,
                    title = pl.name,
                    subtitle = "${pl.trackCount} 首 · 歌单 #${index + 1}",
                    emoji = "单",
                )
            }
            CloudMusicPickerBottomSheet.show(
                fragmentManager = activity.supportFragmentManager,
                title = "我的歌单（${playlists.size}）",
                items = items,
                onSelected = { which ->
                    val pl = playlists[which]
                    CloudMusicPickerBottomSheet.show(
                        fragmentManager = activity.supportFragmentManager,
                        title = "${pl.name} · ${pl.trackCount} 首",
                        items = listOf(
                            CloudMusicPickerBottomSheet.PickerItem(id = 0, title = "在唱机播放", subtitle = "加载歌单内全部曲目连续播放", emoji = "▸"),
                            CloudMusicPickerBottomSheet.PickerItem(id = 1, title = "选择曲目导入藏品", subtitle = "勾选心仪曲目收藏入藏库", emoji = "导"),
                        ),
                        onSelected = { which2 ->
                            if (which2 == 0) {
                                onPlayPlaylist(pl)
                            } else {
                                importCloudPlaylistToLibrary(activity, databaseHelper, pl, onImported)
                            }
                        },
                    )
                },
            )
        }
    }

    private fun importCloudPlaylistToLibrary(
        activity: AppCompatActivity,
        databaseHelper: BookDatabaseHelper,
        playlist: NeteasePreviewHelper.UserPlaylist,
        onImported: (targetBookId: Long?) -> Unit,
    ) {
        Toast.makeText(activity, "正在读取《${playlist.name}》曲目...", Toast.LENGTH_SHORT).show()
        NeteasePreviewHelper.fetchPlaylistTracks(activity, playlist.id) { tracks ->
            if (activity.isDestroyed) return@fetchPlaylistTracks
            if (tracks.isNullOrEmpty()) {
                Toast.makeText(activity, "《${playlist.name}》没有可导入的曲目", Toast.LENGTH_LONG).show()
                return@fetchPlaylistTracks
            }
            val names = tracks.map { it.name }.toTypedArray()
            val checked = BooleanArray(tracks.size)
            MaterialAlertDialogBuilder(activity, R.style.Theme_ReadTrace_PlayerAlertDialog)
                .setTitle("选择要导入的曲目（共 ${tracks.size} 首）")
                .setMultiChoiceItems(names, checked) { _, which, isChecked ->
                    checked[which] = isChecked
                }
                .setPositiveButton("导入所选") { _, _ ->
                    val picked = tracks.filterIndexed { index, _ -> checked[index] }
                    if (picked.isEmpty()) {
                        Toast.makeText(activity, "未勾选任何曲目", Toast.LENGTH_SHORT).show()
                    } else {
                        importPickedTracksToLibrary(activity, databaseHelper, playlist, picked, onImported)
                    }
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    private fun importPickedTracksToLibrary(
        activity: AppCompatActivity,
        databaseHelper: BookDatabaseHelper,
        playlist: NeteasePreviewHelper.UserPlaylist,
        picked: List<NeteasePreviewHelper.PlaylistTrack>,
        onImported: (targetBookId: Long?) -> Unit,
    ) {
        activity.runOnSerial({
            val fresh = mutableListOf<Book>()
            picked.forEach { t ->
                if (t.name.isNotBlank() &&
                    databaseHelper.findBookBySource("netease", t.id.toString()) == null
                ) {
                    val discreteRating = ((70 + (abs(t.name.hashCode()) % 11)) / 10.0)
                    fresh += Book(
                        title = t.name,
                        author = t.artists.ifBlank { null },
                        coverUrl = t.picUrl.ifBlank { null },
                        category = "网易云歌单 · ${playlist.name}",
                        status = BookStatus.FINISHED,
                        mediaType = MediaType.MUSIC,
                        rating = discreteRating,
                        sourceType = "netease",
                        sourceId = t.id.toString(),
                    )
                }
            }
            val inserted = if (fresh.isEmpty()) 0 else databaseHelper.insertBooksBatch(fresh)
            val targetBook = picked.firstOrNull()?.let { firstPicked ->
                databaseHelper.findBookBySource("netease", firstPicked.id.toString())
            }
            Triple(fresh.size, inserted, targetBook?.id)
        }) { (freshCount, inserted, targetBookId) ->
            onImported(targetBookId)
            val skipped = picked.size - freshCount
            Toast.makeText(
                activity,
                "已导入勾选曲目：新增 $inserted / 勾选 ${picked.size} 首" +
                    if (skipped > 0) "（已在藏库，跳过 $skipped 首）" else "",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    fun showVipBindingDialog(activity: AppCompatActivity) {
        val current = NeteasePreviewHelper.getMusicUCookie(activity)
        val bound = !current.isNullOrBlank()

        ElegantFormDialog.show(
            activity,
            title = if (bound) "网易云会员配置" else "绑定网易云会员",
            confirmText = "保存配置",
            fields = listOf(
                ElegantFormDialog.Field(
                    key = "cookie",
                    label = "MUSIC_U Cookie 凭据",
                    hint = "粘贴 MUSIC_U 值或整段 Cookie 文本（清空并保存即可解绑）",
                    preset = current.orEmpty(),
                    minLines = 3,
                ),
            ),
        ) { values ->
            val raw = values.getValue("cookie")
            val value = NeteasePreviewHelper.extractMusicU(raw)
            if (value.isNullOrEmpty()) {
                NeteasePreviewHelper.setMusicUCookie(activity, null)
                Toast.makeText(activity, "已解除会员绑定", Toast.LENGTH_SHORT).show()
            } else {
                NeteasePreviewHelper.setMusicUCookie(activity, value)
                Toast.makeText(activity, "会员绑定成功，VIP 曲目将完整播放", Toast.LENGTH_LONG).show()
            }
        }
    }
}
