package com.example.readtrace.data

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import com.example.readtrace.data.migrator.DatabaseMigrator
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
import com.example.readtrace.util.BackupHelper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 全量备份写库往返 JVM 回归测试（generateJsonBackup → parseJsonBackup → importFullBackup → 读回校验）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BackupRoundTripJvmTest {

    private lateinit var db: SQLiteDatabase

    @Before
    fun setUp() {
        db = SQLiteDatabase.create(null)
        DatabaseMigrator.onCreate(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun sampleWork(): BackupHelper.WorkBackup = BackupHelper.WorkBackup(
        book = Book(
            title = "银河铁道之夜",
            author = "宫泽贤治",
            category = "文学",
            status = BookStatus.FINISHED,
            mediaType = MediaType.BOOK,
            rating = 9.4,
            tags = listOf("童话", "哲学"),
            shortComment = "真正的幸福究竟是什么",
            review = "跨越星空的温柔寓言。",
            startDate = "2026-10-01",
            finishDate = "2026-10-03",
            createdAt = "2026-10-01 10:00:00",
            updatedAt = "2026-10-03 20:00:00",
        ),
        notes = listOf(
            Note(
                bookId = 0,
                content = "我们一定要去寻找真正的幸福。",
                noteType = NoteType.QUOTE,
                page = "128",
                chapter = "第九章",
                createdAt = "2026-10-02 21:00:00",
                updatedAt = "2026-10-02 21:00:00",
            ),
        ),
        sessions = listOf(
            ReadingSession(
                bookId = 0,
                durationMinutes = 45,
                pagesRead = "1-80",
                thought = "安静读完前半卷",
                createdAt = "2026-10-01 22:00:00",
            ),
        ),
        characters = listOf(
            BookCharacter(
                bookId = 0,
                name = "乔邦尼",
                roleTitle = "主角",
                avatarEmoji = "乔",
                description = "仰望星空的少年",
            ),
        ),
        outlines = listOf(
            BookOutline(
                bookId = 0,
                chapterOrder = 1,
                title = "银河车站",
                summary = "列车驶向星河彼端",
            ),
        ),
        locations = listOf(
            BookLocation(
                bookId = 0,
                name = "天鹅座车站",
                locationType = "虚构地标",
                significance = "告别与重逢",
            ),
        ),
        mindprint = BookMindprint(
            bookId = 0,
            depthScore = 9.9,
            artistryScore = 9.6,
            emotionScore = 9.8,
            logicScore = 8.5,
            difficultyScore = 6.0,
            healingScore = 9.5,
            updatedAt = "2026-10-03 20:00:00",
        ),
        audioTracks = listOf(
            AudioTrackItem(
                bookId = 0,
                trackOrder = 1,
                title = "星めぐりの歌",
                fileUri = "content://media/audio/1",
                durationMs = 215000L,
            ),
        ),
    )

    @Test
    fun legacyBackupWithoutOptionalFieldsLeavesRatingEmpty() {
        val legacy = """{"works":[{"title":"旧备份"}]}"""
        val work = BackupHelper.parseJsonBackup(legacy).first.single()
        assertEquals(null, work.book.rating)
        assertTrue(work.audioTracks.isEmpty())
    }

    @Test
    fun restoreReassignsAllChildrenWhenOldIdIsOccupied() {
        val work = sampleWork()
        val occupied = BookDao.insertBook(db, work.book.copy(title = "本机作品"))
        val json = BackupHelper.generateJsonBackup(listOf(work.copy(book = work.book.copy(id = occupied))))
        NoteDao.importFullBackup(db, BackupHelper.parseJsonBackup(json).first)
        val restored = BookDao.getBooks(db).single { it.title == work.book.title }
        assertTrue(restored.id != occupied)
        listOf(TABLE_NOTES, TABLE_READING_SESSIONS, TABLE_BOOK_CHARACTERS, TABLE_BOOK_OUTLINES,
            TABLE_BOOK_LOCATIONS, TABLE_BOOK_MINDPRINTS, TABLE_AUDIO_TRACKS).forEach { table ->
            db.rawQuery("SELECT $COLUMN_BOOK_ID FROM $table", null).use {
                assertEquals(table, 1, it.count)
                assertTrue(it.moveToFirst())
                assertEquals(table, restored.id, it.getLong(0))
            }
        }
    }

    private fun tableCount(table: String): Int =
        db.rawQuery("SELECT COUNT(*) FROM $table", null).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }

    @Test
    fun fullBackupRoundTripPreservesFieldsAndSixDimMindprint() {
        val json = BackupHelper.generateJsonBackup(listOf(sampleWork()))
        val parsed = BackupHelper.parseJsonBackup(json).first
        assertEquals(1, parsed.size)

        val (importedWorks, importedNotes) = NoteDao.importFullBackup(db, parsed)
        assertEquals(1, importedWorks)
        assertEquals(1, importedNotes)

        val books = BookDao.getBooks(db)
        assertEquals(1, books.size)
        val restored = books.first()
        assertEquals("银河铁道之夜", restored.title)
        assertEquals("宫泽贤治", restored.author)
        assertEquals(BookStatus.FINISHED, restored.status)
        assertEquals(9.4, restored.rating ?: 0.0, 0.0001)
        assertEquals(listOf("童话", "哲学"), restored.tags)

        val mp = MindprintDao.getMindprint(db, restored.id)
        assertNotNull(mp)
        assertEquals(9.9, mp!!.depthScore, 0.0001)
        assertEquals(9.6, mp.artistryScore, 0.0001)
        assertEquals(9.8, mp.emotionScore, 0.0001)
        assertEquals(8.5, mp.logicScore, 0.0001)
        assertEquals(6.0, mp.difficultyScore, 0.0001)
        assertEquals(9.5, mp.healingScore, 0.0001)

        assertEquals(1, tableCount(TABLE_NOTES))
        assertEquals(1, tableCount(TABLE_READING_SESSIONS))
        assertEquals(1, tableCount(TABLE_BOOK_CHARACTERS))
        assertEquals(1, tableCount(TABLE_BOOK_OUTLINES))
        assertEquals(1, tableCount(TABLE_BOOK_LOCATIONS))
        assertEquals(1, tableCount(TABLE_AUDIO_TRACKS))
    }

    @Test
    fun importingSameBackupTwiceIsIdempotent() {
        val parsed = BackupHelper.parseJsonBackup(BackupHelper.generateJsonBackup(listOf(sampleWork()))).first
        val first = NoteDao.importFullBackup(db, parsed)
        val second = NoteDao.importFullBackup(db, parsed)

        assertEquals(Pair(1, 1), first)
        assertEquals(Pair(0, 0), second)
        assertEquals(1, tableCount(TABLE_BOOKS))
        assertEquals(1, tableCount(TABLE_NOTES))
        assertEquals(1, tableCount(TABLE_READING_SESSIONS))
        assertEquals(1, tableCount(TABLE_BOOK_CHARACTERS))
        assertEquals(1, tableCount(TABLE_BOOK_OUTLINES))
        assertEquals(1, tableCount(TABLE_BOOK_LOCATIONS))
        assertEquals(1, tableCount(TABLE_AUDIO_TRACKS))
    }

    @Test
    fun olderBackupDoesNotOverwriteNewerLocalMindprint() {
        val parsed = BackupHelper.parseJsonBackup(BackupHelper.generateJsonBackup(listOf(sampleWork()))).first
        NoteDao.importFullBackup(db, parsed)
        val bookId = BookDao.getBooks(db).first().id

        // 本地写入较新的心智评分（2026-12-01）
        val newerLocal = BookMindprint(
            bookId = bookId,
            depthScore = 7.2,
            artistryScore = 7.3,
            emotionScore = 7.4,
            logicScore = 7.5,
            difficultyScore = 4.0,
            healingScore = 8.9,
            updatedAt = "2026-12-01 12:00:00",
        )
        MindprintDao.saveMindprint(db, newerLocal, preserveUpdatedAt = true)

        // 再次导入较旧的 2026-10-03 备份，不得抹掉本地较新的六维评分
        NoteDao.importFullBackup(db, parsed)
        val afterOlder = MindprintDao.getMindprint(db, bookId)!!
        assertEquals(7.2, afterOlder.depthScore, 0.0001)
        assertEquals(8.9, afterOlder.healingScore, 0.0001)
        assertEquals("2026-12-01 12:00:00", afterOlder.updatedAt)

        // 导入更新的 2026-12-25 备份，应当正确更新
        val newerIncoming = sampleWork().copy(
            mindprint = sampleWork().mindprint!!.copy(
                depthScore = 9.1,
                updatedAt = "2026-12-25 12:00:00",
            ),
        )
        NoteDao.importFullBackup(db, listOf(newerIncoming))
        val afterNewer = MindprintDao.getMindprint(db, bookId)!!
        assertEquals(9.1, afterNewer.depthScore, 0.0001)
    }

    @Test
    fun emptyChildListsProduceZeroBlankRows() {
        val minimal = BackupHelper.WorkBackup(
            book = Book(
                title = "无子项作品",
                author = "佚名",
                status = BookStatus.WISHLIST,
                mediaType = MediaType.BOOK,
            ),
            notes = emptyList(),
        )
        val parsed = BackupHelper.parseJsonBackup(BackupHelper.generateJsonBackup(listOf(minimal))).first
        val (importedWorks, importedNotes) = NoteDao.importFullBackup(db, parsed)

        assertEquals(1, importedWorks)
        assertEquals(0, importedNotes)
        assertEquals(1, tableCount(TABLE_BOOKS))
        assertTrue(tableCount(TABLE_NOTES) == 0)
        assertTrue(tableCount(TABLE_READING_SESSIONS) == 0)
        assertTrue(tableCount(TABLE_BOOK_CHARACTERS) == 0)
        assertTrue(tableCount(TABLE_BOOK_OUTLINES) == 0)
        assertTrue(tableCount(TABLE_BOOK_LOCATIONS) == 0)
        assertTrue(tableCount(TABLE_BOOK_MINDPRINTS) == 0)
        assertTrue(tableCount(TABLE_AUDIO_TRACKS) == 0)
    }
}
