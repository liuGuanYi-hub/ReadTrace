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
        val serverCursor: Long? = null,
    )

    data class SnapshotSummary(
        val id: Long,
        val label: String,
        val cursorSeq: Long,
        val recordCount: Int,
        val sizeBytes: Int,
        val createdAtEpochMs: Long,
    )

    data class SnapshotDetail(
        val id: Long,
        val label: String,
        val cursorSeq: Long,
        val recordCount: Int,
        val sizeBytes: Int,
        val createdAtEpochMs: Long,
        val entityCounts: Map<String, Int>,
        val currentEntityCounts: Map<String, Int>,
        val addedSinceSnapshot: Int,
        val removedSinceSnapshot: Int,
        val modifiedSinceSnapshot: Int,
        val sampleAddedBooks: List<String>,
        val sampleRemovedBooks: List<String>,
        val sampleModifiedBooks: List<String>,
    )

    data class RestoreSnapshotResult(
        val restoredSnapshotId: Long,
        val safetySnapshotId: Long,
        val restoredRecords: Int,
        val tombstonedRecords: Int,
        val serverCursor: Long,
    )

    data class CreatedShareLink(
        val id: Long,
        val token: String,
        val sharePath: String,
        val shareType: String,
        val title: String,
        val expiresAtEpochMs: Long?,
    )

    data class ShareLinkSummary(
        val id: Long,
        val shareType: String,
        val title: String,
        val viewCount: Int,
        val revoked: Boolean,
        val expired: Boolean,
        val createdAtEpochMs: Long,
    )

    private fun url(path: String): String = baseUrl.trim().trimEnd('/') + path

    fun pull(accessToken: String, cursor: Long = 0L, limit: Int = 200): Result<PullResponse> {
        val resp = NetClient.get(
            url = url("/sync/pull?cursor=$cursor&limit=$limit"),
            headers = mapOf(
                "Authorization" to "Bearer $accessToken",
                "Accept" to "application/json",
            ),
            connectTimeoutMs = NetClient.CLOUD_CONNECT_TIMEOUT_MS,
            readTimeoutMs = NetClient.CLOUD_READ_TIMEOUT_MS,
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
            val serverCursor = if (root.has("serverCursor") && !root.isNull("serverCursor")) {
                root.optLong("serverCursor")
            } else {
                null
            }
            Result.Success(
                PullResponse(
                    changes = list,
                    nextCursor = root.optLong("nextCursor", cursor),
                    hasMore = root.optBoolean("hasMore", false),
                    serverCursor = serverCursor,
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
            connectTimeoutMs = NetClient.CLOUD_CONNECT_TIMEOUT_MS,
            readTimeoutMs = NetClient.CLOUD_READ_TIMEOUT_MS,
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
            connectTimeoutMs = NetClient.CLOUD_CONNECT_TIMEOUT_MS,
            readTimeoutMs = NetClient.CLOUD_READ_TIMEOUT_MS,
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
            connectTimeoutMs = NetClient.CLOUD_CONNECT_TIMEOUT_MS,
            readTimeoutMs = NetClient.CLOUD_READ_TIMEOUT_MS,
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

    fun getSnapshotDetail(accessToken: String, snapshotId: Long): Result<SnapshotDetail> {
        val resp = NetClient.get(
            url = url("/sync/snapshots/$snapshotId"),
            headers = mapOf("Authorization" to "Bearer $accessToken", "Accept" to "application/json"),
            connectTimeoutMs = NetClient.CLOUD_CONNECT_TIMEOUT_MS,
            readTimeoutMs = NetClient.CLOUD_READ_TIMEOUT_MS,
            readErrorBody = true,
        )
        if (!resp.isSuccess) return toFailure(resp)
        return runCatching {
            val root = JSONObject(resp.bodyText)
            Result.Success(
                SnapshotDetail(
                    id = root.optLong("id", snapshotId),
                    label = root.optString("label", "手动快照"),
                    cursorSeq = root.optLong("cursorSeq", 0L),
                    recordCount = root.optInt("recordCount", 0),
                    sizeBytes = root.optInt("sizeBytes", 0),
                    createdAtEpochMs = root.optLong("createdAtEpochMs", 0L),
                    entityCounts = parseCountMap(root.optJSONObject("entityCounts")),
                    currentEntityCounts = parseCountMap(root.optJSONObject("currentEntityCounts")),
                    addedSinceSnapshot = root.optInt("addedSinceSnapshot", 0),
                    removedSinceSnapshot = root.optInt("removedSinceSnapshot", 0),
                    modifiedSinceSnapshot = root.optInt("modifiedSinceSnapshot", 0),
                    sampleAddedBooks = parseStringList(root.optJSONArray("sampleAddedBooks")),
                    sampleRemovedBooks = parseStringList(root.optJSONArray("sampleRemovedBooks")),
                    sampleModifiedBooks = parseStringList(root.optJSONArray("sampleModifiedBooks")),
                ),
            )
        }.getOrElse { Result.Failure("PARSE_ERROR", "快照详情解析失败", resp.code) }
    }

    private fun parseCountMap(obj: JSONObject?): Map<String, Int> {
        if (obj == null) return emptyMap()
        val map = linkedMapOf<String, Int>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            map[k] = obj.optInt(k, 0)
        }
        return map
    }

    private fun parseStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optString(i).trim()
                if (item.isNotEmpty()) add(item)
            }
        }
    }

    fun restoreSnapshot(accessToken: String, snapshotId: Long): Result<RestoreSnapshotResult> {
        val resp = NetClient.postBytes(
            url = url("/sync/snapshots/$snapshotId/restore"),
            bytes = "{}".toByteArray(StandardCharsets.UTF_8),
            contentType = "application/json; charset=UTF-8",
            headers = mapOf("Authorization" to "Bearer $accessToken", "Accept" to "application/json"),
            connectTimeoutMs = NetClient.CLOUD_CONNECT_TIMEOUT_MS,
            readTimeoutMs = NetClient.CLOUD_READ_TIMEOUT_MS,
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

    fun createShareLink(
        accessToken: String,
        shareType: String,
        targetSyncId: String?,
        title: String,
        snapshotJson: JSONObject? = null,
        expiresInHours: Int? = 24 * 30,
    ): Result<CreatedShareLink> {
        val body = JSONObject().apply {
            put("shareType", shareType)
            if (!targetSyncId.isNullOrBlank()) put("targetSyncId", targetSyncId)
            put("title", title.trim())
            if (snapshotJson != null) put("snapshot", snapshotJson)
            if (expiresInHours != null && expiresInHours > 0) put("expiresInHours", expiresInHours)
        }
        val resp = NetClient.postBytes(
            url = url("/share/links"),
            bytes = body.toString().toByteArray(StandardCharsets.UTF_8),
            contentType = "application/json; charset=UTF-8",
            headers = mapOf("Authorization" to "Bearer $accessToken", "Accept" to "application/json"),
            connectTimeoutMs = NetClient.CLOUD_CONNECT_TIMEOUT_MS,
            readTimeoutMs = NetClient.CLOUD_READ_TIMEOUT_MS,
            readErrorBody = true,
        )
        if (!resp.isSuccess) return toFailure(resp)
        return runCatching {
            val root = JSONObject(resp.bodyText)
            val exp = if (root.has("expiresAtEpochMs") && !root.isNull("expiresAtEpochMs")) root.optLong("expiresAtEpochMs") else null
            Result.Success(
                CreatedShareLink(
                    id = root.optLong("id", 0L),
                    token = root.optString("token"),
                    sharePath = root.optString("sharePath"),
                    shareType = root.optString("shareType", shareType),
                    title = root.optString("title", title),
                    expiresAtEpochMs = exp,
                ),
            )
        }.getOrElse { Result.Failure("PARSE_ERROR", "分享响应解析失败", resp.code) }
    }

    fun listShareLinks(accessToken: String): Result<List<ShareLinkSummary>> {
        val resp = NetClient.get(
            url = url("/share/links"),
            headers = mapOf("Authorization" to "Bearer $accessToken", "Accept" to "application/json"),
            connectTimeoutMs = NetClient.CLOUD_CONNECT_TIMEOUT_MS,
            readTimeoutMs = NetClient.CLOUD_READ_TIMEOUT_MS,
            readErrorBody = true,
        )
        if (!resp.isSuccess) return toFailure(resp)
        return runCatching {
            val arr = JSONObject(resp.bodyText).optJSONArray("links") ?: JSONArray()
            val list = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        ShareLinkSummary(
                            id = o.optLong("id", 0L),
                            shareType = o.optString("shareType"),
                            title = o.optString("title"),
                            viewCount = o.optInt("viewCount", 0),
                            revoked = o.optBoolean("revoked", false),
                            expired = o.optBoolean("expired", false),
                            createdAtEpochMs = o.optLong("createdAtEpochMs", 0L),
                        ),
                    )
                }
            }
            Result.Success(list)
        }.getOrElse { Result.Failure("PARSE_ERROR", "分享列表解析失败", resp.code) }
    }

    fun revokeShareLink(accessToken: String, linkId: Long): Result<Unit> {
        val resp = NetClient.request(
            method = "DELETE",
            url = url("/share/links/$linkId"),
            headers = mapOf("Authorization" to "Bearer $accessToken", "Accept" to "application/json"),
            connectTimeoutMs = NetClient.CLOUD_CONNECT_TIMEOUT_MS,
            readTimeoutMs = NetClient.CLOUD_READ_TIMEOUT_MS,
            readErrorBody = true,
        )
        if (!resp.isSuccess) return toFailure(resp)
        return Result.Success(Unit)
    }

    fun uploadBookCover(
        accessToken: String,
        coverId: String,
        imageBytes: ByteArray,
        contentType: String = "image/jpeg",
    ): Result<String> {
        val resp = NetClient.request(
            method = "PUT",
            url = url("/sync/covers/$coverId"),
            headers = mapOf(
                "Authorization" to "Bearer $accessToken",
                "Accept" to "application/json",
                "Content-Type" to contentType,
            ),
            bodyBytes = imageBytes,
            connectTimeoutMs = NetClient.CLOUD_CONNECT_TIMEOUT_MS,
            readTimeoutMs = NetClient.CLOUD_READ_TIMEOUT_MS,
            readBody = true,
            readErrorBody = true,
        )
        if (!resp.isSuccess) return toFailure(resp)
        return runCatching {
            val key = JSONObject(resp.bodyText).optString("coverKey").ifBlank { "${CloudSyncModels.CLOUD_COVER_KEY_PREFIX}$coverId" }
            Result.Success(key)
        }.getOrElse { Result.Success("${CloudSyncModels.CLOUD_COVER_KEY_PREFIX}$coverId") }
    }

    fun downloadBookCover(accessToken: String, coverId: String): Result<ByteArray?> {
        val resp = NetClient.get(
            url = url("/sync/covers/$coverId"),
            headers = mapOf(
                "Authorization" to "Bearer $accessToken",
                "Accept" to "image/*",
            ),
            connectTimeoutMs = NetClient.CLOUD_CONNECT_TIMEOUT_MS,
            readTimeoutMs = NetClient.CLOUD_READ_TIMEOUT_MS,
            acceptGzip = false,
            readErrorBody = true,
        )
        if (resp.code == 404) return Result.Success(null)
        if (!resp.isSuccess) return toFailure(resp)
        return Result.Success(resp.bodyBytes)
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
            ?: if (resp.code == -1) NetClient.friendlyCloudNetworkError(resp.errorMessage) else resp.errorMessage
            ?: "请求失败 (HTTP ${resp.code})"
        return Result.Failure(code, message, resp.code)
    }
}
