# DeBloatTV for Android TV and Fire TV

A single-APK, no-root cleaner for TV boxes: it hides the manufacturer's tracking, collapses the
launcher into your own clean home screen, and explains plainly what each change does and how to undo
it. It is built for the living room — every control is reachable with a D-pad, the UI is landscape
only, and nothing on screen requires a mouse or a touchscreen.

This document covers the Android application in `android/`: what each screen does, how the blocking
actually works, how to build it, how to install it, and what is known not to work on which firmware.

- Package: `com.debloattv.app`
- Current version: **1.13.3** (versionCode 34)
- minSdk 21 (Android 5.0) · targetSdk 34
- No Gradle, no AndroidX, no support libraries: plain `Activity`, `FrameLayout`/`LinearLayout` and
  views built in Java. Java 8 source and bytecode.

---

## Contents

1. [What the app does](#1-what-the-app-does)
2. [Screens](#2-screens)
3. [How telemetry blocking works](#3-how-telemetry-blocking-works)
4. [The blocklist](#4-the-blocklist)
5. [Firmware capability gating](#5-firmware-capability-gating)
6. [Where things are stored](#6-where-things-are-stored)
7. [Source map](#7-source-map)
8. [Permissions](#8-permissions)
9. [Building the APK](#9-building-the-apk)
10. [Installing and upgrading](#10-installing-and-upgrading)
11. [Bundled wallpapers](#11-bundled-wallpapers)
12. [Remote-control navigation](#12-remote-control-navigation)
13. [Recovery and troubleshooting](#13-recovery-and-troubleshooting)
14. [Compatibility](#14-compatibility)
15. [Release history](#15-release-history)
16. [Conventions](#16-conventions)

---

## 1. What the app does

Three independent modules, all of them re-runnable and all of them reversible:

| Module | What it changes | Needs |
| --- | --- | --- |
| **Debloat & telemetry** | Disables a catalogue of Amazon/Google/OEM background packages; **blocks telemetry and in-app ads at the DNS level without root** | shell access for package changes (root or adb); the DNS sinkhole needs only Android's VPN consent |
| **Speedup & storage** | Stops background apps, trims caches and the filesystem, disables UI animations (with a backup for restore), clears log buffers | shell access |
| **Restore** | Re-enables every package this app disabled, turns animations back on, and undoes home/theme changes per area | shell access |
| **Bloat & memory** | Suggests the preloaded apps this device actually carries (with what each one is and whether removing it is safe) and shows the processes using the most RAM right now | none to list; shell to disable |

Plus a **clean home screen** (your own launcher without sponsored rows), a **theme & wallpaper**
screen (colour, gradient, still picture, rotating folder of pictures, or online wallpapers), and a
**status/diagnostics** view that reads the device rather than guessing.

Things the app deliberately does **not** do:

- It never uninstalls a package. Package control is `pm disable-user` / `pm enable`, so everything
  comes back with one press.
- It never tries an action the firmware rejects by design. On Fire OS 5, package control is
  impossible even from the adb shell uid, so those controls are disabled and explained, while the
  DNS sinkhole (which works there) stays available.
- It never phones home. The only network calls are the weather lookup and the online wallpaper
  search, both of which you can simply leave alone.

---

## 2. Screens

Only `MainActivity` (launcher) and `HomeActivity` (Home intent) are exported; every other screen is
reached from inside the app. All are landscape.

### MainActivity — landing screen

- Device line (manufacturer, model, Android version, SDK), plus a platform summary line: what this
  firmware allows for package control, Home replacement and telemetry blocking.
- **Before you start** — live prerequisite check, re-run on every `onResume` and by the **Re-check**
  button: network, shell access (root or adb), VPN consent/state, wallpaper storage, package
  disabling. A failing line says what to fix instead of leaving the module to fail later.
- Blocking status: active / set to start after reboot / off, blocked-lookup counter, and whether
  in-app ad blocking is on.
- **Open DeBloatTV after every restart** (on by default, and the only switch that turns it off)
  plus buttons for *Open clean home*, *Theme & weather*, *Diagnostics*.
- **Access** — explains that the app uses root, else its own adb connection to `127.0.0.1:5555`
  (source address bound to loopback, so no LAN address is ever dialled); **Reconnect** drops the
  cached session and probes again, **Show log** reveals the raw connection log.
- **Modules** — *Debloat & telemetry*, *Speedup & storage*, *Restore*.

Shell probing is cached process-wide in `Access`, with a 60 s back-off after a failure so the UI does
not repeatedly open sockets; pressing **Run** forces a fresh probe. A refused local path is
remembered in `Shell` for ten minutes as well, because Fire OS drops device-originated ADB
connections and a probe that is never accepted leaves a half-open socket that can wedge adbd for
the PC.

### DebloatActivity — Debloat & telemetry

1. **Telemetry & ad blocking (works without root)**
   - *Keep blocking after a reboot* — the user's **intent**, stored separately from the service's
     momentary state. `BootReceiver` acts on the intent, so a VPN the system killed comes back.
   - *Block ads inside apps* — default **on**. Toggling it reloads the running tunnel in place
     (`TelemetryVpn.ACTION_RELOAD`), no stop/start and no second VPN consent prompt.
   - Status text: active/inactive, blocked vs forwarded lookup counters, last blocked host, last
     error, and how many domains are currently active (`Blocklist.activeCount`).
   - **Start blocking / Stop blocking**; VPN consent is requested only when starting.
   - **Trackers to block (one row per server)** — a checkbox per telemetry domain (36, all ticked),
     which is the blocking control that works everywhere, including Fire OS 5. Unticking a row adds
     that domain to a stored allow-list; the sinkhole reloads once, 600 ms after the last change,
     and the VPN reads the list when it opens. *Block all trackers* clears it.
2. **Telemetry blocking** — a summary of what the sinkhole covers.
3. **DNS resolution** — a check that a blocklisted name resolves to NXDOMAIN and a normal name does
   not, so you can see the tunnel working rather than trust a status line.
4. **Catalog packages on this device** — the curated catalogue grouped by category (telemetry, ads,
   preloaded apps, launchers, optional removals), each row with a plain-language note about the
   consequence. Tick state persists across restarts. **Run selected** disables them, **Re-enable all
   from this app** undoes everything this app changed.
5. Every action is idempotent: already-disabled packages are skipped, and each success is recorded in
   `Store` so Restore always has a list.

### SpeedupActivity — Speedup & storage

- **Performance actions**: clear system log buffers, stop background apps, trim app caches, disable
  UI animations (the previous scale values are backed up first), and `fstrim` the filesystem.
- **Fine-tune memory** runs the safe rootless wins in one press — stop background apps, trim caches —
  and reports the kernel's available RAM before and after (`296 MB → 438 MB` on the test stick).
  Firmware that refuses `pm trim-caches` says so in the log instead of pretending.
- **Reclaim storage**: shows what is actually using space and removes disposable files.
- **One-time permissions (optional)**: explains the `pm grant` commands for `READ_LOGS` and
  `WRITE_SECURE_SETTINGS`, which Android only grants from a computer.
- Each action's tick state is remembered, and **Run selected** re-runs only what is still ticked.

### RestoreActivity — Restore

- Lists every package this app disabled, with **Re-enable all** for the list and **Clear this
  list** when you no longer want the history.
- **Restore animations** puts the backed-up animation scales back.
- **Home screen appearance**: *Reset home appearance*, *Reset widgets* and *Clear wallpaper*, so the
  theme can be undone in the area that caused the problem.
- The screen states plainly that nothing was ever uninstalled — so a restore is always possible.

### SuggestionsActivity — Bloat & memory

Answers "what should I remove?" without guessing:

- **Suggested bloatware on this device** — a built-in list of 24 packages that TV boxes and Fire TV
  sticks commonly ship: 8 Fire TV preloads (GameCircle, Amazon Music, Photos, Kindle, Silk, the
  send-to-device proxy, the launcher animation, the screensaver), 4 dead or pointless Google TV apps
  (Play Movies, Play Music, Newsstand, Play Games) and 12 preinstalled streaming apps. Each row says
  what the app is, why it is bloat, and tags the risk as *safe* or *only if unused*.
- The list is filtered against `PackageManager`: only the exact packages installed here can be
  ticked. An entry whose name does not exist on this firmware simply never appears as an action, so
  a stale suggestion cannot mislead. `Catalog.isProtected()` packages (launcher, Appstore, Play
  services, OTA, live TV) are excluded outright.
- **Disable selected** uses the same `pm disable-user` / `pm disable` path as the Debloat screen,
  confirms the result with `pm list packages -d`, records what was disabled for Restore, and writes a
  report. It is disabled on Fire OS 5, where package control is refused by the firmware.
- **Show every known entry** reveals the full list, marking what is not installed.
- **Removing one for good** is documented in place — `adb shell pm uninstall --user 0 <package>` from
  a computer — because the app itself never uninstalls anything.
- **Memory right now** — `Meminfo.read()` gives total/available/used from `/proc/meminfo`, and the
  screen runs `dumpsys meminfo` through the shell to rank the ten largest processes by PSS with app
  labels (`Meminfo.parse`). Without a shell the system-wide figures still show and the screen says
  per-app totals need one. The list is a reading, not a verdict: the launcher and the app you are
  using are supposed to be in it.

### DiagnosticsActivity — Diagnostics

Read-only readings, for when something behaves unexpectedly: blocking state and counters, DNS
resolution results, storage and memory figures (including a write-and-remove mount check, so a
read-only or half-mounted shared storage shows up as an error instead of as an app that "cannot open
files"), the catalogue's view of installed packages, **apps this firmware cannot run**, and the
platform capability line. Reports can be written as a text file (see
[Where things are stored](#6-where-things-are-stored)).

### HomeActivity — the launcher

A hybrid of the Amazon Fire TV launcher and the Apple TV one.

- **Left rail** (from Amazon): `DebloatTV`, the sections `Home`, `Apps`, `Tools` and `System`, and
  underneath the greeting, the large clock, the date, the weather line and the live sinkhole state.
  Sections change when you press OK on a rail item, never just by passing over it.
- **Hero banner** (from Apple TV): the tile you are standing on fills a wide banner with its icon,
  its name, its package and its own colour wash; the default banner is DeBloatTV itself.
  Pressing OK on a tile opens that app.
- **Every row wraps**: buttons, chips and label+button rows run through `WrapRow`, so a fifth
  control moves to the next line instead of disappearing past the right edge. On a TV a settings
  page cannot be scrolled sideways, so a clipped button used to be simply unreachable.
- **System** carries every system settings screen this firmware answers for — Settings, Wi-Fi,
  Network, Display, Sound, Apps, Accessibility, Device info, Home app and whatever else resolves —
  plus `Home & boot`, `Boot logo` and the firmware launcher itself. The list is resolved with the
  package manager at build time of the section, so a screen the firmware does not ship (Storage on
  this Fire OS build, for example) is simply absent instead of opening nothing.
- **Home** shows the app shelf; **Apps** shows the same apps as a grid (5 per row, scrolling);
  **Tools** shows Debloat & telemetry, Speedup & storage, Bloat & memory, Restore, Diagnostics,
  Theme & weather and the Home settings action, in its own scroll view so the second row is never
  clipped on a 1080p screen.
- **Contrast is measured, not assumed**: every text colour goes through a WCAG 2.1 contrast ratio
  (`Theme.contrastRatio`) and is pushed until it clears 7:1 for body text or 4.5:1 for the accent,
  against the surface it actually sits on. A white background therefore gets near-black text; the
  hero banner is measured against its own colour wash; the rail and tiles are measured against the
  glass fill, not the page behind it.
- **Glass finish** on the rail, tiles, stat cards and tool buttons: a translucent fill with a gentle
  top sheen, a hairline edge and an accent ring on focus (`Glass`). The fill is 80% opaque so a
  label is readable over any wallpaper or gradient. Three finishes: **Auto** (smoked dark glass on a
  dark surface, white frost on a light one), **Smoke** (always dark) and **Milky** (white enamel
  glass with dark text, made for a black background).
- **Wallpaper-aware**: a picture's own average colour is sampled on a coarse grid and blended 30%
  toward the theme background, so the background keeps a similar hue; the scrim is tinted with that
  harmonised tone and the text colours are computed from it. The decoded picture is cached, and the
  old bitmap is recycled as soon as the picture changes.
- An optional widget strip: IP address, memory, storage, CPU, network name and live bandwidth,
  laid out three cards per line so all six fit without running off screen. Any live reading turns
  on a 3 s refresh loop; with all of them off the screen is static and cheap.
- Wallpaper driven by the theme settings: solid colour, gradient, one still picture, a rotating
  folder of pictures, or downloaded online wallpapers. A picture is drawn fully opaque by default,
  its opacity can be lowered (100/90/75/50/25%), and the theme-colour layer over it can be switched
  off — the picture is then untouched and every panel falls back to the transparent glass finish.
- An app grid built from `CATEGORY_LEANBACK_LAUNCHER` plus `CATEGORY_LAUNCHER`, capped at **200**
  apps, sorted for D-pad traversal.
- On Android TV / Google TV it can be chosen as the system Home (priority 1000 `HOME` intent
  filter). Fire OS ignores third-party Home apps on every version; there the screen is opened from
  the app, from its tile, or automatically after every restart unless the checkbox on the landing
  screen is turned off.
- Apps are built **once**: the same tiles are moved between the Home shelf and the Apps grid, and
  each icon, label and hero tint is read from the package manager once per app, not once per focus
  move.
- **Fitted to 1080p**: a 190 dp hero, 112x118 dp tiles with two-line labels, a 134 dp shelf and stat
  cards three to a line. Long labels ("Amazon Game Center") wrap instead of being cut, and nothing
  on the home screen scrolls out of view on the owner's AFTT.

### ThemeActivity — Theme & weather

- **Preview** of the current background with the chosen accent colour.
- **Background** mode: Solid colour · Gradient · Picture · Rotating folder · Online.
- **Wallpapers included with the app** — how many pictures the APK carries, how many are already on
  the device, **Copy to Downloads** and **Use wallpapers folder**.
- **Gradient colours** — **two to five stops**, each with its own colour and its own position in
  percent, plus a direction of 0°, 45°, 90°, 135°, 180°, 225°, 270° or 315°. Select a stop with
  `Stop 1…5`, pick its colour from the 18-swatch palette, and move it with `−10% / −5% / +5% /
  +10%`; `Add colour` inserts a stop in the widest gap, `Remove colour` takes the selected one out
  (never below two). The preview is the real renderer, so it matches the home screen exactly.
- **Picture** — pick a still image; the picker scans every volume's `Pictures`, `Download`,
  `Download/Wallpapers`,
  `DCIM`, `DCIM/Camera` and the root of shared storage, and the chosen image is copied into app
  storage so it survives the source being deleted.
- **Rotating folder** — folder, order (sequence or random) and interval (1, 5, 15, 30, 60, 180 or
  360 minutes); the folder is read recursively, so subfolders work.
- **Online wallpapers** — category suggestions fetched from the Wallhaven API; downloads are cached
  in app storage.
- **Wallpaper transparency** — 100/90/75/50/25% opacity for the picture, and an On/Off background
  colour layer over it. Off removes the colour layer entirely; the rail, tiles and cards then always
  use the transparent glass finish, whatever glass style was stored.
- **Glass finish** — Auto · Smoke · Milky, the panel treatment the home screen draws with.
- **Theme profiles** — the whole look as one package you can export, import and apply:
  - a profile carries the background colour, accent, wallpaper mode, gradient stops and angle, glass
    finish, the picture (when one is set) and the widget toggles;
  - **Current theme** is seeded from the live settings the first time this screen opens, and
    **Milky Glass** is built in (black wallpaper + milky white glass);
  - **Apply profile** writes it and returns to the launcher, **Save current** stores today's look
    under that name, **Export profile** writes `/sdcard/DebloatTV/themes/<name>.dtvtheme`;
  - **Import from folder** lists the `.dtvtheme` files in that folder and adds the one you pick as a
    saved profile (Fire OS 5 has no document picker, so `adb push` a package there and import it);
  - **Delete profile** removes a saved or imported profile; the built-ins stay.
- **Your name**, **Weather updates** (5, 15, 30, 60 or 180 minutes; stored value clamped to
  1–1440), **Home widgets** toggles.
- **Save**, **Defaults**, **Reset home** and **Backups**. Save and Reset both write a settings
  backup first and confirm with a caution dialog; Backups opens the snapshot list and can restore
  any of them.

Weather comes from Open-Meteo; the location is looked up from the public IP (ip-api.com, falling
back to ipapi.co). The last reading is cached in preferences and shown when offline.

### BackupActivity — Settings backup

- Every preference the app owns (theme, wallpaper choice, opacity and background layer, glass
  finish, widgets, saved theme profiles, blocking flag, disabled-package list) is written to
  `/sdcard/DebloatTV/backups/settings-<stamp>.txt` as `type|key|value` lines.
- **Back up now** takes one on demand. **Restore** shows a caution dialog, writes a safety copy of
  the current state first, then replaces the preference file in one synchronous commit, so a restore
  is itself undoable. **Delete** removes a single snapshot.
- Automatic safety copies are taken before: theme Save, Reset home, applying a theme profile,
  changing the Home app, disabling the stock launcher and writing a boot logo. `Store.snapshot()`
  and `Store.restore()` are the only places that read or write the whole preference set.

### SystemActivity — System home & boot

- **Home app** — names the activity the Home key resolves to, lists every app that answers the Home
  intent (the firmware launcher, `com.amazon.firehomestarter`, DeBloatTV, Amazon Settings here), and
  offers `Use as Home` per app. The request is `cmd package set-home-activity <component>` with a
  `pm set-home-activity` fallback, and its raw output is printed. `Open Home settings` opens the
  firmware's own picker, which needs no shell at all.
- **Stock launcher** — detects it by known package names (`com.amazon.tv.launcher`,
  `com.google.android.tvlauncher`, `com.google.android.apps.tv.launcherx`, `com.android.tv.launcher`)
  and offers disable / re-enable. Disabling the stock launcher is what stops it drawing over a
  replacement Home at boot. The package is recorded with `Store.markApplied`, so Restore re-enables
  it; the raw `pm disable-user` output and the `pm list packages -d` check are shown.
- Everything is capability-honest: Fire OS 5 refuses package control and ignores third-party Home
  apps, so on this stick the screen prints the real refusal — adbd accepts `127.0.0.1:5555` and then
  sends nothing, which the app names as Amazon's on-device ADB block (CVE-2024-27350) — and changes
  nothing. Android TV / Google TV with shell access get the working path.

### BootLogoActivity — Boot logo

- Android has no boot-logo API: it is a raw flash partition drawn by the bootloader. The screen
  therefore starts by opening a root shell and finding a partition named `logo`/`splash` under
  `/dev/block/by-name`, `/dev/block/bootdevice/by-name` or a platform `by-name` directory. It never
  writes `boot`, `bootloader`, `recovery` or `aboot`.
- Controls: **Back up current logo** (full `dd` of the partition to
  `/sdcard/DebloatTV/bootlogo-<partition>.img`), **Choose a BMP…** (uncompressed 24/32-bit only — the
  format U-Boot/MTK splash readers understand), **Write chosen image** (typed `WRITE` confirmation,
  refuses without a backup and without a valid BMP) and **Restore backup**.
- Without root the controls never appear: the screen says the bootloader is locked and that only a
  vendor firmware update changes the logo on retail Fire TV / Android TV / Google TV hardware. That
  is the true answer for this AFTT; the working path is for rooted, bootloader-unlocked boxes.

---

## 3. How telemetry blocking works

`TelemetryVpn` is a real `VpnService`, but the tunnel carries **DNS only**:

- The tun interface owns a single address, `10.7.7.1/32`, and a route only to itself, so no user
  traffic is captured. Apps' DNS queries are steered in by pointing the VPN's DNS servers at that
  address.
- A query for a blocklisted name is answered locally with **NXDOMAIN**. Everything else is forwarded
  to `1.1.1.1:53` and the reply is wrapped back to the asking app as an IPv4/UDP packet.
- Matching is suffix-based (`Blocklist.isBlocked`), so one entry covers every regional host of a
  network; the active suffix set is snapshotted when the tunnel opens instead of being rebuilt per
  packet.
- Counters (`blocked`, `forwarded`) and `lastBlocked` are volatile statics the UI reads.

Reliability details that matter on a TV that sleeps, wakes and reboots:

- The start/stop decision is the user's **intent** (`Store.blockingDesired()`), not the service's
  state. `BootReceiver` restarts the tunnel after `BOOT_COMPLETED`, `QUICKBOOT_POWERON`,
  `SCREEN_ON` and `USER_PRESENT`, with retries and a watchdog.
- The receiver is registered at `priority="1000"` because Fire OS broadcasts boot as an ordered
  broadcast behind Amazon's own receivers; at priority 0 it may run late or not at all.
- Establishing a VPN can be refused while the system is still settling, or another VPN can take the
  single slot afterwards. The service retries (`RETRY_MS` = 5 s, up to 3 attempts) and a watchdog
  re-checks every 30 s, resets and asks the boot receiver to retry when it loses the tunnel.
- Changing "Block ads inside apps" sends `ACTION_RELOAD`, which rebuilds the blocklist snapshot on
  the running tunnel — no stop/start, no drop in connectivity.

Because only DNS is captured, hosts contacted by literal IP, or adverts served from the same CDN as
the video stream, cannot be blocked this way. That is a deliberate limit: blocking the content CDN
would break playback.

---

## 4. The blocklist

`Blocklist.java` holds two independent arrays and the only two decision points:

- `telemetry()` — **36** domains: Amazon device metrics and metric uploaders, Amazon ad-system
  beacons, Google/Fire OS measurement, crash reporting, usage statistics and similar first-party
  tracking. **Always blocked** while the sinkhole runs.
- `ads()` — **84** domains: the ad networks apps embed (AppLovin, Unity Ads, ironSource, Vungle,
  Chartboost, AdColony, Google Ads, Amazon Ads, MoPub, Pangle, …). Blocked **only** while
  *Block ads inside apps* is on (default on).
- `active(boolean blockInAppAds)` returns the union — 120 domains with ads on, 36 with it off — and
  `activeCount`, `telemetryCount`, `adsCount` feed the status lines.
- Content hosts (`amazon.com`, `m.media-amazon.com`, `graph.facebook.com`, video CDNs) are
  deliberately **absent**, so shopping, playback and sign-in keep working.

`Blocklist` imports nothing from Android, which is what makes it testable on a desktop JVM:

```bash
# in a temp folder, with Blocklist.java copied in and a small main() harness
javac Blocklist.java Check.java && java Check
```

The expected counts are 36 / 84 / 120 / 36.

---

## 5. Firmware capability gating

`Capabilities.java` decides once what the firmware can do, and the UI disables the rest with an
explanation rather than failing at the end of a run.

| Capability | Fire OS 4/5 (SDK ≤ 22) | Fire OS 6+ / Android TV / Google TV | Rooted |
| --- | --- | --- | --- |
| DNS sinkhole (telemetry + ads) | yes | yes | yes |
| `pm disable-user` package control | **no** — the shell uid is denied | yes | yes |
| Third-party Home replacement | **no** — Fire OS keeps its launcher | yes | yes (Fire OS still keeps its own) |
| Reports on shared storage | yes (write permitted up to API 28) | needs `MANAGE_EXTERNAL_STORAGE` or all-files access | yes |

`Prerequisites` surfaces the same conclusion on the landing screen, and `Capabilities.platformLine()`
prints it on Diagnostics.

---

## 6. Where things are stored

**Preferences** — one `SharedPreferences` file, `debloattv` (`Store.java`), holding:

- what was applied/disabled (`applied_packages`) and the tick state of every debloat/speedup row;
- `blocking_enabled` (user intent) and `block_in_app_ads`;
- home: name, wallpaper path, `wallpaper_mode`, gradient start/end, rotate folder/order/minutes,
  online category, current rotation picture and timestamp;
- `home_glass_style` (`auto`/`smoke`/`milk`), `theme_profiles` (every saved profile, one text
  block each), `boot_logo_partition` (last logo partition touched), `wallpaper_opacity` (10-100)
  and `wallpaper_scrim` (the colour layer over a picture);
- `home_background`, `home_accent`, `boot_home` (+ `boot_home_on_by_default`, the one-time
  migration marker), `weather_interval_minutes`, widget toggles;
- animation backups (`anim_*`) taken before animations are disabled.

**Shared storage**

- `/sdcard/DebloatTV/` — text reports written by the Diagnostics screen
  (`<title>-<yyyy-MM-dd_HH-mm-ss>.txt`, including device, Android version and timestamp).
- `/sdcard/Download/Wallpapers/` — the app's own wallpaper folder: **Copy to Downloads** puts the
  bundled pictures there, a chosen picture is copied in as `wallpaper.jpg`, and online wallpapers
  are downloaded there. Delete a file there and it is gone from the app as well. A
  subfolder on purpose, so the owner's own photos are never overwritten.
- `/sdcard/DebloatTV/themes/` — exported theme packages (`<name>.dtvtheme`, a ZIP with
  `profile.txt` and an optional `wallpaper.jpg`) and the drop folder for **Import from folder**.
- `/sdcard/DebloatTV/bootlogo-<partition>.img` — a byte-for-byte backup of the logo partition, taken
  before any write and used by **Restore backup**.
- `/sdcard/DebloatTV/backups/settings-<stamp>.txt` — full settings snapshots (manual and automatic
  safety copies), restored by **Settings backup**.

**App-private storage** — copied still pictures, the rotation cache and downloaded online
wallpapers live under the app's files/cache directories and disappear when the app is uninstalled.

---

## 7. Source map

Everything is in `android/java/com/debloattv/app/` (43 files, ~12,800 lines), no layout XML — the
views are code.

| File | Role |
| --- | --- |
| `MainActivity.java` | Landing screen, prerequisite card, module entry points |
| `HomeActivity.java` | The launcher: Amazon-style rail, Apple-TV-style hero, shelves, wallpaper modes, widgets, rotation scheduling |
| `ThemeActivity.java` | Appearance, gradient editor, glass finish, theme profiles, wallpapers, weather interval, widget toggles |
| `ThemeProfile.java` | Android-free profile model: capture/apply against a store, text form (JVM-testable) |
| `Profiles.java` | Profile storage, `.dtvtheme` ZIP export/import, built-in Milky Glass |
| `SystemActivity.java` | Home-app picker, stock-launcher disable/enable, link to the boot-logo tool |
| `SystemHome.java` | Home-intent query, current/stock Home detection, `set-home-activity`, disable/enable |
| `OsSettings.java` | The firmware's settings screens, filtered to the ones this build resolves |
| `BootLogoActivity.java` | Backup, choose-BMP, typed-confirmation write and restore for the logo partition |
| `BootLogo.java` | Root-only logo partition discovery, `dd` backup/restore/flash, BMP validation |
| `BackupActivity.java` | Snapshot list: back up now, restore (with safety copy), delete |
| `Backup.java` | Settings snapshots in `/sdcard/DebloatTV/backups` and describe/restore helpers |
| `WrapRow.java` | Wrapping row used by `Ui.row`, so no control runs past the screen edge |
| `Gradient.java` | Android-free stop list: parsing `#RRGGBB@40`, ordering, percentage clamps, interpolation (JVM-testable) |
| `GradientBackdrop.java` | Drawable that paints those stops at any angle through a `LinearGradient` shader |
| `DebloatActivity.java` | Sinkhole controls, DNS check, catalogue with per-package notes |
| `SpeedupActivity.java` | Performance, storage and animation actions |
| `RestoreActivity.java` | Undo per package and per area |
| `DiagnosticsActivity.java` | Read-only readings, app-compatibility scan and report writing |
| `AppCompat.java` | Android-free "can this app run here" decision (targetSdk vs firmware, ABI coverage); JVM-testable |
| `SuggestionsActivity.java` | Bloat & memory: suggested packages, disable action, RAM ranking |
| `Suggestions.java` | The built-in bloat list, installed filtering, label/memory formatting |
| `Meminfo.java` | Android-free `/proc/meminfo` numbers and `dumpsys meminfo` parsing (JVM-testable) |
| `TelemetryVpn.java` | DNS-only `VpnService`, watchdog, reload |
| `BootReceiver.java` | Boot/screen-on restarts with retry and back-off |
| `Blocklist.java` | Telemetry and ad domain sets, suffix matching |
| `Catalog.java` | Curated package list with descriptions and warnings |
| `Capabilities.java` | Firmware feature gating |
| `Prerequisites.java` | Pre-flight checks shown on the landing screen |
| `Shell.java`, `Adb.java`, `Access.java` | Root/adb shell, loopback-only `127.0.0.1:5555` client (source-bound, sockets closed on failure), shared session |
| `Keys.java` | Input-event helpers for remote keys |
| `Cleanup.java` | File and cache reclamation |
| `Store.java` | All persisted state |
| `Ui.java` | Screen scaffolding, buttons, checkboxes, focus handling |
| `Theme.java` | Colours and shared drawing |
| `Wallpapers.java` | Scanning, decoding, caching, rotation helpers |
| `BundledWallpapers.java` | Lists the APK's `assets/wallpapers` and copies them to `Download/Wallpapers` |
| `WallpaperOnline.java` | Wallhaven search + download |
| `Weather.java`, `Stats.java` | Weather lookup/cache and live system readings |

Resources are only `res/values/{colors,strings,styles}.xml` plus launcher/banner drawables and
`res/drawable/chip_bg.xml`; the build script generates the icons.

---

## 8. Permissions

Declared in `android/AndroidManifest.xml`:

| Permission | Why |
| --- | --- |
| `INTERNET`, `ACCESS_NETWORK_STATE` | Weather, online wallpapers, the prerequisite network check |
| `READ_EXTERNAL_STORAGE` | The picture picker and rotation folders |
| `WRITE_EXTERNAL_STORAGE` (`maxSdkVersion="28"`) | Copying bundled wallpapers into `Download/Wallpapers` on older firmware |
| `MANAGE_EXTERNAL_STORAGE` | The same on newer firmware, when the user grants all-files access |
| `READ_MEDIA_IMAGES` | Android 13+ picture read, asked for when all-files access is refused |
| `READ_LOGS` | Speedup's log-buffer read — granted once via `pm grant` |
| `WRITE_SECURE_SETTINGS`, `WRITE_SETTINGS` | Animation scales and other secure settings |
| `KILL_BACKGROUND_PROCESSES` | Stopping background apps |
| `RECEIVE_BOOT_COMPLETED` | Restarting the sinkhole after a reboot |

`READ_LOGS` and `WRITE_SECURE_SETTINGS` are `signature|privileged` permissions: Android will not show
a dialog for them. Grant them once from a computer (see below); without them only those specific
Speedup actions are unavailable.

---

## 9. Building the APK

### Requirements

- Windows with PowerShell 5.1+ (the build script is PowerShell only).
- Android SDK with **build-tools 36.0.0** and **platform android-34** under
  `%LOCALAPPDATA%\Android\Sdk`.
- **JDK 21** at `C:\Program Files\Android\openjdk\jdk-21.0.8` (the script points `JAVA_HOME` there;
  edit `$Jdk` at the top of `build.ps1` if your JDK lives elsewhere).
- No Gradle, no Maven, no network access required for the build itself.

`build.ps1` performs every step by hand: `aapt2 compile` → `aapt2 link` (generates `R.java`) →
`javac -source 8 -target 8` against `android.jar` → `jar` → `d8` → inject `classes.dex` and the
bundled wallpapers into the APK → `zipalign` → `apksigner sign` → `apksigner verify` → SHA-256.

### Commands

```powershell
# debug build, installed to the connected device when -Install is given
powershell -NoProfile -ExecutionPolicy Bypass -File android\build.ps1 -Install

# release build (signed with android/release.keystore)
powershell -NoProfile -ExecutionPolicy Bypass -File android\build.ps1 `
    -Release -Version 1.5.0 -VersionCode 19
```

Output goes to `android/dist/DebloatTV-<version>-universal.apk` with a matching `.sha256` file.
Debug builds land in `android/DebloatTV.apk`. Both `android/build/` and the APKs are git-ignored.

The build prints package name, version, ABI note, min/target SDK, size, SHA-256 and the absolute APK
path. Bump `-Version`/`-VersionCode` for every release; versionCode must increase or Android refuses
the upgrade.

### Signing

- Release builds use `android/release.keystore`, alias `debloattv`, RSA 4096, 10950-day validity.
- If the keystore or its password file is missing the script creates them: the password is written
  to `android/release-keystore.txt`. **Both files are git-ignored and must be kept** — losing them
  means future builds cannot upgrade an installed copy.
- Debug builds use `android/debug.keystore` (`androiddebugkey`, password `android`), also ignored.

---

## 10. Installing and upgrading

On the TV, enable *ADB debugging* (Fire TV: Settings → My Fire TV → Developer options; Android TV:
Settings → System → About → tap Build several times, then Developer options → USB debugging). Then,
from a computer with `adb`:

```bash
adb connect 192.168.1.27:5555     # accept the prompt on the TV
adb install -r DebloatTV-1.5.0-universal.apk
```

`-r` keeps data, so preferences, blocking intent, theme and widgets survive an upgrade. A signature
mismatch means the installed copy was signed with a different keystore: it has to be uninstalled
first, which also erases its settings *(the app itself never uninstalls anything)*.

Optional one-time grants that Android will not prompt for:

```bash
adb shell pm grant com.debloattv.app android.permission.READ_LOGS
adb shell pm grant com.debloattv.app android.permission.WRITE_SECURE_SETTINGS
```

The app also has its own ADB path: it connects to `127.0.0.1:5555` from the device itself, so package
control works without a computer once debugging is on. Local access is enforced — the socket's
source address is bound to `127.0.0.1`, the TV's LAN address is never dialled, and every failed
attempt closes its socket. Root, when present, is used first. On Fire OS that local path is refused
by the firmware itself (CVE-2024-27350: connections that start on the device are dropped), so the
app reports the block and stops probing for ten minutes instead of leaving adbd wedged.

---

## 11. Bundled wallpapers

The nine sample pictures in the project-root `Wallpapers/` folder are packaged inside the APK as
`assets/wallpapers/*` **at build time** (`build.ps1` stages them after the dex is added). They are not
committed to git, so the repository carries no second copy; a build without the folder still
succeeds and simply produces an app with no bundled pictures.

In **Theme & weather → Wallpapers included with the app**:

- **Copy to Downloads** writes them to `/sdcard/Download/Wallpapers/`, skipping files that are already
  there at the same size, then asks the media scanner to index the folder so the TV gallery sees
  them. The storage access that firmware actually needs is requested at that moment (all-files
  access on Android 11+, the runtime storage permission on Android 6-10); if it is refused the
  screen says so in the firmware's own terms instead of failing silently.
- The picture picker and *Choose folder…* browse **volumes**, not one hard-coded path: internal
  storage, then memory cards and USB drives (Android TV mounts them under `/storage`, Fire OS under
  `/mnt`). A folder the firmware returns no listing for is reported with that reason and a shortcut
  to the storage screen, never as an empty dialog. Choosing *Rotating folder* with no folder set
  opens the picker immediately.
- **Use wallpapers folder** points the rotation at `Download/Wallpapers` and switches the
  background to *Rotating folder* in one action, so the folder the app keeps its pictures in is what
  gets shown.
- The still-picture picker also lists `Download/Wallpapers`, so copied samples can be chosen
  individually.
- `Wallpapers.folder(context)` is the one place that decides the path: `Download/Wallpapers` when the
  firmware allows writes there, otherwise the app-specific external folder (never a permission
  error). The screen says which one it got. Nothing is written under `Android/data` unless that is
  the only writable place — the default is the public `Download` folder.

Expect a ~16 MB APK once the samples are inside (about 280 KB without them).

Verification without a device:

```bash
unzip -l android/dist/DebloatTV-1.5.0-universal.apk | grep assets/wallpapers
# extract and compare byte for byte against Wallpapers/
```

---

## 12. Remote-control navigation

- Screens open with focus already on the first useful control (`Ui.focusFirst`), so the D-pad works
  immediately without pressing Down.
- Buttons, checkboxes, chips and colour swatches are all focusable; the focus state is drawn, not
  implied by colour alone.
- Text fields release the D-pad: Left/Right move the cursor inside the field, Up/Down leave it, so
  you cannot get trapped typing a name or a hex value.
- `Keys.java` centralises the key handling; nothing depends on touch.

---

## 13. Recovery and troubleshooting

**The TV's adbd stops answering.** Fire OS 5's adbd can wedge after a refused connection or a burst
of `uiautomator dump` calls; `adb devices` then says `offline` while the box still pings. Power-cycle
the TV (pull the power for a few seconds); there is no on-box fix.

**The app says local ADB is blocked.** That is the firmware, not the app: Amazon's Fire OS refuses
ADB connections that start on the TV itself (CVE-2024-27350, blocked since February 2024), so
`127.0.0.1:5555` and the TV's own LAN address both accept TCP and stay silent. Use a PC's `adb`
(`adb connect <tv-ip>:5555`) or a rooted box. The app reports the block once, closes the socket and
does not retry for ten minutes, because a connection that is never accepted is what wedges adbd.

**Blame the device before the app.** Check *Diagnostics* and the landing screen's prerequisite card
first: they report the actual shell state, VPN state and firmware limits. Use **Show log** for the
raw connection output.

**VPN consent is gone or the tunnel will not stay up.** Start blocking again and accept the system
prompt. If another VPN app (Blokada, a commercial client) holds the slot, Android keeps only one:
stop the other one. The watchdog resets and retries by itself when it loses the tunnel.

**`pm disable-user` fails on Fire OS 5.** Expected — the firmware denies package-state changes to
the shell uid. Use telemetry blocking, which needs no root and works there.

**A change made the TV behave oddly.** *Restore* re-enables packages, restores animation scales and
resets home/theme changes per area. Nothing was uninstalled, so a restart plus Restore returns the
box to its previous state.

**Wallpapers do not appear / the folder list is empty.** The picker needs shared-storage access:
Android 11+ (Android TV 12-14 included) hides every folder outside the app behind
`MANAGE_EXTERNAL_STORAGE`, and a runtime storage permission does **not** replace it on those builds.
Touching *Choose folder…*, *Choose picture…* or *Copy to Downloads* opens the system screen for
all-files access the first time, and repeats the action once it is granted. From a computer the same
grant is: `adb shell appops set com.debloattv.app MANAGE_EXTERNAL_STORAGE allow`. On Fire OS 5
(API 22) the install-time storage permission is already granted, so a folder that still fails to
list is a mount problem — check the volume list for the USB drive or memory card instead.

**Reports.** Diagnostics can write a timestamped text report to `/sdcard/DebloatTV/`; it includes the
device, Android version and the readings, which is what a bug report needs.

---

## 14. Compatibility

| Device / firmware | Result |
| --- | --- |
| Fire TV Stick 2nd gen, Fire OS 5.2.9.5 (SDK 22, AFTT) | Reference device. DNS blocking, clean home, theme, wallpapers, speedup, restore all work; package control is unavailable there by design. |
| Fire OS 6/7 | Everything works, including `pm disable-user`. |
| Android TV / Google TV | Everything works, and the clean home can be chosen as the system Home app. |
| Rooted boxes | Root shell is used when available; every feature works. |
| Phones / tablets | Runs (minSdk 21) but the UI is landscape and built for a D-pad; it is not a supported target. |

---

## 15. Release history

| Version | versionCode | Summary |
| --- | --- | --- |
| 1.13.3 | 34 | The app's wallpaper folder moves to the public `Download/Wallpapers` (no more hidden app folder), *Copy to Downloads* quotes the real OS error instead of always blaming a permission, and one-click `scripts/Start.bat` / `Stop.bat` / `Install.bat` / `Uninstall.bat` do one action each |
| 1.13.2 | 33 | Wallpaper and rotation-folder pickers ask for the storage access the firmware really needs (all-files access on Android TV 11+, the runtime permission on Android 6-10), browse internal storage, memory cards and USB drives, and report a folder the firmware refuses to list instead of showing an empty list |
| 1.13.1 | 32 | Local ADB is enforced loopback-only (source-bound socket, LAN never dialled) and fails fast with the real reason instead of `java.net.SocketTimeoutException`; a failed attempt closes its socket and is not retried for ten minutes, so probing no longer wedges adbd |
| 1.13.0 | 31 | Wallpaper opacity (100-25%) and an optional background colour layer that hands every panel to the transparent glass finish; full settings backups with automatic safety copies before every destructive action; all rows wrap so no button or label leaves the screen |
| 1.12.0 | 30 | System Home section with the firmware's own settings screens, Home-app replacement and stock-launcher disable (capability-gated), and a root-only boot-logo tool with backup/restore |
| 1.11.0 | 29 | Exportable theme profiles (settings + wallpaper as one `.dtvtheme` package), built-in Current theme and Milky Glass, three glass finishes, and a home re-fitted so no label or panel is cut at 1080p |
| 1.10.2 | 28 | Tools section scrolls, so every tool button stays on screen at 1080p |
| 1.10.1 | 27 | Smoked-glass panels strong enough to guarantee label contrast over gradients and photos; hero text measured against its own wash |
| 1.10.0 | 26 | WCAG contrast engine, glass surfaces, wallpaper-tone harmonisation, scaled icon bitmaps with teardown, and a one-press memory profile |
| 1.9.2 | 25 | Landing on the Tools section now focuses the first tool control instead of the Home rail item |
| 1.9.1 | 24 | One tile per app (moved between shelf and grid) with icons, labels and hero tints cached; DeBloatTV opens after every restart by default, switchable off from the app menu |
| 1.9.0 | 23 | The home screen becomes a launcher — Amazon-style left rail plus an Apple-TV-style hero that follows focus — and gradients take up to five colours with per-stop percentages and eight directions |
| 1.8.0 | 22 | Diagnostics names the apps this firmware cannot run (newer-Android builds, wrong-ABI native code) and checks shared storage with a real write/remove |
| 1.7.0 | 21 | Per-tracker ticks that work without package control: a stored domain allow-list the DNS sinkhole honours |
| 1.6.0 | 20 | *Bloat & memory* screen: 24 suggestions filtered to installed packages, reversible disable, RAM ranking from `dumpsys meminfo` |
| 1.5.0 | 19 | Sample wallpapers bundled into the APK; copy to the app's wallpaper folder; *Use wallpapers folder* |
| 1.4.1 | 18 | Blocklist split into 36 telemetry + 84 ad domains; *Block ads inside apps* with live reload |
| 1.4.0 | 17 | Wallpaper modes (colour/gradient/picture/rotate/online), home widgets, 200-app grid, prerequisites screen, undo buttons |
| 1.3.0 | see its release file | Intent-based blocking that survives reboots, boot receiver retries, remote-first focus, weather interval, hex colours |
| 1.2.10 | see its release file | Blocking persistence fixes, watchdog, D-pad escape from text fields |
| 1.2.1 – 1.2.6 | see their release files | Clean home screen, wallpaper and accent colours, weather, diagnostics |
| 1.0.1 – 1.1.0 | see their release files | Debloat catalogue, speedup, restore, adb bootstrap |

Full notes for each release live in `android/dist/RELEASE-<version>.txt`; they state the version,
versionCode, size, SHA-256, and exactly what was verified on hardware and what was not.

---

## 16. Conventions

The repository's `AGENTS.md` is the authority; the rules that shape this app:

- No AndroidX, no Gradle, no support libraries — plain framework APIs and views built in code.
- Java 8 source/target; no lambdas that would change the class-file version.
- Every action must be reversible and idempotent; never uninstall; gate a feature by capability
  instead of forcing it on a firmware that refuses it.
- Bump `versionCode` by one for every release and never commit APKs, keystores, `release-keystore.txt`
  or TV screenshots.
- Report raw OS errors verbatim instead of smoothing them over, and say plainly what was verified on
  a device versus what was only compiled.

No licence file is included in this repository; treat the code as all rights reserved unless the
owner adds one.

---

## 17. Roadmap

The full plan — design reasoning, constraints and how each item is verified — is in
**[../ToDos.md](../ToDos.md)**. The app-side summary:

| Milestone | App work |
| --- | --- |
| 1.14 | Action receipts (`/sdcard/DebloatTV/receipts`), full-device snapshot and stepwise restore, launcher takeover watchdog |
| 1.15 | Apps & footprint panel (PSS + install size), DNS insights (top blocked domains, allow-list warnings), measured posture score |
| 1.16 | Read-only fleet endpoint with token auth, profile library with real previews, optional encrypted `.dtvtheme` |
| 2.0 | Reversible scenes, idle-time maintenance, rooted boot-logo wizard, weather/photo-frame accessories |

Everything stays inside the existing rules: API 21, no AndroidX or new dependencies, a caution
dialog and a backup before anything destructive, and a raw refusal instead of a friendly fiction
when the firmware says no.
