package com.example.readtrace

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.util.AppExecutors
import com.example.readtrace.util.CrashReporter
import com.example.readtrace.util.QuietMode
import com.example.readtrace.util.ThemeHelper
import com.example.readtrace.util.VinylNowPlayingFloat

/**
 * 应用入口：进程启动时恢复用户选择的日夜主题。
 * 若不在此处调用，进程被系统回收重启后夜间模式会回退为「跟随系统」，
 * 而主题图标读取的是持久化偏好，导致图标与实际主题不一致（早间模式仍显示月亮）。
 */
class ReadTraceApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        // 最早时机安装崩溃采集：此后任何阶段的未捕获异常都会落盘，可在「关于阅痕」长按版本徽标导出
        CrashReporter.install(applicationContext)
        // 安静模式总闸：必须早于任何自绘 View 与感官引擎初始化
        QuietMode.init(this)
        ThemeHelper.applyTheme(this)
        // 后台预开库：onOpen 中的播种/修补（数百次写入）默认在本线程完成，
        // 避免主线程首帧后的首次查询触发首次开库长事务导致冷启动 ANR。
        // 走 single 队列而非 io：保证开库先于后续所有写库任务完成。
        AppExecutors.single.execute { BookDatabaseHelper.getInstance(this).writableDatabase }
        // 合规门控：仅在用户同意隐私政策后才启动自动同步与后台每日联网刷新
        if (com.example.readtrace.data.UserPreferencesManager.isPrivacyConsentAccepted(this)) {
            com.example.readtrace.sync.WebDavSyncEngine.performAutoSyncIfDue(this)
            // V1 每日节律：注册内容仓库的后台每日刷新。
            // 幂等（ExistingPeriodicWorkPolicy.KEEP），进程反复重启也不会堆积任务。
            com.example.readtrace.work.ContentRefreshWorker.schedule(this)
        }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
                // 全局主题风格叠加必须在每个 Activity setContentView 之前完成
                ThemeHelper.applyPaletteOverlay(activity)
            }

            override fun onActivityResumed(activity: Activity) {
                // 唱机在其他页面持续播放时，悬浮「返回唱机」胶囊随页面自动挂载
                VinylNowPlayingFloat.install(activity)
            }

            override fun onActivityPaused(activity: Activity) {
                VinylNowPlayingFloat.remove(activity)
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
