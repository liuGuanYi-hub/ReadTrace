package com.example.readtrace.data

import android.content.Context
import android.util.Log
import com.example.readtrace.model.MediaType
import com.example.readtrace.util.AppExecutors
import com.example.readtrace.util.BidirectionalConceptHelper
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 全局概念与心智索引单例仓储 (ConceptIndexRepository)
 *
 * 维护全库「概念 -> 作品 ID」与「作品 ID -> 有序概念列表」的纯内存倒排索引：
 * - 结合显式 `[[概念]]`、作品标签/分类与笔记高频核心词无侵入自动归并，不改写用户笔记原文；
 * - 并发调用统一排入回调队列，数据库变更时通过 generation 代际号防止陈旧任务回写。
 */
object ConceptIndexRepository {

    private val isIndexed = AtomicBoolean(false)
    private val isIndexing = AtomicBoolean(false)
    private val indexGeneration = AtomicLong(0L)

    private val callbackLock = Any()
    private val pendingCallbacks = mutableListOf<(Map<String, Set<String>>) -> Unit>()

    // 概念 -> 关联的作品 ID 集合
    private val conceptToWorkIds = ConcurrentHashMap<String, MutableSet<String>>()
    // 作品 ID -> 按共鸣度排序的有序概念列表
    private val workIdToConcepts = ConcurrentHashMap<String, List<String>>()
    // 概念 -> 显式写了 [[概念]] 的作品 ID 集合
    private val explicitConceptWorks = ConcurrentHashMap<String, Set<String>>()
    // 作品 ID -> 媒介类型（用于计算跨媒介共鸣度）
    private val mediaByWorkId = ConcurrentHashMap<String, MediaType>()

    /** 确保全局概念索引已就绪（后台异步构建或直接复用缓存） */
    fun ensureIndexedAsync(context: Context, onComplete: ((Map<String, Set<String>>) -> Unit)? = null) {
        if (isIndexed.get()) {
            onComplete?.invoke(conceptToWorkIds)
            return
        }
        if (onComplete != null) {
            synchronized(callbackLock) {
                if (isIndexed.get()) {
                    onComplete.invoke(conceptToWorkIds)
                    return
                }
                pendingCallbacks.add(onComplete)
            }
        }

        if (!isIndexing.compareAndSet(false, true)) return

        val appContext = context.applicationContext
        AppExecutors.io.execute {
            val startGeneration = indexGeneration.get()
            try {
                val db = BookDatabaseHelper.getInstance(appContext)
                val books = db.getCachedBooks().filter { !it.isDeleted }
                val notesByBookId = db.getAllNoteContents()

                val inputs = books.map { b ->
                    val notes = notesByBookId[b.id].orEmpty()
                    BidirectionalConceptHelper.WorkConceptInput(
                        workId = b.id.toString(),
                        mediaType = b.mediaType,
                        category = b.category,
                        tags = b.tags,
                        texts = listOfNotNull(b.shortComment, b.review) + notes,
                    )
                }
                val result = BidirectionalConceptHelper.buildAutoConceptIndex(inputs)

                // 若建索引期间发生写库失效，则丢弃陈旧结果，等待下次重建
                if (indexGeneration.get() == startGeneration) {
                    conceptToWorkIds.clear()
                    workIdToConcepts.clear()
                    explicitConceptWorks.clear()
                    mediaByWorkId.clear()

                    books.forEach { mediaByWorkId[it.id.toString()] = it.mediaType }
                    result.conceptToWorkIds.forEach { (concept, ids) ->
                        conceptToWorkIds[concept] = ConcurrentHashMap.newKeySet<String>().apply { addAll(ids) }
                    }
                    result.workIdToConcepts.forEach { (workId, concepts) ->
                        workIdToConcepts[workId] = concepts
                    }
                    result.explicitConceptWorks.forEach { (concept, ids) ->
                        explicitConceptWorks[concept] = ids
                    }
                    isIndexed.set(true)
                }
            } catch (e: Exception) {
                Log.e("ConceptIndexRepository", "Failed to build concept index", e)
            } finally {
                isIndexing.set(false)
                val callbacksToNotify = synchronized(callbackLock) {
                    val copy = pendingCallbacks.toList()
                    pendingCallbacks.clear()
                    copy
                }
                callbacksToNotify.forEach { it.invoke(conceptToWorkIds) }
            }
        }
    }

    /** 同步获取当前内存中的概念索引（如未建立返回空 Map） */
    fun getSnapshot(): Map<String, Set<String>> = conceptToWorkIds

    /** 获取某部作品包含的所有概念（保留共鸣优先级顺序） */
    fun getConceptsForWork(workId: String): Set<String> =
        workIdToConcepts[workId]?.let { LinkedHashSet(it) }.orEmpty()

    /** 获取某部作品最值得展示的概念摘要列表（显式优先，自动概念至少关联 1 部其他作品） */
    fun getRankedConceptsForWork(
        workId: String,
        limit: Int = 8,
    ): List<BidirectionalConceptHelper.ConceptNodeSummary> {
        val buildResult = BidirectionalConceptHelper.ConceptBuildResult(
            conceptToWorkIds = conceptToWorkIds,
            workIdToConcepts = workIdToConcepts,
            explicitConceptWorks = explicitConceptWorks,
        )
        return BidirectionalConceptHelper.getRankedConceptsForWork(
            workId = workId,
            result = buildResult,
            limit = limit,
            mediaByWorkId = mediaByWorkId,
        )
    }

    /** 获取引用了某概念的全部作品 ID 列表（支持排除指定作品自身） */
    fun getRelatedWorkIds(concept: String, excludeWorkId: String? = null): List<String> =
        conceptToWorkIds[concept].orEmpty().filter { it != excludeWorkId }

    /** 获取当前全库所有已识别的概念清单 */
    fun getAllConcepts(): Set<String> =
        conceptToWorkIds.keys

    /** 数据库产生写入/修改/删除时调用，失效当前缓存 */
    fun invalidate() {
        indexGeneration.incrementAndGet()
        isIndexed.set(false)
        conceptToWorkIds.clear()
        workIdToConcepts.clear()
        explicitConceptWorks.clear()
        mediaByWorkId.clear()
    }
}
