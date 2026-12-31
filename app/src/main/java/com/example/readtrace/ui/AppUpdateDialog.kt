package com.example.readtrace.ui

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.example.readtrace.R
import com.example.readtrace.update.AppUpdateManager
import com.example.readtrace.util.AppExecutors
import com.example.readtrace.util.DialogLifecycleHelper
import com.example.readtrace.util.ElegantConfirmDialog
import com.example.readtrace.util.HapticFeedbackEngine
import com.example.readtrace.util.ThemeHelper
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 应用内更新交互弹窗：
 * - 发现新版本提示（日夜与六套主题联动，支持忽略此版本 / 浏览器下载 / 立即更新）；
 * - 流式下载与 SHA-256 校验进度窗（支持取消与失败兜底外跳）；
 * - 未知应用安装权限引导与一键续装。
 */
object AppUpdateDialog {

    private val lock = Any()
    private var checkingInFlight = false
    private var activeManual = false
    private var activeActivityRef: WeakReference<Activity>? = null
    private var activeStatusCallback: ((busy: Boolean, label: String?) -> Unit)? = null

    /** 同意隐私政策且距上次检查超过 24 小时后静默执行一次；仅在有未忽略新版时弹窗 */
    fun checkSilentlyIfDue(activity: Activity) {
        if (!AppUpdateManager.isAutoCheckDue(activity)) return
        checkAndShow(activity, manual = false)
    }

    /**
     * 检查更新并按结果展示交互。
     * - 若后台静默检查正在进行时用户手动点击检查，直接将本次检查升级为手动模式并挂载新回调，避免静默锁吞掉点击反馈；
     * - 使用 `try/finally` 确保任何异常都能释放进行中状态，绝不永久卡死。
     */
    fun checkAndShow(
        activity: Activity,
        manual: Boolean,
        onStatusChanged: ((busy: Boolean, label: String?) -> Unit)? = null,
    ) {
        val shouldStart = synchronized(lock) {
            if (checkingInFlight) {
                if (manual) {
                    activeManual = true
                    activeActivityRef = WeakReference(activity)
                    if (onStatusChanged != null) activeStatusCallback = onStatusChanged
                }
                false
            } else {
                checkingInFlight = true
                activeManual = manual
                activeActivityRef = WeakReference(activity)
                activeStatusCallback = onStatusChanged
                true
            }
        }
        if (!shouldStart) {
            if (manual) {
                onStatusChanged?.invoke(true, "正在检查…")
                Toast.makeText(activity, "正在检查更新，请稍候…", Toast.LENGTH_SHORT).show()
            }
            return
        }
        onStatusChanged?.invoke(true, "正在检查…")
        val appCtx = activity.applicationContext
        AppExecutors.io.execute {
            val result = try {
                AppUpdateManager.checkForUpdateSync(appCtx)
            } catch (e: Exception) {
                AppUpdateManager.CheckResult.Failure("检查更新异常：${e.message ?: "请稍后重试"}")
            }
            val (targetManual, targetActivity, targetCallback) = synchronized(lock) {
                val snapshot = Triple(activeManual, activeActivityRef?.get(), activeStatusCallback)
                checkingInFlight = false
                activeManual = false
                activeActivityRef = null
                activeStatusCallback = null
                snapshot
            }
            AppExecutors.onMain {
                val uiActivity = targetActivity?.takeIf { !it.isFinishing && !it.isDestroyed }
                    ?: return@onMain
                when (result) {
                    is AppUpdateManager.CheckResult.UpdateAvailable -> {
                        val info = result.info
                        targetCallback?.invoke(false, "发现新版 ${info.displayVersion}")
                        if (targetManual || !AppUpdateManager.isVersionIgnored(appCtx, info)) {
                            showUpdateAvailableDialog(uiActivity, info)
                        }
                    }

                    is AppUpdateManager.CheckResult.UpToDate -> {
                        targetCallback?.invoke(false, "已是最新 v${result.currentVersionName}")
                        if (targetManual) {
                            Toast.makeText(
                                uiActivity,
                                "当前已是最新版本 v${result.currentVersionName}",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }

                    is AppUpdateManager.CheckResult.Failure -> {
                        targetCallback?.invoke(false, "检查失败")
                        if (targetManual) {
                            ElegantConfirmDialog.show(
                                activity = uiActivity,
                                title = "检查更新失败",
                                message = result.message,
                                confirmText = "前往发布页",
                                cancelText = "知道了",
                                onConfirm = {
                                    AppUpdateManager.openInBrowser(uiActivity, AppUpdateManager.GITHUB_RELEASES_PAGE)
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    fun showUpdateAvailableDialog(activity: Activity, info: AppUpdateManager.UpdateInfo) {
        if (activity.isFinishing || activity.isDestroyed) return
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val ink = ThemeHelper.resolveColor(activity, R.attr.rtInk)
        val muted = ThemeHelper.resolveColor(activity, R.attr.rtMuted)
        val accentText = ThemeHelper.resolveColor(activity, R.attr.rtAccentText)
        val dividerColor = ThemeHelper.resolveColor(activity, R.attr.rtDivider)

        var dialog: Dialog? = null
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(20))
            setBackgroundResource(R.drawable.bg_elegant_dialog)
        }

        // 版本徽章
        val badge = TextView(activity).apply {
            val sizeText = if (info.sizeBytes > 0L) " · ${AppUpdateManager.formatBytes(info.sizeBytes)}" else ""
            text = "新版本 ${info.displayVersion}$sizeText"
            textSize = 12f
            setTextColor(accentText)
            setBackgroundResource(R.drawable.bg_status_chip_selected)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        root.addView(badge)

        // 标题
        root.addView(
            TextView(activity).apply {
                text = info.title
                textSize = 18f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ink)
                setPadding(0, dp(12), 0, 0)
            },
        )

        // 发布日期与来源
        val meta = buildString {
            if (info.releaseDate.isNotBlank()) append("发布于 ${info.releaseDate}")
            if (isNotEmpty()) append(" · ")
            append(
                when (info.source) {
                    "content-repo" -> "镜像通道"
                    "github-release-static" -> "Release 直链"
                    else -> "GitHub API"
                },
            )
            if (info.sha256.isNotBlank()) append(" · 含 SHA-256 校验")
        }
        root.addView(
            TextView(activity).apply {
                text = meta
                textSize = 11.5f
                setTextColor(muted)
                setPadding(0, dp(4), 0, dp(12))
            },
        )

        // 更新说明（支持滚动）
        val notesScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                val maxH = (activity.resources.displayMetrics.heightPixels * 0.28f).toInt()
                height = if (info.notes.size > 6) maxH else ViewGroup.LayoutParams.WRAP_CONTENT
            }
            setBackgroundResource(R.drawable.bg_segmented_container)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val notesBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val lines = info.notes.ifEmpty { listOf("点击「立即更新」获取最新改进与问题修复。") }
        lines.forEach { line ->
            notesBox.addView(
                TextView(activity).apply {
                    text = "· $line"
                    textSize = 13f
                    setTextColor(ink)
                    setLineSpacing(dp(3).toFloat(), 1f)
                    setPadding(0, dp(3), 0, dp(3))
                },
            )
        }
        notesScroll.addView(notesBox)
        root.addView(notesScroll)

        // 主操作按钮
        val hasDirectApk = AppUpdateManager.isAllowedDownloadUrl(info.apkUrl)
        val btnPrimary = TextView(activity).apply {
            text = if (hasDirectApk) "立即更新" else "前往浏览器下载"
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(ThemeHelper.resolveColor(activity, R.attr.rtPrimaryBtnText))
            setBackgroundResource(R.drawable.bg_primary_button)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(44),
            ).apply { topMargin = dp(18) }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                HapticFeedbackEngine.lightClick(activity)
                dialog?.dismiss()
                if (hasDirectApk) {
                    startDownloadFlow(activity, info)
                } else {
                    AppUpdateManager.openInBrowser(activity, info.releasePageUrl)
                }
            }
        }
        root.addView(btnPrimary)

        // 次级操作行（浏览器下载 / 忽略此版本 / 稍后）
        val secondaryRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
        }

        if (hasDirectApk) {
            secondaryRow.addView(
                buildTextAction(activity, "浏览器下载", accentText) {
                    dialog?.dismiss()
                    AppUpdateManager.openInBrowser(activity, info.releasePageUrl)
                },
            )
            secondaryRow.addView(buildDot(activity, dividerColor, dp(10)))
        }
        secondaryRow.addView(
            buildTextAction(activity, "忽略此版本", muted) {
                AppUpdateManager.ignoreVersion(activity, info)
                Toast.makeText(activity, "已忽略 ${info.displayVersion}", Toast.LENGTH_SHORT).show()
                dialog?.dismiss()
            },
        )
        secondaryRow.addView(buildDot(activity, dividerColor, dp(10)))
        secondaryRow.addView(
            buildTextAction(activity, "稍后再说", muted) {
                dialog?.dismiss()
            },
        )
        root.addView(secondaryRow)

        dialog = Dialog(activity).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(root)
            window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                val maxW = dp(420)
                setLayout(
                    minOf((activity.resources.displayMetrics.widthPixels * 0.90f).toInt(), maxW),
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                setGravity(Gravity.CENTER)
            }
        }
        DialogLifecycleHelper.showSafely(activity, dialog)
    }

    private fun startDownloadFlow(activity: Activity, info: AppUpdateManager.UpdateInfo) {
        if (activity.isFinishing || activity.isDestroyed) return
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val ink = ThemeHelper.resolveColor(activity, R.attr.rtInk)
        val muted = ThemeHelper.resolveColor(activity, R.attr.rtMuted)
        val accent = ThemeHelper.resolveColor(activity, R.attr.rtAccent)
        val cancelled = AtomicBoolean(false)

        var dialog: Dialog? = null
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(20))
            setBackgroundResource(R.drawable.bg_elegant_dialog)
        }

        val titleView = TextView(activity).apply {
            text = "正在下载 ${info.displayVersion}"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
        }
        val statusView = TextView(activity).apply {
            text = "正在连接下载镜像…"
            textSize = 13f
            setTextColor(muted)
            setPadding(0, dp(8), 0, dp(12))
        }
        val progressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            isIndeterminate = true
            progressTintList = ColorStateList.valueOf(accent)
            indeterminateTintList = ColorStateList.valueOf(accent)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(8),
            )
        }
        val btnCancel = TextView(activity).apply {
            text = "取消下载"
            textSize = 13.5f
            gravity = Gravity.CENTER
            setTextColor(muted)
            setBackgroundResource(R.drawable.bg_secondary_button)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(40),
            ).apply { topMargin = dp(18) }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                cancelled.set(true)
                dialog?.dismiss()
            }
        }

        root.addView(titleView)
        root.addView(statusView)
        root.addView(progressBar)
        root.addView(btnCancel)

        dialog = Dialog(activity).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(root)
            setCancelable(false)
            window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setLayout(
                    minOf((activity.resources.displayMetrics.widthPixels * 0.88f).toInt(), dp(390)),
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }
        }
        DialogLifecycleHelper.showSafely(activity, dialog) {
            // Activity 销毁或关闭弹窗时同步置位取消标志
            cancelled.set(true)
        }

        val appCtx = activity.applicationContext
        AppExecutors.io.execute {
            val result = AppUpdateManager.downloadApkSync(appCtx, info, cancelled) { got, total, verifying ->
                AppExecutors.onMain {
                    if (activity.isFinishing || activity.isDestroyed || cancelled.get()) return@onMain
                    if (verifying) {
                        progressBar.isIndeterminate = true
                        statusView.text = "下载完成，正在校验 SHA-256…"
                    } else if (total > 0L) {
                        val pct = ((got * 100L) / total).toInt().coerceIn(0, 100)
                        progressBar.isIndeterminate = false
                        progressBar.progress = pct
                        statusView.text = "${AppUpdateManager.formatBytes(got)} / ${AppUpdateManager.formatBytes(total)}（$pct%）"
                    } else {
                        progressBar.isIndeterminate = true
                        statusView.text = "已下载 ${AppUpdateManager.formatBytes(got)}…"
                    }
                }
            }
            AppExecutors.onMain {
                if (activity.isFinishing || activity.isDestroyed) return@onMain
                runCatching { if (dialog.isShowing) dialog.dismiss() }
                when (result) {
                    is AppUpdateManager.DownloadResult.Success -> {
                        handleInstall(activity, result.apkFile, info)
                    }
                    AppUpdateManager.DownloadResult.Cancelled -> Unit
                    is AppUpdateManager.DownloadResult.Failure -> {
                        ElegantConfirmDialog.show(
                            activity = activity,
                            title = "下载失败",
                            message = "${result.message}\n\n你也可以打开浏览器直接从发布页下载安装包。",
                            confirmText = "浏览器下载",
                            cancelText = "关闭",
                            onConfirm = {
                                AppUpdateManager.openInBrowser(activity, info.releasePageUrl)
                            },
                        )
                    }
                }
            }
        }
    }

    private fun handleInstall(activity: Activity, apkFile: File, info: AppUpdateManager.UpdateInfo) {
        when (val res = AppUpdateManager.installApk(activity, apkFile)) {
            AppUpdateManager.InstallResult.Launched -> {
                Toast.makeText(activity, "已拉起系统安装器", Toast.LENGTH_SHORT).show()
            }
            AppUpdateManager.InstallResult.NeedsPermission -> {
                ElegantConfirmDialog.show(
                    activity = activity,
                    title = "需要允许安装未知应用",
                    message = "安装包 ${info.displayVersion} 已下载并完成校验。\n请先在系统设置中允许「阅痕」安装未知应用，返回后点击「立即安装」即可。",
                    confirmText = "前往开启",
                    cancelText = "稍后安装",
                    onConfirm = {
                        AppUpdateManager.openInstallPermissionSettings(activity)
                        // 留一个便捷续装弹窗，用户切回 App 后无需重下
                        ElegantConfirmDialog.show(
                            activity = activity,
                            title = "安装 ${info.displayVersion}",
                            message = "授权完成后，点击下方按钮立即开始安装。",
                            confirmText = "立即安装",
                            cancelText = "取消",
                            onConfirm = { handleInstall(activity, apkFile, info) },
                        )
                    },
                )
            }
            is AppUpdateManager.InstallResult.Failure -> {
                ElegantConfirmDialog.show(
                    activity = activity,
                    title = "安装失败",
                    message = res.message,
                    confirmText = "浏览器下载",
                    cancelText = "关闭",
                    onConfirm = {
                        AppUpdateManager.openInBrowser(activity, info.releasePageUrl)
                    },
                )
            }
        }
    }

    private fun buildTextAction(activity: Activity, label: String, color: Int, onClick: () -> Unit): TextView {
        val density = activity.resources.displayMetrics.density
        return TextView(activity).apply {
            text = label
            textSize = 12.5f
            setTextColor(color)
            setPadding((8 * density).toInt(), (6 * density).toInt(), (8 * density).toInt(), (6 * density).toInt())
            isClickable = true
            isFocusable = true
            setOnClickListener {
                HapticFeedbackEngine.lightClick(activity)
                onClick()
            }
        }
    }

    private fun buildDot(activity: Activity, color: Int, sizePx: Int): TextView = TextView(activity).apply {
        text = "·"
        textSize = 12f
        setTextColor(color)
        setPadding(sizePx / 3, 0, sizePx / 3, 0)
    }
}
