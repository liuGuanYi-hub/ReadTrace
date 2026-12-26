package com.example.readtrace.sync

import com.example.readtrace.sync.SyncRecordMerger.MergeOutcome
import com.example.readtrace.sync.SyncRecordMerger.SyncRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncRecordMergerTest {

    private fun bookRecord(
        syncId: String = "uuid-1",
        rev: Long = 1L,
        updatedAt: Long = 1_000L,
        deletedAt: Long? = null,
        payload: String = """{"title":"百年孤独"}""",
    ) = SyncRecord(
        entityType = "books",
        syncId = syncId,
        rev = rev,
        updatedAtEpochMs = updatedAt,
        deletedAtEpochMs = deletedAt,
        payload = payload,
    )

    @Test
    fun merge_bothNull_returnsNull() {
        assertNull(SyncRecordMerger.merge<String>(null, null))
    }

    @Test
    fun merge_remoteOnly_addsWithoutConflict() {
        val remote = bookRecord(syncId = "uuid-new", updatedAt = 2_000L)
        val result = SyncRecordMerger.merge(null, remote)!!
        assertEquals(remote, result.winner)
        assertEquals(MergeOutcome.TAKE_REMOTE, result.outcome)
        assertFalse(result.hadConflict)
    }

    @Test
    fun merge_localOnly_keepsWithoutConflict() {
        val local = bookRecord(syncId = "uuid-local", updatedAt = 2_000L)
        val result = SyncRecordMerger.merge(local, null)!!
        assertEquals(local, result.winner)
        assertEquals(MergeOutcome.KEEP_LOCAL, result.outcome)
        assertFalse(result.hadConflict)
    }

    @Test
    fun merge_newerRemoteUpdate_winsOverOlderLocal() {
        val local = bookRecord(rev = 2, updatedAt = 1_000L, payload = """{"title":"旧标题"}""")
        val remote = bookRecord(rev = 3, updatedAt = 2_000L, payload = """{"title":"新标题"}""")
        val result = SyncRecordMerger.merge(local, remote)!!
        assertEquals(remote, result.winner)
        assertEquals(MergeOutcome.TAKE_REMOTE, result.outcome)
        assertTrue(result.hadConflict)
    }

    @Test
    fun merge_remoteTombstone_beatsOlderLocalEdit() {
        val local = bookRecord(rev = 2, updatedAt = 1_500L, payload = """{"title":"本地修改"}""")
        val remote = bookRecord(rev = 3, updatedAt = 1_500L, deletedAt = 1_500L, payload = "{}")
        val result = SyncRecordMerger.merge(local, remote)!!
        assertTrue(result.winner.isTombstone)
        assertEquals(MergeOutcome.TAKE_REMOTE, result.outcome)
        assertTrue(result.hadConflict)
    }

    @Test
    fun merge_tombstone_prefersEffectiveDeletedTimestamp() {
        // deletedAt 比 updatedAt 更晚时，有效时间戳应取 deletedAt
        val local = bookRecord(rev = 2, updatedAt = 2_000L, payload = """{"title":"存活"}""")
        val remote = bookRecord(rev = 1, updatedAt = 1_000L, deletedAt = 2_500L, payload = "{}")
        val result = SyncRecordMerger.merge(local, remote)!!
        assertTrue(result.winner.isTombstone)
        assertEquals(2_500L, result.winner.effectiveTimestampMs)
    }

    @Test
    fun merge_localReEditAfterDelete_winsOverOlderTombstone() {
        val local = bookRecord(rev = 4, updatedAt = 3_000L, deletedAt = null, payload = """{"title":"恢复并重写"}""")
        val remote = bookRecord(rev = 3, updatedAt = 2_000L, deletedAt = 2_000L, payload = "{}")
        val result = SyncRecordMerger.merge(local, remote)!!
        assertFalse(result.winner.isTombstone)
        assertEquals("""{"title":"恢复并重写"}""", result.winner.payload)
        assertEquals(MergeOutcome.KEEP_LOCAL, result.outcome)
        assertTrue(result.hadConflict)
    }

    @Test
    fun merge_sameTimestampAndStateType_higherRevWins() {
        val local = bookRecord(rev = 2, updatedAt = 2_000L, payload = """{"title":"A"}""")
        val remote = bookRecord(rev = 5, updatedAt = 2_000L, payload = """{"title":"B"}""")
        val result = SyncRecordMerger.merge(local, remote)!!
        assertEquals(5L, result.winner.rev)
        assertEquals(MergeOutcome.TAKE_REMOTE, result.outcome)
    }

    @Test
    fun merge_sameTimestampAndRev_isCommutativeAndDeterministic() {
        val a = bookRecord(rev = 3, updatedAt = 2_000L, payload = """{"title":"Alpha"}""")
        val b = bookRecord(rev = 3, updatedAt = 2_000L, payload = """{"title":"Beta"}""")
        val ab = SyncRecordMerger.merge(a, b)!!
        val ba = SyncRecordMerger.merge(b, a)!!
        assertEquals(ab.winner, ba.winner)
        assertEquals("""{"title":"Beta"}""", ab.winner.payload)
    }

    @Test
    fun merge_identicalRecords_returnsEqualWithoutConflict() {
        val a = bookRecord(rev = 3, updatedAt = 2_000L, payload = """{"title":"相同"}""")
        val b = bookRecord(rev = 3, updatedAt = 2_000L, payload = """{"title":"相同"}""")
        val result = SyncRecordMerger.merge(a, b)!!
        assertEquals(MergeOutcome.EQUAL, result.outcome)
        assertFalse(result.hadConflict)
    }

    @Test(expected = IllegalArgumentException::class)
    fun merge_differentKeys_throwsIllegalArgument() {
        val a = bookRecord(syncId = "uuid-a")
        val b = bookRecord(syncId = "uuid-b")
        SyncRecordMerger.merge(a, b)
    }

    @Test
    fun mergeCollection_convergesAcrossAdditionsUpdatesAndTombstones() {
        val local = listOf(
            bookRecord(syncId = "b-1", rev = 1, updatedAt = 1_000L, payload = """{"title":"旧1"}"""),
            bookRecord(syncId = "b-2", rev = 2, updatedAt = 2_000L, deletedAt = 2_000L, payload = "{}"),
            bookRecord(syncId = "b-3", rev = 1, updatedAt = 1_500L, payload = """{"title":"仅本地"}"""),
        )
        val remote = listOf(
            bookRecord(syncId = "b-1", rev = 2, updatedAt = 3_000L, payload = """{"title":"新1"}"""),
            bookRecord(syncId = "b-2", rev = 1, updatedAt = 1_900L, payload = """{"title":"未删旧版"}"""),
            bookRecord(syncId = "b-4", rev = 1, updatedAt = 1_200L, payload = """{"title":"仅远端"}"""),
        )

        val mergedForward = SyncRecordMerger.mergeCollection(local, remote)
        val mergedReverse = SyncRecordMerger.mergeCollection(remote, local)

        assertEquals(mergedForward, mergedReverse)
        assertEquals(listOf("b-1", "b-2", "b-3", "b-4"), mergedForward.map { it.syncId })
        assertEquals("""{"title":"新1"}""", mergedForward[0].payload)
        assertTrue(mergedForward[1].isTombstone)
        assertEquals("""{"title":"仅本地"}""", mergedForward[2].payload)
        assertEquals("""{"title":"仅远端"}""", mergedForward[3].payload)
    }
}
