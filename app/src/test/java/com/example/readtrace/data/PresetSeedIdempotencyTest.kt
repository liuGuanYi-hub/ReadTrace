package com.example.readtrace.data

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.example.readtrace.data.migrator.DatabaseMigrator
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 预置播种幂等性回归测试：
 * 连续两次执行 runPresetSeedsOnce（含重置内存标记模拟冷启动）不得新增重复作品、
 * 不得覆盖用户手动改过的评分，且 seed 版本保持在 SEED_DATA_VERSION。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PresetSeedIdempotencyTest {

    private lateinit var context: Context
    private lateinit var db: SQLiteDatabase

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(DatabaseSchema.SEED_PREF, Context.MODE_PRIVATE)
            .edit()
            .putInt(DatabaseSchema.KEY_SEED_VERSION, 18)
            .commit()
        db = SQLiteDatabase.create(null)
        DatabaseMigrator.onCreate(db)
        PresetSeedManager.resetSeedCheckForTest()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun snapshot(table: String) =
        db.rawQuery("SELECT * FROM $table ORDER BY $COLUMN_ID", null).use { c ->
            buildMap {
                while (c.moveToNext()) {
                    put(c.getLong(c.getColumnIndexOrThrow(COLUMN_ID)), c.columnNames.associateWith {
                        c.getString(c.getColumnIndexOrThrow(it))
                    })
                }
            }
        }

    private fun verifyExistingRecords(version: Int) {
        val music = PresetSeedCatalog.musicList.first()
        val examples = listOf(
            music.title to "music",
            PresetSeedCatalog.gameList.first().title to "game",
            PresetSeedCatalog.movieList.first().title to "movie",
            music.title to "book",
            "雪国" to "book",
            "春雪" to "book",
            "个人录音" to "music",
        )
        examples.forEachIndexed { index, (title, media) ->
            val id = db.insertOrThrow(TABLE_BOOKS, null, ContentValues().apply {
                put(COLUMN_TITLE, title)
                put(COLUMN_AUTHOR, "同名其他作者$index")
                put(COLUMN_MEDIA_TYPE, media)
                put(COLUMN_STATUS, "wishlist")
                put(COLUMN_START_DATE, "2020-02-02")
                put(COLUMN_TAGS, "个人标签")
                put(COLUMN_REVIEW, "个人长评$index")
                put(COLUMN_SHORT_COMMENT, "个人短评$index")
                put(COLUMN_RATING, listOf(null, 5.5, 6.0, 7.3)[index % 4])
                put(COLUMN_IS_DELETED, if (title == "春雪") 1 else 0)
                put(COLUMN_CREATED_AT, "2020-01-01 00:00:00")
                put(COLUMN_UPDATED_AT, "2020-02-02 00:00:00")
            })
            if (media == "music") db.insertOrThrow(TABLE_AUDIO_TRACKS, null, ContentValues().apply {
                put(COLUMN_AUDIO_BOOK_ID, id)
                put(COLUMN_AUDIO_TITLE, title)
                put(COLUMN_AUDIO_URI, "content://test/$id")
            })
        }
        val before = snapshot(TABLE_BOOKS)
        val tracks = snapshot(TABLE_AUDIO_TRACKS)
        val prefs = context.getSharedPreferences(DatabaseSchema.SEED_PREF, Context.MODE_PRIVATE)
        prefs.edit().putInt(DatabaseSchema.KEY_SEED_VERSION, version).commit()
        PresetSeedManager.runPresetSeedsOnce(context, db) {}
        assertEquals(PresetSeedManager.SEED_DATA_VERSION, prefs.getInt(DatabaseSchema.KEY_SEED_VERSION, -1))
        val after = snapshot(TABLE_BOOKS)
        before.forEach { (id, row) -> assertEquals("version=$version id=$id", row, after[id]) }
        assertEquals(tracks, snapshot(TABLE_AUDIO_TRACKS))
        assertEquals(1, after.values.count { it[COLUMN_TITLE] == "春雪" })
    }

    @Test fun v14ProtectsPersonalRecords() = verifyExistingRecords(14)
    @Test fun previousVersionProtectsPersonalRecords() = verifyExistingRecords(PresetSeedManager.SEED_DATA_VERSION - 1)
    @Test fun currentVersionProtectsPersonalRecords() = verifyExistingRecords(PresetSeedManager.SEED_DATA_VERSION)
    @Test fun lostPreferencesProtectPersonalRecords() = verifyExistingRecords(0)

    @Test
    fun emptiedLibraryStaysEmptyOnUpgrade() {
        db.execSQL("INSERT INTO $TABLE_BOOKS ($COLUMN_TITLE, $COLUMN_CREATED_AT, $COLUMN_UPDATED_AT) VALUES ('测试', '2020', '2020')")
        db.delete(TABLE_BOOKS, null, null)
        PresetSeedManager.runPresetSeedsOnce(context, db) {}
        assertEquals(0, countBooks())
    }

    @Test
    fun schemaUpgradePreservesDeletedFinishedTitleAndManualMusic() {
        db.execSQL("INSERT INTO $TABLE_BOOKS ($COLUMN_TITLE, $COLUMN_IS_DELETED, $COLUMN_CREATED_AT, $COLUMN_UPDATED_AT) VALUES ('春雪', 1, '2020', '2020')")
        db.execSQL("INSERT INTO $TABLE_BOOKS ($COLUMN_TITLE, $COLUMN_MEDIA_TYPE, $COLUMN_CREATED_AT, $COLUMN_UPDATED_AT) VALUES ('TAIKUTSU (退屈)', 'music', '2020', '2020')")
        val before = snapshot(TABLE_BOOKS)
        DatabaseMigrator.onUpgrade(db, 12, 19, context)
        assertEquals(before, snapshot(TABLE_BOOKS))
    }

    @Test
    fun freshLibraryKeepsUnratedTitlesUnrated() {
        context.getSharedPreferences(DatabaseSchema.SEED_PREF, Context.MODE_PRIVATE)
            .edit().remove(DatabaseSchema.KEY_SEED_VERSION).commit()
        PresetSeedManager.runPresetSeedsOnce(context, db) {}
        val unrated = PresetSeedCatalog.animeList.first { it.rating == null }
        val row = snapshot(TABLE_BOOKS).values.single { it[COLUMN_TITLE] == unrated.title }
        assertEquals(null, row[COLUMN_RATING])
    }

    @Test
    fun freshLibraryKeepsOriginalRatingsIncludingLowScoresAndMindprints() {
        context.getSharedPreferences(DatabaseSchema.SEED_PREF, Context.MODE_PRIVATE)
            .edit().remove(DatabaseSchema.KEY_SEED_VERSION).commit()
        PresetSeedManager.runPresetSeedsOnce(context, db) {}
        val rows = snapshot(TABLE_BOOKS).values.associateBy { it[COLUMN_TITLE] }
        val expected = listOf(
            PresetSeedCatalog.gameList.first { (it.rating ?: 10.0) < 7 }.let { it.title to it.rating },
            PresetSeedCatalog.movieList.first().let { it.title to it.rating },
            PresetSeedCatalog.musicList.first().let { it.title to it.rating },
            PresetSeedCatalog.animeList.first().let { it.title to it.rating },
            "小王子" to 5.0,
        )
        expected.forEach { (title, rating) ->
            assertEquals(title, rating, rows.getValue(title)[COLUMN_RATING]?.toDouble())
        }
    }

    private fun countBooks(): Int =
        db.rawQuery("SELECT COUNT(*) FROM $TABLE_BOOKS", null).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }

    @Test
    fun runningPresetSeedsTwiceDoesNotDuplicateOrOverwriteUserRating() {
        PresetSeedManager.runPresetSeedsOnce(context, db) {}
        val countAfterFirst = countBooks()
        assertTrue("首轮播种应写入预置作品", countAfterFirst > 0)

        // 模拟用户手动修改其中一本作品的评分
        val firstBookId = db.rawQuery(
            "SELECT $COLUMN_ID FROM $TABLE_BOOKS ORDER BY $COLUMN_ID LIMIT 1",
            null,
        ).use {
            assertTrue(it.moveToFirst())
            it.getLong(0)
        }
        val customRating = 6.3
        db.update(
            TABLE_BOOKS,
            ContentValues().apply { put(COLUMN_RATING, customRating) },
            "$COLUMN_ID = ?",
            arrayOf(firstBookId.toString()),
        )

        // 重置内存守卫，模拟进程重启后再次调用
        PresetSeedManager.resetSeedCheckForTest()
        PresetSeedManager.runPresetSeedsOnce(context, db) {}

        assertEquals("二次播种不得新增重复作品", countAfterFirst, countBooks())
        val ratingAfterSecond = db.rawQuery(
            "SELECT $COLUMN_RATING FROM $TABLE_BOOKS WHERE $COLUMN_ID = ?",
            arrayOf(firstBookId.toString()),
        ).use {
            assertTrue(it.moveToFirst())
            it.getDouble(0)
        }
        assertEquals("二次播种不得覆盖用户自改评分", customRating, ratingAfterSecond, 0.0001)

        val savedSeedVersion = context
            .getSharedPreferences(DatabaseSchema.SEED_PREF, Context.MODE_PRIVATE)
            .getInt(DatabaseSchema.KEY_SEED_VERSION, 0)
        assertEquals(PresetSeedManager.SEED_DATA_VERSION, savedSeedVersion)
    }

    @Test
    fun getBooksForListAndGetFirstBookFilterInSqlWithoutLongText() {
        val cv = ContentValues().apply {
            put(COLUMN_TITLE, "测试游戏")
            put(COLUMN_MEDIA_TYPE, "game")
            put(COLUMN_STATUS, "finished")
            put(COLUMN_DESCRIPTION, "很长的简介内容".repeat(200))
            put(COLUMN_REVIEW, "很长的评论内容".repeat(200))
            put(COLUMN_CREATED_AT, "2026-12-01 00:00:00")
            put(COLUMN_UPDATED_AT, "2026-12-01 00:00:00")
        }
        db.insert(TABLE_BOOKS, null, cv)

        val games = BookDao.getBooksForList(db, mediaType = com.example.readtrace.model.MediaType.GAME)
        assertEquals(1, games.size)
        assertEquals("测试游戏", games.first().title)
        assertEquals(null, games.first().review)
        assertEquals(null, games.first().description)

        val firstGame = BookDao.getFirstBook(db, mediaType = com.example.readtrace.model.MediaType.GAME)
        assertEquals("测试游戏", firstGame?.title)
        assertEquals(null, BookDao.getFirstBook(db, mediaType = com.example.readtrace.model.MediaType.MUSIC))
    }
}
