/**
 * 与 Android `SyncRecordMerger.kt` 及 `docs/增量同步与账号API契约.md` 严格对齐的纯 JS 冲突合并原语。
 * 满足幂等性、交换律与结合律：
 * 1. effectiveTimestamp = max(updatedAtEpochMs, deletedAtEpochMs ?? -Infinity)
 * 2. 有效时间戳大者胜 (LWW)
 * 3. 同时间戳墓碑优先 (防止删后复活)
 * 4. 依次按 rev → syncId → JSON 字符串确定性决胜
 */

export function effectiveTimestamp(record) {
  const updated = Number(record.updatedAtEpochMs ?? 0);
  const deleted = record.deletedAtEpochMs == null ? Number.NEGATIVE_INFINITY : Number(record.deletedAtEpochMs);
  return Math.max(updated, deleted);
}

export function isTombstone(record) {
  return record.deletedAtEpochMs != null;
}

export function recordKey(record) {
  return `${record.entityType}\u001f${record.syncId}`;
}

function stablePayloadStr(payload) {
  if (payload == null) return "{}";
  if (typeof payload === "string") return payload;
  const keys = Object.keys(payload).sort();
  const ordered = {};
  for (const k of keys) ordered[k] = payload[k];
  return JSON.stringify(ordered);
}

export function comparePriority(a, b) {
  const ta = effectiveTimestamp(a);
  const tb = effectiveTimestamp(b);
  if (ta !== tb) return ta > tb ? 1 : -1;

  const da = isTombstone(a) ? 1 : 0;
  const db = isTombstone(b) ? 1 : 0;
  if (da !== db) return da > db ? 1 : -1;

  const ra = Number(a.rev ?? 0);
  const rb = Number(b.rev ?? 0);
  if (ra !== rb) return ra > rb ? 1 : -1;

  if (a.syncId !== b.syncId) return a.syncId > b.syncId ? 1 : -1;

  const pa = stablePayloadStr(a.payload);
  const pb = stablePayloadStr(b.payload);
  if (pa === pb) return 0;
  return pa > pb ? 1 : -1;
}

export function mergeRecord(local, remote) {
  if (!local && !remote) return null;
  if (!local) return { winner: remote, outcome: "TAKE_REMOTE" };
  if (!remote) return { winner: local, outcome: "KEEP_LOCAL" };
  if (recordKey(local) !== recordKey(remote)) {
    throw new Error(`Key mismatch: ${recordKey(local)} vs ${recordKey(remote)}`);
  }
  const cmp = comparePriority(local, remote);
  if (cmp > 0) return { winner: local, outcome: "KEEP_LOCAL" };
  if (cmp < 0) return { winner: remote, outcome: "TAKE_REMOTE" };
  return { winner: Number(local.rev ?? 0) >= Number(remote.rev ?? 0) ? local : remote, outcome: "EQUAL" };
}

export function mergeCollection(localList, remoteList) {
  const mapA = new Map();
  for (const rec of localList) {
    const k = recordKey(rec);
    mapA.set(k, mergeRecord(mapA.get(k), rec).winner);
  }
  const mapB = new Map();
  for (const rec of remoteList) {
    const k = recordKey(rec);
    mapB.set(k, mergeRecord(mapB.get(k), rec).winner);
  }
  const allKeys = [...new Set([...mapA.keys(), ...mapB.keys()])].sort();
  return allKeys.map((k) => mergeRecord(mapA.get(k), mapB.get(k)).winner);
}
