package com.example.readtrace.sync

import com.example.readtrace.model.Book
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
import com.example.readtrace.model.Note
import com.example.readtrace.sync.WebDavSyncCoordinator.SyncMetadataStore
import com.example.readtrace.util.BackupHelper
import com.example.readtrace.util.BackupHelper.BackupEnvelope
import com.example.readtrace.util.BackupHelper.SyncMeta
import com.example.readtrace.util.BackupHelper.TombstoneRecord
import com.example.readtrace.util.BackupHelper.WorkBackup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebDavSyncCoordinatorTest {

    private fun work(
        title: String,
        author: String = "作者",
        syncId: String = "",
        updatedAtMs: Long = 10_000L,
        rating: Double? = 9.0,
        notes: List<Note> = emptyList(),
        noteMetas: Map<String, SyncMeta> = emptyMap(),
    ) = WorkBackup(
        book = Book(
            title = title,
            author = author,
            status = BookStatus.FINISHED,
            mediaType = MediaType.BOOK,
            rating = rating,
        ),
        notes = notes,
        syncId = syncId,
        updatedAtEpochMs = updatedAtMs,
        noteSyncMetas = noteMetas,
    )

    @Test
    fun remoteBookTombstone_deletesLocalBookAndPreventsResurrection() {
        val now = 100_000L
        val store = SyncMetadataStore()
        val key = WebDavSyncCoordinator.bookSemanticKey("三体", "刘慈欣")
        store.bookMetaByKey[key] = WebDavSyncCoordinator.EntityMeta("book-uuid-1", 50_000L)

        val local = listOf(work("三体", "刘慈欣", syncId = "book-uuid-1", updatedAtMs = 50_000L))
        val remoteEnvelope = BackupEnvelope(
            works = emptyList(),
            exportedAt = "2026-12-26T10:00:00+08:00",
            schemaVersion = 6,
            tombstones = listOf(
                TombstoneRecord(
                    entityType = WebDavSyncCoordinator.ENTITY_BOOKS,
                    syncId = "book-uuid-1",
                    semanticKey = key,
                    updatedAtEpochMs = 80_000L,
                    deletedAtEpochMs = 80_000L,
                ),
            ),
        )

        val plan = WebDavSyncCoordinator.mergeSnapshots(local, remoteEnvelope, store, nowMs = now)
        assertTrue(plan.bookSemanticKeysToDeleteLocally.contains(key))
        assertTrue(plan.mergedWorksForUpload.isEmpty())
        assertEquals(1, plan.mergedTombstones.size)
        assertEquals("book-uuid-1", plan.mergedTombstones.first().syncId)
    }

    @Test
    fun localNoteTombstone_preventsRemoteNoteResurrection() {
        val now = 100_000L
        val store = SyncMetadataStore()
        val bookKey = WebDavSyncCoordinator.bookSemanticKey("百年孤独", "马尔克斯")
        store.bookMetaByKey[bookKey] = WebDavSyncCoordinator.EntityMeta("b-1", 20_000L)
        WebDavSyncCoordinator.recordNoteDeleted(store, "百年孤独", "马尔克斯", "旧笔记", nowMs = 90_000L)
        val noteSyncId = store.tombstones.values.first().syncId

        val local = listOf(work("百年孤独", "马尔克斯", syncId = "b-1", updatedAtMs = 20_000L))
        val remoteNote = Note(bookId = 0, content = "旧笔记", updatedAt = "")
        val remoteEnvelope = BackupEnvelope(
            works = listOf(
                work(
                    "百年孤独",
                    "马尔克斯",
                    syncId = "b-1",
                    updatedAtMs = 20_000L,
                    notes = listOf(remoteNote),
                    noteMetas = mapOf("旧笔记" to SyncMeta(noteSyncId, 40_000L, null)),
                ),
            ),
            exportedAt = "2026-12-26T10:00:00+08:00",
            schemaVersion = 6,
            tombstones = emptyList(),
        )

        val plan = WebDavSyncCoordinator.mergeSnapshots(local, remoteEnvelope, store, nowMs = now)
        assertEquals(1, plan.mergedWorksForUpload.size)
        assertTrue(plan.mergedWorksForUpload.first().notes.isEmpty())
        assertEquals(1, plan.mergedTombstones.size)
        assertEquals(noteSyncId, plan.mergedTombstones.first().syncId)
    }

    @Test
    fun remoteNewerEdit_winsOverOlderLocalEdit() {
        val store = SyncMetadataStore()
        val bookKey = WebDavSyncCoordinator.bookSemanticKey("小王子", "圣埃克苏佩里")
        store.bookMetaByKey[bookKey] = WebDavSyncCoordinator.EntityMeta("b-lp", 10_000L)

        val local = listOf(work("小王子", "圣埃克苏佩里", syncId = "b-lp", updatedAtMs = 10_000L, rating = 8.0))
        val remoteEnvelope = BackupEnvelope(
            works = listOf(work("小王子", "圣埃克苏佩里", syncId = "b-lp", updatedAtMs = 25_000L, rating = 9.6)),
            exportedAt = "2026-12-26T10:00:00+08:00",
            schemaVersion = 6,
        )

        val plan = WebDavSyncCoordinator.mergeSnapshots(local, remoteEnvelope, store, nowMs = 30_000L)
        assertEquals(1, plan.worksToImport.size)
        assertEquals(9.6, plan.worksToImport.first().book.rating ?: 0.0, 0.001)
        assertEquals(9.6, plan.mergedWorksForUpload.first().book.rating ?: 0.0, 0.001)
    }

    @Test
    fun backupV6RoundTrip_preservesSyncIdAndTombstones() {
        val work = work(
            "局外人",
            "加缪",
            syncId = "uuid-outsider",
            updatedAtMs = 55_000L,
            notes = listOf(Note(bookId = 0, content = "阳光真刺眼")),
            noteMetas = mapOf("阳光真刺眼" to SyncMeta("uuid-note-1", 56_000L, null)),
        )
        val tomb = TombstoneRecord(
            entityType = WebDavSyncCoordinator.ENTITY_BOOKS,
            syncId = "uuid-deleted",
            semanticKey = "旧书\u001f某人",
            updatedAtEpochMs = 50_000L,
            deletedAtEpochMs = 50_000L,
        )

        val json = BackupHelper.generateJsonBackup(listOf(work), listOf(tomb))
        val envelope = BackupHelper.parseJsonBackupV6(json)

        assertEquals(BackupHelper.CURRENT_SCHEMA_VERSION, envelope.schemaVersion)
        assertEquals(1, envelope.works.size)
        assertEquals("uuid-outsider", envelope.works[0].syncId)
        assertEquals(55_000L, envelope.works[0].updatedAtEpochMs)
        assertEquals("uuid-note-1", envelope.works[0].noteSyncMetas["阳光真刺眼"]?.syncId)
        assertEquals(1, envelope.tombstones.size)
        assertEquals("uuid-deleted", envelope.tombstones[0].syncId)
    }

    @Test
    fun metadataStoreJsonRoundTrip_preservesEtagAndTombstones() {
        val store = SyncMetadataStore(lastRemoteEtag = "\"abc-123\"", lastUploadedSha256 = "deadbeef")
        WebDavSyncCoordinator.recordBookEdited(store, "沙丘", "弗兰克·赫伯特", nowMs = 12_345L)
        WebDavSyncCoordinator.recordBookDeleted(store, "旧书", "佚名", nowMs = 23_456L)

        val restored = SyncMetadataStore.fromJson(store.toJson())
        assertEquals("\"abc-123\"", restored.lastRemoteEtag)
        assertEquals("deadbeef", restored.lastUploadedSha256)
        assertFalse(restored.bookMetaByKey.isEmpty())
        assertEquals(1, restored.tombstones.size)
        assertEquals(23_456L, restored.tombstones.values.first().deletedAtEpochMs)
    }

    @Test
    fun compactGzipAndSha256_shrinkPayloadAndRoundTripCleanly() {
        val works = (1..40).map { idx ->
            work(
                title = "作品 $idx",
                author = "作者 $idx",
                syncId = "uuid-$idx",
                updatedAtMs = 10_000L + idx,
                notes = listOf(Note(bookId = 0, content = "这是一段用于测试紧凑 JSON 与 gzip 压缩比率的重复摘录内容 #$idx")),
            )
        }
        val pretty = BackupHelper.generateJsonBackup(works, pretty = true)
        val compact = BackupHelper.generateJsonBackup(works, pretty = false)
        val gz = BackupHelper.gzipCompress(compact)

        assertTrue("compact should be smaller than pretty", compact.toByteArray().size < pretty.toByteArray().size)
        assertTrue("gzip should be < 30% of pretty size", gz.size * 10 < pretty.toByteArray().size * 3)
        assertEquals(compact, BackupHelper.gzipDecompress(gz))
        assertEquals(BackupHelper.sha256Hex(compact), BackupHelper.sha256Hex(BackupHelper.gzipDecompress(gz)))
        assertEquals(64, BackupHelper.sha256Hex(compact).length)
    }
}
