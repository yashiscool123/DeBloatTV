import { mkdirSync, readdirSync, statSync } from "node:fs";
import { rm } from "node:fs/promises";
import { basename, dirname, join, relative, resolve, sep } from "node:path";

import { adb } from "./adb";

/* ------------------------------------------------------------------ */
/* Storage layout                                                      */
/* ------------------------------------------------------------------ */

const STORAGE_DIR = process.env.DEBLOATTV_STORAGE_DIR
  ? resolve(process.env.DEBLOATTV_STORAGE_DIR)
  : join(import.meta.dir, "..", "storage");

export const BACKUP_DIR = join(STORAGE_DIR, "backups");
export const DOWNLOAD_DIR = join(STORAGE_DIR, "downloads");
const TMP_DIR = join(STORAGE_DIR, ".tmp");

const PUSH_TIMEOUT_MS = 15 * 60_000;
const PULL_TIMEOUT_MS = 30 * 60_000;
const BACKUP_TIMEOUT_MS = 30 * 60_000;
const MAX_APPS = 200;

export function storageRoot(): string {
  return STORAGE_DIR;
}

/* ------------------------------------------------------------------ */
/* Device path and name helpers                                        */
/* ------------------------------------------------------------------ */

/**
 * Absolute device path without shell metacharacters. Paths are passed to adb as
 * separate arguments (and quoted when they go through `adb shell`), so spaces
 * are allowed here.
 */
export function isDevicePath(value: unknown): value is string {
  if (typeof value !== "string") return false;
  const trimmed = value.trim();
  if (trimmed.length < 2 || trimmed.length > 512) return false;
  if (!/^\/[A-Za-z0-9._\-/ ]*$/.test(trimmed)) return false;
  if (trimmed.includes("//")) return false;
  return !trimmed.split("/").includes("..");
}

/** Wrap a path for `adb shell`, where adb joins the arguments into one command. */
function shellQuote(value: string): string {
  return `'${value.replace(/'/g, `'\\''`)}'`;
}

const PACKAGE_NAME = /^[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+$/;

export function isPackageName(value: string): boolean {
  return PACKAGE_NAME.test(value);
}

export function safeFileName(value: string): string {
  const leaf = String(value ?? "").split(/[\\/]/).pop() ?? "";
  const name = leaf.replace(/[\u0000-\u001f<>:"|?*]/g, "_").trim().slice(0, 180);
  return name === "." || name === ".." ? "" : name;
}

/**
 * Turn a picked file's relative path ("Folder/sub/name.txt") into a safe path
 * whose segments can be appended to a device folder, keeping sub-folders.
 */
export function safeRelativePath(value: string, fallbackName = ""): string {
  const raw = String(value ?? "").replace(/\\/g, "/").replace(/^\/+/, "");
  const segments = raw
    .split("/")
    .filter((segment) => segment && segment !== "." && segment !== "..")
    .map((segment) => safeFileName(segment))
    .filter(Boolean);
  const path = segments.length > 0 ? segments.join("/") : safeFileName(fallbackName);
  return path.slice(0, 400);
}

function stamp(): string {
  const now = new Date();
  const pad = (value: number) => String(value).padStart(2, "0");
  return [
    `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`,
    `${pad(now.getHours())}-${pad(now.getMinutes())}-${pad(now.getSeconds())}`,
  ].join("_");
}

function slug(value: string): string {
  return value.replace(/[^A-Za-z0-9._-]+/g, "-").replace(/^-+|-+$/g, "") || "device";
}

function formatSize(bytes: number): string {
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

/* ------------------------------------------------------------------ */
/* Files on disk                                                       */
/* ------------------------------------------------------------------ */

export type Artifact = {
  name: string;
  path: string;
  size: number;
  modified: number;
  url: string;
};

function walk(dir: string, out: string[] = []): string[] {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const abs = join(dir, entry.name);
    if (entry.isDirectory()) walk(abs, out);
    else if (entry.isFile()) out.push(abs);
  }
  return out;
}

function artifactFor(absPath: string): Artifact | null {
  try {
    const info = statSync(absPath);
    if (!info.isFile()) return null;
    const rel = relative(STORAGE_DIR, absPath).split(sep).join("/");
    return {
      name: basename(absPath),
      path: rel,
      size: info.size,
      modified: info.mtimeMs,
      url: `/api/storage/file?path=${encodeURIComponent(rel)}`,
    };
  } catch {
    return null;
  }
}

export function listStoredFiles(limit = 200): Artifact[] {
  const files: Artifact[] = [];
  for (const root of [BACKUP_DIR, DOWNLOAD_DIR]) {
    try {
      for (const abs of walk(root)) {
        const artifact = artifactFor(abs);
        if (artifact) files.push(artifact);
      }
    } catch {
      /* the folder does not exist yet */
    }
  }
  files.sort((a, b) => b.modified - a.modified);
  return files.slice(0, limit);
}

/** Resolve a download path that must stay inside backups/ or downloads/. */
export function resolveStoredFile(relPath: string): string | null {
  if (!relPath || relPath.includes("\0")) return null;

  const clean = relPath.replace(/\\/g, "/");
  if (clean.startsWith("/") || clean.split("/").includes("..")) return null;

  const abs = resolve(STORAGE_DIR, clean);
  const roots = [BACKUP_DIR, DOWNLOAD_DIR].map((root) => resolve(root));
  if (!roots.some((root) => abs === root || abs.startsWith(root + sep))) return null;

  try {
    return statSync(abs).isFile() ? abs : null;
  } catch {
    return null;
  }
}

/* ------------------------------------------------------------------ */
/* Jobs                                                                */
/* ------------------------------------------------------------------ */

export type JobKind = "upload" | "download" | "backup-device" | "backup-apps";

export type Job = {
  id: string;
  kind: JobKind;
  serial: string;
  title: string;
  state: "running" | "done" | "error";
  message: string;
  log: string[];
  startedAt: number;
  finishedAt?: number;
  artifacts: Artifact[];
};

type TaskResult = { message: string; artifacts?: Artifact[] };
type Task = (log: (line: string) => void) => Promise<TaskResult>;

const jobs = new Map<string, Job>();

export function getJob(id: string): Job | undefined {
  return jobs.get(id);
}

function pruneJobs(): void {
  const cutoff = Date.now() - 2 * 60 * 60_000;
  for (const [id, job] of jobs) {
    if (job.finishedAt && job.finishedAt < cutoff) jobs.delete(id);
  }
  if (jobs.size > 50) {
    const oldest = [...jobs.values()].sort((a, b) => a.startedAt - b.startedAt);
    for (const job of oldest.slice(0, jobs.size - 50)) jobs.delete(job.id);
  }
}

function startJob(kind: JobKind, serial: string, title: string, task: Task): Job {
  const job: Job = {
    id: crypto.randomUUID(),
    kind,
    serial,
    title,
    state: "running",
    message: "Working…",
    log: [],
    startedAt: Date.now(),
    artifacts: [],
  };
  jobs.set(job.id, job);

  void (async () => {
    try {
      const result = await task((line) => {
        job.log.push(line);
        if (job.log.length > 100) job.log.shift();
      });
      job.artifacts = result.artifacts ?? [];
      job.message = result.message;
      job.state = "done";
    } catch (error) {
      job.message = error instanceof Error ? error.message : String(error);
      job.state = "error";
    } finally {
      job.finishedAt = Date.now();
      pruneJobs();
    }
  })();

  return job;
}

/* ------------------------------------------------------------------ */
/* Upload                                                              */
/* ------------------------------------------------------------------ */

/** `relPath` carries the folder structure of a picked folder: "Shows/S01E01.mp4". */
export type UploadInput = { relPath: string; data: Blob };

export function startUpload(serial: string, remoteDir: string, files: UploadInput[]): Job {
  const dir = remoteDir.replace(/\/+$/, "") || "/sdcard";

  return startJob("upload", serial, `Upload ${files.length} file(s) to ${dir}`, async (log) => {
    if (files.length === 0) throw new Error("No files were received.");

    const batch = join(TMP_DIR, `${Date.now()}-${crypto.randomUUID().slice(0, 8)}`);
    mkdirSync(batch, { recursive: true });

    try {
      const made = await adb(["-s", serial, "shell", "mkdir", "-p", shellQuote(dir)], 60_000);
      if (!made.ok) log(`Could not create ${dir}: ${made.stderr || made.stdout || "adb error"}`);

      let pushed = 0;
      let bytes = 0;
      let lastDir = dir;
      const failures: string[] = [];

      for (const [index, item] of files.entries()) {
        const rel = item.relPath.replace(/^\/+/, "");
        if (!rel) throw new Error(`File ${index + 1} has no usable name.`);

        const local = join(batch, rel);
        mkdirSync(dirname(local), { recursive: true });
        await Bun.write(local, item.data);

        const remote = `${dir}/${rel}`;
        const parent = remote.slice(0, remote.lastIndexOf("/")) || "/";
        if (parent !== lastDir) {
          // Recreate the picked folder structure on the device.
          const nested = await adb(["-s", serial, "shell", "mkdir", "-p", shellQuote(parent)], 60_000);
          if (!nested.ok) {
            // One unwritable sub-folder must not abandon the rest of the batch.
            const reason = nested.stderr || nested.stdout || "adb error";
            log(`(${index + 1}/${files.length}) skipped ${rel}: could not create ${parent}: ${reason}`);
            failures.push(`${rel} (could not create ${parent}: ${reason})`);
            continue;
          }
          lastDir = parent;
        }

        log(`(${index + 1}/${files.length}) pushing ${rel} (${formatSize(item.data.size)})`);
        const result = await adb(["-s", serial, "push", local, remote], PUSH_TIMEOUT_MS);
        if (!result.ok) {
          const reason = result.stderr || result.stdout || "adb error";
          log(`(${index + 1}/${files.length}) failed ${rel}: ${reason}`);
          failures.push(`${rel} (${reason})`);
          continue;
        }
        pushed += 1;
        bytes += item.data.size;
      }

      if (pushed === 0) {
        throw new Error(`No files were uploaded. ${failures[0] ?? "adb rejected every push."}`);
      }
      if (failures.length > 0) {
        return {
          message: `Uploaded ${pushed} of ${files.length} file(s), ${formatSize(bytes)}, to ${dir}. ${failures.length} failed — first: ${failures[0]}`,
        };
      }

      return { message: `Uploaded ${pushed} file(s), ${formatSize(bytes)}, to ${dir}.` };
    } finally {
      await rm(batch, { recursive: true, force: true }).catch(() => {});
    }
  });
}

/* ------------------------------------------------------------------ */
/* Download                                                            */
/* ------------------------------------------------------------------ */

export function startDownload(serial: string, remotePaths: string[]): Job {
  const paths = [...new Set(remotePaths.map((entry) => entry.trim()).filter(Boolean))];
  const title = paths.length === 1 ? `Download ${paths[0]}` : `Download ${paths.length} paths`;

  return startJob("download", serial, title, async (log) => {
    if (paths.length === 0) throw new Error("No device paths were given.");

    const target = join(DOWNLOAD_DIR, `${stamp()}-${crypto.randomUUID().slice(0, 4)}`);
    mkdirSync(target, { recursive: true });

    const failures: string[] = [];

    for (const [index, remotePath] of paths.entries()) {
      // With several paths each one gets its own folder so same-named files
      // from different device folders do not overwrite each other.
      const leaf = slug(basename(remotePath.replace(/\/+$/, "")));
      const dest =
        paths.length === 1
          ? target
          : join(target, `${String(index + 1).padStart(2, "0")}-${leaf}`);
      mkdirSync(dest, { recursive: true });

      log(`(${index + 1}/${paths.length}) pulling ${remotePath}`);
      const result = await adb(["-s", serial, "pull", remotePath, dest], PULL_TIMEOUT_MS);
      if (!result.ok) {
        // Keep pulling the remaining paths; report the misses at the end.
        const reason = result.stderr || result.stdout || "adb pull failed";
        log(`${remotePath}: ${reason}`);
        failures.push(`${remotePath} (${reason})`);
        continue;
      }
      if (result.stdout) log(result.stdout.trim());
    }

    const artifacts = walk(target)
      .map((abs) => artifactFor(abs))
      .filter((artifact): artifact is Artifact => artifact !== null);

    if (artifacts.length === 0) {
      throw new Error(
        failures.length > 0
          ? `Nothing was downloaded. ${failures[0]}`
          : "The device returned no files for that path. Check that the path exists on the device.",
      );
    }

    const total = artifacts.reduce((sum, artifact) => sum + artifact.size, 0);
    log(`Saved ${artifacts.length} file(s), ${formatSize(total)}`);

    const missed = failures.length > 0 ? ` ${failures.length} path(s) failed — first: ${failures[0]}` : "";
    return {
      message: `Downloaded ${artifacts.length} file(s) from ${paths.length} path${paths.length === 1 ? "" : "s"} into ${relative(STORAGE_DIR, target)}.${missed}`,
      artifacts,
    };
  });
}

/* ------------------------------------------------------------------ */
/* Backups                                                             */
/* ------------------------------------------------------------------ */

export function startDeviceBackup(serial: string): Job {
  return startJob("backup-device", serial, "Device backup", async (log) => {
    const dir = join(BACKUP_DIR, "device");
    mkdirSync(dir, { recursive: true });

    const name = `device-${slug(serial)}-${stamp()}.ab`;
    const file = join(dir, name);

    log("Running adb backup -apk -shared -all.");
    log("Approve the backup on the device screen if it asks.");
    const result = await adb(["-s", serial, "backup", "-apk", "-shared", "-all", "-f", file], BACKUP_TIMEOUT_MS);

    let size = 0;
    try {
      size = statSync(file).size;
    } catch {
      /* adb may never create the file */
    }

    if (size === 0) {
      await rm(file, { force: true }).catch(() => {});
      const detail = result.stderr || result.stdout;
      throw new Error(
        `adb backup produced no data${detail ? `: ${detail}` : ""}. On Android 12+ adb backup is deprecated and often ignored; use an app backup or download folders from the device instead.`,
      );
    }

    log(`Wrote ${name} (${formatSize(size)})`);
    return {
      message: `Device backup saved as ${name}.`,
      artifacts: [artifactFor(file)].filter((artifact): artifact is Artifact => artifact !== null),
    };
  });
}

export function startAppBackup(serial: string, packages: string[] = []): Job {
  return startJob("backup-apps", serial, "App backup", async (log) => {
    let list = packages.map((entry) => entry.trim()).filter(Boolean);

    if (list.length === 0) {
      log("Listing third-party packages…");
      const listed = await adb(["-s", serial, "shell", "pm", "list", "packages", "-3"], 60_000);
      if (!listed.ok) throw new Error(listed.stderr || listed.stdout || "Could not list packages.");

      list = listed.stdout
        .split(/\r?\n/)
        .map((line) => line.replace(/^package:/, "").trim())
        .filter((entry) => isPackageName(entry));
      if (list.length === 0) throw new Error("The device reported no third-party packages.");
      log(`Found ${list.length} package(s).`);
    }

    const invalid = list.find((entry) => !isPackageName(entry));
    if (invalid) throw new Error(`"${invalid}" is not a valid package name.`);

    if (list.length > MAX_APPS) {
      log(`Backing up the first ${MAX_APPS} of ${list.length} packages.`);
      list = list.slice(0, MAX_APPS);
    }

    const root = join(BACKUP_DIR, "apps", `${stamp()}-${crypto.randomUUID().slice(0, 4)}`);
    const artifacts: Artifact[] = [];

    for (const [index, pkg] of list.entries()) {
      log(`(${index + 1}/${list.length}) ${pkg}`);

      const paths = await adb(["-s", serial, "shell", "pm", "path", pkg], 60_000);
      if (!paths.ok) {
        log(`  skipped: ${paths.stderr || paths.stdout || "pm path failed"}`);
        continue;
      }

      const apks = paths.stdout
        .split(/\r?\n/)
        .map((line) => line.replace(/^package:/, "").trim())
        .filter((entry) => entry.startsWith("/"));
      if (apks.length === 0) {
        log("  skipped: no APK path reported");
        continue;
      }

      const dir = join(root, pkg);
      mkdirSync(dir, { recursive: true });

      for (const apk of apks) {
        const local = join(dir, basename(apk));
        const pulled = await adb(["-s", serial, "pull", apk, local], PULL_TIMEOUT_MS);
        if (!pulled.ok) {
          log(`  APK failed: ${pulled.stderr || pulled.stdout || "adb pull failed"}`);
          continue;
        }
        const artifact = artifactFor(local);
        if (artifact) artifacts.push(artifact);
      }
    }

    if (artifacts.length === 0) throw new Error("No APKs were backed up.");

    return {
      message: `Backed up ${artifacts.length} APK file(s) from ${list.length} package(s).`,
      artifacts,
    };
  });
}
