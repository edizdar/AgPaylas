import { I18N } from "./i18n.js";

const GITHUB_RELEASE_API = "https://api.github.com/repos/edizdar/AgPaylas/releases/latest";

const state = {
  lang: localStorage.getItem("agpaylas_lang") || "tr",
  theme: localStorage.getItem("agpaylas_theme") || "dark",
  isLocal: false,
  localInfo: null,
  peers: [],
  activePeer: null, // null => current origin server
  currentPath: "",
  items: [],
  sort: "name",
  search: "",
  editorFile: null,
  sse: null
};

const $ = (id) => document.getElementById(id);

function t(key) {
  return (I18N[state.lang] && I18N[state.lang][key]) || I18N.tr[key] || key;
}

function applyTheme(theme) {
  state.theme = theme === "light" ? "light" : "dark";
  document.documentElement.setAttribute("data-theme", state.theme);
  localStorage.setItem("agpaylas_theme", state.theme);
}

function applyLang(lang) {
  state.lang = lang === "en" ? "en" : "tr";
  document.documentElement.lang = state.lang;
  localStorage.setItem("agpaylas_lang", state.lang);
  document.querySelectorAll(".lang-btn").forEach((btn) => {
    btn.classList.toggle("active", btn.dataset.lang === state.lang);
  });
  document.querySelectorAll("[data-i18n]").forEach((el) => {
    el.textContent = t(el.dataset.i18n);
  });
  document.querySelectorAll("[data-i18n-placeholder]").forEach((el) => {
    el.placeholder = t(el.dataset.i18nPlaceholder);
  });
  renderPeers();
  renderBreadcrumbs();
  renderFiles();
  updateActiveHeader();
}

function toast(msg, kind = "info") {
  const box = document.createElement("div");
  box.className = `toast ${kind}`;
  box.textContent = msg;
  $("toastContainer").appendChild(box);
  setTimeout(() => box.remove(), 3400);
}

function baseUrl() {
  if (!state.activePeer || state.activePeer.self) return "";
  return state.activePeer.baseUrl.replace(/\/+$/, "");
}

function apiUrl(path) {
  return `${baseUrl()}${path}`;
}

async function fetchJson(url, opts = {}) {
  const res = await fetch(url, opts);
  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    const err = new Error(data.error || `HTTP ${res.status}`);
    err.status = res.status;
    err.code = data.code;
    throw err;
  }
  return data;
}

function platformIcon(p) {
  if (p === "android_tv") return "📺";
  if (p === "android" || p === "ios") return "📱";
  if (p === "windows") return "💻";
  if (p === "macos") return "🍎";
  if (p === "linux") return "🐧";
  return "🖥️";
}

function formatBytes(bytes) {
  if (bytes === 0) return "0 B";
  if (!bytes && bytes !== 0) return "—";
  const units = ["B", "KB", "MB", "GB", "TB"];
  let idx = 0;
  let val = bytes;
  while (val >= 1024 && idx < units.length - 1) {
    val /= 1024;
    idx++;
  }
  return `${val < 10 && idx > 0 ? val.toFixed(1) : Math.round(val)} ${units[idx]}`;
}

function formatDate(iso) {
  if (!iso) return "—";
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso;
  return d.toLocaleString(state.lang === "en" ? "en-US" : "tr-TR", {
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit"
  });
}

function modeLabel(mode) {
  if (mode === "read_only") return t("modeReadOnly");
  if (mode === "read_upload") return t("modeReadUpload");
  return t("modeFull");
}

function canWrite() {
  const info = activeInfo();
  return info && (info.accessMode === "full" || info.accessMode === "read_upload");
}

function canEditOrDelete() {
  const info = activeInfo();
  return info && info.accessMode === "full";
}

function activeInfo() {
  if (state.activePeer && !state.activePeer.self) return state.activePeer;
  return state.localInfo;
}

function updateVersionUI(v) {
  if (!v) return;
  const label = v.startsWith("v") ? v : `v${v}`;
  $("versionBadge").textContent = label;
  $("footerVersion").textContent = label;
  $("aboutVersion").textContent = label;
}

function updateActiveHeader() {
  const info = activeInfo();
  if (!info) return;
  $("activeDeviceIcon").textContent = platformIcon(info.platform);
  $("activeDeviceName").textContent = info.name || "AğPaylaş";
  const status = info.online === false ? t("offline") : t("online");
  const addr = info.host ? `${info.host}:${info.httpPort}` : window.location.host;
  $("activeDeviceMeta").textContent = `${info.shareLabel || t("rootFolder")} · ${addr} · ${modeLabel(info.accessMode)} · ${status}`;
  $("uploadBtnLabel").hidden = !canWrite();
  $("newFolderBtn").hidden = !canWrite();
}

function renderLocalPanel() {
  if (!state.isLocal || !state.localInfo) return;
  $("localSettingsPanel").hidden = false;
  $("manualConnectBox").hidden = false;
  const nameEl = $("deviceNameInput");
  if (document.activeElement !== nameEl) {
    nameEl.value = state.localInfo.name || "";
  }
  $("sharedPathText").textContent = state.localInfo.sharePath || t("noFolderSelected");
  const modeEl = $("accessModeSelect");
  if (document.activeElement !== modeEl) {
    modeEl.value = state.localInfo.accessMode || "full";
  }
  const list = $("localUrlsList");
  list.innerHTML = "";
  (state.localInfo.urls || []).forEach((u) => {
    const row = document.createElement("div");
    row.className = "url-chip";
    const span = document.createElement("span");
    span.textContent = u;
    const btn = document.createElement("button");
    btn.className = "btn btn-ghost btn-sm";
    btn.type = "button";
    btn.textContent = t("copy");
    btn.onclick = async () => {
      try {
        await navigator.clipboard.writeText(u);
        toast(t("copied"), "success");
      } catch {}
    };
    row.append(span, btn);
    list.appendChild(row);
  });
}

function renderPeers() {
  const container = $("peersList");
  container.innerHTML = "";
  const list = [];
  if (state.localInfo) {
    list.push({ ...state.localInfo, self: true, online: true });
  }
  state.peers.forEach((p) => list.push({ ...p, self: false }));

  $("peerCountBadge").textContent = String(state.peers.filter((p) => p.online).length);

  list.forEach((p) => {
    const isActive = (p.self && (!state.activePeer || state.activePeer.self)) ||
      (!p.self && state.activePeer && !state.activePeer.self && state.activePeer.id === p.id);

    const card = document.createElement("div");
    card.className = `peer-card ${isActive ? "active" : ""}`;
    card.tabIndex = 0;

    const main = document.createElement("div");
    main.className = "peer-main";

    const dot = document.createElement("span");
    dot.className = `status-dot ${p.online !== false ? "online" : ""}`;

    const ico = document.createElement("span");
    ico.textContent = platformIcon(p.platform);

    const info = document.createElement("div");
    info.className = "peer-info";

    const name = document.createElement("div");
    name.className = "peer-name";
    name.textContent = p.name + (p.self ? ` (${t("thisPc")})` : "");

    const meta = document.createElement("div");
    meta.className = "peer-meta";
    meta.textContent = p.self
      ? (p.shareLabel || t("rootFolder"))
      : `${p.host}:${p.httpPort} · ${p.online ? t("online") : t("offline")}`;

    info.append(name, meta);
    main.append(dot, ico, info);

    const actions = document.createElement("div");
    actions.className = "peer-actions";
    if (!p.self && state.isLocal) {
      const rm = document.createElement("button");
      rm.type = "button";
      rm.className = "btn btn-ghost btn-sm";
      rm.title = t("removePeer");
      rm.textContent = "✕";
      rm.onclick = async (ev) => {
        ev.stopPropagation();
        await fetchJson("/api/local/peers/remove", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ id: p.id })
        });
        if (state.activePeer && state.activePeer.id === p.id) {
          state.activePeer = null;
          state.currentPath = "";
        }
        await refreshLocalStatus();
        await loadFiles("");
      };
      actions.appendChild(rm);
    }

    card.append(main, actions);
    const selectPeer = () => {
      state.activePeer = p.self ? null : p;
      state.currentPath = "";
      renderPeers();
      updateActiveHeader();
      connectSSE();
      loadFiles("");
      $("sidebar").classList.remove("open");
    };
    card.onclick = selectPeer;
    card.onkeydown = (e) => {
      if (e.key === "Enter" || e.key === " ") {
        e.preventDefault();
        selectPeer();
      }
    };
    container.appendChild(card);
  });

  if (state.peers.length === 0) {
    const empty = document.createElement("div");
    empty.className = "small muted";
    empty.textContent = t("noPeers");
    container.appendChild(empty);
  }
}

function renderBreadcrumbs() {
  const nav = $("breadcrumbs");
  nav.innerHTML = "";
  const rootBtn = document.createElement("button");
  rootBtn.type = "button";
  rootBtn.className = "crumb-btn";
  rootBtn.textContent = t("rootFolder");
  rootBtn.onclick = () => loadFiles("");
  nav.appendChild(rootBtn);

  const parts = state.currentPath ? state.currentPath.split("/").filter(Boolean) : [];
  let acc = "";
  parts.forEach((part) => {
    acc = acc ? `${acc}/${part}` : part;
    const target = acc;
    const sep = document.createElement("span");
    sep.className = "crumb-sep";
    sep.textContent = "/";
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = "crumb-btn";
    btn.textContent = part;
    btn.onclick = () => loadFiles(target);
    nav.append(sep, btn);
  });
}

function getFilteredSortedItems() {
  const q = state.search.trim().toLowerCase();
  const list = state.items.filter((it) => !q || it.name.toLowerCase().includes(q));
  list.sort((a, b) => {
    if (a.isDir !== b.isDir) return a.isDir ? -1 : 1;
    if (state.sort === "size") return (b.size || 0) - (a.size || 0);
    if (state.sort === "date") return String(b.modifiedAt).localeCompare(String(a.modifiedAt));
    return a.name.localeCompare(b.name, state.lang);
  });
  return list;
}

function itemIcon(it) {
  if (it.isDir) return "📁";
  const m = it.mimeType || "";
  if (m.startsWith("image/")) return "🖼️";
  if (m.startsWith("video/")) return "🎬";
  if (m.startsWith("audio/")) return "🎵";
  if (it.editable) return "📝";
  if (it.name.toLowerCase().endsWith(".zip")) return "🗜️";
  return "📄";
}

function renderFiles() {
  const wrap = $("fileListContainer");
  wrap.innerHTML = "";
  const list = getFilteredSortedItems();
  if (list.length === 0) {
    const empty = document.createElement("div");
    empty.className = "empty-state";
    empty.textContent = t("emptyFolder");
    wrap.appendChild(empty);
    return;
  }

  const table = document.createElement("table");
  table.className = "files-table";
  table.innerHTML = `
    <thead>
      <tr>
        <th>${t("colName")}</th>
        <th>${t("colSize")}</th>
        <th class="hide-sm">${t("colModified")}</th>
        <th style="text-align:right">${t("colActions")}</th>
      </tr>
    </thead>
  `;
  const tbody = document.createElement("tbody");

  list.forEach((it) => {
    const tr = document.createElement("tr");

    const tdName = document.createElement("td");
    const cell = document.createElement("div");
    cell.className = "file-name-cell";
    const ico = document.createElement("span");
    ico.textContent = itemIcon(it);
    const link = document.createElement("button");
    link.type = "button";
    link.className = "file-link";
    link.textContent = it.name;
    link.onclick = () => {
      if (it.isDir) loadFiles(it.relativePath);
      else if (it.editable) openEditor(it);
      else openPreview(it);
    };
    cell.append(ico, link);
    tdName.appendChild(cell);

    const tdSize = document.createElement("td");
    tdSize.className = "small muted";
    tdSize.textContent = it.isDir ? "—" : formatBytes(it.size);

    const tdMod = document.createElement("td");
    tdMod.className = "small muted hide-sm";
    tdMod.textContent = formatDate(it.modifiedAt);

    const tdAct = document.createElement("td");
    const acts = document.createElement("div");
    acts.className = "row-actions";

    if (!it.isDir) {
      if (it.editable && canEditOrDelete()) {
        const eb = document.createElement("button");
        eb.type = "button";
        eb.className = "btn btn-ghost btn-sm";
        eb.textContent = t("edit");
        eb.onclick = () => openEditor(it);
        acts.appendChild(eb);
      } else if (
        (it.mimeType || "").startsWith("image/") ||
        (it.mimeType || "").startsWith("video/") ||
        (it.mimeType || "").startsWith("audio/")
      ) {
        const pb = document.createElement("button");
        pb.type = "button";
        pb.className = "btn btn-ghost btn-sm";
        pb.textContent = t("preview");
        pb.onclick = () => openPreview(it);
        acts.appendChild(pb);
      }
      const dl = document.createElement("a");
      dl.className = "btn btn-ghost btn-sm";
      dl.href = apiUrl(`/api/files/download?path=${encodeURIComponent(it.relativePath)}`);
      dl.download = it.name;
      dl.textContent = t("download");
      acts.appendChild(dl);
    } else {
      const z = document.createElement("a");
      z.className = "btn btn-ghost btn-sm";
      z.href = apiUrl(`/api/download-zip?path=${encodeURIComponent(it.relativePath)}`);
      z.textContent = "ZIP";
      acts.appendChild(z);
    }

    if (canEditOrDelete()) {
      const rb = document.createElement("button");
      rb.type = "button";
      rb.className = "btn btn-ghost btn-sm";
      rb.textContent = t("rename");
      rb.onclick = () => renameItem(it);
      acts.appendChild(rb);

      const db = document.createElement("button");
      db.type = "button";
      db.className = "btn btn-danger btn-sm";
      db.textContent = t("delete");
      db.onclick = () => deleteItem(it);
      acts.appendChild(db);
    }

    tdAct.appendChild(acts);
    tr.append(tdName, tdSize, tdMod, tdAct);
    tbody.appendChild(tr);
  });

  table.appendChild(tbody);
  wrap.appendChild(table);
}

async function loadFiles(path) {
  try {
    const data = await fetchJson(apiUrl(`/api/files?path=${encodeURIComponent(path || "")}`));
    state.currentPath = data.path || "";
    state.items = data.items || [];
    renderBreadcrumbs();
    renderFiles();
  } catch (err) {
    toast(err.message, "error");
  }
}

async function openEditor(item) {
  try {
    const data = await fetchJson(apiUrl(`/api/files/preview?path=${encodeURIComponent(item.relativePath)}`));
    state.editorFile = { path: item.relativePath, name: item.name, modifiedAt: data.modifiedAt };
    $("editorTitle").textContent = item.name;
    $("editorMeta").textContent = `${formatBytes(data.size)} · ${formatDate(data.modifiedAt)}`;
    $("editorTextarea").value = data.content || "";
    $("editorStatus").textContent = "";
    $("editorModal").hidden = false;
  } catch (err) {
    toast(err.message, "error");
  }
}

async function saveEditor() {
  if (!state.editorFile) return;
  try {
    const res = await fetchJson(apiUrl(`/api/files/content?path=${encodeURIComponent(state.editorFile.path)}`), {
      method: "PUT",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        content: $("editorTextarea").value,
        expectedMtime: state.editorFile.modifiedAt
      })
    });
    state.editorFile.modifiedAt = res.modifiedAt;
    $("editorModal").hidden = true;
    toast(t("savedOk"), "success");
    await loadFiles(state.currentPath);
  } catch (err) {
    if (err.status === 409) {
      $("editorStatus").textContent = t("conflictError");
      toast(t("conflictError"), "error");
    } else {
      toast(err.message, "error");
    }
  }
}

function openPreview(item) {
  const url = apiUrl(`/api/files/download?path=${encodeURIComponent(item.relativePath)}`);
  $("previewTitle").textContent = item.name;
  $("previewDownloadLink").href = url;
  $("previewDownloadLink").download = item.name;
  const body = $("previewBody");
  body.innerHTML = "";
  const m = item.mimeType || "";
  if (m.startsWith("image/")) {
    const img = document.createElement("img");
    img.src = url;
    img.alt = item.name;
    body.appendChild(img);
  } else if (m.startsWith("video/")) {
    const v = document.createElement("video");
    v.src = url;
    v.controls = true;
    v.autoplay = false;
    body.appendChild(v);
  } else if (m.startsWith("audio/")) {
    const a = document.createElement("audio");
    a.src = url;
    a.controls = true;
    body.appendChild(a);
  } else {
    const p = document.createElement("p");
    p.className = "muted";
    p.textContent = `${item.name} (${formatBytes(item.size)})`;
    body.appendChild(p);
  }
  $("previewModal").hidden = false;
}

async function createFolder() {
  const name = prompt(t("promptFolderName"));
  if (!name || !name.trim()) return;
  try {
    await fetchJson(apiUrl("/api/files/mkdir"), {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ path: state.currentPath, name: name.trim() })
    });
    await loadFiles(state.currentPath);
  } catch (err) {
    toast(err.message, "error");
  }
}

async function renameItem(item) {
  const newName = prompt(t("promptRename"), item.name);
  if (!newName || !newName.trim() || newName.trim() === item.name) return;
  try {
    await fetchJson(apiUrl("/api/files/rename"), {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ path: item.relativePath, newName: newName.trim() })
    });
    await loadFiles(state.currentPath);
  } catch (err) {
    toast(err.message, "error");
  }
}

async function deleteItem(item) {
  if (!confirm(`"${item.name}" — ${t("confirmDelete")}`)) return;
  try {
    await fetchJson(apiUrl(`/api/files?path=${encodeURIComponent(item.relativePath)}`), {
      method: "DELETE"
    });
    await loadFiles(state.currentPath);
  } catch (err) {
    toast(err.message, "error");
  }
}

function uploadFiles(fileList) {
  if (!fileList || fileList.length === 0) return;
  const fd = new FormData();
  for (const f of fileList) fd.append("file", f);

  const xhr = new XMLHttpRequest();
  xhr.open("POST", apiUrl(`/api/files/upload?path=${encodeURIComponent(state.currentPath)}&conflict=rename`));
  $("uploadProgress").hidden = false;
  $("uploadProgressFill").style.width = "0%";
  $("uploadProgressText").textContent = "0%";

  xhr.upload.onprogress = (ev) => {
    if (ev.lengthComputable) {
      const pct = Math.round((ev.loaded / ev.total) * 100);
      $("uploadProgressFill").style.width = `${pct}%`;
      $("uploadProgressText").textContent = `${pct}%`;
    }
  };

  xhr.onload = async () => {
    $("uploadProgress").hidden = true;
    if (xhr.status >= 200 && xhr.status < 300) {
      toast(t("uploadDone"), "success");
      await loadFiles(state.currentPath);
    } else {
      toast(t("uploadFailed"), "error");
    }
  };
  xhr.onerror = () => {
    $("uploadProgress").hidden = true;
    toast(t("uploadFailed"), "error");
  };
  xhr.send(fd);
}

function connectSSE() {
  if (state.sse) {
    state.sse.close();
    state.sse = null;
  }
  try {
    const es = new EventSource(apiUrl("/api/events"));
    es.addEventListener("refresh", () => loadFiles(state.currentPath));
    state.sse = es;
  } catch {}
}

async function refreshLocalStatus() {
  try {
    const status = await fetchJson("/api/local/status");
    state.isLocal = true;
    state.localInfo = status.local;
    state.peers = status.peers || [];
    updateVersionUI(state.localInfo.version);
    renderLocalPanel();
    renderPeers();
    updateActiveHeader();
  } catch {
    state.isLocal = false;
    const info = await fetchJson("/api/info");
    state.localInfo = info;
    updateVersionUI(info.version);
    renderPeers();
    updateActiveHeader();
  }
}

function compareSemver(a, b) {
  const pa = a.replace(/^v/, "").split(".").map((n) => parseInt(n, 10) || 0);
  const pb = b.replace(/^v/, "").split(".").map((n) => parseInt(n, 10) || 0);
  for (let i = 0; i < 3; i++) {
    if ((pa[i] || 0) !== (pb[i] || 0)) return (pa[i] || 0) - (pb[i] || 0);
  }
  return 0;
}

async function checkUpdates(silent = false) {
  const statusEl = $("updateStatusText");
  const banner = $("updateBanner");
  if (!silent) statusEl.textContent = t("updateChecking");
  banner.hidden = true;

  try {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 3500);
    const res = await fetch(GITHUB_RELEASE_API, { signal: controller.signal });
    clearTimeout(timer);
    if (!res.ok) throw new Error("unreachable");
    const data = await res.json();
    const latest = (data.tag_name || "").trim();
    const current = (state.localInfo?.version || "1.0.0").trim();
    if (latest && compareSemver(latest, current) > 0) {
      statusEl.textContent = `${t("updateAvailable")} ${latest}`;
      banner.hidden = false;
      banner.innerHTML = "";
      banner.appendChild(document.createTextNode(`${t("updateAvailable")} `));
      const strong = document.createElement("strong");
      strong.textContent = latest;
      banner.appendChild(strong);
      if (typeof data.html_url === "string" && data.html_url.startsWith("https://")) {
        banner.appendChild(document.createTextNode(" — "));
        const link = document.createElement("a");
        link.href = data.html_url;
        link.target = "_blank";
        link.rel = "noopener noreferrer";
        link.textContent = t("download");
        banner.appendChild(link);
      }
      if (silent) toast(`${t("updateAvailable")} ${latest}`, "success");
    } else {
      statusEl.textContent = t("updateUpToDate");
    }
  } catch {
    if (!silent) statusEl.textContent = t("updateOffline");
  }
}

function bindEvents() {
  document.querySelectorAll(".lang-btn").forEach((btn) => {
    btn.onclick = () => applyLang(btn.dataset.lang);
  });

  $("themeToggle").onclick = () => applyTheme(state.theme === "dark" ? "light" : "dark");
  $("menuToggle").onclick = () => $("sidebar").classList.toggle("open");
  $("aboutBtn").onclick = () => { $("aboutModal").hidden = false; };
  $("footerUpdateBtn").onclick = () => { $("aboutModal").hidden = false; checkUpdates(false); };
  $("checkUpdatesBtn").onclick = () => checkUpdates(false);

  document.querySelectorAll("[data-close]").forEach((btn) => {
    btn.onclick = () => { $(btn.dataset.close).hidden = true; };
  });

  $("refreshBtn").onclick = () => loadFiles(state.currentPath);
  $("newFolderBtn").onclick = createFolder;
  $("downloadZipBtn").onclick = () => {
    window.location.href = apiUrl(`/api/download-zip?path=${encodeURIComponent(state.currentPath)}`);
  };
  $("uploadInput").onchange = (e) => {
    uploadFiles(e.target.files);
    e.target.value = "";
  };
  $("searchInput").oninput = (e) => {
    state.search = e.target.value;
    renderFiles();
  };
  $("sortSelect").onchange = (e) => {
    state.sort = e.target.value;
    renderFiles();
  };
  $("editorSaveBtn").onclick = saveEditor;

  $("pickFolderBtn").onclick = async () => {
    try {
      const res = await fetchJson("/api/local/pick-folder", { method: "POST" });
      if (res.sharePath) {
        await refreshLocalStatus();
        await loadFiles("");
        toast(t("folderUpdated"), "success");
      }
    } catch (err) {
      toast(err.message, "error");
    }
  };

  $("openFolderBtn").onclick = async () => {
    try {
      await fetchJson("/api/local/open-folder", { method: "POST" });
    } catch (err) {
      toast(err.message, "error");
    }
  };

  $("saveSettingsBtn").onclick = async () => {
    try {
      await fetchJson("/api/local/config", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          name: $("deviceNameInput").value.trim(),
          accessMode: $("accessModeSelect").value,
          language: state.lang
        })
      });
      await refreshLocalStatus();
      toast(t("settingsSaved"), "success");
    } catch (err) {
      toast(err.message, "error");
    }
  };

  $("manualConnectBtn").onclick = async () => {
    const addr = $("manualIpInput").value.trim();
    if (!addr || !addr.includes(":")) {
      toast(t("manualIpInvalid"), "error");
      return;
    }
    try {
      await fetchJson("/api/local/peers/add", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ address: addr })
      });
      $("manualIpInput").value = "";
      await refreshLocalStatus();
      toast(t("peerAdded"), "success");
    } catch (err) {
      toast(err.message, "error");
    }
  };

  // Drag and drop upload
  const dz = $("dropZone");
  const overlay = $("dropOverlay");
  ["dragenter", "dragover"].forEach((ev) => {
    dz.addEventListener(ev, (e) => {
      if (!canWrite()) return;
      e.preventDefault();
      overlay.hidden = false;
    });
  });
  ["dragleave", "drop"].forEach((ev) => {
    dz.addEventListener(ev, (e) => {
      e.preventDefault();
      if (ev === "drop" || e.target === dz) overlay.hidden = true;
    });
  });
  dz.addEventListener("drop", (e) => {
    if (!canWrite()) return;
    if (e.dataTransfer && e.dataTransfer.files) {
      uploadFiles(e.dataTransfer.files);
    }
  });
}

async function init() {
  applyTheme(state.theme);
  bindEvents();
  applyLang(state.lang);
  await refreshLocalStatus();
  await loadFiles("");
  connectSSE();
  if (state.isLocal) {
    setInterval(() => refreshLocalStatus().catch(() => {}), 4000);
  }
  // Non-blocking update check; silent when offline
  setTimeout(() => checkUpdates(true), 2000);
}

init();
