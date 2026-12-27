package com.example.readtrace.sync

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.example.readtrace.auth.CloudAuthManager
import com.example.readtrace.auth.RemoteAuthProviders
import com.example.readtrace.community.repository.CommunityRepository
import com.example.readtrace.data.BookDao
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.data.MindprintDao
import com.example.readtrace.data.NoteDao
import com.example.readtrace.data.UserPreferencesManager
import com.example.readtrace.model.MediaType
import com.example.readtrace.sync.CloudSyncModels.CloudSyncStore
import com.example.readtrace.sync.CloudSyncModels.ConflictResolution
import com.example.readtrace.sync.CloudSyncModels.ENTITY_AUDIO_TRACKS
import com.example.readtrace.sync.CloudSyncModels.ENTITY_BOOKS
import com.example.readtrace.sync.CloudSyncModels.ENTITY_BOOK_CHARACTERS
import com.example.readtrace.sync.CloudSyncModels.ENTITY_BOOK_LOCATIONS
import com.example.readtrace.sync.CloudSyncModels.ENTITY_BOOK_MINDPRINTS
import com.example.readtrace.sync.CloudSyncModels.ENTITY_BOOK_OUTLINES
import com.example.readtrace.sync.CloudSyncModels.ENTITY_CURATOR_FAVORITES
import com.example.readtrace.sync.CloudSyncModels.ENTITY_EXHIBITIONS
import com.example.readtrace.sync.CloudSyncModels.ENTITY_EXHIBITION_COMMENTS
import com.example.readtrace.sync.CloudSyncModels.ENTITY_NOTES
import com.example.readtrace.sync.CloudSyncModels.ENTITY_READING_SESSIONS
import com.example.readtrace.sync.CloudSyncModels.ENTITY_USER_SETTINGS
import com.example.readtrace.sync.CloudSyncModels.EntityMeta
import com.example.readtrace.sync.CloudSyncModels.GLOBAL_SETTINGS_SYNC_ID
import com.example.readtrace.sync.CloudSyncModels.SyncedUserSettings
import com.example.readtrace.util.AppExecutors
import com.example.readtrace.util.BackupHelper
import java.io.File
import java.util.UUID
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * 路线 2 · Android 账号化增量同步引擎（全量 9 张表，零生产 SQLite Schema 改动）。
 *
 * 对接 `server/` Spring Boot 3 后端的 `/sync/pull` 与 `/sync/push` 接口：
 * 1. 先 `pull` 云端游标后的变更（先合并 `books`，再重放乱序暂存的孤儿记录与其余 8 张子表），
 *    统一复用 [SyncRecordMerger] LWW + 墓碑优先；
 * 2. 扫描本地全部 9 张表（含墓碑），通过侧车文件 `cloud_sync_meta.json`（v2）计算差量；
 * 3. 分批（≤ 200 条）`push`，遇 `401` 自动轮转刷新一次令牌，遇 `REV_MISMATCH` 合并后有界重试。
 */
object CloudSyncEngine {

    private val syncLock = Any()
    private val metaLock = Any()

    @Volatile
    private var pendingDebounceTask: ScheduledFuture<*>? = null

    @Volatile
    private var lastForegroundPullAtMs: Long = 0L

    @Volatile
    private var consecutiveAutoFailures: Int = 0

    @Volatile
    var isApplyingRemotePreferences: Boolean = false
        private set

    private const val META_FILE_NAME = "cloud_sync_meta.json"
    private const val DEBOUNCE_DELAY_MS = 2_500L
    private const val MAX_PUSH_BATCH = 100
    private const val PULL_LIMIT = 200

    data class SyncScopeCounts(
        val books: Int,
        val notes: Int,
        val exhibitions: Int,
        val comments: Int,
        val preferencesSynced: Boolean,
    )

    fun readScopeCounts(context: Context): SyncScopeCounts {
        val appContext = context.applicationContext
        val dbHelper = BookDatabaseHelper.getInstance(appContext)
        val books = runCatching { dbHelper.getTotalBooksCount() }.getOrDefault(0)
        val notes = runCatching { dbHelper.getTotalNotesCount() }.getOrDefault(0)
        val exhibitions = runCatching { CommunityRepository.getUserPublishedExhibitions(appContext).size }.getOrDefault(0)
        val comments = runCatching { CommunityRepository.getUserComments(appContext).size }.getOrDefault(0)
        val store = loadStore(appContext)
        val prefsSynced = store.globalMetasFor(ENTITY_USER_SETTINGS)[GLOBAL_SETTINGS_SYNC_ID]?.rev?.let { it > 0L } == true
        return SyncScopeCounts(books, notes, exhibitions, comments, prefsSynced)
    }

    data class SyncResult(
        val success: Boolean,
        val pulledCount: Int,
        val pushedCount: Int,
        val cursor: Long,
        val message: String,
    )

    fun performSync(context: Context, onComplete: (SyncResult) -> Unit) {
        val appContext = context.applicationContext
        cancelPendingDebounce()
        AppExecutors.io.execute {
            val result = synchronized(syncLock) {
                runCatching { doSync(appContext) }.getOrElse {
                    val msg = "云同步异常：${it.message ?: "网络不可达"}"
                    CloudAuthManager.updateSyncStats(appContext, CloudAuthManager.lastCursor(appContext), msg, msg)
                    SyncResult(false, 0, 0, CloudAuthManager.lastCursor(appContext), msg)
                }
            }
            if (result.success) consecutiveAutoFailures = 0
            AppExecutors.onMain { onComplete(result) }
        }
    }

    fun pullIfForegroundDue(context: Context) {
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        val intervalMs = CloudSyncModels.computeBackoffMs(consecutiveAutoFailures)
        if (now - lastForegroundPullAtMs < intervalMs) return
        lastForegroundPullAtMs = now
        AppExecutors.io.execute {
            if (!isAutoSyncAllowed(appContext)) return@execute
            synchronized(syncLock) {
                val res = runCatching { doSync(appContext) }.getOrNull()
                if (res?.success == true) consecutiveAutoFailures = 0
                else consecutiveAutoFailures = (consecutiveAutoFailures + 1).coerceAtMost(6)
            }
        }
    }

    fun scheduleDebouncedPush(context: Context) {
        val appContext = context.applicationContext
        if (!isAutoSyncAllowed(appContext)) return
        synchronized(this) {
            pendingDebounceTask?.cancel(false)
            pendingDebounceTask = AppExecutors.scheduled.schedule(
                {
                    AppExecutors.io.execute {
                        if (!isAutoSyncAllowed(appContext)) return@execute
                        synchronized(syncLock) {
                            val res = runCatching { doSync(appContext) }.getOrNull()
                            if (res?.success == true) consecutiveAutoFailures = 0
                            else consecutiveAutoFailures = (consecutiveAutoFailures + 1).coerceAtMost(6)
                        }
                    }
                },
                DEBOUNCE_DELAY_MS,
                TimeUnit.MILLISECONDS,
            )
        }
    }

    fun notifyLocalDataChanged(context: Context) = scheduleDebouncedPush(context)

    fun notifyBookDeleted(context: Context, bookId: Long) =
        notifyEntityDeleted(context, ENTITY_BOOKS, bookId)

    fun notifyNoteDeleted(context: Context, noteId: Long) =
        notifyEntityDeleted(context, ENTITY_NOTES, noteId)

    /** 通用墓碑标记（mindprints/favorites 传入对应 localBookId，其余子表传自身 SQLite 主键） */
    fun notifyEntityDeleted(context: Context, entityType: String, localId: Long) {
        val appContext = context.applicationContext
        if (!CloudAuthManager.isLoggedIn(appContext)) return
        val now = System.currentTimeMillis()
        AppExecutors.io.execute {
            updateStore(appContext) { store ->
                val meta = store.metasFor(entityType).remove(localId) ?: return@updateStore
                store.tombstonesFor(entityType)[meta.syncId] = meta.copy(
                    updatedAtEpochMs = now,
                    deletedAtEpochMs = now,
                    pending = true,
                )
            }
        }
        scheduleDebouncedPush(appContext)
    }

    fun clearSyncState(context: Context) {
        cancelPendingDebounce()
        consecutiveAutoFailures = 0
        lastForegroundPullAtMs = 0L
        synchronized(metaLock) {
            runCatching { metaFile(context.applicationContext).delete() }
        }
    }

    private fun cancelPendingDebounce() {
        synchronized(this) {
            pendingDebounceTask?.cancel(false)
            pendingDebounceTask = null
        }
    }

    private fun isAutoSyncAllowed(context: Context): Boolean = runCatching {
        UserPreferencesManager.isPrivacyConsentAccepted(context) && CloudAuthManager.isLoggedIn(context)
    }.getOrDefault(false)

    private fun metaFile(context: Context): File = File(context.filesDir, META_FILE_NAME)

    private fun loadStore(context: Context): CloudSyncStore = synchronized(metaLock) {
        val file = metaFile(context)
        val raw = if (file.exists()) runCatching { file.readText(Charsets.UTF_8) }.getOrNull() else null
        CloudSyncStore.fromJson(raw)
    }

    private fun saveStore(context: Context, store: CloudSyncStore) = synchronized(metaLock) {
        runCatching { metaFile(context).writeText(store.toJson(), Charsets.UTF_8) }
    }

    private fun updateStore(context: Context, mutator: (CloudSyncStore) -> Unit) = synchronized(metaLock) {
        val file = metaFile(context)
        val raw = if (file.exists()) runCatching { file.readText(Charsets.UTF_8) }.getOrNull() else null
        val store = CloudSyncStore.fromJson(raw)
        mutator(store)
        runCatching { file.writeText(store.toJson(), Charsets.UTF_8) }
    }

    private fun doSync(context: Context): SyncResult {
        val baseUrl = CloudAuthManager.activeBaseUrl(context)
        val client = RemoteAuthProviders.syncClient(baseUrl)
            ?: return SyncResult(false, 0, 0, 0L, "尚未配置云端后端地址")
        if (!CloudAuthManager.isLoggedIn(context)) {
            return SyncResult(false, 0, 0, 0L, "尚未登录云端账号")
        }

        val dbHelper = BookDatabaseHelper.getInstance(context)
        val db = dbHelper.writableDatabase
        val store = loadStore(context)
        val nowMs = System.currentTimeMillis()
        var dbChanged = false

        // 1. 拉取云端增量变更（遇 401 自动刷新一次；若服务端游标回退则重置基准并重拉）
        val pulledRecords = mutableListOf<RemoteSyncClient.RemoteRecord>()
        var hasMore = true
        var rollbackRecovered = false
        while (hasMore) {
            val pullRes = callWithRefresh(context) { token ->
                client.pull(token, cursor = store.cursor, limit = PULL_LIMIT)
            }
            when (pullRes) {
                is RemoteSyncClient.Result.Success -> {
                    if (!rollbackRecovered && CloudSyncModels.shouldResetCursorForRollback(store.cursor, pullRes.data.serverCursor)) {
                        rollbackRecovered = true
                        store.resetSyncBaseline()
                        pulledRecords.clear()
                        hasMore = true
                        continue
                    }
                    pulledRecords.addAll(pullRes.data.changes)
                    store.cursor = maxOf(store.cursor, pullRes.data.nextCursor)
                    hasMore = pullRes.data.hasMore
                }
                is RemoteSyncClient.Result.Failure -> {
                    val msg = if (pullRes.httpCode == 401) {
                        "登录已过期，请重新登录"
                    } else {
                        "拉取失败：${pullRes.message}"
                    }
                    CloudAuthManager.updateSyncStats(context, store.cursor, msg, msg)
                    return SyncResult(false, 0, 0, store.cursor, msg)
                }
            }
        }

        // 先合并根节点 books，再重放历史乱序孤儿记录 + 本次拉取的 8 张子表 + 3 类跨端偏好/展厅实体
        val pulledBooks = pulledRecords.filter { it.record.entityType == ENTITY_BOOKS }
        if (applyRemoteBooks(db, store, pulledBooks)) dbChanged = true

        val pendingOrphans = store.orphanedChildren.values.map { it.toRemoteRecord() }
        val pulledChildren = pulledRecords.filter { it.record.entityType in CloudSyncModels.CHILD_ENTITY_TYPES }
        if (applyRemoteChildren(db, store, pendingOrphans + pulledChildren)) dbChanged = true

        val pulledGlobals = pulledRecords.filter { it.record.entityType in CloudSyncModels.GLOBAL_ENTITY_TYPES }
        applyRemoteGlobals(context, store, pulledGlobals)

        // 2. 扫描本地全部 9 张 SQLite 表、墓碑及跨端偏好/展厅生成待推队列（含自选本地封面压缩上传）
        val pendingChanges = collectLocalPendingChanges(context, db, store, client, nowMs)

        // 3. 分批推送并处理并发冲突（REV_MISMATCH）
        var pushedCount = 0
        var queue = pendingChanges
        var retryRound = 0
        while (queue.isNotEmpty() && retryRound <= CloudSyncModels.MAX_CONFLICT_RETRIES) {
            val nextRetryQueue = mutableListOf<RemoteSyncClient.PushChange>()
            for (batch in queue.chunked(MAX_PUSH_BATCH)) {
                val sentMap = batch.associateBy { "${it.entityType}\u001f${it.syncId}" }
                val pushRes = callWithRefresh(context) { token ->
                    client.push(token, cursor = store.cursor, changes = batch)
                }
                when (pushRes) {
                    is RemoteSyncClient.Result.Success -> {
                        store.cursor = maxOf(store.cursor, pushRes.data.serverCursor)
                        pushRes.data.accepted.forEach { rec ->
                            val sent = sentMap["${rec.record.entityType}\u001f${rec.record.syncId}"]
                            markAccepted(store, rec, sent?.payloadJson)
                            pushedCount++
                        }
                        pushRes.data.conflicts.forEach { conflict ->
                            val sr = conflict.serverRecord
                            val local = sentMap["${sr.record.entityType}\u001f${sr.record.syncId}"]
                            if (local == null) {
                                if (applySingleRemote(context, db, store, sr)) dbChanged = true
                            } else {
                                when (val resolution = CloudSyncModels.reconcileConflict(local, sr, retryRound)) {
                                    is ConflictResolution.RetryLocal -> nextRetryQueue.add(resolution.updatedChange)
                                    is ConflictResolution.AcceptRemote -> {
                                        if (applySingleRemote(context, db, store, resolution.serverRecord)) {
                                            dbChanged = true
                                        }
                                    }
                                }
                            }
                        }
                    }
                    is RemoteSyncClient.Result.Failure -> {
                        saveStore(context, store)
                        if (dbChanged) dbHelper.invalidateBookCacheForSync()
                        val msg = if (pushRes.httpCode == 401) {
                            "登录已过期，请重新登录"
                        } else {
                            "上传失败：${pushRes.message}"
                        }
                        CloudAuthManager.updateSyncStats(context, store.cursor, msg, msg)
                        return SyncResult(false, pulledRecords.size, pushedCount, store.cursor, msg)
                    }
                }
            }
            queue = nextRetryQueue
            retryRound++
        }

        saveStore(context, store)
        if (dbChanged) dbHelper.invalidateBookCacheForSync()

        val orphanSuffix = if (store.orphanedChildren.isNotEmpty()) " · 待关联 ${store.orphanedChildren.size}" else ""
        val rollbackSuffix = if (rollbackRecovered) " · 已自愈游标回退" else ""
        val summary = "同步完成 · 拉取 ${pulledRecords.size} / 上传 $pushedCount · 游标 #${store.cursor}$orphanSuffix$rollbackSuffix"
        CloudAuthManager.updateSyncStats(context, store.cursor, summary, null)
        return SyncResult(true, pulledRecords.size, pushedCount, store.cursor, summary)
    }

    private fun <T> callWithRefresh(
        context: Context,
        block: (String) -> RemoteSyncClient.Result<T>,
    ): RemoteSyncClient.Result<T> {
        val first = block(CloudAuthManager.accessToken(context))
        if (first is RemoteSyncClient.Result.Failure && first.httpCode == 401) {
            if (CloudAuthManager.refreshSessionSync(context)) {
                return block(CloudAuthManager.accessToken(context))
            }
        }
        return first
    }

    // --------------------------------------------------------- 远端拉取应用

    private fun applyRemoteBooks(
        db: SQLiteDatabase,
        store: CloudSyncStore,
        records: List<RemoteSyncClient.RemoteRecord>,
    ): Boolean {
        if (records.isEmpty()) return false
        var changed = false
        val localBooks = BookDao.getBooks(db)
        val localBySemantic = localBooks
            .associateBy { WebDavSyncCoordinator.bookSemanticKey(it.title, it.author) }
            .toMutableMap()

        records.forEach { remote ->
            val rec = remote.record
            val existingLocalId = store.findBookLocalIdBySyncId(rec.syncId)
            val existingMeta = existingLocalId?.let { store.booksByLocalId[it] }
                ?: store.bookTombstones[rec.syncId]

            if (rec.isTombstone) {
                val localRec = existingMeta?.toSyncRecord(ENTITY_BOOKS)
                val winner = SyncRecordMerger.merge(localRec, rec)?.winner
                if (winner == rec || localRec == null) {
                    if (existingLocalId != null) {
                        if (BookDao.archiveBook(db, existingLocalId)) changed = true
                        store.booksByLocalId.remove(existingLocalId)
                    }
                    store.bookTombstones[rec.syncId] = EntityMeta(
                        syncId = rec.syncId,
                        rev = rec.rev,
                        updatedAtEpochMs = rec.updatedAtEpochMs,
                        deletedAtEpochMs = rec.deletedAtEpochMs,
                        pending = false,
                    )
                }
                return@forEach
            }

            val incomingBook = CloudSyncModels.bookFromPayload(rec.payload, rec.updatedAtEpochMs)
            val matchedLocal = existingLocalId?.let { id -> localBooks.firstOrNull { it.id == id } }
                ?: localBySemantic[WebDavSyncCoordinator.bookSemanticKey(incomingBook.title, incomingBook.author)]

            if (matchedLocal == null) {
                val localTomb = store.bookTombstones[rec.syncId]
                if (localTomb != null && isLocalTombstoneNewer(localTomb, rec)) return@forEach
                val newId = BookDao.insertBook(db, incomingBook)
                val hash = CloudSyncModels.stableHash(CloudSyncModels.bookPayloadJson(incomingBook.copy(id = newId)))
                store.booksByLocalId[newId] = EntityMeta(
                    syncId = rec.syncId,
                    rev = rec.rev,
                    updatedAtEpochMs = rec.updatedAtEpochMs,
                    lastSyncedHash = hash,
                    pending = false,
                )
                store.bookTombstones.remove(rec.syncId)
                localBySemantic[WebDavSyncCoordinator.bookSemanticKey(incomingBook.title, incomingBook.author)] =
                    incomingBook.copy(id = newId)
                changed = true
            } else {
                val incomingCoverId = CloudSyncModels.extractCloudCoverId(incomingBook.coverUrl)
                val localCoverId = matchedLocal.coverUrl?.let { localCoverFingerprint(it) }?.let { store.localCoverIndex[it] }
                val localEffectiveCover = if (incomingCoverId != null && incomingCoverId == localCoverId) {
                    incomingBook.coverUrl
                } else {
                    matchedLocal.coverUrl
                }
                val localMeta = store.booksByLocalId[matchedLocal.id]
                val localPayload = CloudSyncModels.bookPayloadJson(matchedLocal, coverUrlOverride = localEffectiveCover)
                val localTs = maxOf(
                    localMeta?.updatedAtEpochMs ?: 0L,
                    CloudSyncModels.parseEpochMs(matchedLocal.updatedAt, 0L),
                )
                val localRec = SyncRecordMerger.SyncRecord(ENTITY_BOOKS, rec.syncId, localMeta?.rev ?: 0L, localTs, null, localPayload)
                if (SyncRecordMerger.merge(localRec, rec)?.outcome == SyncRecordMerger.MergeOutcome.TAKE_REMOTE) {
                    val preservedCover = if (incomingCoverId != null && incomingCoverId == localCoverId) matchedLocal.coverUrl else incomingBook.coverUrl
                    val updated = CloudSyncModels.bookFromPayload(rec.payload, rec.updatedAtEpochMs, existing = matchedLocal)
                        .copy(coverUrl = preservedCover)
                    BookDao.updateBook(db, updated)
                    val hash = CloudSyncModels.stableHash(CloudSyncModels.bookPayloadJson(updated, coverUrlOverride = incomingBook.coverUrl))
                    store.booksByLocalId[matchedLocal.id] = EntityMeta(
                        syncId = rec.syncId,
                        rev = rec.rev,
                        updatedAtEpochMs = rec.updatedAtEpochMs,
                        lastSyncedHash = hash,
                        pending = false,
                    )
                    store.bookTombstones.remove(rec.syncId)
                    changed = true
                } else {
                    val needsPush = CloudSyncModels.stableHash(localPayload) != CloudSyncModels.stableHash(
                        CloudSyncModels.bookPayloadJson(CloudSyncModels.bookFromPayload(rec.payload, rec.updatedAtEpochMs, matchedLocal)),
                    )
                    store.booksByLocalId[matchedLocal.id] = EntityMeta(
                        syncId = rec.syncId,
                        rev = rec.rev,
                        updatedAtEpochMs = localTs,
                        lastSyncedHash = localMeta?.lastSyncedHash.orEmpty(),
                        pending = needsPush,
                    )
                }
            }
        }
        return changed
    }

    private fun applyRemoteChildren(
        db: SQLiteDatabase,
        store: CloudSyncStore,
        records: List<RemoteSyncClient.RemoteRecord>,
    ): Boolean {
        if (records.isEmpty()) return false
        var changed = false
        records.forEach { remote ->
            if (applySingleChild(db, store, remote)) changed = true
        }
        return changed
    }

    private fun applySingleRemote(
        context: Context,
        db: SQLiteDatabase,
        store: CloudSyncStore,
        remote: RemoteSyncClient.RemoteRecord,
    ): Boolean = when (remote.record.entityType) {
        ENTITY_BOOKS -> applyRemoteBooks(db, store, listOf(remote))
        in CloudSyncModels.CHILD_ENTITY_TYPES -> applySingleChild(db, store, remote)
        in CloudSyncModels.GLOBAL_ENTITY_TYPES -> {
            applyRemoteGlobals(context, store, listOf(remote))
            false
        }
        else -> false
    }

    private fun readLocalUserSettings(context: Context): SyncedUserSettings {
        val hubViews = MediaType.entries.associate { mt ->
            mt.databaseValue to UserPreferencesManager.isHubGridView(context, mt)
        }
        return SyncedUserSettings(
            themeStyleId = UserPreferencesManager.getThemeStyleId(context),
            nightMode = UserPreferencesManager.getNightMode(context),
            quietMode = UserPreferencesManager.isQuietMode(context),
            libraryGridView = UserPreferencesManager.isLibraryGridView(context),
            hubGridViews = hubViews,
            likedExhibitionIds = CommunityRepository.getLikedExhibitionIds(context),
        )
    }

    private fun applyRemoteGlobals(
        context: Context,
        store: CloudSyncStore,
        records: List<RemoteSyncClient.RemoteRecord>,
    ) {
        if (records.isEmpty()) return
        records.forEach { remote ->
            val rec = remote.record
            val et = rec.entityType
            val metas = store.globalMetasFor(et)
            val tombs = store.globalTombstonesFor(et)
            when (et) {
                ENTITY_USER_SETTINGS -> {
                    if (rec.isTombstone) return@forEach
                    val localMeta = metas[rec.syncId]
                    val localPayload = CloudSyncModels.userSettingsPayloadJson(readLocalUserSettings(context))
                    val localRec = localMeta?.let {
                        SyncRecordMerger.SyncRecord(et, rec.syncId, it.rev, it.updatedAtEpochMs, it.deletedAtEpochMs, localPayload)
                    }
                    if (localRec == null || SyncRecordMerger.merge(localRec, rec)?.outcome == SyncRecordMerger.MergeOutcome.TAKE_REMOTE) {
                        val incoming = CloudSyncModels.userSettingsFromPayload(rec.payload)
                        isApplyingRemotePreferences = true
                        try {
                            UserPreferencesManager.setThemeStyleId(context, incoming.themeStyleId)
                            UserPreferencesManager.setNightMode(context, incoming.nightMode)
                            UserPreferencesManager.setQuietMode(context, incoming.quietMode)
                            UserPreferencesManager.setLibraryGridView(context, incoming.libraryGridView)
                            incoming.hubGridViews.forEach { (key, isGrid) ->
                                MediaType.entries.firstOrNull { it.databaseValue == key }?.let { mt ->
                                    UserPreferencesManager.setHubGridView(context, mt, isGrid)
                                }
                            }
                            CommunityRepository.applySyncedLikes(context, incoming.likedExhibitionIds)
                        } finally {
                            isApplyingRemotePreferences = false
                        }
                        val hash = CloudSyncModels.stableHash(CloudSyncModels.userSettingsPayloadJson(incoming))
                        metas[rec.syncId] = EntityMeta(rec.syncId, rec.rev, rec.updatedAtEpochMs, null, hash, pending = false)
                    } else {
                        metas[rec.syncId] = localMeta.copy(rev = rec.rev)
                    }
                }
                ENTITY_EXHIBITIONS -> {
                    val existingMeta = metas[rec.syncId] ?: tombs[rec.syncId]
                    if (rec.isTombstone) {
                        val localRec = existingMeta?.toSyncRecord(et)
                        if (localRec == null || SyncRecordMerger.merge(localRec, rec)?.winner == rec) {
                            CommunityRepository.removeSyncedExhibition(context, rec.syncId)
                            metas.remove(rec.syncId)
                            tombs[rec.syncId] = EntityMeta(rec.syncId, rec.rev, rec.updatedAtEpochMs, rec.deletedAtEpochMs, pending = false)
                        }
                        return@forEach
                    }
                    val incoming = CloudSyncModels.exhibitionFromPayload(rec.payload) ?: return@forEach
                    val localMeta = metas[rec.syncId]
                    val localTomb = tombs[rec.syncId]
                    if (localTomb != null && isLocalTombstoneNewer(localTomb, rec)) return@forEach
                    val localRec = localMeta?.toSyncRecord(et)
                    if (localRec == null || SyncRecordMerger.merge(localRec, rec)?.outcome == SyncRecordMerger.MergeOutcome.TAKE_REMOTE) {
                        CommunityRepository.upsertSyncedExhibition(context, incoming)
                        val hash = CloudSyncModels.stableHash(CloudSyncModels.exhibitionPayloadJson(incoming))
                        metas[rec.syncId] = EntityMeta(rec.syncId, rec.rev, rec.updatedAtEpochMs, null, hash, pending = false)
                        tombs.remove(rec.syncId)
                    }
                }
                ENTITY_EXHIBITION_COMMENTS -> {
                    val existingMeta = metas[rec.syncId] ?: tombs[rec.syncId]
                    if (rec.isTombstone) {
                        val localRec = existingMeta?.toSyncRecord(et)
                        if (localRec == null || SyncRecordMerger.merge(localRec, rec)?.winner == rec) {
                            CommunityRepository.removeSyncedComment(context, rec.syncId)
                            metas.remove(rec.syncId)
                            tombs[rec.syncId] = EntityMeta(rec.syncId, rec.rev, rec.updatedAtEpochMs, rec.deletedAtEpochMs, pending = false)
                        }
                        return@forEach
                    }
                    val incoming = CloudSyncModels.exhibitionCommentFromPayload(rec.payload) ?: return@forEach
                    val localMeta = metas[rec.syncId]
                    val localTomb = tombs[rec.syncId]
                    if (localTomb != null && isLocalTombstoneNewer(localTomb, rec)) return@forEach
                    val localRec = localMeta?.toSyncRecord(et)
                    if (localRec == null || SyncRecordMerger.merge(localRec, rec)?.outcome == SyncRecordMerger.MergeOutcome.TAKE_REMOTE) {
                        CommunityRepository.upsertSyncedComment(context, incoming)
                        val hash = CloudSyncModels.stableHash(CloudSyncModels.exhibitionCommentPayloadJson(incoming))
                        metas[rec.syncId] = EntityMeta(rec.syncId, rec.rev, rec.updatedAtEpochMs, null, hash, pending = false)
                        tombs.remove(rec.syncId)
                    }
                }
            }
        }
    }

    private fun applySingleChild(
        db: SQLiteDatabase,
        store: CloudSyncStore,
        remote: RemoteSyncClient.RemoteRecord,
    ): Boolean {
        val rec = remote.record
        val et = rec.entityType
        val metas = store.metasFor(et)
        val tombs = store.tombstonesFor(et)
        val existingLocalId = store.findLocalIdBySyncId(et, rec.syncId)
        val existingMeta = existingLocalId?.let { metas[it] } ?: tombs[rec.syncId]

        if (rec.isTombstone) {
            val localRec = existingMeta?.toSyncRecord(et)
            val winner = SyncRecordMerger.merge(localRec, rec)?.winner
            var changed = false
            if (winner == rec || localRec == null) {
                if (existingLocalId != null) {
                    changed = deleteLocalChild(db, et, existingLocalId)
                    metas.remove(existingLocalId)
                }
                tombs[rec.syncId] = EntityMeta(
                    syncId = rec.syncId,
                    rev = rec.rev,
                    updatedAtEpochMs = rec.updatedAtEpochMs,
                    deletedAtEpochMs = rec.deletedAtEpochMs,
                    pending = false,
                    bookSyncId = existingMeta?.bookSyncId.orEmpty(),
                )
                store.removeOrphan(et, rec.syncId)
            }
            return changed
        }

        val bookSyncId = CloudSyncModels.extractBookSyncId(rec.payload)
        val localBookId = store.findBookLocalIdBySyncId(bookSyncId)
        if (localBookId == null) {
            // 父作品尚未到达：暂存入孤儿队列，待后续 sync 补齐后自动重放，避免丢记录
            if (bookSyncId.isNotEmpty()) store.upsertOrphan(remote)
            return false
        }
        store.removeOrphan(et, rec.syncId)

        val localTomb = tombs[rec.syncId]
        if (localTomb != null && isLocalTombstoneNewer(localTomb, rec)) return false

        return when (et) {
            ENTITY_NOTES -> applyRemoteNote(db, store, remote, localBookId, bookSyncId, existingLocalId)
            ENTITY_READING_SESSIONS -> applyRemoteReadingSession(db, store, remote, localBookId, bookSyncId, existingLocalId)
            ENTITY_BOOK_CHARACTERS -> applyRemoteCharacter(db, store, remote, localBookId, bookSyncId, existingLocalId)
            ENTITY_BOOK_OUTLINES -> applyRemoteOutline(db, store, remote, localBookId, bookSyncId, existingLocalId)
            ENTITY_BOOK_LOCATIONS -> applyRemoteLocation(db, store, remote, localBookId, bookSyncId, existingLocalId)
            ENTITY_BOOK_MINDPRINTS -> applyRemoteMindprint(db, store, remote, localBookId, bookSyncId)
            ENTITY_AUDIO_TRACKS -> applyRemoteAudioTrack(db, store, remote, localBookId, bookSyncId, existingLocalId)
            ENTITY_CURATOR_FAVORITES -> applyRemoteFavorite(db, store, remote, localBookId, bookSyncId)
            else -> false
        }
    }

    private fun deleteLocalChild(db: SQLiteDatabase, entityType: String, localId: Long): Boolean = when (entityType) {
        ENTITY_NOTES -> NoteDao.archiveNote(db, localId)
        ENTITY_READING_SESSIONS -> BookDao.deleteReadingSession(db, localId)
        ENTITY_BOOK_CHARACTERS -> BookDao.deleteCharacter(db, localId)
        ENTITY_BOOK_OUTLINES -> BookDao.deleteOutline(db, localId)
        ENTITY_BOOK_LOCATIONS -> BookDao.deleteLocation(db, localId)
        ENTITY_AUDIO_TRACKS -> {
            BookDao.deleteAudioTrack(db, localId)
            true
        }
        ENTITY_CURATOR_FAVORITES -> BookDao.removeFavoriteByBookId(db, localId)
        // mindprint 无软删表列，收到墓碑仅移除映射即可
        ENTITY_BOOK_MINDPRINTS -> false
        else -> false
    }

    private fun applyRemoteNote(
        db: SQLiteDatabase,
        store: CloudSyncStore,
        remote: RemoteSyncClient.RemoteRecord,
        localBookId: Long,
        bookSyncId: String,
        existingLocalId: Long?,
    ): Boolean {
        val rec = remote.record
        val incoming = CloudSyncModels.noteFromPayload(rec.payload, localBookId, rec.updatedAtEpochMs)
        if (incoming.content.isBlank()) return false
        val normContent = BackupHelper.normalizeContentKey(incoming.content)
        val matched = existingLocalId?.let { NoteDao.getNote(db, it) }
            ?: NoteDao.getNotes(db, localBookId).firstOrNull { BackupHelper.normalizeContentKey(it.content) == normContent }
        return mergeChildRecord(
            store = store,
            entityType = ENTITY_NOTES,
            rec = rec,
            localBookId = localBookId,
            bookSyncId = bookSyncId,
            matchedId = matched?.id,
            matchedTs = matched?.let { CloudSyncModels.parseEpochMs(it.updatedAt, 0L) } ?: 0L,
            matchedPayload = matched?.let { CloudSyncModels.notePayloadJson(it, bookSyncId) },
            insert = { NoteDao.insertNote(db, incoming) to CloudSyncModels.notePayloadJson(incoming, bookSyncId) },
            update = {
                val updated = CloudSyncModels.noteFromPayload(rec.payload, localBookId, rec.updatedAtEpochMs, existing = matched)
                NoteDao.updateNote(db, updated)
                CloudSyncModels.notePayloadJson(updated, bookSyncId)
            },
        )
    }

    private fun applyRemoteReadingSession(
        db: SQLiteDatabase,
        store: CloudSyncStore,
        remote: RemoteSyncClient.RemoteRecord,
        localBookId: Long,
        bookSyncId: String,
        existingLocalId: Long?,
    ): Boolean {
        val rec = remote.record
        val incoming = CloudSyncModels.readingSessionFromPayload(rec.payload, localBookId, rec.updatedAtEpochMs)
        val matched = existingLocalId?.let { BookDao.getReadingSession(db, it) }
            ?: BookDao.getReadingSessions(db, localBookId).firstOrNull {
                it.durationMinutes == incoming.durationMinutes &&
                    it.createdAt == incoming.createdAt &&
                    it.thought.orEmpty() == incoming.thought.orEmpty()
            }
        return mergeChildRecord(
            store = store,
            entityType = ENTITY_READING_SESSIONS,
            rec = rec,
            localBookId = localBookId,
            bookSyncId = bookSyncId,
            matchedId = matched?.id,
            matchedTs = matched?.let { CloudSyncModels.parseEpochMs(it.createdAt, 0L) } ?: 0L,
            matchedPayload = matched?.let { CloudSyncModels.readingSessionPayloadJson(it, bookSyncId) },
            insert = { BookDao.insertReadingSession(db, incoming) to CloudSyncModels.readingSessionPayloadJson(incoming, bookSyncId) },
            update = {
                val updated = CloudSyncModels.readingSessionFromPayload(rec.payload, localBookId, rec.updatedAtEpochMs, existing = matched)
                BookDao.updateReadingSession(db, updated)
                CloudSyncModels.readingSessionPayloadJson(updated, bookSyncId)
            },
        )
    }

    private fun applyRemoteCharacter(
        db: SQLiteDatabase,
        store: CloudSyncStore,
        remote: RemoteSyncClient.RemoteRecord,
        localBookId: Long,
        bookSyncId: String,
        existingLocalId: Long?,
    ): Boolean {
        val rec = remote.record
        val incoming = CloudSyncModels.characterFromPayload(rec.payload, localBookId, rec.updatedAtEpochMs)
        if (incoming.name.isBlank()) return false
        val matched = existingLocalId?.let { BookDao.getCharacter(db, it) }
            ?: BookDao.getCharacters(db, localBookId).firstOrNull { it.name.trim().equals(incoming.name, ignoreCase = true) }
        return mergeChildRecord(
            store = store,
            entityType = ENTITY_BOOK_CHARACTERS,
            rec = rec,
            localBookId = localBookId,
            bookSyncId = bookSyncId,
            matchedId = matched?.id,
            matchedTs = matched?.let { CloudSyncModels.parseEpochMs(it.createdAt, 0L) } ?: 0L,
            matchedPayload = matched?.let { CloudSyncModels.characterPayloadJson(it, bookSyncId) },
            insert = { BookDao.insertCharacter(db, incoming) to CloudSyncModels.characterPayloadJson(incoming, bookSyncId) },
            update = {
                val updated = CloudSyncModels.characterFromPayload(rec.payload, localBookId, rec.updatedAtEpochMs, existing = matched)
                BookDao.updateCharacter(db, updated)
                CloudSyncModels.characterPayloadJson(updated, bookSyncId)
            },
        )
    }

    private fun applyRemoteOutline(
        db: SQLiteDatabase,
        store: CloudSyncStore,
        remote: RemoteSyncClient.RemoteRecord,
        localBookId: Long,
        bookSyncId: String,
        existingLocalId: Long?,
    ): Boolean {
        val rec = remote.record
        val incoming = CloudSyncModels.outlineFromPayload(rec.payload, localBookId, rec.updatedAtEpochMs)
        if (incoming.title.isBlank()) return false
        val matched = existingLocalId?.let { BookDao.getOutline(db, it) }
            ?: BookDao.getOutlines(db, localBookId).firstOrNull {
                it.chapterOrder == incoming.chapterOrder && it.title.trim().equals(incoming.title, ignoreCase = true)
            }
        return mergeChildRecord(
            store = store,
            entityType = ENTITY_BOOK_OUTLINES,
            rec = rec,
            localBookId = localBookId,
            bookSyncId = bookSyncId,
            matchedId = matched?.id,
            matchedTs = matched?.let { CloudSyncModels.parseEpochMs(it.createdAt, 0L) } ?: 0L,
            matchedPayload = matched?.let { CloudSyncModels.outlinePayloadJson(it, bookSyncId) },
            insert = { BookDao.insertOutline(db, incoming) to CloudSyncModels.outlinePayloadJson(incoming, bookSyncId) },
            update = {
                val updated = CloudSyncModels.outlineFromPayload(rec.payload, localBookId, rec.updatedAtEpochMs, existing = matched)
                BookDao.updateOutline(db, updated)
                CloudSyncModels.outlinePayloadJson(updated, bookSyncId)
            },
        )
    }

    private fun applyRemoteLocation(
        db: SQLiteDatabase,
        store: CloudSyncStore,
        remote: RemoteSyncClient.RemoteRecord,
        localBookId: Long,
        bookSyncId: String,
        existingLocalId: Long?,
    ): Boolean {
        val rec = remote.record
        val incoming = CloudSyncModels.locationFromPayload(rec.payload, localBookId, rec.updatedAtEpochMs)
        if (incoming.name.isBlank()) return false
        val matched = existingLocalId?.let { BookDao.getLocation(db, it) }
            ?: BookDao.getLocations(db, localBookId).firstOrNull { it.name.trim().equals(incoming.name, ignoreCase = true) }
        return mergeChildRecord(
            store = store,
            entityType = ENTITY_BOOK_LOCATIONS,
            rec = rec,
            localBookId = localBookId,
            bookSyncId = bookSyncId,
            matchedId = matched?.id,
            matchedTs = matched?.let { CloudSyncModels.parseEpochMs(it.createdAt, 0L) } ?: 0L,
            matchedPayload = matched?.let { CloudSyncModels.locationPayloadJson(it, bookSyncId) },
            insert = { BookDao.insertLocation(db, incoming) to CloudSyncModels.locationPayloadJson(incoming, bookSyncId) },
            update = {
                val updated = CloudSyncModels.locationFromPayload(rec.payload, localBookId, rec.updatedAtEpochMs, existing = matched)
                BookDao.updateLocation(db, updated)
                CloudSyncModels.locationPayloadJson(updated, bookSyncId)
            },
        )
    }

    private fun applyRemoteMindprint(
        db: SQLiteDatabase,
        store: CloudSyncStore,
        remote: RemoteSyncClient.RemoteRecord,
        localBookId: Long,
        bookSyncId: String,
    ): Boolean {
        val rec = remote.record
        val existing = MindprintDao.getAllMindprints(db)[localBookId]
        val incoming = CloudSyncModels.mindprintFromPayload(rec.payload, localBookId, rec.updatedAtEpochMs, existing)
        return mergeChildRecord(
            store = store,
            entityType = ENTITY_BOOK_MINDPRINTS,
            rec = rec,
            localBookId = localBookId,
            bookSyncId = bookSyncId,
            matchedId = existing?.bookId,
            matchedTs = existing?.let { CloudSyncModels.parseEpochMs(it.updatedAt, 0L) } ?: 0L,
            matchedPayload = existing?.let { CloudSyncModels.mindprintPayloadJson(it, bookSyncId) },
            insert = {
                MindprintDao.saveMindprint(db, incoming, preserveUpdatedAt = true)
                localBookId to CloudSyncModels.mindprintPayloadJson(incoming, bookSyncId)
            },
            update = {
                MindprintDao.saveMindprint(db, incoming, preserveUpdatedAt = true)
                CloudSyncModels.mindprintPayloadJson(incoming, bookSyncId)
            },
        )
    }

    private fun applyRemoteAudioTrack(
        db: SQLiteDatabase,
        store: CloudSyncStore,
        remote: RemoteSyncClient.RemoteRecord,
        localBookId: Long,
        bookSyncId: String,
        existingLocalId: Long?,
    ): Boolean {
        val rec = remote.record
        val incoming = CloudSyncModels.audioTrackFromPayload(rec.payload, localBookId)
        if (incoming.title.isBlank()) return false
        val matched = existingLocalId?.let { BookDao.getAudioTrack(db, it) }
            ?: BookDao.getAudioTracks(db, localBookId).firstOrNull {
                it.trackOrder == incoming.trackOrder && it.title.trim().equals(incoming.title, ignoreCase = true)
            }
        return mergeChildRecord(
            store = store,
            entityType = ENTITY_AUDIO_TRACKS,
            rec = rec,
            localBookId = localBookId,
            bookSyncId = bookSyncId,
            matchedId = matched?.id,
            matchedTs = 0L,
            matchedPayload = matched?.let { CloudSyncModels.audioTrackPayloadJson(it, bookSyncId) },
            insert = { BookDao.insertAudioTrack(db, incoming) to CloudSyncModels.audioTrackPayloadJson(incoming, bookSyncId) },
            update = {
                val updated = CloudSyncModels.audioTrackFromPayload(rec.payload, localBookId, existing = matched)
                BookDao.updateAudioTrack(db, updated)
                CloudSyncModels.audioTrackPayloadJson(updated, bookSyncId)
            },
        )
    }

    private fun applyRemoteFavorite(
        db: SQLiteDatabase,
        store: CloudSyncStore,
        remote: RemoteSyncClient.RemoteRecord,
        localBookId: Long,
        bookSyncId: String,
    ): Boolean {
        val rec = remote.record
        val incoming = CloudSyncModels.favoriteFromPayload(rec.payload, rec.updatedAtEpochMs)
        val existing = BookDao.getAllFavoritesLite(db).firstOrNull { it.bookId == localBookId }
        val canonicalPayload = CloudSyncModels.favoritePayloadJson(
            bookSyncId, incoming.mediaType, incoming.rankOrder, incoming.customTagline, incoming.createdAt,
        )
        return mergeChildRecord(
            store = store,
            entityType = ENTITY_CURATOR_FAVORITES,
            rec = rec,
            localBookId = localBookId,
            bookSyncId = bookSyncId,
            matchedId = existing?.bookId,
            matchedTs = existing?.let { CloudSyncModels.parseEpochMs(it.createdAt, 0L) } ?: 0L,
            matchedPayload = existing?.let {
                CloudSyncModels.favoritePayloadJson(bookSyncId, it.mediaType, it.rankOrder, it.customTagline, it.createdAt)
            },
            insert = {
                BookDao.upsertFavoriteByBookId(
                    db, localBookId, incoming.mediaType, incoming.rankOrder, incoming.customTagline, incoming.createdAt,
                )
                localBookId to canonicalPayload
            },
            update = {
                BookDao.upsertFavoriteByBookId(
                    db, localBookId, incoming.mediaType, incoming.rankOrder, incoming.customTagline, incoming.createdAt,
                )
                canonicalPayload
            },
        )
    }

    private fun mergeChildRecord(
        store: CloudSyncStore,
        entityType: String,
        rec: SyncRecordMerger.SyncRecord<String>,
        localBookId: Long,
        bookSyncId: String,
        matchedId: Long?,
        matchedTs: Long,
        matchedPayload: String?,
        insert: () -> Pair<Long, String>,
        update: () -> String,
    ): Boolean {
        val metas = store.metasFor(entityType)
        val tombs = store.tombstonesFor(entityType)
        if (matchedId == null) {
            val (newId, payload) = insert()
            metas[newId] = EntityMeta(
                syncId = rec.syncId,
                rev = rec.rev,
                updatedAtEpochMs = rec.updatedAtEpochMs,
                lastSyncedHash = CloudSyncModels.stableHash(payload),
                pending = false,
                localBookId = localBookId,
                bookSyncId = bookSyncId,
            )
            tombs.remove(rec.syncId)
            return true
        }
        val localMeta = metas[matchedId]
        val localTs = maxOf(localMeta?.updatedAtEpochMs ?: 0L, matchedTs)
        val localRec = SyncRecordMerger.SyncRecord(entityType, rec.syncId, localMeta?.rev ?: 0L, localTs, null, matchedPayload.orEmpty())
        return if (SyncRecordMerger.merge(localRec, rec)?.outcome == SyncRecordMerger.MergeOutcome.TAKE_REMOTE) {
            val payload = update()
            metas[matchedId] = EntityMeta(
                syncId = rec.syncId,
                rev = rec.rev,
                updatedAtEpochMs = rec.updatedAtEpochMs,
                lastSyncedHash = CloudSyncModels.stableHash(payload),
                pending = false,
                localBookId = localBookId,
                bookSyncId = bookSyncId,
            )
            tombs.remove(rec.syncId)
            true
        } else {
            metas[matchedId] = EntityMeta(
                syncId = rec.syncId,
                rev = rec.rev,
                updatedAtEpochMs = localTs,
                lastSyncedHash = localMeta?.lastSyncedHash.orEmpty(),
                pending = localMeta?.pending == true,
                localBookId = localBookId,
                bookSyncId = bookSyncId,
            )
            false
        }
    }

    // --------------------------------------------------------- 本地变更扫描与推送

    private fun localCoverFingerprint(rawPath: String): String? {
        val file = File(rawPath.trim())
        if (!file.exists() || !file.isFile) return null
        return "${file.absolutePath}:${file.lastModified()}:${file.length()}"
    }

    /** 将本地自选封面压缩并内容寻址上传至 `/sync/covers/{coverId}`；失败时不阻塞作品元数据同步并保留 pending 重试 */
    private fun resolveCoverForPush(
        context: Context,
        store: CloudSyncStore,
        rawCoverUrl: String?,
        client: RemoteSyncClient,
    ): Pair<String?, Boolean> {
        val trimmed = rawCoverUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null to true
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) ||
            com.example.readtrace.util.CoverImageHelper.isLanCoverKey(trimmed) ||
            CloudSyncModels.isCloudCoverKey(trimmed)
        ) {
            return trimmed to true
        }
        val fp = localCoverFingerprint(trimmed) ?: return null to true
        val cachedCoverId = store.localCoverIndex[fp]
        if (cachedCoverId != null && cachedCoverId in store.uploadedCoverIds) {
            return "${CloudSyncModels.CLOUD_COVER_KEY_PREFIX}$cachedCoverId" to true
        }
        val compressed = com.example.readtrace.util.CoverImageHelper.encodeCoverForCloudUpload(trimmed)
            ?: return null to true
        val coverId = CloudSyncModels.sha256Hex(compressed).take(32)
        if (coverId in store.uploadedCoverIds) {
            store.localCoverIndex[fp] = coverId
            return "${CloudSyncModels.CLOUD_COVER_KEY_PREFIX}$coverId" to true
        }
        val uploadRes = callWithRefresh(context) { token ->
            client.uploadBookCover(token, coverId, compressed, "image/jpeg")
        }
        return if (uploadRes is RemoteSyncClient.Result.Success) {
            store.uploadedCoverIds.add(coverId)
            store.localCoverIndex[fp] = coverId
            "${CloudSyncModels.CLOUD_COVER_KEY_PREFIX}$coverId" to true
        } else {
            // 上传失败时不把手机绝对路径发给云端，标记待重试
            null to false
        }
    }

    private fun collectLocalPendingChanges(
        context: Context,
        db: SQLiteDatabase,
        store: CloudSyncStore,
        client: RemoteSyncClient,
        nowMs: Long,
    ): List<RemoteSyncClient.PushChange> {
        val changes = mutableListOf<RemoteSyncClient.PushChange>()

        // 1. Books
        val liveBooks = BookDao.getBooks(db)
        val liveBookIds = liveBooks.map { it.id }.toSet()
        markMissingAsTombstones(store, ENTITY_BOOKS, liveBookIds, nowMs)

        liveBooks.forEach { book ->
            val (effectiveCoverUrl, coverSynced) = if (com.example.readtrace.util.CoverImageHelper.isLocalFileCoverPath(book.coverUrl)) {
                val fp = book.coverUrl?.let { localCoverFingerprint(it) }
                val cachedId = fp?.let { store.localCoverIndex[it] }
                if (cachedId != null && cachedId in store.uploadedCoverIds) {
                    "${CloudSyncModels.CLOUD_COVER_KEY_PREFIX}$cachedId" to true
                } else {
                    resolveCoverForPush(context, store, book.coverUrl, client)
                }
            } else {
                book.coverUrl to true
            }
            val payload = CloudSyncModels.bookPayloadJson(book, coverUrlOverride = effectiveCoverUrl)
            val hash = CloudSyncModels.stableHash(payload)
            val existing = store.booksByLocalId[book.id]
            if (existing == null) {
                val syncId = UUID.randomUUID().toString()
                val ts = CloudSyncModels.parseEpochMs(book.updatedAt, nowMs)
                store.booksByLocalId[book.id] = EntityMeta(syncId, 0L, ts, null, "", pending = true)
                changes.add(RemoteSyncClient.PushChange(ENTITY_BOOKS, syncId, 0L, ts, null, payload))
            } else if (existing.pending || existing.lastSyncedHash != hash || !coverSynced) {
                val ts = maxOf(existing.updatedAtEpochMs + 1L, CloudSyncModels.parseEpochMs(book.updatedAt, nowMs))
                store.booksByLocalId[book.id] = existing.copy(updatedAtEpochMs = ts, pending = true)
                changes.add(RemoteSyncClient.PushChange(ENTITY_BOOKS, existing.syncId, existing.rev, ts, null, payload))
            }
        }
        appendPendingTombstones(store, ENTITY_BOOKS, nowMs, changes)

        // 2. 8 张子表（仅扫描父作品已分配 syncId 的记录）
        val liveNotes = mutableSetOf<Long>()
        val liveSessions = mutableSetOf<Long>()
        val liveChars = mutableSetOf<Long>()
        val liveOutlines = mutableSetOf<Long>()
        val liveLocs = mutableSetOf<Long>()
        val liveTracks = mutableSetOf<Long>()
        val allMindprints = MindprintDao.getAllMindprints(db)
        val liveMindprints = mutableSetOf<Long>()
        val allFavorites = BookDao.getAllFavoritesLite(db).associateBy { it.bookId }
        val liveFavorites = mutableSetOf<Long>()

        liveBooks.forEach { book ->
            val bookSyncId = store.booksByLocalId[book.id]?.syncId ?: return@forEach

            NoteDao.getNotes(db, book.id).forEach { note ->
                liveNotes.add(note.id)
                enqueueChild(store, ENTITY_NOTES, note.id, book.id, bookSyncId, CloudSyncModels.notePayloadJson(note, bookSyncId), CloudSyncModels.parseEpochMs(note.updatedAt, nowMs), nowMs, changes)
            }
            BookDao.getReadingSessions(db, book.id).forEach { rs ->
                liveSessions.add(rs.id)
                enqueueChild(store, ENTITY_READING_SESSIONS, rs.id, book.id, bookSyncId, CloudSyncModels.readingSessionPayloadJson(rs, bookSyncId), CloudSyncModels.parseEpochMs(rs.createdAt, nowMs), nowMs, changes)
            }
            BookDao.getCharacters(db, book.id).forEach { ch ->
                liveChars.add(ch.id)
                enqueueChild(store, ENTITY_BOOK_CHARACTERS, ch.id, book.id, bookSyncId, CloudSyncModels.characterPayloadJson(ch, bookSyncId), CloudSyncModels.parseEpochMs(ch.createdAt, nowMs), nowMs, changes)
            }
            BookDao.getOutlines(db, book.id).forEach { ol ->
                liveOutlines.add(ol.id)
                enqueueChild(store, ENTITY_BOOK_OUTLINES, ol.id, book.id, bookSyncId, CloudSyncModels.outlinePayloadJson(ol, bookSyncId), CloudSyncModels.parseEpochMs(ol.createdAt, nowMs), nowMs, changes)
            }
            BookDao.getLocations(db, book.id).forEach { loc ->
                liveLocs.add(loc.id)
                enqueueChild(store, ENTITY_BOOK_LOCATIONS, loc.id, book.id, bookSyncId, CloudSyncModels.locationPayloadJson(loc, bookSyncId), CloudSyncModels.parseEpochMs(loc.createdAt, nowMs), nowMs, changes)
            }
            BookDao.getAudioTracks(db, book.id).forEach { tr ->
                liveTracks.add(tr.id)
                enqueueChild(store, ENTITY_AUDIO_TRACKS, tr.id, book.id, bookSyncId, CloudSyncModels.audioTrackPayloadJson(tr, bookSyncId), nowMs, nowMs, changes)
            }
            allMindprints[book.id]?.let { mp ->
                liveMindprints.add(book.id)
                enqueueChild(
                    store, ENTITY_BOOK_MINDPRINTS, book.id, book.id, bookSyncId,
                    CloudSyncModels.mindprintPayloadJson(mp, bookSyncId),
                    CloudSyncModels.parseEpochMs(mp.updatedAt, nowMs), nowMs, changes,
                    fixedSyncId = CloudSyncModels.deterministicMindprintSyncId(bookSyncId),
                )
            }
            allFavorites[book.id]?.let { fav ->
                liveFavorites.add(book.id)
                enqueueChild(
                    store, ENTITY_CURATOR_FAVORITES, book.id, book.id, bookSyncId,
                    CloudSyncModels.favoritePayloadJson(bookSyncId, fav.mediaType, fav.rankOrder, fav.customTagline, fav.createdAt),
                    CloudSyncModels.parseEpochMs(fav.createdAt, nowMs), nowMs, changes,
                    fixedSyncId = CloudSyncModels.deterministicFavoriteSyncId(bookSyncId),
                )
            }
        }

        val liveSets = mapOf(
            ENTITY_NOTES to liveNotes,
            ENTITY_READING_SESSIONS to liveSessions,
            ENTITY_BOOK_CHARACTERS to liveChars,
            ENTITY_BOOK_OUTLINES to liveOutlines,
            ENTITY_BOOK_LOCATIONS to liveLocs,
            ENTITY_AUDIO_TRACKS to liveTracks,
            ENTITY_BOOK_MINDPRINTS to liveMindprints,
            ENTITY_CURATOR_FAVORITES to liveFavorites,
        )
        CloudSyncModels.CHILD_ENTITY_TYPES.forEach { et ->
            markMissingAsTombstones(store, et, liveSets[et].orEmpty(), nowMs)
            appendPendingTombstones(store, et, nowMs, changes)
        }

        // 3. 跨端偏好（user_settings）与个人展厅/留言（exhibitions / exhibition_comments）
        val settingsPayload = CloudSyncModels.userSettingsPayloadJson(readLocalUserSettings(context))
        enqueueGlobal(store, ENTITY_USER_SETTINGS, GLOBAL_SETTINGS_SYNC_ID, settingsPayload, nowMs, changes)

        val liveExIds = mutableSetOf<String>()
        CommunityRepository.getUserPublishedExhibitions(context).forEach { ex ->
            val sid = CloudSyncModels.safeSyncIdFor(ex.id)
            liveExIds.add(sid)
            enqueueGlobal(store, ENTITY_EXHIBITIONS, sid, CloudSyncModels.exhibitionPayloadJson(ex), nowMs, changes)
        }
        markMissingGlobalTombstones(store, ENTITY_EXHIBITIONS, liveExIds, nowMs, changes)

        val liveCommentIds = mutableSetOf<String>()
        CommunityRepository.getUserComments(context).forEach { c ->
            val sid = CloudSyncModels.safeSyncIdFor(c.id)
            liveCommentIds.add(sid)
            enqueueGlobal(store, ENTITY_EXHIBITION_COMMENTS, sid, CloudSyncModels.exhibitionCommentPayloadJson(c), nowMs, changes)
        }
        markMissingGlobalTombstones(store, ENTITY_EXHIBITION_COMMENTS, liveCommentIds, nowMs, changes)

        return changes
    }

    private fun enqueueGlobal(
        store: CloudSyncStore,
        entityType: String,
        syncId: String,
        payload: String,
        nowMs: Long,
        changes: MutableList<RemoteSyncClient.PushChange>,
    ) {
        val metas = store.globalMetasFor(entityType)
        val hash = CloudSyncModels.stableHash(payload)
        val existing = metas[syncId]
        if (existing == null) {
            metas[syncId] = EntityMeta(syncId, 0L, nowMs, null, "", pending = true)
            changes.add(RemoteSyncClient.PushChange(entityType, syncId, 0L, nowMs, null, payload))
        } else if (existing.pending || existing.lastSyncedHash != hash) {
            val ts = maxOf(existing.updatedAtEpochMs + 1L, nowMs)
            metas[syncId] = existing.copy(updatedAtEpochMs = ts, pending = true)
            changes.add(RemoteSyncClient.PushChange(entityType, syncId, existing.rev, ts, null, payload))
        }
    }

    private fun markMissingGlobalTombstones(
        store: CloudSyncStore,
        entityType: String,
        liveIds: Set<String>,
        nowMs: Long,
        changes: MutableList<RemoteSyncClient.PushChange>,
    ) {
        val metas = store.globalMetasFor(entityType)
        val tombs = store.globalTombstonesFor(entityType)
        metas.keys.filter { it !in liveIds }.forEach { sid ->
            val meta = metas.remove(sid) ?: return@forEach
            tombs[sid] = meta.copy(updatedAtEpochMs = nowMs, deletedAtEpochMs = nowMs, pending = true)
        }
        tombs.values.filter { it.pending }.forEach { tomb ->
            val deletedAt = tomb.deletedAtEpochMs ?: nowMs
            changes.add(RemoteSyncClient.PushChange(entityType, tomb.syncId, tomb.rev, maxOf(tomb.updatedAtEpochMs, deletedAt), deletedAt, "{}"))
        }
    }

    private fun enqueueChild(
        store: CloudSyncStore,
        entityType: String,
        localId: Long,
        localBookId: Long,
        bookSyncId: String,
        payload: String,
        itemTs: Long,
        nowMs: Long,
        changes: MutableList<RemoteSyncClient.PushChange>,
        fixedSyncId: String? = null,
    ) {
        val metas = store.metasFor(entityType)
        val hash = CloudSyncModels.stableHash(payload)
        val existing = metas[localId]
        if (existing == null) {
            val syncId = fixedSyncId ?: UUID.randomUUID().toString()
            val ts = if (itemTs > 0L) itemTs else nowMs
            metas[localId] = EntityMeta(syncId, 0L, ts, null, "", pending = true, localBookId = localBookId, bookSyncId = bookSyncId)
            changes.add(RemoteSyncClient.PushChange(entityType, syncId, 0L, ts, null, payload))
        } else if (existing.pending || existing.lastSyncedHash != hash) {
            val ts = maxOf(existing.updatedAtEpochMs + 1L, itemTs)
            metas[localId] = existing.copy(updatedAtEpochMs = ts, pending = true, localBookId = localBookId, bookSyncId = bookSyncId)
            changes.add(RemoteSyncClient.PushChange(entityType, existing.syncId, existing.rev, ts, null, payload))
        }
    }

    private fun markMissingAsTombstones(
        store: CloudSyncStore,
        entityType: String,
        liveIds: Set<Long>,
        nowMs: Long,
    ) {
        val metas = store.metasFor(entityType)
        val tombs = store.tombstonesFor(entityType)
        val missingIds = metas.keys.filter { it !in liveIds }
        missingIds.forEach { localId ->
            val meta = metas.remove(localId) ?: return@forEach
            tombs[meta.syncId] = meta.copy(
                updatedAtEpochMs = nowMs,
                deletedAtEpochMs = nowMs,
                pending = true,
            )
        }
    }

    private fun appendPendingTombstones(
        store: CloudSyncStore,
        entityType: String,
        nowMs: Long,
        changes: MutableList<RemoteSyncClient.PushChange>,
    ) {
        store.tombstonesFor(entityType).values.filter { it.pending }.forEach { tomb ->
            val deletedAt = tomb.deletedAtEpochMs ?: nowMs
            changes.add(
                RemoteSyncClient.PushChange(
                    entityType,
                    tomb.syncId,
                    tomb.rev,
                    maxOf(tomb.updatedAtEpochMs, deletedAt),
                    deletedAt,
                    "{}",
                ),
            )
        }
    }

    private fun markAccepted(
        store: CloudSyncStore,
        accepted: RemoteSyncClient.RemoteRecord,
        sentPayloadJson: String?,
    ) {
        val rec = accepted.record
        val canonicalPayload = sentPayloadJson ?: rec.payload
        if (rec.entityType in CloudSyncModels.GLOBAL_ENTITY_TYPES) {
            val metas = store.globalMetasFor(rec.entityType)
            val tombs = store.globalTombstonesFor(rec.entityType)
            if (rec.isTombstone) {
                tombs[rec.syncId] = EntityMeta(rec.syncId, rec.rev, rec.updatedAtEpochMs, rec.deletedAtEpochMs, pending = false)
            } else {
                metas[rec.syncId] = EntityMeta(
                    syncId = rec.syncId,
                    rev = rec.rev,
                    updatedAtEpochMs = rec.updatedAtEpochMs,
                    deletedAtEpochMs = null,
                    lastSyncedHash = CloudSyncModels.stableHash(canonicalPayload),
                    pending = false,
                )
            }
            return
        }
        val metas = store.metasFor(rec.entityType)
        val tombs = store.tombstonesFor(rec.entityType)
        if (rec.isTombstone) {
            val prev = tombs[rec.syncId]
            tombs[rec.syncId] = EntityMeta(
                syncId = rec.syncId,
                rev = rec.rev,
                updatedAtEpochMs = rec.updatedAtEpochMs,
                deletedAtEpochMs = rec.deletedAtEpochMs,
                pending = false,
                bookSyncId = prev?.bookSyncId.orEmpty(),
            )
        } else {
            val localId = store.findLocalIdBySyncId(rec.entityType, rec.syncId) ?: return
            val prev = metas[localId] ?: return
            metas[localId] = prev.copy(
                rev = rec.rev,
                updatedAtEpochMs = rec.updatedAtEpochMs,
                deletedAtEpochMs = null,
                lastSyncedHash = CloudSyncModels.stableHash(canonicalPayload),
                pending = false,
            )
        }
    }

    private fun EntityMeta.toSyncRecord(entityType: String): SyncRecordMerger.SyncRecord<String> =
        SyncRecordMerger.SyncRecord(entityType, syncId, rev, updatedAtEpochMs, deletedAtEpochMs, "{}")

    private fun isLocalTombstoneNewer(localTomb: EntityMeta, remote: SyncRecordMerger.SyncRecord<String>): Boolean =
        SyncRecordMerger.merge(localTomb.toSyncRecord(remote.entityType), remote)?.outcome ==
            SyncRecordMerger.MergeOutcome.KEEP_LOCAL
}
