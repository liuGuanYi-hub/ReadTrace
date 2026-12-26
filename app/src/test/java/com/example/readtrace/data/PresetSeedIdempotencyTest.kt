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
 * 不得覆盖用户手动改过的评分，且 seed 版本保持在 DATABASE_VERSION。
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
