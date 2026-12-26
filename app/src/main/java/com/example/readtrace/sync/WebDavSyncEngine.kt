package com.example.readtrace.sync

import android.content.Context
import com.example.readtrace.data.BookDao
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.data.NoteDao
import com.example.readtrace.data.UserPreferencesManager
import com.example.readtrace.util.AppExecutors
import com.example.readtrace.util.BackupHelper
import org.json.JSONObject
import java.io.File
import java.time.OffsetDateTime
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Local-First WebDAV 增量同步引擎（v6：写后防抖推送 + UUID 墓碑合并 + ETag 防覆盖 + 紧凑 gzip 与摘要跳过）
 *
 * 线程已全部收敛至 [AppExecutors]（不再自建独立线程池）。
 * 传输格式优先使用 `/readtrace/backup.json.gz`（紧凑 JSON + gzip，体积缩减约 4.4×），
 * 远端不存在 `.gz` 时自动回退读取旧版 `/readtrace/backup.json`；
 * 合并结果 SHA-256 摘要与上次上传一致时直接跳过 PUT。
 */
object WebDavSyncEngine {

    private val metaLock = Any()
    private val syncLock = Any()

    @Volatile
    private var pendingDebounceTask: ScheduledFuture<*>? = null

    @Volatile
    private var lastForegroundPullAtMs: Long = 0L

    private const val REMOTE_DIR = "/readtrace"
    private const val REMOTE_BACKUP_GZ = "/readtrace/backup.json.gz"
    private const val REMOTE_BACKUP_LEGACY = "/readtrace/backup.json"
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

    fun performSync(context: Context, onComplete: (SyncResult) -> Unit) {
        val appContext = context.applicationContext
        cancelPendingDebounce()
        AppExecutors.io.execute {
            val result = synchronized(syncLock) {
                runCatching { doSync(appContext, conditionalPullOnly = false) }
                    .getOrElse {
                        SyncResult(false, 0, 0, 0, false, "同步失败: ${it.message ?: "网络异常"}")
                    }
            }
            AppExecutors.onMain { onComplete(result) }
        }
    }

    fun performAutoSyncIfDue(context: Context, onComplete: ((SyncResult) -> Unit)? = null) {
        val appContext = context.applicationContext
        AppExecutors.io.execute {
            if (!isAutoSyncAllowed(appContext)) return@execute
            val lastSync = UserPreferencesManager.getWebDavLastSyncAt(appContext)
            val elapsedHours = (System.currentTimeMillis() - lastSync) / (1000 * 3600)
            if (elapsedHours < 12 && lastSync > 0) return@execute

            val result = synchronized(syncLock) {
                runCatching { doSync(appContext, conditionalPullOnly = false) }
                    .getOrElse {
                        SyncResult(false, 0, 0, 0, false, "静默同步异常: ${it.message ?: "网络波动"}")
                    }
            }
            if (onComplete != null) {
                AppExecutors.onMain { onComplete(result) }
            }
        }
    }

    fun pullIfForegroundDue(context: Context) {
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        if (now - lastForegroundPullAtMs < FOREGROUND_PULL_INTERVAL_MS) return
        lastForegroundPullAtMs = now
        AppExecutors.io.execute {
            if (!isAutoSyncAllowed(appContext)) return@execute
            synchronized(syncLock) {
                runCatching { doSync(appContext, conditionalPullOnly = true) }
            }
        }
    }

    fun scheduleDebouncedPush(context: Context) {
        val appContext = context.applicationContext
        synchronized(this) {
            pendingDebounceTask?.cancel(false)
            pendingDebounceTask = AppExecutors.scheduled.schedule(
                {
                    AppExecutors.io.execute {
                        if (!isAutoSyncAllowed(appContext)) return@execute
                        synchronized(syncLock) {
                            runCatching { doSync(appContext, conditionalPullOnly = false) }
                        }
                    }
                },
                DEBOUNCE_DELAY_MS,
                TimeUnit.MILLISECONDS,
            )
        }
    }

    fun notifyLocalDataChanged(context: Context) = scheduleDebouncedPush(context)

    fun notifyBookEdited(context: Context, title: String, author: String?) {
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        AppExecutors.io.execute {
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
        AppExecutors.io.execute {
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
        AppExecutors.io.execute {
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
        AppExecutors.io.execute {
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

        WebDavClient.makeCollection(clientConfig, REMOTE_DIR)

        var lastError: String? = null
        for (attempt in 1..MAX_ETAG_RETRIES) {
            val knownEtag = if (conditionalPullOnly && attempt == 1) store.lastRemoteEtag else null
            var remote = WebDavClient.getBytes(clientConfig, REMOTE_BACKUP_GZ, ifNoneMatchEtag = knownEtag)
            var remoteGzExists = remote.success && remote.httpCode != 404
            var remoteBodyText: String? = null

            if (!remote.success) {
                val msg = "远端不可达: ${remote.message ?: "HTTP ${remote.httpCode}"}"
                UserPreferencesManager.setWebDavLastSyncError(context, msg)
                return SyncResult(false, 0, 0, 0, false, msg)
            }
            if (remote.notModified) {
                UserPreferencesManager.setWebDavLastSyncAt(context, System.currentTimeMillis())
                UserPreferencesManager.setWebDavLastSyncError(context, null)
                return SyncResult(true, 0, 0, 0, false, "云端无新变更（ETag 未变）")
            }

            if (remoteGzExists && remote.rawBytes != null) {
                remoteBodyText = runCatching { BackupHelper.gzipDecompress(remote.rawBytes) }.getOrNull()
            } else if (!remoteGzExists) {
                // 向下兼容旧版明文 backup.json
                val legacy = WebDavClient.getText(clientConfig, REMOTE_BACKUP_LEGACY)
                if (!legacy.success) {
                    val msg = "远端不可达: ${legacy.message ?: "HTTP ${legacy.httpCode}"}"
                    UserPreferencesManager.setWebDavLastSyncError(context, msg)
                    return SyncResult(false, 0, 0, 0, false, msg)
                }
                remoteBodyText = legacy.body
                remote = legacy
            }

            val firstSync = remoteBodyText == null
            val remoteEnvelope = remoteBodyText?.let { body ->
                runCatching { BackupHelper.parseJsonBackupV6(body) }.getOrNull()
            }
            val localWorks = NoteDao.getAllFullWorkBackups(dbHelper.readableDatabase)
            val nowMs = System.currentTimeMillis()

            val plan = WebDavSyncCoordinator.mergeSnapshots(
                localWorks = localWorks,
                remoteEnvelope = remoteEnvelope,
                store = store,
                nowMs = nowMs,
            )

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

            // 机器同步一律紧凑 JSON + gzip，并用 SHA-256 摘要跳过无实质变化上传
            val compactJson = BackupHelper.generateJsonBackup(
                items = plan.mergedWorksForUpload,
                tombstones = plan.mergedTombstones,
                pretty = false,
            )
            val contentSha256 = BackupHelper.sha256Hex(compactJson)
            if (remoteGzExists && contentSha256 == store.lastUploadedSha256) {
                saveMetadataStore(context, store)
                UserPreferencesManager.setWebDavLastSyncAt(context, System.currentTimeMillis())
                UserPreferencesManager.setWebDavLastSyncError(context, null)
                return SyncResult(
                    success = true,
                    pulledWorks = pulledWorks,
                    pulledNotes = pulledNotes,
                    pushedWorks = plan.mergedWorksForUpload.size,
                    firstSync = false,
                    message = "同步完成：内容摘要未变化，已跳过上传",
                )
            }

            val compressedBytes = BackupHelper.gzipCompress(compactJson)
            var put = WebDavClient.putBytes(
                config = clientConfig,
                path = REMOTE_BACKUP_GZ,
                bytes = compressedBytes,
                contentType = "application/gzip",
                ifMatchEtag = if (remoteGzExists) remote.etag else null,
                ifNoneMatchStar = !remoteGzExists,
            )

            if (!put.success && put.httpCode == 409) {
                WebDavClient.makeCollection(clientConfig, REMOTE_DIR)
                put = WebDavClient.putBytes(
                    config = clientConfig,
                    path = REMOTE_BACKUP_GZ,
                    bytes = compressedBytes,
                    contentType = "application/gzip",
                    ifMatchEtag = if (remoteGzExists) remote.etag else null,
                    ifNoneMatchStar = !remoteGzExists,
                )
            }

            if (put.isPreconditionFailed) {
                lastError = put.message
                continue
            }

            if (!put.success) {
                val message = "上传失败: ${put.message ?: "HTTP ${put.httpCode}"}"
                UserPreferencesManager.setWebDavLastSyncError(context, message)
                return SyncResult(false, pulledWorks, pulledNotes, 0, firstSync, message)
            }

            val newEtag = put.etag ?: WebDavClient.head(clientConfig, REMOTE_BACKUP_GZ).etag
            store.lastRemoteEtag = newEtag
            store.lastUploadedSha256 = contentSha256
            saveMetadataStore(context, store)

            WebDavClient.putText(
                clientConfig,
                REMOTE_MANIFEST,
                buildManifest(plan.mergedWorksForUpload.size, plan.mergedTombstones.size, newEtag, contentSha256, compressedBytes.size),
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
                    "首次上传完成：${plan.mergedWorksForUpload.size} 部（gzip ${compressedBytes.size / 1024} KB）"
                } else {
                    "同步完成：拉入 $pulledWorks 部 / $pulledNotes 条，上传 gzip ${compressedBytes.size / 1024} KB"
                },
            )
        }

        val message = "同步冲突重试超限：${lastError ?: "远端持续更新中，请稍后重试"}"
        UserPreferencesManager.setWebDavLastSyncError(context, message)
        return SyncResult(false, 0, 0, 0, false, message)
    }

    private fun buildManifest(
        worksCount: Int,
        tombstonesCount: Int,
        etag: String?,
        contentSha256: String,
        gzipBytes: Int,
    ): String = JSONObject().apply {
        put("app", "ReadTrace")
        put("schemaVersion", BackupHelper.CURRENT_SCHEMA_VERSION)
        put("format", "json.gz")
        put("worksCount", worksCount)
        put("tombstonesCount", tombstonesCount)
        put("gzipBytes", gzipBytes)
        put("contentSha256", contentSha256)
        if (!etag.isNullOrBlank()) put("etag", etag)
        put("lastSyncAt", OffsetDateTime.now().toString())
        put("device", android.os.Build.MODEL ?: "Android")
    }.toString()
}
