import { isTombstone, mergeCollection } from "./syncRecordMerger.mjs";

const STORAGE_SESSION = "rt_web_session";
const STORAGE_STATE = "rt_web_sync_state";
const POLL_INTERVAL_MS = 30_000;

const $ = (id) => document.getElementById(id);
const escapeHtml = (s) => String(s ?? "")
  .replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;")
  .replace(/"/g, "&quot;").replace(/'/g, "&#39;");

let session = loadJson(STORAGE_SESSION, null);
let state = loadJson(STORAGE_STATE, { baseUrl: "", cursor: 0, records: [], pending: [] });
let selectedBookSyncId = null;
let pollTimer = null;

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

function banner(msg, isError = false) {
  const el = $("banner");
  el.textContent = msg;
  el.className = isError ? "status err" : "status";
  el.classList.remove("hidden");
}

function apiUrl(path) {
  const base = (state.baseUrl || "").trim().replace(/\/+$/, "");
  return `${base}${path}`;
}

async function apiFetch(path, options = {}, allowRefresh = true) {
  const headers = { "Content-Type": "application/json", ...(options.headers || {}) };
  if (session?.accessToken) headers.Authorization = `Bearer ${session.accessToken}`;
  const resp = await fetch(apiUrl(path), { ...options, headers });
  if (resp.status === 401 && allowRefresh && session?.refreshToken) {
    const rf = await fetch(apiUrl("/auth/refresh"), {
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

async function pushPending() {
  if (!state.pending.length) return 0;
  const data = await apiFetch("/sync/push", {
    method: "POST",
    body: JSON.stringify({ cursor: state.cursor, changes: state.pending }),
  });
  const merged = [...(data.accepted || []), ...((data.conflicts || []).map((c) => c.serverRecord))];
  if (merged.length) {
    state.records = mergeCollection(state.records, merged);
  }
  state.cursor = data.serverCursor ?? state.cursor;
  state.pending = [];
  saveState();
  return (data.accepted || []).length;
}

async function syncNow() {
  if (!session) return;
  try {
    await pushPending();
    const pulled = await pullIncremental();
    $("connStatus").textContent = `${session.user?.email || "已登录"} · 游标 #${state.cursor} · 作品 ${liveRecords("books").length} / 笔记 ${liveRecords("notes").length}`;
    renderWorks();
    if (selectedBookSyncId) renderDetail(selectedBookSyncId);
    if (pulled > 0) banner(`已增量同步 ${pulled} 条变更`);
  } catch (err) {
    banner(`同步失败：${err.message}`, true);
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
    $("connStatus").textContent = `${session.user?.email || "已登录"} · 游标 #${state.cursor}`;
    renderWorks();
    syncNow();
    pollTimer = setInterval(syncNow, POLL_INTERVAL_MS);
  } else {
    $("connStatus").textContent = "未登录 · 直连 /auth/* 与 /sync/*（零构建依赖）";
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
    grid.innerHTML = `<div class="muted">暂无匹配作品，可在手机端推送或先新增一条笔记。</div>`;
    return;
  }
  grid.innerHTML = books.map((r) => {
    const p = r.payload || {};
    const notesCount = liveRecords("notes").filter((n) => n.payload?.bookSyncId === r.syncId).length;
    return `
      <article class="card" data-id="${escapeHtml(r.syncId)}">
        <div style="font-weight:700;">${escapeHtml(p.title || "未命名")}</div>
        <div class="muted">${escapeHtml(p.author || "佚名")} · ${escapeHtml(p.status || "")} · rev ${escapeHtml(r.rev)}</div>
        ${p.shortComment ? `<div style="font-size:13px;margin-top:6px;">${escapeHtml(p.shortComment)}</div>` : ""}
        <div class="muted" style="margin-top:8px;">${notesCount} 条笔记</div>
      </article>`;
  }).join("");
  grid.querySelectorAll(".card").forEach((el) => {
    el.addEventListener("click", () => {
      selectedBookSyncId = el.dataset.id;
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
  panel.classList.remove("hidden");
  panel.innerHTML = `
    <h3 style="margin-top:0;">${escapeHtml(p.title || "未命名")}</h3>
    <div class="muted">${escapeHtml(p.author || "佚名")} · syncId ${escapeHtml(book.syncId)} · rev ${escapeHtml(book.rev)}</div>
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
  `;
  panel.querySelectorAll("[data-del]").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const target = notes.find((n) => n.syncId === btn.dataset.del);
      if (!target) return;
      const now = Date.now();
      state.pending.push({
        entityType: "notes",
        syncId: target.syncId,
        baseRev: target.rev || 0,
        updatedAtEpochMs: now,
        deletedAtEpochMs: now,
        payload: {},
      });
      saveState();
      await syncNow();
    });
  });
}

function exportMarkdown() {
  const books = liveRecords("books");
  const notes = liveRecords("notes");
  const lines = ["# 阅痕 ReadTrace · Web 端导出", "", `> 作品 ${books.length} 部 · 笔记 ${notes.length} 条`, ""];
  for (const b of books) {
    const p = b.payload || {};
    lines.push(`## 《${p.title || "未命名"}》`, "", `- 创作者：${p.author || "未知"}`, `- 状态：${p.status || ""}`);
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
$("sendOtpBtn").addEventListener("click", async () => {
  state.baseUrl = $("baseUrlInput").value.trim();
  saveState();
  const email = $("emailInput").value.trim();
  if (!email) return banner("请先填写邮箱", true);
  try {
    await apiFetch("/auth/otp/send", { method: "POST", body: JSON.stringify({ email, purpose: "login" }) }, false);
    banner("验证码已发送，请查收邮件（5 分钟内有效）");
  } catch (err) {
    banner(err.message, true);
  }
});

$("verifyOtpBtn").addEventListener("click", async () => {
  state.baseUrl = $("baseUrlInput").value.trim();
  saveState();
  const email = $("emailInput").value.trim();
  const code = $("otpInput").value.trim();
  if (!email || !/^\d{6}$/.test(code)) return banner("请填写正确邮箱与 6 位数字验证码", true);
  try {
    const auth = await apiFetch("/auth/otp/verify", {
      method: "POST",
      body: JSON.stringify({ email, code, deviceName: "ReadTrace-Web-MVP" }),
    }, false);
    saveSession(auth);
    banner("登录成功，正在同步云端藏库…");
    renderAuthGate();
  } catch (err) {
    banner(err.message, true);
  }
});

$("syncNowBtn").addEventListener("click", syncNow);
$("exportMdBtn").addEventListener("click", exportMarkdown);
$("logoutBtn").addEventListener("click", async () => {
  await apiFetch("/auth/logout", { method: "POST" }).catch(() => {});
  saveSession(null);
  renderAuthGate();
});
$("deleteAccBtn").addEventListener("click", async () => {
  if (!confirm("确认注销云端账号并清空全部同步数据？此操作不可恢复。")) return;
  try {
    await apiFetch("/auth/account", { method: "DELETE" });
    saveSession(null);
    state = { baseUrl: state.baseUrl, cursor: 0, records: [], pending: [] };
    saveState();
    banner("云端账号与同步数据已清空");
    renderAuthGate();
  } catch (err) {
    banner(err.message, true);
  }
});
$("newNoteBtn").addEventListener("click", async () => {
  if (!selectedBookSyncId) {
    banner("请先点击选择一部作品，再添加笔记", true);
    return;
  }
  const content = prompt("输入新笔记内容：");
  if (!content || !content.trim()) return;
  const now = Date.now();
  const syncId = crypto.randomUUID ? crypto.randomUUID() : `n-${now}`;
  state.pending.push({
    entityType: "notes",
    syncId,
    baseRev: 0,
    updatedAtEpochMs: now,
    deletedAtEpochMs: null,
    payload: { bookSyncId: selectedBookSyncId, content: content.trim(), noteType: "thought" },
  });
  saveState();
  await syncNow();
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
