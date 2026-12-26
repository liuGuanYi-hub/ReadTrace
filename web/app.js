import { isTombstone, mergeCollection, mergeRecord } from "./syncRecordMerger.js";

const STORAGE_SESSION = "rt_web_session";
const STORAGE_STATE = "rt_web_sync_state";
const POLL_INTERVAL_MS = 30_000;
const WAKE_HINT_DELAY_MS = 2_500;
const MAX_PUSH_BATCH = 200;
const MAX_CONFLICT_RETRIES = 3;

const MEDIA_LABELS = {
  book: "书籍",
  movie: "电影",
  anime: "番剧",
  game: "游戏",
  music: "音乐",
};

const STATUS_LABELS = {
  wishlist: "想看",
  reading: "在看",
  finished: "看完",
  paused: "暂停",
  dropped: "弃看",
};

const $ = (id) => document.getElementById(id);
const escapeHtml = (s) => String(s ?? "")
  .replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;")
  .replace(/"/g, "&quot;").replace(/'/g, "&#39;");

function safeHttpUrl(raw) {
  const trimmed = String(raw ?? "").trim();
  return /^https?:\/\//i.test(trimmed) ? trimmed : "";
}

function makeUuid() {
  if (crypto.randomUUID) return crypto.randomUUID();
  return `rt-${Date.now()}-${Math.random().toString(16).slice(2, 10)}`;
}

let session = loadJson(STORAGE_SESSION, null);
let state = loadJson(STORAGE_STATE, { baseUrl: "", cursor: 0, records: [], pending: [] });
let selectedBookSyncId = null;
let pollTimer = null;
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

function apiUrl(path) {
  const base = (state.baseUrl || "").trim().replace(/\/+$/, "");
  return `${base}${path}`;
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
  // Replace any older queued entry for the same logical key so push batches stay compact
  state.pending = state.pending.filter(
    (item) => !(item.entityType === change.entityType && item.syncId === change.syncId)
  );
  state.pending.push(change);
  // Optimistically merge into local state so UI updates immediately before network returns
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
    const key = `${serverRec.entityType}\u001f${serverRec.syncId}`;
    const localChange = sentMap.get(key);
    if (!localChange) {
      mergedIncoming.push(serverRec);
      continue;
    }
    const localAsRec = { ...localChange, rev: localChange.baseRev ?? 0 };
    const result = mergeRecord(localAsRec, serverRec);
    if (result.outcome === "KEEP_LOCAL" && retryCount < MAX_CONFLICT_RETRIES) {
      retryQueue.push({ ...localChange, baseRev: serverRec.rev ?? 0 });
    } else {
      mergedIncoming.push(serverRec);
    }
  }

  if (mergedIncoming.length) {
    state.records = mergeCollection(state.records, mergedIncoming);
  }
  state.cursor = data.serverCursor ?? state.cursor;

  // Keep any brand-new items appended while this push request was in flight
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

function updateConnStatus() {
  if (!session) {
    $("connStatus").textContent = "未登录 · 直连 /auth/* 与 /sync/*（零构建依赖）";
    return;
  }
  const pendingSuffix = state.pending.length ? ` · 待推 ${state.pending.length}` : "";
  $("connStatus").textContent = `${session.user?.email || "已登录"} · 游标 #${state.cursor} · 作品 ${liveRecords("books").length} / 笔记 ${liveRecords("notes").length}${pendingSuffix}`;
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
  const btn = $("warmUpBtn");
  const out = $("warmUpResult");
  btn.disabled = true;
  out.textContent = "检测中…";
  const t0 = Date.now();
  try {
    const data = await fetchWithWakeHint(apiUrl("/health"), { method: "GET" });
    const json = await data.json().catch(() => ({}));
    if (!data.ok) throw new Error(`HTTP ${data.status}`);
    const elapsed = ((Date.now() - t0) / 1000).toFixed(1);
    out.textContent = `在线（${elapsed}s · ${json.service || "ok"}）`;
    banner(`云端服务已就绪（耗时 ${elapsed}s）`);
  } catch (err) {
    out.textContent = "暂未连通";
    banner(`唤醒失败：${err.message}`, "err");
  } finally {
    btn.disabled = false;
  }
}

function renderAuthGate() {
  const loggedIn = Boolean(session?.accessToken);
  $("loginView").classList.toggle("hidden", loggedIn);
  $("appView").classList.toggle("hidden", !loggedIn);
  ["syncNowBtn", "exportMdBtn", "logoutBtn", "deleteAccBtn"].forEach((id) => {
    $(id).classList.toggle("hidden", !loggedIn);
  });
  if (pollTimer) clearInterval(pollTimer);
  if (loggedIn) {
    updateConnStatus();
    renderWorks();
    syncNow();
    pollTimer = setInterval(syncNow, POLL_INTERVAL_MS);
  } else {
    updateConnStatus();
  }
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
    grid.innerHTML = `<div class="muted">暂无匹配作品，可点击上方「新增作品」或从手机端同步过来。</div>`;
    return;
  }
  grid.innerHTML = books.map((r) => {
    const p = r.payload || {};
    const notesCount = liveRecords("notes").filter((n) => n.payload?.bookSyncId === r.syncId).length;
    const cover = safeHttpUrl(p.coverUrl);
    const mediaLabel = MEDIA_LABELS[p.mediaType] || p.mediaType || "书籍";
    const statusLabel = STATUS_LABELS[p.status] || p.status || "";
    const ratingText = p.rating != null && p.rating !== "" ? ` · ★ ${escapeHtml(p.rating)}` : "";
    const selectedCls = r.syncId === selectedBookSyncId ? " selected" : "";
    return `
      <article class="card${selectedCls}" data-id="${escapeHtml(r.syncId)}">
        ${cover ? `<img class="card-cover" src="${escapeHtml(cover)}" alt="" loading="lazy" />` : ""}
        <div class="card-body">
          <div style="font-weight:700;">${escapeHtml(p.title || "未命名")}</div>
          <div class="muted">${escapeHtml(p.author || "佚名")} · ${escapeHtml(mediaLabel)} · ${escapeHtml(statusLabel)}${ratingText}</div>
          ${p.shortComment ? `<div style="font-size:13px;margin-top:6px;">${escapeHtml(p.shortComment)}</div>` : ""}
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
    ? `<div class="muted" style="margin-top:4px;">标签：${p.tags.map((t) => escapeHtml(t)).join(" / ")}</div>`
    : "";
  panel.classList.remove("hidden");
  panel.innerHTML = `
    <div class="row" style="margin-top:0;justify-content:space-between;align-items:flex-start;">
      <div>
        <h3 style="margin:0;">${escapeHtml(p.title || "未命名")}</h3>
        <div class="muted">${escapeHtml(p.author || "佚名")} · ${escapeHtml(mediaLabel)} · ${escapeHtml(statusLabel)} · rev ${escapeHtml(book.rev ?? 0)}</div>
        ${tagsHtml}
      </div>
      <button id="deleteBookBtn" class="btn btn-danger" type="button">软删除作品</button>
    </div>
    ${p.shortComment ? `<div class="note">${escapeHtml(p.shortComment)}</div>` : ""}
    ${p.review ? `<div class="note">${escapeHtml(p.review)}</div>` : ""}
    <h4>笔记（${notes.length}）</h4>
    ${notes.map((n) => `
      <div class="note">
        <div>${escapeHtml(n.payload?.content || "")}</div>
        <div class="row" style="margin-top:6px;">
          <button class="btn btn-danger" data-del="${escapeHtml(n.syncId)}" type="button">软删除</button>
        </div>
      </div>`).join("") || `<div class="muted">暂无笔记</div>`}
    <form id="inlineNoteForm" style="margin-top:14px;">
      <label for="inlineNoteInput" style="margin-top:0;">追加笔记</label>
      <textarea id="inlineNoteInput" placeholder="记录摘录、想法或灵光一现…"></textarea>
      <div class="row">
        <button class="btn btn-primary" type="submit">保存笔记并同步</button>
      </div>
    </form>
  `;

  $("deleteBookBtn").addEventListener("click", async () => {
    if (!confirm(`确认软删除《${p.title || "未命名"}》？该删除会同步到其他设备。`)) return;
    const now = Date.now();
    queueLocalChange({
      entityType: "books",
      syncId: book.syncId,
      baseRev: book.rev || 0,
      updatedAtEpochMs: now,
      deletedAtEpochMs: now,
      payload: {},
    });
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
      payload: {
        bookSyncId: syncId,
        content,
        noteType: "thought",
        createdAt: new Date(now).toISOString(),
      },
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
      queueLocalChange({
        entityType: "notes",
        syncId: target.syncId,
        baseRev: target.rev || 0,
        updatedAtEpochMs: now,
        deletedAtEpochMs: now,
        payload: {},
      });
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

// Event bindings
$("baseUrlInput").value = state.baseUrl || "";
$("warmUpBtn").addEventListener("click", warmUpServer);

$("sendOtpBtn").addEventListener("click", async () => {
  state.baseUrl = $("baseUrlInput").value.trim();
  saveState();
  const email = $("emailInput").value.trim();
  if (!email) return banner("请先填写邮箱", "err");
  $("sendOtpBtn").disabled = true;
  try {
    await apiFetch("/auth/otp/send", { method: "POST", body: JSON.stringify({ email, purpose: "login" }) }, false);
    banner("验证码已发送，请查收邮件（5 分钟内有效）");
  } catch (err) {
    banner(err.message, "err");
  } finally {
    $("sendOtpBtn").disabled = false;
  }
});

$("verifyOtpBtn").addEventListener("click", async () => {
  state.baseUrl = $("baseUrlInput").value.trim();
  saveState();
  const email = $("emailInput").value.trim();
  const code = $("otpInput").value.trim();
  if (!email || !/^\d{6}$/.test(code)) return banner("请填写正确邮箱与 6 位数字验证码", "err");
  $("verifyOtpBtn").disabled = true;
  try {
    const auth = await apiFetch("/auth/otp/verify", {
      method: "POST",
      body: JSON.stringify({ email, code, deviceName: "ReadTrace-Web-MVP" }),
    }, false);
    saveSession(auth);
    banner("登录成功，正在同步云端藏库…");
    renderAuthGate();
  } catch (err) {
    banner(err.message, "err");
  } finally {
    $("verifyOtpBtn").disabled = false;
  }
});

$("syncNowBtn").addEventListener("click", syncNow);
$("exportMdBtn").addEventListener("click", exportMarkdown);
$("logoutBtn").addEventListener("click", async () => {
  await apiFetch("/auth/logout", { method: "POST" }).catch(() => {});
  saveSession(null);
  state = { baseUrl: state.baseUrl, cursor: 0, records: [], pending: [] };
  saveState();
  selectedBookSyncId = null;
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
    $("detailPanel").classList.add("hidden");
    banner("云端账号与同步数据已清空");
    renderAuthGate();
  } catch (err) {
    banner(err.message, "err");
  }
});

$("newWorkBtn").addEventListener("click", () => {
  const hidden = $("newWorkPanel").classList.contains("hidden");
  toggleNewWorkPanel(hidden);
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
    if (Number.isNaN(parsed) || parsed < 0 || parsed > 10) {
      return banner("评分需在 0～10 之间", "err");
    }
    rating = parsed;
  }
  const rawCover = $("workCoverInput").value.trim();
  if (rawCover && !safeHttpUrl(rawCover)) {
    return banner("封面链接仅支持 http:// 或 https://", "err");
  }
  const tags = $("workTagsInput").value
    .split(/[,，]/)
    .map((t) => t.trim())
    .filter(Boolean);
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
  if (!selectedBookSyncId) {
    banner("请先点击选择一部作品，再添加笔记", "err");
    return;
  }
  renderDetail(selectedBookSyncId);
  $("inlineNoteInput")?.focus();
  $("inlineNoteInput")?.scrollIntoView({ behavior: "smooth", block: "center" });
});

$("searchInput").addEventListener("input", renderWorks);
$("mediaFilter").addEventListener("change", renderWorks);
$("themeBtn").addEventListener("click", () => {
  const dark = document.documentElement.getAttribute("data-theme") === "dark";
  document.documentElement.setAttribute("data-theme", dark ? "light" : "dark");
  $("themeBtn").textContent = dark ? "暗色" : "浅色";
});
document.addEventListener("visibilitychange", () => {
  if (document.visibilityState === "visible" && session) syncNow();
});

renderAuthGate();
