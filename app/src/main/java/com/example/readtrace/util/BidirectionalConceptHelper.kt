package com.example.readtrace.util

import com.example.readtrace.model.MediaType

/**
 * 双向概念脉络网 (BidirectionalConceptHelper)
 *
 * 在不修改用户笔记与点评原文的前提下，于内存索引层同时融合两路信号，
 * 自动归并出跨媒介概念节点：
 * 1. 显式双链：手写 `[[概念]]` 标记（最高优先级，独有条目也保留）；
 * 2. 无侵入自动索引：清洗后的作品标签/分类 + 笔记与长短评中命中的核心概念词及跨作品高频词。
 */
object BidirectionalConceptHelper {

    data class WorkConceptInput(
        val workId: String,
        val mediaType: MediaType? = null,
        val category: String? = null,
        val tags: List<String> = emptyList(),
        val texts: List<String> = emptyList(),
    )

    data class ConceptNodeSummary(
        val concept: String,
        val isExplicit: Boolean,
        val relatedWorkIds: List<String>,
        val crossMediaCount: Int,
    )

    data class ConceptBuildResult(
        val conceptToWorkIds: Map<String, Set<String>>,
        val workIdToConcepts: Map<String, List<String>>,
        val explicitConceptWorks: Map<String, Set<String>>,
    )

    private val CONCEPT_LINK = Regex("""\[\[([^\[\]【]{1,24})]]""")
    private val YEAR_OR_NUMBER_REGEX = Regex("""^\d{2,4}(年|s)?$""")
    private val ASCII_TERM_REGEX = Regex("""^[A-Za-z0-9_+\- ]+$""")
    private val PHRASE_SPLIT_REGEX = Regex(
        """[，。！？、；："“”'（）()\[\]【】《》·\s\n,.;:!?/\\|]+|(?<=[一-龥])[的了着过是在有和与或而并把被将对向从为以这那其之也都很更最就才却但让](?=[一-龥])|令人|让人|非常|十分|极为|已经|一直|其实|还是|不仅|虽然|但是|然而|因此|如果|或者|因为|所以|以及|关于|充满|带来|展现|体现|表达|探讨|描写|讲述""",
    )

    /** 泛化、年份或纯载体标签：在自动提炼时过滤，避免高噪声标签淹没真正主题 */
    private val NOISE_CONCEPT_TAGS = setOf(
        "经典", "文学名著", "待看清单", "年度最佳", "神作", "动画", "漫画", "游戏",
        "小说", "轻小说", "电影", "音乐", "番剧", "书籍", "影视", "单机游戏", "唱片",
        "日漫", "国产", "原创", "日本", "中国", "美国", "韩国", "欧美", "单一",
        "TV", "OVA", "剧场版", "漫画改", "小说改", "日本文学", "华语经典",
        "拉美文学", "俄苏文学", "欧美名著", "世界经典", "欧美文学", "散文", "随笔",
    )

    /** 高频短语挖掘停用词 */
    private val NOTE_STOPWORDS = setOf(
        "我们", "你们", "他们", "自己", "什么", "怎么", "为什么", "可以", "应该", "已经",
        "一直", "非常", "真的", "其实", "还是", "不仅", "虽然", "但是", "然而", "因此",
        "如果", "或者", "因为", "所以", "以及", "关于", "开始", "最终", "成为", "成了",
        "可能", "就是", "不是", "没有", "一个", "这个", "那个", "有些", "很多", "一切",
        "所有", "这样", "那样", "时候", "地方", "方面", "问题", "感觉", "觉得", "认为",
        "喜欢", "看到", "听到", "读完", "看完", "玩完", "作品", "故事", "人物", "角色",
        "结局", "世界", "生活", "过程", "内容", "部分", "其中", "仿佛", "如同", "宛如",
        "令人", "让人", "实在", "真是", "完全", "几乎", "依然", "仍然", "于是", "不过",
        "只是", "而且", "并且", "然后", "之后", "之前", "现在", "未来", "过去", "这里",
        "那里", "多少", "如何", "为何", "是否", "一样", "一种", "一些", "每个", "每次",
    )

    /** 跨媒介高频哲学、题材与审美母题词表 */
    private val CORE_CONCEPT_LEXICON = listOf(
        "存在主义", "反乌托邦", "赛博朋克", "魔幻现实", "时间旅行", "时间循环", "平行宇宙",
        "人工智能", "意识流", "工业美学", "自我认同", "理想主义", "现实主义", "社会派推理",
        "本格推理", "新感觉派", "热力学", "超现实", "浪漫主义", "极简主义", "群像剧",
        "荒诞", "虚无", "救赎", "孤独", "时间", "记忆", "自由", "命运", "宿命", "死亡",
        "成长", "告别", "故乡", "战争", "人性", "异化", "极权", "灵魂", "温柔", "勇气",
        "悲剧", "史诗", "哲学", "美学", "治愈", "热血", "悬疑", "推理", "科幻", "奇幻",
        "梦境", "亲情", "友情", "爱情", "自然", "生态", "殖民", "革命", "轮回", "诗意",
        "谎言", "秩序", "混沌", "信念", "青春",
    )

    /** 常见同义/缩写概念归并表（保持简洁无歧义） */
    private val CONCEPT_ALIASES = mapOf(
        "ai" to "人工智能",
        "赛博" to "赛博朋克",
        "科幻小说" to "科幻",
        "推理小说" to "推理",
        "悬疑推理" to "推理",
        "反乌托邦小说" to "反乌托邦",
        "时间穿越" to "时间旅行",
        "时空穿越" to "时间旅行",
    )

    /** 从一段文本中提取全部显式 [[概念]]（保持出现顺序、已去重） */
    fun extractConcepts(text: String?): List<String> {
        if (text.isNullOrBlank()) return emptyList()
        return CONCEPT_LINK.findAll(text)
            .map { normalizeConcept(it.groupValues[1]) }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
    }

    /**
     * 兼容旧签名的「概念 → 藏品」倒排索引（仅按显式 [[概念]] 建索引）
     */
    fun buildConceptIndex(works: List<Pair<String, List<String>>>): Map<String, Set<String>> {
        val index = LinkedHashMap<String, MutableSet<String>>()
        works.forEach { (workId, texts) ->
            texts.forEach { text ->
                extractConcepts(text).forEach { concept ->
                    index.getOrPut(concept) { LinkedHashSet() }.add(workId)
                }
            }
        }
        return index
    }

    /**
     * 阶段二核心：无侵入构建全库跨媒介概念索引（不改写任何原文）。
     */
    fun buildAutoConceptIndex(works: List<WorkConceptInput>): ConceptBuildResult {
        if (works.isEmpty()) {
            return ConceptBuildResult(emptyMap(), emptyMap(), emptyMap())
        }

        val explicitByWork = LinkedHashMap<String, LinkedHashSet<String>>()
        val metadataByWork = LinkedHashMap<String, LinkedHashSet<String>>()
        val joinedTextByWork = LinkedHashMap<String, String>()
        val tokenFreqByWork = LinkedHashMap<String, Map<String, Int>>()
        val tokenDocFreq = LinkedHashMap<String, Int>()
        val explicitConceptWorks = LinkedHashMap<String, LinkedHashSet<String>>()
        val mediaByWork = HashMap<String, MediaType?>()

        // 1. 提取显式 [[...]]、清洗元数据标签，并统计各作品文本的候选词频
        works.forEach { work ->
            mediaByWork[work.workId] = work.mediaType
            val explicitSet = explicitByWork.getOrPut(work.workId) { LinkedHashSet() }
            work.texts.forEach { text ->
                extractConcepts(text).forEach { concept ->
                    explicitSet.add(concept)
                    explicitConceptWorks.getOrPut(concept) { LinkedHashSet() }.add(work.workId)
                }
            }

            val metaSet = metadataByWork.getOrPut(work.workId) { LinkedHashSet() }
            work.tags.forEach { rawTag ->
                val cleaned = normalizeConcept(rawTag)
                if (isValidAutoConcept(cleaned)) metaSet.add(cleaned)
            }
            work.category?.let { rawCategory ->
                val cleaned = normalizeConcept(rawCategory)
                if (isValidAutoConcept(cleaned)) metaSet.add(cleaned)
            }

            val cleanJoined = work.texts
                .filter { it.isNotBlank() }
                .joinToString("\n") { it.replace("[[", " ").replace("]]", " ") }
            joinedTextByWork[work.workId] = cleanJoined

            val freqMap = extractTokenFrequencies(cleanJoined)
            tokenFreqByWork[work.workId] = freqMap
            freqMap.keys.forEach { token ->
                tokenDocFreq[token] = (tokenDocFreq[token] ?: 0) + 1
            }
        }

        // 2. 汇聚语料级词典：显式概念 + 清洗标签/分类 + 核心概念词表 + 跨作品高频短语
        val allTextJoinedValues = joinedTextByWork.values.filter { it.isNotBlank() }
        val crossWorkSubPhrases = LinkedHashSet<String>()
        tokenDocFreq.forEach { (token, df) ->
            if (df >= 2) {
                crossWorkSubPhrases.add(token)
            } else if (token.length in 3..6 && allTextJoinedValues.count { it.contains(token, ignoreCase = true) } >= 2) {
                crossWorkSubPhrases.add(token)
            }
        }
        val corpusLexicon = LinkedHashSet<String>().apply {
            explicitByWork.values.forEach { addAll(it) }
            metadataByWork.values.forEach { addAll(it) }
            addAll(CORE_CONCEPT_LEXICON)
            addAll(crossWorkSubPhrases)
        }.sortedByDescending { it.length }

        // 3. 对每部作品做无侵入匹配：显式 ∪ 标签/分类 ∪ 语料词典命中 ∪ 单篇高频核心词
        val workSignals = LinkedHashMap<String, LinkedHashMap<String, SignalScore>>()
        val conceptToWorkIds = LinkedHashMap<String, LinkedHashSet<String>>()

        works.forEach { work ->
            val workId = work.workId
            val joined = joinedTextByWork[workId].orEmpty()
            val explicitSet = explicitByWork[workId].orEmpty()
            val metaSet = metadataByWork[workId].orEmpty()
            val freqMap = tokenFreqByWork[workId].orEmpty()

            val textMatched = LinkedHashSet<String>()
            if (joined.isNotBlank()) {
                corpusLexicon.forEach { term ->
                    if (containsConceptTerm(joined, term)) {
                        textMatched.add(term)
                    }
                }
                freqMap.forEach { (term, count) ->
                    if (count >= 3 && isValidAutoConcept(term)) {
                        textMatched.add(term)
                    }
                }
            }

            val signals = LinkedHashMap<String, SignalScore>()
            fun register(concept: String, explicit: Boolean, fromMeta: Boolean, fromText: Boolean) {
                val existing = signals[concept]
                signals[concept] = if (existing == null) {
                    SignalScore(explicit, fromMeta, fromText)
                } else {
                    SignalScore(
                        isExplicit = existing.isExplicit || explicit,
                        fromMeta = existing.fromMeta || fromMeta,
                        fromText = existing.fromText || fromText,
                    )
                }
                conceptToWorkIds.getOrPut(concept) { LinkedHashSet() }.add(workId)
            }

            explicitSet.forEach { register(it, explicit = true, fromMeta = metaSet.contains(it), fromText = true) }
            metaSet.forEach { register(it, explicit = false, fromMeta = true, fromText = textMatched.contains(it)) }
            textMatched.forEach { register(it, explicit = false, fromMeta = metaSet.contains(it), fromText = true) }

            workSignals[workId] = signals
        }

        // 4. 按「显式 > 跨媒介共鸣数 > 关联作品数 > 标签与正文双印证」排序每部作品的概念节点
        val workIdToConcepts = LinkedHashMap<String, List<String>>()
        workSignals.forEach { (workId, signals) ->
            val ordered = signals.entries
                .sortedWith(
                    compareByDescending<Map.Entry<String, SignalScore>> { it.value.isExplicit }
                        .thenByDescending { entry ->
                            val linkedWorks = conceptToWorkIds[entry.key].orEmpty()
                            distinctMediaCount(linkedWorks, mediaByWork)
                        }
                        .thenByDescending { entry -> conceptToWorkIds[entry.key]?.size ?: 0 }
                        .thenByDescending { it.value.fromMeta && it.value.fromText }
                        .thenByDescending { it.value.fromMeta },
                )
                .map { it.key }
            workIdToConcepts[workId] = ordered
        }

        return ConceptBuildResult(
            conceptToWorkIds = conceptToWorkIds,
            workIdToConcepts = workIdToConcepts,
            explicitConceptWorks = explicitConceptWorks,
        )
    }

    /**
     * 为指定作品筛选并排序最值得展示的跨媒介概念节点。
     * 显式 `[[概念]]` 即使暂无共鸣也会保留；自动索引概念仅展示至少关联 1 部其他作品的有效共鸣节点。
     */
    fun getRankedConceptsForWork(
        workId: String,
        result: ConceptBuildResult,
        limit: Int = 8,
        mediaByWorkId: Map<String, MediaType?> = emptyMap(),
    ): List<ConceptNodeSummary> {
        val ordered = result.workIdToConcepts[workId].orEmpty()
        if (ordered.isEmpty()) return emptyList()

        return ordered.asSequence()
            .mapNotNull { concept ->
                val allWorks = result.conceptToWorkIds[concept].orEmpty()
                val related = allWorks.filter { it != workId }
                val isExplicit = result.explicitConceptWorks[concept]?.contains(workId) == true
                if (!isExplicit && related.isEmpty()) {
                    null
                } else {
                    ConceptNodeSummary(
                        concept = concept,
                        isExplicit = isExplicit,
                        relatedWorkIds = related,
                        crossMediaCount = distinctMediaCount(allWorks, mediaByWorkId),
                    )
                }
            }
            .take(limit.coerceAtLeast(1))
            .toList()
    }

    /** 查询某概念关联的藏品 id（不含指定作品自身时用于「其它共读此概念的作品」展示） */
    fun relatedWorkIds(index: Map<String, Set<String>>, concept: String, excludeWorkId: String? = null): List<String> =
        index[concept].orEmpty()
            .filter { it != excludeWorkId }
            .toList()

    internal fun normalizeConcept(raw: String): String {
        val stripped = raw.trim()
            .removePrefix("[[")
            .removeSuffix("]]")
            .removePrefix("#")
            .trim()
        if (stripped.isEmpty()) return ""
        return CONCEPT_ALIASES[stripped.lowercase()] ?: stripped
    }

    private fun isValidAutoConcept(token: String): Boolean {
        if (token.length !in 2..24) return false
        if (NOISE_CONCEPT_TAGS.contains(token)) return false
        if (NOTE_STOPWORDS.contains(token)) return false
        if (YEAR_OR_NUMBER_REGEX.matches(token)) return false
        if (token.all { it.isDigit() }) return false
        return true
    }

    private fun extractTokenFrequencies(text: String): Map<String, Int> {
        if (text.isBlank()) return emptyMap()
        val freq = LinkedHashMap<String, Int>()
        PHRASE_SPLIT_REGEX.split(text).forEach { rawSlice ->
            val cleaned = normalizeConcept(rawSlice)
            if (cleaned.length !in 2..6) return@forEach
            if (!isValidAutoConcept(cleaned)) return@forEach
            freq[cleaned] = (freq[cleaned] ?: 0) + 1
        }
        return freq
    }

    private fun containsConceptTerm(text: String, term: String): Boolean {
        if (term.isEmpty()) return false
        return if (ASCII_TERM_REGEX.matches(term)) {
            Regex("""(?i)(?<![A-Za-z0-9])${Regex.escape(term)}(?![A-Za-z0-9])""").containsMatchIn(text)
        } else {
            text.contains(term, ignoreCase = true)
        }
    }

    private fun distinctMediaCount(workIds: Set<String>, mediaByWork: Map<String, MediaType?>): Int {
        if (mediaByWork.isEmpty()) return 0
        return workIds.mapNotNull { mediaByWork[it] }.distinct().size
    }

    private data class SignalScore(
        val isExplicit: Boolean,
        val fromMeta: Boolean,
        val fromText: Boolean,
    )
}
