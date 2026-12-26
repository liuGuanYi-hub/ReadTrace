package com.example.readtrace.sync

import com.example.readtrace.model.Book
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
import com.example.readtrace.model.Note
import com.example.readtrace.model.NoteType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudSyncModelsTest {

    @Test
    fun bookPayloadRoundTripsCleanly() {
        val book = Book(
            id = 42L,
            title = "沙丘",
            author = "弗兰克·赫伯特",
            coverUrl = "https://example.com/dune.webp",
            status = BookStatus.FINISHED,
            mediaType = MediaType.BOOK,
            rating = 9.4,
            tags = listOf("科幻", "经典"),
            shortComment = "香料必须流通",
            createdAt = "2026-12-26T10:00:00+08:00",
        )
        val json = CloudSyncModels.bookPayloadJson(book)
        val restored = CloudSyncModels.bookFromPayload(json, updatedAtEpochMs = 1_766_716_800_000L)

        assertEquals("沙丘", restored.title)
        assertEquals("弗兰克·赫伯特", restored.author)
        assertEquals(BookStatus.FINISHED, restored.status)
        assertEquals(MediaType.BOOK, restored.mediaType)
        assertEquals(9.4, restored.rating ?: 0.0, 0.001)
        assertEquals(listOf("科幻", "经典"), restored.tags)
        assertEquals("香料必须流通", restored.shortComment)
        assertEquals("https://example.com/dune.webp", restored.coverUrl)
    }

    @Test
    fun notePayloadPreservesBookSyncId() {
        val note = Note(
            id = 9L,
            bookId = 42L,
            content = "恐惧是思维的杀手。",
            noteType = NoteType.QUOTE,
            page = "12",
            createdAt = "2026-12-26T10:05:00+08:00",
        )
        val json = CloudSyncModels.notePayloadJson(note, "book-uuid-1")
        assertEquals("book-uuid-1", CloudSyncModels.extractBookSyncId(json))

        val restored = CloudSyncModels.noteFromPayload(json, localBookId = 42L, updatedAtEpochMs = 1_766_716_900_000L)
        assertEquals(42L, restored.bookId)
        assertEquals("恐惧是思维的杀手。", restored.content)
        assertEquals(NoteType.QUOTE, restored.noteType)
        assertEquals("12", restored.page)
    }

    @Test
    fun storeJsonRoundTripsCursorAndTombstones() {
        val store = CloudSyncModels.CloudSyncStore(cursor = 77L)
        store.booksByLocalId[3L] = CloudSyncModels.EntityMeta("b-uuid", rev = 2L, updatedAtEpochMs = 2000L, lastSyncedHash = "abc")
        store.noteTombstones["n-uuid"] = CloudSyncModels.EntityMeta(
            syncId = "n-uuid",
            rev = 5L,
            updatedAtEpochMs = 3000L,
            deletedAtEpochMs = 3000L,
            pending = true,
            bookSyncId = "b-uuid",
        )

        val restored = CloudSyncModels.CloudSyncStore.fromJson(store.toJson())
        assertEquals(77L, restored.cursor)
        assertEquals(3L, restored.findBookLocalIdBySyncId("b-uuid"))
        assertEquals("abc", restored.booksByLocalId[3L]?.lastSyncedHash)
        assertEquals(3000L, restored.noteTombstones["n-uuid"]?.deletedAtEpochMs)
        assertNull(restored.booksByLocalId[3L]?.deletedAtEpochMs)
    }

    @Test
    fun conflictReconciliationFollowsLwwAndTombstonePriority() {
        val localEdit = RemoteSyncClient.PushChange("books", "b-1", baseRev = 1L, updatedAtEpochMs = 2000L, payloadJson = """{"title":"本地"}""")
        val remoteTombstoneSameTs = RemoteSyncClient.RemoteRecord(
            SyncRecordMerger.SyncRecord("books", "b-1", rev = 2L, updatedAtEpochMs = 2000L, deletedAtEpochMs = 2000L, payload = "{}"),
            seq = 12L,
        )
        val res1 = CloudSyncModels.reconcileConflict(localEdit, remoteTombstoneSameTs, retryCount = 0)
        assertTrue(res1 is CloudSyncModels.ConflictResolution.AcceptRemote)

        val localNewer = localEdit.copy(updatedAtEpochMs = 4000L)
        val res2 = CloudSyncModels.reconcileConflict(localNewer, remoteTombstoneSameTs, retryCount = 0)
        assertTrue(res2 is CloudSyncModels.ConflictResolution.RetryLocal)
        assertEquals(2L, (res2 as CloudSyncModels.ConflictResolution.RetryLocal).updatedChange.baseRev)

        val res3 = CloudSyncModels.reconcileConflict(localNewer, remoteTombstoneSameTs, retryCount = 3)
        assertTrue(res3 is CloudSyncModels.ConflictResolution.AcceptRemote)
    }
}
