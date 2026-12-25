package com.example.readtrace.data

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.example.readtrace.data.migrator.DatabaseMigrator
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PresetCoverFixesTest {

    private lateinit var context: Context
    private lateinit var db: SQLiteDatabase

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(DatabaseSchema.SEED_PREF, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        db = SQLiteDatabase.create(null)
        DatabaseMigrator.onCreate(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun insertBook(title: String, mediaType: String, coverUrl: String): Long {
        val cv = ContentValues().apply {
            put(COLUMN_TITLE, title)
            put(COLUMN_MEDIA_TYPE, mediaType)
            put(COLUMN_COVER_URL, coverUrl)
            put(COLUMN_CREATED_AT, "2026-01-01 00:00:00")
            put(COLUMN_UPDATED_AT, "2026-01-01 00:00:00")
        }
        return db.insert(TABLE_BOOKS, null, cv)
    }

    private fun coverOf(id: Long): String =
        db.rawQuery("SELECT $COLUMN_COVER_URL FROM $TABLE_BOOKS WHERE $COLUMN_ID = ?", arrayOf(id.toString())).use {
            if (it.moveToFirst()) it.getString(0) else ""
        }

    @Test
    fun `applyPresetCoverFixesOnce replaces wrong preset covers without touching user custom covers`() {
        val atriId = insertBook("ATRI -My Dear Moments-", "game", "covers/steam_1290260_library_600x900.jpg")
        val metaphorId = insertBook("暗喻幻想：ReFantazio", "game", "covers/steam_2670770_library_600x900.jpg")
        val crimeId = insertBook("罪与罚", "book", "covers/bgm_477180_I9dd9.jpg")
        val fh4Id = insertBook("极限竞速：地平线 4", "game", "covers/bgm_471932_uHoWl.jpg")
        val nezhaId = insertBook("哪吒之魔童闹海", "movie", "covers/bgm_537858_yQh8W.jpg")
        val customFireworkId = insertBook("烟火", "game", "/storage/emulated/0/user_custom_firework.jpg")
        val humanChairId = insertBook("人间椅子", "book", "covers/bgm_612863_HxOOQ.jpg")

        var notified = 0
        val updated = PresetSeedManager.applyPresetCoverFixesOnce(context, db) { notified++ }

        assertEquals(5, updated)
        assertEquals(1, notified)
        assertEquals("covers/steam_1230140_library_600x900.jpg", coverOf(atriId))
        assertEquals("covers/steam_2679460_library_600x900.jpg", coverOf(metaphorId))
        assertEquals("covers/ol_15183762.jpg", coverOf(crimeId))
        assertEquals("covers/steam_1293830_library_600x900.jpg", coverOf(fh4Id))
        assertEquals("covers/bgm_383308_COQIc.jpg", coverOf(nezhaId))
        assertEquals("/storage/emulated/0/user_custom_firework.jpg", coverOf(customFireworkId))
        assertEquals("covers/bgm_612863_HxOOQ.jpg", coverOf(humanChairId))

        val prefs = context.getSharedPreferences(DatabaseSchema.SEED_PREF, Context.MODE_PRIVATE)
        assertEquals(PresetSeedManager.COVER_FIX_VERSION, prefs.getInt(DatabaseSchema.KEY_COVER_FIX_VERSION, 0))
    }

    @Test
    fun `applyPresetCoverFixesOnce is idempotent once version marker is saved`() {
        val atriId = insertBook("ATRI -My Dear Moments-", "game", "covers/steam_1290260_library_600x900.jpg")
        assertEquals(1, PresetSeedManager.applyPresetCoverFixesOnce(context, db))

        // 模拟后续用户手动改回任意值，二次调用因版本已记录不应再次覆盖
        val cv = ContentValues().apply { put(COLUMN_COVER_URL, "covers/steam_1290260_library_600x900.jpg") }
        db.update(TABLE_BOOKS, cv, "$COLUMN_ID = ?", arrayOf(atriId.toString()))

        assertEquals(0, PresetSeedManager.applyPresetCoverFixesOnce(context, db))
        assertEquals("covers/steam_1290260_library_600x900.jpg", coverOf(atriId))
    }
}
