import { existsSync } from "node:fs";
import { homedir } from "node:os";
import { join } from "node:path";

const isWin = process.platform === "win32";
const ADB_EXE = isWin ? "adb.exe" : "adb";

let cachedPath: string | null | undefined;

function candidatePaths(): Array<string | null | undefined> {
  const home = homedir();
  return [
    process.env.ADB_PATH,
    process.env.ANDROID_HOME ? join(process.env.ANDROID_HOME, "platform-tools", ADB_EXE) : null,
    process.env.ANDROID_SDK_ROOT ? join(process.env.ANDROID_SDK_ROOT, "platform-tools", ADB_EXE) : null,
    process.env.LOCALAPPDATA ? join(process.env.LOCALAPPDATA, "Android", "Sdk", "platform-tools", ADB_EXE) : null,
    join(home, "Library", "Android", "sdk", "platform-tools", ADB_EXE),
    join(home, "Android", "Sdk", "platform-tools", ADB_EXE),
    "/usr/local/bin/adb",
    "/opt/homebrew/bin/adb",
    "/usr/bin/adb",
    "C:\\Android\\platform-tools\\adb.exe",
    "C:\\platform-tools\\adb.exe",
    "/c/Android/platform-tools/adb.exe",
  ];
}

/** Locate an adb binary: ADB_PATH, PATH, then the usual SDK locations. */
export function findAdb(): string | null {
  if (cachedPath !== undefined) return cachedPath;
  const onPath = Bun.which("adb");
  if (onPath) {
    cachedPath = onPath;
    return cachedPath;
  }
  for (const candidate of candidatePaths()) {
    if (candidate && existsSync(candidate)) {
      cachedPath = candidate;
      return candidate;
    }
  }
  cachedPath = null;
  return cachedPath;
}

export type AdbResult = {
  ok: boolean;
  code: number;
  stdout: string;
  stderr: string;
  timedOut: boolean;
  missing: boolean;
};

export async function adb(args: string[], timeoutMs = 15_000): Promise<AdbResult> {
  const bin = findAdb();
  if (!bin) {
    return {
      ok: false,
      code: -1,
      stdout: "",
      stderr: "adb was not found on this computer.",
      timedOut: false,
      missing: true,
    };
  }

  const proc = Bun.spawn([bin, ...args], {
    stdin: "ignore",
    stdout: "pipe",
    stderr: "pipe",
    windowsHide: true,
  });

  let timedOut = false;
  const timer = setTimeout(() => {
    timedOut = true;
    try {
      proc.kill();
    } catch {
      /* already gone */
    }
  }, timeoutMs);

  const [stdout, stderr] = await Promise.all([
    new Response(proc.stdout).text(),
    new Response(proc.stderr).text(),
  ]);
  const code = await proc.exited;
  clearTimeout(timer);

  return {
    ok: code === 0 && !timedOut,
    code,
    stdout: stdout.trim(),
    stderr: stderr.trim(),
    timedOut,
    missing: false,
  };
}

export type AdbDevice = {
  serial: string;
  state: string;
  host?: string;
  port?: number;
  model?: string;
  product?: string;
  device?: string;
  transportId?: string;
};

export function parseAdbDevices(stdout: string): AdbDevice[] {
  const devices: AdbDevice[] = [];
  for (const raw of stdout.split(/\r?\n/)) {
    const line = raw.trim();
    if (!line) continue;
    if (/^List of devices/i.test(line)) continue;
    if (line.startsWith("*")) continue;

    const parts = line.split(/\s+/);
    if (parts.length < 2) continue;
    const [serial, state] = parts;
    const record: AdbDevice = { serial, state };

    if (/^\d{1,3}(?:\.\d{1,3}){3}:\d+$/.test(serial)) {
      const [host, port] = serial.split(":");
      record.host = host;
      record.port = Number(port);
    }

    for (const token of parts.slice(2)) {
      const idx = token.indexOf(":");
      if (idx <= 0) continue;
      const key = token.slice(0, idx);
      const value = token.slice(idx + 1);
      if (!value) continue;
      if (key === "model") record.model = value;
      else if (key === "product") record.product = value;
      else if (key === "device") record.device = value;
      else if (key === "transport_id") record.transportId = value;
    }

    devices.push(record);
  }
  return devices;
}

const PROP_KEYS = [
  "ro.product.model",
  "ro.product.manufacturer",
  "ro.product.brand",
  "ro.product.device",
  "ro.build.version.release",
  "ro.build.version.name",
  "ro.build.version.incremental",
  "ro.build.display.id",
  "ro.serialno",
] as const;

export type DeviceProps = Partial<Record<(typeof PROP_KEYS)[number], string>>;

export async function getDeviceProps(serial: string, timeoutMs = 8_000): Promise<DeviceProps | null> {
  const result = await adb(["-s", serial, "shell", "getprop"], timeoutMs);
  if (!result.ok) return null;

  const props: Record<string, string> = {};
  for (const line of result.stdout.split(/\r?\n/)) {
    // Windows adb emits \r\r\n, so trim any leftover carriage return.
    const match = line.trimEnd().match(/^\[(.+?)\]: \[(.*)\]$/);
    if (match) props[match[1]] = match[2];
  }

  const picked: DeviceProps = {};
  for (const key of PROP_KEYS) {
    if (props[key]) picked[key] = props[key];
  }
  return picked;
}

/** adb addresses network devices as "host:port". */
export function serialFor(host: string, port = 5555): string {
  return `${host}:${port}`;
}

export type PairResult = {
  ok: boolean;
  paired: boolean;
  message: string;
  output: string;
};

/**
 * Android 11+ wireless debugging pairs before it connects: `adb pair host:port code`
 * on the port shown in the "Pair device with pairing code" dialog, then `adb connect`
 * on the separate debugging port. `pair` needs platform-tools 30.0.0 or newer.
 */
export async function pairDevice(target: string, code: string, timeoutMs = 60_000): Promise<PairResult> {
  const result = await adb(["pair", target, code], timeoutMs);
  const output = [result.stdout, result.stderr].filter(Boolean).join("\n").trim();

  if (result.missing) {
    return { ok: false, paired: false, output, message: result.stderr || "adb was not found on this computer." };
  }
  if (result.timedOut) {
    return {
      ok: false,
      paired: false,
      output,
      message: `Pairing with ${target} timed out. Keep the pairing dialog open on the device and use the port it shows.`,
    };
  }
  if (/successfully paired/i.test(output)) {
    return { ok: true, paired: true, output, message: `Paired with ${target}.` };
  }
  if (/wrong password|wrong code|invalid|incorrect/i.test(output)) {
    return {
      ok: false,
      paired: false,
      output,
      message:
        "The device rejected the pairing code. Reopen the \"Pair device with pairing code\" dialog and use the 6 digits it shows now — the code changes every time.",
    };
  }
  if (/unknown command|unrecognized|usage: adb pair/i.test(output)) {
    return {
      ok: false,
      paired: false,
      output,
      message: "This adb cannot pair. Update Android platform-tools to 30.0.0 or newer (see `adb version`).",
    };
  }
  // A closed or wrong port answers with "protocol fault (couldn't read status message)"
  // rather than a plain connection error, so both forms map to the same advice.
  if (/failed to connect|unable to connect|cannot connect|refused|no route|timed out|protocol fault/i.test(output)) {
    return {
      ok: false,
      paired: false,
      output,
      message: `Could not reach the pairing port on ${target}. Use the address and port from the "Pair device with pairing code" dialog — it is not the ADB debugging port.`,
    };
  }
  return {
    ok: false,
    paired: false,
    output,
    message: output ? `Pairing failed: ${output}` : "Pairing failed and adb gave no reason.",
  };
}

export type MdnsService = {
  name: string;
  service: string;
  host: string;
  port: number;
};

/**
 * ADB services the local adb server has found over mDNS. This is how Android 11+
 * wireless debugging (random port) and legacy `_adb._tcp` endpoints show up, so a
 * device can be found without scanning its subnet on port 5555.
 */
export async function mdnsAdbServices(timeoutMs = 6_000): Promise<MdnsService[]> {
  // `mdns check` nudges the adb server into running its mDNS resolver.
  await adb(["mdns", "check"], 4_000);
  const result = await adb(["mdns", "services"], timeoutMs);
  if (!result.ok) return [];

  const services: MdnsService[] = [];
  for (const raw of result.stdout.split(/\r?\n/)) {
    const line = raw.trim();
    if (!line || /^List of discovered mdns services/i.test(line)) continue;

    const parts = line.split(/\s+/);
    if (parts.length < 3) continue;

    const address = parts[parts.length - 1].match(/^(\d{1,3}(?:\.\d{1,3}){3}):(\d+)$/);
    if (!address) continue;

    services.push({
      name: parts[0],
      service: parts.slice(1, -1).join(" "),
      host: address[1],
      port: Number(address[2]),
    });
  }

  return services;
}
