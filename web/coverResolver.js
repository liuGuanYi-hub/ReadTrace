/**
 * 阅痕跨端封面 URL 解析器（零依赖纯函数，与 Android CoverImageHelper / 服务端 ShareHtmlRenderer 对齐）。
 *
 * 约定：
 * - Android 预置与精选库把封面存为相对键 `covers/<stem>.<ext>`（如 `covers/douban_s4371408.jpg`），
 *   实际托管于 `liuGuanYi-hub/readtrace-content@main` 的 `.webp` 文件（仅 `wiki_prototype.png` 保留原后缀）。
 * - 手机私有路径（`/data/user/...`、`content://...`）等非网络/非预置键返回空候选，交由文字封套兜底。
 */

export const CONTENT_REPO_BASE = "https://cdn.jsdelivr.net/gh/liuGuanYi-hub/readtrace-content@main/";
export const CLOUD_COVER_PREFIX = "rtcover://";

const COVER_KEY_EXCEPTIONS = Object.freeze({
  "covers/wiki_prototype.png": "covers/wiki_prototype.png",
});

const JSDELIVR_MIRRORS = Object.freeze([
  "cdn.jsdelivr.net",
  "gcore.jsdelivr.net",
  "fastly.jsdelivr.net",
  "testingcf.jsdelivr.net",
]);

const SAFE_COVER_KEY_RE = /^covers\/[A-Za-z0-9._-]+$/i;
const CLOUD_COVER_ID_RE = /^[A-Za-z0-9_-]{8,64}$/;

export function extractCloudCoverId(raw) {
  const trimmed = String(raw ?? "").trim();
  if (!trimmed.toLowerCase().startsWith(CLOUD_COVER_PREFIX)) return "";
  const id = trimmed.slice(CLOUD_COVER_PREFIX.length);
  return CLOUD_COVER_ID_RE.test(id) ? id : "";
}

export function isCloudCoverKey(raw) {
  return Boolean(extractCloudCoverId(raw));
}

export function safeHttpUrl(raw) {
  const trimmed = String(raw ?? "").trim();
  return /^https?:\/\//i.test(trimmed) ? trimmed : "";
}

export function normalizeCoverKey(raw) {
  const trimmed = String(raw ?? "").trim();
  if (!SAFE_COVER_KEY_RE.test(trimmed) || trimmed.includes("..")) return "";
  const lower = trimmed.toLowerCase();
  if (COVER_KEY_EXCEPTIONS[lower]) return COVER_KEY_EXCEPTIONS[lower];
  return trimmed.replace(/\.(jpe?g|png)$/i, ".webp");
}

export function isPresetCoverKey(raw) {
  return Boolean(normalizeCoverKey(raw));
}

export function isValidCoverInput(raw) {
  return Boolean(safeHttpUrl(raw) || isPresetCoverKey(raw) || isCloudCoverKey(raw));
}

export function expandCdnMirrors(url) {
  const safe = safeHttpUrl(url);
  if (!safe) return [];
  const jsdPrefix = "https://cdn.jsdelivr.net/gh/";
  if (!safe.toLowerCase().startsWith(jsdPrefix)) {
    if (/jsdelivr\.net/i.test(safe)) {
      const unique = [safe];
      for (const host of JSDELIVR_MIRRORS) {
        const variant = safe.replace(/https?:\/\/[^/]*jsdelivr\.net/i, `https://${host}`);
        if (!unique.includes(variant)) unique.push(variant);
      }
      return unique;
    }
    return [safe];
  }
  const ghSpec = safe.slice(jsdPrefix.length); // owner/repo@ref/path
  const atIdx = ghSpec.indexOf("@");
  const slashAfterRef = atIdx > 0 ? ghSpec.indexOf("/", atIdx) : -1;
  const candidates = JSDELIVR_MIRRORS.map((host) => `https://${host}/gh/${ghSpec}`);
  candidates.push(`https://cdn.statically.io/gh/${ghSpec}`);
  if (atIdx > 0 && slashAfterRef > atIdx) {
    const ownerRepo = ghSpec.slice(0, atIdx);
    const ref = ghSpec.slice(atIdx + 1, slashAfterRef);
    const path = ghSpec.slice(slashAfterRef + 1);
    candidates.push(`https://raw.githubusercontent.com/${ownerRepo}/${ref}/${path}`);
  }
  return [...new Set(candidates)];
}

export function resolveCoverCandidates(raw) {
  const trimmed = String(raw ?? "").trim();
  if (!trimmed) return [];
  if (safeHttpUrl(trimmed)) return expandCdnMirrors(trimmed);
  const key = normalizeCoverKey(trimmed);
  if (!key) return [];
  return expandCdnMirrors(`${CONTENT_REPO_BASE}${key}`);
}

export function resolveCoverUrl(raw) {
  return resolveCoverCandidates(raw)[0] || "";
}
