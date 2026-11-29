# DeBloatTV — roadmap and open work

This is the forward plan for both halves of the repository: the Android app in `android/` and the
local desktop tool in `src/`. It is a plan, not a promise: every item below has to pass the same bar
as shipped code — it must do something real on a device, be reversible, and be honest when the
firmware refuses.

**The bar for every item**

- Runs on API 21 (Fire OS 5) with no AndroidX, no Gradle, no new dependencies.
- Every action is measured or verified, never reported from intent (see `AGENTS.md` §5).
- Every setting change has a caution dialog and a restorable backup.
- A firmware refusal is shown raw, not smoothed over.

---

## Where DeBloatTV should be different

Most TV "cleaner" apps are a list of checkboxes and a RAM number. Four things this app can do that
they do not:

1. **Receipts, not claims.** Every action produces a before/after reading from the device itself and
   a signed-off report the owner can keep. Already half-built: `Store.writeReport`, the Diagnostics
   report, `Backup` snapshots, `pm list packages -d` verification.
2. **Undo as a first-class feature.** Full settings snapshots already exist. The next step is device
   state (packages, animations, DNS) in the same snapshot, and a watchdog that rolls a launcher
   takeover back on its own if the replacement fails to start.
3. **A launcher that is the control panel.** The System rail already carries the firmware's settings.
   Making the home screen the place where debloat, telemetry and backup are *observed* (live, per
   app) is the differentiator no stock launcher offers.
4. **Rootless first, root optional.** Fire OS 5 blocks package control; the DNS sinkhole still works.
   Every feature is designed to do something useful without root and something better with it.

---

## Milestones

| Milestone | Theme | Ships |
| --- | --- | --- |
| **1.14** | Proof and safety | Action receipts, full-device snapshot, launcher takeover watchdog |
| **1.15** | The home screen as a dashboard | Per-app footprint, DNS insights, posture score |
| **1.16** | Fleet and portability | App ↔ desktop pairing, profile library, encrypted packages |
| **2.0** | Scenes and automation | One-press reversible scenes, scheduled maintenance, root wizard |

---

## 1.14 — Proof and safety

### Action receipts `[M]`

- Every mutating action (disable, trim, clear logs, apply profile, launcher change, DNS reload)
  records: timestamp, exact command, the device's own output, and a **before/after reading**
  (`pm list packages -d`, `settings get global window_animation_scale`, available RAM, blocked
  counter).
- Written to `/sdcard/DebloatTV/receipts/<stamp>-<action>.txt` and summarised in Diagnostics.
- Why unique: competing tools show a toast; a receipt survives the app, the reboot and the argument
  about whether something was actually done.
- Files: new `Receipt.java` (Android-free formatting), hooks in `DebloatActivity`, `SpeedupActivity`,
  `SystemActivity`, `ThemeActivity`.
- Verify: run one action, pull the receipt, compare it with `adb shell` output.

### Full-device snapshot `[M]`

- Extend `Backup` from app preferences to a device snapshot: disabled packages (`pm list packages -d`),
  animation scales, sinkhole intent and domain allow-list, launcher default, wallpaper path.
- Restore is stepwise with per-step output, not one opaque command, and never re-enables a package the
  user did not have disabled in the snapshot.
- Why unique: the app can undo a whole session, not just its own theme.
- Files: `Receipt`, `Backup`, `SystemHome`, `RestoreActivity`.
- Verify on the AFTT what the firmware allows (package state will refuse — the restore must report
  that per step, not fail silently).

### Launcher takeover watchdog `[S]`

- When the stock launcher is disabled on a device that allows it, arm an `AlarmManager` check: if
  DeBloatTV is not the resolved Home after ~90 s, re-enable the stock launcher automatically and log
  the rollback.
- Why unique: the usual way people brick a TV with a launcher swap is a launcher that fails to start;
  this is a seatbelt nobody ships.
- Constraints: needs package control, so it is a no-op on Fire OS 5 — the screen says so.
- Verify: on Android TV hardware or an emulator; cannot be verified on the AFTT.

---

## 1.15 — The home screen as a dashboard

### Per-app footprint `[M]`

- A System tile "Apps & footprint": PSS per app from `dumpsys meminfo` (already parsed by `Meminfo`),
  install size, and the DNS queries the sinkhole saw while that app was in front (`Blocklist`
  counters, best-effort).
- Sort by memory, name or blocked queries; one press opens the app's system page.
- Why unique: ties the two halves of the app — the launcher and the blocker — into one honest view.
- Constraint: per-app DNS attribution needs the query's originating uid; API 22 `VpnService` cannot
  attribute packets. Ship per-domain counters and label the per-app number as **not available on this
  firmware** rather than inventing it.

### DNS insights `[S]`

- Per-domain counters (blocked/forwarded) with the top 20 talkers, reset on demand, and a
  "what breaks if I block this" note for content/CDN domains that must stay allowed.
- Files: `Blocklist` counters, a small panel in `DebloatActivity`, data on the home System section.

### Posture score `[S]`

- A number built from measured facts only: telemetry sinkhole running, trackers blocked this week,
  apps disabled, RAM available, launcher startup cost, unknown-ABI apps installed. Each factor shows
  its raw reading next to the score; trend stored as one line per day on device.
- Why unique: every other "TV booster" score is invented. This one can explain itself, and says
  "cannot measure on this firmware" where it applies.

---

## 1.16 — Fleet and portability

### App ↔ desktop pairing `[L]`

- The app serves a tiny read-only JSON summary on the LAN (`/fleet/info`: model, Android version,
  capabilities, current theme profile, blocked count, last receipt) guarded by a token shown on the TV.
- The desktop tool lists paired TVs, pushes a `.dtvtheme` profile to each, and collects receipts.
- Why unique: theme + debloat policy across several TVs from the same machine that already finds them
  over ADB.
- Constraints: explicit opt-in, token auth, loopback/LAN only, no cloud. New network surface is the
  main review cost — keep it read-only plus one profile-push endpoint, and document it.

### Profile library + encrypted packages `[M]`

- A Library screen grouping exported profiles, with previews rendered by the real `GradientBackdrop`,
  and an optional passphrase that encrypts a `.dtvtheme` (AES via `javax.crypto`, no new dependency).
- Why unique: themes become portable between TVs and people without a cloud account.

### Settings import from other TVs `[S]`

- Read a `.dtvtheme` or a device snapshot from a second TV and show a diff against this one before
  applying ("this changes 6 settings, keeps your wallpaper").

---

## 2.0 — Scenes and automation

### Scenes `[M]`

- One press applies a named, reversible bundle: theme profile + disabled apps + DNS allow-list +
  wallpaper + launcher choice. Each scene records a snapshot first, and "Leave scene" restores it.
- Why unique: turns a pile of toggles into a mode ("Guest", "Kids", "Max privacy") with a guaranteed
  way back.

### Scheduled maintenance `[S]`

- Optional nightly job while the TV is idle: trim caches, drop log buffers, refresh weather, rotate
  wallpapers, verify the sinkhole. Uses `AlarmManager` + `BootReceiver`, no polling service.
- Must report refused steps (this firmware refuses `pm trim-caches`; say so).

### Rooted boot-logo wizard `[M]`

- Pick any picture, convert to the partition's expected BMP in-app, preview it, verify partition size
  before writing, keep the backup automatically, and offer a reboot-to-check step. Still root-only.
- Constraint: cannot be tested on the AFTT (no root); ship behind an explicit "untested on this
  device" line until a rooted box confirms it.

### Launcher accessories `[M]`

- A weather/provider slot system (choose between Open-Meteo, a manual location, or none), a photo
  frame mode for idle TVs, and a screensaver that reuses the current theme without burning RAM.

---

## Desktop tool (`src/`, `public/`)

| Item | Why | Size |
| --- | --- | --- |
| Profile push to a connected TV (`adb push` a `.dtvtheme`) | Completes the export/import loop from a PC | S |
| Receipt viewer for `/sdcard/DebloatTV/receipts` | The TV's proof, on the big screen | S |
| Fleet table: several TVs, their versions and posture summaries | The tool already connects to many at once | M |
| One-click "collect diagnostics" bundle (log + props + report) | Support without asking the owner to type commands | S |
| Scheduled scan + notification when a TV drops off ADB | Catches a wedged adbd early | M |

All of these stay loopback-only and dependency-free.

---

## Explicitly not planned

- Any cloud account, telemetry upload or remote control. The app talks to the device and DNS only.
- Uninstalling packages or clearing another app's data.
- Blocking content CDNs to "remove ads" — it breaks playback.
- A VPN with a default route.
- Faking a capability the firmware refuses (launcher takeover on Fire OS, boot logo without root).
- Adding AndroidX, Gradle or a UI framework.

---

## Backlog (small, unblocked)

| Item | Notes |
| --- | --- |
| Rename/duplicate a theme profile | `Profiles` already stores text blocks; needs a dialog and a name field |
| Delete several backups at once | Multi-select in `BackupActivity` |
| Export receipts as one ZIP | Reuse `Profiles`' zip code |
| Weather: manual location fallback | For TVs whose public-IP lookup fails |
| Larger-text accessibility mode | Scale `Ui` text sizes ~1.2×, verify no clipping at 1080p |
| Per-profile "keep my wallpaper" on apply | Guard in `Profiles.apply` |
| Batch theme export from the desktop tool | Same code path as profile push |
| Rotate wallpapers from a picked folder without copying | Verify Fire OS storage permissions first |

---

## How to pick up an item

1. Read `AGENTS.md` §8–§14 and the matching `android/README.md` section.
2. Add the caution dialog and the `Backup.safety(...)` call in the same change as any destructive
   action.
3. Build with `android/build.ps1 -Release`, install, exercise it on the AFTT, and keep the raw
   logcat/output that proves it.
4. Record a firmware refusal in `AGENTS.md` §2 and a known limitation in the release notes.
