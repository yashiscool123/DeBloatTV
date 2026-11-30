# AGENTS.md — DeBloatTV

Personalised agent contract for this repository. It is adapted from the structure of
`F:\New OpenCode Project\YS IPTV\.agents\AGENTS.md`, rewritten around what DeBloatTV actually is:
a rootless debloat / de-telemetry / speedup app for Fire TV, Android TV and Google TV, plus a local
Bun web tool that discovers and connects ADB devices.

Two halves, one repo:

| Half | Path | Stack |
|---|---|---|
| TV app | `android/` | Java (no AndroidX, no Gradle), built with SDK tools via `android/build.ps1` |
| Desktop tool | `src/`, `public/`, `scripts/`, `DebloatTV.bat` | Bun HTTP server on `127.0.0.1:4747`, plain HTML/CSS/JS, no npm dependencies |

---

## 1. Core Responsibilities

- Ship an app that performs real debloat, telemetry suppression and speedup work — never a mockup,
  never a dry run, never a placeholder action that cannot execute.
- Keep every action re-runnable: disable is skipped when already disabled, deletes are skipped when
  the file is gone, restore always has a list.
- Never uninstall packages, never touch user data outside what the user ticked.
- Stay honest about firmware limits: report the device's own error instead of a friendly fiction.
- Keep the desktop tool a loopback-only, single-user utility.

## 2. Hard Device Truths (verified, do not re-litigate)

Target device: Amazon **AFTT** (Fire TV Stick 2nd gen), **Fire OS 5.2.9.5**, Android **5.1.1**,
**SDK 22**, ~895 MB RAM, at `192.168.1.27:5555`.

Verified on that device:

- `pm disable-user --user 0`, `pm disable` → `SecurityException: Permission Denial ... uid=2000`.
  Fire OS 5 denies package-state changes even to the `adb shell` uid.
- `pm hide` returns `new hidden state: false` and changes nothing. Do not build on it.
- `pm grant` of signature permissions (`CHANGE_COMPONENT_ENABLED_STATE`) is refused.
- `pm trim-caches` → `SecurityException ... CLEAR_APP_CACHE`; `pm clear` on other apps is unavailable.
- `settings put global` from an app needs **WRITE_SETTINGS** on this build (WRITE_SECURE_SETTINGS
  alone is not enough). `READ_LOGS` and `WRITE_SECURE_SETTINGS` are only obtainable with
  `adb shell pm grant com.debloattv.app ...`.
- The device's own adbd refuses connections that originate on the device: loopback connects are
  dropped, and unaccepted sockets pile up in the listen queue and can wedge adbd for the PC too.
  This is Amazon's own block, CVE-2024-27350 (see AFTVnews, February 2024). Confirmed on the AFTT:
  from the TV, both `127.0.0.1:5555` and `192.168.1.27:5555` accept TCP and return zero bytes, while
  the PC's session on the same listener works.
  Therefore the app probes **127.0.0.1 only**, once, with short timeouts, closes the socket on every
  failure, and caches the refusal (60 s in `Access`, 10 min in `Shell`). Never re-add the device's
  own LAN address as a candidate.
- A VPN without a default route is never used as the resolver. The DNS blocker works by routing the
  physical network's IPv4 DNS servers (`1.1.1.1`, `8.8.8.8`, `1.0.0.1` here) into the tunnel as
  `/32` routes, and must run as a **foreground service** or Fire TV reaps it.
- Fire OS 5 has no `sort`, `head`, `wc`, `nc`, `toybox`, no `su`, and `settings` has no `list`
  subcommand. Do not assume GNU/BusyBox tools in on-device scripts.

Consequence: on this firmware, package disabling cannot execute. The app must say so, show the raw
`SecurityException`, and point at the DNS blocker (which does work). On rooted boxes or Android
TV / Google TV firmware that permits it, the same `pm disable-user` path executes and is verified
with `pm list packages -d`.

## 3. Task Persistence

- Persistent state lives in `SharedPreferences` through `app/Store.java`: applied packages,
  animation backups, blocking-enabled flag.
- Nothing important may live only in an Activity field; assume the process can be killed between
  screens.
- Reports are written to `/sdcard/DebloatTV/` by `Store.writeReport(...)`. Keep them additive and
  timestamped; never overwrite an earlier report.

## 4. Failure Recovery

- The blocker must come back after a reboot when the user left it on (`BootReceiver` +
  `Store.blockingEnabled()`), and must survive process death (foreground service).
- The ADB probe must fail fast (~8 s total), never hang a screen, never spam adbd, and close its
  socket on every failure — a leaked half-open socket is what wedges adbd.
- On a refused connection, report the firmware error verbatim, then offer the path that works.
- Deleting a file: try `File.delete()` first, then `rm -rf` through the shell; verify the file is
  actually gone before counting it as reclaimed.
- If a device stops answering ADB entirely, tell the user to reboot the TV; do not loop reconnects.

## 5. Verification Discipline

A feature counts as done only after it was exercised and the device state was read back.

- Build: `powershell -File android/build.ps1 -Release -Version X.Y.Z -VersionCode N` must exit 0.
- Install: `adb -s 192.168.1.27:5555 install -r android/dist/DebloatTV-X.Y.Z-universal.apk`.
- Check the effect, not the UI:
  - logs cleared → `adb shell logcat -d -s <TAG>` is empty
  - animations → `adb shell settings get global window_animation_scale`
  - blocker → `adb shell dumpsys connectivity | grep "type: VPN"` plus `ping` of a blocked and an
    allowed domain
  - deletion → `adb shell ls` and free space
  - package disabling → `adb shell pm list packages -d`
- Raw device output goes into the on-screen log and logcat tag `DebloatTV`.
- Never report "works" for something only compiled. Say what was exercised, what was not, and why.

Shell mechanics on this machine: Git Bash; `adb` at
`%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe`; wrap adb calls in `timeout`; prefix paths that
start with `/` with `MSYS2_ARG_CONV_EXCL='*'` so MSYS does not rewrite them.

## 6. User Confirmation

- Ask before anything irreversible or surprising: uninstalling, clearing another app's data,
  disabling a package the user did not tick, changing global settings outside the app's own scope.
- Bulk file deletion always requires explicit ticks. "Select all" must never include the user's own
  backups by default.
- Never start the VPN blocker silently; it changes device networking and needs system consent.

## 7. Reliability & Resource Management

- Target 895 MB RAM: no bitmaps bigger than the screen, no unbounded lists, no polling loops that
  outlive the screen (`Handler` callbacks removed in `onPause`).
- Screens share one shell session (`Access`), never one per tap.
- Close sockets, streams and tunnels in `shutdown()`; `stopForeground(true)` on stop.
- Keep the APK dependency-free and small (currently ~237 KB). No native libraries — the APK must stay
  universal (arm, arm64, x86, x86_64).

## 8. Code Map (read before editing)

```
android/
  AndroidManifest.xml      permissions, activities, VPN service, boot receiver
  build.ps1                aapt2 -> javac -> d8 -> zipalign -> apksigner, release + dist bundle
  make-icons.ps1           mipmaps, adaptive icon, Fire TV banner from art/icon-source.png
  java/com/debloattv/app/
    MainActivity           landing screen, access status, blocking status
    DebloatActivity        package control + DNS blocker toggle + live counters
    SpeedupActivity        logs, RAM, caches, animations, fstrim, bulk storage reclaim
    RestoreActivity        pm enable for recorded packages, animation restore
    TelemetryVpn           VpnService DNS sinkhole (foreground), /32 routes to physical resolvers
    Blocklist              telemetry/ad domains
    BootReceiver           restarts the blocker after boot
    Adb / Shell / Keys     self-ADB client, root-first shell, RSA key in prefs
    Catalog                package lists + protected-package guard
    ThemeProfile          exportable look: settings + optional wallpaper bytes, text/zip form
    Profiles              .dtvtheme export/import, built-in Current theme and Milky Glass
    SystemActivity        Home-app picker, stock-launcher disable/enable
    SystemHome            HOME-intent query, set-home-activity, disable/enable
    OsSettings            the firmware's settings screens, filtered to what resolves
    BootLogoActivity      backup / choose BMP / typed-confirm write / restore
    BootLogo              root-only logo partition discovery, dd, BMP validation
    BackupActivity        settings snapshots: back up, restore, delete
    Backup                snapshot files in /sdcard/DebloatTV/backups
    WrapRow               wrapping row returned by Ui.row
    Store / Ui / Cleanup / Access
  res/                     values, drawable selectors, generated icons and banner
  art/icon-source.png      source artwork for the icon pipeline
  dist/                    release artifacts (apk, sha256, RELEASE-<version>.txt)
src/                       desktop tool: adb.ts, scanner.ts, transfer.ts, server.ts
public/                    index.html, app.js, style.css
scripts/debloattv.ps1      Windows lifecycle for the desktop tool
```

## 9. Engineering Guidelines

- Java 8 language level, no third-party libraries, views built in code, one Activity per screen.
- Every user-visible action must map to a real call: `shell.run(...)`, `Settings.Global.putInt`,
  `ActivityManager.killBackgroundProcesses`, `File.delete`, `VpnService.establish`.
- Guard destructive on-device work with `Catalog.isProtected(...)` (Android core, TV middleware,
  launcher, input, Play services, OTA).
- Keep the desktop tool dependency-free and loopback-only; do not expose new network surfaces.
- Prefer editing existing files over adding new modules.

## 10. Documentation

- `README.md` documents the desktop tool; keep it accurate when that half changes.
- Every release writes `android/dist/RELEASE-<version>.txt` (version, versionCode, size, SHA-256,
  module summary, known limits).
- Device/firmware findings that cost real debugging time belong in section 2 of this file.
- `ToDos.md` owns the roadmap (milestones, differentiators, backlog). Move an item out of it when it
  ships, and keep the "Explicitly not planned" list accurate — it is the contract that keeps the app
  local-only and honest.
- When something is knowingly broken, record it (`KnownIssues.md` at the repo root if it grows) and
  mention it in the release notes; do not bury it.
- The repository is MIT-licensed: `LICENSE` at the root holds the terms, `README.md` names it in a
  short License section, and `android/README.md` points at the same file. Keep those three in step
  instead of describing the code as all rights reserved.

## 11. Build Automation

- One entry point: `android/build.ps1`.
  - `-Release` signs with `android/release.keystore` and writes `android/dist/`.
  - `-Install` pushes to the connected device.
- The build regenerates icons, compiles resources, dexes, zipaligns and verifies the signature.
  A build that skips `apksigner verify` is not finished.
- Toolchain: JDK 21 (`C:\Program Files\Android\openjdk\jdk-21.0.8`), build-tools `36.0.0`,
  `platforms/android-34/android.jar`. There is no Gradle and no Android Studio project.
- Always produce a **universal** APK: `minSdk 21`, `targetSdk 34`, no `lib/` entries.
- Auto check-in to GitHub after every feature.


## 12. Release & Versioning Rules

- Routine fix / feature: patch bump, e.g. `1.0.1 → 1.0.2`.
- Notable feature set: minor bump, e.g. `1.0.x → 1.1.0`.
- Rework or breaking change: major bump, `1.x → 2.0.0`.
- Always increment `versionCode` by +1 per release, and pass it explicitly:
  `-Version 1.0.2 -VersionCode 4`.
- A release consists of: APK + `.sha256` + `RELEASE-<version>.txt` in `android/dist/`, and the same
  version installed on the target device.
- Never delete or rotate `android/release.keystore` or `release-keystore.txt`: updates only install
  over the existing app when signed with the same key. Never print the password.
- Commit only when the user asks; commit source and docs, never `dist/*.apk`, keystores or captured
  screenshots of the user's TV unless asked.

## 13. Grounding & Hallucination Control

- Never claim a package, permission, setting or command exists on Fire OS 5 without checking it on
  the device.
- Never invent package names, domains or firmware behaviour. `Catalog` and `Blocklist` are the
  sources of truth for those lists.
- If a capability cannot be verified (no second device, no root), say so explicitly: "cannot verify
  here" is a valid answer, an invented success is not.
- Quote device output when explaining a refusal; do not paraphrase it into something softer.
- Never describe a button as working because the code path exists.

## 14. Testing & Validation

- There is no unit-test harness in this repository; do not pretend coverage numbers exist.
- Validation is: build exits 0, signature verifies, APK installs, the touched screen renders, and the
  device state changes as intended (section 5).
- For the desktop tool: `bun run start`, open `http://127.0.0.1:4747`, exercise the changed endpoint.
- Report anything that could not be run (device asleep, adb offline, no root) as a limitation.

## 15. Security & Secrets

- The desktop tool binds loopback only; keep it that way.
- Signing material and passwords stay local. Never paste them into chat, logs, code or commit
  messages.
- Do not add telemetry, analytics or network calls to the TV app. It talks to the device and to DNS
  resolvers only.
- Keep `aapt2`/`d8` invocations free of user-supplied paths from untrusted input.

## 16. Bad Decisions to Avoid

- Re-adding self-ADB LAN candidates, long ADB timeouts, or retry loops that wedge adbd.
- A "blocker" that only logs intent, or a debloat screen that reports success without
  `pm list packages -d` confirmation.
- Blocking domains that break playback (Prime Video ads/CDN) instead of telemetry.
- A VPN with a default route (it captures all traffic and breaks the device).
- Adding AndroidX, Gradle, or a UI framework "for convenience".
- Baking `versionName`/`versionCode` into the manifest instead of the build parameters.
- Committing build outputs, keystores, or TV screenshots into the repository.

## 17. Firmware findings on the test stick (2026-11)

- Model AFTT, Fire OS 5.2.9.5, Android 5.1.1 (SDK 22), 895 MB RAM, at 192.168.1.27:5555.
- There is **no `cmd` binary**: `/system/bin/sh: cmd: not found`. Anything built on
  `cmd package ...` (including `set-home-activity`) cannot work here; use `pm`, `am`, `settings`.
- A third-party `CATEGORY_HOME` app is ignored by Fire OS. With `HomeActivity` installed and
  focused, `dumpsys activity activities` still reported
  `mResumedActivity: com.amazon.tv.launcher/.ui.HomeActivity_vNext`. Report the clean home as an
  in-app home on Fire TV, and as a real system Home only on Android TV / Google TV.
- `uiautomator dump` on this build writes an empty hierarchy for some windows; prefer screenshots
  and `dumpsys activity`.
- Injected input (`input keyevent`, `input tap`) can land in whatever window Fire OS puts in front,
  not in the app that was just started. Do not drive the remote blindly while verifying UI; the
  owner may also be using the TV.
- Adb self-connect, `pm disable-user`, `pm trim-caches` and protected-package behaviour are as
  recorded in sections 5 and 13; nothing in 1.1.0 changes that.

## 18. Capability gating and theming (1.2.x)

- `Capabilities.java` is the single place that decides what this firmware can do:
  `packageControlUnavailable()` is true for Amazon devices on SDK <= 22; `homeReplacementPossible()`
  is false for all Fire OS. Screens must ask it instead of running a doomed command.
- On Fire OS 5 the Debloat checkboxes are disabled and unchecked, the run button is disabled, and a
  banner quotes the refusal. Nothing is attempted. On Android TV / Google TV nothing is gated.
- `Theme.java` holds colour maths (luminance, scrim, shade, hex parse); `Wallpapers.java` owns
  scanning, copying and downscaling pictures. Home colours and wallpaper live in `Store`
  (`home_background`, `home_accent`, `home_wallpaper`) and are re-applied in `HomeActivity.onResume`.
- App tiles keep their own dark card and a fixed light label, so a light page background does not
  make app names invisible.
- Screen coordinates: the stick is **1920x1080**. `screencap` returns native pixels, so a 960 px
  preview must be scaled by 2 before using `input tap`. A tap on a non-button TextView in the home
  chip row sometimes only focuses it; a second tap activates it.

## 19. Boot behaviour on Fire OS 5 (1.2.6)

- `BOOT_COMPLETED` is an **ordered** broadcast on this firmware and is queued behind Amazon's own
  boot broadcasts. With the receiver at priority 0 it was never invoked at all (no log, no
  `onRecDuration` in `dumpsys activity broadcasts`, and the record sat with `dispatchTime=--`
  behind ~69 active ordered broadcasts). Declaring `android:priority="1000"` on the filter made it
  run at about 51 s of uptime.
- The receiver also listens for `QUICKBOOT_POWERON`, `SCREEN_ON` and `USER_PRESENT`, and only opens
  the clean home while `SystemClock.elapsedRealtime() < 4 min`, so ordinary wake-ups are not
  hijacked. An 8 s alarm retries in case the launcher draws over the activity.
- The boot home is on by default since 1.9.1 (`Store.startHomeOnBoot()`, checkbox on the landing
  screen turns it off; the stored `boot_home` wins once `boot_home_on_by_default` exists, which is
  written on the first read so an old stored `false` from the opt-in era is migrated once). It does
  not give the app the Home key: pressing Home still shows Amazon's launcher.
- Verifying a boot feature means `adb reboot`, waiting for `sys.boot_completed`, then reading
  `dumpsys activity activities` and `logcat -s DebloatTV`; a screenshot alone cannot tell whether
  the launcher or the app is in front.

## 20. Persisting the telemetry sinkhole across restarts (1.2.10)

- `Store.blockingDesired()` is the user's decision and the only source of truth. The Debloat screen,
  the boot receiver and the status texts all read it; the running service is never used as a proxy
  for the choice, because Fire OS tears the VPN down at will.
- The first `builder.establish()` after boot returns **null** even though `VpnService.prepare()`
  reports consent (`vpn: establish returned null; vpn consent present`). Retry instead of giving up:
  the service retries through `BootReceiver.retryBlocking()` (5 s), the boot receiver alarms at +20 s
  and +60 s, and `HomeActivity.onResume` asks again. In practice the sinkhole is enforcing ~70 s
  after `adb reboot` without any user action.
- `establish()` can also return a descriptor for a tunnel the system never attaches (Fire OS reports
  `Attempting to register duplicate agent for type 17`). `TelemetryVpn.isActive()` therefore asks
  `ConnectivityManager` for a `TRANSPORT_VPN` network; a descriptor without one is discarded,
  `stopSelf()` runs, and the retry alarm starts a clean instance.
- Android allows one VPN at a time and this stick has Blokada (`org.blokada.fyra`) installed, which
  auto-starts at boot. `logcat` shows `Vpn: Switched from com.debloattv.app to org.blokada.fyra` and
  the sinkhole goes dead. A 30 s watchdog in the service detects the missing VPN network, reports
  "another VPN took the tunnel" and retries every 30 s, but the app cannot reclaim the slot while
  the other VPN holds it. Never report "Active" from the service's own flag.
- Use `dumpsys connectivity | grep -c "type: VPN"` (expect 1), `ping device-metrics-us.amazon.com`
  (expect "unknown host") and `logcat -s DebloatTV` together when checking that blocking is real.

## 21. TV remote navigation, theme swatches, weather interval (1.3.0)

- A screen with no focused view ignores the D-pad completely. `Ui.screen()` posts
  `Ui.focusFirst(root)` and `HomeActivity` focuses its first tile (or first chip when there are no
  apps), so every screen opens usable with a remote.
- Selectable text is a focus trap on API 21: `TextView.setTextIsSelectable(true)` makes the view
  focusable, so the log panes are explicitly made non-focusable in `Ui.log()`.
- A focused `EditText` swallows D-pad up/down (it moves the cursor and never leaves the view).
  `ThemeActivity.allowDpadEscape(...)` re-routes those two keys to `focusSearch`, and the theme
  screen puts its colour swatches before the name field so the first stop is not a text box.
- Colour swatches are plain `View`s: they need `setFocusable(true)`, `setFocusableInTouchMode(true)`,
  `setClickable(true)` and a `contentDescription` for accessibility. `styleDot` draws three distinct
  states (white ring = focus, accent ring = selected, faint ring = plain). Focus and selection both
  write the hex into the field via `showHex`, which is what "hex picked up from the selection" means.
- Interval/preset controls use `Ui.chip` + `Ui.styleChip` with `res/drawable/chip_bg.xml`, which has
  `state_focused` before `state_selected` so the focus ring is never hidden by the selected fill.
- Weather refresh is scheduled, not polled: `HomeActivity` posts `weatherRefresh` for
  `Store.weatherIntervalMinutes()` after every successful fetch, and on resume when the cached
  reading is older than the interval. The note reads "x min ago · every N min". The interval lives in
  `Store` (`weather_interval_minutes`, clamped 1..1440, presets in `Store.WEATHER_INTERVALS`) and is
  set in Theme & weather. It only refreshes while the clean home is on screen; there is no weather
  background service.
- `uiautomator dump` DOES work for this app's own windows on this firmware (it returns an empty
  hierarchy only for some Amazon windows), and `focused="true"` plus `bounds` in the dump is the
  cheapest way to verify D-pad traversal without a screenshot:
  `adb shell uiautomator dump /sdcard/ui.xml; adb shell cat /sdcard/ui.xml | tr '<' '\n<' | grep 'focused="true"'`.
  Key events for the same checks: `input keyevent 20/19/21/22` (down/up/left/right), `23` (OK), `4` (back).
- Looping `uiautomator dump` every ~1 s wedges adbd on this stick: the device still answers ping but
  `adb devices` shows `offline` and only a reboot of the TV clears it. Dump sparingly, add sleeps of
  2 s+, and never put a dump inside a tight 60-iteration loop.

## 22. Wallpaper modes, home widgets, prerequisites (1.4.0)

- `Store.wallpaperMode()` is one of `colour`, `gradient`, `picture`, `rotate`, `online`. Installs
  from before 1.4.0 fall back to `picture` when a wallpaper path exists, otherwise `colour`.
- Gradient stops live in `Store.gradientStart()` / `gradientEnd()`. Text colour is computed from
  `Theme.blend(start, end)` so a light gradient does not get light text.
- Rotation: `HomeActivity.advanceWallpaper()` reads `Wallpapers.picturesIn(folder)` (recursive, up to
  4 levels), picks the next in order or a random different one, stores it as `currentPicture` with a
  timestamp and schedules the next change for `rotateMinutes`. Because the timestamp is persisted the
  interval is honoured across restarts instead of reshuffling on every resume.
- Online: `WallpaperOnline` queries `https://wallhaven.cc/api/v1/search?q=<category>&categories=111
  &purity=100&sorting=random&atleast=1920x1080` (public, SFW, no key), returns six suggestions with
  thumbnails, and `Wallpapers.download()` stores full images under `files/wallpapers/`. Thumbnails
  are cached as `thumb-<hash>.jpg` in the same folder.
- Home widgets are flags in `Store` (`show_clock`, `show_weather`, `show_ip`, `show_memory`,
  `show_storage`, `show_cpu`, `show_network`, `show_bandwidth`). `Stats` reads them from public APIs
  and `/proc/stat`; CPU and bandwidth are deltas between two samples, so the first reading after a
  screen opens is a dash - that is expected, not a bug. The stats tick only runs while the home is
  resumed and at least one live widget is on.
- All launcher apps are listed (cap 200, was 24). Apps without a launcher entry cannot be tiles;
  there is no way to launch them.
- `Prerequisites.all(context, shell)` is the single place that decides what is missing. The landing
  screen renders a tick or a cross per item and a Re-check button; a cross never blocks the rest of
  the app.
- Undo paths: `Store.resetHome()` (everything), `Store.resetWidgets()` (widget flags), `Wallpapers.clear()`
  (picture file), all wired to the Restore screen and to the theme screen's Reset home action.

## 23. In-app ad blocking (1.4.1)

- `Blocklist` has two lists: `telemetry()` (36 domains, always blocked) and `ads()` (84 domains,
  blocked while `Store.blockInAppAds()` is true, the default). `Blocklist.active(boolean)` is the
  one set the VPN matches; `Blocklist.isBlocked(host, boolean)` is the same decision for tests.
- Never block content hosts. `amazon.com`, `www.amazon.com`, `m.media-amazon.com`, the AIV/AVOD CDNs
  and `graph.facebook.com` (login, not Audience Network) must stay resolvable or playback and sign-in
  break. Ads stitched into a stream from the content host, and ads fetched from hardcoded IPs, cannot
  be removed by DNS at all - say so instead of implying a full ad blocker.
- `TelemetryVpn` snapshots the active set when the tunnel opens and logs its size. `ACTION_RELOAD`
  (via `TelemetryVpn.reload(context)`) shuts the tunnel down and re-opens it so a toggle applies at
  once; the boot path re-reads the same flag on its own.
- Matching is suffix based (`name` equals a domain or ends with `.domain`) and iterates stored
  suffixes instead of allocating a set per packet. The previous per-packet `new HashSet(...)` was
  the single hottest allocation in the DNS worker.
- `Blocklist.java` has no Android imports, so its matching can be checked on the host JVM with
  `javac Blocklist.java Check.java` in a temp folder. Do that when the device is unavailable; the
  APK build does not exercise any blocking logic.

## 24. Bundled wallpapers (1.5.0)

- The sample pictures live in the project-root `Wallpapers/` folder, which is deliberately not in git
  (see `.gitignore`). `android/build.ps1` stages them into `assets/wallpapers/` inside the APK at
  build time with a plain ZIP entry loop after the dex is packaged - do not copy them into
  `android/assets` by hand, or the repository doubles in size and the two copies drift apart.
- A build run without `Wallpapers/` still succeeds and produces an app with no bundled pictures;
  `BundledWallpapers.count()` returns 0 and the theme screen says so. Never make the build depend on
  those files.
- `Wallpapers.folder(context)` is the single owner of the path (since 1.13.3): the public
  `Download/Wallpapers` when it is writable, otherwise the app-specific external folder. Never write
  wallpapers straight to `getFilesDir()`, `getExternalFilesDir()` or `Pictures/` from an Activity —
  the owner asked for pictures to be visible in Download, and `Android/data` is the last resort only.
- `BundledWallpapers.copyToPictures()` copies into that folder, skips files already present at the
  same size, and rescans it with `MediaScannerConnection` so the TV gallery sees them. It returns a
  `Result` (copied, failed, folder, first OS error) — quote `problem`, because "storage permission"
  was wrong for every failure that was not a permission (a read-only mount, a full volume, a
  missing provider).
- `Wallpapers.scan()` includes that folder per volume so copied samples show up in the "Choose
  picture…" dialog, and `Wallpapers.picturesIn()` (used by rotation) already walks subfolders.
- "Use wallpapers folder" sets `Store.rotateFolder()` to it and switches the mode to `rotate` in one
  action; that is the intended path for using the device's own pictures.
- Online wallpapers download into the same folder; thumbnails stay in the app cache through
  `Wallpapers.downloadCached`, so six 1 MB thumbnails never appear in the owner's Download folder.
- Verify packaging without a device: `unzip -l android/dist/DebloatTV-<v>-universal.apk | grep
  assets/wallpapers` and `cmp` each extracted entry against the source picture. A 16 MB APK is
  expected once the 9 sample pictures are inside.

## 25. Suggested bloatware and the RAM reading (1.6.0)

- `Suggestions.java` holds the prebuilt list (24 entries: Fire TV preloads, dead Google TV services,
  preinstalled streaming apps) with name, note and a risk tag (`SAFE` / `CAUTION`). It is a suggestion
  list, not an action list.
- **Only installed packages are offered.** `Suggestions.installed(context)` checks every entry with
  `PackageManager`, so a name that does not exist on a given firmware can never appear as tickable;
  this is also why an imprecise entry is harmless rather than dangerous. `Catalog.isProtected()`
  entries are dropped even if they match.
- The app still never uninstalls. `SuggestionsActivity` disables (through `Shell`, verified with
  `pm list packages -d`, recorded via `Store.markApplied`) and prints the manual
  `adb shell pm uninstall --user 0 <pkg>` command for a permanent removal. Do not add an uninstall
  button here.
- Do not add launcher, Appstore, Play services, OTA or live-TV packages to the suggestion list, and
  do not invent package names: an entry must be one you can name exactly, and it must carry a plain
  description of what breaks without it.
- Memory is read, not estimated: `Meminfo.read()` parses `/proc/meminfo` and `Meminfo.parse()` reads
  the `Total PSS by process` ranking out of `dumpsys meminfo`, with the per-pid `TOTAL` rows as a
  fallback. `Meminfo` must stay free of Android imports so it can be compiled and run on a desktop
  JVM: `javac -d out Meminfo.java Check.java` in a temp folder, with real dumpsys text from both
  formats. That is the only blocking logic-free class besides `Blocklist` that is worth testing
  off-device.
- A caveat for the UI: a high PSS is a measurement, not a verdict. Say so in any text
  that shows it, or users will disable their launcher.

## 26. Per-tracker blocking ticks (1.7.0)

- Symptom that started this: on Fire OS 5 every package row in Debloat & telemetry is greyed, so a
  remote user cannot tick anything there. That is the capability gate, not a focus bug - do not
  "fix" it by enabling `pm disable-user` rows on firmware that refuses them.
- The working control is "Trackers to block (one row per server)": one checkbox per telemetry
  domain, ticked meaning blocked. `Store.allowedDomains()` holds the exceptions (`domains_allowed`),
  `Blocklist.active(blockAds, allowed)` removes them, and `TelemetryVpn.open()` snapshots that set,
  so a tick survives reboots through the same path as the rest of the blocking intent.
- Reload once per edit group: `DebloatActivity` debounces `TelemetryVpn.reload()` 600 ms after the
  last tick (`reloadVpn` runnable). Ticking 36 rows must not restart the tunnel 36 times. Any bulk
  change (Block all trackers) clears the list first, then sets ticks with `updatingDomains` true so
  the listeners do not write back mid-loop.
- Status text must report what is blocked, not what the list holds: every count goes through
  `Blocklist.activeCount(blockAds, allowedDomains)`.
- `Ui.check` sets focusable/clickable explicitly. Never rely on the default for a tick box: a vendor
  theme overriding widget focus is exactly the class of bug the remote user reports as "cannot
  select anything".
- `Blocklist` stays Android-free, so the allow-list logic is testable off-device with
  `javac Blocklist.java Check.java`; cover 120/36, one allowed domain (119/35), ads domains with the
  ads toggle off, unknown entries, an all-allowed list, and suffix matching for allowed subdomains.

## 27. Apps that "do not work" on this stick (1.8.0)

- Symptom that started this: File Manager Plus 3.8.4 opens and closes at once. It is **not** storage.
  `logcat -b crash` shows the process dying before any activity runs:
  `java.lang.NoSuchMethodError: No virtual method getSystemService(Ljava/lang/Class;)…` inside
  `com.alphainventor.filemanager.sharing.QuickShareProvider.onCreate`. That method is API 23; this
  firmware is API 22 (5.1.1). `dumpsys package com.alphainventor.filemanager` shows
  `targetSdk=36 versionName=3.8.4` — the APK installs because its `minSdkVersion` is low, but it was
  built against a modern SDK. No outside tool can patch another app's code; the remedies are an
  older build of that app or a different app.
- Movian 7.0.287 is the other kind: `UnsatisfiedLinkError … couldn't find "libm7.so"` with
  `nativeLibraryDirectories=[/vendor/lib, /system/lib]`, i.e. the APK carries `lib/x86` and the stick
  is ARM. Check with `aapt2 dump badging <apk> | grep native-code` before blaming the app.
- `DiagnosticsActivity` now lists this itself under **Apps that may not run here** (`AppCompat`),
  reading each installed third-party APK's `targetSdkVersion` and its `lib/<abi>` entries. A newer
  target Android is reported as a warning, never as a verdict — Netflix, Hotstar and similar run fine
  with a modern targetSdk. A missing ABI is the only hard failure.
- Storage itself was healthy on the reference device and is now checked, not assumed: `/data`
  ext4 rw, `/mnt/shell/emulated` fuse rw, `df /sdcard` 5.9 G with 2.6 G free, no `EXT4-fs error` or
  `I/O error` in `logcat`/`dmesg`, and `BootReceiver … Checking for fsck errors` with nothing after
  it. The Diagnostics storage line writes and removes one file in `/sdcard/DebloatTV/` so a read-only
  or half-mounted shared storage is reported as an error instead of as an app that "cannot open
  files".
- `AppCompat` is Android-free (`reason`, `apkAbis`, `releaseName`) and is checked on the host JVM
  against real APKs pulled from the stick; `DiagnosticsActivity` only supplies the numbers.

## 28. The launcher and the gradient engine (1.9.0)

- `HomeActivity` is now a launcher rather than one app row: an Amazon-style **left rail**
  (`Home` / `Apps` / `Tools`, clock, weather, sinkhole state) and an Apple-TV-style **hero banner**
  that repaints with the icon, name, package and averaged colour of whichever tile has focus.
  `showHero(info)` reads the icon into a 24x24 bitmap and averages opaque pixels; anything darker
  than luminance 40 is ignored in favour of the accent, because a near-black icon makes an invisible
  wash. That bitmap is the only allocation per focus move - do not enlarge it.
- Section switching is **click-only on purpose**. Wiring `showSection` into the rail's
  `OnFocusChangeListener` (the Amazon behaviour) left the heading and the body disagreeing when
  focus moved on to a tile or came back after `onResume`: the label said "Tools" while the app shelf
  was still painted. Browsing the rail must never change the page.
- `focusSomething()` picks a target per section (first shelf tile, first grid tile, otherwise a rail
  item). A hidden `HomeBody` still reports `getVisibility() == VISIBLE`, so never use it to decide
  whether a tile can take focus; check the section instead.
- The gradient is no longer a two-colour `GradientDrawable`. `Gradient` (Android-free, host-JVM
  tested with 32 assertions via `javac Gradient.java Check.java`) holds 2-5 stops with positions,
  and `GradientBackdrop` paints them at any of eight angles through a `LinearGradient` shader whose
  endpoints are projected onto the rectangle's half-diagonal. `GradientDrawable` cannot do either.
- Stored form is `#RRGGBB@40|#RRGGBB@100` in `Store.gradientStopsRaw()`; installs from before 1.9.0
  have only `home_gradient_start/end`, so `gradientStopsRaw()` synthesises the two-stop list on read
  and `setGradientStopsRaw()` keeps those legacy keys in step. Ends are pinned to 0% and 100% and a
  middle stop may never cross a neighbour (`normalise()`); `nudgeStop()` clamps against the actual
  neighbouring positions so the order cannot flip while editing.
- Text contrast over a multi-stop gradient uses `Gradient.blend()` (the colour halfway along), not
  the average of two ends.
- Parsing trap worth remembering: `0x80000000` is `Integer.MIN_VALUE`, so it cannot be a sentinel
  for "unparseable colour". `Gradient.isColour()` validates the text first; a half-alpha black stop
  silently vanished before that fix.
- The same focus/remote caveat as section 21 applies to verifying this screen: the owner may be
  using the TV while you inject keys, and `uiautomator dump` can then describe a different activity
  than `mResumedActivity` reports. Read `mResumedActivity` in the same command as the dump.

## 29. One tile per app and the default boot home (1.9.1)

- `HomeActivity.loadApps()` used to call `tile(info)` twice, once for the shelf and once for the grid,
  so every app had two views and two decoded icons on an 895 MB stick. There is now one list of
  `tiles`, and `placeTiles(grid)` moves those same views into `appsRow` or into `appsGrid` rows of
  six. Moving views keeps their identity; do not "simplify" it back into two build loops.
- Icons, labels and hero tints are cached per package (`iconCache`, `labelCache`, `tintCache`), so a
  focus move repaints the banner without touching `PackageManager` again. The 24x24 average is still
  computed once per app, and the caches are cleared in `loadApps()` because a package may have been
  updated.
- `Store.startHomeOnBoot()` now defaults to **true** and writes `boot_home_on_by_default` on first
  read. That marker is the migration: installs from the opt-in era stored `false` as the old default,
  so it is flipped once, after which the landing-screen checkbox ("Open DeBloatTV after every
  restart") is the only owner. Turning it off must still survive reboots.
- `focusSomething()` now sends focus to the first Tools button when the Tools section is showing.
  Landing on the Home rail with the Tools page painted made the first OK press look dead; the rail
  is only the fallback when nothing else can take focus.
- `BootReceiver` schedules two home retries (8 s, 40 s) because Amazon's launcher can be drawn again
  after the first attempt; both stay inside the 4-minute boot window. The request codes are 11/12 so
  they cannot collide with the VPN retries.

## 30. Glass, measured contrast, and launcher memory (1.10.x)

- `Theme` now owns a WCAG 2.1 contrast engine: `luminance`/`contrastRatio` use the sRGB curve, and
  `textOn`, `mutedOn` and `ensureContrast` push a colour until it clears 7:1 (body) or 4.5:1 (accent,
  AA). Do not go back to `isLight(...) ? white : black` for anything a user has to read - a mid-grey
  background passes that test and still fails AA. `isLight` (luminance > 0.42) is only a
  light/dark-style switch now.
- `HomeActivity.applyTheme()` measures the **surface** first: gradient middle, flat colour, or the
  wallpaper's average colour harmonised 30% toward the theme background (`Theme.harmonise`). Text,
  accent text, glass text and the hero's own text are all derived from that one value, which is why
  a white theme really does get near-black text instead of white-on-white.
- `Glass.panel(accent, surface, radiusPx, resources)` builds a state list per view (a shared
  `StateListDrawable` keeps its own bounds and would draw 200 tiles at the last tile's size). The
  fill is **80% opaque** on purpose: a 10% frost cannot promise a readable label over a bright
  gradient or photo. Fill direction follows the surface (smoked dark vs white frosted), and the
  focus ring is the accent raised against the panel fill, not the page.
- `Glass.tint()` / `Glass.onGlass()` and `Theme.composite()` are the only places panel colour mixing
  happens. `accentText` (against the page) and `accentGlass` (against the panel) are deliberately
  different fields; using one for both is how a purple accent disappeared on a dark panel.
- Wallpaper mode: `HomeActivity.picture()` caches exactly one decoded bitmap keyed by path, and
  `releaseWallpaper()` clears the ImageView before recycling. Rotation and online wallpaper call
  `applyTheme()` after storing the new path instead of setting the bitmap directly, so the scrim,
  the text colours and the glass all follow the new picture.
- Memory hygiene on this 895 MB stick: icons are drawn once into 96 px bitmaps (`ICON_PX`) and kept
  in `iconBitmaps` for `onDestroy`, the stats strip rebuilds only when the widget set changes
  (`statsSignature`) and is re-tinted in place otherwise, and `onDestroy` recycles the wallpaper,
  every icon bitmap, clears all four caches and removes every handler callback. Measured: PSS
  stayed 39-41 MB across four Home/MainActivity cycles; the launcher alone was 22.9 MB with 35 apps.
- `SpeedupActivity` has a **Fine-tune memory** button: `stopBackground` + `trimCaches` + before/after
  `Cleanup.availableRam`. On the reference stick that went 296 MB -> 438 MB available while
  `pm trim-caches` was refused with `SecurityException: ... CLEAR_APP_CACHE` - quote that rather
  than claiming caches were trimmed.
- The Tools section lives in its own `ScrollView`. With `toolsBody` directly in the weighted frame,
  the second row was clipped by the hint line at 1080p; the D-pad now scrolls it.
- Shared screens use the glass `row_bg.xml`/`chip_bg.xml` (translucent gradient + hairline edge), so
  checkboxes, buttons and chips match the launcher instead of staying flat cards.

## 31. Theme profiles and the re-fitted home (1.11.0)

- A theme profile is the whole home look, not just a colour: theme background, accent, wallpaper
  mode, gradient stops/angle, glass finish, picture still if one is set, and the six widget
  toggles. `ThemeProfile` is Android-free (capture/apply against `Store`, `toText`/`fromText`,
  `slug`, and a `Wallpaper` byte holder); `Profiles` owns the Android side.
- Package format is a ZIP named `.dtvtheme` holding `profile.txt` (`key=value`, one per line) plus an
  optional `wallpaper.jpg`. ZIP rather than a custom container because `java.util.zip` is already in
  the framework and a package can be inspected or hand-edited on a PC.
- Stored in `/sdcard/DebloatTV/themes`. There is **no document picker on Fire OS 5** (the storage
  access framework has no provider), so import lists the packages in that folder and export writes
  there; a file pushed with `adb push` is importable without any permission dance. Profiles the user
  saves also live in `SharedPreferences` (`theme_profiles`, one text block per profile), so a saved
  profile survives the package file being deleted.
- Two profiles exist from the first open of the Theme screen: **Current theme**, seeded from the live
  store (`Profiles.seedCurrent`), and **Milky Glass**, built in (`Profiles.milky`): black solid
  wallpaper, `#F5F6FA` accent, light mode, `glass=milk`.
- Glass finish is now a stored setting (`auto` / `smoke` / `milk`), written by the Theme screen and
  read by `HomeActivity.applyTheme()`. `milk` is `0xD9FCFCFF` over the page with dark text, which is
  what makes white panels readable on a black wallpaper; `auto` keeps the old rule (smoked glass on a
  dark surface, white frost on a light one). Never hard-code a panel colour in an Activity.
- Applying a profile writes every setting through `Store` and returns to the launcher; it does not
  copy the wallpaper into app storage when the profile has no picture bytes, so applying the captured
  "Current theme" leaves the current picture alone instead of clearing it.
- Built-in profiles (and **Current theme**) cannot be deleted; a saved or imported profile can.
- Home layout at 1080p (540 dp tall): hero 190 dp with a 112 dp icon, stat cards three per line so
  six wrap to two rows, shelf 134 dp, tiles 112x118 dp with **two-line** labels. One-line labels at
  108 dp cut "Amazon Game Center" to "Amazon Game...", and six 108 dp tiles at six per row pushed the
  hint line off screen. The app grid is five per row for the same reason. Verify any tile/label change
  on the TV, not in a layout preview.

## 32. System Home, OS settings and the boot logo (1.12.0)

- There is **no API** to become the default Home on Android 5-7. `SystemHome.setHome` therefore runs
  `cmd package set-home-activity <component>` and falls back to `pm set-home-activity`, printing the
  raw output of each attempt. This needs a root or adb shell; without one the screen says so and
  points at the firmware's own picker (`Settings.ACTION_HOME_SETTINGS`, which needs no shell).
- Fire OS 5 still refuses the whole idea: the resolution stays `com.amazon.tv.launcher/...` and
  `pm disable-user` throws the documented `SecurityException`, and the app's own adb never connects
  on this build (`127.0.0.1: java.net.SocketTimeoutException`). Do not "fix" SystemActivity by
  enabling its buttons on Fire OS — it is correct that they report a refusal there. The Fire OS path
  remains "open the clean home after every restart" from `BootReceiver`.
- Disabling the stock launcher is the step that stops it drawing over a replacement Home at boot. It
  is only offered through the same package-control gate, the package is recorded with
  `Store.markApplied`, and Restore re-enables it. Never disable a launcher before the replacement is
  actually the Home app; the confirmation dialog says that.
- The custom launcher exposes the firmware's settings instead of reimplementing them: `OsSettings`
  is a candidate list of `android.settings.*` actions filtered by `queryIntentActivities`, so the
  System rail section shows exactly the screens this build resolves. On the AFTT that is 9 of 15 —
  Storage, Accounts, Date & time, Language, Bluetooth and Location are not shipped and are not shown.
  Verified: the Wi-Fi tile opens `com.amazon.tv.settings.v2/.tv.network.NetworkActivity`.
- Boot logo: Android has no API either. `BootLogo` finds a partition whose name contains logo/splash
  under `/dev/block/by-name`, `/dev/block/bootdevice/by-name` or a platform `by-name`, and only via
  `Shell.root`. It never touches boot, bootloader, recovery or aboot. A `dd` backup is mandatory
  before a write, and the write itself requires the typed word `WRITE` plus a valid uncompressed
  24/32-bit BMP. A wrong-format image blanks the logo until the backup is restored; it does not
  touch the system. Rooted boxes with an unlocked bootloader are the only place the controls appear;
  on this AFTT the screen reports no root and that a vendor update is the only official route.
- Verification of these screens is UI plus raw logcat: `mResumedActivity` for the launched settings
  activity, and `logcat -s DebloatTV` for the `syshome:` / `bootlogo:` lines that carry the command
  output. Nothing here can be proven by the build passing.

## 33. Backups, wrapping rows and wallpaper transparency (1.13.0)

- `Store.snapshot()` dumps every preference as `type|key|value` (`S/I/B/L/F/SS`), and
  `Store.restore()` clears and rewrites them in one synchronous `commit()`. These are the only two
  places that touch the whole preference file; do not add a second ad-hoc reset path.
- `Backup.safety(store, reason)` is called **before the first write** of anything that changes more
  than the current form: theme Save, Reset home, profile apply, Home-app change, stock-launcher
  disable and boot-logo write. It writes `/sdcard/DebloatTV/backups/settings-<stamp>.txt`; on the
  AFTT a snapshot is 55 settings / ~1.7 KB. When adding a destructive action, add its safety copy
  and a caution dialog in the same change.
- Caution dialogs go through `Ui.caution(...)` (title, what changes, explicit confirm label). The
  boot-logo write still needs the typed `WRITE` on top, because it is a raw partition write.
- `Ui.row` now returns `WrapRow`, a flow layout: children keep their natural width and wrap to the
  next line when the row is full. This is what keeps the fifth button reachable at 1080p. Any new row
  of buttons/chips must use `Ui.row`, not a bare horizontal `LinearLayout`. `WrapRow` still extends
  `LinearLayout`, so existing `LinearLayout row = Ui.row(...)` call sites compile unchanged.
- Wallpaper: `wallpaper_opacity` (10-100, default 100) sets `ImageView.setAlpha`; `wallpaper_scrim`
  (default true) controls the harmonised colour layer over a picture. With the scrim off, the picture
  is untouched and `HomeActivity.applyTheme()` forces the glass style to `auto`, so panels stay
  transparent glass even when the stored style is `milk` — verified on the AFTT with a 50% picture:
  no colour layer, glass rail/tiles, labels still readable.
- Both settings travel in a theme profile (`opacity=`, `scrim=`), so an imported `.dtvtheme` carries
  the same transparency as the exported one. Older profiles without the keys default to 100% and
  scrim on.

## 34. Shared-storage access for the wallpaper pickers (1.13.2)

- Symptom that started this: on Android TV 14 and on Fire OS 5.1.1 the picture and rotation-folder
  pickers could not use a folder even after the storage permission was granted. The manifest had
  declared `MANAGE_EXTERNAL_STORAGE` since 1.5.0, but nothing ever asked for it, so on API 30+ every
  `File.listFiles()` outside the app's own directory returned null and the dialog looked empty.
- `Wallpapers.storageGranted(context)` is the single check: `Environment.isExternalStorageManager()`
  on API 30+, the runtime READ_EXTERNAL_STORAGE grant on API 23-29, true on API 21-22 (install-time
  permission). `Wallpapers.storageProblem(context)` is the one message, quoted in the UI verbatim.
  Do not add a second storage predicate in an Activity.
- `ThemeActivity.ensureStorageAccess(...)` opens `ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION`, then
  `ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION`, then the runtime dialog, remembers the action in
  `pendingAfterAccess` and runs it from `onActivityResult`/`onRequestPermissionsResult`/`onResume`
  once access is real. The `...Now` methods do the work and never re-ask, which is what stops a
  grant-then-back-out loop.
- `Wallpapers.volumes(context)` lists internal storage first, then parents of `getExternalFilesDirs`
  and readable mounts under `/storage` and `/mnt`, skipping `emulated`, `self`, `shell`, `secure`,
  `asec`, `obb`, `media_rw`, `runtime`, `user`, `expand`. The picker starts there (`pickFolder(null)`)
  and `.. up` from a volume root returns to the volume list instead of `/`.
- A null `listFiles()` is reported by `showUnreadable(...)` with the path, the reason and a button to
  the storage screen. Never render it as "No pictures in this folder".
- Choosing *Rotating folder* with no folder stored opens the picker at once; an empty folder paints
  nothing, which is indistinguishable from a broken wallpaper otherwise.
- Not verified on hardware: the AFTT's adbd was `offline` when this shipped, so the build and the
  host-side compile are the only checks. Verify on a device with a picture in `/sdcard/Pictures`, a
  folder on a USB drive, and (Android TV) the system screen actually flipping
  `appops get com.debloattv.app MANAGE_EXTERNAL_STORAGE` to `allow`.
- `Copy to Downloads` failing on both the AFTT (API 22) and Android TV 14 is why the copy path now
  reports the raw error and why the default folder moved to `Download/Wallpapers`: a write that the
  firmware refuses can no longer be mistaken for a missing permission.

## 35. One-click batch files (1.13.3)

- Every `.bat` lives in `scripts\` next to `debloattv.ps1`; the repository root holds none.
  `DeBloatTV.bat` (the menu) and the one-action `Start.bat`, `Stop.bat`, `Install.bat`,
  `Uninstall.bat` all compute `ROOT` as `%~dp0..\`, so they work both in a checkout and in the
  deployed `app\scripts\` copy. A batch file moved anywhere else must recompute `ROOT`.
- The four one-action files are wrappers around `scripts/debloattv.ps1`. They are not a second
  implementation: change the PowerShell script, not the batch files.
- `Install.bat` runs `-Action install` (deploy the desktop tool for this user, then `adb install -r`
  the newest `android/dist/DebloatTV-*-universal.apk` on every attached device). `Uninstall.bat`
  runs `-Action uninstall` (remove the TV app when a device is attached, then the local install),
  and it asks for a typed `Y` first because it removes things.
- Missing adb or no attached device is a warning, never a failed install: the desktop half still
  deploys. `-Action tv-install` / `tv-uninstall` do the TV half alone.
- These files must stay CRLF, or `cmd.exe` mis-parses `goto` targets and `set /p` prompts.
- `DeBloatTV.bat` keeps the full menu; do not point it at the new actions and leave the old ones
  broken. Deploy copies all of `scripts\`, and the shortcuts and uninstall entry target
  `app\scripts\DeBloatTV.bat`, so moving a batch file means updating those paths in
  `debloattv.ps1` too.

## 36. Bootloader and root readout (1.13.4)

- `Unlock.java` is the single parser for the readout: `ro.boot.verifiedbootstate`,
  `ro.boot.flash.locked`, `ro.boot.vbmeta.device_state`, `ro.oem_unlock_supported`,
  `sys.oem_unlock_allowed`, `ro.boot.veritymode`, plus the su path and whether a root shell answered.
  It has no Android imports, so the parsing and verdict lines are compiled and exercised on a
  desktop JVM (`javac -d out Unlock.java Check.java`). It must never execute a write.
- `BootFacts.java` reads those keys through `android.os.SystemProperties` reflection, not through
  `Shell`. That is deliberate: on the AFTT the app has neither root nor a usable adb shell (section
  2), so a shell-only readout would be blank on the device that needs it most. Reflection failure
  falls back to `getprop` through whatever shell exists.
- Missing properties stay empty / `null` and are reported as "not reported", never as `0` or as a
  lock state the firmware did not state. Fire OS 5 does not publish every `ro.boot.*` key.
- The verdict is the only interpretation: unlocked only for `orange`, `flash.locked=0` or
  `vbmeta.device_state=unlocked`; "OEM unlocking advertised" only for `ro.oem_unlock_supported=1`;
  otherwise it says a PC exploit is required. The app never offers an unlock action, because no
  Fire TV firmware exposes one.
- Desktop: `src/unlock.ts` (`readUnlock`, `guidesFor`, `notesFor`) backs `GET /api/unlock?serial=…`
  and the **Bootloader & root** card. The guides are a fixed map keyed by model/codename; unknown
  hardware gets an XDA search link, never a guessed procedure. Tank and karat/mantra carry their
  real caveats (December-2019 BROM lockout, Fire OS 8.1.8.5 ceiling).
- Verify by reading the values back: on the AFTT the Fire OS 5 properties may all be absent, which is
  the honest answer; on a Fire OS 8 stick compare `verifiedbootstate` with
  `adb shell getprop ro.boot.verifiedbootstate`. A compile alone does not prove the reflection path
  on an old vendor build.`
