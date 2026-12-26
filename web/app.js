import { isTombstone, mergeCollection, mergeRecord } from "./syncRecordMerger.js";

const STORAGE_SESSION = "rt_web_session";
const STORAGE_STATE = "rt_web_sync_state";
const STORAGE_THEME = "rt_web_theme";
const POLL_INTERVAL_MS = 30_000;
const WAKE_HINT_DELAY_MS = 2_500;
const MAX_PUSH_BATCH = 200;
const MAX_CONFLICT_RETRIES = 3;

const AVATAR_OPTIONS = [
  { key: "default_yue", glyph: "阅", label: "素阅" },
  { key: "time_capsule", glyph: "溯", label: "溯光" },
  { key: "star_folio", glyph: "星", label: "星册" },
  { key: "ink_moss", glyph: "苔", label: "苔墨" },
  { key: "vinyl_note", glyph: "音", label: "留声" },
  { key: "film_frame", glyph: "影", label: "银幕" },
];

const MEDIA_LABELS = { book: "书籍", movie: "电影", anime: "番剧", game: "游戏", music: "音乐" };
const STATUS_LABELS = { wishlist: "想看", reading: "在看", finished: "看完", paused: "暂停", dropped: "弃看" };

const $ = (id) => document.getElementById(id);
const escapeHtml = (s) => String(s ?? "")
  .replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;")
  .replace(/"/g, "&quot;").replace(/'/g, "&#39;");

const avatarGlyph = (key) => AVATAR_OPTIONS.find((a) => a.key === key)?.glyph || "阅";

function safeHttpUrl(raw) {
  const trimmed = String(raw ?? "").trim();
  return /^https?:\/\//i.test(trimmed) ? trimmed : "";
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

let session = loadJson(STORAGE_SESSION, null);
let state = loadJson(STORAGE_STATE, { baseUrl: "", cursor: 0, records: [], pending: [] });
let selectedBookSyncId = null;
let selectedAvatarKey = session?.user?.avatarKey || "default_yue";
let pollTimer = null;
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
  const base = (state.baseUrl || "").trim().replace(/\/+$/, "");
  return `${base}${path}`;
}

function syncConnSummary() {
  const base = (state.baseUrl || "").trim();
  $("connSummary").textContent = base ? base.replace(/^https?:\/\//i, "") : "同源后端";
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

function updateHeaderIdentity() {
  const user = session?.user;
  if (!user) return;
  $("headerAvatarGlyph").textContent = avatarGlyph(user.avatarKey);
  $("headerNickname").textContent = displayNameOf(user);
}

function updateConnStatus() {
  if (!session) {
    $("connStatus").textContent = "本地优先 · 跨端同步工作台";
    return;
  }
  const pendingSuffix = state.pending.length ? ` · 待推 ${state.pending.length}` : "";
  $("connStatus").textContent = `游标 #${state.cursor} · 作品 ${liveRecords("books").length} / 笔记 ${liveRecords("notes").length}${pendingSuffix}`;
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
  try {
    const pushed = await pushPending();
    const pulled = await pullIncremental();
    updateConnStatus();
    renderWorks();
    if (selectedBookSyncId) renderDetail(selectedBookSyncId);
    if (pulled > 0 || pushed > 0) {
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
  document.querySelectorAll("[data-auth-tab]").forEach((btn) => {
    const active = btn.dataset.authTab === tab;
    btn.classList.toggle("active", active);
    btn.setAttribute("aria-selected", active ? "true" : "false");
  });
  $("authTabOtp").classList.toggle("hidden", tab !== "otp");
  $("authTabPassword").classList.toggle("hidden", tab !== "password");
  $("authTabRegister").classList.toggle("hidden", tab !== "register");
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

function renderAuthGate() {
  const loggedIn = Boolean(session?.accessToken);
  $("loginView").classList.toggle("hidden", loggedIn);
  $("appView").classList.toggle("hidden", !loggedIn);
  ["syncNowBtn", "exportMdBtn", "accountBtn"].forEach((id) => $(id).classList.toggle("hidden", !loggedIn));
  if (pollTimer) clearInterval(pollTimer);
  if (loggedIn) {
    updateHeaderIdentity();
    updateConnStatus();
    renderWorks();
    refreshProfileSilent();
    syncNow();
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
  if (!books.length) {
    grid.innerHTML = `<div class="muted" style="padding:20px 4px;">暂无匹配作品，点击上方「新增作品」或在手机端同步过来。</div>`;
    return;
  }
  grid.innerHTML = books.map((r) => {
    const p = r.payload || {};
    const notesCount = liveRecords("notes").filter((n) => n.payload?.bookSyncId === r.syncId).length;
    const cover = safeHttpUrl(p.coverUrl);
    const mediaLabel = MEDIA_LABELS[p.mediaType] || p.mediaType || "书籍";
    const statusLabel = STATUS_LABELS[p.status] || p.status || "";
    const ratingHtml = p.rating != null && p.rating !== "" ? ` · <span class="rating-pill">${escapeHtml(p.rating)}</span>` : "";
    const selectedCls = r.syncId === selectedBookSyncId ? " selected" : "";
    return `
      <article class="card${selectedCls}" data-id="${escapeHtml(r.syncId)}">
        ${cover ? `<img class="card-cover" src="${escapeHtml(cover)}" alt="" loading="lazy" />` : ""}
        <div class="card-body">
          <div class="card-title">${escapeHtml(p.title || "未命名")}</div>
          <div class="muted" style="margin-top:2px;">${escapeHtml(p.author || "佚名")} · ${escapeHtml(mediaLabel)} · ${escapeHtml(statusLabel)}${ratingHtml}</div>
          ${p.shortComment ? `<div class="card-comment">${escapeHtml(p.shortComment)}</div>` : ""}
          <div class="muted" style="margin-top:8px;">${notesCount} 条笔记 · rev ${escapeHtml(r.rev ?? 0)}</div>
        </div>
      </article>`;
  }).join("");
  grid.querySelectorAll("img.card-cover").forEach((img) => {
    img.addEventListener("error", () => img.remove(), { once: true });
  });
  grid.querySelectorAll(".card").forEach((el) => {
    el.addEventListener("click", () => {
      selectedBookSyncId = el.dataset.id;
      renderWorks();
      renderDetail(selectedBookSyncId);
    });
  });
}

function renderDetail(syncId) {
  const book = liveRecords("books").find((r) => r.syncId === syncId);
  const panel = $("detailPanel");
  if (!book) { panel.classList.add("hidden"); return; }
  const p = book.payload || {};
  const notes = liveRecords("notes").filter((n) => n.payload?.bookSyncId === syncId);
  const mediaLabel = MEDIA_LABELS[p.mediaType] || p.mediaType || "书籍";
  const statusLabel = STATUS_LABELS[p.status] || p.status || "";
  const tagsHtml = Array.isArray(p.tags) && p.tags.length
    ? `<div class="muted" style="margin-top:4px;">标签：${p.tags.map((t) => escapeHtml(t)).join(" / ")}</div>` : "";
  panel.classList.remove("hidden");
  panel.innerHTML = `
    <div class="row-between" style="align-items:flex-start;">
      <div>
        <h3 style="margin:0;font-size:19px;">${escapeHtml(p.title || "未命名")}</h3>
        <div class="muted" style="margin-top:3px;">${escapeHtml(p.author || "佚名")} · ${escapeHtml(mediaLabel)} · ${escapeHtml(statusLabel)} · rev ${escapeHtml(book.rev ?? 0)}</div>
        ${tagsHtml}
      </div>
      <button id="deleteBookBtn" class="btn btn-danger-text btn-sm" type="button">软删除作品</button>
    </div>
    ${p.shortComment ? `<div class="note">${escapeHtml(p.shortComment)}</div>` : ""}
    ${p.review ? `<div class="note">${escapeHtml(p.review)}</div>` : ""}
    <h4 style="margin:18px 0 6px;font-size:14.5px;">笔记（${notes.length}）</h4>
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
  `;

  $("deleteBookBtn").addEventListener("click", async () => {
    if (!confirm(`确认软删除《${p.title || "未命名"}》？该删除会同步到其他设备。`)) return;
    const now = Date.now();
    queueLocalChange({ entityType: "books", syncId: book.syncId, baseRev: book.rev || 0, updatedAtEpochMs: now, deletedAtEpochMs: now, payload: {} });
    selectedBookSyncId = null;
    renderWorks();
    panel.classList.add("hidden");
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
  const lines = ["# 阅痕 ReadTrace · Web 端导出", "", `> 作品 ${books.length} 部 · 笔记 ${notes.length} 条`, ""];
  for (const b of books) {
    const p = b.payload || {};
    lines.push(`## 《${p.title || "未命名"}》`, "", `- 创作者：${p.author || "未知"}`, `- 媒介：${MEDIA_LABELS[p.mediaType] || p.mediaType || "书籍"}`, `- 状态：${STATUS_LABELS[p.status] || p.status || ""}`);
    if (p.shortComment) lines.push("", `> ${p.shortComment}`);
    const bn = notes.filter((n) => n.payload?.bookSyncId === b.syncId);
    if (bn.length) {
      lines.push("", "### 笔记");
      for (const n of bn) lines.push(`> ${n.payload?.content || ""}`, "");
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
$("baseUrlInput").value = state.baseUrl || "";
syncConnSummary();

// 事件绑定
document.querySelectorAll("[data-auth-tab]").forEach((btn) => {
  btn.addEventListener("click", () => switchAuthTab(btn.dataset.authTab));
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
  saveSession(null);
  state = { baseUrl: state.baseUrl, cursor: 0, records: [], pending: [] };
  saveState();
  selectedBookSyncId = null;
  closeAccountModal();
  $("detailPanel").classList.add("hidden");
  renderAuthGate();
});

$("deleteAccBtn").addEventListener("click", async () => {
  if (!confirm("确认注销云端账号并清空全部同步数据？此操作不可恢复。")) return;
  try {
    await apiFetch("/auth/account", { method: "DELETE" });
    saveSession(null);
    state = { baseUrl: state.baseUrl, cursor: 0, records: [], pending: [] };
    saveState();
    selectedBookSyncId = null;
    closeAccountModal();
    $("detailPanel").classList.add("hidden");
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
  if (rawCover && !safeHttpUrl(rawCover)) return banner("封面链接仅支持 http:// 或 https://", "err");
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
$("mediaFilter").addEventListener("change", renderWorks);
$("themeBtn").addEventListener("click", () => {
  const dark = document.documentElement.getAttribute("data-theme") === "dark";
  applyTheme(dark ? "light" : "dark");
});
document.addEventListener("visibilitychange", () => {
  if (document.visibilityState === "visible" && session) syncNow();
});

renderAuthGate();
