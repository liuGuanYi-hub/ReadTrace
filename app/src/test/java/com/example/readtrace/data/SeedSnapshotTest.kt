package com.example.readtrace.data

import android.app.Application
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.example.readtrace.data.migrator.DatabaseMigrator
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * B1：预置播种的「入库结果快照」。
 *
 * 用途：把预置数据从 Kotlin 字面量搬到 assets JSON 之前/之后各跑一次，
 * 逐表比对 CSV，证明搬运没有改变任何入库结果。
 *
 * 用法：
 * ```
 * ./gradlew :app:testDebugUnitTest --tests "*SeedSnapshotTest*"
 * mv app/build/seed-snapshot app/build/seed-snapshot-before     # 改造前先存一份
 * # ...改代码...
 * ./gradlew :app:testDebugUnitTest --tests "*SeedSnapshotTest*"
 * diff -r app/build/seed-snapshot-before app/build/seed-snapshot
 * ```
 *
 * 两处刻意的确定性处理：
 * 1. **把 seed 版本预置为 18**：首装分支（`previousSeedVersion == 0`）会用
 *    `abs(random()) % 11` 给无心智档案的作品散布评分，每次运行都不同，
 *    无法逐字比对。18 != DATABASE_VERSION(19) 仍会走完整播种，只是跳过随机评分那一步。
 * 2. **时间列归一化**：created_at / updated_at 等取的是 `now()`，一律替换成占位符。
 *
 * 注意：`PresetSeedManager.seedChecked` 是 JVM 级静态标记，同一进程只会播种一次；
 * 本测试是唯一调用点，单独跑没问题，不要和别的播种测试混在一个 JVM 里。
 *
 * ⚠️ **已知盲区（2026-11-19 实测）**：本工程 Robolectric 读不到 assets——
 * `context.assets.open("rich_content_anime.json")` 与新增的 `seed_finished_books.json`
 * 均抛 `FileNotFoundException`（ShadowArscAssetManager10），尽管文件确实在
 * `apk-for-local-test.ap_` 与 `build/intermediates/assets/debug/mergeDebugAssets` 里。
 * 因此本快照**不覆盖**依赖 assets 的那部分播种：
 * - `populatePresetRichContent`（rich_content_*.json → 角色/语录/大纲）
 * - `ensureFinishedReadBooks`（seed_finished_books.json → 雪国/春雪 落为已读）
 * 这两块请以真机首装验证（见 docs 优化执行清单 §12），不要只看快照 diff。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SeedSnapshotTest {

    private val tables = listOf(
        "books",
        "notes",
        "reading_sessions",
        "book_characters",
        "book_outlines",
        "book_locations",
        "book_mindprints",
        "audio_tracks",
        "curator_favorites",
    )

    @Test
    fun dumpSeedSnapshot() {
        val context: Context = RuntimeEnvironment.getApplication()

        // 固定为 18：不等于 DATABASE_VERSION(19) 所以会完整播种，又不触发随机评分分支
        context.getSharedPreferences(DatabaseSchema.SEED_PREF, Context.MODE_PRIVATE)
            .edit()
            .putInt(DatabaseSchema.KEY_SEED_VERSION, 18)
            .commit()

        val db = SQLiteDatabase.create(null)
        var failure: Throwable? = null
        try {
            PresetSeedManager.resetSeedCheckForTest()
            DatabaseMigrator.onCreate(db)
            PresetSeedManager.runPresetSeedsOnce(context, db) {}
        } catch (t: Throwable) {
            failure = t
        }

        val outDir = File("build/seed-snapshot").apply { if (!exists()) mkdirs() }
        tables.forEach { dumpTable(db, it, outDir) }

        val countsMap = tables.associateWith { countOf(db, it) }
        val counts = countsMap.entries.joinToString("\n") { "${it.key}=${it.value}" }
        File(outDir, "_counts.txt").writeText(counts + "\n", Charsets.UTF_8)

        db.close()

        failure?.let { throw AssertionError("播种过程抛出异常，快照不可信：${it.message}", it) }

        assertTrue(
            "books 表为空，播种没有生效，快照无意义。counts:\n$counts",
            (countsMap["books"] ?: 0) > 0,
        )
    }

    private fun countOf(db: SQLiteDatabase, table: String): Int =
        runCatching {
            db.rawQuery("SELECT COUNT(*) FROM $table", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        }.getOrDefault(0)

    private fun dumpTable(db: SQLiteDatabase, table: String, dir: File) {
        val columns = mutableListOf<String>()
        db.rawQuery("PRAGMA table_info($table)", null).use { c ->
            while (c.moveToNext()) columns.add(c.getString(1))
        }
        if (columns.isEmpty()) {
            File(dir, "$table.csv").writeText("# table missing\n", Charsets.UTF_8)
            return
        }

        val orderBy = if (columns.contains("id")) "id" else "rowid"
        val sb = StringBuilder()
        sb.append(columns.joinToString(",")).append('\n')

        db.rawQuery("SELECT * FROM $table ORDER BY $orderBy", null).use { c ->
            while (c.moveToNext()) {
                sb.append(
                    columns.indices.joinToString(",") { i -> escape(normalize(cellText(c, i))) },
                ).append('\n')
            }
        }
        File(dir, "$table.csv").writeText(sb.toString(), Charsets.UTF_8)
    }

    private fun cellText(c: Cursor, i: Int): String {
        if (c.isNull(i)) return "\u0000NULL"
        return when (c.getType(i)) {
            Cursor.FIELD_TYPE_BLOB -> c.getBlob(i).joinToString("") { "%02x".format(it) }
            Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i).toString()
            Cursor.FIELD_TYPE_INTEGER -> c.getLong(i).toString()
            else -> c.getString(i) ?: ""
        }
    }

    /** 时间与日期列取的是 now()，逐运行不同，统一替换成占位符 */
    private fun normalize(s: String): String =
        s.replace(DateTimeRegex, "__TS__").replace(DateOnlyRegex, "__DATE__")

    private fun escape(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + s.replace("\"", "\"\"") + "\""
        } else {
            s
        }

    private companion object {
        val DateTimeRegex = Regex("""\d{4}-\d{2}-\d{2}[ T]\d{2}:\d{2}:\d{2}(\.\d+)?(Z|[+-]\d{2}:?\d{2})?""")
        val DateOnlyRegex = Regex("""\d{4}-\d{2}-\d{2}""")
    }
}
