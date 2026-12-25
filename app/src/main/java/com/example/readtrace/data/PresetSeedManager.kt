package com.example.readtrace.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
import com.example.readtrace.util.CoverImageHelper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 预置播种与数据修复管理器（P40 Phase 4 阶段 2 自 BookDatabaseHelper 抽出）。
 * 只搬代码不改行为：播种调用线程、事务结构、幂等语义一律原样保留。
 */
object PresetSeedManager {

    private const val SEED_PREF = DatabaseSchema.SEED_PREF
    private const val KEY_SEED_VERSION = DatabaseSchema.KEY_SEED_VERSION
    private const val KEY_COVER_FIX_VERSION = DatabaseSchema.KEY_COVER_FIX_VERSION
    private const val DATABASE_NAME = BookDatabaseHelper.DATABASE_NAME
    private const val DATABASE_VERSION = BookDatabaseHelper.DATABASE_VERSION

    /** 独立于 DATABASE_VERSION 的一次性预置封面修正版本号（升此值不会触发整库重播种） */
    internal const val COVER_FIX_VERSION = 1

    /**
     * 预置错配/版本偏差封面的精确替换表：Triple(标题, 旧错封面键, 新正品封面键)。
     * SQL 严格以 `title = ? AND cover_url = ?` 限定，确保绝不覆盖用户手动更换过的封面。
     */
    private val PRESET_COVER_REPLACEMENTS: List<Triple<String, String, String>> = listOf(
        // A. Steam 严重错配（含 ATRI -My Dear Moments-）
        Triple("ATRI -My Dear Moments-", "covers/steam_1290260_library_600x900.jpg", "covers/steam_1230140_library_600x900.jpg"),
        Triple("暗喻幻想：ReFantazio", "covers/steam_2670770_library_600x900.jpg", "covers/steam_2679460_library_600x900.jpg"),
        Triple("To the Moon《去月球》", "covers/steam_206420_library_600x900.jpg", "covers/steam_206440_library_600x900.jpg"),
        Triple("A Bird Story", "covers/steam_265610_library_600x900.jpg", "covers/steam_327410_library_600x900.jpg"),
        Triple("Lakeview Cabin Collection", "covers/steam_356570_library_600x900.jpg", "covers/bgm_283598_373D3.jpg"),
        Triple("白色情人节：恐怖学校", "covers/steam_387240_library_600x900.jpg", "covers/steam_466130_library_600x900.jpg"),
        Triple("雅皮士精神", "covers/steam_485610_library_600x900.jpg", "covers/steam_597760_library_600x900.jpg"),
        Triple("莱莎的炼金工房 ～常暗女王与秘密藏身处～", "covers/steam_1152620_library_600x900.jpg", "covers/steam_1121560_library_600x900.jpg"),
        Triple("港诡实录", "covers/steam_1256760_library_600x900.jpg", "covers/steam_1178490_library_600x900.jpg"),
        Triple("烟火", "covers/steam_1509960_library_600x900.jpg", "covers/steam_1288310_library_600x900.jpg"),
        Triple("《战地风云 5》", "covers/steam_1238840_library_600x900.jpg", "covers/steam_1238810_library_600x900.jpg"),
        Triple("Kingdom Rush Frontiers", "covers/steam_246580_library_600x900.jpg", "covers/steam_458710_library_600x900.jpg"),
        // B. Bangumi 严重错配（注：《人间椅子》本地 WebP 实为正品，予以保留）
        Triple("罪与罚", "covers/bgm_477180_I9dd9.jpg", "covers/ol_15183762.jpg"),
        Triple("路人女主的养成方法 2", "covers/bgm_412144_39HJH.jpg", "covers/bgm_132734.webp"),
        // C. 版本 / DLC / 纪录片偏差
        Triple("极限竞速：地平线 4", "covers/bgm_471932_uHoWl.jpg", "covers/steam_1293830_library_600x900.jpg"),
        Triple("哪吒之魔童闹海", "covers/bgm_537858_yQh8W.jpg", "covers/bgm_383308_COQIc.jpg"),
        Triple("使命召唤®", "covers/steam_393080_header.jpg", "covers/steam_2000950_library_600x900.jpg"),
        Triple("某科学的超电磁炮", "covers/bgm_98371_zdWKw.jpg", "covers/bgm_2585_pn2eP.jpg"),
        Triple("灵能百分百", "covers/bgm_228109_wb3bL.jpg", "covers/bgm_158316.webp"),
        Triple("路人女主的养成方法", "covers/bgm_231497_tZxtU.jpg", "covers/bgm_100403.webp"),
        Triple("紫罗兰永恒花园", "covers/bgm_280837_L6VeG.jpg", "covers/bgm_183878_Fef1o.jpg"),
        Triple("来自深渊", "covers/bgm_230914_fJJ0J.jpg", "covers/bgm_203526_q2P6P.jpg"),
        // D. 精选书架可能已导入的老库错配封面
        Triple("天元突破 红莲螺岩", "covers/bgm_6048_MJqSM.jpg", "covers/bgm_770_EvrMq.jpg"),
        Triple("钢之炼金术师 FA", "covers/bgm_1424_q8FMQ.jpg", "covers/bgm_1428_xwkMI.jpg"),
        Triple("CLANNAD 第二季", "covers/bgm_1851_ZFEg7.jpg", "covers/bgm_876_dCfrd.jpg"),
        Triple("星际牛仔", "covers/bgm_259_7C5D9.jpg", "covers/bgm_253_jJJj9.jpg"),
        Triple("新世纪福音战士 (EVA)", "covers/bgm_259_7C5D9.jpg", "covers/bgm_265_Z5Uou.jpg"),
        Triple("命运石之门", "covers/bgm_4330_czWc0.jpg", "covers/bgm_10380_YwP4R.jpg"),
        Triple("爱在黎明破晓前", "https://img1.doubanio.com/view/photo/s_ratio_poster/public/p1505392928.jpg", "https://img1.doubanio.com/view/photo/s_ratio_poster/public/p2555762374.jpg"),
        Triple("被嫌弃的松子的一生", "https://img1.doubanio.com/view/photo/s_ratio_poster/public/p453788577.jpg", "covers/bgm_89170_WB7eA.jpg"),
        Triple("死亡诗社", "https://img2.doubanio.com/view/photo/s_ratio_poster/public/p1910824951.jpg", "https://img3.doubanio.com/view/photo/s_ratio_poster/public/p2575465690.jpg"),
        Triple("爱在日落黄昏时", "https://img2.doubanio.com/view/photo/s_ratio_poster/public/p1910902213.jpg", "https://img3.doubanio.com/view/photo/s_ratio_poster/public/p1910924221.jpg"),
        Triple("局外人", "https://img1.doubanio.com/view/subject/s/public/s4367104.jpg", "covers/bgm_136481_i538r.jpg"),
        Triple("乡土中国", "https://img1.doubanio.com/view/subject/s/public/s4367104.jpg", "covers/ol_15698632.jpg"),
        Triple("万历十五年", "https://img9.doubanio.com/view/subject/s/public/s1070222.jpg", "covers/ol_159403.jpg"),
        Triple("悉达多", "https://img9.doubanio.com/view/subject/s/public/s29053580.jpg", "covers/ol_6562535.jpg"),
    )

    /** 外置的「已读完」预置书目（B2） */
    private const val FINISHED_PRESETS_ASSET = "seed_finished_books.json"

    private var seedChecked = false
    private val seedLock = Any()

    internal fun resetSeedCheckForTest() {
        synchronized(seedLock) {
            seedChecked = false
        }
    }

    private fun currentTimestamp(): String = BookDatabaseHelper.currentTimestamp()

    /** 将当前数据库文件复制为 readtrace.db.bak_v{version} 快照（已存在则跳过，失败不阻塞开库） */
    internal fun backupDatabaseFile(context: Context, version: Int, db: SQLiteDatabase) {
        runCatching {
            val dbFile = context.getDatabasePath(DATABASE_NAME)
            if (!dbFile.exists()) return
            // WAL 模式下先做全量检查点，把 -wal 中已提交事务合入主文件，保证快照完整
            runCatching { db.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { it.moveToFirst() } }
            val bak = File(dbFile.parentFile, "$DATABASE_NAME.bak_v$version")
            if (!bak.exists()) dbFile.copyTo(bak, overwrite = false)
        }
    }

    internal fun patchCorruptedPresetCovers(db: SQLiteDatabase) {
        runCatching {
            val cvZootopia = ContentValues().apply {
                put(COLUMN_COVER_URL, "covers/douban_p2614500649.jpg")
            }
            db.update(
                TABLE_BOOKS,
                cvZootopia,
                "$COLUMN_TITLE = ? AND ($COLUMN_COVER_URL LIKE '%460021%' OR $COLUMN_COVER_URL LIKE '%Dungeons%' OR $COLUMN_COVER_URL IS NULL OR $COLUMN_COVER_URL = '')",
                arrayOf("疯狂动物城"),
            )

            val cvKungfu = ContentValues().apply {
                put(COLUMN_COVER_URL, "covers/douban_p2219011938.jpg")
            }
            db.update(
                TABLE_BOOKS,
                cvKungfu,
                "$COLUMN_TITLE = ? AND ($COLUMN_COVER_URL LIKE '%251853%' OR $COLUMN_COVER_URL LIKE '%速递%' OR $COLUMN_COVER_URL IS NULL OR $COLUMN_COVER_URL = '')",
                arrayOf("功夫"),
            )
        }
    }

    /**
     * 预设播种守卫：同一进程只执行一次，并以数据库版本号为持久化标记。
     * helper 为 private constructor + 双检锁的进程级真单例（全工程仅 getInstance 一处构造），
     * 但 onOpen 在每次开库（包括进程内首次）都会触发，
     * 若不守卫，每次开库都会在当前线程重放 200+ 条幂等检查，造成高频卡顿/ANR。
     * 已播种的库每次开库只做一次轻量偏好读取即返回；数据库版本升级时重新播种一次。
     * 重播种路径整体包一个事务提交（数百次独立写入由数百次 fsync 合并为 1 次），
     * 内部 migrateCoversToLanKeys / populatePresetRichContent 的既有事务表现为受支持的嵌套事务。
     */
    internal fun runPresetSeedsOnce(context: Context, db: SQLiteDatabase, onBooksChanged: () -> Unit) {
        if (seedChecked) return
        synchronized(seedLock) {
            if (seedChecked) return
            val prefs = context.applicationContext.getSharedPreferences(SEED_PREF, Context.MODE_PRIVATE)
            val previousSeedVersion = prefs.getInt(KEY_SEED_VERSION, 0)
            if (previousSeedVersion != DATABASE_VERSION) {
                db.beginTransaction()
                try {
                    populatePresetBookRichData(db)
                    seedUserAnimeList(db)
                    seedUserMovieList(db)
                    seedUserGameList(db)
                    seedUserMusicList(db)
                    populatePresetRichContent(context, db, onBooksChanged)
                    seedCuratedBookCovers(db)
                    // 上一步把所有预置书按 wishlist 落库，这里把用户已读完的那几本推进为已读
                    ensureFinishedReadBooks(db, context)
                    migrateCoversToLanKeys(context, db)
                    // v15: 音乐、影视、游戏三类作品从历史 5 分制迁移为 7.0 ~ 8.0 离散分布（覆盖所有存量数据库）
                    if (previousSeedVersion < 15) {
                        db.execSQL(
                            "UPDATE $TABLE_BOOKS SET $COLUMN_RATING = ROUND(7.0 + (ABS(RANDOM()) % 11) * 0.1, 1) " +
                                "WHERE $COLUMN_IS_DELETED = 0 " +
                                "AND $COLUMN_MEDIA_TYPE IN ('music', 'movie', 'game') " +
                                "AND ($COLUMN_RATING IS NULL OR $COLUMN_RATING <= 6.0)",
                        )
                    }
                    // 仅在首次播种（previousSeedVersion == 0，库中尚无用户数据）时赋予初始评分，
                    // 升版重播种一律不改写评分，避免覆盖用户手填数据（数据破坏）。
                    // 初始评分按作品差异化（取消历史上的「统一 8.0」）：
                    // - 有六维心智档案的作品取六维均值（含难度），与全息雷达自洽；
                    // - 无档案的作品把种子源里的 5 分制评分线性散射回 10 分制 7.0~8.0 区间。
                    if (previousSeedVersion == 0) {
                        db.execSQL(
                            "UPDATE $TABLE_BOOKS SET $COLUMN_RATING = ROUND(" +
                                "(SELECT (m.$COLUMN_DEPTH_SCORE + m.$COLUMN_ARTISTRY_SCORE + m.$COLUMN_EMOTION_SCORE + " +
                                "m.$COLUMN_LOGIC_SCORE + m.$COLUMN_DIFFICULTY_SCORE + m.$COLUMN_HEALING_SCORE) / 6.0 " +
                                "FROM $TABLE_BOOK_MINDPRINTS m WHERE m.$COLUMN_BOOK_ID = $TABLE_BOOKS.$COLUMN_ID), 1) " +
                                "WHERE $COLUMN_ID IN (SELECT $COLUMN_BOOK_ID FROM $TABLE_BOOK_MINDPRINTS)",
                        )
                        db.execSQL(
                            "UPDATE $TABLE_BOOKS SET $COLUMN_RATING = 7.0 + ($COLUMN_RATING - 4.5) * 2 " +
                                "WHERE $COLUMN_RATING BETWEEN 4.0 AND 5.0",
                        )
                        // 富内容骨架书（无评分、无心智档案）：在 7.0~8.0 内逐部散布，避免整架同分
                        db.execSQL(
                            "UPDATE $TABLE_BOOKS SET $COLUMN_RATING = 7.0 + (abs(random()) % 11) * 0.1 " +
                                "WHERE $COLUMN_RATING IS NULL",
                        )
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                // 播种落库成功后才持久化版本号；中途异常则事务回滚且不记版本，下次开库重新播种
                prefs.edit().putInt(KEY_SEED_VERSION, DATABASE_VERSION).apply()
            }
            // 自动自愈补齐：针对历史版本遗漏角色谱与大纲的藏本，幂等增量补齐
            ensureRichContentSeededIfNeeded(context, db, onBooksChanged)
            applyPresetCoverFixesOnce(context, db, onBooksChanged)
            repairMissingNeteaseCovers(db)
            seedChecked = true
        }
    }

    /**
     * 一次性幂等老库封面修正：不提升 DATABASE_VERSION（避免触发整库重播种），
     * 仅精确替换已知错配的旧预置地址（WHERE title = ? AND cover_url = ?），
     * 绝不覆盖用户手动更换过的封面。
     */
    internal fun applyPresetCoverFixesOnce(
        context: Context,
        db: SQLiteDatabase,
        onBooksChanged: () -> Unit = {},
    ): Int {
        val prefs = context.applicationContext.getSharedPreferences(SEED_PREF, Context.MODE_PRIVATE)
        if (prefs.getInt(KEY_COVER_FIX_VERSION, 0) >= COVER_FIX_VERSION) {
            return 0
        }
        var updatedRows = 0
        db.beginTransaction()
        try {
            val cv = ContentValues()
            for ((title, oldCover, newCover) in PRESET_COVER_REPLACEMENTS) {
                cv.clear()
                cv.put(COLUMN_COVER_URL, newCover)
                updatedRows += db.update(
                    TABLE_BOOKS,
                    cv,
                    "$COLUMN_TITLE = ? AND $COLUMN_COVER_URL = ?",
                    arrayOf(title, oldCover),
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        prefs.edit().putInt(KEY_COVER_FIX_VERSION, COVER_FIX_VERSION).apply()
        if (updatedRows > 0) {
            onBooksChanged()
        }
        return updatedRows
    }

    /** 自动自愈：针对网易云歌单导入但缺失封面的曲目，异步联网拉取专辑封面并回填 */
    private fun repairMissingNeteaseCovers(db: SQLiteDatabase) {
        runCatching {
            val targets = mutableListOf<Pair<Long, Long>>() // id, sourceId
            db.query(
                TABLE_BOOKS,
                arrayOf(COLUMN_ID, COLUMN_SOURCE_ID),
                "$COLUMN_IS_DELETED = 0 AND $COLUMN_MEDIA_TYPE = 'music' AND $COLUMN_SOURCE_TYPE = 'netease' " +
                    "AND ($COLUMN_COVER_URL IS NULL OR $COLUMN_COVER_URL = '') AND $COLUMN_SOURCE_ID IS NOT NULL",
                null,
                null,
                null,
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    val bId = c.getLong(0)
                    val sId = c.getString(1)?.toLongOrNull()
                    if (sId != null && sId > 0) targets.add(bId to sId)
                }
            }
            if (targets.isEmpty()) return
            Thread {
                targets.forEach { (bId, sId) ->
                    com.example.readtrace.util.NeteasePreviewHelper.fetchSongPicUrl(sId) { picUrl ->
                        if (!picUrl.isNullOrBlank()) {
                            runCatching {
                                db.execSQL(
                                    "UPDATE $TABLE_BOOKS SET $COLUMN_COVER_URL = ? WHERE $COLUMN_ID = ?",
                                    arrayOf(picUrl, bId.toString()),
                                )
                            }
                        }
                    }
                }
            }.start()
        }
    }

    /**
     * 一次性迁移：将历史版本遗留的封面路径统一改写为内网封面键 covers/…：
     * - 外网直链（豆瓣/Bangumi/Steam/网易云/Unsplash）→ covers/<域名标签>_<原名>
     * - 早期打包资产路径（file:///android_asset/covers/…）→ covers/<原名>
     * 同时把旧链接已下载的本机缓存按新键改名保留，避免重复下载与孤儿缓存。
     * 命名规则与 cover_server/covers 打包文件一一对应，幂等可重入。
     */
    private fun migrateCoversToLanKeys(context: Context, db: SQLiteDatabase) {
        runCatching {
            val rewrites = mutableListOf<Triple<Long, String, String>>() // id, 旧值, 新键
            db.query(
                TABLE_BOOKS,
                arrayOf(COLUMN_ID, COLUMN_COVER_URL),
                "$COLUMN_COVER_URL LIKE 'http%' OR $COLUMN_COVER_URL LIKE 'file:///%'",
                null, null, null, null,
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    val cover = cursor.getString(1)?.trim() ?: continue
                    val newKey = when {
                        cover.startsWith("file:///android_asset/covers/", ignoreCase = true) ->
                            CoverImageHelper.LAN_COVER_KEY_PREFIX + cover.substring("file:///android_asset/covers/".length)
                        cover.startsWith("http", ignoreCase = true) ->
                            assetNameForRemoteUrl(cover)?.let { CoverImageHelper.LAN_COVER_KEY_PREFIX + it }
                        else -> null
                    } ?: continue
                    rewrites += Triple(id, cover, newKey)
                }
            }
            if (rewrites.isEmpty()) return
            val cacheDir = File(context.filesDir, CoverImageHelper.LAN_COVER_KEY_PREFIX.trim('/')).apply { if (!exists()) mkdirs() }
            db.beginTransaction()
            try {
                rewrites.forEach { (id, oldCover, newKey) ->
                    // 旧链接已缓存过的封面文件按新键改名保留，离线仍可直接显示
                    runCatching {
                        val oldCache = File(cacheDir, "net_${CoverImageHelper.md5KeyOf(oldCover)}.jpg")
                        val newCache = File(cacheDir, "net_${CoverImageHelper.md5KeyOf(newKey)}.jpg")
                        if (oldCache.exists() && oldCache.length() > 0 && !newCache.exists()) {
                            oldCache.renameTo(newCache)
                        }
                    }
                    db.execSQL(
                        "UPDATE $TABLE_BOOKS SET $COLUMN_COVER_URL = ? WHERE $COLUMN_ID = ?",
                        arrayOf(newKey, id),
                    )
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    /**
     * 清空账号全部作品数据（「🗑️ 清空账号数据」入口调用，需打字二次验证后才会触达）。
     * 物理删除全部作品及关联维度（笔记/打卡/角色谱/大纲/地标/心智模型/黑胶曲目），
     * 并清理本地封面缓存文件；同数据库版本内不会触发预设重播种，
     * 清空后可通过导入合并包（readtrace_full_backup.json）一键恢复。
     * @return Pair(删除作品数, 删除笔记数)
     */
    internal fun wipeAllUserData(db: SQLiteDatabase, onBooksChanged: () -> Unit): Pair<Int, Int> {
        db.beginTransaction()
        var wipedBooks = 0
        var wipedNotes = 0
        try {
            // 先清理全部作品的本地封面缓存（含回收站中的作品）
            db.query(TABLE_BOOKS, arrayOf(COLUMN_COVER_URL), null, null, null, null, null).use { c ->
                while (c.moveToNext()) {
                    c.getString(0)?.let { path -> CoverImageHelper.deleteCoverFile(path) }
                }
            }
            wipedNotes = db.delete(TABLE_NOTES, null, null)
            db.delete(TABLE_READING_SESSIONS, null, null)
            db.delete(TABLE_BOOK_CHARACTERS, null, null)
            db.delete(TABLE_BOOK_OUTLINES, null, null)
            db.delete(TABLE_BOOK_LOCATIONS, null, null)
            db.delete(TABLE_BOOK_MINDPRINTS, null, null)
            db.delete(TABLE_AUDIO_TRACKS, null, null)
            wipedBooks = db.delete(TABLE_BOOKS, null, null)
            db.setTransactionSuccessful()
            onBooksChanged()
        } finally {
            db.endTransaction()
        }
        return Pair(wipedBooks, wipedNotes)
    }

    /** 外网封面 → 内网封面文件名映射规则，与 cover_server/covers 打包命名保持一致 */
    private fun assetNameForRemoteUrl(url: String): String? = runCatching {
        val uri = java.net.URI(url.trim())
        val host = uri.host?.lowercase() ?: return@runCatching null
        // 注意：bgm.tv（Bangumi）域名必须排除在外——外部导入（4.2.14）的作品封面按用户决策
        // 保留在线源，若被改写成 covers/bgm_*.jpg 内网键，CDN 映射未收录会导致封面永久丢失。
        val tag = when {
            host.endsWith("doubanio.com") -> "douban"
            host.contains("steamstatic.com") -> "steam"
            host.endsWith("126.net") -> "netease"
            host.endsWith("unsplash.com") -> "unsplash"
            else -> return@runCatching null
        }
        val segments = uri.path.split('/').filter { it.isNotBlank() }
        if (segments.isEmpty()) return@runCatching null
        val sanitize: (String) -> String = { it.replace(Regex("[^A-Za-z0-9._-]"), "_") }
        val last = sanitize(segments.last())
        // steam 封面统一叫 library_600x900.jpg、网易云数字 ID 可能跨哈希重复，均需拼接倒数第二段保证唯一
        val name = if ((tag == "steam" || tag == "netease") && segments.size >= 2) {
            sanitize(segments[segments.size - 2]) + "_" + last
        } else {
            last
        }
        tag + "_" + if (name.contains('.')) name else "$name.jpg"
    }.getOrNull()

    /**
     * 批量补充全部预设作品的「登场角色」与「经典台词」。
     * 数据来自 assets 下的 rich_content_*.json，每次开库幂等执行：
     * 仅当该作品尚无角色/笔记数据时才写入，不会覆盖用户已有内容。
     */
    private fun populatePresetRichContent(context: Context, db: SQLiteDatabase, onBooksChanged: () -> Unit) {
        runCatching {
            val assetFiles = listOf(
                "rich_content_anime.json",
                "rich_content_books.json",
                "rich_content_games.json",
                "rich_content_movies_podcasts.json",
            )
            db.beginTransaction()
            try {
                assetFiles.forEach { fileName ->
                    val jsonText = runCatching {
                        context.assets.open(fileName).bufferedReader(Charsets.UTF_8).use { it.readText() }
                    }.getOrNull() ?: return@forEach
                    applyRichContentEntries(db, jsonText)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    /**
     * 自愈检查：若发现已有作品中缺失角色谱与大纲的条数较多（历史版本因播种顺序缺陷漏掉），
     * 自动在开库时幂等执行一次 rich_content 补齐。
     */
    private fun ensureRichContentSeededIfNeeded(context: Context, db: SQLiteDatabase, onBooksChanged: () -> Unit) {
        runCatching {
            val missingCount = db.rawQuery(
                "SELECT COUNT(*) FROM $TABLE_BOOKS WHERE $COLUMN_IS_DELETED = 0 AND " +
                    "$COLUMN_ID NOT IN (SELECT DISTINCT $COLUMN_BOOK_ID FROM $TABLE_BOOK_CHARACTERS WHERE $COLUMN_IS_DELETED = 0)",
                null,
            ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
            if (missingCount > 10) {
                populatePresetRichContent(context, db, onBooksChanged)
            }
        }
    }

    /**
     * 解析一段 rich_content JSON（数组结构，每条含 title/characters/quotes/outline），
     * 按标题匹配藏库作品补齐角色、语录与章节大纲。
     * 幂等：仅当该作品尚无角色/笔记/大纲时才写入，不会覆盖用户已有内容。
     * 返回成功匹配到的作品条数（供导入后 Toast 反馈）。
     */
    private fun applyRichContentEntries(
        db: SQLiteDatabase,
        jsonText: String,
        autoCreateMedia: MediaType? = null,
    ): Int {
        var matchedCount = 0
        val entries = JSONArray(jsonText)
                for (i in 0 until entries.length()) {
                    val entry = entries.getJSONObject(i)
                    val title = entry.optString("title")
                    if (title.isBlank()) continue
                    // 同名作品可能同时存在多条（如重复导入），全部补齐。
                    var bookIds = db.query(
                        TABLE_BOOKS, arrayOf(COLUMN_ID),
                        "$COLUMN_TITLE = ? AND $COLUMN_IS_DELETED = 0",
                        arrayOf(title), null, null, null,
                    ).use { c ->
                        buildList { while (c.moveToNext()) add(c.getLong(0)) }
                    }
                    if (bookIds.isEmpty()) {
                        // 短标题作 LIKE 匹配时易被长标题误中（如 Ib ⊂ ASTLIBRA），
                        // 因此限定为「以标题开头」，且要求匹配到的标题长度相近。
                        bookIds = db.query(
                            TABLE_BOOKS, arrayOf(COLUMN_ID, COLUMN_TITLE),
                            "$COLUMN_TITLE LIKE ? AND $COLUMN_IS_DELETED = 0",
                            arrayOf("$title%"), null, null, null,
                        ).use { c ->
                            buildList {
                                while (c.moveToNext()) {
                                    if (c.getString(1).length <= title.length + 4) add(c.getLong(0))
                                }
                            }
                        }
                    }
                    if (bookIds.isEmpty()) {
                        // 去除副标题括号（如 EVA (新世纪福音战士) ↔ 新世纪福音战士）进行双向模糊匹配
                        val clean = title.split('(', '（').firstOrNull()?.trim().orEmpty()
                        if (clean.length >= 2) {
                            bookIds = db.query(
                                TABLE_BOOKS, arrayOf(COLUMN_ID, COLUMN_TITLE),
                                "($COLUMN_TITLE LIKE ? OR $COLUMN_TITLE LIKE ?) AND $COLUMN_IS_DELETED = 0",
                                arrayOf("$clean%", "%$clean%"), null, null, null,
                            ).use { c ->
                                buildList {
                                    while (c.moveToNext()) {
                                        if (c.getString(1).length <= title.length + 10) add(c.getLong(0))
                                    }
                                }
                            }
                        }
                    }
                    if (bookIds.isEmpty()) {
                    // 合并包（如 readtrace_full_backup.json）的条目内嵌 media 字段优先于文件名推断：
                    // 单文件混多媒介时逐条准确归档；旧版四分文件无此键，回退文件名推断。
                    // 播种路径（autoCreateMedia == null）不启用内嵌建库，保持原语义。
                    val entryMedia: MediaType? = when {
                        autoCreateMedia == null -> null
                        else -> entry.optString("media").takeIf { it.isNotBlank() }
                            ?.let { MediaType.fromDatabaseValue(it) } ?: autoCreateMedia
                    }
                    if (entryMedia == null) continue
                    // 「导入一次即作品+富内容」：为藏库缺失的作品自动创建最小骨架，
                    // 媒介由条目内嵌 media 或文件名推断，创作者/评分等留空由用户后补
                    val createdAt = currentTimestamp()
                    val newId = db.insert(
                        TABLE_BOOKS, null,
                        ContentValues().apply {
                            put(COLUMN_TITLE, title)
                            put(COLUMN_MEDIA_TYPE, entryMedia.databaseValue)
                            put(COLUMN_SOURCE_TYPE, "rich_content_import")
                            put(COLUMN_CREATED_AT, createdAt)
                            put(COLUMN_UPDATED_AT, createdAt)
                            put(COLUMN_IS_DELETED, 0)
                        },
                    )
                    bookIds = listOf(newId)
                }
                matchedCount++
                    val now = currentTimestamp()

                    val charCount = db.query(
                        TABLE_BOOK_CHARACTERS, arrayOf("COUNT(*)"),
                        "$COLUMN_BOOK_ID = ? AND $COLUMN_IS_DELETED = 0",
                        arrayOf(bookIds.first().toString()), null, null, null,
                    ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                    if (charCount == 0) {
                        val chars = entry.optJSONArray("characters") ?: JSONArray()
                        for (ci in 0 until chars.length()) {
                            val ch = chars.getJSONObject(ci)
                            val roleTitle = ch.optString("role").ifBlank { ch.optString("identity") }
                            val desc = ch.optString("desc").ifBlank { ch.optString("description") }
                            val avatarEmoji = ch.optString("emoji").ifBlank { "👤" }
                            bookIds.forEach { bookId ->
                                val cv = ContentValues().apply {
                                    put(COLUMN_BOOK_ID, bookId)
                                    put(COLUMN_NAME, ch.optString("name"))
                                    put(COLUMN_ROLE_TITLE, roleTitle)
                                    put(COLUMN_AVATAR_EMOJI, avatarEmoji)
                                    put(COLUMN_DESCRIPTION, desc)
                                    put(COLUMN_CREATED_AT, now)
                                    put(COLUMN_IS_DELETED, 0)
                                }
                                db.insert(TABLE_BOOK_CHARACTERS, null, cv)
                            }
                        }
                    }

                    val noteCount = db.query(
                        TABLE_NOTES, arrayOf("COUNT(*)"),
                        "$COLUMN_BOOK_ID = ? AND $COLUMN_IS_DELETED = 0",
                        arrayOf(bookIds.first().toString()), null, null, null,
                    ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                    if (noteCount == 0) {
                        val quotes = entry.optJSONArray("quotes") ?: JSONArray()
                        for (qi in 0 until quotes.length()) {
                            val q = quotes.getJSONObject(qi)
                            bookIds.forEach { bookId ->
                                val cv = ContentValues().apply {
                                    put(COLUMN_BOOK_ID, bookId)
                                    put(COLUMN_CONTENT, q.optString("content"))
                                    put(COLUMN_NOTE_TYPE, "quote")
                                    put(COLUMN_PAGE, q.optString("source"))
                                    put(COLUMN_CREATED_AT, now)
                                    put(COLUMN_UPDATED_AT, now)
                                    put(COLUMN_IS_DELETED, 0)
                                }
                                db.insert(TABLE_NOTES, null, cv)
                            }
                        }
                    }

                    // 章节大纲：rich_content 的可选字段，旧条目无此键时自动跳过，保持幂等与向后兼容
                    val outlineCount = db.query(
                        TABLE_BOOK_OUTLINES, arrayOf("COUNT(*)"),
                        "$COLUMN_BOOK_ID = ? AND $COLUMN_IS_DELETED = 0",
                        arrayOf(bookIds.first().toString()), null, null, null,
                    ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                    if (outlineCount == 0) {
                        val outlines = entry.optJSONArray("outline") ?: JSONArray()
                        for (oi in 0 until outlines.length()) {
                            val o = outlines.getJSONObject(oi)
                            bookIds.forEach { bookId ->
                                val cv = ContentValues().apply {
                                    put(COLUMN_BOOK_ID, bookId)
                                    put(COLUMN_CHAPTER_ORDER, oi + 1)
                                    put(COLUMN_TITLE, o.optString("title"))
                                    put(COLUMN_SUMMARY, o.optString("summary"))
                                    put(COLUMN_KEY_TAKEAWAYS, o.optString("phase"))
                                    put(COLUMN_CREATED_AT, now)
                                    put(COLUMN_IS_DELETED, 0)
                                }
                                db.insert(TABLE_BOOK_OUTLINES, null, cv)
                            }
                        }
                    }
                }
        return matchedCount
    }

    /**
     * 手机端手动导入富内容 JSON（「📥 批量导入」弹窗的本地文件入口，与 CSV 导入并列）。
     * 事务包裹保证批量原子性；返回处理条数（含自动新建），JSON 非法时抛出异常由调用方提示。
     * @param sourceFileName 导入文件名，用于推断媒介（rich_content_anime→动漫、books→书籍、
     *   games→游戏、movies_podcasts→电影、music→音乐）；非标准命名默认书籍。
     *   传入 null 时不自动建库，仅给已有作品补富内容（assets 播种路径语义）。
     */
    internal fun importRichContentJson(
        db: SQLiteDatabase,
        jsonText: String,
        sourceFileName: String? = null,
        onBooksChanged: () -> Unit,
    ): Int {
        var matched = 0
        db.beginTransaction()
        try {
            matched = applyRichContentEntries(db, jsonText, inferMediaFromFileName(sourceFileName))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (matched > 0) onBooksChanged()
        return matched
    }

    /** 按导出命名规范从文件名推断媒介；非标准命名默认书籍（用户约定），拿不到文件名时不建库 */
    private fun inferMediaFromFileName(fileName: String?): MediaType? {
        val name = fileName?.lowercase() ?: return null
        return when {
            "anime" in name -> MediaType.ANIME
            "game" in name -> MediaType.GAME
            "movie" in name || "podcast" in name -> MediaType.MOVIE
            "music" in name -> MediaType.MUSIC
            else -> MediaType.BOOK
        }
    }

    private fun seedCuratedBookCovers(db: SQLiteDatabase) {
        runCatching {
            val presetList = PresetSeedCatalog.presetList

            val now = currentTimestamp()
            for (p in presetList) {
                val cursor = db.query(TABLE_BOOKS, arrayOf(COLUMN_ID, COLUMN_COVER_URL), "$COLUMN_TITLE LIKE ? AND $COLUMN_IS_DELETED = 0", arrayOf("%${p.title}%"), null, null, null)
                val (existingId, existingCover) = cursor.use {
                    if (it.moveToFirst()) Pair(it.getLong(0), it.getString(1)) else Pair(null, null)
                }

                if (existingId != null) {
                    if (existingCover.isNullOrBlank()) {
                        val cv = ContentValues().apply {
                            put(COLUMN_COVER_URL, p.coverUrl)
                            put(COLUMN_CATEGORY, p.category)
                            put(COLUMN_UPDATED_AT, now)
                        }
                        db.update(TABLE_BOOKS, cv, "$COLUMN_ID = ?", arrayOf(existingId.toString()))
                    }
                } else {
                    val cv = ContentValues().apply {
                        put(COLUMN_TITLE, p.title)
                        put(COLUMN_AUTHOR, p.author)
                        put(COLUMN_CATEGORY, p.category)
                        put(COLUMN_STATUS, "wishlist")
                        put(COLUMN_MEDIA_TYPE, "book")
                        put(COLUMN_COVER_URL, p.coverUrl)
                        put(COLUMN_SHORT_COMMENT, p.shortComment)
                        put(COLUMN_REVIEW, "经典文学名著 · 收录于《阅痕》书单")
                        put(COLUMN_TAGS, JSONArray(listOf(p.category, "文学名著", "经典")).toString())
                        put(COLUMN_CREATED_AT, now)
                        put(COLUMN_UPDATED_AT, now)
                        put(COLUMN_IS_DELETED, 0)
                    }
                    db.insert(TABLE_BOOKS, null, cv)
                }
            }
        }
    }

    /** 单条「已读完」预置书目的落库规格 */
    private data class FinishedPresetBook(
        val title: String,
        val author: String,
        val category: String,
        val coverUrl: String,
        val shortComment: String,
        val rating: Double,
        val tags: List<String>,
        val finishDate: String,
    )

    /**
     * 用户确认真实读完的预置书目。与 assets/preset_all.json 中同名条目保持同步：
     * 状态为 finished，评分沿用六维均值散射后的数值，读完日期为记录日。
     */
    /**
     * 从 assets 读取「已读完」预置书目。
     *
     * 这批数据原先硬编码在本文件里，与 `assets/preset_all.json` 形成两套互不同步的来源；
     * 外置后增删书目只改 JSON，不必碰 Kotlin，也不需要升 DATABASE_VERSION
     * （`ensureFinishedReadBooks` 每次播种都会读一遍，天然幂等）。
     *
     * 解析失败返回空列表：宁可这两本书不落库，也不要因资产损坏拖垮整个播种事务。
     */
    private fun loadFinishedReadPresets(context: Context): List<FinishedPresetBook> = runCatching {
        val text = context.assets.open(FINISHED_PRESETS_ASSET)
            .use { it.bufferedReader(Charsets.UTF_8).readText() }
        val books = JSONObject(text).optJSONArray("books") ?: JSONArray()
        buildList {
            for (i in 0 until books.length()) {
                val o = books.optJSONObject(i) ?: continue
                val tags = o.optJSONArray("tags") ?: JSONArray()
                add(
                    FinishedPresetBook(
                        title = o.getString("title"),
                        author = o.getString("author"),
                        category = o.getString("category"),
                        coverUrl = o.getString("coverUrl"),
                        shortComment = o.getString("shortComment"),
                        rating = o.getDouble("rating"),
                        tags = List(tags.length()) { tags.getString(it) },
                        finishDate = o.getString("finishDate"),
                    ),
                )
            }
        }
    }.getOrElse { emptyList() }

    /** 标题精确命中时读出的现有行快照 */
    private data class ExistingPresetRow(
        val id: Long,
        val status: String,
        val deleted: Boolean,
        val finishDate: String?,
    )

    /**
     * 预置作品「已读完」状态修正：确保用户确实读完的预置书存在于藏库且处于已读态。
     *
     * 预置书目一律以 wishlist 播种（见 [seedCuratedBookCovers]），而 [finishedReadPresets]
     * 里是用户实际读完的作品，需要落在「已读」列表；此外历史库曾因播种链版本错位从未落库
     * （用户反馈「App 里根本没有」），此处一并补插，软删条目就地恢复，不新增重复行。
     *
     * 幂等且零覆盖：只按标题精确匹配，避免 LIKE 误中同类标题（如「雪国列车」）；
     * 已处于在读/已读且日期完整的作品直接跳过；评分、笔记、角色谱、章节大纲一律不触碰。
     */
    internal fun ensureFinishedReadBooks(db: SQLiteDatabase, context: Context) {
        runCatching {
            val now = currentTimestamp()
            loadFinishedReadPresets(context).forEach { preset ->
                val existing = db.query(
                    TABLE_BOOKS,
                    arrayOf(COLUMN_ID, COLUMN_STATUS, COLUMN_IS_DELETED, COLUMN_FINISH_DATE),
                    "$COLUMN_TITLE = ? AND $COLUMN_MEDIA_TYPE = 'book'",
                    arrayOf(preset.title),
                    null,
                    null,
                    null,
                ).use { c ->
                    if (c.moveToFirst()) {
                        ExistingPresetRow(
                            id = c.getLong(0),
                            status = c.getString(1) ?: "wishlist",
                            deleted = c.getInt(2) != 0,
                            finishDate = c.getString(3),
                        )
                    } else {
                        null
                    }
                }

                if (existing == null) {
                    val cv = ContentValues().apply {
                        put(COLUMN_TITLE, preset.title)
                        put(COLUMN_AUTHOR, preset.author)
                        put(COLUMN_CATEGORY, preset.category)
                        put(COLUMN_STATUS, "finished")
                        put(COLUMN_MEDIA_TYPE, "book")
                        put(COLUMN_SHORT_COMMENT, preset.shortComment)
                        put(COLUMN_REVIEW, "经典文学名著 · 收录于《阅痕》书单")
                        put(COLUMN_RATING, preset.rating)
                        put(COLUMN_TAGS, JSONArray(preset.tags).toString())
                        put(COLUMN_COVER_URL, preset.coverUrl)
                        put(COLUMN_START_DATE, "")
                        put(COLUMN_FINISH_DATE, preset.finishDate)
                        put(COLUMN_CREATED_AT, now)
                        put(COLUMN_UPDATED_AT, now)
                        put(COLUMN_IS_DELETED, 0)
                    }
                    db.insert(TABLE_BOOKS, null, cv)
                    return@forEach
                }

                val alreadySettled = !existing.deleted &&
                    existing.status != "wishlist" &&
                    !existing.finishDate.isNullOrBlank()
                if (alreadySettled) return@forEach

                val cv = ContentValues().apply {
                    if (existing.deleted) {
                        put(COLUMN_IS_DELETED, 0)
                        putNull(COLUMN_DELETED_AT)
                    }
                    // 只把「想读」推进为「已读」；阅读中/搁置等用户自定状态保持原样
                    if (existing.status == "wishlist") put(COLUMN_STATUS, "finished")
                    if (existing.finishDate.isNullOrBlank()) put(COLUMN_FINISH_DATE, preset.finishDate)
                    put(COLUMN_UPDATED_AT, now)
                }
                db.update(TABLE_BOOKS, cv, "$COLUMN_ID = ?", arrayOf(existing.id.toString()))
            }
        }
    }

    internal fun autoFillMissingCovers(db: SQLiteDatabase) {
        runCatching {
            val defaultCoverMap = mapOf(
                // 经典文学 / 书籍
                "1984" to "covers/douban_s4371408.jpg",
                "鼠疫" to "covers/bgm_310634_R3bhR.jpg",
                "动物农场" to "covers/bgm_123576_9yR5T.jpg",
                "诡计博物馆" to "covers/bgm_448954_xcxFM.jpg",
                "霍乱时期的爱情" to "covers/bgm_556855_7hv2O.jpg",
                "悲惨世界" to "covers/bgm_156904_qYLyb.jpg",
                "四世同堂" to "covers/douban_s3424257.jpg",
                "西西弗神话" to "covers/bgm_635490_d6ekH.jpg",
                "挪威的森林" to "covers/bgm_920_85mPM.jpg",
                "老人与海" to "covers/bgm_156705_3VOdt.jpg",
                "上帝掷骰子吗" to "covers/douban_s1486674.jpg",
                "全员嫌疑人" to "covers/douban_s34002344.jpg",
                "绝叫" to "covers/bgm_337991_HTm3A.jpg",
                "人类简史" to "covers/douban_s27814883.jpg",
                "时间简史" to "covers/douban_s1914861.jpg",
                "经济学原理" to "covers/douban_s33698881.jpg",
                "廊桥遗梦" to "covers/douban_s28806260.jpg",
                "社会心理学" to "covers/douban_s1670932.jpg",
                "在细雨中呼喊" to "covers/douban_s34569411.jpg",
                "白夜行" to "covers/bgm_6686_zXCXz.jpg",
                "局外人" to "covers/bgm_136481_i538r.jpg",
                "许三观卖血记" to "covers/douban_s24575140.jpg",
                "解忧杂货店" to "covers/bgm_177164_jp.jpg",
                "无人生还" to "covers/bgm_396073_GO8H4.jpg",
                "蛇结" to "covers/douban_s35106938.jpg",
                "我是猫" to "covers/douban_s2507284.jpg",
                "罗生门" to "covers/douban_s3435158.jpg",
                "活着" to "covers/douban_s29869926.jpg",
                "月亮与六便士" to "covers/douban_s29634528.jpg",
                "罪与罚" to "covers/ol_15183762.jpg",
                "消失的十三级台阶" to "covers/douban_s34070178.jpg",
                "同名同姓受害者协会" to "covers/bgm_602142_O20ve.jpg",
                "呼啸山庄" to "covers/bgm_127782_bSf0j.jpg",
                "蛤蟆先生去看心理医生" to "covers/douban_s33941998.jpg",
                "帷幕" to "covers/bgm_411619_m8E7V.jpg",
                "一个叫欧维的男人决定去死" to "covers/douban_s29071620.jpg",
                "傲慢与偏见" to "covers/bgm_426638_51raR.jpg",
                "恶意" to "covers/douban_s34092441.jpg",
                "边城" to "covers/bgm_458438_5Co5t.jpg",
                "斜阳" to "covers/bgm_501590_ppwOL.jpg",
                "基督山伯爵" to "covers/bgm_116740_5OoZG.jpg",
                "人间失格" to "covers/bgm_2176_2866n.jpg",
                "ABC谋杀案" to "covers/bgm_218090_H70Fk.jpg",
                "春雪" to "covers/douban_s4418737.jpg",
                "追风筝的人" to "covers/douban_s1727290.jpg",
                "战争与和平" to "covers/bgm_172940_jHsTY.jpg",
                "生死疲劳" to "covers/douban_s35289336.jpg",
                "谋杀启事" to "covers/bgm_410675_Vx37q.jpg",
                "雾都孤儿" to "covers/bgm_143159_b135f.jpg",
                "人间椅子" to "covers/bgm_612863_HxOOQ.jpg",
                "雪国" to "covers/bgm_366887_6e7e8.jpg",
                "伊豆的舞女" to "covers/bgm_296767_0oKUU.jpg",

                // 经典番剧
                "EVA" to "covers/bgm_6048_MJqSM.jpg",
                "新世纪福音战士" to "covers/bgm_6048_MJqSM.jpg",
                "浪客剑心" to "covers/bgm_1728_HLsCr.jpg",
                "夏目友人帐" to "covers/bgm_259_7C5D9.jpg",
                "轻音少女" to "covers/bgm_1424_q8FMQ.jpg",
                "怪盗基德" to "covers/bgm_4330_czWc0.jpg",
                "魔术快斗" to "covers/bgm_4330_czWc0.jpg",
                "Angel Beats" to "covers/bgm_1851_ZFEg7.jpg",
                "JOJO" to "covers/bgm_61534_55bd5.jpg",
                "我的青春恋爱物语果然有问题" to "covers/bgm_54433_JZ99l.jpg",
                "约会大作战" to "covers/bgm_49131_CIPjC.jpg",
                "月刊少女野崎君" to "covers/bgm_100449_d101j.jpg",
                "Charlotte" to "covers/bgm_120925_Zp040.jpg",
                "夏洛特" to "covers/bgm_120925_Zp040.jpg",
                "路人女主" to "covers/bgm_100403.webp",
                "齐木楠雄" to "covers/bgm_181354_smUU3.jpg",
                "在下坂本" to "covers/bgm_165829_cwSZV.jpg",
                "灵能百分百" to "covers/bgm_158316.webp",
                "来自深渊" to "covers/bgm_203526_q2P6P.jpg",
                "笨女孩" to "covers/bgm_208450_0l5MJ.jpg",
                "实力至上主义教室" to "covers/bgm_214272_vlcWz.jpg",
                "青春猪头少年" to "covers/bgm_240038_b5j7g.jpg",
                "紫罗兰永恒花园" to "covers/bgm_183878_Fef1o.jpg",
                "碧蓝之海" to "covers/bgm_235130_suy3s.jpg",
                "强风吹拂" to "covers/bgm_248154_D8z6D.jpg",
                "文豪野犬" to "covers/bgm_171068_XIwkj.jpg",
                "魔女之旅" to "covers/bgm_292970_mxMxx.jpg",
                "从零开始的异世界生活" to "covers/bgm_296195_n0KqL.jpg",
                "国王排名" to "covers/bgm_296109_8GeaM.jpg",
                "转生成蜘蛛" to "covers/bgm_252782_aWyEn.jpg",
                "间谍过家家" to "covers/bgm_329906_hmtVD.jpg",
                "夏日重现" to "covers/bgm_326895_j1S2n.jpg",
                "孤独摇滚" to "covers/bgm_328609_2EHLJ.jpg",
                "蓝色监狱" to "covers/bgm_341163_l525N.jpg",
                "我独自升级" to "covers/bgm_390353_07vz7.jpg",
                "鬼灭之刃" to "covers/bgm_245665_5an54.jpg",
                "魔法少女小圆" to "covers/bgm_9717_sAVag.jpg",
                "咒术回战" to "covers/bgm_294993_JrrzK.jpg",
                "魔都精兵" to "covers/bgm_357962_eEjJA.jpg",
                "我推的孩子" to "covers/bgm_443428_FIhFu.jpg",
                "玉子市场" to "covers/bgm_55113_TR5Is.jpg",
                "超电磁炮" to "covers/bgm_2585_pn2eP.jpg",
                "凉宫春日" to "covers/bgm_485_Et062.jpg",
                "中二病" to "covers/bgm_72942_VniXv.jpg",
                "冰菓" to "covers/bgm_27364_1ZFmr.jpg",
                "野良神" to "covers/bgm_82572_PNW44.jpg",
                "点兔" to "covers/bgm_88287_h4xKo.jpg",
                "请问您今天要来点兔子吗" to "covers/bgm_88287_h4xKo.jpg",
                "小埋" to "covers/bgm_212775_as9It.jpg",
                "逆转裁判" to "covers/bgm_146737_1rwbd.jpg",
                "杀戮天使" to "covers/bgm_220566_0CMxK.jpg",
                "多罗罗" to "covers/bgm_503698_iJLgN.jpg",
                "葬送的芙莉莲" to "covers/bgm_400602_ZI8Y9.jpg",
                "超时空要塞" to "covers/bgm_3173_IM2X2.jpg",
                "辉夜大小姐" to "covers/bgm_317613_bpGX4.jpg",
            )

            // 查询所有 cover_url 为空或 null 的作品
            val cursor = db.query(
                TABLE_BOOKS,
                arrayOf(COLUMN_ID, COLUMN_TITLE, COLUMN_MEDIA_TYPE),
                "($COLUMN_COVER_URL IS NULL OR $COLUMN_COVER_URL = '') AND $COLUMN_IS_DELETED = 0",
                null, null, null, null,
            )

            val missingList = mutableListOf<Triple<Long, String, String>>()
            cursor.use {
                while (it.moveToNext()) {
                    missingList.add(Triple(it.getLong(0), it.getString(1), it.getString(2) ?: "book"))
                }
            }

            val now = currentTimestamp()
            for ((id, title, mediaType) in missingList) {
                var matchedUrl: String? = null
                for ((key, url) in defaultCoverMap) {
                    if (title.contains(key, ignoreCase = true)) {
                        matchedUrl = url
                        break
                    }
                }
                if (matchedUrl == null) {
                    matchedUrl = when (mediaType) {
                        "anime" -> "covers/unsplash_photo-1578632767115-351597cf2477.jpg"
                        "movie" -> "covers/unsplash_photo-1489599849927-2ee91cede3ba.jpg"
                        "game" -> "covers/unsplash_photo-1542751371-adc38448a05e.jpg"
                        "music" -> "covers/unsplash_photo-1590602847861-f357a9332bbc.jpg"
                        else -> "covers/unsplash_photo-1544716278-ca5e3f4abd8c.jpg"
                    }
                }

                val cv = ContentValues().apply {
                    put(COLUMN_COVER_URL, matchedUrl)
                    put(COLUMN_UPDATED_AT, now)
                }
                db.update(TABLE_BOOKS, cv, "$COLUMN_ID = ?", arrayOf(id.toString()))
            }
        }
    }

    private fun seedUserAnimeList(db: SQLiteDatabase) {
        runCatching {
            val animeList = PresetSeedCatalog.animeList

            val now = currentTimestamp()
            for (anime in animeList) {
                val cursor = db.query(
                    TABLE_BOOKS,
                    arrayOf(COLUMN_ID),
                    "$COLUMN_TITLE = ? AND $COLUMN_IS_DELETED = 0",
                    arrayOf(anime.title),
                    null, null, null,
                )
                val existingId = cursor.use {
                    if (it.moveToFirst()) it.getLong(0) else null
                }

                val bookId = if (existingId != null) {
                    existingId
                } else {
                    val cv = ContentValues().apply {
                        put(COLUMN_TITLE, anime.title)
                        put(COLUMN_AUTHOR, anime.author)
                        put(COLUMN_CATEGORY, anime.category)
                        put(COLUMN_STATUS, anime.status)
                        put(COLUMN_MEDIA_TYPE, "anime")
                        put(COLUMN_RATING, anime.rating ?: 8.0)
                        put(COLUMN_TAGS, JSONArray(anime.tags).toString())
                        put(COLUMN_SHORT_COMMENT, anime.shortComment)
                        put(COLUMN_REVIEW, if (anime.status == "finished") "已完成追番 · 留存在《阅痕》的珍贵青春印记" else "加入个人待看追番清单")
                        // yearTag 为占位文案（如「待整理」）时不写入日期字段，避免时间轴出现原始占位日期
                        val seedYear = anime.yearTag.takeIf { Regex("\\d{4}").matches(it) }
                        put(COLUMN_START_DATE, if (anime.status == "finished" && seedYear != null) "$seedYear-01-01" else null)
                        put(COLUMN_FINISH_DATE, if (anime.status == "finished" && seedYear != null) "$seedYear-12-31" else null)
                        put(COLUMN_BUY_CHANNEL, "Bilibili / 官方正版番剧")
                        put(COLUMN_SHELF_LOCATION, "馆藏第3层 · 经典番剧回廊")
                        put(COLUMN_BINDING_TYPE, "TV / 剧场版动画")
                        put(COLUMN_CREATED_AT, now)
                        put(COLUMN_UPDATED_AT, now)
                        put(COLUMN_IS_DELETED, 0)
                    }
                    db.insert(TABLE_BOOKS, null, cv)
                }

                // 如果包含心智评分，则注入雷达
                if (anime.mindprint != null && bookId > 0) {
                    val mp = anime.mindprint
                    val mpCv = ContentValues().apply {
                        put(COLUMN_BOOK_ID, bookId)
                        put(COLUMN_DEPTH_SCORE, mp[0].toDouble())
                        put(COLUMN_ARTISTRY_SCORE, mp[1].toDouble())
                        put(COLUMN_EMOTION_SCORE, mp[2].toDouble())
                        put(COLUMN_LOGIC_SCORE, mp[3].toDouble())
                        put(COLUMN_DIFFICULTY_SCORE, mp[4].toDouble())
                        put(COLUMN_HEALING_SCORE, mp[5].toDouble())
                        put(COLUMN_UPDATED_AT, now)
                    }
                    db.insertWithOnConflict(TABLE_BOOK_MINDPRINTS, null, mpCv, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
        }
    }

    private fun seedUserMovieList(db: SQLiteDatabase) {
        runCatching {
            val movieList = PresetSeedCatalog.movieList

            val now = currentTimestamp()

            movieList.forEach { movie ->
                val cursor = db.query(
                    TABLE_BOOKS,
                    arrayOf(COLUMN_ID, COLUMN_COVER_URL, COLUMN_SHORT_COMMENT),
                    "$COLUMN_TITLE = ? AND $COLUMN_IS_DELETED = 0",
                    arrayOf(movie.title),
                    null,
                    null,
                    null,
                )

                var bookId: Long = -1
                val exists = cursor.use { c ->
                    if (c.moveToFirst()) {
                        bookId = c.getLong(0)
                        true
                    } else false
                }

                val effectiveRating = if (movie.rating != null && movie.rating in 7.0..10.0) {
                    movie.rating
                } else {
                    ((70 + (kotlin.math.abs(movie.title.hashCode()) % 11)) / 10.0)
                }

                if (exists) {
                    val cv = ContentValues().apply {
                        put(COLUMN_MEDIA_TYPE, "movie")
                        if (movie.shortComment != null) put(COLUMN_SHORT_COMMENT, movie.shortComment)
                        if (movie.review != null) put(COLUMN_REVIEW, movie.review)
                        put(COLUMN_TAGS, JSONArray(movie.tags).toString())
                    }
                    db.update(TABLE_BOOKS, cv, "$COLUMN_ID = ?", arrayOf(bookId.toString()))
                    // 仅当封面为空时补齐预设值，升版重播种不再覆盖用户手动修改的封面
                    if (movie.coverUrl.isNotBlank()) {
                        db.execSQL(
                            "UPDATE $TABLE_BOOKS SET $COLUMN_COVER_URL = ? " +
                                "WHERE $COLUMN_ID = ? AND ($COLUMN_COVER_URL IS NULL OR $COLUMN_COVER_URL = '')",
                            arrayOf(movie.coverUrl, bookId.toString()),
                        )
                    }
                    db.execSQL(
                        "UPDATE $TABLE_BOOKS SET $COLUMN_RATING = ? WHERE $COLUMN_ID = ? AND ($COLUMN_RATING IS NULL OR $COLUMN_RATING <= 6.0)",
                        arrayOf(effectiveRating.toString(), bookId.toString()),
                    )
                } else {
                    val cv = ContentValues().apply {
                        put(COLUMN_TITLE, movie.title)
                        put(COLUMN_AUTHOR, movie.author)
                        put(COLUMN_CATEGORY, movie.category)
                        put(COLUMN_STATUS, movie.status)
                        put(COLUMN_MEDIA_TYPE, "movie")
                        put(COLUMN_SHORT_COMMENT, movie.shortComment)
                        put(COLUMN_REVIEW, movie.review)
                        put(COLUMN_RATING, effectiveRating)
                        put(COLUMN_TAGS, JSONArray(movie.tags).toString())
                        put(COLUMN_COVER_URL, movie.coverUrl)
                        put(COLUMN_START_DATE, "2026-07-01")
                        put(COLUMN_FINISH_DATE, "2026-07-15")
                        put(COLUMN_BUY_CHANNEL, "院线公映 · 影院观影")
                        put(COLUMN_SHELF_LOCATION, "馆藏第4层 · 影音光影展区")
                        put(COLUMN_BINDING_TYPE, "IMAX / 杜比影院")
                        put(COLUMN_CREATED_AT, now)
                        put(COLUMN_UPDATED_AT, now)
                        put(COLUMN_IS_DELETED, 0)
                    }
                    bookId = db.insert(TABLE_BOOKS, null, cv)
                }

                // 注入六维心智雷达
                if (movie.mindprint != null && bookId > 0) {
                    val mp = movie.mindprint
                    val mpCv = ContentValues().apply {
                        put(COLUMN_BOOK_ID, bookId)
                        put(COLUMN_DEPTH_SCORE, mp[0].toDouble())
                        put(COLUMN_ARTISTRY_SCORE, mp[1].toDouble())
                        put(COLUMN_EMOTION_SCORE, mp[2].toDouble())
                        put(COLUMN_LOGIC_SCORE, mp[3].toDouble())
                        put(COLUMN_DIFFICULTY_SCORE, mp[4].toDouble())
                        put(COLUMN_HEALING_SCORE, mp[5].toDouble())
                        put(COLUMN_UPDATED_AT, now)
                    }
                    db.insertWithOnConflict(TABLE_BOOK_MINDPRINTS, null, mpCv, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
        }
    }

    private fun seedUserGameList(db: SQLiteDatabase) {
        runCatching {
            val gameList = PresetSeedCatalog.gameList

            val now = currentTimestamp()

            gameList.forEach { game ->
                val cursor = db.query(
                    TABLE_BOOKS,
                    arrayOf(COLUMN_ID, COLUMN_COVER_URL, COLUMN_SHORT_COMMENT),
                    "$COLUMN_TITLE = ? AND $COLUMN_IS_DELETED = 0",
                    arrayOf(game.title),
                    null,
                    null,
                    null,
                )

                var bookId: Long = -1
                val exists = cursor.use { c ->
                    if (c.moveToFirst()) {
                        bookId = c.getLong(0)
                        true
                    } else false
                }

                val effectiveRating = if (game.rating != null && game.rating in 7.0..10.0) {
                    game.rating
                } else {
                    ((70 + (kotlin.math.abs(game.title.hashCode()) % 11)) / 10.0)
                }

                if (exists) {
                    val cv = ContentValues().apply {
                        put(COLUMN_MEDIA_TYPE, "game")
                        if (game.shortComment != null) put(COLUMN_SHORT_COMMENT, game.shortComment)
                        if (game.review != null) put(COLUMN_REVIEW, game.review)
                        put(COLUMN_TAGS, JSONArray(game.tags).toString())
                    }
                    db.update(TABLE_BOOKS, cv, "$COLUMN_ID = ?", arrayOf(bookId.toString()))
                    // 仅当封面为空时补齐预设值，升版重播种不再覆盖用户手动修改的封面
                    if (game.coverUrl.isNotBlank()) {
                        db.execSQL(
                            "UPDATE $TABLE_BOOKS SET $COLUMN_COVER_URL = ? " +
                                "WHERE $COLUMN_ID = ? AND ($COLUMN_COVER_URL IS NULL OR $COLUMN_COVER_URL = '')",
                            arrayOf(game.coverUrl, bookId.toString()),
                        )
                    }
                    db.execSQL(
                        "UPDATE $TABLE_BOOKS SET $COLUMN_RATING = ? WHERE $COLUMN_ID = ? AND ($COLUMN_RATING IS NULL OR $COLUMN_RATING <= 6.0)",
                        arrayOf(effectiveRating.toString(), bookId.toString()),
                    )
                } else {
                    val cv = ContentValues().apply {
                        put(COLUMN_TITLE, game.title)
                        put(COLUMN_AUTHOR, game.author)
                        put(COLUMN_CATEGORY, game.category)
                        put(COLUMN_STATUS, game.status)
                        put(COLUMN_MEDIA_TYPE, "game")
                        put(COLUMN_SHORT_COMMENT, game.shortComment)
                        put(COLUMN_REVIEW, game.review)
                        put(COLUMN_RATING, effectiveRating)
                        put(COLUMN_TAGS, JSONArray(game.tags).toString())
                        put(COLUMN_COVER_URL, game.coverUrl)
                        put(COLUMN_START_DATE, "2026-07-15")
                        put(COLUMN_FINISH_DATE, "2026-08-10")
                        put(COLUMN_BUY_CHANNEL, game.buyChannel)
                        put(COLUMN_SHELF_LOCATION, "馆藏第5层 · 电子游戏神作馆")
                        put(COLUMN_BINDING_TYPE, game.bindingType)
                        put(COLUMN_CREATED_AT, now)
                        put(COLUMN_UPDATED_AT, now)
                        put(COLUMN_IS_DELETED, 0)
                    }
                    bookId = db.insert(TABLE_BOOKS, null, cv)
                }

                // 注入六维心智雷达
                if (game.mindprint != null && bookId > 0) {
                    val mp = game.mindprint
                    val mpCv = ContentValues().apply {
                        put(COLUMN_BOOK_ID, bookId)
                        put(COLUMN_DEPTH_SCORE, mp[0].toDouble())
                        put(COLUMN_ARTISTRY_SCORE, mp[1].toDouble())
                        put(COLUMN_EMOTION_SCORE, mp[2].toDouble())
                        put(COLUMN_LOGIC_SCORE, mp[3].toDouble())
                        put(COLUMN_DIFFICULTY_SCORE, mp[4].toDouble())
                        put(COLUMN_HEALING_SCORE, mp[5].toDouble())
                        put(COLUMN_UPDATED_AT, now)
                    }
                    db.insertWithOnConflict(TABLE_BOOK_MINDPRINTS, null, mpCv, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
        }
    }

    private fun seedUserMusicList(db: SQLiteDatabase) {
        runCatching {
            val musicList = PresetSeedCatalog.musicList

            val now = DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(java.time.LocalDateTime.now())

            musicList.forEach { item ->
                val cursor = db.query(
                    TABLE_BOOKS,
                    arrayOf(COLUMN_ID),
                    "$COLUMN_TITLE = ? AND $COLUMN_IS_DELETED = 0",
                    arrayOf(item.title),
                    null, null, null,
                )
                var bookId = 0L
                val exists = cursor.use {
                    if (it.moveToFirst()) {
                        bookId = it.getLong(0)
                        true
                    } else false
                }

                val effectiveRating = if (item.rating != null && item.rating in 7.0..10.0) {
                    item.rating
                } else {
                    ((70 + (kotlin.math.abs(item.title.hashCode()) % 11)) / 10.0)
                }

                if (exists) {
                    val cv = ContentValues().apply {
                        put(COLUMN_MEDIA_TYPE, "music")
                        if (item.shortComment != null) put(COLUMN_SHORT_COMMENT, item.shortComment)
                        if (item.review != null) put(COLUMN_REVIEW, item.review)
                        put(COLUMN_TAGS, JSONArray(item.tags).toString())
                    }
                    db.update(TABLE_BOOKS, cv, "$COLUMN_ID = ?", arrayOf(bookId.toString()))
                    // 仅当封面为空时补齐预设值，升版重播种不再覆盖用户手动修改的封面
                    if (item.coverUrl.isNotBlank()) {
                        db.execSQL(
                            "UPDATE $TABLE_BOOKS SET $COLUMN_COVER_URL = ? " +
                                "WHERE $COLUMN_ID = ? AND ($COLUMN_COVER_URL IS NULL OR $COLUMN_COVER_URL = '')",
                            arrayOf(item.coverUrl, bookId.toString()),
                        )
                    }
                    db.execSQL(
                        "UPDATE $TABLE_BOOKS SET $COLUMN_RATING = ? WHERE $COLUMN_ID = ? AND ($COLUMN_RATING IS NULL OR $COLUMN_RATING <= 6.0)",
                        arrayOf(effectiveRating.toString(), bookId.toString()),
                    )
                } else {
                    val cv = ContentValues().apply {
                        put(COLUMN_TITLE, item.title)
                        put(COLUMN_AUTHOR, item.artist)
                        put(COLUMN_CATEGORY, item.category)
                        put(COLUMN_STATUS, item.status)
                        put(COLUMN_MEDIA_TYPE, "music")
                        put(COLUMN_SHORT_COMMENT, item.shortComment)
                        put(COLUMN_REVIEW, item.review)
                        put(COLUMN_RATING, effectiveRating)
                        put(COLUMN_TAGS, JSONArray(item.tags).toString())
                        put(COLUMN_COVER_URL, item.coverUrl)
                        put(COLUMN_START_DATE, "${item.year}-01-01")
                        put(COLUMN_FINISH_DATE, "${item.year}-12-31")
                        put(COLUMN_BUY_CHANNEL, "Apple Music / Spotify / 正版专辑")
                        put(COLUMN_SHELF_LOCATION, "声音宇宙 · 夜鹿 & 真夜中回响专区")
                        put(COLUMN_BINDING_TYPE, "Hi-Res 无损黑胶 / 正规专辑")
                        put(COLUMN_CREATED_AT, now)
                        put(COLUMN_UPDATED_AT, now)
                        put(COLUMN_IS_DELETED, 0)
                    }
                    bookId = db.insert(TABLE_BOOKS, null, cv)
                }

                // 注入六维心智雷达
                if (item.mindprint != null && bookId > 0) {
                    val mp = item.mindprint
                    val mpCv = ContentValues().apply {
                        put(COLUMN_BOOK_ID, bookId)
                        put(COLUMN_DEPTH_SCORE, mp[0].toDouble())
                        put(COLUMN_ARTISTRY_SCORE, mp[1].toDouble())
                        put(COLUMN_EMOTION_SCORE, mp[2].toDouble())
                        put(COLUMN_LOGIC_SCORE, mp[3].toDouble())
                        put(COLUMN_DIFFICULTY_SCORE, mp[4].toDouble())
                        put(COLUMN_HEALING_SCORE, mp[5].toDouble())
                        put(COLUMN_UPDATED_AT, now)
                    }
                    db.insertWithOnConflict(TABLE_BOOK_MINDPRINTS, null, mpCv, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
        }
    }

    private fun populatePresetBookRichData(db: SQLiteDatabase) {
        runCatching {
            fun findOrInsertBook(title: String, author: String, category: String, status: String, shortComment: String, review: String, rating: Double, tags: List<String>, coverUrl: String, buyChannel: String, shelfLocation: String, bindingType: String, buyPrice: Double, mediaType: String = "book"): Long {
                val cursor = db.query(TABLE_BOOKS, arrayOf(COLUMN_ID), "$COLUMN_TITLE LIKE ? AND $COLUMN_IS_DELETED = 0", arrayOf("%$title%"), null, null, null)
                val bookId = cursor.use {
                    if (it.moveToFirst()) it.getLong(0) else null
                }

                val now = currentTimestamp()
                if (bookId != null) {
                    // 更新已有作品的藏本属性
                    val cv = ContentValues().apply {
                        put(COLUMN_BUY_CHANNEL, buyChannel)
                        put(COLUMN_SHELF_LOCATION, shelfLocation)
                        put(COLUMN_BINDING_TYPE, bindingType)
                        put(COLUMN_BUY_PRICE, buyPrice)
                    }
                    db.update(TABLE_BOOKS, cv, "$COLUMN_ID = ?", arrayOf(bookId.toString()))
                    return bookId
                } else {
                    val cv = ContentValues().apply {
                        put(COLUMN_TITLE, title)
                        put(COLUMN_AUTHOR, author)
                        put(COLUMN_CATEGORY, category)
                        put(COLUMN_STATUS, status)
                        put(COLUMN_MEDIA_TYPE, mediaType)
                        put(COLUMN_SHORT_COMMENT, shortComment)
                        put(COLUMN_REVIEW, review)
                        put(COLUMN_RATING, rating)
                        put(COLUMN_TAGS, JSONArray(tags).toString())
                        put(COLUMN_COVER_URL, coverUrl)
                        put(COLUMN_START_DATE, "2026-06-01")
                        put(COLUMN_FINISH_DATE, "2026-06-15")
                        put(COLUMN_BUY_CHANNEL, buyChannel)
                        put(COLUMN_SHELF_LOCATION, shelfLocation)
                        put(COLUMN_BINDING_TYPE, bindingType)
                        put(COLUMN_BUY_PRICE, buyPrice)
                        put(COLUMN_CREATED_AT, now)
                        put(COLUMN_UPDATED_AT, now)
                        put(COLUMN_IS_DELETED, 0)
                    }
                    return db.insert(TABLE_BOOKS, null, cv)
                }
            }

            fun populateForBook(
                bookId: Long,
                depth: Double, artistry: Double, emotion: Double, logic: Double, diff: Double, heal: Double,
                characters: List<Triple<String, String, String>>, // name, role, desc
                outlines: List<Triple<Int, String, String>>, // order, title, summary
                locations: List<Triple<String, String, String>>, // name, type, desc
                sessions: List<Pair<Int, String>>, // duration, pages
                quotes: List<Pair<String, String>>, // content, page
            ) {
                val now = currentTimestamp()

                // 心智评分
                val mindCv = ContentValues().apply {
                    put(COLUMN_BOOK_ID, bookId)
                    put(COLUMN_DEPTH_SCORE, depth)
                    put(COLUMN_ARTISTRY_SCORE, artistry)
                    put(COLUMN_EMOTION_SCORE, emotion)
                    put(COLUMN_LOGIC_SCORE, logic)
                    put(COLUMN_DIFFICULTY_SCORE, diff)
                    put(COLUMN_HEALING_SCORE, heal)
                    put(COLUMN_UPDATED_AT, now)
                }
                db.insertWithOnConflict(TABLE_BOOK_MINDPRINTS, null, mindCv, SQLiteDatabase.CONFLICT_REPLACE)

                // 角色谱
                val charCount = db.query(TABLE_BOOK_CHARACTERS, arrayOf("COUNT(*)"), "$COLUMN_BOOK_ID = ? AND $COLUMN_IS_DELETED = 0", arrayOf(bookId.toString()), null, null, null).use {
                    if (it.moveToFirst()) it.getInt(0) else 0
                }
                if (charCount == 0) {
                    characters.forEach { (name, role, desc) ->
                        val cv = ContentValues().apply {
                            put(COLUMN_BOOK_ID, bookId)
                            put(COLUMN_NAME, name)
                            put(COLUMN_ROLE_TITLE, role)
                            put(COLUMN_AVATAR_EMOJI, when {
                                name.contains("小王子") -> "👑"
                                name.contains("玫瑰") -> "🌹"
                                name.contains("狐狸") -> "🦊"
                                name.contains("叶文洁") -> "🔭"
                                name.contains("汪淼") -> "👓"
                                name.contains("史强") -> "👮"
                                name.contains("布恩迪亚") -> "👴"
                                else -> "👤"
                            })
                            put(COLUMN_DESCRIPTION, desc)
                            put(COLUMN_CREATED_AT, now)
                            put(COLUMN_IS_DELETED, 0)
                        }
                        db.insert(TABLE_BOOK_CHARACTERS, null, cv)
                    }
                }

                // 章节大纲
                val outlineCount = db.query(TABLE_BOOK_OUTLINES, arrayOf("COUNT(*)"), "$COLUMN_BOOK_ID = ? AND $COLUMN_IS_DELETED = 0", arrayOf(bookId.toString()), null, null, null).use {
                    if (it.moveToFirst()) it.getInt(0) else 0
                }
                if (outlineCount == 0) {
                    outlines.forEach { (order, title, summary) ->
                        val cv = ContentValues().apply {
                            put(COLUMN_BOOK_ID, bookId)
                            put(COLUMN_CHAPTER_ORDER, order)
                            put(COLUMN_TITLE, title)
                            put(COLUMN_SUMMARY, summary)
                            put(COLUMN_CREATED_AT, now)
                            put(COLUMN_IS_DELETED, 0)
                        }
                        db.insert(TABLE_BOOK_OUTLINES, null, cv)
                    }
                }

                // 空间地标
                val locCount = db.query(TABLE_BOOK_LOCATIONS, arrayOf("COUNT(*)"), "$COLUMN_BOOK_ID = ? AND $COLUMN_IS_DELETED = 0", arrayOf(bookId.toString()), null, null, null).use {
                    if (it.moveToFirst()) it.getInt(0) else 0
                }
                if (locCount == 0) {
                    locations.forEach { (name, type, desc) ->
                        val cv = ContentValues().apply {
                            put(COLUMN_BOOK_ID, bookId)
                            put(COLUMN_NAME, name)
                            put(COLUMN_LOCATION_TYPE, type)
                            put(COLUMN_DESCRIPTION, desc)
                            put(COLUMN_CREATED_AT, now)
                            put(COLUMN_IS_DELETED, 0)
                        }
                        db.insert(TABLE_BOOK_LOCATIONS, null, cv)
                    }
                }

                // 专注打卡
                val sessionCount = db.query(TABLE_READING_SESSIONS, arrayOf("COUNT(*)"), "$COLUMN_BOOK_ID = ? AND $COLUMN_IS_DELETED = 0", arrayOf(bookId.toString()), null, null, null).use {
                    if (it.moveToFirst()) it.getInt(0) else 0
                }
                if (sessionCount == 0) {
                    sessions.forEach { (duration, pages) ->
                        val cv = ContentValues().apply {
                            put(COLUMN_BOOK_ID, bookId)
                            put(COLUMN_DURATION_MINUTES, duration)
                            put(COLUMN_PAGES_READ, pages)
                            put(COLUMN_THOUGHT, "潜心专注阅读，沉浸在宏大与细腻的文字意境中。")
                            put(COLUMN_CREATED_AT, now)
                            put(COLUMN_IS_DELETED, 0)
                        }
                        db.insert(TABLE_READING_SESSIONS, null, cv)
                    }
                }

                // 经典金句
                val noteCount = db.query(TABLE_NOTES, arrayOf("COUNT(*)"), "$COLUMN_BOOK_ID = ? AND $COLUMN_IS_DELETED = 0", arrayOf(bookId.toString()), null, null, null).use {
                    if (it.moveToFirst()) it.getInt(0) else 0
                }
                if (noteCount == 0) {
                    quotes.forEach { (content, page) ->
                        val cv = ContentValues().apply {
                            put(COLUMN_BOOK_ID, bookId)
                            put(COLUMN_CONTENT, content)
                            put(COLUMN_NOTE_TYPE, "quote")
                            put(COLUMN_PAGE, page)
                            put(COLUMN_CREATED_AT, now)
                            put(COLUMN_UPDATED_AT, now)
                            put(COLUMN_IS_DELETED, 0)
                        }
                        db.insert(TABLE_NOTES, null, cv)
                    }
                }
            }

            // 1. 《小王子》
            val princeId = findOrInsertBook(
                title = "小王子",
                author = "圣埃克苏佩里",
                category = "文学名著",
                status = "finished",
                shortComment = "正因为你为你的玫瑰花费了时间，这才使你的玫瑰变得如此重要。",
                review = "这是一本写给所有曾经是小孩的大人的童话。它用最纯净的语言，道出了人世间最深刻的真理：爱是驯服与责任，唯有用心才能看清本质。",
                rating = 5.0,
                tags = listOf("童话", "治愈", "哲学", "经典"),
                coverUrl = "covers/bgm_470322_nAZAP.jpg",
                buyChannel = "上海独立书店 · 季风书园",
                shelfLocation = "书架第1层 · 治愈精神馆",
                bindingType = "精装全彩插图典藏本",
                buyPrice = 45.0,
            )
            populateForBook(
                bookId = princeId,
                depth = 9.2, artistry = 9.8, emotion = 10.0, logic = 7.5, diff = 2.0, heal = 10.0,
                characters = listOf(
                    Triple("小王子", "B-612星球守护者", "纯真执着的金发小男孩，游历星际寻找生命真谛"),
                    Triple("玫瑰花", "骄傲的初恋", "生长在B-612小行星上的娇艳花朵，有四根刺和虚荣的骄傲"),
                    Triple("狐狸", "智慧人生导师", "沙漠中的灵性生物，教会小王子什么是‘驯服’与‘责任’"),
                    Triple("飞行员", "孤独的大人知音", "迫降在撒哈拉沙漠的成年人，保留着童年看透蟒蛇吞大象的纯真眼光"),
                ),
                outlines = listOf(
                    Triple(1, "初遇与星际漫游", "飞行员迫降撒哈拉沙漠，遇到请求画羊的小王子，得知其来自B-612小行星"),
                    Triple(2, "国王与点灯人的荒谬行星", "小王子游历各小行星，见识了爱发号施令的国王、虚荣者与盲目忙碌的点灯人"),
                    Triple(3, "狐狸的秘密与爱的驯服", "在地球遇到五千朵相同的玫瑰而伤心，狐狸教会小王子爱的真谛与独一无二"),
                    Triple(4, "蛇的信约与重归星空", "为了对自己的玫瑰负责，小王子在沙漠中将肉身留在地球，灵魂重归星空"),
                ),
                locations = listOf(
                    Triple("🪐 B-612 小行星", "架空星际", "只有一间房子大的星球，拥有三座火山与一朵骄傲的玫瑰"),
                    Triple("🏜️ 撒哈拉大沙漠", "现实自然", "无边无际的金色沙海，飞行员迫降与奇遇之地"),
                    Triple("🌹 地球玫瑰园", "现实景观", "盛开着五千朵一模一样红玫瑰的花园，打破幻觉认知"),
                ),
                sessions = listOf(
                    Pair(45, "P.1 ~ P.45"),
                    Pair(60, "P.46 ~ P.96"),
                ),
                quotes = listOf(
                    Pair("正因为你为你的玫瑰花费了时间，这才使你的玫瑰变得如此重要。", "85"),
                    Pair("所有的大人都曾经是小孩，虽然，只有少数的人记得。", "3"),
                    Pair("如果你说你在下午四点来，从三点开始，我就开始感到快乐了。", "82"),
                ),
            )

            // 2. 《百年孤独》
            val solitudeId = findOrInsertBook(
                title = "百年孤独",
                author = "加西亚·马尔克斯",
                category = "拉美文学",
                status = "finished",
                shortComment = "多年以后，面对行刑队，奥雷里亚诺·布恩迪亚上校将会回想起父亲带他去见识冰块的那个遥远的下午。",
                review = "魔幻现实主义的巅峰神作。七代人的宿命轮回，将人类无法摆脱的孤独、激情、荒诞与历史遗忘写到了极致。",
                rating = 5.0,
                tags = listOf("魔幻现实", "拉美", "家族史诗", "经典"),
                coverUrl = "covers/douban_s27237850.jpg",
                buyChannel = "京东自营 · 范晔译本",
                shelfLocation = "书架第2层 · 拉美魔幻现实",
                bindingType = "精装布面烫金",
                buyPrice = 59.8,
            )
            populateForBook(
                bookId = solitudeId,
                depth = 10.0, artistry = 9.8, emotion = 9.0, logic = 8.8, diff = 7.5, heal = 6.0,
                characters = listOf(
                    Triple("何塞·阿尔卡蒂奥·布恩迪亚", "马孔多缔造者", "狂热探求炼金术与科学的家族始祖，晚年被绑在栗树下"),
                    Triple("乌尔苏拉", "家族坚韧之母", "活过百岁维系着庞大家族运转的伟大女性，家族百年兴衰见证者"),
                    Triple("奥雷里亚诺·布恩迪亚上校", "传奇革命将领", "发动过32次武装起义，晚年在孤独中反复制作金小鱼"),
                    Triple("梅尔基亚德斯", "吉普赛预言智者", "带来磁铁手稿，预言了马孔多的兴起与被最后的飓风抹去"),
                ),
                outlines = listOf(
                    Triple(1, "马孔多的诞生与吉普赛魔术", "布恩迪亚夫妇穿过沼泽建立马孔多，世界初开时万物未命名"),
                    Triple(2, "三十二场内战与金小鱼", "上校转战南北看破虚无，在孤独中熔炼金小鱼度过余生"),
                    Triple(3, "香蕉公司的屠杀与漫长阴雨", "外来资本摧毁马孔多，三千四百名工人被枪杀，随后下了一场近五年的阴雨"),
                    Triple(4, "羊皮纸手稿与最后的飓风", "家族最后一人破译羊皮纸，飓风席卷马孔多将其从大地上彻底抹去"),
                ),
                locations = listOf(
                    Triple("🏡 马孔多 (Macondo)", "魔幻现实", "被沼泽与河流环绕的封闭市镇，见证布恩迪亚家族七代兴衰"),
                ),
                sessions = listOf(
                    Pair(50, "P.1 ~ P.60"),
                    Pair(75, "P.180 ~ P.260"),
                ),
                quotes = listOf(
                    Pair("多年以后，面对行刑队，奥雷里亚诺·布恩迪亚上校将会回想起父亲带他去见识冰块的那个遥远的下午。", "1"),
                    Pair("家族中的第一个人将被绑在树上，最后一个人正在被蚂蚁吃掉。", "356"),
                ),
            )

            // 3. 《三体》
            val threeBodyId = findOrInsertBook(
                title = "三体",
                author = "刘慈欣",
                category = "科幻小说",
                status = "finished",
                shortComment = "给岁月以文明，而不是给文明以岁月。",
                review = "中国科幻的巍峨丰碑。从红岸基地的第一声啼鸣到整个宇宙的黑暗森林法则，宏大的想象力与冷峻的文明思考令人叹为观止。",
                rating = 5.0,
                tags = listOf("硬核科幻", "宇宙文明", "硬科幻", "经典"),
                coverUrl = "covers/douban_s2768378.jpg",
                buyChannel = "科幻世界特约渠道",
                shelfLocation = "书架第1层 · 硬核科幻神作",
                bindingType = "精装硬壳纪念版",
                buyPrice = 52.0,
            )
            populateForBook(
                bookId = threeBodyId,
                depth = 9.8, artistry = 8.5, emotion = 8.8, logic = 10.0, diff = 6.8, heal = 4.5,
                characters = listOf(
                    Triple("叶文洁", "红岸统帅 / 执剑先祖", "目睹创伤后对人性绝望，向宇宙发出引向三体文明的第一封信号"),
                    Triple("汪淼", "纳米材料科学家", "幽灵倒计时见证者，进入三体VR游戏破译三体世界规律"),
                    Triple("史强 (大史)", "刑警队长 / 粗中有细的智者", "以‘虫子从来没有被真正消灭过’鼓舞人类斗志的草莽英雄"),
                ),
                outlines = listOf(
                    Triple(1, "红岸基地与宇宙初鸣", "叶文洁利用太阳能量镜面增益放大电波，向宇宙发射呼救信号"),
                    Triple(2, "幽灵倒计时与三体游戏", "汪淼眼前出现倒计时，通过纳米材料与VR游戏揭开三日凌空灾难"),
                    Triple(3, "古筝行动与智子封锁", "纳米飞刃切开审判日号截获三体信息，得知智子已到达地球封锁基础科学"),
                ),
                locations = listOf(
                    Triple("📡 红岸基地", "历史科研", "位于大兴安岭雷达峰的绝密国防科考基地，拥有巨大抛物面天线"),
                    Triple("🌌 半人马座α三星系统", "硬核科幻", "三颗恒星无规则运转的混沌地狱，乱纪元与恒纪元残酷交替"),
                ),
                sessions = listOf(
                    Pair(60, "P.1 ~ P.80"),
                    Pair(90, "P.200 ~ P.280"),
                ),
                quotes = listOf(
                    Pair("给岁月以文明，而不是给文明以岁月。", "218"),
                    Pair("不要回答！不要回答！不要回答！", "176"),
                    Pair("弱小和无知不是生存的障碍，傲慢才是。", "190"),
                ),
            )

            // 4. 《新世纪福音战士：终》 (番剧 / 动漫)
            val evaId = findOrInsertBook(
                title = "新世纪福音战士：终",
                author = "庵野秀明 · Khara",
                category = "神作番剧",
                status = "finished",
                shortComment = "不能逃避，面对人与人之间的AT力场，向所有的福音战士告别，再见所有的Evangelion。",
                review = "跨越四分之一个世纪的青春终章。庵野秀明用最真诚的成年人笔触，打破了虚幻的避难所，教我们走出忧郁，拥抱真实的人间与现实世界。",
                rating = 5.0,
                tags = listOf("神作番剧", "机甲科幻", "哲学心智", "治愈成长"),
                coverUrl = "covers/bgm_29883_jQ4Hz.jpg",
                buyChannel = "Bilibili 番剧 · 正版特装",
                shelfLocation = "馆藏第3层 · 经典番剧回廊",
                bindingType = "BD 蓝光典藏全集",
                buyPrice = 128.0,
                mediaType = "anime",
            )
            populateForBook(
                bookId = evaId,
                depth = 9.9, artistry = 9.6, emotion = 9.8, logic = 8.5, diff = 6.0, heal = 9.5,
                characters = listOf(
                    Triple("碇真嗣", "初号机适格者", "背负巨大心理创伤的少年，历经三次冲击与补完，最终选择走出孤独拥抱现实"),
                    Triple("绫波丽", "零号机驾驶员 / 灵魂之源", "人造灵魂与神性容器，在第三村体验了人间烟火与劳作温暖的无垢少女"),
                    Triple("式波·明日香", "二号机驾驶员 / 骄傲的战士", "用坚硬外壳包裹脆弱自尊的王牌驾驶员，在绝境中完成自我和解"),
                ),
                outlines = listOf(
                    Triple(1, "第三村的生活与人间烟火", "真嗣在废墟后的避难村落休养，黑丽体验耕种与情感，真嗣逐渐走出绝望"),
                    Triple(2, "最终作战：大和号进发", "WILLE舰队驶向南极中心，与NERV终极机体展开悲壮决战"),
                    Triple(3, "心之补完与再见所有EVA", "真嗣在意识宇宙与父亲碇源堂对谈解开心结，重塑没有EVA的新现实世界"),
                ),
                locations = listOf(
                    Triple("🌾 第三村 (Village 3)", "末世田园", "废墟世界中充满人情味的幸存者村落，木质电车与麦田"),
                    Triple("🌊 巴黎塞纳河畔 / 新世界", "现实人间", "脱去特摄战斗服后的现实车站，拥抱阳光与奔跑的街道"),
                ),
                sessions = listOf(
                    Pair(155, "全剧完结"),
                ),
                quotes = listOf(
                    Pair("不能逃避，不能逃避……只要活着，哪里都是天堂。", "全篇"),
                    Pair("再见了，所有的福音战士 (Neon Genesis)。", "终幕"),
                ),
            )
        }
    }

    /** 高频展示场景用：优先命中内存缓存；任何书籍写操作都会使其失效 */
}
