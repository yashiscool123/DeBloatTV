# DeBloatTV

DeBloatTV is a small local web app that finds **ADB-enabled devices** on your network — Fire TV
sticks, Android TVs, phones and tablets with wireless debugging — lists what it found, and opens
ADB connections to **one or many** of them at once.

It runs entirely on your own computer: a [Bun](https://bun.sh) HTTP server on
`http://127.0.0.1:4747` and a static page in your browser. Nothing is uploaded anywhere.

The on-device part — the DeBloatTV Android app that does the actual cleaning — is documented
separately in **[android/README.md](android/README.md)**.

---

## Contents

- [What it does](#what-it-does)
- [Prerequisites](#prerequisites)
- [Quick start (one-click)](#quick-start-one-click)
- [Installing (deploy) and removing](#installing-deploy-and-removing)
- [Running manually](#running-manually)
- [Files, downloads and backups](#files-downloads-and-backups)
- [Configuration](#configuration)
- [How discovery and connecting work](#how-discovery-and-connecting-work)
- [HTTP API](#http-api)
- [Project structure](#project-structure)
- [Troubleshooting](#troubleshooting)
- [Roadmap](#roadmap)
- [Limitations](#limitations)
- [License](#license)

---

## What it does

| Feature | Details |
| --- | --- |
| Network scan | Sweeps the local subnet for open ADB ports (default `5555`), plus SSDP/DIAL discovery for Fire TV and Cast devices. |
| mDNS discovery | Asks the local `adb` server for `_adb-tls-connect._tcp` / `_adb._tcp` services, so Android 11+ **Wireless debugging** endpoints on random ports are found too. |
| Known devices | Devices already registered with `adb` (USB or network) are merged into the list. |
| Identification | Reads `getprop` for model, manufacturer, brand, Android/Fire OS version, build and serial. |
| Connect one | Per-device **Connect over ADB** button with authorization handling ("Allow USB debugging?"). |
| Connect many | **Connect all ADB devices** connects every discovered ADB endpoint concurrently and reports per-device results. |
| Sessions | A live **ADB connections** panel lists every session (network and USB) with a Disconnect button. |
| Upload | Pushes files from this computer to a folder on the device (`adb push`). |
| Download | Pulls a file or folder from the device into local storage and offers it as a browser download. |
| Device backup | Creates a full `adb backup` archive (`.ab`) of apps and shared storage. |
| App backup | Pulls installed APKs — every third-party app or the packages you name. |
| Saved files | Every download and backup is listed with size, path and a download link. |
| Diagnostics | Shows open ports, MAC address, discovery sources, `adb` state and actionable notes. |

---

## Prerequisites

### Required for running

| Requirement | Notes |
| --- | --- |
| **Windows 10/11** | The `scripts\DeBloatTV.bat` launcher, shortcuts and uninstall entry are Windows-only. macOS/Linux can run the server manually (see [Running manually](#running-manually)). |
| **Bun 1.1 or newer** | Tested with 1.4.2. Install from a PowerShell window:<br>`powershell -c "irm bun.sh/install.ps1 | iex"`<br>Afterwards `bun --version` must work in a **new** terminal. A Bun that ships inside an installed desktop app (`%LOCALAPPDATA%\Programs\<app>\resources\bun\bun.exe`, as Freebuff Desktop does) or under `%USERPROFILE%\.bun\bin` is found automatically, so the batch files work even when `bun` is not on `PATH`. |
| **Android platform-tools (`adb`) 1.0.41+** | Needed to connect and to read device properties. Download: <https://developer.android.com/tools/releases/platform-tools>. `adb mdns services` (used for wireless-debugging discovery) also requires this version. |
| **PowerShell 5.1+** | Ships with Windows 10/11. The launcher calls it with `-ExecutionPolicy Bypass`, so no policy change is required. |
| **Free TCP port 4747** | The server binds `127.0.0.1` only. Override with `DEBLOATTV_PORT` if the port is taken. |
| **Same network as the device** | The computer and the device must be on the same subnet/VLAN, with Wi-Fi client isolation disabled. |
| **ADB enabled on the device** | See [Preparing a device](#preparing-a-device). |

No administrator rights are needed: the app is user-scoped (`%LOCALAPPDATA%`, `HKCU` registry,
per-user shortcuts) and listens on loopback only, so no firewall rule has to be opened.

### Required for deploying

`Deploy` installs a copy of the app for the current Windows user. It needs the same items plus:

| Requirement | Notes |
| --- | --- |
| Bun installed and on `PATH` (or in a default location) | Verified by the deploy step. The deployed launcher reads it at start time. |
| `adb` installed **or** `ADB_PATH` set | Deploy warns if it cannot find `adb`; the app still scans, but cannot connect or identify devices until `adb` is available. |
| Write access to your own profile | `%LOCALAPPDATA%\DeBloatTV`, `%APPDATA%\Microsoft\Windows\Start Menu\Programs`, Desktop and `HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall`. |
| ~2 MB free disk space | Source, scripts and logs. |

### Optional

| Variable | Purpose |
| --- | --- |
| `DEBLOATTV_PORT` | Port for the local server (default `4747`). |
| `ADB_PATH` | Full path to `adb` if it is not on `PATH` (e.g. `C:\platform-tools\adb.exe`). |
| `ANDROID_HOME` / `ANDROID_SDK_ROOT` | The app looks for `platform-tools\adb.exe` under these. |
| `FREEBUFF_BUN` | Bun executable used by the launcher when `bun` is not on `PATH`. |
| `DEBLOATTV_STORAGE_DIR` | Where downloads and backups are written (default `storage\` in the app folder). |

`adb` is located in this order: `ADB_PATH` → `PATH` → `ANDROID_HOME` / `ANDROID_SDK_ROOT` →
`%LOCALAPPDATA%\Android\Sdk\platform-tools` → the usual macOS/Linux locations → `C:\platform-tools`.

---

## Quick start (one-click)

Four one-action batch files in `scripts\` do one thing each:

| File | What it does |
| --- | --- |
| `scripts\Start.bat` | Starts the local server and opens `http://127.0.0.1:4747` |
| `scripts\Stop.bat` | Stops the background server |
| `scripts\Install.bat` | Installs the desktop tool for this user (folder, shortcuts, Apps & features entry), then installs the newest APK in `android/dist` on every TV attached over adb |
| `scripts\Uninstall.bat` | Asks for a `Y`, then removes the local install and, if a TV is attached, `com.debloattv.app` from it |

Nothing on the TV is deleted by these files: `Download/Wallpapers` and the reports in
`/sdcard/DebloatTV` stay where they are.

For the menu with every flag, double-click **`scripts\DeBloatTV.bat`** and pick an action:

```
  ==========================================================
   DeBloatTV  -  find and connect ADB devices
  ==========================================================

   1  Start       Run the app and open it in your browser
   2  Stop        Stop the background server
   3  Deploy      Install locally (shortcuts + uninstall entry)
   4  Uninstall   Remove the local installation

   Q  Quit
```

The same actions can be run directly, which is what the created shortcuts do:

```bat
scripts\DeBloatTV.bat start       :: start the server and open http://127.0.0.1:4747
scripts\DeBloatTV.bat stop        :: stop the background server
scripts\DeBloatTV.bat deploy      :: install a copy for this user, with shortcuts
scripts\DeBloatTV.bat uninstall   :: stop, remove shortcuts, registry entry and installed files
scripts\DeBloatTV.bat status      :: show what is running and where everything lives
```

Advanced flags are passed through to the PowerShell script:

```bat
scripts\DeBloatTV.bat deploy -SkipShellIntegration
scripts\DeBloatTV.bat deploy -InstallDir "D:\Tools\DeBloatTV"
```

| Flag | Effect |
| --- | --- |
| `-InstallDir <path>` | Install/run from a different folder (default `%LOCALAPPDATA%\DeBloatTV`). Useful for portable installs and testing. |
| `-SkipShellIntegration` | Skip the Start Menu shortcut, desktop shortcut and Apps & features entry. |

`start` prints errors and stays open if something fails; on success the window closes and the
browser opens. `bun run dev` remains the way to work on the code with hot reload.

---

## Installing (deploy) and removing

`scripts\DeBloatTV.bat deploy` is a per-user install — no admin prompt, no system-wide changes.

**It performs these steps**

1. Checks Bun (required) and `adb` (warned if missing), then prints both paths.
2. Creates `%LOCALAPPDATA%\DeBloatTV` with `app\`, `logs\` and `install.json`.
3. Copies `package.json`, `src\`, `public\`, `scripts\` (which now holds every `.bat`) and `README.md` into `app\`.
4. Creates `DeBloatTV.lnk` in the Start Menu and on the Desktop; both run
   `%LOCALAPPDATA%\DeBloatTV\app\scripts\DeBloatTV.bat start`.
5. Registers an **Apps & features** entry under `HKCU\Software\Microsoft\Windows\CurrentVersion\Uninstall\DeBloatTV`
   whose uninstall command is `app\scripts\DeBloatTV.bat uninstall`.

**Layout after deploy**

```
%LOCALAPPDATA%\DeBloatTV\
├─ app\                  installed copy, launch it from here
│  ├─ scripts\
│  │  ├─ DeBloatTV.bat   one-click launcher (menu, start/stop/deploy/uninstall/status)
│  │  ├─ Start.bat  Stop.bat  Install.bat  Uninstall.bat
│  │  └─ debloattv.ps1   lifecycle implementation
│  ├─ src\  public\
│  ├─ package.json  README.md
│  └─ storage\            downloads and backups (created on first use)
├─ logs\server.log       server stdout/stderr, appended on every start
├─ run-server.cmd        generated launcher used for the background process
├─ debloattv.pid         PID of the running server (removed by stop)
└─ install.json          version, install date, source folder, bun/adb paths, port
```

Run `%LOCALAPPDATA%\DeBloatTV\app\scripts\DeBloatTV.bat start` (or the shortcut) to start it.
When that installed copy runs, it keeps its logs, PID file and launcher in the install folder —
including for custom `-InstallDir` locations.

**Removing it**

- Use `scripts\DeBloatTV.bat uninstall`, the *DeBloatTV* desktop/Start Menu shortcut's target, or
  *Settings → Apps → Installed apps → DeBloatTV → Uninstall*.
- Uninstall stops the server, deletes both shortcuts, removes the registry entry and deletes the
  install folder (`%LOCALAPPDATA%\DeBloatTV` by default). Bun and Android platform-tools are **not** touched.
- If you uninstall while running the installed copy, the folder is deleted a moment after the
  script exits (Windows locks running files).
- Uninstalling never deletes the source folder you are developing in.

---

## Files, downloads and backups

Select a device, connect to it, then use the **Files & backups** panel. Every action runs on the
connected serial, shows its log lines, and keeps running if you switch panels. Buttons stay
disabled until a device is connected.

| Action | What it does | Where it goes |
| --- | --- | --- |
| **Upload** | Pushes every file **and folder** you queue to the device folder you enter (default `/sdcard/Download`). Add files and folders as many times as you like; each pick adds to the queue, and picked sub-folders are recreated on the device. | On the device |
| **Download** | Pulls every device file **and/or folder** you queue (`adb pull`); folders arrive with their sub-folders. A single resulting file is offered to the browser automatically. | `storage\downloads\<timestamp>\` |
| **Pair a device** | Runs `adb pair` with the address and 6-digit code from *Wireless debugging → Pair device with pairing code*, then optionally connects to the ADB debugging address. Required before the first connection on Android 11+. | — |
| **Device backup** | Runs `adb backup -apk -shared -all`, the full Android backup archive. | `storage\backups\device\*.ab` |
| **App backup** | Pulls APKs with `pm path` + `adb pull` for the packages you list, or for every third-party app when the field is blank. | `storage\backups\apps\<timestamp>\<package>\` |

**Saved files** lists everything in `backups\` and `downloads\` with a download link, so a device
backup, a pulled photo and an APK all come back through the browser.

Notes

- Upload: **Add files…** and **Add folder…** append to one queue, so several files and several
  folders can be selected in any order before a single upload. Every queue entry can be removed on
  its own, **Clear all** empties it, and picking the same folder twice does not queue its files
  again. Folder picks keep their structure (`Shows/S01E01.mp4` lands in
  `<device folder>/Shows/S01E01.mp4`, including the picked folder's own name), and sub-folders are
  created on the device as needed.
- Download: type a device path and press Enter (or **Add path**) to queue it; several paths, files
  and folders together, go out as one job. With more than one path each gets its own numbered folder
  under the download folder, so same-named files do not collide. A path that fails is reported and
  the remaining paths are still pulled.
- The device path must be absolute, e.g. `/sdcard/Download` or `/storage/emulated/0/My Files/DCIM`.
  Spaces are allowed; paths are passed to `adb` as separate arguments and quoted for `adb shell`.
- Device backups need confirmation on the device screen (“Now unlock your device and confirm the
  backup operation”). `adb backup` is deprecated and many Android 12+ or Fire OS builds ignore it;
  the panel reports that instead of writing an empty file. Downloading `/sdcard` or backing up APKs
  works everywhere.
- App backups contain the APK files (including split APKs), not the app's private data.
- Limits: 500 files per upload, 50 download paths per request, 512 MB per request, 200 packages per
  app backup.
- Storage lives under `storage\` next to `src\` (in an installed copy, inside
  `%LOCALAPPDATA%\DeBloatTV\app\storage`). Set `DEBLOATTV_STORAGE_DIR` to put it elsewhere.

---

## Bootloader and root readout

**Bootloader & root** in the Files & backups panel reports, for the connected device:

- **Verified boot** — `ro.boot.verifiedbootstate` (`green` verified, `orange` unlocked, `yellow`
  custom key, `red` verification failed)
- **Boot flash lock** — `ro.boot.flash.locked` (`1` locked, `0` unlocked) and
  `ro.boot.vbmeta.device_state`
- **OEM unlock support / allowed** — `ro.oem_unlock_supported` and `sys.oem_unlock_allowed`, the
  property behind the Developer-options toggle
- **su** — whether a binary exists in the usual paths and whether `su -c id` returns `uid=0`

It is strictly read-only: one `getprop`, one `ls` of the su paths and one `su -c id` probe, all
bounded. Nothing is written, unlocked, flashed or rebooted. The verdict line says what the readings
mean, and the card lists the guide for the detected hardware:

| Hardware | Guide |
| --- | --- |
| Fire TV Stick 2nd gen (`AFTT` / tank) | [XDA: unlock, root and TWRP](https://xdaforums.com/t/unlock-root-twrp-unbrick-fire-tv-stick-2nd-gen-tank.3907002/) · [tank-convert (LineageOS)](https://github.com/kerta1n/tank-convert) |
| Fire TV Stick 4K 2nd gen / 4K Max 2nd gen / 4K Plus (`AFTKRT` / `AFTKM` / `AFTMA08C15`, karat / mantra) | [XDA: unlock, root and TWRP](https://xdaforums.com/t/unlock-root-twrp-unbrick-fire-tv-stick-4k-2nd-gen-series-karat-mantra.4798951/) · [temporary root](https://xdaforums.com/t/temp-root-firetv-stick-4k-max-2nd-gen-karat.4798627/) · [root guide](https://xdaforums.com/t/root-guide-aftkrt-karat-fire-tv-stick-4k-max-2nd-gen.4803320/) |
| Anything else | XDA search — no procedure is guessed |

The TV app shows the same readout on its landing screen (**Bootloader & root (read-only)**). It
reads the properties from its own process, so it still reports on a stick where the app has neither
root nor a usable adb shell — the AFTT is exactly that device.

---

## Running manually

From the project folder:

```bash
bun run start     # start once
bun run dev       # start with --watch (reloads on source changes)
```

Open <http://127.0.0.1:4747>. The project has no npm dependencies, so `bun install` is optional.

Other operating systems: run `bun run start` and open the URL; skip the `.bat` launcher and the
deploy/uninstall actions, which are Windows-specific.

---

## Configuration

| Setting | Default | How to change |
| --- | --- | --- |
| HTTP port | `4747` | `DEBLOATTV_PORT=5000 bun run start`, or `set DEBLOATTV_PORT=5000` before the `.bat` |
| Bind address | `127.0.0.1` | Not configurable; the server is never exposed to the network |
| Scanned subnet | First non-virtual IPv4 adapter, capped at `/24` | Enter a CIDR in the scan box, e.g. `192.168.1.0/24` or `10.0.0.0/22` (max 1024 hosts) |
| ADB port | `5555` | Detected automatically per device (mDNS / `adb devices`); network devices not on 5555 appear once `adb` reports them |

---

## How discovery and connecting work

1. **Subnet sweep** — the server probes TCP `5555` across the subnet (96 concurrent 800 ms probes,
   never wider than `/24`, at most 1024 hosts).
2. **mDNS** — `adb mdns services` is consulted for `_adb-tls-connect._tcp` and `_adb._tcp`
   advertisements. Pairing services are ignored. A discovered port is probed before being listed,
   and a port already open on `5555` wins because wireless-debugging ports change on every restart.
3. **SSDP/DIAL** — a `M-SEARCH` for DIAL/MediaRenderer names Fire TV and Cast devices and pulls
   their friendly name/model from the device description.
4. **adb's own list** — devices from `adb devices -l` (including USB and networks outside the
   scanned subnet) are merged and their state (`device`, `unauthorized`, `offline`) is shown.
5. **Connecting** — `adb connect host:port` runs, followed by a `shell echo` so an unauthorized
   device shows its "Allow USB debugging?" prompt. The app then polls `adb devices` for up to ~4 s.
   - Batch connects run 4 at a time, up to 64 addresses per request.
   - Failures are reported per device; one unreachable device never blocks the others.
6. **Identify** — for authorized devices `adb shell getprop` fills in model, manufacturer, Android
   version, Fire OS version, build and serial.

### Preparing a device

**Android 11 and newer (Wireless debugging)**

1. Settings → About phone → tap *Build number* 7 times to unlock Developer options.
2. Settings → System → Developer options → **Wireless debugging** → on.
3. In the app's **Pair a device** card, enter the address and 6-digit code from *Pair device with
   pairing code* and press **Pair and connect**. Pairing uses its own port, which differs from the
   ADB debugging address shown on the same screen; put that address in the optional *Connect
   address* field to connect straight away.
4. Keep the screen unlocked, and accept *Allow debugging?* on the device when it asks.

**Android 10 and older**

1. Enable Developer options → **USB debugging**.
2. Connect by USB and run `adb tcpip 5555` once, then unplug and scan the network.

**Fire TV / Firestick**

1. Settings → My Fire TV → About → highlight **Network** and press select 7 times.
2. My Fire TV → Developer Options → **ADB Debugging** → on.
3. Accept the *Allow USB debugging?* prompt on the TV with the remote when connecting.

---

## HTTP API

All endpoints are local to `127.0.0.1` and return JSON with `cache-control: no-store`.

### `GET /api/info`

Platform, whether `adb` was found, its path/version, and the local networks.

```json
{
  "platform": "win32",
  "adb": { "found": true, "path": "C:\\...\\adb.exe", "version": "Android Debug Bridge version 1.0.41" },
  "networks": [{ "iface": "Ethernet 3", "address": "192.168.1.9", "cidr": "192.168.1.0/24", "hostCount": 254 }]
}
```

### `POST /api/scan`

Starts a background scan. Body: `{ "subnet": "192.168.1.0/24" }` (optional; `192.168.1.0/24`,
`192.168.1.0/255.255.255.0` and a bare `192.168.1.0` are accepted). Returns `202 { "id": "<uuid>" }`.

### `GET /api/scan?id=<uuid>`

Progress and result:

```json
{
  "id": "…", "state": "running|done|error", "subnet": "192.168.1.0/24",
  "probed": 120, "total": 253, "error": null,
  "result": {
    "subnet": "192.168.1.0/24", "totalHosts": 253, "durationMs": 6678, "arpEntries": 9,
    "devices": [{
      "host": "192.168.1.27", "port": 5555, "name": "AFTT", "kind": "firetv",
      "adbOpen": true, "adbState": "device", "model": "AFTT",
      "openPorts": [5555, 8009], "sources": ["adb-port", "adb-connected"],
      "mac": "08:A6:BC:C4:77:05"
    }],
    "notes": []
  }
}
```

`kind` is `firetv`, `android` (an ADB endpoint that is not a Fire TV) or `other`.
`sources` may contain `adb-port`, `mdns`, `adb-connected`, `ssdp` and `ssdp-amazon`.

### `POST /api/connect`

Body: `{ "hosts": ["192.168.1.27:5555", "192.168.1.50:4321"] }` — `host:port` is optional per
entry (default `5555`). A single `{ "host": "…" }` is also accepted. Limit: 64 addresses.

```json
{
  "ok": false,
  "results": [
    { "ok": true,  "serial": "192.168.1.27:5555", "host": "192.168.1.27", "port": 5555,
      "state": "device", "message": "Connected to AFTT.", "model": "AFTT", "props": { "…": "…" } },
    { "ok": false, "serial": "192.0.2.50:5555", "host": "192.0.2.50", "port": 5555,
      "state": "unreachable", "message": "Could not reach ADB on 192.0.2.50:5555. …" }
  ]
}
```

`state` is `device`, `unauthorized`, `offline`, `unreachable` or `error`. Results are in request
order, and `ok` is true only when every device connected.

### `POST /api/disconnect`

Body: `{ "hosts": ["192.168.1.27:5555", "R5CT1234ABC"] }`. Network addresses default to port
`5555`; a serial without a port is passed to `adb disconnect` unchanged. Returns
`{ "ok": bool, "results": [{ "serial": "…", "ok": bool, "output": "…" }] }`.

### `POST /api/pair`

```json
{ "address": "192.168.1.20:37123", "code": "123456", "connect": "192.168.1.20:5555" }
```

`address` is the host:port from the *Pair device with pairing code* dialog and `code` is its 6-digit
code; `connect` is optional and is connected with `adb connect` after a successful pair. Returns
`{ "ok": true, "paired": true, "message": "…", "output": "<raw adb output>", "connect": <connect result or null> }`.
A failure returns `400 { "error": "…", "output": "…" }` with the raw adb output preserved, so a
rejected code, an unreachable pairing port and an adb too old for `pair` are distinguishable.

### `POST /api/files/upload`

`multipart/form-data` with `serial`, `remoteDir` (default `/sdcard/Download`), one or more `files`
parts and an optional `relativePaths` part per file giving its path inside a picked folder
(`Shows/S01E01.mp4`). Each file is pushed to `<remoteDir>/<relativePath>` (or `<remoteDir>/<name>`
without one) and missing device sub-folders are created. Up to 500 files per request. Returns
`202 { "id": "<job>", "job": { … } }`.

### `POST /api/files/download`

```json
{ "serial": "192.168.1.27:5555", "remotePaths": ["/sdcard/Download", "/sdcard/DCIM/Camera"] }
```

`remotePaths` is an array of files and/or folders (up to 50); a single `"remotePath": "…"` string
still works. Everything is pulled into `storage/downloads/<timestamp>/` — with more than one path,
each gets its own `01-<name>` folder — and the job's `artifacts` list the saved files (`name`,
`path`, `size`, `url`).

### `POST /api/backup/device`

`{ "serial": "…" }` → job that writes `storage/backups/device/device-<serial>-<timestamp>.ab`.
Requires approval on the device.

### `POST /api/backup/apps`

```json
{ "serial": "…", "packages": ["com.example.app"] }
```

`packages` may be omitted (or empty) to back up every third-party package. Returns a job with one
artifact per pulled APK.

### `GET /api/job?id=<uuid>`

Progress for any background task:

```json
{
  "id": "…", "kind": "upload|download|backup-device|backup-apps",
  "serial": "192.168.1.27:5555", "title": "Upload 2 file(s) to /sdcard/Download",
  "state": "running|done|error", "message": "Uploaded 2 file(s) to /sdcard/Download.",
  "log": ["(1/2) pushing clip.mp4 (18.4 MB)"], "startedAt": 1795887213435,
  "finishedAt": 1795887213669, "artifacts": [{ "name": "clip.mp4", "path": "…", "size": 1, "url": "…" }]
}
```

### `GET /api/storage`

`{ "root": "…", "files": [{ "name": "base.apk", "path": "backups/apps/…", "size": 14294054, "modified": 0, "url": "/api/storage/file?path=…" }] }`

### `GET /api/storage/file?path=<relative>`

Serves a stored file as an attachment. Only paths inside `backups/` and `downloads/` are accepted;
traversal attempts return `404`.

### `GET /api/status`

Every connection known to `adb`:

```json
{
  "devices": [{
    "serial": "192.168.1.27:5555", "host": "192.168.1.27", "port": 5555,
    "transportId": "4", "state": "device", "model": "AFTT",
    "manufacturer": "Amazon", "androidVersion": "5.1.1", "props": { "…": "…" }
  }],
  "error": null
}
```

### `GET /api/unlock?serial=<serial>`

Read-only boot-chain and root state. The serial must be connected and authorized. The endpoint runs
`getprop`, checks the usual `su` paths and probes `su -c id`; it never writes or reboots.

```json
{
  "serial": "192.168.1.27:5555", "model": "AFTT", "device": "tank", "androidVersion": "5.1.1",
  "verifiedBoot": null, "flashLocked": null, "deviceState": null,
  "oemUnlockSupported": null, "oemUnlockAllowed": null, "verityMode": null,
  "suBinary": null, "rootShell": false,
  "verdict": "Locked bootloader and no su. Unlocking needs a device-specific exploit from a PC; this tool only reports.",
  "notes": ["The tank unlock is a MediaTek bootrom exploit: …"],
  "guides": [{ "label": "XDA: unlock, root and TWRP — Fire TV Stick 2nd gen (tank / AFTT)", "url": "https://…" }]
}
```

Missing properties are `null` rather than guessed: Fire OS 5 does not report every `ro.boot.*` key.
A non-connected serial returns `409`; a device that stops answering returns `502`.

---

## Project structure

```
DeBloatTV/
├─ README.md
├─ ToDos.md               roadmap: milestones, differentiators, backlog
├─ package.json           scripts only (start, dev); no dependencies
├─ scripts/
│  ├─ DeBloatTV.bat       one-click launcher: menu and start/stop/deploy/uninstall/status
│  ├─ Start.bat  Stop.bat  Install.bat  Uninstall.bat   one-action launchers
│  └─ debloattv.ps1       lifecycle implementation used by the batch files
├─ src/
│  ├─ adb.ts              adb discovery, invocation, devices/mDNS/getprop parsing
│  ├─ scanner.ts          subnet sweep, SSDP/DIAL, mDNS merge, classification
│  ├─ transfer.ts         uploads, downloads, backups, storage and job manager
│  └─ server.ts           Bun HTTP server, scan jobs, connect/disconnect, status, transfer routes
├─ public/
│  ├─ index.html          page shell
│  ├─ app.js              scanning, device list, sessions, connect and transfer UI
│  └─ style.css
└─ storage/               created on first download/backup
   ├─ backups/            device .ab archives and pulled APKs
   └─ downloads/          files pulled from devices
```

---

## Troubleshooting

| Symptom | Fix |
| --- | --- |
| `adb not found` chip | Install platform-tools and set `ADB_PATH` to the full `adb.exe` path, or add `platform-tools` to `PATH`; restart the server afterwards. |
| `Bun is not installed` on start/deploy | Install Bun (`powershell -c "irm bun.sh/install.ps1 | iex"`) and open a new terminal so `bun --version` works. |
| Start says the port is busy | Another instance (or app) owns `4747`. Run `scripts\DeBloatTV.bat stop`, or set `DEBLOATTV_PORT` to a free port and start again. |
| `Something is still answering on port …` | The stop action refused to kill an untracked process. Find it with `netstat -ano \| findstr :4747` and stop it yourself. |
| Device not found by the scan | Confirm ADB debugging is on, the device is on the same subnet/VLAN, and Wi-Fi client/AP isolation is off. Try entering the subnet manually (e.g. `192.168.1.0/24`). |
| Device shows **Authorize on device** | Accept *Allow USB debugging?* on the device (tick *Always allow*), then press Connect again. |
| Device shows **ADB closed** | ADB debugging is off, or ADB is bound to a different port on a different subnet. Enable debugging and rescan. |
| `offline` state | Restart the device, then connect again. |
| Wireless debugging port keeps changing | Expected. Rescan; mDNS discovery reports the current port. Use `adb tcpip 5555` for a stable port. |
| Scan finds nothing on a corporate/guest network | Client isolation or a separate VLAN blocks mDNS and direct TCP. Use the same network, or connect via USB and `adb tcpip`. |
| Props/version fields are empty | `adb shell getprop` failed — usually an unauthorized or offline session. Reconnect and accept the prompt. |
| Desktop shortcut missing after deploy | Windows may hide new shortcuts briefly; re-run `scripts\DeBloatTV.bat deploy`. Enterprise policy may block shortcut creation. |
| Uninstall entry still listed after uninstall | Refresh *Settings → Apps*. The entry is under `HKCU`; re-run `app\scripts\DeBloatTV.bat uninstall`. |
| Want to inspect logs | `%LOCALAPPDATA%\DeBloatTV\logs\server.log` (the launcher appends on every start). |
| Upload says the folder is invalid | Use an absolute path without shell characters, e.g. `/sdcard/Download`. Spaces are allowed. |
| Device backup finishes with no data | `adb backup` was not approved on the device, or this Android/Fire OS build ignores it. Approve the prompt, or download `/sdcard` and use app backups instead. |
| Downloaded files are missing | Look in `storage\downloads\` (or `DEBLOATTV_STORAGE_DIR`); the job log names the exact folder. |
| App backup pulls nothing | The package name must exist on the device (`pm list packages`); system packages in `/system` may not be pullable. |

---

## Roadmap

The full plan, with the design reasoning and per-item verification notes, lives in
**[ToDos.md](ToDos.md)**. This is the short version.

Four differentiators drive it: **receipts instead of claims** (every action leaves a before/after
reading from the device), **undo as a feature** (snapshots and a launcher watchdog), **a home screen
that is the control panel** (firmware settings, footprint and blockers in one place), and
**rootless first, root optional**.

| Milestone | Theme | What it adds |
| --- | --- | --- |
| **1.14** | Proof and safety | Per-action receipts + reports, a full-device snapshot (packages, animations, blocking, launcher) with stepwise restore, and a watchdog that re-enables the stock launcher if a replacement fails to start |
| **1.15** | The home screen as a dashboard | Per-app memory/DNS footprint, top blocked domains with “what breaks if I block this” notes, and a posture score built only from measured readings |
| **1.16** | Fleet and portability | Token-guarded app ↔ desktop pairing, pushing a `.dtvtheme` profile to several TVs from this tool, a profile library with previews and optional encrypted packages |
| **2.0** | Scenes and automation | One-press reversible scenes (theme + apps + DNS + wallpaper), scheduled maintenance while the TV is idle, a rooted boot-logo wizard, and launcher accessories |

Desktop-tool items in the same document: profile push to a connected TV, a receipt viewer for
`/sdcard/DebloatTV/receipts`, a fleet table, one-click diagnostics bundles and offline notifications.

Not planned, on purpose: no cloud accounts or telemetry upload, no uninstalling apps, no blocking
content CDNs, no VPN default route, and no feature that pretends Fire OS 5 or a locked bootloader can
do something it refuses.

---

## Limitations

- Auto-scan covers the **first** non-virtual IPv4 adapter only; other subnets must be typed in.
- Subnet sweeps are capped at `/24` and 1024 hosts per scan.
- IPv4 only; IPv6 device addresses are not parsed.
- Pairing runs `adb pair` through the local platform-tools, so it needs adb 30.0.0 or newer; older
  adb builds report that instead of pairing. Pairing a device is one-time per computer.
- Device paths for upload/download must be absolute (spaces are fine, shell metacharacters are not).
- Device backups use the deprecated `adb backup` format; on Android 12+ and some Fire OS builds it
  produces nothing even after approval. App backups contain APKs, not private app data.
- Upload requests are buffered by the server and capped at 512 MB (500 files per request); use
  `adb push` directly for very large transfers. Folder picks send every file in the request.
- Wireless-debugging ports are ephemeral; a stale device entry disappears after a rescan.
- USB devices appear in the **ADB connections** panel with their properties, but they cannot be
  disconnected with `adb disconnect` and are not part of the network scan.
- The bootloader readout reports properties; it cannot tell whether a unit's bootrom is still
  exploitable (on the 2nd gen Stick, hardware made from December 2019 refuses download mode).
- The server binds loopback only by design; it is a single-user desktop tool, not a hosted service.
- The Windows launcher and install actions are Windows-specific.

---

## License

MIT — see [`LICENSE`](LICENSE) at the repository root for the full terms.
