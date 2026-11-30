const $ = (id) => document.getElementById(id);

const TV_ICON = `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><rect x="2.5" y="4" width="19" height="13" rx="2.5"/><path d="M8.5 20.5h7M12 17v3.5" stroke-linecap="round"/></svg>`;

const DEFAULT_ADB_PORT = 5555;

const state = {
  devices: [],
  selected: null,
  scanId: null,
  scanTimer: null,
  statusTimer: null,
  authTimer: null,
  connected: [],
  detailStatus: null,
  adbFound: true,
  jobId: null,
  jobTimer: null,
  storage: [],
  uploadItems: [],
  downloadPaths: [],
  pickSeq: 0,
};

const MAX_UPLOAD_FILES = 500;
const MAX_DOWNLOAD_PATHS = 50;

const escapeHtml = (value) =>
  String(value ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));

async function api(path, options) {
  const response = await fetch(path, options);
  const data = await response.json().catch(() => ({}));
  if (!response.ok) throw new Error(data.error || `Request failed (${response.status})`);
  return data;
}

const addressOf = (device) => `${device.host}:${device.port || DEFAULT_ADB_PORT}`;

const SOURCE_LABELS = {
  "adb-port": "port scan",
  "adb-connected": "adb",
  mdns: "mDNS",
  ssdp: "SSDP",
  "ssdp-amazon": "SSDP",
};

const sourceLabel = (source) => SOURCE_LABELS[source] || source;

/** The adb session for a discovered device, matching its address first. */
function connectionFor(host, port) {
  if (!host) return null;
  const wanted = port || DEFAULT_ADB_PORT;
  const exact = state.connected.find((device) => device.host === host && device.port === wanted);
  return exact ?? state.connected.find((device) => device.host === host) ?? null;
}

function deviceFor(target) {
  const [host, portText] = String(target).split(":");
  const port = portText ? Number(portText) : null;
  return (
    state.devices.find((device) => device.host === host && (!port || device.port === port)) ??
    state.devices.find((device) => device.host === host) ??
    null
  );
}

/* ------------------------------------------------------------------ */
/* Boot                                                                */
/* ------------------------------------------------------------------ */

async function boot() {
  try {
    const info = await api("/api/info");
    const chip = $("adbChip");
    if (info.adb.found) {
      chip.textContent = info.adb.version || "adb ready";
      chip.className = "chip ok";
      chip.title = info.adb.path;
    } else {
      state.adbFound = false;
      chip.textContent = "adb not found";
      chip.className = "chip warn";
      chip.title = "Install Android platform-tools or set ADB_PATH";
    }

    const network = info.networks?.[0];
    $("subnet").placeholder = network ? `${network.cidr} (${network.iface})` : "e.g. 192.168.1.0/24";
    if (network) $("scanMeta").textContent = `Interface ${network.iface} · ${network.address} · scanning ${network.cidr}`;
  } catch {
    /* non-fatal */
  }

  $("scanBtn").addEventListener("click", startScan);
  $("connectAllBtn").addEventListener("click", connectAll);
  $("subnet").addEventListener("keydown", (event) => {
    if (event.key === "Enter") startScan();
  });
  $("detailBody").addEventListener("click", onDetailClick);
  $("sessionList").addEventListener("click", onSessionClick);
  $("uploadForm").addEventListener("submit", doUpload);
  $("addFilesBtn").addEventListener("click", () => $("uploadFiles").click());
  $("addFolderBtn").addEventListener("click", () => $("uploadFolder").click());
  $("uploadFiles").addEventListener("change", (event) => {
    addUploadPick(event.target.files, "files");
    event.target.value = "";
  });
  $("uploadFolder").addEventListener("change", (event) => {
    addUploadPick(event.target.files, "folder");
    event.target.value = "";
  });
  $("clearUploadBtn").addEventListener("click", () => {
    state.uploadItems = [];
    renderUploadPick();
  });
  $("uploadTray").addEventListener("click", (event) => {
    const button = event.target.closest("[data-remove-upload]");
    if (!button) return;
    state.uploadItems = state.uploadItems.filter((item) => item.id !== button.dataset.removeUpload);
    renderUploadPick();
  });
  $("downloadForm").addEventListener("submit", doDownload);
  $("addPathBtn").addEventListener("click", () => {
    addDownloadPaths($("downloadPath").value);
    $("downloadPath").value = "";
  });
  $("downloadPath").addEventListener("keydown", (event) => {
    if (event.key !== "Enter") return;
    event.preventDefault();
    addDownloadPaths(event.target.value);
    event.target.value = "";
  });
  $("clearPathsBtn").addEventListener("click", () => {
    state.downloadPaths = [];
    renderDownloadPick();
  });
  $("downloadTray").addEventListener("click", (event) => {
    const button = event.target.closest("[data-remove-path]");
    if (!button) return;
    state.downloadPaths = state.downloadPaths.filter((path) => path !== button.dataset.removePath);
    renderDownloadPick();
  });
  $("pairForm").addEventListener("submit", doPair);
  $("unlockBtn").addEventListener("click", doUnlockCheck);
  $("backupDeviceBtn").addEventListener("click", doDeviceBackup);
  $("backupAppsBtn").addEventListener("click", doAppBackup);

  state.statusTimer = setInterval(refreshStatus, 5000);
  renderTools();
  renderUploadPick();
  renderDownloadPick();
  await refreshStatus();
  await loadStorage();
  await startScan();
}

/* ------------------------------------------------------------------ */
/* Scanning                                                            */
/* ------------------------------------------------------------------ */

async function startScan() {
  if (state.scanId) return;

  const subnet = $("subnet").value.trim();
  state.selected = null;
  state.detailStatus = null;
  state.devices = [];
  renderList();
  renderDetail();

  $("scanBtn").disabled = true;
  $("progress").hidden = false;
  $("progressBar").style.width = "3%";
  $("scanMeta").textContent = subnet ? `Scanning ${subnet}…` : "Detecting your network and scanning for ADB devices…";
  $("emptyState").hidden = false;
  $("emptyState").textContent = "Scanning your network…";
  $("notes").innerHTML = "";

  try {
    const { id } = await api("/api/scan", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ subnet: subnet || undefined }),
    });
    state.scanId = id;
    pollScan();
  } catch (error) {
    finishScan();
    $("scanMeta").textContent = error.message;
    $("emptyState").textContent = "Scan could not start.";
  }
}

async function pollScan() {
  if (!state.scanId) return;

  try {
    const job = await api(`/api/scan?id=${encodeURIComponent(state.scanId)}`);

    if (job.total > 0) {
      const percent = Math.max(3, Math.round((job.probed / job.total) * 100));
      $("progressBar").style.width = `${percent}%`;
      $("scanMeta").textContent = `Probing ${job.subnet ?? "network"} · ${job.probed}/${job.total} addresses · looking for ADB endpoints`;
    }

    if (job.state === "running") {
      state.scanTimer = setTimeout(pollScan, 350);
      return;
    }

    finishScan();

    if (job.state === "error") {
      $("scanMeta").textContent = job.error || "Scan failed.";
      $("emptyState").textContent = job.error || "Scan failed.";
      $("emptyState").hidden = false;
      return;
    }

    const result = job.result;
    state.devices = result.devices;
    state.connected = state.connected ?? [];
    $("progressBar").style.width = "100%";
    const seconds = (result.durationMs / 1000).toFixed(1);
    const adbCount = result.devices.filter((device) => device.adbOpen).length;
    $("scanMeta").textContent = `${result.devices.length} device${result.devices.length === 1 ? "" : "s"} on ${result.subnet} · ${adbCount} with ADB · ${result.totalHosts} addresses probed in ${seconds}s`;

    renderList();
    renderNotes(result.notes || []);

    const first = result.devices.find((device) => device.adbOpen) ?? result.devices[0];
    if (first) selectDevice(first.host);
  } catch (error) {
    finishScan();
    $("scanMeta").textContent = error.message;
  }
}

function finishScan() {
  clearTimeout(state.scanTimer);
  state.scanTimer = null;
  state.scanId = null;
  $("scanBtn").disabled = false;
  $("progress").hidden = true;
}

function renderNotes(notes) {
  $("notes").innerHTML = notes.map((note) => `<div class="note">${escapeHtml(note)}</div>`).join("");
}

/* ------------------------------------------------------------------ */
/* Device list                                                         */
/* ------------------------------------------------------------------ */

const PORT_LABELS = {
  5555: "5555 (ADB)",
  8009: "8009 (Cast)",
  55442: "55442 (Fire TV remote)",
  9080: "9080",
};

/** Refine the label once ADB properties tell us what the device really is. */
function kindOf(device, live) {
  const props = live?.props ?? connectionFor(device.host, device.port)?.props ?? null;
  const manufacturer = props?.["ro.product.manufacturer"] ?? device.manufacturer ?? "";
  const model = props?.["ro.product.model"] ?? device.model ?? "";
  if (/amazon|fire/i.test(manufacturer) || /^AFT/i.test(model)) return "firetv";
  return device.kind;
}

function renderList() {
  const list = $("deviceList");
  $("deviceCount").textContent = String(state.devices.length);

  if (state.devices.length === 0) {
    list.innerHTML = "";
    $("emptyState").hidden = false;
    return;
  }

  $("emptyState").hidden = true;
  list.innerHTML = state.devices
    .map((device) => {
      const address = addressOf(device);
      const live = connectionFor(device.host, device.port);
      const kind = kindOf(device, live);
      const connected = live && live.state === "device";
      const unauthorized = (live && live.state === "unauthorized") || device.adbState === "unauthorized";
      const tags = [
        kind === "firetv" ? `<span class="tag fire">Fire TV</span>` : "",
        kind === "android" ? `<span class="tag">ADB device</span>` : "",
        connected ? `<span class="tag live">Connected</span>` : "",
        unauthorized ? `<span class="tag wait">Authorize on device</span>` : "",
        !device.adbOpen && !connected ? `<span class="tag">ADB closed</span>` : "",
      ]
        .filter(Boolean)
        .join("");

      const sub = [address, device.model].filter(Boolean).join(" · ");

      return `
        <button class="device ${state.selected === device.host ? "selected" : ""}" data-host="${escapeHtml(device.host)}" type="button">
          <span class="device-icon ${kind === "firetv" ? "fire" : ""}">${TV_ICON}</span>
          <span class="device-info">
            <span class="device-name">${escapeHtml(device.name)}</span>
            <span class="device-sub">${escapeHtml(sub)}</span>
          </span>
          <span class="tags">${tags}</span>
        </button>`;
    })
    .join("");

  for (const element of list.querySelectorAll(".device")) {
    element.addEventListener("click", () => selectDevice(element.dataset.host));
  }
}

function selectDevice(host) {
  state.selected = host;
  state.detailStatus = null;
  resetUnlock();
  renderList();
  renderDetail();
  renderTools();
}

/* ------------------------------------------------------------------ */
/* ADB connections panel                                               */
/* ------------------------------------------------------------------ */

function renderSessions() {
  const list = $("sessionList");
  $("sessionCount").textContent = String(state.connected.length);

  if (state.connected.length === 0) {
    list.innerHTML = `<p class="empty small">No ADB connections yet.</p>`;
    return;
  }

  list.innerHTML = state.connected
    .map((device) => {
      const stateLabel = device.state === "device" ? "connected" : device.state;
      const transport = device.host ? "network" : "usb";
      return `
        <div class="session">
          <span class="session-main">
            <span class="session-name">${escapeHtml(device.model || device.serial)}</span>
            <span class="session-sub">${escapeHtml(device.serial)} · ${transport}</span>
          </span>
          <span class="tag ${device.state === "device" ? "live" : "wait"}">${escapeHtml(stateLabel)}</span>
          ${
            device.host
              ? `<button class="btn ghost tiny" data-disconnect-serial="${escapeHtml(device.serial)}" type="button">Disconnect</button>`
              : ""
          }
        </div>`;
    })
    .join("");
}

function onSessionClick(event) {
  const button = event.target.closest("[data-disconnect-serial]");
  if (!button) return;
  doDisconnect(button.dataset.disconnectSerial);
}

/* ------------------------------------------------------------------ */
/* Detail panel                                                        */
/* ------------------------------------------------------------------ */

function setDetailStatus(text, kind) {
  state.detailStatus = text ? { text, kind } : null;
  const target = $("devStatus");
  if (!target) return;
  target.className = `status ${kind ?? ""}`;
  target.innerHTML = text
    ? `${kind === "busy" ? '<span class="spinner"></span>' : ""}${escapeHtml(text)}`
    : "";
}

function renderDetail() {
  const body = $("detailBody");
  const device = state.devices.find((item) => item.host === state.selected);

  if (!device) {
    body.className = "detail-empty";
    body.textContent = state.devices.length ? "Select a device to connect." : "No device selected yet.";
    return;
  }

  body.className = "detail-body";
  const address = addressOf(device);
  const live = connectionFor(device.host, device.port);
  const kind = kindOf(device, live);
  const connected = live && live.state === "device";
  const props = live?.props ?? null;
  const otherPorts = (device.openPorts || [])
    .filter((port) => port !== device.port)
    .map((port) => PORT_LABELS[port] || String(port))
    .join(", ");

  const facts = [
    ["Address", address],
    ["Type", kind === "firetv" ? "Fire TV" : kind === "android" ? "ADB device" : "Unknown (DLNA/DIAL)"],
    ["Model", device.model],
    ["Manufacturer", device.manufacturer],
    ["Network name", device.friendlyName],
    ["MAC address", device.mac],
    ["ADB port", `${device.port} (${device.adbOpen ? "open" : "closed"})`],
    ["Other open ports", otherPorts],
    ["Discovered by", device.sources.map(sourceLabel).join(", ")],
  ];

  if (props) {
    facts.push(
      ["Android version", props["ro.build.version.release"]],
      ["Fire OS", props["ro.build.version.name"]],
      ["Build", props["ro.build.version.incremental"]],
      ["Serial", props["ro.serialno"]],
    );
  }

  const rows = facts
    .filter(([, value]) => value)
    .map(([label, value]) => `<dt>${escapeHtml(label)}</dt><dd>${escapeHtml(value)}</dd>`)
    .join("");

  body.innerHTML = `
    <div class="dev-head">
      <span class="device-icon ${kind === "firetv" ? "fire" : ""}">${TV_ICON}</span>
      <div>
        <h3>${escapeHtml(device.name)}</h3>
        <p>${escapeHtml(address)}</p>
      </div>
    </div>
    <div class="tags">
      ${kind === "firetv" ? '<span class="tag fire">Fire TV</span>' : ""}
      ${kind === "android" ? '<span class="tag">ADB device</span>' : ""}
      ${connected ? '<span class="tag live">Connected</span>' : ""}
    </div>
    <dl class="facts">${rows}</dl>
    <div class="actions">
      <button class="btn primary" data-connect="${escapeHtml(address)}" type="button" ${connected ? "disabled" : ""}>
        ${connected ? "Connected" : "Connect over ADB"}
      </button>
      <button class="btn ghost" data-disconnect="${escapeHtml(live?.serial || address)}" type="button" ${live ? "" : "hidden"}>Disconnect</button>
    </div>
    <div class="status" id="devStatus"></div>`;

  if (state.detailStatus) setDetailStatus(state.detailStatus.text, state.detailStatus.kind);
}

function onDetailClick(event) {
  const connectButton = event.target.closest("[data-connect]");
  if (connectButton) {
    doConnect(connectButton.dataset.connect);
    return;
  }
  const disconnectButton = event.target.closest("[data-disconnect]");
  if (disconnectButton) doDisconnect(disconnectButton.dataset.disconnect);
}

/* ------------------------------------------------------------------ */
/* Files, downloads and backups                                        */
/* ------------------------------------------------------------------ */

const JOB_LABELS = {
  upload: "Upload",
  download: "Download",
  "backup-device": "Device backup",
  "backup-apps": "App backup",
};

function selectedSession() {
  const device = state.devices.find((item) => item.host === state.selected);
  return device ? connectionFor(device.host, device.port) : null;
}

function renderTools() {
  const live = selectedSession();
  const ready = Boolean(live && live.state === "device");
  const busy = Boolean(state.jobId);

  $("toolsTarget").textContent = ready ? `${live.model || "device"} · ${live.serial}` : "no connected device";
  $("toolsHint").textContent = ready
    ? `Runs on ${live.serial}. Large transfers keep going and report progress below.`
    : "Connect to a device first: select it, press Connect over ADB, then use these actions.";

  for (const id of ["uploadBtn", "downloadBtn", "backupDeviceBtn", "backupAppsBtn", "unlockBtn"]) {
    const button = $(id);
    if (button) button.disabled = !ready || busy;
  }
}

function setJobStatus(text, kind) {
  const target = $("jobStatus");
  if (!target) return;
  target.className = `job-status ${kind ?? ""}`;
  target.textContent = text || "";
}

function renderJob(job) {
  const lines = [
    `${JOB_LABELS[job.kind] || job.kind} · ${job.serial} · ${job.state}`,
    job.message,
    ...((job.log || []).slice(-4)),
  ].filter(Boolean);
  setJobStatus(lines.join("\n"), job.state === "error" ? "error" : job.state === "done" ? "ok" : "busy");
}

function triggerDownload(url) {
  const link = document.createElement("a");
  link.href = url;
  link.download = "";
  document.body.appendChild(link);
  link.click();
  link.remove();
}

async function startJobRequest(path, options) {
  setJobStatus("Starting…", "busy");
  try {
    const data = await api(path, options);
    if (!data.id) throw new Error("The server did not return a job.");
    if (data.job) renderJob(data.job);

    state.jobId = data.id;
    renderTools();
    clearInterval(state.jobTimer);
    state.jobTimer = setInterval(pollJob, 800);
    await pollJob();
    return true;
  } catch (error) {
    setJobStatus(error.message, "error");
    return false;
  }
}

async function pollJob() {
  if (!state.jobId) return;

  try {
    const job = await api(`/api/job?id=${encodeURIComponent(state.jobId)}`);
    renderJob(job);

    if (job.state === "running") {
      renderTools();
      return;
    }

    clearInterval(state.jobTimer);
    state.jobTimer = null;
    state.jobId = null;
    renderTools();
    await loadStorage();

    if (job.state === "done" && job.kind === "download" && job.artifacts?.length === 1) {
      triggerDownload(job.artifacts[0].url);
    }
  } catch (error) {
    clearInterval(state.jobTimer);
    state.jobTimer = null;
    state.jobId = null;
    setJobStatus(error.message, "error");
    renderTools();
  }
}

const uploadKey = ({ file, relPath }) => `${relPath}:${file.size}:${file.lastModified}`;

/**
 * Each pick appends to the queue instead of replacing it, so several files and
 * several folders can be selected before one upload. Picking the same folder
 * twice cannot duplicate files that are already queued.
 */
function addUploadPick(fileList, source) {
  const picked = [...(fileList || [])].filter((file) => file && file.size > 0);
  if (picked.length === 0) {
    if (fileList && fileList.length > 0) setJobStatus("Empty files were skipped — nothing to upload.", "error");
    return;
  }

  const queued = state.uploadItems.flatMap((item) => item.files);
  const seen = new Set(queued.map(uploadKey));
  const files = [];
  let truncated = false;

  for (const file of picked) {
    if (queued.length + files.length >= MAX_UPLOAD_FILES) {
      truncated = true;
      break;
    }
    const entry = { file, relPath: file.webkitRelativePath || file.name };
    const key = uploadKey(entry);
    if (seen.has(key)) continue;
    seen.add(key);
    files.push(entry);
  }

  if (files.length === 0) {
    setJobStatus("Those files are already queued.", "error");
    return;
  }

  const label =
    source === "folder"
      ? [...new Set(files.map(({ relPath }) => relPath.split("/")[0]))].join(", ")
      : `${files.length} file${files.length === 1 ? "" : "s"}`;
  state.uploadItems.push({ id: `pick-${++state.pickSeq}`, label, files });
  renderUploadPick();

  if (truncated) {
    setJobStatus(`Queued the first ${MAX_UPLOAD_FILES} files — upload at most ${MAX_UPLOAD_FILES} at a time.`, "error");
  }
}

function renderUploadPick() {
  const files = state.uploadItems.flatMap((item) => item.files);
  const total = files.reduce((sum, entry) => sum + entry.file.size, 0);
  const folders = new Set(files.map(({ relPath }) => relPath.split("/").slice(0, -1).join("/")).filter(Boolean));

  $("uploadPick").textContent =
    files.length === 0
      ? "Nothing selected yet. Add files or folders as many times as you like."
      : `${files.length} file${files.length === 1 ? "" : "s"} (${formatBytes(total)})${
          folders.size ? ` in ${folders.size} folder${folders.size === 1 ? "" : "s"}` : ""
        } — sub-folders are recreated on the device.`;
  $("uploadBtn").textContent = files.length
    ? `Upload ${files.length} file${files.length === 1 ? "" : "s"}`
    : "Upload";

  $("uploadTray").innerHTML = state.uploadItems
    .map((item) => {
      const bytes = item.files.reduce((sum, entry) => sum + entry.file.size, 0);
      return `<li class="picked">
        <span class="picked-main">
          <span class="picked-name">${escapeHtml(item.label)}</span>
          <span class="picked-sub">${item.files.length} file${item.files.length === 1 ? "" : "s"} · ${formatBytes(bytes)}</span>
        </span>
        <button class="btn ghost tiny" type="button" data-remove-upload="${escapeHtml(item.id)}">Remove</button>
      </li>`;
    })
    .join("");
}

async function doUpload(event) {
  event.preventDefault();
  const live = selectedSession();
  if (!live) return;

  const files = state.uploadItems.flatMap((item) => item.files);
  if (files.length === 0) {
    setJobStatus("Choose at least one file or folder to upload.", "error");
    return;
  }

  const form = new FormData();
  form.append("serial", live.serial);
  form.append("remoteDir", $("uploadDir").value.trim() || "/sdcard/Download");
  for (const { file, relPath } of files) {
    form.append("files", file, file.name);
    form.append("relativePaths", relPath);
  }

  if (await startJobRequest("/api/files/upload", { method: "POST", body: form })) {
    state.uploadItems = [];
    renderUploadPick();
  }
}

/** Queue several device paths; each line or Enter press adds one. */
function addDownloadPaths(text) {
  const entries = String(text ?? "")
    .split(/\r?\n/)
    .map((entry) => entry.trim())
    .filter(Boolean);
  if (entries.length === 0) return;

  for (const entry of entries) {
    if (state.downloadPaths.includes(entry)) continue;
    if (state.downloadPaths.length >= MAX_DOWNLOAD_PATHS) {
      setJobStatus(`Queue at most ${MAX_DOWNLOAD_PATHS} paths at a time.`, "error");
      break;
    }
    state.downloadPaths.push(entry);
  }
  renderDownloadPick();
}

function renderDownloadPick() {
  const paths = state.downloadPaths;
  $("downloadPick").textContent =
    paths.length === 0
      ? "No paths queued yet. Add each device file or folder — paste several lines at once to queue them together."
      : `${paths.length} path${paths.length === 1 ? "" : "s"} queued for one download job.${
          paths.length > 1 ? " Each path lands in its own sub-folder." : ""
        }`;
  $("downloadBtn").textContent = paths.length > 1 ? `Download ${paths.length} paths` : "Download";

  $("downloadTray").innerHTML = paths
    .map(
      (entry) => `<li class="picked">
        <span class="picked-main"><span class="picked-name">${escapeHtml(entry)}</span></span>
        <button class="btn ghost tiny" type="button" data-remove-path="${escapeHtml(entry)}">Remove</button>
      </li>`,
    )
    .join("");
}

async function doDownload(event) {
  event.preventDefault();
  const live = selectedSession();
  if (!live) return;

  if (state.downloadPaths.length === 0) {
    setJobStatus("Queue at least one device file or folder path.", "error");
    return;
  }

  const started = await startJobRequest("/api/files/download", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ serial: live.serial, remotePaths: state.downloadPaths }),
  });

  if (started) {
    state.downloadPaths = [];
    renderDownloadPick();
  }
}

async function doPair(event) {
  event.preventDefault();
  const address = $("pairAddress").value.trim();
  const code = $("pairCode").value.trim();
  const connect = $("pairConnect").value.trim();
  const target = $("pairStatus");
  const show = (text, kind) => {
    target.className = `tool-note ${kind}`;
    target.textContent = text;
  };

  if (!address) {
    show("Enter the address from the pairing dialog, e.g. 192.168.1.20:37123.", "bad");
    return;
  }
  if (!/^\d{6}$/.test(code)) {
    show("The pairing code is the 6-digit number shown in the pairing dialog.", "bad");
    return;
  }

  $("pairBtn").disabled = true;
  show(`Pairing with ${address}…`, "busy");

  try {
    const data = await api("/api/pair", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ address, code, connect: connect || undefined }),
    });
    show(data.message || "Paired.", "ok");
    $("pairCode").value = "";
    await refreshStatus();
  } catch (error) {
    show(error.message, "bad");
  } finally {
    $("pairBtn").disabled = false;
  }
}

async function doDeviceBackup() {
  const live = selectedSession();
  if (!live) return;

  await startJobRequest("/api/backup/device", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ serial: live.serial }),
  });
}

async function doAppBackup() {
  const live = selectedSession();
  if (!live) return;

  const packages = $("backupPackages")
    .value.split(/[\s,]+/)
    .map((entry) => entry.trim())
    .filter(Boolean);

  await startJobRequest("/api/backup/apps", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ serial: live.serial, packages }),
  });
}

function resetUnlock() {
  $("unlockFacts").innerHTML = "";
  $("unlockGuides").innerHTML = "";
  $("unlockStatus").className = "tool-note";
  $("unlockStatus").textContent = "";
}

/** Read-only boot-chain and root readout; it never unlocks or flashes anything. */
async function doUnlockCheck() {
  const live = selectedSession();
  if (!live) return;

  const button = $("unlockBtn");
  const status = $("unlockStatus");
  button.disabled = true;
  status.className = "tool-note busy";
  status.textContent = `Reading boot state from ${live.serial}…`;

  try {
    const info = await api(`/api/unlock?serial=${encodeURIComponent(live.serial)}`);

    const rows = [
      ["Model", [info.model, info.device].filter(Boolean).join(" / ")],
      ["Verified boot", info.verifiedBoot],
      ["Boot flash lock", info.flashLocked],
      ["VBMeta state", info.deviceState],
      ["OEM unlock support", info.oemUnlockSupported],
      ["OEM unlock allowed", info.oemUnlockAllowed],
      ["dm-verity", info.verityMode],
      ["su binary", info.suBinary],
      ["Root shell", info.rootShell ? "working (uid=0)" : "not available"],
    ].filter(([, value]) => value !== null && value !== undefined && value !== "");

    $("unlockFacts").innerHTML = rows
      .map(([label, value]) => `<dt>${escapeHtml(label)}</dt><dd>${escapeHtml(value)}</dd>`)
      .join("");

    $("unlockGuides").innerHTML = (info.guides || [])
      .map(
        (guide) =>
          `<li class="picked"><a href="${escapeHtml(guide.url)}" target="_blank" rel="noreferrer">${escapeHtml(guide.label)}</a></li>`,
      )
      .join("");

    status.className = "tool-note ok";
    status.textContent = [info.verdict, ...(info.notes || [])].filter(Boolean).join("\n");
  } catch (error) {
    resetUnlock();
    status.className = "tool-note bad";
    status.textContent = error.message;
  } finally {
    button.disabled = false;
  }
}

function formatBytes(value) {
  const bytes = Number(value) || 0;
  if (bytes < 1024) return `${bytes} B`;
  const units = ["KB", "MB", "GB", "TB"];
  let size = bytes / 1024;
  let unit = 0;
  while (size >= 1024 && unit < units.length - 1) {
    size /= 1024;
    unit += 1;
  }
  return `${size.toFixed(size >= 10 ? 0 : 1)} ${units[unit]}`;
}

function renderStorage() {
  const list = $("savedList");
  $("savedCount").textContent = String(state.storage.length);

  if (state.storage.length === 0) {
    list.innerHTML = `<p class="empty small">Downloads and backups you create appear here.</p>`;
    return;
  }

  list.innerHTML = state.storage
    .map(
      (file) => `
      <div class="saved">
        <span class="saved-main">
          <span class="saved-name">${escapeHtml(file.name)}</span>
          <span class="saved-sub">${escapeHtml(file.path)} · ${formatBytes(file.size)}</span>
        </span>
        <a class="btn ghost tiny" href="${escapeHtml(file.url)}" download>Download</a>
      </div>`,
    )
    .join("");
}

async function loadStorage() {
  try {
    const data = await api("/api/storage");
    state.storage = data.files || [];
    renderStorage();
  } catch {
    /* the saved-files list is optional */
  }
}

/* ------------------------------------------------------------------ */
/* Connect / disconnect                                                */
/* ------------------------------------------------------------------ */

async function doConnect(target) {
  clearInterval(state.authTimer);
  setDetailStatus(`Connecting to ${target}…`, "busy");

  try {
    const data = await api("/api/connect", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ hosts: [target] }),
    });
    const result = (data.results || [])[0];

    if (!result) {
      setDetailStatus("ADB did not return a result for this device.", "error");
      return;
    }

    if (result.state === "device") {
      const label = result.props?.["ro.product.model"] || result.model || result.serial;
      setDetailStatus(`Connected to ${label}.`, "ok");
    } else if (result.state === "unauthorized") {
      setDetailStatus(result.message, "busy");
      watchForAuthorization([result.serial]);
    } else {
      setDetailStatus(result.message, "error");
    }

    await refreshStatus();
  } catch (error) {
    setDetailStatus(error.message, "error");
  }
}

async function connectAll() {
  const targets = state.devices
    .filter((device) => device.adbOpen || device.adbState)
    .filter((device) => connectionFor(device.host, device.port)?.state !== "device")
    .map(addressOf);

  if (targets.length === 0) {
    $("scanMeta").textContent = state.devices.length
      ? "Every discovered device is already connected."
      : "No devices found yet. Scan the network first.";
    return;
  }

  clearInterval(state.authTimer);
  $("connectAllBtn").disabled = true;
  $("scanMeta").textContent = `Connecting to ${targets.length} device${targets.length === 1 ? "" : "s"}…`;

  try {
    const data = await api("/api/connect", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ hosts: targets }),
    });
    const results = data.results || [];
    const connected = results.filter((result) => result.state === "device");
    const pending = results.filter((result) => result.state === "unauthorized");
    const failed = results.filter((result) => !result.ok && result.state !== "unauthorized");

    const summary = [`Connected to ${connected.length} of ${results.length} device${results.length === 1 ? "" : "s"}.`];
    if (pending.length) summary.push(`${pending.length} waiting for authorization on the device.`);
    $("scanMeta").textContent = summary.join(" ");
    renderNotes(failed.map((result) => `${result.serial}: ${result.message}`));

    await refreshStatus();
    if (pending.length) watchForAuthorization(pending.map((result) => result.serial));
  } catch (error) {
    $("scanMeta").textContent = error.message;
  } finally {
    $("connectAllBtn").disabled = false;
  }
}

function watchForAuthorization(serials) {
  clearInterval(state.authTimer);
  const pending = new Set(serials);
  let attempts = 0;

  state.authTimer = setInterval(async () => {
    attempts += 1;
    await refreshStatus();

    for (const serial of [...pending]) {
      const [host] = serial.split(":");
      const device = state.devices.find((item) => item.host === host);
      const live = device ? connectionFor(device.host, device.port) : null;
      if (live && live.state === "device") pending.delete(serial);
    }

    if (pending.size === 0) {
      clearInterval(state.authTimer);
      state.authTimer = null;
      setDetailStatus("Authorized — connected.", "ok");
      renderDetail();
      return;
    }

    if (attempts > 60) {
      clearInterval(state.authTimer);
      state.authTimer = null;
      setDetailStatus("No authorization yet. Accept the prompt on the device, then press Connect again.", "error");
    }
  }, 2000);
}

async function doDisconnect(serial) {
  clearInterval(state.authTimer);
  try {
    const data = await api("/api/disconnect", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ hosts: [serial] }),
    });
    const result = (data.results || [])[0];
    const device = deviceFor(serial);
    if (device) {
      setDetailStatus(result?.ok ? `Disconnected from ${serial}.` : `Disconnect failed: ${result?.output || "no response"}`, result?.ok ? null : "error");
    } else {
      $("scanMeta").textContent = result?.ok ? `Disconnected from ${serial}.` : `Disconnect failed: ${result?.output || "no response"}`;
    }
    await refreshStatus();
    renderDetail();
  } catch (error) {
    setDetailStatus(error.message, "error");
  }
}

async function refreshStatus() {
  try {
    const data = await api("/api/status");
    state.connected = data.devices || [];
    renderList();
    renderSessions();
    renderTools();
    if (state.selected) {
      const focused = document.activeElement;
      const activeId = focused && focused.id;
      renderDetail();
      if (activeId && $(activeId)) $(activeId).focus();
    }
  } catch {
    /* adb hiccups should not break the page */
  }
}

boot();
