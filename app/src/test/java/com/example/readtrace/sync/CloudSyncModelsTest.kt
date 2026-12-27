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

    @Test
    fun allSevenExtendedEntityPayloadsRoundTripCleanly() {
        val ts = 1_766_717_000_000L
        val rs = ReadingSession(id = 1, bookId = 42, durationMinutes = 45, pagesRead = "12-60", thought = "震撼", createdAt = "2026-12-26T11:00:00+08:00")
        val rsJson = CloudSyncModels.readingSessionPayloadJson(rs, "b-42")
        val rsBack = CloudSyncModels.readingSessionFromPayload(rsJson, 42, ts)
        assertEquals(45, rsBack.durationMinutes)
        assertEquals("12-60", rsBack.pagesRead)
        assertEquals("b-42", CloudSyncModels.extractBookSyncId(rsJson))

        val ch = BookCharacter(id = 2, bookId = 42, name = "叶文洁", roleTitle = "学者", avatarEmoji = "叶", description = "红岸", relationship = "主线")
        val chBack = CloudSyncModels.characterFromPayload(CloudSyncModels.characterPayloadJson(ch, "b-42"), 42, ts)
        assertEquals("叶文洁", chBack.name)
        assertEquals("学者", chBack.roleTitle)

        val ol = BookOutline(id = 3, bookId = 42, chapterOrder = 2, title = "红岸之二", summary = "发射信号", keyTakeaways = "文明试探")
        val olBack = CloudSyncModels.outlineFromPayload(CloudSyncModels.outlinePayloadJson(ol, "b-42"), 42, ts)
        assertEquals(2, olBack.chapterOrder)
        assertEquals("红岸之二", olBack.title)

        val loc = BookLocation(id = 4, bookId = 42, name = "红岸基地", locationType = "科幻地标", significance = "转折点", coordinates = "48,125")
        val locBack = CloudSyncModels.locationFromPayload(CloudSyncModels.locationPayloadJson(loc, "b-42"), 42, ts)
        assertEquals("红岸基地", locBack.name)
        assertEquals("48,125", locBack.coordinates)

        val mp = BookMindprint(id = 5, bookId = 42, depthScore = 9.5, artistryScore = 8.4, emotionScore = 8.8, logicScore = 9.7, difficultyScore = 6.5, healingScore = 5.2)
        val mpBack = CloudSyncModels.mindprintFromPayload(CloudSyncModels.mindprintPayloadJson(mp, "b-42"), 42, ts)
        assertEquals(9.5, mpBack.depthScore, 0.001)
        assertEquals(9.7, mpBack.logicScore, 0.001)
        assertEquals("mp-b-42", CloudSyncModels.deterministicMindprintSyncId("b-42"))

        val track = AudioTrackItem(id = 6, bookId = 42, trackOrder = 3, title = "Theme", fileUri = "content://a/3", durationMs = 195_000L)
        val trBack = CloudSyncModels.audioTrackFromPayload(CloudSyncModels.audioTrackPayloadJson(track, "b-42"), 42)
        assertEquals("Theme", trBack.title)
        assertEquals(195_000L, trBack.durationMs)

        val favJson = CloudSyncModels.favoritePayloadJson("b-42", MediaType.BOOK, 1, "年度必读", "2026-12-26T12:00:00+08:00")
        val favBack = CloudSyncModels.favoriteFromPayload(favJson, ts)
        assertEquals(1, favBack.rankOrder)
        assertEquals("年度必读", favBack.customTagline)
        assertEquals("fav-b-42", CloudSyncModels.deterministicFavoriteSyncId("b-42"))
    }

    @Test
    fun storeV2PreservesOrphansExtrasAndReadsLegacyV1() {
        val v1Json = """{"version":1,"cursor":12,"books":{"1":{"syncId":"b-1","rev":2,"updatedAtEpochMs":1000}},"notes":{},"bookTombstones":{},"noteTombstones":{}}"""
        val migrated = CloudSyncModels.CloudSyncStore.fromJson(v1Json)
        assertEquals(12L, migrated.cursor)
        assertEquals(1L, migrated.findBookLocalIdBySyncId("b-1"))

        val olderOrphan = RemoteSyncClient.RemoteRecord(
            SyncRecordMerger.SyncRecord(CloudSyncModels.ENTITY_NOTES, "n-orphan", rev = 1, updatedAtEpochMs = 1000, payload = """{"bookSyncId":"b-future","content":"旧"}"""),
            seq = 10L,
        )
        val newerOrphan = RemoteSyncClient.RemoteRecord(
            SyncRecordMerger.SyncRecord(CloudSyncModels.ENTITY_NOTES, "n-orphan", rev = 2, updatedAtEpochMs = 2000, payload = """{"bookSyncId":"b-future","content":"新"}"""),
            seq = 11L,
        )
        migrated.upsertOrphan(olderOrphan)
        migrated.upsertOrphan(newerOrphan)
        migrated.metasFor(CloudSyncModels.ENTITY_BOOK_MINDPRINTS)[1L] = CloudSyncModels.EntityMeta("mp-b-1", rev = 1L, updatedAtEpochMs = 1500L)

        val roundTrip = CloudSyncModels.CloudSyncStore.fromJson(migrated.toJson())
        assertEquals(1, roundTrip.orphanedChildren.size)
        val orphan = roundTrip.orphanedChildren.values.first()
        assertEquals(2L, orphan.rev)
        assertTrue(orphan.payloadJson.contains("新"))
        assertEquals(1L, roundTrip.findLocalIdBySyncId(CloudSyncModels.ENTITY_BOOK_MINDPRINTS, "mp-b-1"))

        roundTrip.removeOrphan(CloudSyncModels.ENTITY_NOTES, "n-orphan")
        assertTrue(roundTrip.orphanedChildren.isEmpty())
    }

    @Test
    fun backoffGrowsExponentiallyAndCapsAtFifteenMinutes() {
        assertEquals(60_000L, CloudSyncModels.computeBackoffMs(0))
        assertEquals(60_000L, CloudSyncModels.computeBackoffMs(1))
        assertEquals(120_000L, CloudSyncModels.computeBackoffMs(2))
        assertEquals(240_000L, CloudSyncModels.computeBackoffMs(3))
        assertEquals(900_000L, CloudSyncModels.computeBackoffMs(10))
    }

    @Test
    fun userSettingsAndExhibitionPayloadsRoundTripWithoutSecrets() {
        val settings = CloudSyncModels.SyncedUserSettings(
            themeStyleId = 3,
            nightMode = 2,
            quietMode = false,
            libraryGridView = true,
            hubGridViews = mapOf("book" to true, "movie" to false),
            likedExhibitionIds = setOf("ex-001", "user-abc"),
        )
        val settingsJson = CloudSyncModels.userSettingsPayloadJson(settings)
        assertTrue(!settingsJson.contains("apiKey") && !settingsJson.contains("password") && !settingsJson.contains("token"))
        val restoredSettings = CloudSyncModels.userSettingsFromPayload(settingsJson)
        assertEquals(3, restoredSettings.themeStyleId)
        assertEquals(2, restoredSettings.nightMode)
        assertEquals(false, restoredSettings.quietMode)
        assertEquals(true, restoredSettings.libraryGridView)
        assertEquals(true, restoredSettings.hubGridViews["book"])
        assertEquals(setOf("ex-001", "user-abc"), restoredSettings.likedExhibitionIds)

        val ex = CommunityExhibition(
            id = "user-ex-01",
            authorName = "清风",
            authorAvatar = "阅",
            title = "冬日书单",
            themeDescription = "炉边夜读",
            curatedBooks = listOf(Book(id = 7, title = "雪国", author = "川端康成", rating = 9.0, status = BookStatus.FINISHED)),
            tags = listOf("日本文学"),
            likeCount = 1,
            isLiked = true,
            commentCount = 2,
            createdAt = "2026-12-27 01:30",
            featuredTheme = "暖木书房",
        )
        val exBack = CloudSyncModels.exhibitionFromPayload(CloudSyncModels.exhibitionPayloadJson(ex))!!
        assertEquals("user-ex-01", exBack.id)
        assertEquals("冬日书单", exBack.title)
        assertEquals(1, exBack.curatedBooks.size)
        assertEquals("雪国", exBack.curatedBooks.first().title)

        val comment = CommunityComment("uc-99", "ex-001", "林间", "星", "写得真好", "2026-12-27 01:31")
        val cBack = CloudSyncModels.exhibitionCommentFromPayload(CloudSyncModels.exhibitionCommentPayloadJson(comment))!!
        assertEquals("uc-99", cBack.id)
        assertEquals("ex-001", cBack.exhibitionId)
        assertEquals("写得真好", cBack.content)

        val store = CloudSyncModels.CloudSyncStore(cursor = 99L)
        store.globalMetasFor(CloudSyncModels.ENTITY_USER_SETTINGS)[CloudSyncModels.GLOBAL_SETTINGS_SYNC_ID] =
            CloudSyncModels.EntityMeta(CloudSyncModels.GLOBAL_SETTINGS_SYNC_ID, rev = 3L, updatedAtEpochMs = 5000L, lastSyncedHash = "xyz")
        val storeBack = CloudSyncModels.CloudSyncStore.fromJson(store.toJson())
        assertEquals(3L, storeBack.globalMetasFor(CloudSyncModels.ENTITY_USER_SETTINGS)[CloudSyncModels.GLOBAL_SETTINGS_SYNC_ID]?.rev)
    }

    @Test
    fun rollbackDetectionAndResetBaselinePreserveSyncIdsAndPendingTombstones() {
        assertTrue(CloudSyncModels.shouldResetCursorForRollback(localCursor = 2859L, serverCursor = 0L))
        assertTrue(CloudSyncModels.shouldResetCursorForRollback(localCursor = 10L, serverCursor = 5L))
        assertTrue(!CloudSyncModels.shouldResetCursorForRollback(localCursor = 5L, serverCursor = 5L))
        assertTrue(!CloudSyncModels.shouldResetCursorForRollback(localCursor = 5L, serverCursor = 10L))
        assertTrue(!CloudSyncModels.shouldResetCursorForRollback(localCursor = 5L, serverCursor = null))

        val store = CloudSyncModels.CloudSyncStore(cursor = 2859L)
        store.booksByLocalId[1L] = CloudSyncModels.EntityMeta("b-1", rev = 3L, updatedAtEpochMs = 1000L, lastSyncedHash = "hash1", pending = false)
        store.bookTombstones["b-old"] = CloudSyncModels.EntityMeta("b-old", rev = 2L, updatedAtEpochMs = 900L, deletedAtEpochMs = 900L, pending = false)
        store.bookTombstones["b-new-del"] = CloudSyncModels.EntityMeta("b-new-del", rev = 4L, updatedAtEpochMs = 1200L, deletedAtEpochMs = 1200L, pending = true)
        store.globalMetasFor(CloudSyncModels.ENTITY_USER_SETTINGS)[CloudSyncModels.GLOBAL_SETTINGS_SYNC_ID] =
            CloudSyncModels.EntityMeta(CloudSyncModels.GLOBAL_SETTINGS_SYNC_ID, rev = 2L, updatedAtEpochMs = 1500L, lastSyncedHash = "ph", pending = false)

        store.resetSyncBaseline()

        assertEquals(0L, store.cursor)
        assertEquals("b-1", store.booksByLocalId[1L]?.syncId)
        assertEquals(0L, store.booksByLocalId[1L]?.rev)
        assertEquals("", store.booksByLocalId[1L]?.lastSyncedHash)
        assertTrue(store.booksByLocalId[1L]?.pending == true)
        assertNull(store.bookTombstones["b-old"])
        assertEquals(0L, store.bookTombstones["b-new-del"]?.rev)
        assertTrue(store.bookTombstones["b-new-del"]?.pending == true)
        assertEquals(0L, store.globalMetasFor(CloudSyncModels.ENTITY_USER_SETTINGS)[CloudSyncModels.GLOBAL_SETTINGS_SYNC_ID]?.rev)
        assertTrue(store.globalMetasFor(CloudSyncModels.ENTITY_USER_SETTINGS)[CloudSyncModels.GLOBAL_SETTINGS_SYNC_ID]?.pending == true)
    }

    @Test
    fun cloudCoverKeyValidationStorePersistenceAndPayloadOverrideWork() {
        val coverId = "0123456789abcdef0123456789abcdef"
        val key = "${CloudSyncModels.CLOUD_COVER_KEY_PREFIX}$coverId"
        assertTrue(CloudSyncModels.isCloudCoverKey(key))
        assertEquals(coverId, CloudSyncModels.extractCloudCoverId(key))
        assertTrue(!CloudSyncModels.isCloudCoverKey("rtcover://short"))
        assertTrue(!CloudSyncModels.isCloudCoverKey("rtcover://../escape123"))
        assertTrue(!CloudSyncModels.isCloudCoverKey("covers/douban_s4371408.jpg"))

        val book = Book(id = 10L, title = "自选封面测试", coverUrl = "/data/user/0/local.jpg")
        val overridden = CloudSyncModels.bookPayloadJson(book, coverUrlOverride = key)
        val restored = CloudSyncModels.bookFromPayload(overridden, updatedAtEpochMs = 1_766_716_800_000L)
        assertEquals(key, restored.coverUrl)

        val store = CloudSyncModels.CloudSyncStore(cursor = 5L)
        store.uploadedCoverIds.add(coverId)
        store.localCoverIndex["/data/user/0/local.jpg:123:456"] = coverId
        val back = CloudSyncModels.CloudSyncStore.fromJson(store.toJson())
        assertTrue(coverId in back.uploadedCoverIds)
        assertEquals(coverId, back.localCoverIndex["/data/user/0/local.jpg:123:456"])

        back.resetSyncBaseline()
        assertTrue(back.uploadedCoverIds.isEmpty())
    }
}
