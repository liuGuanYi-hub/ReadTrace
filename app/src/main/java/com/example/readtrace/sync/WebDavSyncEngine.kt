package com.example.readtrace.sync

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.example.readtrace.data.BookDao
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.data.NoteDao
import com.example.readtrace.data.UserPreferencesManager
import com.example.readtrace.util.BackupHelper
import org.json.JSONObject
import java.io.File
import java.time.OffsetDateTime
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Local-First WebDAV 增量同步引擎（v6：写后防抖推送 + UUID 墓碑合并 + ETag 防覆盖）
 *
 * 零中心化服务器依赖，数据归属用户自己（坚果云 / Nextcloud / NAS）。
 * 核心改进：
 * 1. **写后防抖推送**：本地写操作后 2.5s 防抖合并并后台推送，不再苦等 12h；
 * 2. **前台拉取**：回到前台时按 60s 节流带 `If-None-Match` ETag 探测（未变更返回 304 零解析）；
 * 3. **UUID 墓碑合并**：通过 `filesDir/webdav_sync_meta.json` 侧车文件维护持久 UUID v4 与墓碑，
 *    不修改生产 SQLite 表结构即可彻底解决删除不传播（删后复活）；
 * 4. **ETag 乐观锁防覆盖**：PUT 携带 `If-Match`（首次创建携带 `If-None-Match: *`），
 *    遭遇 HTTP 412（其他设备抢先上传）自动重拉、重合并、重试（最多 3 次）。
 */
object WebDavSyncEngine {

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "readtrace-webdav-sync").apply { isDaemon = true }
    }
    private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "readtrace-webdav-debounce").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val metaLock = Any()

    @Volatile
    private var pendingDebounceTask: ScheduledFuture<*>? = null

    @Volatile
    private var lastForegroundPullAtMs: Long = 0L

    private const val REMOTE_DIR = "/readtrace"
    private const val REMOTE_BACKUP = "/readtrace/backup.json"
    private const val REMOTE_MANIFEST = "/readtrace/manifest.json"
    private const val META_FILE_NAME = "webdav_sync_meta.json"

    private const val DEBOUNCE_DELAY_MS = 2_500L
    private const val FOREGROUND_PULL_INTERVAL_MS = 60_000L
    private const val MAX_ETAG_RETRIES = 3

    data class SyncResult(
        val success: Boolean,
        val pulledWorks: Int,
        val pulledNotes: Int,
        val pushedWorks: Int,
        val firstSync: Boolean,
        val message: String,
    )

    data class WebDavConfig(
        val serverUrl: String,
        val username: String,
        val password: String,
    ) {
        val isConfigured: Boolean get() = serverUrl.isNotBlank() && username.isNotBlank() && password.isNotBlank()
    }

    fun loadConfig(context: Context): WebDavConfig = WebDavConfig(
        serverUrl = UserPreferencesManager.getWebDavServer(context),
        username = UserPreferencesManager.getWebDavUser(context),
        password = UserPreferencesManager.getWebDavPassword(context),
    )

    fun saveConfig(context: Context, config: WebDavConfig) {
        UserPreferencesManager.setWebDavServer(context, config.serverUrl.trim())
        UserPreferencesManager.setWebDavUser(context, config.username.trim())
        UserPreferencesManager.setWebDavPassword(context, config.password)
    }

    fun toClientConfig(config: WebDavConfig) =
        WebDavClient.Config(config.serverUrl, config.username, config.password)

    /** 触发一次双向增量同步（后台线程执行，回调统一切主线程） */
    fun performSync(context: Context, onComplete: (SyncResult) -> Unit) {
        val appContext = context.applicationContext
        cancelPendingDebounce()
        executor.execute {
            val result = runCatching { doSync(appContext, conditionalPullOnly = false) }
                .getOrElse {
                    SyncResult(false, 0, 0, 0, false, "同步失败: ${it.message ?: "网络异常"}")
                }
            mainHandler.post { onComplete(result) }
        }
    }

    /** 静默日常自动同步：配置已就绪且距离上次同步超过 12 小时时在后台执行 */
    fun performAutoSyncIfDue(context: Context, onComplete: ((SyncResult) -> Unit)? = null) {
        val appContext = context.applicationContext
        executor.execute {
            if (!isAutoSyncAllowed(appContext)) return@execute
            val lastSync = UserPreferencesManager.getWebDavLastSyncAt(appContext)
            val elapsedHours = (System.currentTimeMillis() - lastSync) / (1000 * 3600)
            if (elapsedHours < 12 && lastSync > 0) return@execute

            val result = runCatching { doSync(appContext, conditionalPullOnly = false) }
                .getOrElse {
                    SyncResult(false, 0, 0, 0, false, "静默同步异常: ${it.message ?: "网络波动"}")
                }
            if (onComplete != null) {
                mainHandler.post { onComplete(result) }
            }
        }
    }

    /** 前台回到应用时按 60s 节流执行条件拉取（带 `If-None-Match`，未变更返回 304 零写入） */
    fun pullIfForegroundDue(context: Context) {
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        if (now - lastForegroundPullAtMs < FOREGROUND_PULL_INTERVAL_MS) return
        lastForegroundPullAtMs = now
        executor.execute {
            if (!isAutoSyncAllowed(appContext)) return@execute
            runCatching { doSync(appContext, conditionalPullOnly = true) }
        }
    }

    /** 写操作后防抖推送：2.5s 内连续修改自动合并为一次双向同步 */
    fun scheduleDebouncedPush(context: Context) {
        val appContext = context.applicationContext
        synchronized(this) {
            pendingDebounceTask?.cancel(false)
            pendingDebounceTask = scheduler.schedule(
                {
                    executor.execute {
                        if (!isAutoSyncAllowed(appContext)) return@execute
                        runCatching { doSync(appContext, conditionalPullOnly = false) }
                    }
                },
                DEBOUNCE_DELAY_MS,
                TimeUnit.MILLISECONDS,
            )
        }
    }

    fun notifyLocalDataChanged(context: Context) {
        scheduleDebouncedPush(context)
    }

    fun notifyBookEdited(context: Context, title: String, author: String?) {
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        executor.execute {
            runCatching {
                updateMetadataStore(appContext) { store ->
                    WebDavSyncCoordinator.recordBookEdited(store, title, author, now)
                }
            }
        }
        scheduleDebouncedPush(appContext)
    }

    fun notifyBookDeleted(context: Context, title: String, author: String?) {
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        executor.execute {
            runCatching {
                updateMetadataStore(appContext) { store ->
                    WebDavSyncCoordinator.recordBookDeleted(store, title, author, now)
                }
            }
        }
        scheduleDebouncedPush(appContext)
    }

    fun notifyNoteEdited(context: Context, bookTitle: String, bookAuthor: String?, content: String) {
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        executor.execute {
            runCatching {
                updateMetadataStore(appContext) { store ->
                    WebDavSyncCoordinator.recordNoteEdited(store, bookTitle, bookAuthor, content, now)
                }
            }
        }
        scheduleDebouncedPush(appContext)
    }

    fun notifyNoteDeleted(context: Context, bookTitle: String, bookAuthor: String?, content: String) {
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        executor.execute {
            runCatching {
                updateMetadataStore(appContext) { store ->
                    WebDavSyncCoordinator.recordNoteDeleted(store, bookTitle, bookAuthor, content, now)
                }
            }
        }
        scheduleDebouncedPush(appContext)
    }

    private fun cancelPendingDebounce() {
        synchronized(this) {
            pendingDebounceTask?.cancel(false)
            pendingDebounceTask = null
        }
    }

    private fun isAutoSyncAllowed(context: Context): Boolean = runCatching {
        if (!UserPreferencesManager.isPrivacyConsentAccepted(context)) return false
        if (!UserPreferencesManager.isWebDavAutoSyncEnabled(context)) return false
        loadConfig(context).isConfigured
    }.getOrDefault(false)

    private fun metaFile(context: Context): File = File(context.filesDir, META_FILE_NAME)

    private fun loadMetadataStore(context: Context): WebDavSyncCoordinator.SyncMetadataStore =
        synchronized(metaLock) {
            val file = metaFile(context)
            val json = if (file.exists()) runCatching { file.readText(Charsets.UTF_8) }.getOrNull() else null
            WebDavSyncCoordinator.SyncMetadataStore.fromJson(json)
        }

    private fun saveMetadataStore(context: Context, store: WebDavSyncCoordinator.SyncMetadataStore) =
        synchronized(metaLock) {
            runCatching { metaFile(context).writeText(store.toJson(), Charsets.UTF_8) }
        }

    private fun updateMetadataStore(
        context: Context,
        mutator: (WebDavSyncCoordinator.SyncMetadataStore) -> Unit,
    ) = synchronized(metaLock) {
        val file = metaFile(context)
        val json = if (file.exists()) runCatching { file.readText(Charsets.UTF_8) }.getOrNull() else null
        val store = WebDavSyncCoordinator.SyncMetadataStore.fromJson(json)
        mutator(store)
        runCatching { file.writeText(store.toJson(), Charsets.UTF_8) }
    }

    private fun doSync(context: Context, conditionalPullOnly: Boolean): SyncResult {
        val config = loadConfig(context)
        if (!config.isConfigured) {
            return SyncResult(false, 0, 0, 0, false, "尚未配置 WebDAV 服务器")
        }
        val clientConfig = toClientConfig(config)
        val dbHelper = BookDatabaseHelper.getInstance(context)
        val store = loadMetadataStore(context)

        // 0. 确保远端目录存在（避免首次 PUT 409）
        WebDavClient.makeCollection(clientConfig, REMOTE_DIR)

        var lastError: String? = null
        for (attempt in 1..MAX_ETAG_RETRIES) {
            val knownEtag = if (conditionalPullOnly && attempt == 1) store.lastRemoteEtag else null
            val remote = WebDavClient.getText(clientConfig, REMOTE_BACKUP, ifNoneMatchEtag = knownEtag)
            if (!remote.success) {
                val msg = "远端不可达: ${remote.message ?: "HTTP ${remote.httpCode}"}"
                UserPreferencesManager.setWebDavLastSyncError(context, msg)
                return SyncResult(false, 0, 0, 0, false, msg)
            }
            // 前台条件拉取命中 304：云端未变更，零下载零合并直接返回
            if (remote.notModified) {
                UserPreferencesManager.setWebDavLastSyncAt(context, System.currentTimeMillis())
                UserPreferencesManager.setWebDavLastSyncError(context, null)
                return SyncResult(true, 0, 0, 0, false, "云端无新变更（ETag 未变）")
            }

            val firstSync = remote.body == null
            val remoteEnvelope = remote.body?.let { body ->
                runCatching { BackupHelper.parseJsonBackupV6(body) }.getOrNull()
            }
            val localWorks = NoteDao.getAllFullWorkBackups(dbHelper.readableDatabase)
            val nowMs = System.currentTimeMillis()

            // 1. UUID + 墓碑双向合并
            val plan = WebDavSyncCoordinator.mergeSnapshots(
                localWorks = localWorks,
                remoteEnvelope = remoteEnvelope,
                store = store,
                nowMs = nowMs,
            )

            // 2. 应用远端胜出变更（直走 DAO，不触发递归防抖推送）
            var dbChanged = false
            val db = dbHelper.writableDatabase
            if (plan.bookSemanticKeysToDeleteLocally.isNotEmpty() || plan.noteKeysToDeleteLocally.isNotEmpty()) {
                val allBooks = BookDao.getBooksForList(db)
                val bookIdByKey = allBooks.associateBy {
                    WebDavSyncCoordinator.bookSemanticKey(it.title, it.author)
                }
                plan.bookSemanticKeysToDeleteLocally.forEach { key ->
                    bookIdByKey[key]?.let { book ->
                        if (BookDao.archiveBook(db, book.id)) dbChanged = true
                    }
                }
                if (plan.noteKeysToDeleteLocally.isNotEmpty()) {
                    val notesByBook = plan.noteKeysToDeleteLocally.groupBy({ it.first }, { it.second })
                    notesByBook.forEach { (bookKey, contentsToDelete) ->
                        val book = bookIdByKey[bookKey] ?: return@forEach
                        val deleteSet = contentsToDelete.toSet()
                        NoteDao.getNotes(db, book.id).forEach { note ->
                            if (BackupHelper.normalizeContentKey(note.content) in deleteSet) {
                                if (NoteDao.archiveNote(db, note.id)) dbChanged = true
                            }
                        }
                    }
                }
            }

            var pulledWorks = plan.pulledWorksCount
            var pulledNotes = plan.pulledNotesCount
            if (plan.worksToImport.isNotEmpty()) {
                val (impW, impN) = NoteDao.importFullBackup(db, plan.worksToImport)
                pulledWorks = maxOf(pulledWorks, impW)
                pulledNotes = maxOf(pulledNotes, impN)
                dbChanged = true
            }
            if (dbChanged) {
                dbHelper.invalidateBookCacheForSync()
            }

            // 3. 条件 PUT（If-Match 旧 ETag；首次创建 If-None-Match: * 防双端并发覆盖）
            val pushJson = BackupHelper.generateJsonBackup(plan.mergedWorksForUpload, plan.mergedTombstones)
            var put = WebDavClient.putText(
                config = clientConfig,
                path = REMOTE_BACKUP,
                content = pushJson,
                ifMatchEtag = if (!firstSync) remote.etag else null,
                ifNoneMatchStar = firstSync,
            )

            // 409 可能是父目录缺失，重建后再带同一条件重试一次
            if (!put.success && put.httpCode == 409) {
                WebDavClient.makeCollection(clientConfig, REMOTE_DIR)
                put = WebDavClient.putText(
                    config = clientConfig,
                    path = REMOTE_BACKUP,
                    content = pushJson,
                    ifMatchEtag = if (!firstSync) remote.etag else null,
                    ifNoneMatchStar = firstSync,
                )
            }

            // HTTP 412 Precondition Failed：其他设备抢先写入 → 重拉合并重试
            if (put.isPreconditionFailed) {
                lastError = put.message
                continue
            }

            if (!put.success) {
                val message = "上传失败: ${put.message ?: "HTTP ${put.httpCode}"}"
                UserPreferencesManager.setWebDavLastSyncError(context, message)
                return SyncResult(false, pulledWorks, pulledNotes, 0, firstSync, message)
            }

            // 4. 保存最新 ETag（若服务器 PUT 未返回 ETag，补做一次 HEAD）
            val newEtag = put.etag ?: WebDavClient.head(clientConfig, REMOTE_BACKUP).etag
            store.lastRemoteEtag = newEtag
            saveMetadataStore(context, store)

            // 5. 更新远端清单（v6）
            WebDavClient.putText(
                clientConfig,
                REMOTE_MANIFEST,
                buildManifest(plan.mergedWorksForUpload.size, plan.mergedTombstones.size, newEtag),
            )
            UserPreferencesManager.setWebDavLastSyncAt(context, System.currentTimeMillis())
            UserPreferencesManager.setWebDavLastSyncError(context, null)

            return SyncResult(
                success = true,
                pulledWorks = pulledWorks,
                pulledNotes = pulledNotes,
                pushedWorks = plan.mergedWorksForUpload.size,
                firstSync = firstSync,
                message = if (firstSync) {
                    "首次上传完成：${plan.mergedWorksForUpload.size} 部藏品已备份至云端"
                } else {
                    "同步完成：拉入 $pulledWorks 部作品 / $pulledNotes 条笔记，云端共 ${plan.mergedWorksForUpload.size} 部（墓碑 ${plan.mergedTombstones.size}）"
                },
            )
        }

        val message = "同步冲突重试超限：${lastError ?: "远端持续更新中，请稍后重试"}"
        UserPreferencesManager.setWebDavLastSyncError(context, message)
        return SyncResult(false, 0, 0, 0, false, message)
    }

    private fun buildManifest(worksCount: Int, tombstonesCount: Int, etag: String?): String =
        JSONObject().apply {
            put("app", "ReadTrace")
            put("schemaVersion", BackupHelper.CURRENT_SCHEMA_VERSION)
            put("worksCount", worksCount)
            put("tombstonesCount", tombstonesCount)
            if (!etag.isNullOrBlank()) put("etag", etag)
            put("lastSyncAt", OffsetDateTime.now().toString())
            put("device", android.os.Build.MODEL ?: "Android")
        }.toString()
}
