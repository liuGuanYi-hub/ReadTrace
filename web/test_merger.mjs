import assert from "node:assert/strict";
import { comparePriority, mergeCollection, mergeRecord } from "./syncRecordMerger.mjs";

const rec = (overrides = {}) => ({
  entityType: "books",
  syncId: "uuid-1",
  rev: 1,
  updatedAtEpochMs: 1000,
  deletedAtEpochMs: null,
  payload: { title: "百年孤独" },
  ...overrides,
});

// 1. Newer update wins
{
  const a = rec({ rev: 2, updatedAtEpochMs: 1000, payload: { title: "旧" } });
  const b = rec({ rev: 3, updatedAtEpochMs: 2000, payload: { title: "新" } });
  assert.equal(mergeRecord(a, b).winner.payload.title, "新");
}

// 2. Tombstone beats live record on same timestamp
{
  const live = rec({ rev: 2, updatedAtEpochMs: 1500, payload: { title: "存活" } });
  const tomb = rec({ rev: 3, updatedAtEpochMs: 1500, deletedAtEpochMs: 1500, payload: {} });
  assert.equal(mergeRecord(live, tomb).winner.deletedAtEpochMs, 1500);
  assert.equal(mergeRecord(tomb, live).winner.deletedAtEpochMs, 1500);
}

// 3. Re-edit strictly after deletion wins over older tombstone
{
  const tomb = rec({ rev: 3, updatedAtEpochMs: 2000, deletedAtEpochMs: 2000, payload: {} });
  const live = rec({ rev: 4, updatedAtEpochMs: 3000, deletedAtEpochMs: null, payload: { title: "恢复" } });
  assert.equal(mergeRecord(tomb, live).winner.deletedAtEpochMs, null);
}

// 4. Collection convergence is order-independent
{
  const local = [
    rec({ syncId: "b-1", updatedAtEpochMs: 1000, payload: { title: "旧1" } }),
    rec({ syncId: "b-2", updatedAtEpochMs: 2000, deletedAtEpochMs: 2000, payload: {} }),
  ];
  const remote = [
    rec({ syncId: "b-1", updatedAtEpochMs: 3000, payload: { title: "新1" } }),
    rec({ syncId: "b-2", updatedAtEpochMs: 1800, payload: { title: "未删" } }),
    rec({ syncId: "b-3", updatedAtEpochMs: 1200, payload: { title: "仅远端" } }),
  ];
  const fwd = mergeCollection(local, remote);
  const rev = mergeCollection(remote, local);
  assert.deepEqual(fwd, rev);
  assert.deepEqual(fwd.map((x) => x.syncId), ["b-1", "b-2", "b-3"]);
  assert.equal(comparePriority(fwd[0], fwd[0]), 0);
}

console.log("web/syncRecordMerger.mjs tests: ALL 4 SUITES PASSED");
