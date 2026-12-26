package com.example.readtrace.sync

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.example.readtrace.auth.CloudAuthManager
import com.example.readtrace.auth.RemoteAuthProviders
import com.example.readtrace.ui.CloudAuthActivity
import com.example.readtrace.util.AppExecutors
import org.json.JSONObject

/**
 * 统一只读分享链接生成与系统分享入口（展厅 / 单作品 / 年度年鉴共用）。
 * 生成后自动复制到剪贴板并弹出系统分享面板，可在「云端账号」随时撤销。
 */
object CloudShareLinkHelper {

    fun createAndShare(
        activity: Activity,
        shareType: String,
        targetSyncId: String?,
        title: String,
        shareTextPrefix: String,
        snapshotJson: JSONObject? = null,
    ) {
        if (!CloudAuthManager.isLoggedIn(activity)) {
            Toast.makeText(activity, "请先登录云端账号后再生成在线分享链接", Toast.LENGTH_SHORT).show()
            activity.startActivity(Intent(activity, CloudAuthActivity::class.java))
            return
        }
        val baseUrl = CloudAuthManager.activeBaseUrl(activity)
        val client = RemoteAuthProviders.syncClient(baseUrl) ?: return
        Toast.makeText(activity, "正在生成只读分享链接…", Toast.LENGTH_SHORT).show()
        AppExecutors.io.execute {
            val first = client.createShareLink(
                accessToken = CloudAuthManager.accessToken(activity),
                shareType = shareType,
                targetSyncId = targetSyncId,
                title = title,
                snapshotJson = snapshotJson,
            )
            val res = if (
                first is RemoteSyncClient.Result.Failure &&
                first.httpCode == 401 &&
                CloudAuthManager.refreshSessionSync(activity)
            ) {
                client.createShareLink(
                    accessToken = CloudAuthManager.accessToken(activity),
                    shareType = shareType,
                    targetSyncId = targetSyncId,
                    title = title,
                    snapshotJson = snapshotJson,
                )
            } else {
                first
            }
            AppExecutors.onMain {
                if (activity.isFinishing || activity.isDestroyed) return@onMain
                when (res) {
                    is RemoteSyncClient.Result.Success -> {
                        val fullUrl = baseUrl.trimEnd('/') + res.data.sharePath
                        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("ReadTrace Share", fullUrl))
                        Toast.makeText(activity, "已复制只读链接（可在「云端账号」随时撤销）", Toast.LENGTH_LONG).show()
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, "$shareTextPrefix｜$title\n$fullUrl")
                        }
                        activity.startActivity(Intent.createChooser(shareIntent, "分享只读链接"))
                    }
                    is RemoteSyncClient.Result.Failure -> {
                        Toast.makeText(activity, "生成失败：${res.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }
}
