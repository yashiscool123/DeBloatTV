import { adb } from "./adb";

export type UnlockGuide = { label: string; url: string };

export type UnlockInfo = {
  serial: string;
  model: string | null;
  device: string | null;
  androidVersion: string | null;
  verifiedBoot: string | null;
  flashLocked: string | null;
  deviceState: string | null;
  oemUnlockSupported: string | null;
  oemUnlockAllowed: string | null;
  verityMode: string | null;
  suBinary: string | null;
  rootShell: boolean;
  verdict: string;
  notes: string[];
  guides: UnlockGuide[];
};

/** Root/unlock guides that actually exist for the hardware; nothing invented per device. */
const TANK_UNLOCK: UnlockGuide = {
  label: "XDA: unlock, root and TWRP — Fire TV Stick 2nd gen (tank / AFTT)",
  url: "https://xdaforums.com/t/unlock-root-twrp-unbrick-fire-tv-stick-2nd-gen-tank.3907002/",
};
const TANK_LINEAGE: UnlockGuide = {
  label: "tank-convert: LineageOS 12/14.1 on the 2nd gen Fire TV Stick",
  url: "https://github.com/kerta1n/tank-convert",
};
const KARAT_UNLOCK: UnlockGuide = {
  label: "XDA: unlock, root and TWRP — Fire TV Stick 4K 2nd gen (karat / mantra)",
  url: "https://xdaforums.com/t/unlock-root-twrp-unbrick-fire-tv-stick-4k-2nd-gen-series-karat-mantra.4798951/",
};
const KARAT_TEMP_ROOT: UnlockGuide = {
  label: "XDA: temporary root — Fire TV Stick 4K Max 2nd gen (karat)",
  url: "https://xdaforums.com/t/temp-root-firetv-stick-4k-max-2nd-gen-karat.4798627/",
};
const KARAT_GUIDE: UnlockGuide = {
  label: "XDA: root guide and ROM notes — AFTKRT / karat",
  url: "https://xdaforums.com/t/root-guide-aftkrt-karat-fire-tv-stick-4k-max-2nd-gen.4803320/",
};
const SEARCH_GUIDE: UnlockGuide = {
  label: "XDA search: Fire TV bootloader unlock and root",
  url: "https://xdaforums.com/search/?q=fire+tv+bootloader+unlock",
};

/** Parses {@code [key]: [value]} lines from `adb shell getprop`. */
export function parseGetprop(stdout: string): Record<string, string> {
  const props: Record<string, string> = {};
  for (const raw of stdout.split(/\r?\n/)) {
    const match = raw.trim().match(/^\[(.+?)\]: \[(.*)\]$/);
    if (match) props[match[1]] = match[2].trim();
  }
  return props;
}

const pick = (props: Record<string, string>, key: string): string | null => {
  const value = props[key]?.trim();
  return value ? value : null;
};

/** The guides for a model/codename; unknown hardware gets a search, never a guessed procedure. */
export function guidesFor(model: string | null, device: string | null): UnlockGuide[] {
  const name = (model ?? "").toUpperCase();
  const codename = (device ?? "").toLowerCase();

  if (name === "AFTT" || codename === "tank") return [TANK_UNLOCK, TANK_LINEAGE];

  if (
    ["AFTKRT", "AFTKM", "AFTMA08C15"].includes(name) ||
    codename === "karat" ||
    codename.startsWith("mantra")
  ) {
    return [KARAT_UNLOCK, KARAT_TEMP_ROOT, KARAT_GUIDE];
  }

  return [SEARCH_GUIDE];
}

export function notesFor(model: string | null, device: string | null): string[] {
  const name = (model ?? "").toUpperCase();
  const codename = (device ?? "").toLowerCase();

  if (name === "AFTT" || codename === "tank") {
    return [
      "The tank unlock is a MediaTek bootrom exploit: it needs the case opened, CLK shorted to GND, a Linux PC and a micro-USB cable.",
      "Units manufactured in December 2019 or later have bootrom download mode disabled and cannot be unlocked this way.",
    ];
  }

  if (
    ["AFTKRT", "AFTKM", "AFTMA08C15"].includes(name) ||
    codename === "karat" ||
    codename.startsWith("mantra")
  ) {
    return [
      "The 4K 2nd-gen unlock starts from a temporary kernel root (CVE-2026-43499), which is lost on reboot until the bootloader is unlocked.",
      "It is written for Fire OS 8 builds up to 8.1.8.5; a newer build may already be patched.",
    ];
  }

  return ["No verified unlock guide is mapped to this model — search for its exact codename before trying anything."];
}

function verdictFor(info: {
  verifiedBoot: string | null;
  flashLocked: string | null;
  deviceState: string | null;
  oemUnlockSupported: string | null;
  suBinary: string | null;
  rootShell: boolean;
}): string {
  if (
    info.verifiedBoot === "orange" ||
    info.flashLocked === "0" ||
    info.deviceState === "unlocked"
  ) {
    return "Bootloader reports unlocked: fastboot flashing and root-only tools are possible.";
  }
  if (info.oemUnlockSupported === "1") {
    return "OEM unlocking is advertised. Turn it on in Developer options, then unlock from a PC with fastboot.";
  }
  if (info.rootShell) {
    return "A root shell is working, so package and launcher changes can run without unlocking the bootloader.";
  }
  if (info.suBinary) {
    return "An su binary exists but refused a root shell, so root is not usable from adb here.";
  }
  return "Locked bootloader and no su. Unlocking needs a device-specific exploit from a PC; this tool only reports.";
}

/**
 * Reads the boot chain and root state of a connected device. Read-only: one `getprop`, one `ls` of
 * the usual su paths and one `su -c id` probe, each bounded. Nothing is written or rebooted.
 */
export async function readUnlock(serial: string): Promise<UnlockInfo> {
  const dump = await adb(["-s", serial, "shell", "getprop"], 12_000);
  if (!dump.ok) {
    throw new Error(
      dump.timedOut
        ? `Reading properties from ${serial} timed out.`
        : dump.stderr || "Could not read the device's properties.",
    );
  }

  const props = parseGetprop(dump.stdout);

  const suList = await adb(
    ["-s", serial, "shell", "ls /system/xbin/su /system/bin/su /sbin/su /su/bin/su 2>/dev/null"],
    8_000,
  );
  const suBinary =
    suList.stdout
      .split(/\r?\n/)
      .map((line) => line.trim())
      .find((line) => line.startsWith("/")) ?? null;

  const root = await adb(["-s", serial, "shell", "su -c id"], 6_000);
  const rootShell = /uid=0/.test(`${root.stdout}\n${root.stderr}`);

  const model = pick(props, "ro.product.model");
  const device = pick(props, "ro.product.device");

  const info = {
    serial,
    model,
    device,
    androidVersion: pick(props, "ro.build.version.release"),
    verifiedBoot: pick(props, "ro.boot.verifiedbootstate"),
    flashLocked: pick(props, "ro.boot.flash.locked"),
    deviceState: pick(props, "ro.boot.vbmeta.device_state"),
    oemUnlockSupported: pick(props, "ro.oem_unlock_supported"),
    oemUnlockAllowed: pick(props, "sys.oem_unlock_allowed"),
    verityMode: pick(props, "ro.boot.veritymode"),
    suBinary,
    rootShell,
    verdict: "",
    notes: [] as string[],
    guides: [] as UnlockGuide[],
  };

  return {
    ...info,
    verdict: verdictFor(info),
    notes: notesFor(model, device),
    guides: guidesFor(model, device),
  };
}
