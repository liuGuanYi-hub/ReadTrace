package com.example.readtrace.sync

import com.example.readtrace.model.Note
import com.example.readtrace.util.BackupHelper
import com.example.readtrace.util.BackupHelper.BackupEnvelope
import com.example.readtrace.util.BackupHelper.SyncMeta
import com.example.readtrace.util.BackupHelper.TombstoneRecord
import com.example.readtrace.util.BackupHelper.WorkBackup
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * 路线 1 · WebDAV 无感同步元数据与 UUID 墓碑合并核心（纯 Kotlin，零 Android 依赖）。
 *
 * 在不改动生产 SQLite Schema 的前提下，通过独立 JSON 侧车文件（`webdav_sync_meta.json`）
 * 为作品与笔记维护持久 UUID v4 `syncId`、编辑时间戳及删除墓碑 `tombstones`，
 * 并直接复用 [SyncRecordMerger] 执行「LWW + 墓碑优先」双向合并，彻底解决：
 * - 删除不传播（删后复活）；
 * - 按标题/内容盲目覆盖（旧全量覆盖新数据）。
 */
object WebDavSyncCoordinator {

    const val ENTITY_BOOKS = "books"
    const val ENTITY_NOTES = "notes"
    const val KEY_SEPARATOR = "\u001f"

    /** 墓碑默认保留 30 天，避免长期离线设备复活已删记录 */
    const val TOMBSTONE_TTL_MS = 30L * 24L * 3600L * 1000L

    data class EntityMeta(
        val syncId: String,
        val updatedAtEpochMs: Long,
    )

    data class SyncMetadataStore(
        val bookMetaByKey: MutableMap<String, EntityMeta> = linkedMapOf(),
        val noteMetaByKey: MutableMap<String, EntityMeta> = linkedMapOf(),
        /** key = "$entityType$KEY_SEPARATOR$syncId" */
        val tombstones: MutableMap<String, TombstoneRecord> = linkedMapOf(),
        var lastRemoteEtag: String? = null,
        /** 上次成功上传内容的 SHA-256 摘要，内容未变化时跳过 WebDAV PUT */
        var lastUploadedSha256: String? = null,
    ) {
        fun tombstoneKey(entityType: String, syncId: String): String =
            "$entityType$KEY_SEPARATOR$syncId"

        fun toJson(): String = JSONObject().apply {
            put("version", 1)
            put("lastRemoteEtag", lastRemoteEtag.orEmpty())
            put("lastUploadedSha256", lastUploadedSha256.orEmpty())

            val booksObj = JSONObject()
            bookMetaByKey.forEach { (k, v) ->
                booksObj.put(k, JSONObject().put("syncId", v.syncId).put("updatedAtEpochMs", v.updatedAtEpochMs))
            }
            put("books", booksObj)

            val notesObj = JSONObject()
            noteMetaByKey.forEach { (k, v) ->
                notesObj.put(k, JSONObject().put("syncId", v.syncId).put("updatedAtEpochMs", v.updatedAtEpochMs))
            }
            put("notes", notesObj)

            val tombsArr = JSONArray()
            tombstones.values.forEach { t ->
                tombsArr.put(
                    JSONObject()
                        .put("entityType", t.entityType)
                        .put("syncId", t.syncId)
                        .put("semanticKey", t.semanticKey)
                        .put("updatedAtEpochMs", t.updatedAtEpochMs)
                        .put("deletedAtEpochMs", t.deletedAtEpochMs),
                )
            }
            put("tombstones", tombsArr)
        }.toString()

        companion object {
            fun fromJson(json: String?): SyncMetadataStore {
                if (json.isNullOrBlank()) return SyncMetadataStore()
                return runCatching {
                    val root = JSONObject(json)
                    val store = SyncMetadataStore(
                        lastRemoteEtag = root.optString("lastRemoteEtag").trim().takeIf { it.isNotEmpty() },
                        lastUploadedSha256 = root.optString("lastUploadedSha256").trim().takeIf { it.isNotEmpty() },
                    )
                    root.optJSONObject("books")?.let { obj ->
                        val keys = obj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val v = obj.optJSONObject(k) ?: continue
                            val id = v.optString("syncId").trim()
                            if (id.isNotEmpty()) {
                                store.bookMetaByKey[k] = EntityMeta(id, v.optLong("updatedAtEpochMs", 0L))
                            }
                        }
                    }
                    root.optJSONObject("notes")?.let { obj ->
                        val keys = obj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val v = obj.optJSONObject(k) ?: continue
                            val id = v.optString("syncId").trim()
                            if (id.isNotEmpty()) {
                                store.noteMetaByKey[k] = EntityMeta(id, v.optLong("updatedAtEpochMs", 0L))
                            }
                        }
                    }
                    root.optJSONArray("tombstones")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val v = arr.optJSONObject(i) ?: continue
                            val entityType = v.optString("entityType").trim()
                            val syncId = v.optString("syncId").trim()
                            val semanticKey = v.optString("semanticKey").trim()
                            val deletedAt = v.optLong("deletedAtEpochMs", 0L)
                            val updatedAt = v.optLong("updatedAtEpochMs", deletedAt)
                            if (entityType.isNotEmpty() && syncId.isNotEmpty() && deletedAt > 0L) {
                                val record = TombstoneRecord(entityType, syncId, semanticKey, updatedAt, deletedAt)
                                store.tombstones[store.tombstoneKey(entityType, syncId)] = record
                            }
                        }
                    }
                    store
                }.getOrDefault(SyncMetadataStore())
            }
        }
    }

    /** 合并结果计划：由 [WebDavSyncEngine] 负责落库与上传 */
    data class MergePlan(
        val worksToImport: List<WorkBackup>,
        val bookSemanticKeysToDeleteLocally: Set<String>,
        /** (bookSemanticKey, normalizedNoteContent) */
        val noteKeysToDeleteLocally: Set<Pair<String, String>>,
        val mergedWorksForUpload: List<WorkBackup>,
        val mergedTombstones: List<TombstoneRecord>,
        val pulledWorksCount: Int,
        val pulledNotesCount: Int,
    )

    fun bookSemanticKey(title: String, author: String?): String =
        "${title.trim().lowercase()}$KEY_SEPARATOR${author.orEmpty().trim().lowercase()}"

    fun noteSemanticKey(bookSyncId: String, content: String): String =
        "$bookSyncId$KEY_SEPARATOR${BackupHelper.normalizeContentKey(content)}"

    fun parseEpochMs(raw: String?, fallbackMs: Long): Long {
        if (raw.isNullOrBlank()) return fallbackMs
        val trimmed = raw.trim()
        runCatching { return OffsetDateTime.parse(trimmed).toInstant().toEpochMilli() }
        runCatching { return Instant.parse(trimmed).toEpochMilli() }
        runCatching {
            val ldt = LocalDateTime.parse(trimmed, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
            return ldt.toInstant(ZoneOffset.UTC).toEpochMilli()
        }
        return fallbackMs
    }

    fun getOrCreateBookMeta(
        store: SyncMetadataStore,
        title: String,
        author: String?,
        updatedAtRaw: String?,
        preferredSyncId: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): EntityMeta {
        val key = bookSemanticKey(title, author)
        val existing = store.bookMetaByKey[key]
        if (existing != null) {
            val ts = maxOf(existing.updatedAtEpochMs, parseEpochMs(updatedAtRaw, existing.updatedAtEpochMs))
            val updated = existing.copy(
                syncId = existing.syncId.ifBlank { preferredSyncId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString() },
                updatedAtEpochMs = if (ts > 0L) ts else nowMs,
            )
            store.bookMetaByKey[key] = updated
            return updated
        }
        val ts = parseEpochMs(updatedAtRaw, nowMs)
        val created = EntityMeta(
            syncId = preferredSyncId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
            updatedAtEpochMs = ts,
        )
        store.bookMetaByKey[key] = created
        return created
    }

    fun recordBookEdited(
        store: SyncMetadataStore,
        title: String,
        author: String?,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val key = bookSemanticKey(title, author)
        val existing = store.bookMetaByKey[key]
        val syncId = existing?.syncId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        store.bookMetaByKey[key] = EntityMeta(syncId, nowMs)
        // 明确在删除后重编辑/恢复，清除本地墓碑（存活时间戳 > deletedAt）
        store.tombstones.remove(store.tombstoneKey(ENTITY_BOOKS, syncId))
    }

    fun recordBookDeleted(
        store: SyncMetadataStore,
        title: String,
        author: String?,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val key = bookSemanticKey(title, author)
        val syncId = store.bookMetaByKey[key]?.syncId?.takeIf { it.isNotBlank() }
            ?: UUID.randomUUID().toString()
        store.bookMetaByKey[key] = EntityMeta(syncId, nowMs)
        store.tombstones[store.tombstoneKey(ENTITY_BOOKS, syncId)] = TombstoneRecord(
            entityType = ENTITY_BOOKS,
            syncId = syncId,
            semanticKey = key,
            updatedAtEpochMs = nowMs,
            deletedAtEpochMs = nowMs,
        )
    }

    fun recordNoteEdited(
        store: SyncMetadataStore,
        bookTitle: String,
        bookAuthor: String?,
        content: String,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val normContent = BackupHelper.normalizeContentKey(content)
        if (normContent.isEmpty()) return
        val bookMeta = getOrCreateBookMeta(store, bookTitle, bookAuthor, null, nowMs = nowMs)
        val key = noteSemanticKey(bookMeta.syncId, normContent)
        val syncId = store.noteMetaByKey[key]?.syncId?.takeIf { it.isNotBlank() }
            ?: UUID.randomUUID().toString()
        store.noteMetaByKey[key] = EntityMeta(syncId, nowMs)
        store.tombstones.remove(store.tombstoneKey(ENTITY_NOTES, syncId))
    }

    fun recordNoteDeleted(
        store: SyncMetadataStore,
        bookTitle: String,
        bookAuthor: String?,
        content: String,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val normContent = BackupHelper.normalizeContentKey(content)
        if (normContent.isEmpty()) return
        val bookMeta = getOrCreateBookMeta(store, bookTitle, bookAuthor, null, nowMs = nowMs)
        val key = noteSemanticKey(bookMeta.syncId, normContent)
        val syncId = store.noteMetaByKey[key]?.syncId?.takeIf { it.isNotBlank() }
            ?: UUID.randomUUID().toString()
        store.noteMetaByKey[key] = EntityMeta(syncId, nowMs)
        store.tombstones[store.tombstoneKey(ENTITY_NOTES, syncId)] = TombstoneRecord(
            entityType = ENTITY_NOTES,
            syncId = syncId,
            semanticKey = key,
            updatedAtEpochMs = nowMs,
            deletedAtEpochMs = nowMs,
        )
    }

    /**
     * 执行本地全量快照与远端 BackupEnvelope 的 UUID + 墓碑双向合并。
     * 注意：此函数会原地更新 [store] 的 syncId 映射与已过期的墓碑清理。
     */
    fun mergeSnapshots(
        localWorks: List<WorkBackup>,
        remoteEnvelope: BackupEnvelope?,
        store: SyncMetadataStore,
        nowMs: Long = System.currentTimeMillis(),
    ): MergePlan {
        // 0. 提前建立语义键 → syncId 索引，兼容远端旧版（无 syncId）备份不产生重复 UUID
        val remoteBookIdsByKey = linkedMapOf<String, String>()
        remoteEnvelope?.works?.forEach { work ->
            if (work.syncId.isNotBlank()) {
                val k = bookSemanticKey(work.book.title, work.book.author)
                remoteBookIdsByKey[k] = work.syncId
                if (k !in store.bookMetaByKey) {
                    store.bookMetaByKey[k] = EntityMeta(
                        syncId = work.syncId,
                        updatedAtEpochMs = work.updatedAtEpochMs.takeIf { it > 0L }
                            ?: parseEpochMs(work.book.updatedAt, 0L),
                    )
                }
            }
        }
        remoteEnvelope?.tombstones?.forEach { tomb ->
            if (tomb.entityType == ENTITY_BOOKS && tomb.semanticKey.isNotBlank() && tomb.syncId.isNotBlank()) {
                remoteBookIdsByKey.putIfAbsent(tomb.semanticKey, tomb.syncId)
                store.bookMetaByKey.putIfAbsent(tomb.semanticKey, EntityMeta(tomb.syncId, tomb.updatedAtEpochMs))
            }
        }

        // 1. 构造本地与远端 books SyncRecord
        val localWorkBySyncId = linkedMapOf<String, WorkBackup>()
        val localBookRecords = mutableListOf<SyncRecordMerger.SyncRecord<WorkBackup?>>()
        localWorks.forEach { work ->
            val key = bookSemanticKey(work.book.title, work.book.author)
            val meta = getOrCreateBookMeta(
                store = store,
                title = work.book.title,
                author = work.book.author,
                updatedAtRaw = work.book.updatedAt,
                preferredSyncId = work.syncId.ifBlank { remoteBookIdsByKey[key] },
                nowMs = nowMs,
            )
            val enriched = work.copy(syncId = meta.syncId, updatedAtEpochMs = meta.updatedAtEpochMs)
            localWorkBySyncId[meta.syncId] = enriched
            localBookRecords += SyncRecordMerger.SyncRecord(
                entityType = ENTITY_BOOKS,
                syncId = meta.syncId,
                rev = 0L,
                updatedAtEpochMs = meta.updatedAtEpochMs,
                deletedAtEpochMs = work.deletedAtEpochMs,
                payload = enriched,
            )
        }
        // 本地书墓碑
        store.tombstones.values.filter { it.entityType == ENTITY_BOOKS }.forEach { tomb ->
            localBookRecords += SyncRecordMerger.SyncRecord(
                entityType = ENTITY_BOOKS,
                syncId = tomb.syncId,
                rev = 0L,
                updatedAtEpochMs = tomb.updatedAtEpochMs,
                deletedAtEpochMs = tomb.deletedAtEpochMs,
                payload = null,
            )
        }

        val remoteWorkBySyncId = linkedMapOf<String, WorkBackup>()
        val remoteBookRecords = mutableListOf<SyncRecordMerger.SyncRecord<WorkBackup?>>()
        remoteEnvelope?.works?.forEach { work ->
            val key = bookSemanticKey(work.book.title, work.book.author)
            val syncId = work.syncId.ifBlank {
                store.bookMetaByKey[key]?.syncId ?: UUID.randomUUID().toString()
            }
            val updatedAtMs = work.updatedAtEpochMs.takeIf { it > 0L }
                ?: parseEpochMs(work.book.updatedAt, 0L)
            val deletedAtMs = work.deletedAtEpochMs ?: if (work.book.isDeleted) {
                parseEpochMs(work.book.deletedAt, updatedAtMs.takeIf { it > 0L } ?: nowMs)
            } else {
                null
            }
            store.bookMetaByKey.putIfAbsent(key, EntityMeta(syncId, updatedAtMs))
            val enriched = work.copy(
                syncId = syncId,
                updatedAtEpochMs = updatedAtMs,
                deletedAtEpochMs = deletedAtMs,
            )
            remoteWorkBySyncId[syncId] = enriched
            remoteBookRecords += SyncRecordMerger.SyncRecord(
                entityType = ENTITY_BOOKS,
                syncId = syncId,
                rev = 0L,
                updatedAtEpochMs = updatedAtMs,
                deletedAtEpochMs = deletedAtMs,
                payload = if (deletedAtMs != null) null else enriched,
            )
        }
        remoteEnvelope?.tombstones?.filter { it.entityType == ENTITY_BOOKS }?.forEach { tomb ->
            remoteBookRecords += SyncRecordMerger.SyncRecord(
                entityType = ENTITY_BOOKS,
                syncId = tomb.syncId,
                rev = 0L,
                updatedAtEpochMs = tomb.updatedAtEpochMs,
                deletedAtEpochMs = tomb.deletedAtEpochMs,
                payload = null,
            )
        }

        val mergedBookWinners = SyncRecordMerger.mergeCollection(localBookRecords, remoteBookRecords)
        val mergedTombstones = linkedMapOf<String, TombstoneRecord>()
        val booksToDeleteLocally = linkedSetOf<String>()
        val survivingBooks = linkedListOf<WorkBackup>()
        val worksToImport = mutableListOf<WorkBackup>()
        var pulledWorksCount = 0
        var pulledNotesCount = 0

        // 反查表 syncId -> semanticKey
        val bookKeyBySyncId = mutableMapOf<String, String>()
        store.bookMetaByKey.forEach { (k, v) -> bookKeyBySyncId[v.syncId] = k }
        remoteEnvelope?.tombstones?.forEach { t ->
            if (t.entityType == ENTITY_BOOKS && t.semanticKey.isNotBlank()) {
                bookKeyBySyncId.putIfAbsent(t.syncId, t.semanticKey)
            }
        }

        // 2. 合并每本书的 notes（仅对存活书处理）
        val noteKeysToDeleteLocally = linkedSetOf<Pair<String, String>>()
        val remoteNoteTombstones = (
            store.tombstones.values.filter { it.entityType == ENTITY_NOTES } +
                remoteEnvelope?.tombstones.orEmpty().filter { it.entityType == ENTITY_NOTES }
            )
        val noteTombstonesByBookId = remoteNoteTombstones.groupBy { it.semanticKey.substringBefore(KEY_SEPARATOR) }

        mergedBookWinners.forEach { winner ->
            val syncId = winner.syncId
            val semKey = bookKeyBySyncId[syncId] ?: run {
                val p = localWorkBySyncId[syncId] ?: remoteWorkBySyncId[syncId]
                if (p != null) bookSemanticKey(p.book.title, p.book.author) else ""
            }
            if (winner.isTombstone) {
                val deletedAt = winner.deletedAtEpochMs ?: winner.effectiveTimestampMs
                if (nowMs - deletedAt <= TOMBSTONE_TTL_MS) {
                    val tomb = TombstoneRecord(
                        entityType = ENTITY_BOOKS,
                        syncId = syncId,
                        semanticKey = semKey,
                        updatedAtEpochMs = winner.updatedAtEpochMs,
                        deletedAtEpochMs = deletedAt,
                    )
                    mergedTombstones[store.tombstoneKey(ENTITY_BOOKS, syncId)] = tomb
                }
                if (localWorkBySyncId.containsKey(syncId) && semKey.isNotBlank()) {
                    booksToDeleteLocally += semKey
                }
                return@forEach
            }

            val localWork = localWorkBySyncId[syncId]
            val remoteWork = remoteWorkBySyncId[syncId]
            val winningWork = winner.payload ?: remoteWork ?: localWork ?: return@forEach

            // 合并该书下的 notes
            val noteRecordsLocal = mutableListOf<SyncRecordMerger.SyncRecord<Note?>>()
            val localNoteBySyncId = linkedMapOf<String, Note>()
            val localNoteContents = mutableSetOf<String>()
            localWork?.notes?.forEach { note ->
                val normContent = BackupHelper.normalizeContentKey(note.content)
                localNoteContents += normContent
                val nKey = noteSemanticKey(syncId, normContent)
                val existingMeta = store.noteMetaByKey[nKey]
                val nSyncId = existingMeta?.syncId?.takeIf { it.isNotBlank() }
                    ?: remoteWork?.noteSyncMetas?.get(normContent)?.syncId?.takeIf { it.isNotBlank() }
                    ?: UUID.randomUUID().toString()
                val nTs = maxOf(
                    existingMeta?.updatedAtEpochMs ?: 0L,
                    parseEpochMs(note.updatedAt, 0L),
                ).let { if (it > 0L) it else nowMs }
                store.noteMetaByKey[nKey] = EntityMeta(nSyncId, nTs)
                localNoteBySyncId[nSyncId] = note
                noteRecordsLocal += SyncRecordMerger.SyncRecord(
                    entityType = ENTITY_NOTES,
                    syncId = nSyncId,
                    rev = 0L,
                    updatedAtEpochMs = nTs,
                    deletedAtEpochMs = null,
                    payload = note,
                )
            }

            val noteRecordsRemote = mutableListOf<SyncRecordMerger.SyncRecord<Note?>>()
            val remoteNoteBySyncId = linkedMapOf<String, Note>()
            remoteWork?.notes?.forEach { note ->
                val normContent = BackupHelper.normalizeContentKey(note.content)
                val nKey = noteSemanticKey(syncId, normContent)
                val rMeta = remoteWork.noteSyncMetas[normContent]
                val nSyncId = rMeta?.syncId?.takeIf { it.isNotBlank() }
                    ?: store.noteMetaByKey[nKey]?.syncId
                    ?: UUID.randomUUID().toString()
                val nTs = rMeta?.updatedAtEpochMs?.takeIf { it > 0L }
                    ?: parseEpochMs(note.updatedAt, 0L)
                val nDeleted = rMeta?.deletedAtEpochMs ?: if (note.isDeleted) {
                    parseEpochMs(note.deletedAt, nTs.takeIf { it > 0L } ?: nowMs)
                } else {
                    null
                }
                store.noteMetaByKey.putIfAbsent(nKey, EntityMeta(nSyncId, nTs))
                remoteNoteBySyncId[nSyncId] = note
                noteRecordsRemote += SyncRecordMerger.SyncRecord(
                    entityType = ENTITY_NOTES,
                    syncId = nSyncId,
                    rev = 0L,
                    updatedAtEpochMs = nTs,
                    deletedAtEpochMs = nDeleted,
                    payload = if (nDeleted != null) null else note,
                )
            }

            // 合并本地与远端的笔记墓碑
            noteTombstonesByBookId[syncId].orEmpty().forEach { tomb ->
                val rec = SyncRecordMerger.SyncRecord<Note?>(
                    entityType = ENTITY_NOTES,
                    syncId = tomb.syncId,
                    rev = 0L,
                    updatedAtEpochMs = tomb.updatedAtEpochMs,
                    deletedAtEpochMs = tomb.deletedAtEpochMs,
                    payload = null,
                )
                noteRecordsLocal += rec
                noteRecordsRemote += rec
            }

            val noteKeyById = mutableMapOf<String, String>()
            store.noteMetaByKey.forEach { (k, v) -> noteKeyById[v.syncId] = k }
            noteTombstonesByBookId[syncId].orEmpty().forEach { t ->
                if (t.semanticKey.isNotBlank()) noteKeyById.putIfAbsent(t.syncId, t.semanticKey)
            }

            val mergedNoteWinners = SyncRecordMerger.mergeCollection(noteRecordsLocal, noteRecordsRemote)
            val survivingNotes = mutableListOf<Note>()
            val mergedNoteMetas = linkedMapOf<String, SyncMeta>()
            var remoteNoteAdded = 0

            mergedNoteWinners.forEach { nw ->
                val nKey = noteKeyById[nw.syncId].orEmpty()
                val noteContent = nKey.substringAfter(KEY_SEPARATOR, "")
                if (nw.isTombstone) {
                    val deletedAt = nw.deletedAtEpochMs ?: nw.effectiveTimestampMs
                    if (nowMs - deletedAt <= TOMBSTONE_TTL_MS) {
                        mergedTombstones[store.tombstoneKey(ENTITY_NOTES, nw.syncId)] = TombstoneRecord(
                            entityType = ENTITY_NOTES,
                            syncId = nw.syncId,
                            semanticKey = nKey,
                            updatedAtEpochMs = nw.updatedAtEpochMs,
                            deletedAtEpochMs = deletedAt,
                        )
                    }
                    if (localNoteBySyncId.containsKey(nw.syncId) && semKey.isNotBlank()) {
                        val contentToDelete = localNoteBySyncId[nw.syncId]?.content ?: noteContent
                        if (contentToDelete.isNotBlank()) {
                            noteKeysToDeleteLocally += (semKey to BackupHelper.normalizeContentKey(contentToDelete))
                        }
                    }
                } else {
                    val winningNote = nw.payload ?: return@forEach
                    val norm = BackupHelper.normalizeContentKey(winningNote.content)
                    survivingNotes += winningNote
                    mergedNoteMetas[norm] = SyncMeta(
                        syncId = nw.syncId,
                        updatedAtEpochMs = nw.updatedAtEpochMs,
                        deletedAtEpochMs = null,
                    )
                    store.noteMetaByKey[noteSemanticKey(syncId, norm)] = EntityMeta(nw.syncId, nw.updatedAtEpochMs)
                    if (norm !in localNoteContents) remoteNoteAdded++
                }
            }

            // 合并 6 大高阶资产（本地 + 远端去重，心智模型取较新者）
            val finalSessions = mergeDistinct(localWork?.sessions, remoteWork?.sessions) {
                "${it.createdAt}|${it.durationMinutes}"
            }
            val finalCharacters = mergeDistinct(localWork?.characters, remoteWork?.characters) {
                it.name.trim()
            }
            val finalOutlines = mergeDistinct(localWork?.outlines, remoteWork?.outlines) {
                it.title.trim()
            }
            val finalLocations = mergeDistinct(localWork?.locations, remoteWork?.locations) {
                it.name.trim()
            }
            val finalTracks = mergeDistinct(localWork?.audioTracks, remoteWork?.audioTracks) {
                "${it.title.trim()}|${it.trackOrder}"
            }
            val finalMindprint = when {
                localWork?.mindprint == null -> remoteWork?.mindprint
                remoteWork?.mindprint == null -> localWork.mindprint
                remoteWork.mindprint.updatedAt > localWork.mindprint.updatedAt -> remoteWork.mindprint
                else -> localWork.mindprint
            }

            val finalWork = winningWork.copy(
                notes = survivingNotes,
                sessions = finalSessions,
                characters = finalCharacters,
                outlines = finalOutlines,
                locations = finalLocations,
                mindprint = finalMindprint,
                audioTracks = finalTracks,
                syncId = syncId,
                updatedAtEpochMs = winner.updatedAtEpochMs,
                deletedAtEpochMs = null,
                noteSyncMetas = mergedNoteMetas,
            )

            survivingBooks += finalWork
            store.bookMetaByKey[semKey] = EntityMeta(syncId, winner.updatedAtEpochMs)

            val bookCameFromRemote = localWork == null || (remoteWork != null && winner.payload === remoteWork)
            if (bookCameFromRemote || remoteNoteAdded > 0) {
                worksToImport += finalWork
                if (localWork == null) pulledWorksCount++
                pulledNotesCount += remoteNoteAdded
            }
        }

        // 写回清理后的墓碑集合
        store.tombstones.clear()
        store.tombstones.putAll(mergedTombstones)

        return MergePlan(
            worksToImport = worksToImport,
            bookSemanticKeysToDeleteLocally = booksToDeleteLocally,
            noteKeysToDeleteLocally = noteKeysToDeleteLocally,
            mergedWorksForUpload = survivingBooks,
            mergedTombstones = mergedTombstones.values.sortedWith(compareBy({ it.entityType }, { it.syncId })),
            pulledWorksCount = pulledWorksCount,
            pulledNotesCount = pulledNotesCount,
        )
    }

    private fun <T> mergeDistinct(
        a: List<T>?,
        b: List<T>?,
        keySelector: (T) -> String,
    ): List<T> {
        val map = LinkedHashMap<String, T>()
        a?.forEach { map.putIfAbsent(keySelector(it), it) }
        b?.forEach { map.putIfAbsent(keySelector(it), it) }
        return map.values.toList()
    }

    private fun <T> linkedListOf() = mutableListOf<T>()
}
