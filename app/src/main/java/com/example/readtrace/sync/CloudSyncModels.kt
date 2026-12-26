package com.example.readtrace.sync

import com.example.readtrace.model.Book
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
import com.example.readtrace.model.Note
import com.example.readtrace.model.NoteType
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/**
 * 纯 Kotlin 云端增量同步模型与合并规划原语（零 Android 依赖）。
 *
 * 在不修改生产 SQLite Schema（DATABASE_VERSION = 19）的前提下，通过独立 JSON 侧车文件
 * `cloud_sync_meta.json` 维护本地记录 ID ↔ 跨端 UUID `syncId`、`rev`、时间戳与墓碑。
 * 所有冲突裁决直接复用 [SyncRecordMerger]。
 */
object CloudSyncModels {

    const val ENTITY_BOOKS = "books"
    const val ENTITY_NOTES = "notes"
    const val MAX_CONFLICT_RETRIES = 3

    data class EntityMeta(
        val syncId: String,
        val rev: Long = 0L,
        val updatedAtEpochMs: Long = 0L,
        val deletedAtEpochMs: Long? = null,
        val lastSyncedHash: String = "",
        val pending: Boolean = false,
        val localBookId: Long = 0L,
        val bookSyncId: String = "",
    ) {
        val isTombstone: Boolean get() = deletedAtEpochMs != null
    }

    data class CloudSyncStore(
        var cursor: Long = 0L,
        val booksByLocalId: MutableMap<Long, EntityMeta> = linkedMapOf(),
        val notesByLocalId: MutableMap<Long, EntityMeta> = linkedMapOf(),
        /** key = syncId */
        val bookTombstones: MutableMap<String, EntityMeta> = linkedMapOf(),
        /** key = syncId */
        val noteTombstones: MutableMap<String, EntityMeta> = linkedMapOf(),
    ) {
        fun findBookLocalIdBySyncId(syncId: String): Long? =
            booksByLocalId.entries.firstOrNull { it.value.syncId == syncId }?.key

        fun findNoteLocalIdBySyncId(syncId: String): Long? =
            notesByLocalId.entries.firstOrNull { it.value.syncId == syncId }?.key

        fun toJson(): String = JSONObject().apply {
            put("version", 1)
            put("cursor", cursor)
            put("books", serializeMetaMap(booksByLocalId))
            put("notes", serializeMetaMap(notesByLocalId))
            put("bookTombstones", serializeTombstoneMap(bookTombstones))
            put("noteTombstones", serializeTombstoneMap(noteTombstones))
        }.toString()

        private fun serializeMetaMap(map: Map<Long, EntityMeta>): JSONObject = JSONObject().apply {
            map.forEach { (localId, meta) ->
                put(localId.toString(), metaToJson(meta))
            }
        }

        private fun serializeTombstoneMap(map: Map<String, EntityMeta>): JSONObject = JSONObject().apply {
            map.forEach { (syncId, meta) ->
                put(syncId, metaToJson(meta))
            }
        }

        private fun metaToJson(meta: EntityMeta): JSONObject = JSONObject().apply {
            put("syncId", meta.syncId)
            put("rev", meta.rev)
            put("updatedAtEpochMs", meta.updatedAtEpochMs)
            if (meta.deletedAtEpochMs != null) {
                put("deletedAtEpochMs", meta.deletedAtEpochMs)
            } else {
                put("deletedAtEpochMs", JSONObject.NULL)
            }
            put("lastSyncedHash", meta.lastSyncedHash)
            put("pending", meta.pending)
            put("localBookId", meta.localBookId)
            put("bookSyncId", meta.bookSyncId)
        }

        companion object {
            fun fromJson(raw: String?): CloudSyncStore {
                if (raw.isNullOrBlank()) return CloudSyncStore()
                return runCatching {
                    val root = JSONObject(raw)
                    val store = CloudSyncStore(cursor = root.optLong("cursor", 0L))
                    parseMetaMap(root.optJSONObject("books"), store.booksByLocalId)
                    parseMetaMap(root.optJSONObject("notes"), store.notesByLocalId)
                    parseTombstoneMap(root.optJSONObject("bookTombstones"), store.bookTombstones)
                    parseTombstoneMap(root.optJSONObject("noteTombstones"), store.noteTombstones)
                    store
                }.getOrDefault(CloudSyncStore())
            }

            private fun parseMetaMap(obj: JSONObject?, out: MutableMap<Long, EntityMeta>) {
                if (obj == null) return
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val id = k.toLongOrNull() ?: continue
                    val v = obj.optJSONObject(k) ?: continue
                    val meta = parseMeta(v) ?: continue
                    out[id] = meta
                }
            }

            private fun parseTombstoneMap(obj: JSONObject?, out: MutableMap<String, EntityMeta>) {
                if (obj == null) return
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optJSONObject(k) ?: continue
                    val meta = parseMeta(v) ?: continue
                    out[k] = meta
                }
            }

            private fun parseMeta(obj: JSONObject): EntityMeta? {
                val syncId = obj.optString("syncId").trim()
                if (syncId.isEmpty()) return null
                val deletedAt = if (obj.has("deletedAtEpochMs") && !obj.isNull("deletedAtEpochMs")) {
                    obj.optLong("deletedAtEpochMs")
                } else {
                    null
                }
                return EntityMeta(
                    syncId = syncId,
                    rev = obj.optLong("rev", 0L),
                    updatedAtEpochMs = obj.optLong("updatedAtEpochMs", 0L),
                    deletedAtEpochMs = deletedAt,
                    lastSyncedHash = obj.optString("lastSyncedHash"),
                    pending = obj.optBoolean("pending", false),
                    localBookId = obj.optLong("localBookId", 0L),
                    bookSyncId = obj.optString("bookSyncId"),
                )
            }
        }
    }

    sealed class ConflictResolution {
        data class RetryLocal(val updatedChange: RemoteSyncClient.PushChange) : ConflictResolution()
        data class AcceptRemote(val serverRecord: RemoteSyncClient.RemoteRecord) : ConflictResolution()
    }

    fun reconcileConflict(
        localChange: RemoteSyncClient.PushChange,
        serverRecord: RemoteSyncClient.RemoteRecord,
        retryCount: Int,
        maxRetries: Int = MAX_CONFLICT_RETRIES,
    ): ConflictResolution {
        val localAsSync = SyncRecordMerger.SyncRecord(
            entityType = localChange.entityType,
            syncId = localChange.syncId,
            rev = localChange.baseRev,
            updatedAtEpochMs = localChange.updatedAtEpochMs,
            deletedAtEpochMs = localChange.deletedAtEpochMs,
            payload = localChange.payloadJson,
        )
        val merged = SyncRecordMerger.merge(localAsSync, serverRecord.record)
        return if (merged?.outcome == SyncRecordMerger.MergeOutcome.KEEP_LOCAL && retryCount < maxRetries) {
            ConflictResolution.RetryLocal(localChange.copy(baseRev = serverRecord.record.rev))
        } else {
            ConflictResolution.AcceptRemote(serverRecord)
        }
    }

    fun bookPayloadJson(book: Book): String = JSONObject().apply {
        put("title", book.title.trim())
        putNullableString("author", book.author)
        putNullableString("coverUrl", book.coverUrl)
        putNullableString("category", book.category)
        put("status", book.status.databaseValue)
        put("mediaType", book.mediaType.databaseValue)
        if (book.rating != null) put("rating", book.rating) else put("rating", JSONObject.NULL)
        put("tags", JSONArray(book.tags))
        putNullableString("shortComment", book.shortComment)
        putNullableString("review", book.review)
        putNullableString("startDate", book.startDate)
        putNullableString("finishDate", book.finishDate)
        putNullableString("buyChannel", book.buyChannel)
        putNullableString("shelfLocation", book.shelfLocation)
        putNullableString("bindingType", book.bindingType)
        if (book.buyPrice != null) put("buyPrice", book.buyPrice) else put("buyPrice", JSONObject.NULL)
        putNullableString("sourceType", book.sourceType)
        putNullableString("sourceId", book.sourceId)
        if (book.remoteRating != null) put("remoteRating", book.remoteRating) else put("remoteRating", JSONObject.NULL)
        putNullableString("description", book.description)
        putNullableString("createdAt", book.createdAt.takeIf { it.isNotBlank() })
    }.toString()

    fun notePayloadJson(note: Note, bookSyncId: String): String = JSONObject().apply {
        put("bookSyncId", bookSyncId)
        put("content", note.content.trim())
        put("noteType", note.noteType.databaseValue)
        putNullableString("page", note.page)
        putNullableString("chapter", note.chapter)
        putNullableString("createdAt", note.createdAt.takeIf { it.isNotBlank() })
    }.toString()

    fun bookFromPayload(payloadJson: String, updatedAtEpochMs: Long, existing: Book? = null): Book {
        val obj = runCatching { JSONObject(payloadJson.ifBlank { "{}" }) }.getOrDefault(JSONObject())
        val tagsArr = obj.optJSONArray("tags")
        val tags = if (tagsArr != null) {
            buildList {
                for (i in 0 until tagsArr.length()) {
                    val t = tagsArr.optString(i).trim()
                    if (t.isNotEmpty()) add(t)
                }
            }
        } else {
            existing?.tags ?: emptyList()
        }
        val isoTs = formatIso(updatedAtEpochMs)
        return Book(
            id = existing?.id ?: 0L,
            title = obj.optString("title", existing?.title ?: "未命名").trim().ifBlank { "未命名" },
            author = obj.optNullableString("author") ?: existing?.author,
            coverUrl = obj.optNullableString("coverUrl") ?: existing?.coverUrl,
            category = obj.optNullableString("category") ?: existing?.category,
            status = obj.optNullableString("status")?.let { BookStatus.fromDatabaseValue(it) }
                ?: existing?.status ?: BookStatus.WISHLIST,
            mediaType = obj.optNullableString("mediaType")?.let { MediaType.fromDatabaseValue(it) }
                ?: existing?.mediaType ?: MediaType.BOOK,
            rating = obj.optNullableDouble("rating") ?: if (obj.has("rating") && obj.isNull("rating")) null else existing?.rating,
            tags = tags,
            shortComment = obj.optNullableString("shortComment") ?: if (obj.has("shortComment") && obj.isNull("shortComment")) null else existing?.shortComment,
            review = obj.optNullableString("review") ?: if (obj.has("review") && obj.isNull("review")) null else existing?.review,
            startDate = obj.optNullableString("startDate") ?: existing?.startDate,
            finishDate = obj.optNullableString("finishDate") ?: existing?.finishDate,
            buyChannel = obj.optNullableString("buyChannel") ?: existing?.buyChannel,
            shelfLocation = obj.optNullableString("shelfLocation") ?: existing?.shelfLocation,
            bindingType = obj.optNullableString("bindingType") ?: existing?.bindingType,
            buyPrice = obj.optNullableDouble("buyPrice") ?: existing?.buyPrice,
            createdAt = obj.optNullableString("createdAt") ?: existing?.createdAt.orEmpty().ifBlank { isoTs },
            updatedAt = isoTs,
            isDeleted = false,
            deletedAt = null,
            sourceType = obj.optNullableString("sourceType") ?: existing?.sourceType,
            sourceId = obj.optNullableString("sourceId") ?: existing?.sourceId,
            remoteRating = obj.optNullableDouble("remoteRating") ?: existing?.remoteRating,
            description = obj.optNullableString("description") ?: existing?.description,
        )
    }

    fun noteFromPayload(payloadJson: String, localBookId: Long, updatedAtEpochMs: Long, existing: Note? = null): Note {
        val obj = runCatching { JSONObject(payloadJson.ifBlank { "{}" }) }.getOrDefault(JSONObject())
        val isoTs = formatIso(updatedAtEpochMs)
        return Note(
            id = existing?.id ?: 0L,
            bookId = localBookId,
            content = obj.optString("content", existing?.content.orEmpty()).trim(),
            noteType = obj.optNullableString("noteType")?.let { NoteType.fromDatabaseValue(it) }
                ?: existing?.noteType ?: NoteType.NOTE,
            page = obj.optNullableString("page") ?: existing?.page,
            chapter = obj.optNullableString("chapter") ?: existing?.chapter,
            createdAt = obj.optNullableString("createdAt") ?: existing?.createdAt.orEmpty().ifBlank { isoTs },
            updatedAt = isoTs,
            isDeleted = false,
            deletedAt = null,
        )
    }

    fun extractBookSyncId(payloadJson: String): String =
        runCatching { JSONObject(payloadJson.ifBlank { "{}" }).optString("bookSyncId").trim() }.getOrDefault("")

    fun stableHash(raw: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest(raw.toByteArray(Charsets.UTF_8))
        val hex = CharArray(bytes.size * 2)
        val digits = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            hex[i * 2] = digits[v ushr 4]
            hex[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(hex)
    }

    fun parseEpochMs(raw: String?, fallbackMs: Long): Long =
        WebDavSyncCoordinator.parseEpochMs(raw, fallbackMs)

    fun formatIso(epochMs: Long): String =
        OffsetDateTime.ofInstant(Instant.ofEpochMilli(epochMs), OffsetDateTime.now().offset)
            .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    private fun JSONObject.putNullableString(key: String, value: String?) {
        if (value == null) put(key, JSONObject.NULL) else put(key, value)
    }

    private fun JSONObject.optNullableString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key).takeIf { it.isNotEmpty() }
    }

    private fun JSONObject.optNullableDouble(key: String): Double? {
        if (!has(key) || isNull(key)) return null
        val v = optDouble(key, Double.NaN)
        return if (v.isNaN()) null else v
    }
}
