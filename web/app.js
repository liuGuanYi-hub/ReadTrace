import { isTombstone, mergeCollection, mergeRecord } from "./syncRecordMerger.js";
import { extractCloudCoverId, isValidCoverInput, resolveCoverCandidates } from "./coverResolver.js";

const STORAGE_SESSION = "rt_web_session";
const STORAGE_STATE = "rt_web_sync_state";
const STORAGE_THEME = "rt_web_theme";
const POLL_INTERVAL_MS = 30_000;
const WAKE_HINT_DELAY_MS = 2_500;
const MAX_PUSH_BATCH = 200;
const MAX_CONFLICT_RETRIES = 3;

const AVATAR_OPTIONS = [
  { key: "default_yue", glyph: "阅", label: "默认" },
  { key: "book_reader", glyph: "书", label: "书页" },
  { key: "film_director", glyph: "影", label: "胶片" },
  { key: "vintage_turntable", glyph: "音", label: "黑胶" },
  { key: "pixel_knight", glyph: "游", label: "手柄" },
  { key: "scroll_scholar", glyph: "记", label: "笔记" },
  { key: "sakura_otaku", glyph: "樱", label: "樱花" },
  { key: "philosophy_owl", glyph: "枭", label: "猫头鹰" },
  { key: "aurora_prism", glyph: "光", label: "微光" },
  { key: "origami_bird", glyph: "羽", label: "飞鸟" },
  { key: "time_capsule", glyph: "时", label: "沙漏" },
  { key: "coffee_cup", glyph: "茶", label: "咖啡" },
];

const LEGACY_AVATAR_GLYPHS = {
  star_folio: "星",
  ink_moss: "苔",
  vinyl_note: "音",
  film_frame: "影",
};

const MEDIA_LABELS = { book: "书籍", movie: "电影", anime: "番剧", game: "游戏", music: "音乐" };
const STATUS_LABELS = { wishlist: "想看", reading: "在看", finished: "看完", paused: "暂停", dropped: "弃看" };

const $ = (id) => document.getElementById(id);
const escapeHtml = (s) => String(s ?? "")
  .replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;")
  .replace(/"/g, "&quot;").replace(/'/g, "&#39;");

const avatarGlyph = (key) =>
  AVATAR_OPTIONS.find((a) => a.key === key)?.glyph || LEGACY_AVATAR_GLYPHS[key] || "阅";

const cloudCoverUrls = new Map();
const cloudCoverPending = new Map();

function clearCloudCoverCache() {
  for (const url of cloudCoverUrls.values()) {
    if (url) URL.revokeObjectURL(url);
  }
  cloudCoverUrls.clear();
  cloudCoverPending.clear();
}

async function fetchCloudCoverObjectUrl(coverId) {
  if (!coverId || !session?.accessToken) return null;
  if (cloudCoverUrls.has(coverId)) return cloudCoverUrls.get(coverId);
  if (cloudCoverPending.has(coverId)) return cloudCoverPending.get(coverId);
  const promise = (async () => {
    try {
      const resp = await fetch(apiUrl(`/sync/covers/${encodeURIComponent(coverId)}`), {
        method: "GET",
        headers: { Authorization: `Bearer ${session.accessToken}` },
      });
      if (resp.status === 404) {
        cloudCoverUrls.set(coverId, null);
        return null;
      }
      if (!resp.ok) return null;
      const blob = await resp.blob();
      const objUrl = URL.createObjectURL(blob);
      cloudCoverUrls.set(coverId, objUrl);
      return objUrl;
    } catch {
      return null;
    } finally {
      cloudCoverPending.delete(coverId);
    }
  })();
  cloudCoverPending.set(coverId, promise);
  return promise;
}

function hydrateCloudCovers(root) {
  if (!root) return;
  root.querySelectorAll("img.cloud-cover[data-cloud-cover]").forEach(async (img) => {
    const coverId = img.dataset.cloudCover;
    const objUrl = await fetchCloudCoverObjectUrl(coverId);
    if (!img.isConnected) return;
    if (objUrl) {
      img.src = objUrl;
      img.classList.remove("hidden");
    } else {
      img.remove();
    }
  });
}

function renderCoverFrameHtml(p, index = 0, variant = "card") {
  const cloudCoverId = extractCloudCoverId(p?.coverUrl);
  const candidates = cloudCoverId ? [] : resolveCoverCandidates(p?.coverUrl);
  const title = String(p?.title || "未命名").trim() || "未命名";
  const author = String(p?.author || "").trim();
  const paletteIdx = Math.abs(index) % 4;
  let imgTag = "";
  if (cloudCoverId) {
    const cachedUrl = cloudCoverUrls.get(cloudCoverId);
    imgTag = cachedUrl
      ? `<img class="cover-photo" src="${escapeHtml(cachedUrl)}" alt="" loading="lazy" />`
      : `<img class="cover-photo cloud-cover hidden" data-cloud-cover="${escapeHtml(cloudCoverId)}" alt="" />`;
  } else if (candidates.length) {
    const fallbacksAttr = candidates.length > 1
      ? ` data-fallbacks="${escapeHtml(candidates.slice(1).join("\n"))}"`
      : "";
    imgTag = `<img class="cover-photo" src="${escapeHtml(candidates[0])}" alt="" loading="lazy" referrerpolicy="no-referrer"${fallbacksAttr} />`;
  }
  return `
    <div class="cover-frame ${variant === "detail" ? "detail-cover-frame" : "card-cover-frame"}">
      <div class="cover-jacket jacket-${paletteIdx}" aria-hidden="true">
        <div class="jacket-title">${escapeHtml(title)}</div>
        ${author ? `<div class="jacket-rule"></div><div class="jacket-author">${escapeHtml(author)}</div>` : ""}
      </div>
      ${imgTag}
    </div>`;
}

function bindCoverFallbacks(root) {
  if (!root) return;
  root.querySelectorAll("img.cover-photo").forEach((img) => {
    const queue = (img.dataset.fallbacks || "").split("\n").filter(Boolean);
    img.addEventListener("error", () => {
      const next = queue.shift();
      if (next) {
        img.src = next;
      } else {
        img.remove();
      }
    });
  });
}

function makeUuid() {
  if (crypto.randomUUID) return crypto.randomUUID();
  return `rt-${Date.now()}-${Math.random().toString(16).slice(2, 10)}`;
}

function formatTime(epochMs) {
  if (!epochMs) return "";
  try {
    return new Intl.DateTimeFormat("zh-CN", {
      month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit",
    }).format(new Date(epochMs));
  } catch {
    return new Date(epochMs).toLocaleString();
  }
}

const DEFAULT_CLOUD_BASE_URL = "https://readtrace-sync-server.onrender.com";

let session = loadJson(STORAGE_SESSION, null);
let state = loadJson(STORAGE_STATE, { baseUrl: DEFAULT_CLOUD_BASE_URL, cursor: 0, records: [], pending: [] });
if (!state.baseUrl || !String(state.baseUrl).trim()) {
  state.baseUrl = DEFAULT_CLOUD_BASE_URL;
}
let selectedBookSyncId = null;
let displayedBookIds = [];
let activeAuthTab = "otp";
let selectedAvatarKey = session?.user?.avatarKey || "default_yue";
let avatarObjectUrl = null;
let loadedAvatarStamp = 0;
let lastConflictCount = 0;
let pollTimer = null;
let sseAbortController = null;
let sseReconnectTimer = null;
let otpCountdownTimer = null;
let syncInFlight = false;
let pendingResync = false;
let activeSlowRequests = 0;

function loadJson(key, fallback) {
  try {
    const raw = localStorage.getItem(key);
    return raw ? JSON.parse(raw) : fallback;
  } catch {
    return fallback;
  }
}

function saveState() {
  localStorage.setItem(STORAGE_STATE, JSON.stringify(state));
}

function saveSession(next) {
  session = next;
  if (next) localStorage.setItem(STORAGE_SESSION, JSON.stringify(next));
  else localStorage.removeItem(STORAGE_SESSION);
}

function banner(msg, level = "ok") {
  const el = $("banner");
  el.textContent = msg;
  if (level === true || level === "err") el.className = "status err";
  else if (level === "warn") el.className = "status warn";
  else el.className = "status";
  el.classList.remove("hidden");
}

function hideBanner() {
  $("banner").classList.add("hidden");
}

function apiUrl(path) {
  const base = (state.baseUrl || DEFAULT_CLOUD_BASE_URL).trim().replace(/\/+$/, "");
  return `${base}${path}`;
}

function syncConnSummary() {
  const base = (state.baseUrl || DEFAULT_CLOUD_BASE_URL).trim();
  $("connSummary").textContent = base.replace(/^https?:\/\//i, "");
}

function friendlyFetchError(err) {
  if (err?.name === "TypeError") {
    return new Error("网络不可达或被跨域策略拦截（若免费实例刚唤醒请再试一次，并确认后端已放行当前来源）");
  }
  return err;
}

async function fetchWithWakeHint(url, options = {}) {
  const startedAt = Date.now();
  let markedSlow = false;
  let intervalId = null;
  const slowTimer = setTimeout(() => {
    markedSlow = true;
    activeSlowRequests += 1;
    const renderHint = () => {
      const sec = Math.max(1, Math.round((Date.now() - startedAt) / 1000));
      banner(`正在唤醒云端服务（免费实例休眠冷启动通常需要 30～60 秒，已等待 ${sec}s），请稍候…`, "warn");
    };
    renderHint();
    intervalId = setInterval(renderHint, 1000);
  }, WAKE_HINT_DELAY_MS);

  try {
    return await fetch(url, options);
  } catch (err) {
    throw friendlyFetchError(err);
  } finally {
    clearTimeout(slowTimer);
    if (intervalId) clearInterval(intervalId);
    if (markedSlow) activeSlowRequests = Math.max(0, activeSlowRequests - 1);
  }
}

async function apiFetch(path, options = {}, allowRefresh = true) {
  const headers = { "Content-Type": "application/json", ...(options.headers || {}) };
  if (session?.accessToken) headers.Authorization = `Bearer ${session.accessToken}`;
  const resp = await fetchWithWakeHint(apiUrl(path), { ...options, headers });
  if (resp.status === 401 && allowRefresh && session?.refreshToken) {
    const rf = await fetchWithWakeHint(apiUrl("/auth/refresh"), {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ refreshToken: session.refreshToken }),
    });
    if (rf.ok) {
      saveSession(await rf.json());
      return apiFetch(path, options, false);
    }
    saveSession(null);
    closeAccountModal();
    renderAuthGate();
  }
  const data = await resp.json().catch(() => ({}));
  if (!resp.ok) throw new Error(data.message || `HTTP ${resp.status}`);
  return data;
}

function liveRecords(entityType) {
  return state.records.filter((r) => r.entityType === entityType && !isTombstone(r));
}

function queueLocalChange(change) {
  state.pending = state.pending.filter(
    (item) => !(item.entityType === change.entityType && item.syncId === change.syncId)
  );
  state.pending.push(change);
  state.records = mergeCollection(state.records, [{ ...change, rev: change.baseRev ?? 0 }]);
  saveState();
}

async function pullIncremental() {
  let hasMore = true;
  let totalPulled = 0;
  while (hasMore) {
    const data = await apiFetch(`/sync/pull?cursor=${state.cursor}&limit=200`, { method: "GET" });
    if (data.changes?.length) {
      state.records = mergeCollection(state.records, data.changes);
      totalPulled += data.changes.length;
    }
    state.cursor = data.nextCursor ?? state.cursor;
    hasMore = Boolean(data.hasMore);
  }
  saveState();
  return totalPulled;
}

async function pushPending(retryCount = 0) {
  if (!state.pending.length) return 0;
  const batch = state.pending.slice(0, MAX_PUSH_BATCH);
  const sentMap = new Map(batch.map((item) => [`${item.entityType}\u001f${item.syncId}`, item]));
  const data = await apiFetch("/sync/push", {
    method: "POST",
    body: JSON.stringify({ cursor: state.cursor, changes: batch }),
  });

  const accepted = data.accepted || [];
  const conflicts = data.conflicts || [];
  if (conflicts.length) lastConflictCount += conflicts.length;
  const retryQueue = [];
  const mergedIncoming = [...accepted];

  for (const conflict of conflicts) {
    const serverRec = conflict.serverRecord;
    const localChange = sentMap.get(`${serverRec.entityType}\u001f${serverRec.syncId}`);
    if (!localChange) {
      mergedIncoming.push(serverRec);
      continue;
    }
    const result = mergeRecord({ ...localChange, rev: localChange.baseRev ?? 0 }, serverRec);
    if (result.outcome === "KEEP_LOCAL" && retryCount < MAX_CONFLICT_RETRIES) {
      retryQueue.push({ ...localChange, baseRev: serverRec.rev ?? 0 });
    } else {
      mergedIncoming.push(serverRec);
    }
  }

  if (mergedIncoming.length) state.records = mergeCollection(state.records, mergedIncoming);
  state.cursor = data.serverCursor ?? state.cursor;

  const stillPending = state.pending.filter((item) => {
    const sent = sentMap.get(`${item.entityType}\u001f${item.syncId}`);
    return !sent || sent.updatedAtEpochMs !== item.updatedAtEpochMs || sent.deletedAtEpochMs !== item.deletedAtEpochMs;
  });
  state.pending = [...retryQueue, ...stillPending];
  saveState();

  if (retryQueue.length || state.pending.length >= MAX_PUSH_BATCH) {
    return accepted.length + await pushPending(retryCount + 1);
  }
  return accepted.length;
}

function displayNameOf(user) {
  if (!user) return "阅痕用户";
  if (user.nickname && user.nickname.trim()) return user.nickname.trim();
  if (user.email) return user.email.split("@")[0];
  return "阅痕用户";
}

function applyAvatarVisual() {
  const hasPhoto = Boolean(avatarObjectUrl);
  const headerImg = $("headerAvatarImg");
  const headerGlyph = $("headerAvatarGlyph");
  const passImg = $("passAvatarImg");
  const passGlyph = $("passAvatar");
  const removeBtn = $("removeAvatarBtn");
  if (hasPhoto) {
    headerImg.src = avatarObjectUrl;
    headerImg.classList.remove("hidden");
    headerGlyph.classList.add("hidden");
    passImg.src = avatarObjectUrl;
    passImg.classList.remove("hidden");
    passGlyph.classList.add("hidden");
    removeBtn?.classList.remove("hidden");
  } else {
    headerImg.classList.add("hidden");
    headerImg.removeAttribute("src");
    headerGlyph.classList.remove("hidden");
    passImg.classList.add("hidden");
    passImg.removeAttribute("src");
    passGlyph.classList.remove("hidden");
    removeBtn?.classList.add("hidden");
  }
}

function clearAvatarCache() {
  if (avatarObjectUrl) {
    URL.revokeObjectURL(avatarObjectUrl);
    avatarObjectUrl = null;
  }
  loadedAvatarStamp = 0;
  applyAvatarVisual();
}

async function syncAvatarIfNeeded(force = false) {
  const user = session?.user;
  if (!session?.accessToken || !user) {
    clearAvatarCache();
    return;
  }
  const stamp = Number(user.avatarUpdatedAtEpochMs || 0);
  if (!stamp) {
    clearAvatarCache();
    return;
  }
  if (!force && stamp === loadedAvatarStamp && avatarObjectUrl) {
    applyAvatarVisual();
    return;
  }
  try {
    const resp = await fetch(apiUrl("/auth/avatar"), {
      method: "GET",
      headers: { Authorization: `Bearer ${session.accessToken}` },
    });
    if (resp.status === 404) {
      clearAvatarCache();
      return;
    }
    if (!resp.ok) return;
    const blob = await resp.blob();
    if (avatarObjectUrl) URL.revokeObjectURL(avatarObjectUrl);
    avatarObjectUrl = URL.createObjectURL(blob);
    loadedAvatarStamp = stamp;
    applyAvatarVisual();
  } catch {
    // 头像加载失败保持单字印记兜底
  }
}

async function compressAvatarFile(file) {
  const bitmap = await createImageBitmap(file);
  const side = Math.min(bitmap.width, bitmap.height);
  const sx = Math.floor((bitmap.width - side) / 2);
  const sy = Math.floor((bitmap.height - side) / 2);
  const canvas = document.createElement("canvas");
  canvas.width = 256;
  canvas.height = 256;
  const ctx = canvas.getContext("2d");
  ctx.drawImage(bitmap, sx, sy, side, side, 0, 0, 256, 256);
  if (bitmap.close) bitmap.close();
  for (let q = 0.86; q >= 0.45; q -= 0.1) {
    const blob = await new Promise((resolve) => canvas.toBlob(resolve, "image/jpeg", q));
    if (blob && blob.size <= 262_144) return blob;
  }
  return null;
}

function updateHeaderIdentity() {
  const user = session?.user;
  if (!user) return;
  $("headerAvatarGlyph").textContent = avatarGlyph(user.avatarKey);
  $("headerNickname").textContent = displayNameOf(user);
  applyAvatarVisual();
  syncAvatarIfNeeded();
}

function updateConnStatus() {
  if (!session) {
    $("connStatus").textContent = "本地优先 · 跨端同步工作台";
    return;
  }
  const booksN = liveRecords("books").length;
  const notesN = liveRecords("notes").length;
  const mpN = liveRecords("book_mindprints").length;
  const rsN = liveRecords("reading_sessions").length;
  const extraParts = [];
  if (mpN) extraParts.push(`心智 ${mpN}`);
  if (rsN) extraParts.push(`打卡 ${rsN}`);
  const pendingSuffix = state.pending.length ? ` · 待推 ${state.pending.length}` : "";
  const extraSuffix = extraParts.length ? ` · ${extraParts.join(" / ")}` : "";
  $("connStatus").textContent = `游标 #${state.cursor} · 作品 ${booksN} / 笔记 ${notesN}${extraSuffix}${pendingSuffix}`;
}

async function refreshProfileSilent() {
  if (!session?.accessToken) return;
  try {
    const user = await apiFetch("/auth/me", { method: "GET" });
    saveSession({ ...session, user });
    updateHeaderIdentity();
    renderPassCard();
  } catch {
    // 忽略后台资料刷新异常，不打断主界面
  }
}

async function syncNow() {
  if (!session) return;
  if (syncInFlight) {
    pendingResync = true;
    return;
  }
  syncInFlight = true;
  lastConflictCount = 0;
  try {
    const pushed = await pushPending();
    const pulled = await pullIncremental();
    updateConnStatus();
    renderWorks();
    if (selectedBookSyncId) renderDetail(selectedBookSyncId);
    if (lastConflictCount > 0) {
      banner(`检测到 ${lastConflictCount} 条多端并发修改，已按最新时间自动合并（上传 ${pushed} / 拉取 ${pulled}）`, "warn");
    } else if (pulled > 0 || pushed > 0) {
      banner(`同步完成（上传 ${pushed} 条，拉取 ${pulled} 条）`);
    } else if (activeSlowRequests === 0 && $("banner").classList.contains("warn")) {
      banner("云端服务已唤醒，数据已是最新");
    }
  } catch (err) {
    banner(`同步失败：${err.message}`, "err");
  } finally {
    syncInFlight = false;
    if (pendingResync) {
      pendingResync = false;
      syncNow();
    }
  }
}

async function warmUpServer() {
  state.baseUrl = $("baseUrlInput").value.trim();
  saveState();
  syncConnSummary();
  const btn = $("warmUpBtn");
  const out = $("warmUpResult");
  btn.disabled = true;
  out.textContent = "检测中…";
  const t0 = Date.now();
  try {
    const resp = await fetchWithWakeHint(apiUrl("/health"), { method: "GET" });
    const json = await resp.json().catch(() => ({}));
    if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
    const elapsed = ((Date.now() - t0) / 1000).toFixed(1);
    out.textContent = `在线 · ${elapsed}s`;
    $("connDot").classList.add("online");
    banner(`云端服务已就绪（${json.service || "ok"} · ${elapsed}s）`);
  } catch (err) {
    out.textContent = "暂未连通";
    $("connDot").classList.remove("online");
    banner(`唤醒失败：${err.message}`, "err");
  } finally {
    btn.disabled = false;
  }
}

function switchAuthTab(tab) {
  const emailFieldByTab = { otp: "otpEmailInput", password: "pwEmailInput", register: "regEmailInput" };
  const currentEmail = $(emailFieldByTab[activeAuthTab])?.value.trim() || "";
  if (currentEmail) {
    Object.values(emailFieldByTab).forEach((id) => {
      if ($(id) && !$(id).value.trim()) $(id).value = currentEmail;
    });
  }
  activeAuthTab = tab;

  document.querySelectorAll("[data-auth-tab]").forEach((btn) => {
    const active = btn.dataset.authTab === tab;
    btn.classList.toggle("active", active);
    btn.setAttribute("aria-selected", active ? "true" : "false");
  });
  $("authTabOtp").classList.toggle("hidden", tab !== "otp");
  $("authTabPassword").classList.toggle("hidden", tab !== "password");
  $("authTabRegister").classList.toggle("hidden", tab !== "register");

  const titles = {
    otp: ["登录阅痕", "未注册邮箱将自动创建云端账号"],
    password: ["登录阅痕", "使用邮箱与已设置的密码登录"],
    register: ["注册阅痕", "凭内测邀请码创建并同步云端账号"],
  };
  const [title, subtitle] = titles[tab] || titles.otp;
  $("authCardTitle").textContent = title;
  $("authCardSubtitle").textContent = subtitle;
  hideBanner();
}

function switchAccountTab(tab) {
  document.querySelectorAll("[data-acc-tab]").forEach((btn) => {
    btn.classList.toggle("active", btn.dataset.accTab === tab);
  });
  $("accTabProfile").classList.toggle("hidden", tab !== "profile");
  $("accTabSessions").classList.toggle("hidden", tab !== "sessions");
  $("accTabSecurity").classList.toggle("hidden", tab !== "security");
  if (tab === "sessions") loadSessions();
}

function renderAvatarPicker() {
  const host = $("avatarPicker");
  host.innerHTML = AVATAR_OPTIONS.map((a) => `
    <button class="avatar-chip${selectedAvatarKey === a.key ? " selected" : ""}" data-avatar="${escapeHtml(a.key)}" type="button">
      <span class="glyph">${escapeHtml(a.glyph)}</span>
      <span>${escapeHtml(a.label)}</span>
    </button>
  `).join("");
  host.querySelectorAll("[data-avatar]").forEach((btn) => {
    btn.addEventListener("click", () => {
      selectedAvatarKey = btn.dataset.avatar;
      renderAvatarPicker();
      $("passAvatar").textContent = avatarGlyph(selectedAvatarKey);
    });
  });
}

function renderPassCard() {
  const user = session?.user;
  if (!user) return;
  selectedAvatarKey = user.avatarKey || "default_yue";
  $("passAvatar").textContent = avatarGlyph(selectedAvatarKey);
  $("passKicker").textContent = `READTRACE PASS · #CLOUD-${user.id ?? ""}`;
  $("passName").textContent = displayNameOf(user);
  $("passEmail").textContent = user.email || "";
  $("passBio").textContent = user.bio || "记录看过的作品，也记录当时的自己。";
  $("profileNicknameInput").value = user.nickname || "";
  $("profileBioInput").value = user.bio || "";
  $("currentPwGroup").classList.toggle("hidden", !user.hasPassword);
  $("passwordStateHint").textContent = user.hasPassword ? "已设置密码" : "尚未设置密码";
  applyAvatarVisual();
  renderAvatarPicker();
}

function openAccountModal() {
  renderPassCard();
  $("accountModal").classList.remove("hidden");
  refreshProfileSilent();
}

function closeAccountModal() {
  $("accountModal").classList.add("hidden");
}

async function loadSessions() {
  const host = $("sessionsList");
  host.innerHTML = `<div class="muted" style="padding:12px 0;">加载中…</div>`;
  try {
    const data = await apiFetch("/auth/sessions", { method: "GET" });
    const list = data.sessions || [];
    if (!list.length) {
      host.innerHTML = `<div class="muted" style="padding:12px 0;">暂无活跃设备</div>`;
      return;
    }
    host.innerHTML = list.map((s) => `
      <div class="session-item">
        <div>
          <div style="font-weight:600;font-size:14px;">
            ${escapeHtml(s.deviceName || "未知设备")}
            ${s.current ? `<span class="tag-soft">当前设备</span>` : ""}
          </div>
          <div class="muted">登录于 ${escapeHtml(formatTime(s.createdAtEpochMs))} · 有效期至 ${escapeHtml(formatTime(s.expiresAtEpochMs))}</div>
        </div>
        ${s.current
          ? `<span class="muted">本机</span>`
          : `<button class="btn btn-danger-text btn-sm" data-revoke="${escapeHtml(s.id)}" type="button">下线</button>`}
      </div>
    `).join("");
    host.querySelectorAll("[data-revoke]").forEach((btn) => {
      btn.addEventListener("click", async () => {
        if (!confirm("确定让该设备下线吗？下线后需重新登录。")) return;
        try {
          await apiFetch(`/auth/sessions/${encodeURIComponent(btn.dataset.revoke)}`, { method: "DELETE" });
          banner("已将该设备下线");
          loadSessions();
        } catch (err) {
          banner(`下线失败：${err.message}`, "err");
        }
      });
    });
  } catch (err) {
    host.innerHTML = `<div class="muted" style="padding:12px 0;">加载失败：${escapeHtml(err.message)}</div>`;
  }
}

function stopEventStream() {
  if (sseReconnectTimer) {
    clearTimeout(sseReconnectTimer);
    sseReconnectTimer = null;
  }
  if (sseAbortController) {
    sseAbortController.abort();
    sseAbortController = null;
  }
}

async function startEventStream() {
  stopEventStream();
  if (!session?.accessToken) return;
  const controller = new AbortController();
  sseAbortController = controller;
  try {
    const resp = await fetch(apiUrl("/sync/events"), {
      method: "GET",
      headers: {
        Authorization: `Bearer ${session.accessToken}`,
        Accept: "text/event-stream",
      },
      signal: controller.signal,
    });
    if (!resp.ok || !resp.body) {
      throw new Error(`SSE HTTP ${resp.status}`);
    }
    const reader = resp.body.getReader();
    const decoder = new TextDecoder("utf-8");
    let buffer = "";
    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      buffer += decoder.decode(value, { stream: true });
      const blocks = buffer.split("\n\n");
      buffer = blocks.pop() || "";
      for (const block of blocks) {
        if (block.includes("event:sync") || block.includes("event: sync")) {
          syncNow();
        }
      }
    }
  } catch (err) {
    if (controller.signal.aborted) return;
  } finally {
    if (sseAbortController === controller) {
      sseAbortController = null;
      if (session?.accessToken) {
        sseReconnectTimer = setTimeout(startEventStream, 5000);
      }
    }
  }
}

function renderAuthGate() {
  const loggedIn = Boolean(session?.accessToken);
  $("loginView").classList.toggle("hidden", loggedIn);
  $("appView").classList.toggle("hidden", !loggedIn);
  ["syncNowBtn", "exportMdBtn", "accountBtn"].forEach((id) => $(id).classList.toggle("hidden", !loggedIn));
  if (pollTimer) clearInterval(pollTimer);
  stopEventStream();
  if (loggedIn) {
    updateHeaderIdentity();
    updateConnStatus();
    renderWorks();
    refreshProfileSilent();
    syncNow();
    // 优先通过 SSE 实时接收变更通知（~1s 刷新），断线自动回退 30s 轮询
    startEventStream();
    pollTimer = setInterval(syncNow, POLL_INTERVAL_MS);
  } else {
    updateConnStatus();
  }
}

function startOtpCountdown(sec) {
  if (otpCountdownTimer) clearInterval(otpCountdownTimer);
  let remain = Math.max(1, Number(sec || 60));
  const btn = $("sendOtpBtn");
  btn.disabled = true;
  btn.textContent = `${remain}s 后重发`;
  otpCountdownTimer = setInterval(() => {
    remain -= 1;
    if (remain <= 0) {
      clearInterval(otpCountdownTimer);
      otpCountdownTimer = null;
      btn.disabled = false;
      btn.textContent = "重新发送";
    } else {
      btn.textContent = `${remain}s 后重发`;
    }
  }, 1000);
}

function renderWorks() {
  const q = $("searchInput").value.trim().toLowerCase();
  const media = $("mediaFilter").value;
  const books = liveRecords("books").filter((r) => {
    const p = r.payload || {};
    if (media !== "all" && (p.mediaType || "book") !== media) return false;
    if (q) {
      const hay = [p.title, p.author, ...(p.tags || [])].filter(Boolean).join(" ").toLowerCase();
      if (!hay.includes(q)) return false;
    }
    return true;
  });
  const grid = $("worksGrid");
  displayedBookIds = books.map((r) => r.syncId);
  if (!books.length) {
    grid.innerHTML = `<div class="muted" style="padding:20px 4px;">暂无匹配作品，点击上方「新增作品」或在手机端同步过来。</div>`;
    return;
  }
  grid.innerHTML = books.map((r, idx) => {
    const p = r.payload || {};
    const notesCount = liveRecords("notes").filter((n) => n.payload?.bookSyncId === r.syncId).length;
    const mediaLabel = MEDIA_LABELS[p.mediaType] || p.mediaType || "书籍";
    const statusLabel = STATUS_LABELS[p.status] || p.status || "";
    const ratingHtml = p.rating != null && p.rating !== "" ? ` · <span class="rating-pill">${escapeHtml(formatRating(p.rating))}</span>` : "";
    const selectedCls = r.syncId === selectedBookSyncId ? " selected" : "";
    return `
      <article class="card${selectedCls}" data-id="${escapeHtml(r.syncId)}">
        ${renderCoverFrameHtml(p, idx, "card")}
        <div class="card-body">
          <div class="card-title">${escapeHtml(p.title || "未命名")}</div>
          <div class="muted" style="margin-top:2px;">${escapeHtml(p.author || "佚名")} · ${escapeHtml(mediaLabel)} · ${escapeHtml(statusLabel)}${ratingHtml}</div>
          ${p.shortComment ? `<div class="card-comment">${escapeHtml(p.shortComment)}</div>` : ""}
          <div class="muted" style="margin-top:8px;">${notesCount} 条笔记 · rev ${escapeHtml(r.rev ?? 0)}</div>
        </div>
      </article>`;
  }).join("");
  bindCoverFallbacks(grid);
  hydrateCloudCovers(grid);
  grid.querySelectorAll(".card").forEach((el) => {
    el.addEventListener("click", () => {
      openBookDetail(el.dataset.id);
    });
  });
}

function updateSelectedCardHighlight() {
  $("worksGrid").querySelectorAll(".card").forEach((card) => {
    card.classList.toggle("selected", card.dataset.id === selectedBookSyncId);
  });
}

function setDetailVisibility(open) {
  $("detailPanel").classList.toggle("hidden", !open);
  $("detailBackdrop").classList.toggle("hidden", !open);
  $("workspaceSplit").classList.toggle("has-detail", open);
}

function openBookDetail(syncId, scrollCardIntoView = false) {
  if (!syncId) return;
  const changed = selectedBookSyncId !== syncId;
  selectedBookSyncId = syncId;
  updateSelectedCardHighlight();
  renderDetail(syncId);
  if (changed) {
    $("detailPanel").scrollTop = 0;
  }
  if (scrollCardIntoView) {
    const safeId = typeof CSS !== "undefined" && CSS.escape ? CSS.escape(syncId) : syncId.replace(/"/g, '\\"');
    const card = $("worksGrid").querySelector(`.card[data-id="${safeId}"]`);
    card?.scrollIntoView({ behavior: "smooth", block: "nearest" });
  }
}

function closeBookDetail() {
  selectedBookSyncId = null;
  updateSelectedCardHighlight();
  setDetailVisibility(false);
}

function formatDurationMs(ms) {
  const sec = Math.max(0, Math.round(Number(ms || 0) / 1000));
  const m = Math.floor(sec / 60);
  const s = sec % 60;
  return `${m}:${String(s).padStart(2, "0")}`;
}

function formatRating(val) {
  const n = Number(val);
  if (Number.isNaN(n)) return String(val ?? "");
  return n.toFixed(1).replace(/\.0$/, "");
}

function buildMindprintSvg(mp) {
  const dims = [
    ["思想", Number(mp.depthScore ?? 8)],
    ["文笔", Number(mp.artistryScore ?? 8)],
    ["情感", Number(mp.emotionScore ?? 8)],
    ["逻辑", Number(mp.logicScore ?? 8)],
    ["门槛", Number(mp.difficultyScore ?? 5)],
    ["治愈", Number(mp.healingScore ?? 8)],
  ];
  const cx = 80;
  const cy = 80;
  const maxR = 54;
  const pt = (idx, ratio) => {
    const angle = (-Math.PI / 2) + idx * (Math.PI / 3);
    return [cx + Math.cos(angle) * maxR * ratio, cy + Math.sin(angle) * maxR * ratio];
  };
  const poly = (ratio) => dims.map((_, i) => pt(i, ratio).map((n) => n.toFixed(1)).join(",")).join(" ");
  const dataPoly = dims.map(([, val], i) => pt(i, Math.max(0.05, Math.min(1, val / 10))).map((n) => n.toFixed(1)).join(",")).join(" ");
  const labels = dims.map(([name], i) => {
    const [lx, ly] = pt(i, 1.28);
    return `<text x="${lx.toFixed(1)}" y="${(ly + 4).toFixed(1)}" text-anchor="middle" fill="var(--muted)" font-size="10.5">${escapeHtml(name)}</text>`;
  }).join("");
  const grid = [0.33, 0.66, 1].map((r) => `<polygon points="${poly(r)}" fill="none" stroke="var(--line)" stroke-width="1"/>`).join("");
  const scoresHtml = dims.map(([name, val]) => `<div><span class="muted">${escapeHtml(name)}</span> <strong>${val.toFixed(1)}</strong></div>`).join("");
  return `
    <div class="radar-wrap">
      <svg width="160" height="160" viewBox="0 0 160 160" role="img" aria-label="六维心智雷达图">
        ${grid}
        <polygon points="${dataPoly}" fill="var(--accent-tint)" stroke="var(--accent)" stroke-width="1.8"/>
        ${labels}
      </svg>
      <div class="radar-scores">${scoresHtml}</div>
    </div>`;
}

function renderDetail(syncId) {
  const book = liveRecords("books").find((r) => r.syncId === syncId);
  const panel = $("detailPanel");
  if (!book) { setDetailVisibility(false); return; }
  const idx = displayedBookIds.indexOf(syncId);
  const prevId = idx > 0 ? displayedBookIds[idx - 1] : null;
  const nextId = idx >= 0 && idx < displayedBookIds.length - 1 ? displayedBookIds[idx + 1] : null;
  const p = book.payload || {};
  const byBook = (et) => liveRecords(et).filter((item) => item.payload?.bookSyncId === syncId);
  const notes = byBook("notes");
  const mindprint = byBook("book_mindprints")[0]?.payload || null;
  const sessions = byBook("reading_sessions");
  const characters = byBook("book_characters");
  const outlines = byBook("book_outlines").slice().sort((a, b) => (a.payload?.chapterOrder ?? 0) - (b.payload?.chapterOrder ?? 0));
  const locations = byBook("book_locations");
  const tracks = byBook("audio_tracks").slice().sort((a, b) => (a.payload?.trackOrder ?? 0) - (b.payload?.trackOrder ?? 0));
  const favorite = byBook("curator_favorites")[0]?.payload || null;

  const mediaLabel = MEDIA_LABELS[p.mediaType] || p.mediaType || "书籍";
  const statusLabel = STATUS_LABELS[p.status] || p.status || "";
  const tagsHtml = Array.isArray(p.tags) && p.tags.length
    ? `<div class="muted" style="margin-top:4px;">标签：${p.tags.map((t) => escapeHtml(t)).join(" / ")}</div>` : "";
  const favBadge = favorite
    ? `<span class="fav-badge">最爱 #${escapeHtml(favorite.rankOrder ?? 0)}${favorite.customTagline ? ` · ${escapeHtml(favorite.customTagline)}` : ""}</span>` : "";
  const totalMinutes = sessions.reduce((acc, s) => acc + Number(s.payload?.durationMinutes || 0), 0);

  setDetailVisibility(true);
  panel.innerHTML = `
    <div class="row-between" style="align-items:center;margin-bottom:10px;padding-bottom:10px;border-bottom:1px solid var(--line);">
      <div class="detail-nav-group">
        <button id="prevBookBtn" class="btn btn-ghost btn-sm" type="button"${prevId ? "" : " disabled"} title="上一部">‹ 上一部</button>
        <button id="nextBookBtn" class="btn btn-ghost btn-sm" type="button"${nextId ? "" : " disabled"} title="下一部">下一部 ›</button>
        ${idx >= 0 ? `<span class="muted" style="margin-left:4px;">${idx + 1} / ${displayedBookIds.length}</span>` : ""}
      </div>
      <button id="closeDetailBtn" class="btn btn-ghost btn-sm" type="button" title="关闭详情 (Esc)">关闭 ×</button>
    </div>
    <div class="detail-hero">
      ${renderCoverFrameHtml(p, idx >= 0 ? idx : 0, "detail")}
      <div class="detail-hero-body">
        <h3 style="margin:0;font-size:19px;">${escapeHtml(p.title || "未命名")}${favBadge}</h3>
        <div class="muted" style="margin-top:3px;">${escapeHtml(p.author || "佚名")} · ${escapeHtml(mediaLabel)} · ${escapeHtml(statusLabel)}${p.rating != null ? ` · 评分 ${escapeHtml(formatRating(p.rating))}` : ""} · rev ${escapeHtml(book.rev ?? 0)}</div>
        ${tagsHtml}
        <div class="row" style="margin-top:10px;">
          <button id="toggleEditBookBtn" class="btn btn-tinted btn-sm" type="button">编辑作品</button>
          <button id="deleteBookBtn" class="btn btn-danger-text btn-sm" type="button">软删除作品</button>
        </div>
      </div>
    </div>

    <form id="editWorkForm" class="edit-work-box hidden">
      <div class="form-grid">
        <div class="field-group"><label style="margin-top:0;">标题 *</label><input id="editTitleInput" type="text" required value="${escapeHtml(p.title || "")}" /></div>
        <div class="field-group"><label style="margin-top:0;">作者 / 创作者</label><input id="editAuthorInput" type="text" value="${escapeHtml(p.author || "")}" /></div>
        <div class="field-group"><label style="margin-top:0;">媒介</label>
          <select id="editMediaInput">${Object.entries(MEDIA_LABELS).map(([k, v]) => `<option value="${k}"${(p.mediaType || "book") === k ? " selected" : ""}>${v}</option>`).join("")}</select>
        </div>
        <div class="field-group"><label style="margin-top:0;">状态</label>
          <select id="editStatusInput">${Object.entries(STATUS_LABELS).map(([k, v]) => `<option value="${k}"${(p.status || "wishlist") === k ? " selected" : ""}>${v}</option>`).join("")}</select>
        </div>
        <div class="field-group"><label style="margin-top:0;">评分（0～10）</label><input id="editRatingInput" type="number" min="0" max="10" step="0.1" value="${p.rating != null ? escapeHtml(p.rating) : ""}" /></div>
        <div class="field-group"><label style="margin-top:0;">标签（逗号分隔）</label><input id="editTagsInput" type="text" value="${escapeHtml((p.tags || []).join(", "))}" /></div>
      </div>
      <label>封面链接（支持 http/https、covers/ 或 rtcover:// 键）</label><input id="editCoverInput" type="text" inputmode="url" value="${escapeHtml(p.coverUrl || "")}" />
      <label>短评</label><textarea id="editCommentInput">${escapeHtml(p.shortComment || "")}</textarea>
      <label>长评 / 读后感</label><textarea id="editReviewInput">${escapeHtml(p.review || "")}</textarea>
      <div class="row">
        <button class="btn btn-primary btn-sm" type="submit">保存修改并同步</button>
        <button id="cancelEditBookBtn" class="btn btn-ghost btn-sm" type="button">取消</button>
      </div>
    </form>

    ${p.shortComment ? `<div class="note">${escapeHtml(p.shortComment)}</div>` : ""}
    ${p.review ? `<div class="note">${escapeHtml(p.review)}</div>` : ""}

    ${mindprint ? `<div class="ext-section"><h4 style="margin:0;font-size:14.5px;">六维心智模型</h4>${buildMindprintSvg(mindprint)}</div>` : ""}

    <div class="ext-section">
      <h4 style="margin:0 0 6px;font-size:14.5px;">笔记（${notes.length}）</h4>
      ${notes.map((n) => `
        <div class="note">
          <div>${escapeHtml(n.payload?.content || "")}</div>
          <div class="row" style="margin-top:6px;">
            <button class="btn btn-danger-text btn-sm" data-del="${escapeHtml(n.syncId)}" type="button">软删除</button>
          </div>
        </div>`).join("") || `<div class="muted">暂无笔记</div>`}
      <form id="inlineNoteForm" style="margin-top:16px;">
        <label for="inlineNoteInput" style="margin-top:0;">追加笔记</label>
        <textarea id="inlineNoteInput" placeholder="记录摘录、想法或灵光一现…"></textarea>
        <div class="row">
          <button class="btn btn-primary btn-sm" type="submit">保存笔记并同步</button>
        </div>
      </form>
    </div>

    ${sessions.length ? `
      <div class="ext-section">
        <h4 style="margin:0;font-size:14.5px;">阅读打卡（共 ${totalMinutes} 分钟 · ${sessions.length} 次）</h4>
        <div class="ext-grid">
          ${sessions.map((s) => `<div class="ext-item"><strong>${escapeHtml(s.payload?.durationMinutes ?? 0)} 分钟</strong>${s.payload?.pagesRead ? ` · ${escapeHtml(s.payload.pagesRead)} 页` : ""}${s.payload?.thought ? `<div class="muted" style="margin-top:4px;">${escapeHtml(s.payload.thought)}</div>` : ""}</div>`).join("")}
        </div>
      </div>` : ""}

    ${characters.length ? `
      <div class="ext-section">
        <h4 style="margin:0;font-size:14.5px;">人物角色谱（${characters.length}）</h4>
        <div class="ext-grid">
          ${characters.map((c) => `<div class="ext-item"><strong>${escapeHtml(c.payload?.name || "")}</strong>${c.payload?.roleTitle ? ` <span class="muted">· ${escapeHtml(c.payload.roleTitle)}</span>` : ""}${c.payload?.description ? `<div class="muted" style="margin-top:4px;">${escapeHtml(c.payload.description)}</div>` : ""}</div>`).join("")}
        </div>
      </div>` : ""}

    ${outlines.length ? `
      <div class="ext-section">
        <h4 style="margin:0;font-size:14.5px;">章节大纲（${outlines.length}）</h4>
        ${outlines.map((o) => `<div class="ext-item" style="margin-top:8px;"><strong>第 ${escapeHtml(o.payload?.chapterOrder ?? 1)} 章 · ${escapeHtml(o.payload?.title || "")}</strong><div class="muted" style="margin-top:3px;">${escapeHtml(o.payload?.summary || "")}</div></div>`).join("")}
      </div>` : ""}

    ${locations.length ? `
      <div class="ext-section">
        <h4 style="margin:0;font-size:14.5px;">空间地标（${locations.length}）</h4>
        <div class="ext-grid">
          ${locations.map((l) => `<div class="ext-item"><strong>${escapeHtml(l.payload?.name || "")}</strong> <span class="muted">${escapeHtml(l.payload?.locationType || "")}</span>${l.payload?.significance ? `<div class="muted" style="margin-top:4px;">${escapeHtml(l.payload.significance)}</div>` : ""}</div>`).join("")}
        </div>
      </div>` : ""}

    ${tracks.length ? `
      <div class="ext-section">
        <h4 style="margin:0;font-size:14.5px;">关联音轨元数据（${tracks.length}）</h4>
        ${tracks.map((t) => `<div class="ext-item" style="margin-top:6px;">${escapeHtml(t.payload?.trackOrder ?? 1)}. <strong>${escapeHtml(t.payload?.title || "")}</strong> <span class="muted">· ${escapeHtml(formatDurationMs(t.payload?.durationMs))}</span></div>`).join("")}
      </div>` : ""}
  `;

  bindCoverFallbacks(panel);
  hydrateCloudCovers(panel);
  $("closeDetailBtn")?.addEventListener("click", closeBookDetail);
  $("prevBookBtn")?.addEventListener("click", () => { if (prevId) openBookDetail(prevId, true); });
  $("nextBookBtn")?.addEventListener("click", () => { if (nextId) openBookDetail(nextId, true); });
  $("toggleEditBookBtn").addEventListener("click", () => $("editWorkForm").classList.toggle("hidden"));
  $("cancelEditBookBtn").addEventListener("click", () => $("editWorkForm").classList.add("hidden"));
  $("editWorkForm").addEventListener("submit", async (e) => {
    e.preventDefault();
    const title = $("editTitleInput").value.trim();
    if (!title) return banner("标题不能为空", "err");
    const rawRating = $("editRatingInput").value.trim();
    let rating = null;
    if (rawRating !== "") {
      const parsed = Number(rawRating);
      if (Number.isNaN(parsed) || parsed < 0 || parsed > 10) return banner("评分需在 0～10 之间", "err");
      rating = parsed;
    }
    const rawCover = $("editCoverInput").value.trim();
    if (rawCover && !isValidCoverInput(rawCover)) return banner("封面链接仅支持 http(s)://、covers/ 或 rtcover:// 键", "err");
    const tags = $("editTagsInput").value.split(/[,，]/).map((t) => t.trim()).filter(Boolean);
    const now = Date.now();
    queueLocalChange({
      entityType: "books",
      syncId: book.syncId,
      baseRev: book.rev || 0,
      updatedAtEpochMs: Math.max(now, (book.updatedAtEpochMs || 0) + 1),
      deletedAtEpochMs: null,
      payload: {
        ...p,
        title,
        author: $("editAuthorInput").value.trim() || null,
        mediaType: $("editMediaInput").value,
        status: $("editStatusInput").value,
        rating,
        tags,
        coverUrl: rawCover || null,
        shortComment: $("editCommentInput").value.trim() || null,
        review: $("editReviewInput").value.trim() || null,
      },
    });
    renderWorks();
    renderDetail(syncId);
    banner(`已保存《${title}》修改，正在同步…`);
    await syncNow();
  });

  $("deleteBookBtn").addEventListener("click", async () => {
    if (!confirm(`确认软删除《${p.title || "未命名"}》？该删除会同步到其他设备。`)) return;
    const now = Date.now();
    queueLocalChange({ entityType: "books", syncId: book.syncId, baseRev: book.rev || 0, updatedAtEpochMs: now, deletedAtEpochMs: now, payload: {} });
    closeBookDetail();
    renderWorks();
    await syncNow();
  });

  $("inlineNoteForm").addEventListener("submit", async (e) => {
    e.preventDefault();
    const content = $("inlineNoteInput").value.trim();
    if (!content) return banner("请先输入笔记内容", "err");
    const now = Date.now();
    queueLocalChange({
      entityType: "notes",
      syncId: makeUuid(),
      baseRev: 0,
      updatedAtEpochMs: now,
      deletedAtEpochMs: null,
      payload: { bookSyncId: syncId, content, noteType: "thought", createdAt: new Date(now).toISOString() },
    });
    $("inlineNoteInput").value = "";
    renderWorks();
    renderDetail(syncId);
    await syncNow();
  });

  panel.querySelectorAll("[data-del]").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const target = notes.find((n) => n.syncId === btn.dataset.del);
      if (!target) return;
      const now = Date.now();
      queueLocalChange({ entityType: "notes", syncId: target.syncId, baseRev: target.rev || 0, updatedAtEpochMs: now, deletedAtEpochMs: now, payload: {} });
      renderWorks();
      renderDetail(syncId);
      await syncNow();
    });
  });
}

function toggleNewWorkPanel(show) {
  $("newWorkPanel").classList.toggle("hidden", !show);
  if (show) $("workTitleInput").focus();
}

function exportMarkdown() {
  const books = liveRecords("books");
  const notes = liveRecords("notes");
  const mindprints = liveRecords("book_mindprints");
  const sessions = liveRecords("reading_sessions");
  const characters = liveRecords("book_characters");
  const outlines = liveRecords("book_outlines");
  const locations = liveRecords("book_locations");
  const lines = ["# 阅痕 ReadTrace · Web 端导出", "", `> 作品 ${books.length} 部 · 笔记 ${notes.length} 条 · 心智 ${mindprints.length} 条 · 打卡 ${sessions.length} 次`, ""];
  for (const b of books) {
    const p = b.payload || {};
    lines.push(`## 《${p.title || "未命名"}》`, "", `- 创作者：${p.author || "未知"}`, `- 媒介：${MEDIA_LABELS[p.mediaType] || p.mediaType || "书籍"}`, `- 状态：${STATUS_LABELS[p.status] || p.status || ""}`);
    if (p.rating != null) lines.push(`- 评分：${formatRating(p.rating)}`);
    const bs = sessions.filter((s) => s.payload?.bookSyncId === b.syncId);
    if (bs.length) lines.push(`- 阅读打卡：${bs.reduce((a, x) => a + Number(x.payload?.durationMinutes || 0), 0)} 分钟（${bs.length} 次）`);
    const mp = mindprints.find((m) => m.payload?.bookSyncId === b.syncId)?.payload;
    if (mp) lines.push(`- 六维心智：思想 ${mp.depthScore} / 文笔 ${mp.artistryScore} / 情感 ${mp.emotionScore} / 逻辑 ${mp.logicScore} / 门槛 ${mp.difficultyScore} / 治愈 ${mp.healingScore}`);
    if (p.shortComment) lines.push("", `> ${p.shortComment}`);
    const bn = notes.filter((n) => n.payload?.bookSyncId === b.syncId);
    if (bn.length) {
      lines.push("", "### 笔记");
      for (const n of bn) lines.push(`> ${n.payload?.content || ""}`, "");
    }
    const bc = characters.filter((c) => c.payload?.bookSyncId === b.syncId);
    if (bc.length) {
      lines.push("", "### 人物");
      for (const c of bc) lines.push(`- **${c.payload?.name || ""}**${c.payload?.roleTitle ? `（${c.payload.roleTitle}）` : ""}${c.payload?.description ? `：${c.payload.description}` : ""}`);
    }
    const bo = outlines.filter((o) => o.payload?.bookSyncId === b.syncId).sort((a, x) => (a.payload?.chapterOrder ?? 0) - (x.payload?.chapterOrder ?? 0));
    if (bo.length) {
      lines.push("", "### 大纲");
      for (const o of bo) lines.push(`- 第 ${o.payload?.chapterOrder ?? 1} 章 ${o.payload?.title || ""}：${o.payload?.summary || ""}`);
    }
    const bl = locations.filter((l) => l.payload?.bookSyncId === b.syncId);
    if (bl.length) {
      lines.push("", "### 地标");
      for (const l of bl) lines.push(`- ${l.payload?.name || ""}（${l.payload?.locationType || ""}）`);
    }
    lines.push("", "---", "");
  }
  const blob = new Blob([lines.join("\n")], { type: "text/markdown;charset=utf-8" });
  const a = document.createElement("a");
  a.href = URL.createObjectURL(blob);
  a.download = "readtrace_web_export.md";
  a.click();
  URL.revokeObjectURL(a.href);
}

function applyTheme(theme) {
  document.documentElement.setAttribute("data-theme", theme);
  localStorage.setItem(STORAGE_THEME, theme);
  $("themeBtn").textContent = theme === "dark" ? "温纸" : "夜读";
}

function finishAuthSuccess(auth, msg) {
  saveSession(auth);
  banner(msg);
  renderAuthGate();
}

// 初始化主题与地址
applyTheme(localStorage.getItem(STORAGE_THEME) || "light");
$("baseUrlInput").value = state.baseUrl || DEFAULT_CLOUD_BASE_URL;
syncConnSummary();

// 事件绑定
document.querySelectorAll("[data-auth-tab]").forEach((btn) => {
  btn.addEventListener("click", () => switchAuthTab(btn.dataset.authTab));
});
$("forgotPwBtn")?.addEventListener("click", () => {
  switchAuthTab("otp");
  banner("请使用邮箱验证码登录，登录后在「账号与安全 → 安全设置」中重设密码");
  $("otpEmailInput").focus();
});
document.querySelectorAll("[data-acc-tab]").forEach((btn) => {
  btn.addEventListener("click", () => switchAccountTab(btn.dataset.accTab));
});
document.querySelectorAll("[data-toggle-pw]").forEach((btn) => {
  btn.addEventListener("click", () => {
    const input = $(btn.dataset.togglePw);
    const show = input.type === "password";
    input.type = show ? "text" : "password";
    btn.textContent = show ? "隐藏" : "显示";
  });
});

$("toggleConnBtn").addEventListener("click", () => $("connDrawer").classList.toggle("hidden"));
$("baseUrlInput").addEventListener("input", () => {
  state.baseUrl = $("baseUrlInput").value.trim();
  saveState();
  syncConnSummary();
});
$("warmUpBtn").addEventListener("click", warmUpServer);

$("sendOtpBtn").addEventListener("click", async () => {
  state.baseUrl = $("baseUrlInput").value.trim();
  saveState();
  const email = $("otpEmailInput").value.trim();
  if (!email) return banner("请先填写邮箱地址", "err");
  $("sendOtpBtn").disabled = true;
  try {
    const res = await apiFetch("/auth/otp/send", { method: "POST", body: JSON.stringify({ email, purpose: "login" }) }, false);
    startOtpCountdown(res.cooldownSeconds || 60);
    banner("验证码已发送，请查收邮件（5 分钟内有效）");
  } catch (err) {
    $("sendOtpBtn").disabled = false;
    banner(err.message, "err");
  }
});

$("verifyOtpBtn").addEventListener("click", async () => {
  state.baseUrl = $("baseUrlInput").value.trim();
  saveState();
  const email = $("otpEmailInput").value.trim();
  const code = $("otpCodeInput").value.trim();
  if (!email || !/^\d{6}$/.test(code)) return banner("请填写正确邮箱与 6 位数字验证码", "err");
  $("verifyOtpBtn").disabled = true;
  try {
    const auth = await apiFetch("/auth/otp/verify", {
      method: "POST",
      body: JSON.stringify({ email, code, deviceName: "ReadTrace-Web" }),
    }, false);
    finishAuthSuccess(auth, "登录成功，正在同步云端藏库…");
  } catch (err) {
    banner(err.message, "err");
  } finally {
    $("verifyOtpBtn").disabled = false;
  }
});

$("authTabPassword").addEventListener("submit", async (e) => {
  e.preventDefault();
  state.baseUrl = $("baseUrlInput").value.trim();
  saveState();
  const email = $("pwEmailInput").value.trim();
  const password = $("pwPasswordInput").value;
  if (!email || !password) return banner("请填写邮箱和密码", "err");
  $("pwLoginBtn").disabled = true;
  try {
    const auth = await apiFetch("/auth/login/password", {
      method: "POST",
      body: JSON.stringify({ email, password, deviceName: "ReadTrace-Web" }),
    }, false);
    finishAuthSuccess(auth, "密码登录成功，正在同步云端藏库…");
  } catch (err) {
    banner(err.message, "err");
  } finally {
    $("pwLoginBtn").disabled = false;
  }
});

$("authTabRegister").addEventListener("submit", async (e) => {
  e.preventDefault();
  state.baseUrl = $("baseUrlInput").value.trim();
  saveState();
  const inviteCode = $("regInviteInput").value.trim();
  const nickname = $("regNicknameInput").value.trim();
  const email = $("regEmailInput").value.trim();
  const password = $("regPasswordInput").value;
  if (!inviteCode || !email || password.length < 8) return banner("请填写邀请码、邮箱和至少 8 位密码", "err");
  $("regSubmitBtn").disabled = true;
  try {
    const auth = await apiFetch("/auth/register/password", {
      method: "POST",
      body: JSON.stringify({ email, password, inviteCode, nickname: nickname || null, deviceName: "ReadTrace-Web" }),
    }, false);
    finishAuthSuccess(auth, "账号创建成功，欢迎进入阅痕");
  } catch (err) {
    banner(err.message, "err");
  } finally {
    $("regSubmitBtn").disabled = false;
  }
});

$("syncNowBtn").addEventListener("click", syncNow);
$("exportMdBtn").addEventListener("click", exportMarkdown);
$("accountBtn").addEventListener("click", openAccountModal);
$("closeAccountBtn").addEventListener("click", closeAccountModal);
$("accountModal").addEventListener("click", (e) => {
  if (e.target === $("accountModal")) closeAccountModal();
});
$("refreshSessionsBtn").addEventListener("click", loadSessions);

$("uploadAvatarBtn").addEventListener("click", () => {
  $("avatarFileInput").click();
});

$("avatarFileInput").addEventListener("change", async (e) => {
  const file = e.target.files?.[0];
  e.target.value = "";
  if (!file) return;
  $("uploadAvatarBtn").disabled = true;
  try {
    const blob = await compressAvatarFile(file);
    if (!blob) throw new Error("图片压缩后仍超过 256 KB，请换一张图片重试");
    const resp = await fetchWithWakeHint(apiUrl("/auth/avatar"), {
      method: "PUT",
      headers: {
        Authorization: `Bearer ${session.accessToken}`,
        "Content-Type": "image/jpeg",
      },
      body: blob,
    });
    const user = await resp.json().catch(() => ({}));
    if (!resp.ok) throw new Error(user.message || `HTTP ${resp.status}`);
    saveSession({ ...session, user });
    if (avatarObjectUrl) URL.revokeObjectURL(avatarObjectUrl);
    avatarObjectUrl = URL.createObjectURL(blob);
    loadedAvatarStamp = Number(user.avatarUpdatedAtEpochMs || Date.now());
    updateHeaderIdentity();
    renderPassCard();
    banner("头像已上传并同步到云端");
  } catch (err) {
    banner(`头像上传失败：${err.message}`, "err");
  } finally {
    $("uploadAvatarBtn").disabled = false;
  }
});

$("removeAvatarBtn").addEventListener("click", async () => {
  $("removeAvatarBtn").disabled = true;
  try {
    const user = await apiFetch("/auth/avatar", { method: "DELETE" });
    saveSession({ ...session, user });
    clearAvatarCache();
    updateHeaderIdentity();
    renderPassCard();
    banner("已恢复单字印记头像");
  } catch (err) {
    banner(`移除头像失败：${err.message}`, "err");
  } finally {
    $("removeAvatarBtn").disabled = false;
  }
});

$("accTabProfile").addEventListener("submit", async (e) => {
  e.preventDefault();
  $("saveProfileBtn").disabled = true;
  try {
    const user = await apiFetch("/auth/profile", {
      method: "PUT",
      body: JSON.stringify({
        nickname: $("profileNicknameInput").value.trim() || null,
        avatarKey: selectedAvatarKey,
        bio: $("profileBioInput").value.trim() || null,
      }),
    });
    saveSession({ ...session, user });
    updateHeaderIdentity();
    renderPassCard();
    banner("个人资料已同步到云端");
  } catch (err) {
    banner(`保存失败：${err.message}`, "err");
  } finally {
    $("saveProfileBtn").disabled = false;
  }
});

$("setPasswordForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const newPassword = $("newPwInput").value;
  const currentPassword = $("currentPwInput").value;
  if (newPassword.length < 8) return banner("新密码至少 8 位", "err");
  $("savePasswordBtn").disabled = true;
  try {
    await apiFetch("/auth/password/set", {
      method: "POST",
      body: JSON.stringify({
        currentPassword: session?.user?.hasPassword ? currentPassword : null,
        newPassword,
      }),
    });
    $("currentPwInput").value = "";
    $("newPwInput").value = "";
    saveSession({ ...session, user: { ...session.user, hasPassword: true } });
    renderPassCard();
    banner("登录密码已更新");
  } catch (err) {
    banner(`更新密码失败：${err.message}`, "err");
  } finally {
    $("savePasswordBtn").disabled = false;
  }
});

$("logoutBtn").addEventListener("click", async () => {
  await apiFetch("/auth/logout", { method: "POST" }).catch(() => {});
  clearAvatarCache();
  clearCloudCoverCache();
  saveSession(null);
  state = { baseUrl: state.baseUrl, cursor: 0, records: [], pending: [] };
  saveState();
  closeAccountModal();
  closeBookDetail();
  renderAuthGate();
});

$("deleteAccBtn").addEventListener("click", async () => {
  if (!confirm("确认注销云端账号并清空全部同步数据？此操作不可恢复。")) return;
  try {
    await apiFetch("/auth/account", { method: "DELETE" });
    clearAvatarCache();
    clearCloudCoverCache();
    saveSession(null);
    state = { baseUrl: state.baseUrl, cursor: 0, records: [], pending: [] };
    saveState();
    closeAccountModal();
    closeBookDetail();
    banner("云端账号与同步数据已清空");
    renderAuthGate();
  } catch (err) {
    banner(err.message, "err");
  }
});

$("newWorkBtn").addEventListener("click", () => {
  toggleNewWorkPanel($("newWorkPanel").classList.contains("hidden"));
});
$("cancelWorkBtn").addEventListener("click", () => toggleNewWorkPanel(false));
$("newWorkForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const title = $("workTitleInput").value.trim();
  if (!title) return banner("请填写作品标题", "err");
  const rawRating = $("workRatingInput").value.trim();
  let rating = null;
  if (rawRating !== "") {
    const parsed = Number(rawRating);
    if (Number.isNaN(parsed) || parsed < 0 || parsed > 10) return banner("评分需在 0～10 之间", "err");
    rating = parsed;
  }
  const rawCover = $("workCoverInput").value.trim();
  if (rawCover && !isValidCoverInput(rawCover)) return banner("封面链接仅支持 http(s)://、covers/ 或 rtcover:// 键", "err");
  const tags = $("workTagsInput").value.split(/[,，]/).map((t) => t.trim()).filter(Boolean);
  const now = Date.now();
  const syncId = makeUuid();
  queueLocalChange({
    entityType: "books",
    syncId,
    baseRev: 0,
    updatedAtEpochMs: now,
    deletedAtEpochMs: null,
    payload: {
      title,
      author: $("workAuthorInput").value.trim() || null,
      mediaType: $("workMediaInput").value,
      status: $("workStatusInput").value,
      rating,
      tags,
      coverUrl: rawCover || null,
      shortComment: $("workCommentInput").value.trim() || null,
      createdAt: new Date(now).toISOString(),
    },
  });
  $("newWorkForm").reset();
  toggleNewWorkPanel(false);
  selectedBookSyncId = syncId;
  renderWorks();
  renderDetail(syncId);
  banner(`已新增《${title}》，正在同步到云端…`);
  await syncNow();
});

$("newNoteBtn").addEventListener("click", () => {
  if (!selectedBookSyncId) return banner("请先点击选择一部作品，再添加笔记", "err");
  renderDetail(selectedBookSyncId);
  $("inlineNoteInput")?.focus();
  $("inlineNoteInput")?.scrollIntoView({ behavior: "smooth", block: "center" });
});

$("searchInput").addEventListener("input", renderWorks);
$("detailBackdrop")?.addEventListener("click", closeBookDetail);
document.addEventListener("keydown", (e) => {
  if (e.key === "Escape" && selectedBookSyncId && $("accountModal").classList.contains("hidden")) {
    closeBookDetail();
  }
});
$("mediaFilter").addEventListener("change", renderWorks);
$("themeBtn").addEventListener("click", () => {
  const dark = document.documentElement.getAttribute("data-theme") === "dark";
  applyTheme(dark ? "light" : "dark");
});
document.addEventListener("visibilitychange", () => {
  if (document.visibilityState === "visible" && session) syncNow();
});

renderAuthGate();
