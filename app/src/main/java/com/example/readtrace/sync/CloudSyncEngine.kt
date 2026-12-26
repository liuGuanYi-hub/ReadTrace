package com.example.readtrace.sync

import android.content.Context
import com.example.readtrace.auth.CloudAuthManager
import com.example.readtrace.auth.RemoteAuthProviders
import com.example.readtrace.data.BookDao
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.data.NoteDao
import com.example.readtrace.data.UserPreferencesManager
import com.example.readtrace.sync.CloudSyncModels.CloudSyncStore
import com.example.readtrace.sync.CloudSyncModels.ConflictResolution
import com.example.readtrace.sync.CloudSyncModels.ENTITY_BOOKS
import com.example.readtrace.sync.CloudSyncModels.ENTITY_NOTES
import com.example.readtrace.sync.CloudSyncModels.EntityMeta
import com.example.readtrace.util.AppExecutors
import com.example.readtrace.util.BackupHelper
import java.io.File
import java.util.UUID
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * 路线 2 · Android 账号化增量同步引擎（零生产 SQLite Schema 改动）。
 *
 * 对接 `server/` Spring Boot 3 后端的 `/sync/pull` 与 `/sync/push` 接口：
 * 1. 先 `pull` 云端游标后的变更（先合并 `books` 再合并 `notes`），复用 [SyncRecordMerger] LWW + 墓碑优先；
 * 2. 扫描本地 `books` 与 `notes`（及归档墓碑），通过侧车文件 `cloud_sync_meta.json` 计算差量；
 * 3. 分批（≤ 200 条）`push`，遇 `401` 自动轮转刷新一次令牌，遇 `REV_MISMATCH` 合并后有界重试。
 */
object CloudSyncEngine {

    private val syncLock = Any()
    private val metaLock = Any()

    @Volatile
    private var pendingDebounceTask: ScheduledFuture<*>? = null

    @Volatile
    private var lastForegroundPullAtMs: Long = 0L

    private const val META_FILE_NAME = "cloud_sync_meta.json"
    private const val DEBOUNCE_DELAY_MS = 2_500L
    private const val FOREGROUND_PULL_INTERVAL_MS = 60_000L
    private const val MAX_PUSH_BATCH = 200
    private const val PULL_LIMIT = 200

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
            AppExecutors.onMain { onComplete(result) }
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
                runCatching { doSync(appContext) }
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
                            runCatching { doSync(appContext) }
                        }
                    }
                },
                DEBOUNCE_DELAY_MS,
                TimeUnit.MILLISECONDS,
            )
        }
    }

    fun notifyLocalDataChanged(context: Context) = scheduleDebouncedPush(context)

    fun notifyBookDeleted(context: Context, bookId: Long) {
        val appContext = context.applicationContext
        if (!CloudAuthManager.isLoggedIn(appContext)) return
        val now = System.currentTimeMillis()
        AppExecutors.io.execute {
            updateStore(appContext) { store ->
                val meta = store.booksByLocalId.remove(bookId) ?: return@updateStore
                store.bookTombstones[meta.syncId] = meta.copy(
                    updatedAtEpochMs = now,
                    deletedAtEpochMs = now,
                    pending = true,
                )
            }
        }
        scheduleDebouncedPush(appContext)
    }

    fun notifyNoteDeleted(context: Context, noteId: Long) {
        val appContext = context.applicationContext
        if (!CloudAuthManager.isLoggedIn(appContext)) return
        val now = System.currentTimeMillis()
        AppExecutors.io.execute {
            updateStore(appContext) { store ->
                val meta = store.notesByLocalId.remove(noteId) ?: return@updateStore
                store.noteTombstones[meta.syncId] = meta.copy(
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

        // 1. 先拉取云端增量变更（遇 401 自动刷新一次）
        val pulledRecords = mutableListOf<RemoteSyncClient.RemoteRecord>()
        var hasMore = true
        while (hasMore) {
            val pullRes = callWithRefresh(context) { token ->
                client.pull(token, cursor = store.cursor, limit = PULL_LIMIT)
            }
            when (pullRes) {
                is RemoteSyncClient.Result.Success -> {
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

        // 先合并 books 再合并 notes，确保 notes 能正确解析父级 bookSyncId -> localBookId
        val pulledBooks = pulledRecords.filter { it.record.entityType == ENTITY_BOOKS }
        val pulledNotes = pulledRecords.filter { it.record.entityType == ENTITY_NOTES }

        if (applyRemoteBooks(db, store, pulledBooks, nowMs)) dbChanged = true
        if (applyRemoteNotes(db, store, pulledNotes, nowMs)) dbChanged = true

        // 2. 扫描本地数据与墓碑生成待推队列
        val pendingChanges = collectLocalPendingChanges(db, store, nowMs)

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
                                if (applySingleRemote(db, store, sr, nowMs)) dbChanged = true
                            } else {
                                when (val resolution = CloudSyncModels.reconcileConflict(local, sr, retryRound)) {
                                    is ConflictResolution.RetryLocal -> nextRetryQueue.add(resolution.updatedChange)
                                    is ConflictResolution.AcceptRemote -> {
                                        if (applySingleRemote(db, store, resolution.serverRecord, nowMs)) {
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

        val summary = "同步完成 · 拉取 ${pulledRecords.size} / 上传 $pushedCount · 游标 #${store.cursor}"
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

    private fun applyRemoteBooks(
        db: android.database.sqlite.SQLiteDatabase,
        store: CloudSyncStore,
        records: List<RemoteSyncClient.RemoteRecord>,
        nowMs: Long,
    ): Boolean {
        if (records.isEmpty()) return false
        var changed = false
        val localBooks = BookDao.getBooks(db)
        val localBySemantic = localBooks.associateBy { WebDavSyncCoordinator.bookSemanticKey(it.title, it.author) }.toMutableMap()

        records.forEach { remote ->
            val rec = remote.record
            val existingLocalId = store.findBookLocalIdBySyncId(rec.syncId)
            val existingMeta = existingLocalId?.let { store.booksByLocalId[it] }
                ?: store.bookTombstones[rec.syncId]

            if (rec.isTombstone) {
                val localRec = existingMeta?.let {
                    SyncRecordMerger.SyncRecord(
                        entityType = ENTITY_BOOKS,
                        syncId = it.syncId,
                        rev = it.rev,
                        updatedAtEpochMs = it.updatedAtEpochMs,
                        deletedAtEpochMs = it.deletedAtEpochMs,
                        payload = "{}",
                    )
                }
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
                if (localTomb != null) {
                    val localTombRec = SyncRecordMerger.SyncRecord(
                        ENTITY_BOOKS, rec.syncId, localTomb.rev, localTomb.updatedAtEpochMs, localTomb.deletedAtEpochMs, "{}",
                    )
                    if (SyncRecordMerger.merge(localTombRec, rec)?.outcome == SyncRecordMerger.MergeOutcome.KEEP_LOCAL) {
                        return@forEach
                    }
                }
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
                localBySemantic[WebDavSyncCoordinator.bookSemanticKey(incomingBook.title, incomingBook.author)] = incomingBook.copy(id = newId)
                changed = true
            } else {
                val localMeta = store.booksByLocalId[matchedLocal.id]
                val localPayload = CloudSyncModels.bookPayloadJson(matchedLocal)
                val localTs = maxOf(
                    localMeta?.updatedAtEpochMs ?: 0L,
                    CloudSyncModels.parseEpochMs(matchedLocal.updatedAt, 0L),
                )
                val localRec = SyncRecordMerger.SyncRecord(
                    ENTITY_BOOKS,
                    localMeta?.syncId ?: rec.syncId,
                    localMeta?.rev ?: 0L,
                    localTs,
                    null,
                    localPayload,
                )
                // 语义匹配（首次绑定）时若 syncId 不同，仍以云端 syncId 为权威键
                val merged = if (localRec.syncId == rec.syncId) {
                    SyncRecordMerger.merge(localRec, rec)
                } else {
                    SyncRecordMerger.merge(localRec.copy(syncId = rec.syncId), rec)
                }
                if (merged?.outcome == SyncRecordMerger.MergeOutcome.TAKE_REMOTE) {
                    val updated = CloudSyncModels.bookFromPayload(rec.payload, rec.updatedAtEpochMs, existing = matchedLocal)
                    BookDao.updateBook(db, updated)
                    val hash = CloudSyncModels.stableHash(CloudSyncModels.bookPayloadJson(updated))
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
                    // 本地胜或平局：绑定云端 syncId 与最新 rev，保持待推标记以便把本地较新修改推回云端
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

    private fun applyRemoteNotes(
        db: android.database.sqlite.SQLiteDatabase,
        store: CloudSyncStore,
        records: List<RemoteSyncClient.RemoteRecord>,
        nowMs: Long,
    ): Boolean {
        if (records.isEmpty()) return false
        var changed = false
        val notesByBookCache = mutableMapOf<Long, List<com.example.readtrace.model.Note>>()

        records.forEach { remote ->
            val rec = remote.record
            val existingLocalId = store.findNoteLocalIdBySyncId(rec.syncId)
            val existingMeta = existingLocalId?.let { store.notesByLocalId[it] }
                ?: store.noteTombstones[rec.syncId]

            if (rec.isTombstone) {
                val localRec = existingMeta?.let {
                    SyncRecordMerger.SyncRecord(
                        entityType = ENTITY_NOTES,
                        syncId = it.syncId,
                        rev = it.rev,
                        updatedAtEpochMs = it.updatedAtEpochMs,
                        deletedAtEpochMs = it.deletedAtEpochMs,
                        payload = "{}",
                    )
                }
                val winner = SyncRecordMerger.merge(localRec, rec)?.winner
                if (winner == rec || localRec == null) {
                    if (existingLocalId != null) {
                        if (NoteDao.archiveNote(db, existingLocalId)) changed = true
                        store.notesByLocalId.remove(existingLocalId)
                    }
                    store.noteTombstones[rec.syncId] = EntityMeta(
                        syncId = rec.syncId,
                        rev = rec.rev,
                        updatedAtEpochMs = rec.updatedAtEpochMs,
                        deletedAtEpochMs = rec.deletedAtEpochMs,
                        pending = false,
                        bookSyncId = existingMeta?.bookSyncId.orEmpty(),
                    )
                }
                return@forEach
            }

            val bookSyncId = CloudSyncModels.extractBookSyncId(rec.payload)
            val localBookId = store.findBookLocalIdBySyncId(bookSyncId) ?: return@forEach
            val bookNotes = notesByBookCache.getOrPut(localBookId) { NoteDao.getNotes(db, localBookId) }
            val incomingNote = CloudSyncModels.noteFromPayload(rec.payload, localBookId, rec.updatedAtEpochMs)
            if (incomingNote.content.isBlank()) return@forEach

            val normContent = BackupHelper.normalizeContentKey(incomingNote.content)
            val matchedLocal = existingLocalId?.let { id -> NoteDao.getNote(db, id) }
                ?: bookNotes.firstOrNull { BackupHelper.normalizeContentKey(it.content) == normContent }

            if (matchedLocal == null) {
                val newId = NoteDao.insertNote(db, incomingNote)
                val hash = CloudSyncModels.stableHash(CloudSyncModels.notePayloadJson(incomingNote.copy(id = newId), bookSyncId))
                store.notesByLocalId[newId] = EntityMeta(
                    syncId = rec.syncId,
                    rev = rec.rev,
                    updatedAtEpochMs = rec.updatedAtEpochMs,
                    lastSyncedHash = hash,
                    pending = false,
                    localBookId = localBookId,
                    bookSyncId = bookSyncId,
                )
                store.noteTombstones.remove(rec.syncId)
                notesByBookCache[localBookId] = bookNotes + incomingNote.copy(id = newId)
                changed = true
            } else {
                val localMeta = store.notesByLocalId[matchedLocal.id]
                val localPayload = CloudSyncModels.notePayloadJson(matchedLocal, bookSyncId)
                val localTs = maxOf(
                    localMeta?.updatedAtEpochMs ?: 0L,
                    CloudSyncModels.parseEpochMs(matchedLocal.updatedAt, 0L),
                )
                val localRec = SyncRecordMerger.SyncRecord(ENTITY_NOTES, rec.syncId, localMeta?.rev ?: 0L, localTs, null, localPayload)
                val merged = SyncRecordMerger.merge(localRec, rec)
                if (merged?.outcome == SyncRecordMerger.MergeOutcome.TAKE_REMOTE) {
                    val updated = CloudSyncModels.noteFromPayload(rec.payload, localBookId, rec.updatedAtEpochMs, existing = matchedLocal)
                    NoteDao.updateNote(db, updated)
                    val hash = CloudSyncModels.stableHash(CloudSyncModels.notePayloadJson(updated, bookSyncId))
                    store.notesByLocalId[matchedLocal.id] = EntityMeta(
                        syncId = rec.syncId,
                        rev = rec.rev,
                        updatedAtEpochMs = rec.updatedAtEpochMs,
                        lastSyncedHash = hash,
                        pending = false,
                        localBookId = localBookId,
                        bookSyncId = bookSyncId,
                    )
                    store.noteTombstones.remove(rec.syncId)
                    changed = true
                } else {
                    store.notesByLocalId[matchedLocal.id] = EntityMeta(
                        syncId = rec.syncId,
                        rev = rec.rev,
                        updatedAtEpochMs = localTs,
                        lastSyncedHash = localMeta?.lastSyncedHash.orEmpty(),
                        pending = localMeta?.pending == true,
                        localBookId = localBookId,
                        bookSyncId = bookSyncId,
                    )
                }
            }
        }
        return changed
    }

    private fun applySingleRemote(
        db: android.database.sqlite.SQLiteDatabase,
        store: CloudSyncStore,
        remote: RemoteSyncClient.RemoteRecord,
        nowMs: Long,
    ): Boolean = when (remote.record.entityType) {
        ENTITY_BOOKS -> applyRemoteBooks(db, store, listOf(remote), nowMs)
        ENTITY_NOTES -> applyRemoteNotes(db, store, listOf(remote), nowMs)
        else -> false
    }

    private fun collectLocalPendingChanges(
        db: android.database.sqlite.SQLiteDatabase,
        store: CloudSyncStore,
        nowMs: Long,
    ): List<RemoteSyncClient.PushChange> {
        val changes = mutableListOf<RemoteSyncClient.PushChange>()

        // Books
        val liveBooks = BookDao.getBooks(db)
        val liveBookIds = liveBooks.map { it.id }.toSet()

        // Track deletions for books that vanished outside explicit hooks (e.g., hard delete / trash)
        val missingBookIds = store.booksByLocalId.keys.filter { it !in liveBookIds }
        missingBookIds.forEach { localId ->
            val meta = store.booksByLocalId.remove(localId) ?: return@forEach
            store.bookTombstones[meta.syncId] = meta.copy(
                updatedAtEpochMs = nowMs,
                deletedAtEpochMs = nowMs,
                pending = true,
            )
        }

        liveBooks.forEach { book ->
            val payload = CloudSyncModels.bookPayloadJson(book)
            val hash = CloudSyncModels.stableHash(payload)
            val existing = store.booksByLocalId[book.id]
            if (existing == null) {
                val syncId = UUID.randomUUID().toString()
                val ts = CloudSyncModels.parseEpochMs(book.updatedAt, nowMs)
                store.booksByLocalId[book.id] = EntityMeta(syncId, 0L, ts, null, "", pending = true)
                changes.add(RemoteSyncClient.PushChange(ENTITY_BOOKS, syncId, 0L, ts, null, payload))
            } else if (existing.pending || existing.lastSyncedHash != hash) {
                val ts = maxOf(existing.updatedAtEpochMs + 1L, CloudSyncModels.parseEpochMs(book.updatedAt, nowMs))
                store.booksByLocalId[book.id] = existing.copy(updatedAtEpochMs = ts, pending = true)
                changes.add(RemoteSyncClient.PushChange(ENTITY_BOOKS, existing.syncId, existing.rev, ts, null, payload))
            }
        }

        store.bookTombstones.values.filter { it.pending }.forEach { tomb ->
            val deletedAt = tomb.deletedAtEpochMs ?: nowMs
            changes.add(RemoteSyncClient.PushChange(ENTITY_BOOKS, tomb.syncId, tomb.rev, maxOf(tomb.updatedAtEpochMs, deletedAt), deletedAt, "{}"))
        }

        // Notes (only for books that have a known syncId)
        val liveNoteIds = mutableSetOf<Long>()
        liveBooks.forEach { book ->
            val bookMeta = store.booksByLocalId[book.id] ?: return@forEach
            val notes = NoteDao.getNotes(db, book.id)
            notes.forEach { note ->
                liveNoteIds.add(note.id)
                val payload = CloudSyncModels.notePayloadJson(note, bookMeta.syncId)
                val hash = CloudSyncModels.stableHash(payload)
                val existing = store.notesByLocalId[note.id]
                if (existing == null) {
                    val syncId = UUID.randomUUID().toString()
                    val ts = CloudSyncModels.parseEpochMs(note.updatedAt, nowMs)
                    store.notesByLocalId[note.id] = EntityMeta(
                        syncId = syncId,
                        rev = 0L,
                        updatedAtEpochMs = ts,
                        pending = true,
                        localBookId = book.id,
                        bookSyncId = bookMeta.syncId,
                    )
                    changes.add(RemoteSyncClient.PushChange(ENTITY_NOTES, syncId, 0L, ts, null, payload))
                } else if (existing.pending || existing.lastSyncedHash != hash) {
                    val ts = maxOf(existing.updatedAtEpochMs + 1L, CloudSyncModels.parseEpochMs(note.updatedAt, nowMs))
                    store.notesByLocalId[note.id] = existing.copy(
                        updatedAtEpochMs = ts,
                        pending = true,
                        localBookId = book.id,
                        bookSyncId = bookMeta.syncId,
                    )
                    changes.add(RemoteSyncClient.PushChange(ENTITY_NOTES, existing.syncId, existing.rev, ts, null, payload))
                }
            }
        }

        val missingNoteIds = store.notesByLocalId.keys.filter { it !in liveNoteIds }
        missingNoteIds.forEach { localId ->
            val meta = store.notesByLocalId.remove(localId) ?: return@forEach
            store.noteTombstones[meta.syncId] = meta.copy(
                updatedAtEpochMs = nowMs,
                deletedAtEpochMs = nowMs,
                pending = true,
            )
        }

        store.noteTombstones.values.filter { it.pending }.forEach { tomb ->
            val deletedAt = tomb.deletedAtEpochMs ?: nowMs
            changes.add(RemoteSyncClient.PushChange(ENTITY_NOTES, tomb.syncId, tomb.rev, maxOf(tomb.updatedAtEpochMs, deletedAt), deletedAt, "{}"))
        }

        return changes
    }

    private fun markAccepted(
        store: CloudSyncStore,
        accepted: RemoteSyncClient.RemoteRecord,
        sentPayloadJson: String?,
    ) {
        val rec = accepted.record
        val canonicalPayload = sentPayloadJson ?: rec.payload
        if (rec.entityType == ENTITY_BOOKS) {
            if (rec.isTombstone) {
                store.bookTombstones[rec.syncId] = EntityMeta(
                    syncId = rec.syncId,
                    rev = rec.rev,
                    updatedAtEpochMs = rec.updatedAtEpochMs,
                    deletedAtEpochMs = rec.deletedAtEpochMs,
                    pending = false,
                )
            } else {
                val localId = store.findBookLocalIdBySyncId(rec.syncId) ?: return
                val prev = store.booksByLocalId[localId] ?: return
                store.booksByLocalId[localId] = prev.copy(
                    rev = rec.rev,
                    updatedAtEpochMs = rec.updatedAtEpochMs,
                    deletedAtEpochMs = null,
                    lastSyncedHash = CloudSyncModels.stableHash(canonicalPayload),
                    pending = false,
                )
            }
        } else if (rec.entityType == ENTITY_NOTES) {
            if (rec.isTombstone) {
                val prev = store.noteTombstones[rec.syncId]
                store.noteTombstones[rec.syncId] = EntityMeta(
                    syncId = rec.syncId,
                    rev = rec.rev,
                    updatedAtEpochMs = rec.updatedAtEpochMs,
                    deletedAtEpochMs = rec.deletedAtEpochMs,
                    pending = false,
                    bookSyncId = prev?.bookSyncId.orEmpty(),
                )
            } else {
                val localId = store.findNoteLocalIdBySyncId(rec.syncId) ?: return
                val prev = store.notesByLocalId[localId] ?: return
                store.notesByLocalId[localId] = prev.copy(
                    rev = rec.rev,
                    updatedAtEpochMs = rec.updatedAtEpochMs,
                    deletedAtEpochMs = null,
                    lastSyncedHash = CloudSyncModels.stableHash(canonicalPayload),
                    pending = false,
                )
            }
        }
    }
}
