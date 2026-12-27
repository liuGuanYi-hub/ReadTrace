package com.example.readtrace.sync

import com.example.readtrace.community.model.CommunityComment
import com.example.readtrace.community.model.CommunityExhibition
import com.example.readtrace.model.AudioTrackItem
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookCharacter
import com.example.readtrace.model.BookLocation
import com.example.readtrace.model.BookMindprint
import com.example.readtrace.model.BookOutline
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
import com.example.readtrace.model.Note
import com.example.readtrace.model.NoteType
import com.example.readtrace.model.ReadingSession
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
 * `cloud_sync_meta.json`（v2，向下兼容 v1）维护全部 9 张表本地 ID ↔ 跨端 `syncId`、`rev`、
 * 时间戳、墓碑及乱序到达子记录暂存队列。所有冲突裁决直接复用 [SyncRecordMerger]。
 */
object CloudSyncModels {

    const val ENTITY_BOOKS = "books"
    const val ENTITY_NOTES = "notes"
    const val ENTITY_READING_SESSIONS = "reading_sessions"
    const val ENTITY_BOOK_CHARACTERS = "book_characters"
    const val ENTITY_BOOK_OUTLINES = "book_outlines"
    const val ENTITY_BOOK_LOCATIONS = "book_locations"
    const val ENTITY_BOOK_MINDPRINTS = "book_mindprints"
    const val ENTITY_AUDIO_TRACKS = "audio_tracks"
    const val ENTITY_CURATOR_FAVORITES = "curator_favorites"
    const val ENTITY_USER_SETTINGS = "user_settings"
    const val ENTITY_EXHIBITIONS = "exhibitions"
    const val ENTITY_EXHIBITION_COMMENTS = "exhibition_comments"

    const val GLOBAL_SETTINGS_SYNC_ID = "pref-global"
    const val CLOUD_COVER_KEY_PREFIX = "rtcover://"

    private val CLOUD_COVER_ID_REGEX = Regex("^[A-Za-z0-9_-]{8,64}$")

    fun isCloudCoverKey(raw: String?): Boolean = extractCloudCoverId(raw) != null

    fun extractCloudCoverId(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (!trimmed.startsWith(CLOUD_COVER_KEY_PREFIX, ignoreCase = true)) return null
        val id = trimmed.substring(CLOUD_COVER_KEY_PREFIX.length)
        return id.takeIf { CLOUD_COVER_ID_REGEX.matches(it) }
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    val CHILD_ENTITY_TYPES: List<String> = listOf(
        ENTITY_NOTES,
        ENTITY_READING_SESSIONS,
        ENTITY_BOOK_CHARACTERS,
        ENTITY_BOOK_OUTLINES,
        ENTITY_BOOK_LOCATIONS,
        ENTITY_BOOK_MINDPRINTS,
        ENTITY_AUDIO_TRACKS,
        ENTITY_CURATOR_FAVORITES,
    )

    val GLOBAL_ENTITY_TYPES: List<String> = listOf(
        ENTITY_USER_SETTINGS,
        ENTITY_EXHIBITIONS,
        ENTITY_EXHIBITION_COMMENTS,
    )

    val ALL_ENTITY_TYPES: List<String> = listOf(ENTITY_BOOKS) + CHILD_ENTITY_TYPES + GLOBAL_ENTITY_TYPES
    const val MAX_CONFLICT_RETRIES = 3

    fun safeSyncIdFor(rawId: String): String = clampSyncId(rawId.trim())

    data class SyncedUserSettings(
        val themeStyleId: Int = 1,
        val nightMode: Int = -1,
        val quietMode: Boolean = true,
        val libraryGridView: Boolean = false,
        val hubGridViews: Map<String, Boolean> = emptyMap(),
        val likedExhibitionIds: Set<String> = emptySet(),
    )

    private const val MIN_BACKOFF_MS = 60_000L
    private const val MAX_BACKOFF_MS = 15L * 60_000L

    fun deterministicMindprintSyncId(bookSyncId: String): String =
        clampSyncId("mp-$bookSyncId")

    fun deterministicFavoriteSyncId(bookSyncId: String): String =
        clampSyncId("fav-$bookSyncId")

    private fun clampSyncId(raw: String): String =
        if (raw.length <= 64) raw else "h-${stableHash(raw).take(40)}"

    /** 检测服务端库清空/重建导致的游标回退（本地游标严格大于服务端当前最大游标） */
    fun shouldResetCursorForRollback(localCursor: Long, serverCursor: Long?): Boolean =
        serverCursor != null && serverCursor >= 0L && localCursor > serverCursor

    /** 自动后台拉取失败后的指数退避间隔（60s → 120s → 240s … 上限 15 分钟） */
    fun computeBackoffMs(consecutiveFailures: Int): Long {
        if (consecutiveFailures <= 0) return MIN_BACKOFF_MS
        val shift = (consecutiveFailures - 1).coerceAtMost(6)
        return (MIN_BACKOFF_MS shl shift).coerceAtMost(MAX_BACKOFF_MS)
    }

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

    data class OrphanRecord(
        val entityType: String,
        val syncId: String,
        val rev: Long,
        val updatedAtEpochMs: Long,
        val deletedAtEpochMs: Long?,
        val payloadJson: String,
        val seq: Long,
    ) {
        fun toRemoteRecord(): RemoteSyncClient.RemoteRecord = RemoteSyncClient.RemoteRecord(
            record = SyncRecordMerger.SyncRecord(
                entityType = entityType,
                syncId = syncId,
                rev = rev,
                updatedAtEpochMs = updatedAtEpochMs,
                deletedAtEpochMs = deletedAtEpochMs,
                payload = payloadJson,
            ),
            seq = seq,
        )
    }

    data class FavoritePayload(
        val bookSyncId: String,
        val mediaType: MediaType,
        val rankOrder: Int,
        val customTagline: String?,
        val createdAt: String,
    )

    data class CloudSyncStore(
        var cursor: Long = 0L,
        val booksByLocalId: MutableMap<Long, EntityMeta> = linkedMapOf(),
        val notesByLocalId: MutableMap<Long, EntityMeta> = linkedMapOf(),
        /** key = syncId */
        val bookTombstones: MutableMap<String, EntityMeta> = linkedMapOf(),
        /** key = syncId */
        val noteTombstones: MutableMap<String, EntityMeta> = linkedMapOf(),
        /** 其余 7 张表的本地主键 -> 同步元数据（mindprints/favorites 以 localBookId 为键） */
        val extraMetasByLocalId: MutableMap<String, MutableMap<Long, EntityMeta>> = linkedMapOf(),
        /** 其余 7 张表的墓碑表（entityType -> syncId -> EntityMeta） */
        val extraTombstones: MutableMap<String, MutableMap<String, EntityMeta>> = linkedMapOf(),
        /** 乱序先到达、父级 books 尚未落盘的子记录暂存队列（key = "entityType\u001fsyncId"） */
        val orphanedChildren: MutableMap<String, OrphanRecord> = linkedMapOf(),
        /** 非 SQLite 的跨端实体元数据（user_settings / exhibitions / exhibition_comments） */
        val globalMetas: MutableMap<String, MutableMap<String, EntityMeta>> = linkedMapOf(),
        val globalTombstones: MutableMap<String, MutableMap<String, EntityMeta>> = linkedMapOf(),
        /** 已确认上传到云端 user_book_covers 的内容寻址 coverId 集合（避免重复上传） */
        val uploadedCoverIds: MutableSet<String> = linkedSetOf(),
        /** 本地文件指纹（"absPath:lastModified:length"）-> 内容寻址 coverId（避免重复压缩） */
        val localCoverIndex: MutableMap<String, String> = linkedMapOf(),
    ) {
        fun globalMetasFor(entityType: String): MutableMap<String, EntityMeta> =
            globalMetas.getOrPut(entityType) { linkedMapOf() }

        /**
         * 检测到服务端游标回退时重建同步基准：
         * 保留全部既有 syncId 以避免重复建档，清零 cursor/rev/lastSyncedHash 并标记待推，
         * 仅保留尚未提交的本地墓碑以防误复活，丢弃已同步历史墓碑避免污染新库。
         */
        fun resetSyncBaseline() {
            cursor = 0L
            orphanedChildren.clear()
            uploadedCoverIds.clear()
            booksByLocalId.replaceAll { _, m -> m.copy(rev = 0L, lastSyncedHash = "", pending = true) }
            notesByLocalId.replaceAll { _, m -> m.copy(rev = 0L, lastSyncedHash = "", pending = true) }
            extraMetasByLocalId.values.forEach { map ->
                map.replaceAll { _, m -> m.copy(rev = 0L, lastSyncedHash = "", pending = true) }
            }
            globalMetas.values.forEach { map ->
                map.replaceAll { _, m -> m.copy(rev = 0L, lastSyncedHash = "", pending = true) }
            }
            bookTombstones.entries.removeAll { !it.value.pending }
            bookTombstones.replaceAll { _, m -> m.copy(rev = 0L) }
            noteTombstones.entries.removeAll { !it.value.pending }
            noteTombstones.replaceAll { _, m -> m.copy(rev = 0L) }
            extraTombstones.values.forEach { map ->
                map.entries.removeAll { !it.value.pending }
                map.replaceAll { _, m -> m.copy(rev = 0L) }
            }
            globalTombstones.values.forEach { map ->
                map.entries.removeAll { !it.value.pending }
                map.replaceAll { _, m -> m.copy(rev = 0L) }
            }
        }

        fun globalTombstonesFor(entityType: String): MutableMap<String, EntityMeta> =
            globalTombstones.getOrPut(entityType) { linkedMapOf() }

        fun metasFor(entityType: String): MutableMap<Long, EntityMeta> = when (entityType) {
            ENTITY_BOOKS -> booksByLocalId
            ENTITY_NOTES -> notesByLocalId
            else -> extraMetasByLocalId.getOrPut(entityType) { linkedMapOf() }
        }

        fun tombstonesFor(entityType: String): MutableMap<String, EntityMeta> = when (entityType) {
            ENTITY_BOOKS -> bookTombstones
            ENTITY_NOTES -> noteTombstones
            else -> extraTombstones.getOrPut(entityType) { linkedMapOf() }
        }

        fun findBookLocalIdBySyncId(syncId: String): Long? =
            booksByLocalId.entries.firstOrNull { it.value.syncId == syncId }?.key

        fun findNoteLocalIdBySyncId(syncId: String): Long? =
            notesByLocalId.entries.firstOrNull { it.value.syncId == syncId }?.key

        fun findLocalIdBySyncId(entityType: String, syncId: String): Long? =
            metasFor(entityType).entries.firstOrNull { it.value.syncId == syncId }?.key

        fun upsertOrphan(remote: RemoteSyncClient.RemoteRecord) {
            val rec = remote.record
            val key = "${rec.entityType}\u001f${rec.syncId}"
            val existing = orphanedChildren[key]?.toRemoteRecord()?.record
            val winner = SyncRecordMerger.merge(existing, rec)?.winner ?: rec
            orphanedChildren[key] = OrphanRecord(
                entityType = winner.entityType,
                syncId = winner.syncId,
                rev = winner.rev,
                updatedAtEpochMs = winner.updatedAtEpochMs,
                deletedAtEpochMs = winner.deletedAtEpochMs,
                payloadJson = winner.payload,
                seq = if (winner == rec) remote.seq else (orphanedChildren[key]?.seq ?: remote.seq),
            )
        }

        fun removeOrphan(entityType: String, syncId: String) {
            orphanedChildren.remove("$entityType\u001f$syncId")
        }

        fun toJson(): String = JSONObject().apply {
            put("version", 3)
            put("cursor", cursor)
            put("books", serializeMetaMap(booksByLocalId))
            put("notes", serializeMetaMap(notesByLocalId))
            put("bookTombstones", serializeTombstoneMap(bookTombstones))
            put("noteTombstones", serializeTombstoneMap(noteTombstones))
            put(
                "extras",
                JSONObject().apply {
                    extraMetasByLocalId.forEach { (et, map) ->
                        if (map.isNotEmpty()) put(et, serializeMetaMap(map))
                    }
                },
            )
            put(
                "extraTombstones",
                JSONObject().apply {
                    extraTombstones.forEach { (et, map) ->
                        if (map.isNotEmpty()) put(et, serializeTombstoneMap(map))
                    }
                },
            )
            put(
                "globalMetas",
                JSONObject().apply {
                    globalMetas.forEach { (et, map) ->
                        if (map.isNotEmpty()) put(et, serializeTombstoneMap(map))
                    }
                },
            )
            put(
                "globalTombstones",
                JSONObject().apply {
                    globalTombstones.forEach { (et, map) ->
                        if (map.isNotEmpty()) put(et, serializeTombstoneMap(map))
                    }
                },
            )
            put(
                "orphans",
                JSONArray().apply {
                    orphanedChildren.values.forEach { o ->
                        put(
                            JSONObject().apply {
                                put("entityType", o.entityType)
                                put("syncId", o.syncId)
                                put("rev", o.rev)
                                put("updatedAtEpochMs", o.updatedAtEpochMs)
                                if (o.deletedAtEpochMs != null) put("deletedAtEpochMs", o.deletedAtEpochMs)
                                else put("deletedAtEpochMs", JSONObject.NULL)
                                put("payloadJson", o.payloadJson)
                                put("seq", o.seq)
                            },
                        )
                    }
                },
            )
            put(
                "uploadedCoverIds",
                JSONArray().apply { uploadedCoverIds.forEach { put(it) } },
            )
            put(
                "localCoverIndex",
                JSONObject().apply { localCoverIndex.forEach { (k, v) -> put(k, v) } },
            )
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

                    root.optJSONObject("extras")?.let { extras ->
                        val keys = extras.keys()
                        while (keys.hasNext()) {
                            val et = keys.next()
                            val map = linkedMapOf<Long, EntityMeta>()
                            parseMetaMap(extras.optJSONObject(et), map)
                            if (map.isNotEmpty()) store.extraMetasByLocalId[et] = map
                        }
                    }
                    root.optJSONObject("extraTombstones")?.let { extras ->
                        val keys = extras.keys()
                        while (keys.hasNext()) {
                            val et = keys.next()
                            val map = linkedMapOf<String, EntityMeta>()
                            parseTombstoneMap(extras.optJSONObject(et), map)
                            if (map.isNotEmpty()) store.extraTombstones[et] = map
                        }
                    }
                    root.optJSONObject("globalMetas")?.let { globals ->
                        val keys = globals.keys()
                        while (keys.hasNext()) {
                            val et = keys.next()
                            val map = linkedMapOf<String, EntityMeta>()
                            parseTombstoneMap(globals.optJSONObject(et), map)
                            if (map.isNotEmpty()) store.globalMetas[et] = map
                        }
                    }
                    root.optJSONObject("globalTombstones")?.let { globals ->
                        val keys = globals.keys()
                        while (keys.hasNext()) {
                            val et = keys.next()
                            val map = linkedMapOf<String, EntityMeta>()
                            parseTombstoneMap(globals.optJSONObject(et), map)
                            if (map.isNotEmpty()) store.globalTombstones[et] = map
                        }
                    }
                    root.optJSONArray("orphans")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            val et = o.optString("entityType").trim()
                            val sid = o.optString("syncId").trim()
                            if (et.isEmpty() || sid.isEmpty()) continue
                            val del = if (o.has("deletedAtEpochMs") && !o.isNull("deletedAtEpochMs")) {
                                o.optLong("deletedAtEpochMs")
                            } else {
                                null
                            }
                            store.orphanedChildren["$et\u001f$sid"] = OrphanRecord(
                                entityType = et,
                                syncId = sid,
                                rev = o.optLong("rev", 0L),
                                updatedAtEpochMs = o.optLong("updatedAtEpochMs", 0L),
                                deletedAtEpochMs = del,
                                payloadJson = o.optString("payloadJson", "{}"),
                                seq = o.optLong("seq", 0L),
                            )
                        }
                    }
                    root.optJSONArray("uploadedCoverIds")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val id = arr.optString(i).trim()
                            if (CLOUD_COVER_ID_REGEX.matches(id)) store.uploadedCoverIds.add(id)
                        }
                    }
                    root.optJSONObject("localCoverIndex")?.let { idx ->
                        val keys = idx.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val v = idx.optString(k).trim()
                            if (CLOUD_COVER_ID_REGEX.matches(v)) store.localCoverIndex[k] = v
                        }
                    }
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

    // --------------------------------------------------------- 9 张表 Payload 序列化

    fun bookPayloadJson(book: Book, coverUrlOverride: String? = book.coverUrl): String = JSONObject().apply {
        put("title", book.title.trim())
        putNullableString("author", book.author)
        putNullableString("coverUrl", coverUrlOverride)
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

    fun readingSessionPayloadJson(session: ReadingSession, bookSyncId: String): String = JSONObject().apply {
        put("bookSyncId", bookSyncId)
        put("durationMinutes", session.durationMinutes)
        putNullableString("pagesRead", session.pagesRead)
        putNullableString("thought", session.thought)
        putNullableString("createdAt", session.createdAt.takeIf { it.isNotBlank() })
    }.toString()

    fun characterPayloadJson(character: BookCharacter, bookSyncId: String): String = JSONObject().apply {
        put("bookSyncId", bookSyncId)
        put("name", character.name.trim())
        putNullableString("roleTitle", character.roleTitle)
        put("avatarEmoji", character.avatarEmoji)
        putNullableString("description", character.description)
        putNullableString("relationship", character.relationship)
        putNullableString("createdAt", character.createdAt.takeIf { it.isNotBlank() })
    }.toString()

    fun outlinePayloadJson(outline: BookOutline, bookSyncId: String): String = JSONObject().apply {
        put("bookSyncId", bookSyncId)
        put("chapterOrder", outline.chapterOrder)
        put("title", outline.title.trim())
        put("summary", outline.summary.trim())
        putNullableString("keyTakeaways", outline.keyTakeaways)
        putNullableString("createdAt", outline.createdAt.takeIf { it.isNotBlank() })
    }.toString()

    fun locationPayloadJson(location: BookLocation, bookSyncId: String): String = JSONObject().apply {
        put("bookSyncId", bookSyncId)
        put("name", location.name.trim())
        put("locationType", location.locationType.ifBlank { "现实都市" })
        putNullableString("description", location.description)
        putNullableString("significance", location.significance)
        putNullableString("coordinates", location.coordinates)
        putNullableString("createdAt", location.createdAt.takeIf { it.isNotBlank() })
    }.toString()

    fun mindprintPayloadJson(mp: BookMindprint, bookSyncId: String): String = JSONObject().apply {
        put("bookSyncId", bookSyncId)
        put("depthScore", mp.depthScore)
        put("artistryScore", mp.artistryScore)
        put("emotionScore", mp.emotionScore)
        put("logicScore", mp.logicScore)
        put("difficultyScore", mp.difficultyScore)
        put("healingScore", mp.healingScore)
    }.toString()

    fun audioTrackPayloadJson(track: AudioTrackItem, bookSyncId: String): String = JSONObject().apply {
        put("bookSyncId", bookSyncId)
        put("trackOrder", track.trackOrder)
        put("title", track.title.trim())
        put("fileUri", track.fileUri)
        put("durationMs", track.durationMs)
    }.toString()

    fun favoritePayloadJson(
        bookSyncId: String,
        mediaType: MediaType,
        rankOrder: Int,
        customTagline: String?,
        createdAt: String,
    ): String = JSONObject().apply {
        put("bookSyncId", bookSyncId)
        put("mediaType", mediaType.databaseValue)
        put("rankOrder", rankOrder)
        putNullableString("customTagline", customTagline)
        putNullableString("createdAt", createdAt.takeIf { it.isNotBlank() })
    }.toString()

    // --------------------------------------------------------- 9 张表 Payload 反序列化

    fun bookFromPayload(payloadJson: String, updatedAtEpochMs: Long, existing: Book? = null): Book {
        val obj = parseObj(payloadJson)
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
        val obj = parseObj(payloadJson)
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

    fun readingSessionFromPayload(
        payloadJson: String,
        localBookId: Long,
        updatedAtEpochMs: Long,
        existing: ReadingSession? = null,
    ): ReadingSession {
        val obj = parseObj(payloadJson)
        val isoTs = formatIso(updatedAtEpochMs)
        return ReadingSession(
            id = existing?.id ?: 0L,
            bookId = localBookId,
            durationMinutes = obj.optInt("durationMinutes", existing?.durationMinutes ?: 0).coerceAtLeast(0),
            pagesRead = obj.optNullableString("pagesRead") ?: existing?.pagesRead,
            thought = obj.optNullableString("thought") ?: existing?.thought,
            createdAt = obj.optNullableString("createdAt") ?: existing?.createdAt.orEmpty().ifBlank { isoTs },
            isDeleted = false,
        )
    }

    fun characterFromPayload(
        payloadJson: String,
        localBookId: Long,
        updatedAtEpochMs: Long,
        existing: BookCharacter? = null,
    ): BookCharacter {
        val obj = parseObj(payloadJson)
        val isoTs = formatIso(updatedAtEpochMs)
        val name = obj.optString("name", existing?.name.orEmpty()).trim()
        return BookCharacter(
            id = existing?.id ?: 0L,
            bookId = localBookId,
            name = name,
            roleTitle = obj.optNullableString("roleTitle") ?: existing?.roleTitle,
            avatarEmoji = obj.optString("avatarEmoji", existing?.avatarEmoji.orEmpty()).ifBlank { name.take(1).ifEmpty { "·" } },
            description = obj.optNullableString("description") ?: existing?.description,
            relationship = obj.optNullableString("relationship") ?: existing?.relationship,
            createdAt = obj.optNullableString("createdAt") ?: existing?.createdAt.orEmpty().ifBlank { isoTs },
            isDeleted = false,
        )
    }

    fun outlineFromPayload(
        payloadJson: String,
        localBookId: Long,
        updatedAtEpochMs: Long,
        existing: BookOutline? = null,
    ): BookOutline {
        val obj = parseObj(payloadJson)
        val isoTs = formatIso(updatedAtEpochMs)
        return BookOutline(
            id = existing?.id ?: 0L,
            bookId = localBookId,
            chapterOrder = obj.optInt("chapterOrder", existing?.chapterOrder ?: 1),
            title = obj.optString("title", existing?.title.orEmpty()).trim(),
            summary = obj.optString("summary", existing?.summary.orEmpty()).trim(),
            keyTakeaways = obj.optNullableString("keyTakeaways") ?: existing?.keyTakeaways,
            createdAt = obj.optNullableString("createdAt") ?: existing?.createdAt.orEmpty().ifBlank { isoTs },
            isDeleted = false,
        )
    }

    fun locationFromPayload(
        payloadJson: String,
        localBookId: Long,
        updatedAtEpochMs: Long,
        existing: BookLocation? = null,
    ): BookLocation {
        val obj = parseObj(payloadJson)
        val isoTs = formatIso(updatedAtEpochMs)
        return BookLocation(
            id = existing?.id ?: 0L,
            bookId = localBookId,
            name = obj.optString("name", existing?.name.orEmpty()).trim(),
            locationType = obj.optNullableString("locationType") ?: existing?.locationType ?: "现实都市",
            description = obj.optNullableString("description") ?: existing?.description,
            significance = obj.optNullableString("significance") ?: existing?.significance,
            coordinates = obj.optNullableString("coordinates") ?: existing?.coordinates,
            createdAt = obj.optNullableString("createdAt") ?: existing?.createdAt.orEmpty().ifBlank { isoTs },
            isDeleted = false,
        )
    }

    fun mindprintFromPayload(
        payloadJson: String,
        localBookId: Long,
        updatedAtEpochMs: Long,
        existing: BookMindprint? = null,
    ): BookMindprint {
        val obj = parseObj(payloadJson)
        return BookMindprint(
            id = existing?.id ?: 0L,
            bookId = localBookId,
            depthScore = obj.optDouble("depthScore", existing?.depthScore ?: 8.0).coerceIn(0.0, 10.0),
            artistryScore = obj.optDouble("artistryScore", existing?.artistryScore ?: 8.0).coerceIn(0.0, 10.0),
            emotionScore = obj.optDouble("emotionScore", existing?.emotionScore ?: 8.0).coerceIn(0.0, 10.0),
            logicScore = obj.optDouble("logicScore", existing?.logicScore ?: 8.0).coerceIn(0.0, 10.0),
            difficultyScore = obj.optDouble("difficultyScore", existing?.difficultyScore ?: 5.0).coerceIn(0.0, 10.0),
            healingScore = obj.optDouble("healingScore", existing?.healingScore ?: 8.0).coerceIn(0.0, 10.0),
            updatedAt = formatIso(updatedAtEpochMs),
        )
    }

    fun audioTrackFromPayload(
        payloadJson: String,
        localBookId: Long,
        existing: AudioTrackItem? = null,
    ): AudioTrackItem {
        val obj = parseObj(payloadJson)
        return AudioTrackItem(
            id = existing?.id ?: 0L,
            bookId = localBookId,
            trackOrder = obj.optInt("trackOrder", existing?.trackOrder ?: 1),
            title = obj.optString("title", existing?.title.orEmpty()).trim(),
            fileUri = obj.optString("fileUri", existing?.fileUri.orEmpty()),
            durationMs = obj.optLong("durationMs", existing?.durationMs ?: 0L).coerceAtLeast(0L),
        )
    }

    fun favoriteFromPayload(
        payloadJson: String,
        updatedAtEpochMs: Long,
    ): FavoritePayload {
        val obj = parseObj(payloadJson)
        return FavoritePayload(
            bookSyncId = obj.optString("bookSyncId").trim(),
            mediaType = obj.optNullableString("mediaType")?.let { MediaType.fromDatabaseValue(it) } ?: MediaType.BOOK,
            rankOrder = obj.optInt("rankOrder", 0),
            customTagline = obj.optNullableString("customTagline"),
            createdAt = obj.optNullableString("createdAt") ?: formatIso(updatedAtEpochMs),
        )
    }

    fun extractBookSyncId(payloadJson: String): String =
        parseObj(payloadJson).optString("bookSyncId").trim()

    // --------------------------------------------------------- 跨端偏好与个人展厅 Payload

    /** 仅序列化安全 UI 偏好；严禁写入密钥、Token 或 WebDAV 密码 */
    fun userSettingsPayloadJson(settings: SyncedUserSettings): String = JSONObject().apply {
        put("themeStyleId", settings.themeStyleId.coerceIn(1, 6))
        put("nightMode", settings.nightMode)
        put("quietMode", settings.quietMode)
        put("libraryGridView", settings.libraryGridView)
        put(
            "hubGridViews",
            JSONObject().apply {
                settings.hubGridViews.toSortedMap().forEach { (k, v) -> put(k, v) }
            },
        )
        put("likedExhibitionIds", JSONArray(settings.likedExhibitionIds.toSortedSet().toList()))
    }.toString()

    fun userSettingsFromPayload(payloadJson: String): SyncedUserSettings {
        val obj = parseObj(payloadJson)
        val hubMap = linkedMapOf<String, Boolean>()
        obj.optJSONObject("hubGridViews")?.let { hubs ->
            val keys = hubs.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (k.isNotBlank()) hubMap[k] = hubs.optBoolean(k, false)
            }
        }
        val liked = linkedSetOf<String>()
        obj.optJSONArray("likedExhibitionIds")?.let { arr ->
            for (i in 0 until arr.length()) {
                val id = arr.optString(i).trim()
                if (id.isNotEmpty()) liked.add(id)
            }
        }
        return SyncedUserSettings(
            themeStyleId = obj.optInt("themeStyleId", 1).coerceIn(1, 6),
            nightMode = obj.optInt("nightMode", -1),
            quietMode = obj.optBoolean("quietMode", true),
            libraryGridView = obj.optBoolean("libraryGridView", false),
            hubGridViews = hubMap,
            likedExhibitionIds = liked,
        )
    }

    fun exhibitionPayloadJson(e: CommunityExhibition): String = JSONObject().apply {
        put("id", e.id)
        put("authorName", e.authorName)
        put("authorAvatar", e.authorAvatar)
        put("title", e.title)
        put("themeDescription", e.themeDescription)
        put("tags", JSONArray(e.tags))
        put("likeCount", e.likeCount)
        put("isLiked", e.isLiked)
        put("commentCount", e.commentCount)
        put("createdAt", e.createdAt)
        put("featuredTheme", e.featuredTheme)
        put(
            "curatedBooks",
            JSONArray().apply {
                e.curatedBooks.forEach { b ->
                    put(
                        JSONObject().apply {
                            put("id", b.id)
                            put("title", b.title)
                            put("author", b.author.orEmpty())
                            put("category", b.category.orEmpty())
                            if (b.rating != null) put("rating", b.rating)
                            put("status", b.status.databaseValue)
                            put("mediaType", b.mediaType.databaseValue)
                            put("shortComment", b.shortComment.orEmpty())
                            put("review", b.review.orEmpty())
                        },
                    )
                }
            },
        )
    }.toString()

    fun exhibitionFromPayload(payloadJson: String): CommunityExhibition? {
        val obj = parseObj(payloadJson)
        val id = obj.optString("id").trim()
        val title = obj.optString("title").trim()
        if (id.isEmpty() || title.isEmpty()) return null
        val books = buildList {
            obj.optJSONArray("curatedBooks")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val b = arr.optJSONObject(i) ?: continue
                    val bTitle = b.optString("title").trim()
                    if (bTitle.isEmpty()) continue
                    add(
                        Book(
                            id = b.optLong("id", 0L),
                            title = bTitle,
                            author = b.optString("author").takeIf { it.isNotEmpty() },
                            category = b.optString("category").takeIf { it.isNotEmpty() },
                            rating = if (b.has("rating") && !b.isNull("rating")) b.optDouble("rating") else null,
                            status = BookStatus.fromDatabaseValue(b.optString("status")),
                            mediaType = MediaType.fromDatabaseValue(b.optString("mediaType")),
                            shortComment = b.optString("shortComment").takeIf { it.isNotEmpty() },
                            review = b.optString("review").takeIf { it.isNotEmpty() },
                        ),
                    )
                }
            }
        }
        val tags = buildList {
            obj.optJSONArray("tags")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val t = arr.optString(i).trim()
                    if (t.isNotEmpty()) add(t)
                }
            }
        }
        return CommunityExhibition(
            id = id,
            authorName = obj.optString("authorName", "本地访客"),
            authorAvatar = obj.optString("authorAvatar", "枭"),
            title = title,
            themeDescription = obj.optString("themeDescription", ""),
            curatedBooks = books,
            tags = tags,
            likeCount = obj.optInt("likeCount", 1),
            isLiked = obj.optBoolean("isLiked", true),
            commentCount = obj.optInt("commentCount", 0),
            createdAt = obj.optString("createdAt", ""),
            featuredTheme = obj.optString("featuredTheme", "星空漫想"),
        )
    }

    fun exhibitionCommentPayloadJson(c: CommunityComment): String = JSONObject().apply {
        put("id", c.id)
        put("exhibitionId", c.exhibitionId)
        put("userName", c.userName)
        put("userAvatar", c.userAvatar)
        put("content", c.content)
        put("createdAt", c.createdAt)
    }.toString()

    fun exhibitionCommentFromPayload(payloadJson: String): CommunityComment? {
        val obj = parseObj(payloadJson)
        val id = obj.optString("id").trim()
        val exId = obj.optString("exhibitionId").trim()
        val content = obj.optString("content").trim()
        if (id.isEmpty() || exId.isEmpty() || content.isEmpty()) return null
        return CommunityComment(
            id = id,
            exhibitionId = exId,
            userName = obj.optString("userName", "本地访客"),
            userAvatar = obj.optString("userAvatar", "叶"),
            content = content,
            createdAt = obj.optString("createdAt", ""),
        )
    }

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

    private fun parseObj(raw: String): JSONObject =
        runCatching { JSONObject(raw.ifBlank { "{}" }) }.getOrDefault(JSONObject())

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
