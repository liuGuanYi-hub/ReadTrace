package com.example.readtrace.sync

/**
 * 纯 Kotlin 跨端增量同步冲突合并原语（零 Android 依赖）。
 *
 * 与 `docs/增量同步与账号API契约.md` 定义的规则严格一致：
 * 1. 计算有效时间戳 `effectiveTimestamp = max(updatedAtEpochMs, deletedAtEpochMs ?: Long.MIN_VALUE)`；
 * 2. 有效时间戳较大者胜（Last-Write-Wins）；
 * 3. 时间戳相同时，墓碑（deletedAtEpochMs != null）优先，防止并发编辑/删除导致“删后复活”；
 * 4. 删除后重编辑（存活记录 updatedAtEpochMs 严格大于墓碑 effectiveTimestamp）允许存活记录胜出；
 * 5. 仍相同时依次按 `rev`（大者胜）→ `syncId`（字典序大者胜）→ `payload` 字符串（字典序大者胜）确定性决胜。
 *
 * 合并运算满足幂等性、交换律与结合律，可在客户端、Web 端与服务端复用。
 */
object SyncRecordMerger {

    /** 单条带同步元数据的记录 */
    data class SyncRecord<T>(
        val entityType: String,
        val syncId: String,
        val rev: Long,
        val updatedAtEpochMs: Long,
        val deletedAtEpochMs: Long? = null,
        val payload: T,
    ) {
        val isTombstone: Boolean get() = deletedAtEpochMs != null

        val key: SyncRecordKey get() = SyncRecordKey(entityType, syncId)

        /** 有效时间戳：墓碑取 deletedAtEpochMs 与 updatedAtEpochMs 的较大值 */
        val effectiveTimestampMs: Long
            get() = maxOf(updatedAtEpochMs, deletedAtEpochMs ?: Long.MIN_VALUE)
    }

    /** 跨端唯一逻辑键 */
    data class SyncRecordKey(
        val entityType: String,
        val syncId: String,
    )

    /** 合并决策来源 */
    enum class MergeOutcome {
        KEEP_LOCAL,
        TAKE_REMOTE,
        EQUAL,
    }

    /** 单条合并结果 */
    data class MergeResult<T>(
        val winner: SyncRecord<T>,
        val outcome: MergeOutcome,
        val hadConflict: Boolean,
    )

    /**
     * 合并同一逻辑键下的本地与远端记录。
     * 两者皆为 null 时返回 null；仅一端存在时直接返回该端且 `hadConflict = false`。
     */
    fun <T> merge(local: SyncRecord<T>?, remote: SyncRecord<T>?): MergeResult<T>? {
        if (local == null && remote == null) return null
        if (local == null) {
            return MergeResult(
                winner = remote!!,
                outcome = MergeOutcome.TAKE_REMOTE,
                hadConflict = false,
            )
        }
        if (remote == null) {
            return MergeResult(
                winner = local,
                outcome = MergeOutcome.KEEP_LOCAL,
                hadConflict = false,
            )
        }

        require(local.key == remote.key) {
            "无法合并不同逻辑键的记录：local=${local.key}, remote=${remote.key}"
        }

        val stateSame = local.isTombstone == remote.isTombstone &&
            local.deletedAtEpochMs == remote.deletedAtEpochMs &&
            local.payload == remote.payload

        val cmp = comparePriority(local, remote)
        return when {
            cmp > 0 -> MergeResult(
                winner = local,
                outcome = MergeOutcome.KEEP_LOCAL,
                hadConflict = !stateSame,
            )
            cmp < 0 -> MergeResult(
                winner = remote,
                outcome = MergeOutcome.TAKE_REMOTE,
                hadConflict = !stateSame,
            )
            else -> MergeResult(
                winner = if (local.rev >= remote.rev) local else remote,
                outcome = MergeOutcome.EQUAL,
                hadConflict = false,
            )
        }
    }

    /**
     * 合并两组记录集合，按 `(entityType, syncId)` 对齐并输出确定性排序列表。
     */
    fun <T> mergeCollection(
        local: Collection<SyncRecord<T>>,
        remote: Collection<SyncRecord<T>>,
    ): List<SyncRecord<T>> {
        val localMap = LinkedHashMap<SyncRecordKey, SyncRecord<T>>()
        local.forEach { rec ->
            val prev = localMap[rec.key]
            localMap[rec.key] = merge(prev, rec)?.winner ?: rec
        }

        val remoteMap = LinkedHashMap<SyncRecordKey, SyncRecord<T>>()
        remote.forEach { rec ->
            val prev = remoteMap[rec.key]
            remoteMap[rec.key] = merge(prev, rec)?.winner ?: rec
        }

        val allKeys = (localMap.keys + remoteMap.keys)
            .distinct()
            .sortedWith(compareBy({ it.entityType }, { it.syncId }))

        return allKeys.mapNotNull { key ->
            merge(localMap[key], remoteMap[key])?.winner
        }
    }

    /**
     * 优先级比较：返回值 > 0 表示 `a` 胜，< 0 表示 `b` 胜，0 表示完全等价。
     */
    fun <T> comparePriority(a: SyncRecord<T>, b: SyncRecord<T>): Int {
        // 1. 有效时间戳：新者胜
        val timeCmp = a.effectiveTimestampMs.compareTo(b.effectiveTimestampMs)
        if (timeCmp != 0) return timeCmp

        // 2. 同时间戳下墓碑优先，避免删除与并发编辑打平时记录复活
        val tombstoneCmp = a.isTombstone.compareTo(b.isTombstone)
        if (tombstoneCmp != 0) return tombstoneCmp

        // 3. 版本号 rev：大者胜
        val revCmp = a.rev.compareTo(b.rev)
        if (revCmp != 0) return revCmp

        // 4. syncId：字典序大者胜（契约确定性决胜）
        val idCmp = a.syncId.compareTo(b.syncId)
        if (idCmp != 0) return idCmp

        // 5. 兜底比较 payload 字符串表示，保证同一键在极端全等时间/rev 下仍满足交换律
        return a.payload.toString().compareTo(b.payload.toString())
    }
}
