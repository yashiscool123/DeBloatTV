import dgram from "node:dgram";
import net from "node:net";
import os from "node:os";

import { adb, mdnsAdbServices, parseAdbDevices, type MdnsService } from "./adb";

export type DeviceKind = "firetv" | "android" | "other";

export type FoundDevice = {
  host: string;
  port: number;
  name: string;
  kind: DeviceKind;
  adbOpen: boolean;
  adbState?: string;
  model?: string;
  manufacturer?: string;
  friendlyName?: string;
  mac?: string;
  openPorts: number[];
  sources: string[];
  location?: string;
  mdnsName?: string;
};

export type NetInfo = {
  iface: string;
  address: string;
  cidr: string;
  hostCount: number;
};

export type ScanResult = {
  subnet: string;
  totalHosts: number;
  devices: FoundDevice[];
  durationMs: number;
  arpEntries: number;
  notes: string[];
};

const ADB_PORT = 5555;
const EXTRA_PORTS = [8009, 55442, 9080];
const PROBE_TIMEOUT_MS = 800;
const PROBE_CONCURRENCY = 96;
const SSDP_WINDOW_MS = 2800;
const MAX_HOSTS = 1024;

/* ------------------------------------------------------------------ */
/* IPv4 helpers                                                        */
/* ------------------------------------------------------------------ */

function ipToInt(ip: string): number {
  return ip.split(".").reduce((acc, octet) => ((acc << 8) + (Number(octet) & 255)) >>> 0, 0) >>> 0;
}

function intToIp(value: number): string {
  return [24, 16, 8, 0].map((shift) => (value >>> shift) & 255).join(".");
}

function maskToPrefix(mask?: string): number | null {
  if (!mask) return null;
  const parts = mask.split(".").map(Number);
  if (parts.length !== 4 || parts.some((p) => Number.isNaN(p) || p < 0 || p > 255)) return null;
  let bits = 0;
  for (const part of parts) bits += (part.toString(2).match(/1/g) ?? []).length;
  return bits;
}

function prefixToMask(prefix: number): number {
  return prefix === 0 ? 0 : (0xffffffff << (32 - prefix)) >>> 0;
}

const VIRTUAL_IFACE =
  /(vEthernet|VirtualBox|VMware|Hyper-V|WSL|Loopback|Tailscale|ZeroTier|VPN|TAP|TUN|Docker|Wintun|WireGuard)/i;

export function localNetworks(): NetInfo[] {
  const networks: NetInfo[] = [];
  const seen = new Set<string>();

  for (const [name, addresses] of Object.entries(os.networkInterfaces())) {
    for (const address of addresses ?? []) {
      if (address.family !== "IPv4" || address.internal) continue;
      if (VIRTUAL_IFACE.test(name)) continue;
      if (address.address.startsWith("169.254.")) continue;

      const prefix = maskToPrefix(address.netmask);
      if (prefix === null) continue;

      // Never sweep wider than a /24 even if the adapter has a bigger subnet.
      const effectivePrefix = Math.max(prefix, 24);
      const mask = prefixToMask(effectivePrefix);
      const network = (ipToInt(address.address) & mask) >>> 0;
      const cidr = `${intToIp(network)}/${effectivePrefix}`;
      if (seen.has(cidr)) continue;
      seen.add(cidr);

      networks.push({
        iface: name,
        address: address.address,
        cidr,
        hostCount: Math.min(MAX_HOSTS, Math.max(1, 2 ** (32 - effectivePrefix) - 2)),
      });
    }
  }

  return networks;
}

function localAddresses(): Set<string> {
  const set = new Set<string>();
  for (const addresses of Object.values(os.networkInterfaces())) {
    for (const address of addresses ?? []) {
      if (address.family === "IPv4") set.add(address.address);
    }
  }
  return set;
}

export function hostsInCidr(input: string): string[] {
  const trimmed = input.trim();
  const [addrPart, maskPart] = trimmed.split("/");
  if (!/^\d{1,3}(?:\.\d{1,3}){3}$/.test(addrPart ?? "")) {
    throw new Error(`"${input}" is not a valid IPv4 subnet. Try something like 192.168.1.0/24.`);
  }

  let prefix = 24;
  if (maskPart) {
    if (maskPart.includes(".")) {
      const derived = maskToPrefix(maskPart);
      if (derived === null) throw new Error(`"${maskPart}" is not a valid subnet mask.`);
      prefix = derived;
    } else {
      prefix = Number(maskPart);
      if (!Number.isInteger(prefix) || prefix < 16 || prefix > 32) {
        throw new Error("Subnet size must be between /16 and /32.");
      }
    }
  }

  const mask = prefixToMask(prefix);
  const base = (ipToInt(addrPart) & mask) >>> 0;
  const count = prefix >= 31 ? 1 : 2 ** (32 - prefix) - 2;
  if (count > MAX_HOSTS) throw new Error(`That range has ${count} hosts. Scan at most ${MAX_HOSTS} at a time.`);

  const hosts: string[] = [];
  for (let i = 1; i <= count; i++) hosts.push(intToIp((base + i) >>> 0));
  return hosts;
}

/* ------------------------------------------------------------------ */
/* SSDP / DIAL discovery                                               */
/* ------------------------------------------------------------------ */

const SSDP_ADDRESS = "239.255.255.250";
const SSDP_PORT = 1900;

const DIAL_TARGETS = [
  "urn:dial-multiscreen-org:service:dial:1",
  "urn:schemas-upnp-org:device:MediaRenderer:1",
];

function mSearchPayload(searchTarget: string): Buffer {
  return Buffer.from(
    [
      "M-SEARCH * HTTP/1.1",
      `HOST: ${SSDP_ADDRESS}:${SSDP_PORT}`,
      'MAN: "ssdp:discover"',
      "MX: 2",
      `ST: ${searchTarget}`,
      "USER-AGENT: DeBloatTV/0.1 UPnP/1.1",
      "",
      "",
    ].join("\r\n"),
    "utf8",
  );
}

type SsdpHit = { host: string; location?: string; server?: string; usn?: string; target?: string };

function parseHeaders(text: string): Record<string, string> {
  const headers: Record<string, string> = {};
  for (const line of text.split(/\r?\n/).slice(1)) {
    const idx = line.indexOf(":");
    if (idx <= 0) continue;
    headers[line.slice(0, idx).trim().toLowerCase()] = line.slice(idx + 1).trim();
  }
  return headers;
}

function ssdpDiscover(windowMs = SSDP_WINDOW_MS): Promise<Map<string, SsdpHit>> {
  return new Promise((resolve) => {
    const hits = new Map<string, SsdpHit>();
    const socket = dgram.createSocket({ type: "udp4", reuseAddr: true });
    let closed = false;

    const finish = () => {
      if (closed) return;
      closed = true;
      try {
        socket.close();
      } catch {
        /* ignore */
      }
      resolve(hits);
    };

    socket.on("message", (message, remote) => {
      const headers = parseHeaders(message.toString("utf8"));
      if (!headers["location"] && !headers["usn"]) return;

      const existing = hits.get(remote.address);
      const hit: SsdpHit = existing ?? { host: remote.address };
      hit.location = hit.location ?? headers["location"];
      hit.server = hit.server ?? headers["server"];
      hit.usn = hit.usn ?? headers["usn"];
      hit.target = hit.target ?? headers["st"];
      hits.set(remote.address, hit);
    });

    socket.on("error", finish);
    socket.bind(() => {
      try {
        socket.setBroadcast(true);
        socket.setMulticastTTL(4);
      } catch {
        /* not fatal */
      }

      const interfaces = localNetworks().map((n) => n.address);
      const sendAll = () => {
        for (const iface of interfaces.length ? interfaces : [undefined]) {
          try {
            if (iface) socket.setMulticastInterface(iface);
          } catch {
            /* some adapters reject this */
          }
          for (const target of DIAL_TARGETS) {
            socket.send(mSearchPayload(target), SSDP_PORT, SSDP_ADDRESS, () => {});
          }
        }
      };

      sendAll();
      setTimeout(sendAll, 500);
      setTimeout(sendAll, 1400);
    });

    setTimeout(finish, windowMs);
  });
}

function xmlTag(xml: string, tag: string): string | undefined {
  const match = xml.match(new RegExp(`<${tag}[^>]*>([\\s\\S]*?)</${tag}>`, "i"));
  if (!match) return undefined;
  return match[1]
    .replace(/<!\[CDATA\[|\]\]>/g, "")
    .replace(/&lt;/g, "<")
    .replace(/&gt;/g, ">")
    .replace(/&quot;/g, '"')
    .replace(/&#39;/g, "'")
    .replace(/&amp;/g, "&")
    .trim();
}

async function fetchDeviceDescription(location?: string) {
  if (!location || !/^https?:\/\//i.test(location)) return {};
  try {
    const response = await fetch(location, { signal: AbortSignal.timeout(1800) });
    if (!response.ok) return {};
    const xml = await response.text();
    return {
      friendlyName: xmlTag(xml, "friendlyName"),
      modelName: xmlTag(xml, "modelName"),
      manufacturer: xmlTag(xml, "manufacturer"),
    };
  } catch {
    return {};
  }
}

/* ------------------------------------------------------------------ */
/* Port probe + ARP table                                              */
/* ------------------------------------------------------------------ */

function probePort(host: string, port: number, timeoutMs: number): Promise<boolean> {
  return new Promise((resolve) => {
    const socket = new net.Socket();
    let settled = false;
    const done = (result: boolean) => {
      if (settled) return;
      settled = true;
      socket.destroy();
      resolve(result);
    };
    socket.setTimeout(timeoutMs);
    socket.once("connect", () => done(true));
    socket.once("timeout", () => done(false));
    socket.once("error", () => done(false));
    socket.connect(port, host);
  });
}

async function sweep(hosts: string[], onTick: (probed: number) => void): Promise<string[]> {
  const open: string[] = [];
  let cursor = 0;
  let probed = 0;

  const worker = async () => {
    while (true) {
      const index = cursor++;
      if (index >= hosts.length) return;
      const isOpen = await probePort(hosts[index], ADB_PORT, PROBE_TIMEOUT_MS);
      if (isOpen) open.push(hosts[index]);
      probed += 1;
      onTick(probed);
    }
  };

  await Promise.all(Array.from({ length: Math.min(PROBE_CONCURRENCY, hosts.length) }, worker));
  return open;
}

async function arpTable(): Promise<Map<string, string>> {
  const table = new Map<string, string>();
  try {
    const command = process.platform === "win32" ? "arp.exe" : "arp";
    const proc = Bun.spawn([command, "-a"], { stdout: "pipe", stderr: "pipe", stdin: "ignore" });
    const output = await new Response(proc.stdout).text();
    await proc.exited;

    for (const line of output.split(/\r?\n/)) {
      const match = line.match(
        /(\d{1,3}(?:\.\d{1,3}){3})\s+([0-9a-f]{2}(?:[-:][0-9a-f]{2}){5})/i,
      );
      if (!match) continue;
      const ip = match[1];
      const mac = match[2].replace(/-/g, ":").toUpperCase();
      if (mac === "FF:FF:FF:FF:FF:FF" || mac === "00:00:00:00:00:00") continue;
      if (!table.has(ip)) table.set(ip, mac);
    }
  } catch {
    /* ARP is a nice-to-have */
  }
  return table;
}

/* ------------------------------------------------------------------ */
/* Classification                                                      */
/* ------------------------------------------------------------------ */

const FIRE_TV_PATTERN = /amazon|fire\s?tv|firetv|fire\s?stick|\bAFT[A-Z0-9]{1,4}\b/i;

function classify(device: FoundDevice, adbModel?: string): DeviceKind {
  const haystack = [device.friendlyName, device.model, device.manufacturer, adbModel, device.name]
    .filter(Boolean)
    .join(" ");
  if (FIRE_TV_PATTERN.test(haystack)) return "firetv";
  return device.adbOpen ? "android" : "other";
}

function sortDevices(devices: FoundDevice[]): FoundDevice[] {
  const rank = (device: FoundDevice) => (device.kind === "firetv" ? 0 : device.adbOpen ? 1 : 2);
  return devices.sort((a, b) => {
    const byRank = rank(a) - rank(b);
    if (byRank !== 0) return byRank;
    return ipToInt(a.host) - ipToInt(b.host);
  });
}

/* ------------------------------------------------------------------ */
/* Scan orchestration                                                  */
/* ------------------------------------------------------------------ */

export type ScanOptions = {
  subnet?: string;
  onProgress?: (progress: { probed: number; total: number }) => void;
};

export async function runScan(options: ScanOptions = {}): Promise<ScanResult> {
  const startedAt = Date.now();
  const notes: string[] = [];

  const networks = localNetworks();
  const subnet = options.subnet?.trim() || networks[0]?.cidr;
  if (!subnet) {
    throw new Error("No usable network adapter found. Enter your subnet manually, e.g. 192.168.1.0/24.");
  }

  const hosts = hostsInCidr(subnet).filter((host) => !localAddresses().has(host));
  if (hosts.length === 0) {
    throw new Error(`No hosts to scan in ${subnet}. Use CIDR form, e.g. 192.168.1.0/24.`);
  }

  options.onProgress?.({ probed: 0, total: hosts.length });

  const ssdpTask = ssdpDiscover();
  const adbTask = adb(["devices", "-l"], 12_000).catch(() => null);
  // adb's own mDNS resolver finds wireless-debugging endpoints on any port.
  const mdnsTask = mdnsAdbServices().catch(() => [] as MdnsService[]);

  const openHosts = await sweep(hosts, (probed) => options.onProgress?.({ probed, total: hosts.length }));
  const [ssdpHits, adbResult, arp, mdnsServices] = await Promise.all([
    ssdpTask,
    adbTask,
    arpTable(),
    mdnsTask,
  ]);

  const byHost = new Map<string, FoundDevice>();

  const ensure = (host: string): FoundDevice => {
    const existing = byHost.get(host);
    if (existing) return existing;
    const created: FoundDevice = {
      host,
      port: ADB_PORT,
      name: host,
      kind: "other",
      adbOpen: false,
      openPorts: [],
      sources: [],
    };
    byHost.set(host, created);
    return created;
  };

  const addSource = (device: FoundDevice, source: string) => {
    if (!device.sources.includes(source)) device.sources.push(source);
  };

  // SSDP / DIAL responses: Fire TV advertises its friendly name and model here.
  const descriptions = await Promise.all(
    [...ssdpHits.values()].map(async (hit) => ({ hit, description: await fetchDeviceDescription(hit.location) })),
  );

  for (const { hit, description } of descriptions) {
    const device = ensure(hit.host);
    addSource(device, "ssdp");
    if (hit.location) device.location = hit.location;
    if (description.friendlyName) device.friendlyName = description.friendlyName;
    if (description.modelName) device.model = description.modelName;
    if (description.manufacturer) device.manufacturer = description.manufacturer;
    if (hit.server && /amazon|fire/i.test(hit.server)) addSource(device, "ssdp-amazon");
  }

  // Extra ports help identify a device when its ADB session is not authorized yet.
  const extraPorts = new Map<string, number[]>();
  const withExtras = new Set([...openHosts, ...[...ssdpHits.keys()]]);
  await Promise.all(
    [...withExtras].map(async (host) => {
      const checks = await Promise.all(
        EXTRA_PORTS.map(async (port) => [port, await probePort(host, port, 700)] as const),
      );
      extraPorts.set(
        host,
        checks.filter(([, open]) => open).map(([port]) => port),
      );
    }),
  );

  for (const host of openHosts) {
    const device = ensure(host);
    device.adbOpen = true;
    device.port = ADB_PORT;
    device.openPorts = [ADB_PORT, ...(extraPorts.get(host) ?? [])];
    addSource(device, "adb-port");
  }

  // Wireless debugging endpoints advertised over mDNS, possibly on a random port
  // and possibly outside the scanned subnet. Pairing ports cannot be connected to.
  const local = localAddresses();
  for (const service of mdnsServices) {
    if (/pairing/i.test(service.service)) continue;
    if (local.has(service.host)) continue;

    const device = ensure(service.host);
    device.mdnsName = service.name;
    addSource(device, "mdns");

    // A port found by the 5555 sweep wins: mDNS ports change whenever wireless
    // debugging restarts, while 5555 is stable.
    if (device.adbOpen) continue;

    const open = await probePort(service.host, service.port, PROBE_TIMEOUT_MS);
    if (!open) continue;
    device.adbOpen = true;
    device.port = service.port;
    device.openPorts = [service.port, ...(extraPorts.get(service.host) ?? [])];
  }

  // Devices that adb already knows about, even outside the scanned /24.
  const knownDevices = adbResult?.ok ? parseAdbDevices(adbResult.stdout) : [];
  for (const known of knownDevices) {
    if (!known.host) continue;
    const device = ensure(known.host);
    device.adbState = known.state;
    if (known.port) device.port = known.port;
    addSource(device, "adb-connected");
    if (known.model) device.model = device.model ?? known.model;
  }

  if (!adbResult || adbResult.missing) {
    notes.push("adb was not found, so devices could only be discovered, not identified over ADB.");
  } else if (adbResult.ok && knownDevices.length === 0) {
    notes.push("No devices were connected to adb before this scan.");
  }

  const adbModelByHost = new Map(knownDevices.filter((d) => d.host && d.model).map((d) => [d.host as string, d.model as string]));

  const devices = [...byHost.values()].map((device) => {
    const mac = arp.get(device.host);
    if (mac) device.mac = mac;
    device.kind = classify(device, adbModelByHost.get(device.host));
    device.name = device.friendlyName || device.model || device.host;
    return device;
  });

  const pendingAuth = devices.filter((device) => device.adbState === "unauthorized").length;
  if (pendingAuth > 0) {
    notes.push(
      `${pendingAuth} device${pendingAuth === 1 ? " is" : "s are"} reachable over ADB but not authorized yet. Select one and press Connect (or use Connect all ADB devices), then accept the “Allow USB debugging?” prompt on the device.`,
    );
  }

  const fireCount = devices.filter((d) => d.kind === "firetv").length;
  if (devices.length === 0) {
    notes.push(
      `No devices responded on ${subnet}. Enable ADB debugging on the device (Android: Developer options → Wireless debugging; Fire TV: Settings → My Fire TV → Developer Options → ADB Debugging) and check that it is on the same Wi-Fi/VLAN.`,
    );
  } else if (fireCount === 0) {
    notes.push("Found devices on the network but none looked like a Fire TV. Anything answering on an ADB port is listed as an ADB device.");
  }

  return {
    subnet,
    totalHosts: hosts.length,
    devices: sortDevices(devices),
    durationMs: Date.now() - startedAt,
    arpEntries: arp.size,
    notes,
  };
}
