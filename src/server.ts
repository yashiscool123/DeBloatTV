import { join } from "node:path";

import {
  adb,
  findAdb,
  getDeviceProps,
  pairDevice,
  parseAdbDevices,
  serialFor,
  type AdbDevice,
  type DeviceProps,
} from "./adb";
import { localNetworks, runScan, type ScanResult } from "./scanner";
import { readUnlock } from "./unlock";
import {
  getJob,
  isDevicePath,
  isPackageName,
  listStoredFiles,
  resolveStoredFile,
  safeFileName,
  safeRelativePath,
  startAppBackup,
  startDeviceBackup,
  startDownload,
  startUpload,
  storageRoot,
  type UploadInput,
} from "./transfer";

const PORT = Number(process.env.DEBLOATTV_PORT ?? 4747);
const HOST = "127.0.0.1";
const PUBLIC_DIR = join(import.meta.dir, "..", "public");

const DEFAULT_ADB_PORT = 5555;
const MAX_TARGETS = 64;
const CONNECT_CONCURRENCY = 4;
const POLL_INTERVAL_MS = 250;

type ScanJob = {
  id: string;
  state: "running" | "done" | "error";
  subnet: string | null;
  probed: number;
  total: number;
  startedAt: number;
  finishedAt?: number;
  error?: string;
  result?: ScanResult;
};

const jobs = new Map<string, ScanJob>();

function json(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" },
  });
}

function serveStatic(file: string, type: string): Response {
  return new Response(Bun.file(join(PUBLIC_DIR, file)), {
    headers: { "content-type": type, "cache-control": "no-store" },
  });
}

const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));

/* ------------------------------------------------------------------ */
/* ADB connection                                                      */
/* ------------------------------------------------------------------ */

const propCache = new Map<string, { at: number; props: DeviceProps }>();

async function cachedProps(serial: string): Promise<DeviceProps | null> {
  const hit = propCache.get(serial);
  if (hit && Date.now() - hit.at < 15_000) return hit.props;
  const props = await getDeviceProps(serial);
  if (props) propCache.set(serial, { at: Date.now(), props });
  return props;
}

type ConnectState = "device" | "unauthorized" | "offline" | "unreachable" | "error";

type ConnectResult = {
  ok: boolean;
  serial: string;
  host: string | null;
  port: number | null;
  state: ConnectState;
  message: string;
  adbOutput?: string;
  props?: DeviceProps | null;
  model?: string;
};

/** Accepts "192.168.1.20", "192.168.1.20:5555" or "android-tv.local:4321". */
function parseTarget(input: string): { host: string; port: number } | null {
  const trimmed = input.trim();
  if (!trimmed || !/^[0-9a-zA-Z.\-:]+$/.test(trimmed)) return null;

  const match = trimmed.match(/^([^:]+)(?::(\d{1,5}))?$/);
  if (!match) return null;

  const port = match[2] ? Number(match[2]) : DEFAULT_ADB_PORT;
  if (!Number.isInteger(port) || port < 1 || port > 65535) return null;
  return { host: match[1], port };
}

/**
 * Serial used for `adb disconnect`: network devices are "host:port", while USB
 * devices use their raw serial and must not have a port appended.
 */
function disconnectSerial(input: string): string | null {
  const trimmed = input.trim();
  if (!trimmed || !/^[0-9a-zA-Z.\-:]+$/.test(trimmed)) return null;
  if (trimmed.includes(":")) return trimmed;

  const target = parseTarget(trimmed);
  if (!target) return null;
  return /^\d{1,3}(?:\.\d{1,3}){3}$/.test(target.host) ? serialFor(target.host, target.port) : trimmed;
}

async function connectTo(input: string): Promise<ConnectResult> {
  const target = parseTarget(input);
  if (!target) {
    return {
      ok: false,
      serial: input,
      host: null,
      port: null,
      state: "error",
      message: "That is not a valid device address. Use the address shown on the device, e.g. 192.168.1.20:5555.",
    };
  }

  const { host, port } = target;
  const serial = serialFor(host, port);

  if (!findAdb()) {
    return {
      ok: false,
      serial,
      host,
      port,
      state: "error",
      message:
        "adb was not found. Install Android platform-tools, or set ADB_PATH to your adb executable, then rescan.",
    };
  }

  const connect = await adb(["connect", serial], 15_000);
  const connectOutput = [connect.stdout, connect.stderr].filter(Boolean).join("\n").trim();

  if (/failed to connect|unable to connect|cannot connect|no route to host|connection refused|failed to authenticate/i.test(connectOutput)) {
    // Android 11+ wireless debugging refuses a port that was never paired, and says
    // so as an authentication failure rather than "connection refused".
    const pairing = /authenticat/i.test(connectOutput)
      ? " This port needs pairing first: open Wireless debugging → Pair device with pairing code and use the Pair a device form with the address and 6-digit code it shows."
      : "";
    return {
      ok: false,
      serial,
      host,
      port,
      state: "unreachable",
      adbOutput: connectOutput,
      message: `Could not reach ADB on ${serial}. Enable ADB debugging on the device (Android: Developer options → Wireless debugging; Fire TV: Settings → My Fire TV → Developer Options → ADB Debugging) and make sure it is on the same network.${pairing}`,
    };
  }

  // A shell attempt makes an unauthorized device show the "Allow debugging?" prompt.
  await adb(["-s", serial, "shell", "echo ready"], 6_000);

  let found: AdbDevice | undefined;
  for (let attempt = 0; attempt < 16; attempt++) {
    const listed = await adb(["devices", "-l"], 8_000);
    found = parseAdbDevices(listed.stdout).find((device) => device.serial === serial);
    if (found?.state === "device" || found?.state === "unauthorized") break;
    await sleep(POLL_INTERVAL_MS);
  }

  const state = found?.state;
  const modelFromList = found?.model;

  if (state === "device") {
    propCache.delete(serial);
    const props = await cachedProps(serial);
    const model = props?.["ro.product.model"] ?? modelFromList;
    return {
      ok: true,
      serial,
      host,
      port,
      state: "device",
      message: model ? `Connected to ${model}.` : `Connected to ${serial}.`,
      adbOutput: connectOutput,
      props,
      model,
    };
  }

  if (state === "unauthorized") {
    return {
      ok: false,
      serial,
      host,
      port,
      state: "unauthorized",
      adbOutput: connectOutput,
      message:
        'Waiting for authorization. Accept the "Allow USB debugging?" prompt on the device with its remote or touchscreen (tick "Always allow" so it does not ask again).',
    };
  }

  if (state === "offline") {
    return {
      ok: false,
      serial,
      host,
      port,
      state: "offline",
      adbOutput: connectOutput,
      message: 'The device reports "offline". Restart the device, then try connecting again.',
    };
  }

  return {
    ok: false,
    serial,
    host,
    port,
    state: "unreachable",
    adbOutput: connectOutput,
    message: connectOutput
      ? `ADB did not confirm the connection: ${connectOutput}`
      : "ADB did not confirm the connection. Check that ADB debugging is enabled on the device.",
  };
}

async function connectMany(targets: string[]): Promise<ConnectResult[]> {
  const results: ConnectResult[] = new Array(targets.length);
  let cursor = 0;

  const worker = async () => {
    while (true) {
      const index = cursor++;
      if (index >= targets.length) return;
      results[index] = await connectTo(targets[index]);
    }
  };

  await Promise.all(Array.from({ length: Math.min(CONNECT_CONCURRENCY, targets.length) }, worker));
  return results;
}

function requestedTargets(body: { host?: unknown; hosts?: unknown }): string[] {
  const requested: string[] = [];
  if (typeof body.host === "string") requested.push(body.host);
  if (Array.isArray(body.hosts)) {
    for (const entry of body.hosts) if (typeof entry === "string") requested.push(entry);
  }
  return [...new Set(requested.map((entry) => entry.trim()).filter(Boolean))];
}

type SessionCheck = { device: AdbDevice } | { error: string; status: number };

/** The serial must be a device adb currently reports as authorized. */
async function requireConnected(serial: string): Promise<SessionCheck> {
  if (!serial || !/^[0-9A-Za-z._:\-]+$/.test(serial)) {
    return { error: "A valid device serial is required.", status: 400 };
  }

  const listed = await adb(["devices", "-l"], 8_000);
  if (!listed.ok) {
    return { error: listed.missing ? "adb was not found." : listed.stderr || "adb devices failed.", status: 503 };
  }

  const device = parseAdbDevices(listed.stdout).find((entry) => entry.serial === serial);
  if (!device) return { error: `${serial} is not connected. Connect to it first.`, status: 409 };
  if (device.state !== "device") {
    return { error: `${serial} is ${device.state}. Authorize or reconnect it first.`, status: 409 };
  }

  return { device };
}

const CONTENT_TYPES: Record<string, string> = {
  ".apk": "application/vnd.android.package-archive",
  ".ab": "application/octet-stream",
  ".zip": "application/zip",
  ".gz": "application/gzip",
  ".jpg": "image/jpeg",
  ".jpeg": "image/jpeg",
  ".png": "image/png",
  ".gif": "image/gif",
  ".webp": "image/webp",
  ".mp4": "video/mp4",
  ".mp3": "audio/mpeg",
  ".txt": "text/plain; charset=utf-8",
  ".json": "application/json",
  ".xml": "application/xml",
  ".pdf": "application/pdf",
};

function contentTypeFor(name: string): string {
  const dot = name.lastIndexOf(".");
  if (dot < 0) return "application/octet-stream";
  return CONTENT_TYPES[name.slice(dot).toLowerCase()] ?? "application/octet-stream";
}

async function connectedDevices() {
  const listed = await adb(["devices", "-l"], 8_000);
  if (!listed.ok) {
    return { devices: [], error: listed.missing ? "adb was not found." : listed.stderr || listed.stdout };
  }

  const devices = parseAdbDevices(listed.stdout);
  const enriched = await Promise.all(
    devices.map(async (device) => {
      const props = device.state === "device" ? await cachedProps(device.serial) : null;
      return {
        serial: device.serial,
        host: device.host ?? null,
        port: device.port ?? null,
        transportId: device.transportId ?? null,
        state: device.state,
        model: props?.["ro.product.model"] ?? device.model ?? null,
        manufacturer: props?.["ro.product.manufacturer"] ?? null,
        androidVersion: props?.["ro.build.version.release"] ?? null,
        props,
      };
    }),
  );

  return { devices: enriched, error: null };
}

/* ------------------------------------------------------------------ */
/* HTTP server                                                         */
/* ------------------------------------------------------------------ */

const server = Bun.serve({
  hostname: HOST,
  port: PORT,
  // Big enough for APK or media uploads; larger requests are rejected by Bun.
  maxRequestBodySize: 512 * 1024 * 1024,
  async fetch(request) {
    const url = new URL(request.url);
    const path = url.pathname;

    if (request.method === "GET" && (path === "/" || path === "/index.html")) {
      return serveStatic("index.html", "text/html; charset=utf-8");
    }
    if (request.method === "GET" && path === "/app.js") {
      return serveStatic("app.js", "text/javascript; charset=utf-8");
    }
    if (request.method === "GET" && path === "/style.css") {
      return serveStatic("style.css", "text/css; charset=utf-8");
    }

    if (request.method === "GET" && path === "/api/info") {
      const adbPath = findAdb();
      const version = adbPath ? await adb(["version"], 8_000) : null;
      return json({
        platform: process.platform,
        adb: {
          found: Boolean(adbPath),
          path: adbPath,
          version: version?.stdout.split(/\r?\n/)[0] ?? null,
        },
        networks: localNetworks(),
      });
    }

    if (request.method === "POST" && path === "/api/scan") {
      const body = await request.json().catch(() => ({}) as { subnet?: string });
      const job: ScanJob = {
        id: crypto.randomUUID(),
        state: "running",
        subnet: (body as { subnet?: string }).subnet?.trim() || null,
        probed: 0,
        total: 0,
        startedAt: Date.now(),
      };
      jobs.set(job.id, job);

      void (async () => {
        try {
          job.result = await runScan({
            subnet: job.subnet ?? undefined,
            onProgress: ({ probed, total }) => {
              job.probed = probed;
              job.total = total;
            },
          });
          job.subnet = job.result.subnet;
          job.state = "done";
        } catch (error) {
          job.state = "error";
          job.error = error instanceof Error ? error.message : String(error);
        } finally {
          job.finishedAt = Date.now();
        }
      })();

      return json({ id: job.id }, 202);
    }

    if (request.method === "GET" && path === "/api/scan") {
      const id = url.searchParams.get("id");
      const job = id ? jobs.get(id) : undefined;
      if (!job) return json({ error: "Scan not found. Start a new scan." }, 404);
      return json(job);
    }

    if (request.method === "POST" && path === "/api/connect") {
      const body = (await request.json().catch(() => ({}))) as { host?: unknown; hosts?: unknown };
      const targets = requestedTargets(body);

      if (targets.length === 0) return json({ error: "At least one device address is required." }, 400);
      if (targets.length > MAX_TARGETS) {
        return json({ error: `Connect to at most ${MAX_TARGETS} devices at a time.` }, 400);
      }
      if (targets.some((target) => !parseTarget(target))) {
        return json({ error: "One or more device addresses are not valid." }, 400);
      }

      const results = await connectMany(targets);
      return json({ ok: results.every((result) => result.ok), results });
    }

    if (request.method === "POST" && path === "/api/pair") {
      const body = (await request.json().catch(() => ({}))) as {
        address?: unknown;
        hostPort?: unknown;
        code?: unknown;
        connect?: unknown;
      };

      const address = String(body.address ?? body.hostPort ?? "").trim();
      const code = String(body.code ?? "").trim();
      const connectTarget = typeof body.connect === "string" ? body.connect.trim() : "";

      if (!parseTarget(address)) {
        return json({ error: "Enter the pairing address exactly as the device shows it, e.g. 192.168.1.20:37123." }, 400);
      }
      if (!/^\d{6}$/.test(code)) {
        return json({ error: "The pairing code is the 6-digit number in the pairing dialog." }, 400);
      }
      if (connectTarget && !parseTarget(connectTarget)) {
        return json({ error: "That connect address is not valid. Use host or host:port, e.g. 192.168.1.20:5555." }, 400);
      }
      if (!findAdb()) {
        return json(
          { error: "adb was not found. Install Android platform-tools, or set ADB_PATH, then reload this page." },
          503,
        );
      }

      const pairingTarget = parseTarget(address)!;
      const pairingAddress = serialFor(pairingTarget.host, pairingTarget.port);
      const paired = await pairDevice(pairingAddress, code);
      if (!paired.ok) return json({ error: paired.message, output: paired.output }, 400);

      const connect = connectTarget ? await connectTo(connectTarget) : null;
      const message = connect
        ? `${paired.message} ${connect.message}`
        : `${paired.message} Now connect to the ADB debugging address shown on the device — that port is different from the pairing port.`;

      return json({ ok: true, paired: true, message, output: paired.output, connect });
    }

    if (request.method === "POST" && path === "/api/disconnect") {
      const body = (await request.json().catch(() => ({}))) as { host?: unknown; hosts?: unknown };
      const targets = requestedTargets(body);

      if (targets.length === 0) return json({ error: "At least one device address is required." }, 400);
      if (targets.length > MAX_TARGETS) {
        return json({ error: `Disconnect at most ${MAX_TARGETS} devices at a time.` }, 400);
      }
      if (targets.some((target) => disconnectSerial(target) === null)) {
        return json({ error: "One or more device addresses are not valid." }, 400);
      }

      const results = await Promise.all(
        targets.map(async (input) => {
          const serial = disconnectSerial(input) as string;
          const result = await adb(["disconnect", serial], 10_000);
          propCache.delete(serial);
          return {
            serial,
            ok: result.ok,
            output: [result.stdout, result.stderr].filter(Boolean).join("\n").trim(),
          };
        }),
      );

      return json({ ok: results.every((result) => result.ok), results });
    }

    if (request.method === "GET" && path === "/api/status") {
      return json(await connectedDevices());
    }

    /* Read-only: never unlocks, flashes or reboots anything. */
    if (request.method === "GET" && path === "/api/unlock") {
      const serial = (url.searchParams.get("serial") ?? "").trim();
      const session = await requireConnected(serial);
      if ("error" in session) return json({ error: session.error }, session.status);

      try {
        return json(await readUnlock(session.device.serial));
      } catch (error) {
        return json(
          { error: error instanceof Error ? error.message : String(error) },
          502,
        );
      }
    }

    /* ---------------- files, downloads and backups ---------------- */

    if (request.method === "POST" && path === "/api/files/upload") {
      const form = await request.formData().catch(() => null);
      if (!form) return json({ error: "Expected a multipart/form-data upload." }, 400);

      const session = await requireConnected(String(form.get("serial") ?? "").trim());
      if ("error" in session) return json({ error: session.error }, session.status);

      const remoteDir = String(form.get("remoteDir") ?? "").trim() || "/sdcard/Download";
      if (!isDevicePath(remoteDir)) {
        return json(
          { error: "The device folder must be an absolute path without shell characters, e.g. /sdcard/Download." },
          400,
        );
      }

      const uploads: UploadInput[] = [];
      const relativePaths = form.getAll("relativePaths").map((entry) => String(entry ?? ""));
      for (const [index, entry] of form.getAll("files").entries()) {
        const file = entry as { name?: string; size?: number; arrayBuffer?: unknown };
        if (!file || typeof file.arrayBuffer !== "function") continue;

        const size = Number(file.size ?? 0);
        if (size <= 0) continue;

        // Folders send each picked file's path so its sub-folders can be recreated.
        const relPath = safeRelativePath(relativePaths[index] ?? "", safeFileName(file.name ?? ""));
        if (!relPath) continue;
        uploads.push({ relPath, data: entry as Blob });
      }

      if (uploads.length === 0) return json({ error: "No files were uploaded." }, 400);
      if (uploads.length > 500) return json({ error: "Upload at most 500 files at a time." }, 400);

      const job = startUpload(session.device.serial, remoteDir, uploads);
      return json({ id: job.id, job }, 202);
    }

    if (request.method === "POST" && path === "/api/files/download") {
      const body = (await request.json().catch(() => ({}))) as {
        serial?: string;
        remotePath?: string;
        remotePaths?: unknown;
      };
      const session = await requireConnected(String(body.serial ?? "").trim());
      if ("error" in session) return json({ error: session.error }, session.status);

      const requested: string[] = [];
      if (typeof body.remotePath === "string") requested.push(body.remotePath);
      if (Array.isArray(body.remotePaths)) {
        for (const entry of body.remotePaths) if (typeof entry === "string") requested.push(entry);
      }

      const remotePaths = [...new Set(requested.map((entry) => entry.trim()).filter(Boolean))];
      if (remotePaths.length === 0) {
        return json({ error: "At least one device file or folder path is required." }, 400);
      }
      if (remotePaths.length > 50) return json({ error: "Download at most 50 paths at a time." }, 400);

      const invalid = remotePaths.find((entry) => !isDevicePath(entry));
      if (invalid) {
        return json(
          { error: `"${invalid}" is not a valid device path. Use an absolute path, e.g. /sdcard/DCIM/Camera.` },
          400,
        );
      }

      const job = startDownload(session.device.serial, remotePaths);
      return json({ id: job.id, job }, 202);
    }

    if (request.method === "POST" && path === "/api/backup/device") {
      const body = (await request.json().catch(() => ({}))) as { serial?: string };
      const session = await requireConnected(String(body.serial ?? "").trim());
      if ("error" in session) return json({ error: session.error }, session.status);

      const job = startDeviceBackup(session.device.serial);
      return json({ id: job.id, job }, 202);
    }

    if (request.method === "POST" && path === "/api/backup/apps") {
      const body = (await request.json().catch(() => ({}))) as { serial?: string; packages?: unknown };
      const session = await requireConnected(String(body.serial ?? "").trim());
      if ("error" in session) return json({ error: session.error }, session.status);

      let packages: string[] = [];
      if (Array.isArray(body.packages)) {
        packages = body.packages.filter((entry): entry is string => typeof entry === "string");
      } else if (typeof body.packages === "string") {
        packages = body.packages.split(/[\s,]+/);
      }
      packages = packages.map((entry) => entry.trim()).filter(Boolean);

      const invalid = packages.find((entry) => !isPackageName(entry));
      if (invalid) return json({ error: `"${invalid}" is not a valid package name.` }, 400);

      const job = startAppBackup(session.device.serial, packages);
      return json({ id: job.id, job }, 202);
    }

    if (request.method === "GET" && path === "/api/job") {
      const job = getJob(url.searchParams.get("id") ?? "");
      if (!job) return json({ error: "Job not found." }, 404);
      return json(job);
    }

    if (request.method === "GET" && path === "/api/storage") {
      return json({ files: listStoredFiles(), root: storageRoot() });
    }

    if (request.method === "GET" && path === "/api/storage/file") {
      const absPath = resolveStoredFile(url.searchParams.get("path") ?? "");
      if (!absPath) return json({ error: "File not found." }, 404);

      const name = absPath.split(/[\\/]/).pop() ?? "file";
      const asciiName = name.replace(/[^\x20-\x7e]/g, "_").replace(/["\\]/g, "_");
      return new Response(Bun.file(absPath), {
        headers: {
          "content-type": contentTypeFor(name),
          "content-disposition": `attachment; filename="${asciiName}"; filename*=UTF-8''${encodeURIComponent(name)}`,
          "cache-control": "no-store",
        },
      });
    }

    return json({ error: "Not found" }, 404);
  },
});

console.log(`\n  DeBloatTV  →  http://${HOST}:${server.port}\n`);
const adbPath = findAdb();
if (adbPath) console.log(`  adb: ${adbPath}\n`);
else console.log("  adb: not found — set ADB_PATH or install Android platform-tools to connect.\n");
