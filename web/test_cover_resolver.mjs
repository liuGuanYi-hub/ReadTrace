import assert from "node:assert/strict";
import {
  CONTENT_REPO_BASE,
  expandCdnMirrors,
  extractCloudCoverId,
  isCloudCoverKey,
  isPresetCoverKey,
  isValidCoverInput,
  normalizeCoverKey,
  resolveCoverCandidates,
  resolveCoverUrl,
  safeHttpUrl,
} from "./coverResolver.js";

// 1. Standard covers/*.jpg keys resolve to CDN .webp with full mirror chain
{
  const url = resolveCoverUrl("covers/steam_457140_library_600x900.jpg");
  assert.equal(url, `${CONTENT_REPO_BASE}covers/steam_457140_library_600x900.webp`);
  const candidates = resolveCoverCandidates("covers/douban_s4371408.jpg");
  assert.equal(candidates[0], "https://cdn.jsdelivr.net/gh/liuGuanYi-hub/readtrace-content@main/covers/douban_s4371408.webp");
  assert.ok(candidates.includes("https://gcore.jsdelivr.net/gh/liuGuanYi-hub/readtrace-content@main/covers/douban_s4371408.webp"));
  assert.ok(candidates.includes("https://fastly.jsdelivr.net/gh/liuGuanYi-hub/readtrace-content@main/covers/douban_s4371408.webp"));
  assert.ok(candidates.includes("https://testingcf.jsdelivr.net/gh/liuGuanYi-hub/readtrace-content@main/covers/douban_s4371408.webp"));
  assert.ok(candidates.includes("https://cdn.statically.io/gh/liuGuanYi-hub/readtrace-content@main/covers/douban_s4371408.webp"));
  assert.ok(candidates.includes("https://raw.githubusercontent.com/liuGuanYi-hub/readtrace-content/main/covers/douban_s4371408.webp"));
}

// 2. Preserves .webp and wiki_prototype.png exception
{
  assert.equal(normalizeCoverKey("covers/bgm_100403.webp"), "covers/bgm_100403.webp");
  assert.equal(resolveCoverUrl("covers/wiki_prototype.png"), `${CONTENT_REPO_BASE}covers/wiki_prototype.png`);
  assert.equal(isPresetCoverKey("covers/douban_s4371408.jpg"), true);
}

// 3. Rejects XSS, traversal, and phone-local paths
{
  for (const bad of [
    "",
    null,
    "javascript:alert(1)",
    "data:image/svg+xml;base64,abc",
    "content://media/external/images/1",
    "/data/user/0/com.example.readtrace/files/covers/cover_123.jpg",
    "file:///android_asset/covers/a.webp",
    "covers/../secret.png",
    "covers/sub/dir.jpg",
    "covers/bad name.jpg",
    "covers/a.jpg?x=1",
  ]) {
    assert.deepEqual(resolveCoverCandidates(bad), [], `Expected empty for ${bad}`);
    assert.equal(resolveCoverUrl(bad), "");
    assert.equal(isValidCoverInput(bad), false);
  }
}

// 4. Keeps plain http(s) URLs and expands jsDelivr mirrors for explicit URLs
{
  assert.equal(safeHttpUrl("https://example.com/a.jpg"), "https://example.com/a.jpg");
  assert.deepEqual(resolveCoverCandidates("https://example.com/a.jpg"), ["https://example.com/a.jpg"]);
  assert.equal(isValidCoverInput("https://example.com/a.jpg"), true);
  assert.equal(isValidCoverInput("covers/bgm_100403.webp"), true);
  assert.ok(expandCdnMirrors("https://cdn.jsdelivr.net/gh/a/b@main/c.webp").length >= 6);
}

// 5. Cloud custom covers (rtcover://<id>) validate key safely without exposing unauthed img src
{
  const id = "0123456789abcdef0123456789abcdef";
  assert.equal(isCloudCoverKey(`rtcover://${id}`), true);
  assert.equal(extractCloudCoverId(`rtcover://${id}`), id);
  assert.equal(isValidCoverInput(`rtcover://${id}`), true);
  assert.deepEqual(resolveCoverCandidates(`rtcover://${id}`), []);
  for (const bad of ["rtcover://short", "rtcover://../escape123", "rtcover://bad/slash123"]) {
    assert.equal(isCloudCoverKey(bad), false, `Expected invalid ${bad}`);
    assert.equal(isValidCoverInput(bad), false, `Expected invalid input ${bad}`);
  }
}

console.log("web/coverResolver.js tests: ALL 5 SUITES PASSED");
