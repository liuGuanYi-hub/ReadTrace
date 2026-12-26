package com.example.readtrace.sync

import com.example.readtrace.util.NetClient
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets

/**
 * 路线 2 · 账号化增量同步 HTTP 客户端（对齐 `docs/增量同步与账号API契约.md` 与 `server/`）。
 * 复用统一 [NetClient] 与 [SyncRecordMerger.SyncRecord] 数据模型。
 */
class RemoteSyncClient(
    private val baseUrl: String,
) {
    sealed class Result<out T> {
        data class Success<T>(val data: T) : Result<T>()
        data class Failure(val errorCode: String, val message: String, val httpCode: Int) : Result<Nothing>()
    }

    data class PushChange(
        val entityType: String,
        val syncId: String,
        val baseRev: Long,
        val updatedAtEpochMs: Long,
        val deletedAtEpochMs: Long? = null,
        val payloadJson: String = "{}",
    )

    data class RemoteRecord(
        val record: SyncRecordMerger.SyncRecord<String>,
        val seq: Long,
    )

    data class ConflictItem(
        val reason: String,
        val serverRecord: RemoteRecord,
    )

    data class PushResponse(
        val accepted: List<RemoteRecord>,
        val conflicts: List<ConflictItem>,
        val serverCursor: Long,
    )

    data class PullResponse(
        val changes: List<RemoteRecord>,
        val nextCursor: Long,
        val hasMore: Boolean,
    )

    data class SnapshotSummary(
        val id: Long,
        val label: String,
        val cursorSeq: Long,
        val recordCount: Int,
        val sizeBytes: Int,
        val createdAtEpochMs: Long,
    )

    data class RestoreSnapshotResult(
        val restoredSnapshotId: Long,
        val safetySnapshotId: Long,
        val restoredRecords: Int,
        val tombstonedRecords: Int,
        val serverCursor: Long,
    )

    private fun url(path: String): String = baseUrl.trim().trimEnd('/') + path

    fun pull(accessToken: String, cursor: Long = 0L, limit: Int = 200): Result<PullResponse> {
        val resp = NetClient.get(
            url = url("/sync/pull?cursor=$cursor&limit=$limit"),
            headers = mapOf(
                "Authorization" to "Bearer $accessToken",
                "Accept" to "application/json",
            ),
            readErrorBody = true,
        )
        if (!resp.isSuccess) return toFailure(resp)
        return runCatching {
            val root = JSONObject(resp.bodyText)
            val arr = root.optJSONArray("changes") ?: JSONArray()
            val list = buildList {
                for (i in 0 until arr.length()) {
                    add(parseRemoteRecord(arr.getJSONObject(i)))
                }
            }
            Result.Success(
                PullResponse(
                    changes = list,
                    nextCursor = root.optLong("nextCursor", cursor),
                    hasMore = root.optBoolean("hasMore", false),
                ),
            )
        }.getOrElse { Result.Failure("PARSE_ERROR", "拉取响应解析失败", resp.code) }
    }

    fun push(accessToken: String, cursor: Long, changes: List<PushChange>): Result<PushResponse> {
        val body = JSONObject().apply {
            put("cursor", cursor)
            put(
                "changes",
                JSONArray().apply {
                    changes.forEach { ch ->
                        put(
                            JSONObject().apply {
                                put("entityType", ch.entityType)
                                put("syncId", ch.syncId)
                                put("baseRev", ch.baseRev)
                                put("updatedAtEpochMs", ch.updatedAtEpochMs)
                                if (ch.deletedAtEpochMs != null) {
                                    put("deletedAtEpochMs", ch.deletedAtEpochMs)
                                } else {
                                    put("deletedAtEpochMs", JSONObject.NULL)
                                }
                                put("payload", JSONObject(ch.payloadJson.ifBlank { "{}" }))
                            },
                        )
                    }
                },
            )
        }
        val resp = NetClient.postBytes(
            url = url("/sync/push"),
            bytes = body.toString().toByteArray(StandardCharsets.UTF_8),
            contentType = "application/json; charset=UTF-8",
            headers = mapOf(
                "Authorization" to "Bearer $accessToken",
                "Accept" to "application/json",
            ),
            readErrorBody = true,
        )
        if (!resp.isSuccess) return toFailure(resp)
        return runCatching {
            val root = JSONObject(resp.bodyText)
            val acceptedArr = root.optJSONArray("accepted") ?: JSONArray()
            val conflictsArr = root.optJSONArray("conflicts") ?: JSONArray()
            val accepted = buildList {
                for (i in 0 until acceptedArr.length()) {
                    add(parseRemoteRecord(acceptedArr.getJSONObject(i)))
                }
            }
            val conflicts = buildList {
                for (i in 0 until conflictsArr.length()) {
                    val obj = conflictsArr.getJSONObject(i)
                    add(
                        ConflictItem(
                            reason = obj.optString("reason", "REV_MISMATCH"),
                            serverRecord = parseRemoteRecord(obj.getJSONObject("serverRecord")),
                        ),
                    )
                }
            }
            Result.Success(
                PushResponse(
                    accepted = accepted,
                    conflicts = conflicts,
                    serverCursor = root.optLong("serverCursor", cursor),
                ),
            )
        }.getOrElse { Result.Failure("PARSE_ERROR", "推送响应解析失败", resp.code) }
    }

    private fun parseRemoteRecord(obj: JSONObject): RemoteRecord {
        val deletedAt = if (obj.has("deletedAtEpochMs") && !obj.isNull("deletedAtEpochMs")) {
            obj.optLong("deletedAtEpochMs")
        } else {
            null
        }
        val payloadObj = obj.optJSONObject("payload")
        return RemoteRecord(
            record = SyncRecordMerger.SyncRecord(
                entityType = obj.getString("entityType"),
                syncId = obj.getString("syncId"),
                rev = obj.optLong("rev", 0L),
                updatedAtEpochMs = obj.optLong("updatedAtEpochMs", 0L),
                deletedAtEpochMs = deletedAt,
                payload = payloadObj?.toString() ?: "{}",
            ),
            seq = obj.optLong("seq", 0L),
        )
    }

    fun createSnapshot(accessToken: String, label: String): Result<SnapshotSummary> {
        val body = JSONObject().apply { put("label", label.trim().ifBlank { "手动快照" }) }
        val resp = NetClient.postBytes(
            url = url("/sync/snapshots"),
            bytes = body.toString().toByteArray(StandardCharsets.UTF_8),
            contentType = "application/json; charset=UTF-8",
            headers = mapOf("Authorization" to "Bearer $accessToken", "Accept" to "application/json"),
            readErrorBody = true,
        )
        if (!resp.isSuccess) return toFailure(resp)
        return runCatching {
            Result.Success(parseSnapshotSummary(JSONObject(resp.bodyText)))
        }.getOrElse { Result.Failure("PARSE_ERROR", "快照响应解析失败", resp.code) }
    }

    fun listSnapshots(accessToken: String): Result<List<SnapshotSummary>> {
        val resp = NetClient.get(
            url = url("/sync/snapshots"),
            headers = mapOf("Authorization" to "Bearer $accessToken", "Accept" to "application/json"),
            readErrorBody = true,
        )
        if (!resp.isSuccess) return toFailure(resp)
        return runCatching {
            val arr = JSONObject(resp.bodyText).optJSONArray("snapshots") ?: JSONArray()
            val list = buildList {
                for (i in 0 until arr.length()) add(parseSnapshotSummary(arr.getJSONObject(i)))
            }
            Result.Success(list)
        }.getOrElse { Result.Failure("PARSE_ERROR", "快照列表解析失败", resp.code) }
    }

    fun restoreSnapshot(accessToken: String, snapshotId: Long): Result<RestoreSnapshotResult> {
        val resp = NetClient.postBytes(
            url = url("/sync/snapshots/$snapshotId/restore"),
            bytes = "{}".toByteArray(StandardCharsets.UTF_8),
            contentType = "application/json; charset=UTF-8",
            headers = mapOf("Authorization" to "Bearer $accessToken", "Accept" to "application/json"),
            readErrorBody = true,
        )
        if (!resp.isSuccess) return toFailure(resp)
        return runCatching {
            val root = JSONObject(resp.bodyText)
            Result.Success(
                RestoreSnapshotResult(
                    restoredSnapshotId = root.optLong("restoredSnapshotId", snapshotId),
                    safetySnapshotId = root.optLong("safetySnapshotId", 0L),
                    restoredRecords = root.optInt("restoredRecords", 0),
                    tombstonedRecords = root.optInt("tombstonedRecords", 0),
                    serverCursor = root.optLong("serverCursor", 0L),
                ),
            )
        }.getOrElse { Result.Failure("PARSE_ERROR", "恢复响应解析失败", resp.code) }
    }

    private fun parseSnapshotSummary(obj: JSONObject): SnapshotSummary = SnapshotSummary(
        id = obj.optLong("id", 0L),
        label = obj.optString("label", "手动快照"),
        cursorSeq = obj.optLong("cursorSeq", 0L),
        recordCount = obj.optInt("recordCount", 0),
        sizeBytes = obj.optInt("sizeBytes", 0),
        createdAtEpochMs = obj.optLong("createdAtEpochMs", 0L),
    )

    private fun <T> toFailure(resp: NetClient.Response): Result<T> {
        val parsed = runCatching { JSONObject(resp.bodyText) }.getOrNull()
        val code = parsed?.optString("error")?.takeIf { it.isNotBlank() }
            ?: if (resp.code == -1) "NETWORK_ERROR" else "HTTP_${resp.code}"
        val message = parsed?.optString("message")?.takeIf { it.isNotBlank() }
            ?: resp.errorMessage
            ?: "请求失败 (HTTP ${resp.code})"
        return Result.Failure(code, message, resp.code)
    }
}
