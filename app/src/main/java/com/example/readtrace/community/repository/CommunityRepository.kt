package com.example.readtrace.community.repository

import android.content.Context
import com.example.readtrace.community.model.CommunityComment
import com.example.readtrace.community.model.CommunityExhibition
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.model.Book
import com.example.readtrace.model.BookStatus
import com.example.readtrace.model.MediaType
import com.example.readtrace.sync.CloudSyncEngine
import com.example.readtrace.util.ContentRepoClient
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

object CommunityRepository {
    private val memoryExhibitions = mutableListOf<CommunityExhibition>()
    private val memoryComments = mutableMapOf<String, MutableList<CommunityComment>>()
    private var isInitialized = false
    private var userDataRestored = false
    private val SEED_COMMENT_IDS = setOf("c-1", "c-2", "c-3")

    // ===== 用户行为持久化（P38-G4）：点赞/留言/发布展厅落 SharedPreferences，进程重启不再丢失 =====
    private const val PREFS_NAME = "readtrace_community_user"
    private const val KEY_LIKED = "liked_exhibition_ids"
    private const val KEY_COMMENTS = "user_comments"
    private const val KEY_PUBLISHED = "published_exhibitions"
    const val USER_EXHIBITION_PREFIX = "user-"

    fun isUserExhibition(exhibitionId: String): Boolean = exhibitionId.startsWith(USER_EXHIBITION_PREFIX)

    fun isUserComment(commentId: String): Boolean = commentId !in SEED_COMMENT_IDS

    private var appContext: Context? = null

    private fun userPrefs(context: Context? = null): android.content.SharedPreferences? =
        (appContext ?: context?.applicationContext?.also { appContext = it })
            ?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun ensureLoaded(context: Context) {
        if (appContext == null) appContext = context.applicationContext
        if (!isInitialized) {
            ensureSeedData()
        }
        if (!userDataRestored) {
            restoreUserData(appContext)
        }
    }

    @Synchronized
    fun getLikedExhibitionIds(context: Context): Set<String> {
        ensureLoaded(context)
        return memoryExhibitions.filter { it.isLiked }.map { it.id }.toSet()
    }

    @Synchronized
    fun applySyncedLikes(context: Context, likedIds: Set<String>) {
        ensureLoaded(context)
        memoryExhibitions.forEach { ex -> ex.isLiked = ex.id in likedIds }
        val prefs = userPrefs(context) ?: return
        prefs.edit().putStringSet(KEY_LIKED, likedIds.toSet()).apply()
    }

    @Synchronized
    fun getUserPublishedExhibitions(context: Context): List<CommunityExhibition> {
        ensureLoaded(context)
        return memoryExhibitions.filter { it.id.startsWith(USER_EXHIBITION_PREFIX) }.toList()
    }

    @Synchronized
    fun upsertSyncedExhibition(context: Context, exhibition: CommunityExhibition) {
        ensureLoaded(context)
        val idx = memoryExhibitions.indexOfFirst { it.id == exhibition.id }
        if (idx >= 0) {
            val prev = memoryExhibitions[idx]
            memoryExhibitions[idx] = exhibition.copy(
                isLiked = prev.isLiked,
                commentCount = maxOf(prev.commentCount, exhibition.commentCount),
            )
        } else {
            memoryExhibitions.add(0, exhibition)
        }
        persistPublished(context)
    }

    @Synchronized
    fun removeSyncedExhibition(context: Context, exhibitionId: String): Boolean {
        ensureLoaded(context)
        val removed = memoryExhibitions.removeAll { it.id == exhibitionId && it.id.startsWith(USER_EXHIBITION_PREFIX) }
        if (removed) persistPublished(context)
        return removed
    }

    @Synchronized
    fun getUserComments(context: Context): List<CommunityComment> {
        ensureLoaded(context)
        return memoryComments.values.flatten().filter { it.id !in SEED_COMMENT_IDS }
    }

    @Synchronized
    fun upsertSyncedComment(context: Context, comment: CommunityComment) {
        ensureLoaded(context)
        val list = memoryComments.getOrPut(comment.exhibitionId) { mutableListOf() }
        val idx = list.indexOfFirst { it.id == comment.id }
        if (idx >= 0) {
            list[idx] = comment
        } else {
            list.add(0, comment)
            getExhibitionById(comment.exhibitionId)?.let { it.commentCount += 1 }
        }
        persistComments(context)
    }

    @Synchronized
    fun removeSyncedComment(context: Context, commentId: String): Boolean {
        ensureLoaded(context)
        var removed = false
        memoryComments.values.forEach { list ->
            if (list.removeAll { it.id == commentId && it.id !in SEED_COMMENT_IDS }) {
                removed = true
            }
        }
        if (removed) persistComments(context)
        return removed
    }

    fun getExhibitions(category: String = "全部", query: String = ""): List<CommunityExhibition> {
        ensureSeedData()
        return memoryExhibitions.filter { exhibition ->
            val matchCategory = category == "全部" || exhibition.tags.contains(category) ||
                    exhibition.curatedBooks.any { it.category.equals(category, ignoreCase = true) }
            val matchQuery = query.isBlank() ||
                    exhibition.title.contains(query, ignoreCase = true) ||
                    exhibition.authorName.contains(query, ignoreCase = true) ||
                    exhibition.themeDescription.contains(query, ignoreCase = true) ||
                    exhibition.curatedBooks.any { it.title.contains(query, ignoreCase = true) || (it.author?.contains(query, ignoreCase = true) == true) }
            matchCategory && matchQuery
        }
    }

    fun getFeaturedExhibitions(): List<CommunityExhibition> {
        ensureSeedData()
        return memoryExhibitions.sortedByDescending { it.likeCount }.take(5)
    }

    fun getExhibitionById(id: String): CommunityExhibition? {
        ensureSeedData()
        return memoryExhibitions.firstOrNull { it.id == id }
    }

    /**
     * 点亮 / 取消共鸣。
     *
     * V3：**不再改动 [CommunityExhibition.likeCount]**——该字段语义是编辑部推荐指数，
     * 不应被单个用户的行为影响；用户的共鸣只是一个布尔状态。
     * 这样「数字」与「状态」彻底分离，页面上不再出现无法溯源的社交证明数字。
     */
    fun toggleLike(id: String, context: Context? = null): Boolean {
        val exhibition = getExhibitionById(id) ?: return false
        exhibition.isLiked = !exhibition.isLiked
        persistLikes(context)
        (context?.applicationContext ?: appContext)?.let { CloudSyncEngine.notifyLocalDataChanged(it) }
        return exhibition.isLiked
    }

    fun getComments(exhibitionId: String): List<CommunityComment> {
        ensureSeedData()
        return memoryComments[exhibitionId] ?: emptyList()
    }

    fun addComment(exhibitionId: String, userName: String, content: String, context: Context? = null): CommunityComment {
        val now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        val comment = CommunityComment(
            id = UUID.randomUUID().toString(),
            exhibitionId = exhibitionId,
            userName = userName.ifBlank { "本地访客" },
            userAvatar = listOf("叶", "星", "灯", "海", "月", "枭", "画").random(),
            content = content,
            createdAt = now,
        )
        memoryComments.getOrPut(exhibitionId) { mutableListOf() }.add(0, comment)
        // 同步递增展厅留言计数（此前恒为种子值，P38-G4 顺带修复）
        getExhibitionById(exhibitionId)?.let { it.commentCount += 1 }
        persistComments(context)
        (context?.applicationContext ?: appContext)?.let { CloudSyncEngine.notifyLocalDataChanged(it) }
        return comment
    }

    fun publishExhibition(
        authorName: String,
        authorAvatar: String,
        title: String,
        description: String,
        books: List<Book>,
        tags: List<String>,
        featuredTheme: String,
        context: Context? = null,
    ): CommunityExhibition {
        val now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        val exhibition = CommunityExhibition(
            id = USER_EXHIBITION_PREFIX + UUID.randomUUID().toString(),
            authorName = authorName.ifBlank { "本地访客" },
            authorAvatar = authorAvatar.ifBlank { "枭" },
            title = title,
            themeDescription = description,
            curatedBooks = books,
            tags = tags,
            likeCount = 1,
            isLiked = true,
            commentCount = 0,
            createdAt = now,
            featuredTheme = featuredTheme,
        )
        memoryExhibitions.add(0, exhibition)
        persistPublished(context)
        (context?.applicationContext ?: appContext)?.let { CloudSyncEngine.notifyLocalDataChanged(it) }
        return exhibition
    }

    /**
     * 将社区展厅中的书籍一键转存导入到本地 SQLite 数据库
     */
    fun saveBookToLocalShelf(context: Context, book: Book): Boolean {
        val helper = BookDatabaseHelper.getInstance(context)
        val copy = book.copy(
            id = 0,
            status = BookStatus.WISHLIST,
            coverUrl = null, // 转存到本地保留元数据
            createdAt = "",
            updatedAt = "",
        )
        return helper.insertBook(copy) > 0
    }

    private fun ensureSeedData() {
        if (isInitialized) return
        isInitialized = true

        val booksGroup1 = listOf(
            Book(id = 101, title = "小王子", author = "圣埃克苏佩里", category = "哲学", rating = 9.8, status = BookStatus.FINISHED, shortComment = "正因为你在玫瑰上耗费的时间，才使你的玫瑰变得如此重要。", review = "一部关于爱、驯服与生命责任的永恒诗篇。"),
            Book(id = 102, title = "月亮与六便士", author = "毛姆", category = "小说", rating = 9.2, status = BookStatus.FINISHED, shortComment = "满地都是六便士，他却抬头看见了月亮。", review = "对纯粹艺术狂热的最残酷也是最壮丽的白描。"),
            Book(id = 103, title = "局外人", author = "阿尔贝·加缪", category = "哲学", rating = 9.5, status = BookStatus.FINISHED, shortComment = "今天，妈妈死了。也许是昨天，我不知道。", review = "直面存在的荒谬，并在阳光与虚无中保持纯粹诚实。"),
        )

        val booksGroup2 = listOf(
            Book(id = 201, title = "1984", author = "乔治·奥威尔", category = "科幻", rating = 9.7, status = BookStatus.FINISHED, shortComment = "谁控制了过去，谁就控制了未来；谁控制了现在，谁就控制了过去。", review = "思想禁锢与权力极权的深刻警世预言。"),
            Book(id = 202, title = "动物农场", author = "乔治·奥威尔", category = "小说", rating = 9.6, status = BookStatus.FINISHED, shortComment = "所有动物生来平等，但有些动物比其他动物更平等。", review = "极其辛辣而凝练的寓言讽刺文学巅峰。"),
            Book(id = 203, title = "鼠疫", author = "阿尔贝·加缪", category = "哲学", rating = 9.3, status = BookStatus.FINISHED, shortComment = "对抗瘟疫的唯一方式，就是诚实。", review = "在不可抗拒的灾难中，普通人彼此扶持的坚韧与尊严。"),
        )

        val booksGroup3 = listOf(
            Book(id = 301, title = "白夜行", author = "东野圭吾", category = "悬疑", rating = 9.5, status = BookStatus.FINISHED, shortComment = "我的天空里没有太阳，总是黑夜，但并不暗，因为有东西代替了太阳。", review = "两个人之间长达十九年的阴影与纠缠。"),
            Book(id = 302, title = "解忧杂货店", author = "东野圭吾", category = "治愈", rating = 9.1, status = BookStatus.FINISHED, shortComment = "如果把你的地图比作一张白纸，那么你才可以随心所欲地描绘任何壮丽的地图。", review = "跨越三十年的时空信箱，温暖人心的善良回响。"),
            Book(id = 303, title = "人间失格", author = "太宰治", category = "随笔", rating = 8.8, status = BookStatus.FINISHED, shortComment = "回首往事，我的一生充斥着可耻的记忆。在这个世间，唯一可以称得上真理的，是一切都会过去的。", review = "对脆弱心灵的极致解剖。"),
        )

        val booksGroup4 = listOf(
            Book(id = 401, title = "活着", author = "余华", category = "历史", rating = 9.6, status = BookStatus.FINISHED, shortComment = "人是为了活着本身而活着的，而不是为了活着之外的任何事物所活着。", review = "苦难中生生不息的中国民间生命力。"),
            Book(id = 402, title = "老人与海", author = "海明威", category = "小说", rating = 9.4, status = BookStatus.FINISHED, shortComment = "一个人并不是生来要给打败的，你尽可以消灭他，可就是打不败他。", review = "极简文字下的尊严与韧性。"),
        )

        memoryExhibitions.add(
            CommunityExhibition(
                id = "ex-001",
                authorName = "林间",
                authorAvatar = "星",
                title = "荒谬与微光：存在主义思想展台",
                themeDescription = "精选加缪、圣埃克苏佩里与毛姆的代表作。在荒谬的世界中寻得内心的平静与热爱。",
                curatedBooks = booksGroup1,
                tags = listOf("哲学", "经典", "存在主义"),
                likeCount = 92,
                isLiked = false,
                commentCount = 2,
                createdAt = "2026-08-20 18:30",
                featuredTheme = "星空漫想",
            )
        )

        memoryExhibitions.add(
            CommunityExhibition(
                id = "ex-002",
                authorName = "墨白",
                authorAvatar = "灯",
                title = "警世寓言：反乌托邦与群体反思",
                themeDescription = "奥威尔与加缪笔下的极权预言与人道抗争，让人在沉思中保持清醒。",
                curatedBooks = booksGroup2,
                tags = listOf("科幻", "小说", "思辨"),
                likeCount = 88,
                isLiked = false,
                commentCount = 0,
                createdAt = "2026-08-21 14:15",
                featuredTheme = "暖木书房",
            )
        )

        memoryExhibitions.add(
            CommunityExhibition(
                id = "ex-003",
                authorName = "秋水",
                authorAvatar = "叶",
                title = "东野圭吾的白夜与暖阳",
                themeDescription = "从极致黑暗的《白夜行》到极致治愈的《解忧杂货店》，探索人性的两极。",
                curatedBooks = booksGroup3,
                tags = listOf("悬疑", "治愈", "小说"),
                likeCount = 95,
                isLiked = false,
                commentCount = 1,
                createdAt = "2026-08-22 09:40",
                featuredTheme = "禅意绿洲",
            )
        )

        memoryExhibitions.add(
            CommunityExhibition(
                id = "ex-004",
                authorName = "阿海",
                authorAvatar = "海",
                title = "韧性与生生不息：大地上的搏击",
                themeDescription = "从富贵到圣地亚哥，看普通生命如何在命运巨浪中活出不屈尊严。",
                curatedBooks = booksGroup4,
                tags = listOf("历史", "经典", "小说"),
                likeCount = 84,
                isLiked = false,
                commentCount = 0,
                createdAt = "2026-08-23 10:20",
                featuredTheme = "星空漫想",
            )
        )

        memoryComments["ex-001"] = mutableListOf(
            CommunityComment("c-1", "ex-001", "阿川", "川", "这个书单整理得不错，已把《局外人》加入书架。", "2026-08-20 19:10"),
            CommunityComment("c-2", "ex-001", "林间", "星", "加缪和圣埃克苏佩里放在一起很合适。", "2026-08-21 08:30"),
        )
        memoryComments["ex-003"] = mutableListOf(
            CommunityComment("c-3", "ex-003", "晚风", "月", "白夜行的短评很贴切，“我的天空里没有太阳，但并不暗”。", "2026-08-22 11:05"),
        )

        restoreUserData()
    }

    // ===== V0 远端内容合并（「仓库即 CMS」）=====

    /** 已应用的远端内容版本号（用于跳过无变更的重复合并） */
    private const val KEY_REMOTE_VERSION = "applied_remote_version"

    /**
     * **后台线程**：从内容仓库拉取展厅 JSON。
     *
     * 本方法只做网络与解析，**绝不触碰内存列表**——合并被刻意拆到
     * [applyRemoteExhibitions] 并在主线程执行，避免与渲染线程并发修改 `memoryExhibitions`。
     *
     * @return 远端与缓存都不可用时返回 null（调用方保持内置种子不变，即断网冷启动正常）
     */
    fun fetchRemoteExhibitionsSync(context: Context, forceRefresh: Boolean = false): JSONObject? =
        ContentRepoClient.fetchJsonSync(context, ContentRepoClient.PATH_EXHIBITIONS, forceRefresh)

    /**
     * **主线程**：把远端内容合并进内存列表。
     *
     * 降级行为：远端不可用（root 为 null）或版本未推进时直接返回 false，
     * 展厅列表保持内置种子 / 磁盘缓存不变。
     *
     * @param forceRefresh 用户主动强刷时传 true，跳过版本号判断
     * @return true 表示本次确实应用了远端内容
     */
    fun applyRemoteExhibitions(
        root: JSONObject?,
        context: Context? = null,
        forceRefresh: Boolean = false,
    ): Boolean {
        if (root == null) return false
        ensureSeedData()

        val remoteVersion = ContentRepoClient.versionOf(root)
        val prefs = userPrefs(context)
        val appliedVersion = prefs?.getInt(KEY_REMOTE_VERSION, 0) ?: 0

        // 版本未推进且非强刷 → 无更新，省去一次合并
        if (!forceRefresh && remoteVersion in 1..appliedVersion) return false

        if (!mergeRemote(root)) return false

        runCatching { prefs?.edit()?.putInt(KEY_REMOTE_VERSION, remoteVersion)?.apply() }
        return true
    }

    /**
     * 把远端展厅合并进内存列表。
     *
     * **合并规则（本地用户状态优先，绝不被远端冲掉）**：
     * - 按 `id` 匹配命中的展厅，**只取远端的内容字段**（标题 / 描述 / 书籍 / 标签 / 封面主题），
     *   用户状态按下述方式保留：
     *   · `isLiked` 原样保留（用户的共鸣状态）
     *   · `likeCount` **直接取远端值** —— V3 起它是编辑部推荐指数，与用户行为无关
     *   · `commentCount` = max(远端值, 本地值)，保证用户留言计数不因合并而回退
     * - 远端未收录、且非用户自发布的展厅**保留**——内容只增不减，
     *   避免远端内容不完整导致展厅凭空消失
     * - 用户自发布展厅（`user-` 前缀）**永不参与合并**，始终置顶
     *
     * @return true 表示确实产生了合并
     */
    private fun mergeRemote(root: JSONObject): Boolean {
        val arr = root.optJSONArray("exhibitions") ?: return false
        if (arr.length() == 0) return false

        val remoteList = mutableListOf<CommunityExhibition>()
        for (i in 0 until arr.length()) {
            runCatching {
                arr.optJSONObject(i)?.let { remoteList.add(parseExhibition(it)) }
            }
        }
        if (remoteList.isEmpty()) return false

        val existingById = memoryExhibitions.associateBy { it.id }
        val remoteIds = remoteList.mapTo(HashSet()) { it.id }

        val merged = remoteList.map { remote ->
            val local = existingById[remote.id]
            if (local == null) {
                remote
            } else {
                remote.copy(
                    isLiked = local.isLiked,
                    // V3：likeCount 已是编辑部推荐指数，与用户状态无关，直接取远端值
                    commentCount = maxOf(remote.commentCount, local.commentCount),
                )
            }
        }

        val userPublished = memoryExhibitions.filter { it.id.startsWith(USER_EXHIBITION_PREFIX) }
        val localOnly = memoryExhibitions.filter {
            it.id !in remoteIds && !it.id.startsWith(USER_EXHIBITION_PREFIX)
        }

        memoryExhibitions.clear()
        memoryExhibitions.addAll(userPublished + merged + localOnly)
        return true
    }

    // ===== 持久化实现 =====

    private fun restoreUserData(context: Context? = null) {
        if (userDataRestored) return
        val prefs = userPrefs(context) ?: return
        userDataRestored = true
        // 1. 点赞状态回放
        val liked = prefs.getStringSet(KEY_LIKED, emptySet()) ?: emptySet()
        if (liked.isNotEmpty()) {
            memoryExhibitions.forEach { ex ->
                // V3：只恢复布尔状态。likeCount 是编辑部推荐指数，不随用户行为变化
                if (ex.id in liked) ex.isLiked = true
            }
        }
        // 2. 用户发布的展厅回放（user- 前缀，去重避免重复追加）
        prefs.getString(KEY_PUBLISHED, null)?.let { json ->
            runCatching {
                val arr = JSONArray(json)
                for (i in 0 until arr.length()) {
                    runCatching {
                        val ex = parseExhibition(arr.getJSONObject(i))
                        if (memoryExhibitions.none { it.id == ex.id }) {
                            memoryExhibitions.add(0, ex)
                        }
                    }
                }
            }
        }
        // 3. 用户留言回放（按 id 去重，跳过种子评论）
        prefs.getString(KEY_COMMENTS, null)?.let { json ->
            runCatching {
                val arr = JSONArray(json)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val commentId = obj.optString("id")
                    if (commentId.isBlank() || commentId in SEED_COMMENT_IDS) continue
                    val exId = obj.optString("exhibitionId")
                    val list = memoryComments.getOrPut(exId) { mutableListOf() }
                    if (list.none { it.id == commentId }) {
                        list.add(
                            CommunityComment(
                                id = commentId,
                                exhibitionId = exId,
                                userName = obj.optString("userName"),
                                userAvatar = obj.optString("userAvatar"),
                                content = obj.optString("content"),
                                createdAt = obj.optString("createdAt"),
                            ),
                        )
                    }
                }
            }
        }
    }

    private fun persistLikes(context: Context? = null) {
        val prefs = userPrefs(context) ?: return
        prefs.edit().putStringSet(KEY_LIKED, memoryExhibitions.filter { it.isLiked }.map { it.id }.toSet()).apply()
    }

    private fun persistComments(context: Context? = null) {
        val prefs = userPrefs(context) ?: return
        val arr = JSONArray()
        memoryComments.values.forEach { list ->
            list.forEach { c ->
                if (c.id !in SEED_COMMENT_IDS) arr.put(commentToJson(c))
            }
        }
        prefs.edit().putString(KEY_COMMENTS, arr.toString()).apply()
    }

    private fun persistPublished(context: Context? = null) {
        val prefs = userPrefs(context) ?: return
        val arr = JSONArray()
        memoryExhibitions.filter { it.id.startsWith(USER_EXHIBITION_PREFIX) }.forEach { arr.put(exhibitionToJson(it)) }
        prefs.edit().putString(KEY_PUBLISHED, arr.toString()).apply()
    }

    private fun commentToJson(c: CommunityComment) = JSONObject().apply {
        put("id", c.id)
        put("exhibitionId", c.exhibitionId)
        put("userName", c.userName)
        put("userAvatar", c.userAvatar)
        put("content", c.content)
        put("createdAt", c.createdAt)
    }

    private fun exhibitionToJson(e: CommunityExhibition) = JSONObject().apply {
        put("id", e.id)
        put("authorName", e.authorName)
        put("authorAvatar", e.authorAvatar)
        put("title", e.title)
        put("themeDescription", e.themeDescription)
        put("tags", JSONArray(e.tags))
        put("likeCount", e.likeCount)
        put("isLiked", e.isLiked)
        put("commentCount", e.commentCount)
        put("createdAt", e.createdAt)
        put("featuredTheme", e.featuredTheme)
        val booksArr = JSONArray()
        e.curatedBooks.forEach { b ->
            booksArr.put(JSONObject().apply {
                put("id", b.id)
                put("title", b.title)
                put("author", b.author.orEmpty())
                put("category", b.category.orEmpty())
                if (b.rating != null) put("rating", b.rating)
                put("status", b.status.databaseValue)
                put("mediaType", b.mediaType.databaseValue)
                put("shortComment", b.shortComment.orEmpty())
                put("review", b.review.orEmpty())
            })
        }
        put("curatedBooks", booksArr)
    }

    private fun parseExhibition(obj: JSONObject): CommunityExhibition {
        val books = mutableListOf<Book>()
        obj.optJSONArray("curatedBooks")?.let { arr ->
            for (i in 0 until arr.length()) {
                val b = arr.getJSONObject(i)
                runCatching {
                    books.add(
                        Book(
                            id = b.optLong("id"),
                            title = b.optString("title"),
                            author = b.optString("author").takeIf { it.isNotEmpty() },
                            category = b.optString("category").takeIf { it.isNotEmpty() },
                            rating = if (b.has("rating") && !b.isNull("rating")) b.getDouble("rating") else null,
                            status = BookStatus.fromDatabaseValue(b.optString("status")),
                            mediaType = MediaType.fromDatabaseValue(b.optString("mediaType")),
                            shortComment = b.optString("shortComment").takeIf { it.isNotEmpty() },
                            review = b.optString("review").takeIf { it.isNotEmpty() },
                        ),
                    )
                }
            }
        }
        val tags = mutableListOf<String>()
        obj.optJSONArray("tags")?.let { arr ->
            for (i in 0 until arr.length()) tags.add(arr.optString(i))
        }
        return CommunityExhibition(
            id = obj.optString("id"),
            authorName = obj.optString("authorName"),
            authorAvatar = obj.optString("authorAvatar"),
            title = obj.optString("title"),
            themeDescription = obj.optString("themeDescription"),
            curatedBooks = books,
            tags = tags,
            likeCount = obj.optInt("likeCount", 1),
            isLiked = obj.optBoolean("isLiked", true),
            commentCount = obj.optInt("commentCount", 0),
            createdAt = obj.optString("createdAt"),
            featuredTheme = obj.optString("featuredTheme"),
        )
    }

    /** 仅用于本地单元测试隔离，重置单例内存与缓存上下文，避免跨测试类污染种子状态。 */
    @androidx.annotation.VisibleForTesting
    @Synchronized
    fun resetForTest() {
        memoryExhibitions.clear()
        memoryComments.clear()
        isInitialized = false
        userDataRestored = false
        appContext = null
    }
}
