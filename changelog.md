# Changelog - v1.22 TPMS widget, refreshed artwork and spare-card layout (2026-12-28)

* **App icon and vehicle illustration:** use the supplied TPMS indicator for the launcher icon and the supplied car artwork in the dashboard and pairing screen.
* **Circular home-screen widget:** show green when all configured tyres have fresh, healthy readings; red for pressure or temperature problems; yellow for low sensor battery; and grey when readings are missing, cached or stale. Refresh it when readings, alarms or thresholds change.

* **Spare card on the pairing screen:** the fifth card was 120 dp tall but kept the same vertical stack as the four wheel cards (badge + name + sensor ID + *Remove sensor* + status), which needs about 140 dp, so its bottom rows were cut off by the card bounds. The pairing card now uses the same two-column layout as the dashboard when it is short and wide (identity on the left, ID / status / actions on the right), with slightly smaller type, and it is 128 dp tall. The dashboard spare card used a size heuristic (`maxWidth >= maxHeight * 2.2`) that its real 236×128 dp size never satisfied, so it silently fell back to the clipped stack too; both screens now mark the spare card explicitly.
* Version 1.22 (22).

---

# Changelog - v1.21 Real data vs. cache, receiver wipe and moving sensors (2026-12-23)

* **The receiver sends no timestamps:** it just replays its in-memory state every 2 s. The app used to treat "a frame arrived" as "the sensor just measured", so a removed sensor (or the not-yet-fitted spare) kept showing a pressure and a self-renewing "last reading". `TireData` now exposes `lastChangeMs` (when the values actually changed while listening, `null` if only the cache has been seen), `cached`, `firstSeenMs` and `measurementAgeMs()`. The very first frame after connecting is marked as cache; a non-existent sensor stays "Cached" forever, which is exactly how it is told apart from a live one. See issue #7.
* **Tyre card tells the truth:** status `⟳ Cached` and "Last reading: receiver cache (no new measurement)" instead of an invented time; the diagnostic dot shows "Cached data" in amber. Car colours, stale grey-out and the silent-sensor alert now use the proven measurement age, not the re-broadcast.
* **Parser reset on every USB connect**, so no timestamp or "verified" flag leaks from a previous session.
* **Erase the receiver's memory:** Settings → Diagnostics → *Erase USB receiver data* sends the hardware reset (`55 AA 06 58 55`), wiping all paired sensors and cached readings, and resets the parser and local IDs. Confirmation required.
* **Remove a single sensor (safe for testing pairing):** each position card in Settings → Pair sensor has a **🗑 Remove sensor** action. It writes a zero ID to that position only (`55 AA 0A 05 <pos> 00000000`), forgets its ID and cached reading, and leaves the other tyres paired. The protocol has no documented per-sensor erase command — the only wipe the receiver knows is the global reset — so a zero ID is the per-position equivalent. Handy to delete one sensor, re-pair it and check that pairing works without risking the rest.
* **Move sensors (recovered from the original app):** Settings → *Move sensors* implements the *exchange tyres* command (`55 AA 07 03 <pos1> <pos2>`) that existed in the upstream app and was never ported. After rotating the wheels, the receiver re-assigns the two stored sensor IDs; nothing has to be removed or re-paired. Local IDs and readings are swapped too.
* **Standard Android navigation:** the three bottom buttons are gone; a **gear icon** in the dashboard header opens Settings, and Settings links to **Pair sensor**, **Move sensors** and the **diagnostic log**.
* **Renamed:** "ID Study" is now **Pair sensor** (ES: *Emparejar sensor*).
* **Diagnostics:** the report shows `cached=` and `lastMeasured=` (or `never`) per tyre instead of a `lastHeard` that always said "now".
* Version 1.21 (21). New unit tests: cache vs. real measurement, parser reset, exchange frame and in-memory reading swap.

---

# Changelog - v1.20 Pairing screen uses the live car diagram (2026-12-21)

* **Pairing screen car diagram:** the pairing wizard now draws the same `CarDiagram` as the dashboard instead of a static outline plus dots. The wheel of the position being paired pulses in the accent blue and turns green once pairing succeeds, and the wheel colours of the other positions reflect their live state. When the spare tyre is enabled, its fifth wheel is shown too.
* **Shared drawing:** `CarDiagram` gained optional `highlightPositionCode`, `highlightColor`, `highlightAlpha` and `showSpare` parameters, so both screens use one implementation. The old `car_outline.xml` vector is no longer needed and has been removed.
* Version 1.20 (20).

---

# Changelog - v1.19 New icon and redesigned dashboard (2026-12-21)

* **New app icon:** the "TPMS" tyre-with-gauge icon is redrawn as a **golden tyre** (`#E3B341`) with tread notches and a **teal pressure gauge** (`#79D2BE`) in the hub, on the app's dark background. Regenerated for every density (48–192 px) plus the adaptive vector foreground/background and the round variant. The generator lives in `tpms-app/build_icon.py`.
* **Dashboard redesigned** to match the reference layout:
  * flat near-black background (`#1C1D22`) instead of the radial gradient;
  * tyre cards use a **teal-tinted fill** (`#1A2833`) with a **luminous blue border** (`#3E667F`) and **no elevation/shadow**;
  * the car diagram is drawn in Compose (`CarDiagram`) and its **four wheels are painted from the live tyre state**: **green** when the sensor reports normally, **orange** when no data is arriving (or the battery is low), **red** for a pressure / leak / temperature problem;
  * action buttons are now **pill-shaped** chips on the same dark surface.
* **Card colours follow the same rules:** normal cards keep the teal fill; a silent sensor or low battery shows an amber border; pressure/leak/temperature alarms keep the pulsing red.
* Version 1.19 (19).

---

# Changelog - v1.18 Configurable silent-sensor alert (2026-12-21)

* **No more false "sensor offline" alarms after a couple of minutes.** The old fixed 30-second threshold turned any short silence into an alarm. A TPMS sensor legitimately sleeps for long periods (parked car, stable pressure), so this was wrong.
* **Configurable silence threshold:** new **Settings → 📡 Silent Sensor Alert** lets you pick how many minutes without data trigger the notice (steps of 5 min, default **10 min**, **0 disables it**). `TpmsManager.offlineAlarmMinutes` / `setOfflineAlarmMinutes`, persisted in preferences.
* **Configurable alert type:** a silent sensor is **informational by default** — it updates the tyre card and a quiet, low-priority notification, with **no sound and no full-screen overlay**. A new switch (**Sound + full-screen alarm**) promotes it to a real alarm if you want that. `TpmsManager.offlineAlarmSound` / `setOfflineAlarmSound`.
* **Silent sensor is separated from pressure alarms:** low/high pressure, temperature, fast/slow leak and low battery keep their normal severity, sound and overlay. A silent sensor can never mask or be masked by them (a real safety alarm always wins).
* **Correct silence measurement:** added `TireData.lastHeardMs` — the last time the receiver heard the sensor awake, regardless of whether the values changed. The alert and the card's Running/Idle/Signal Drop/Offline dot now use it instead of the receiver's constantly re-broadcast timestamp, so a parked car repeating identical readings is no longer flagged.
* **Card "Signal Drop" fixed:** `isVehicleMoving` no longer relies on the re-broadcast timestamp (which made it almost always true and painted the diagnostic dot red within seconds).
* **Diagnostic report** now includes the silent-sensor threshold and alert mode, and shows `lastHeard` per tyre.
* **Spare-tyre card no longer clipped:** the fifth card is short and wide, so the vertical stack used by the four wheel cards did not fit and its readings were cut off by the card bounds. Wide-but-short cards now use a two-column layout (readings on the left, status/diagnostic/last reading on the right) with slightly smaller type, and the spare card is a bit taller (128 dp) so nothing is clipped.
* Version 1.18 (18). Unit tests cover `lastHeardMs` and the defaults of the new settings.

---

# Changelog - v1.17 Diagnostic log, sticky alarm overlay, sensor search (2026-12-16)

* **Diagnostic log (`log/TpmsLog.kt`):** every frame received (position + decoded pressure/temperature/status), every alarm raise/clear with the readings of that moment, pairing and ID operations, sensor searches, USB connect/disconnect/permission events and parser warnings are written to a rotating file (`files/logs/tpms.log`, 2 MB) and to an in-memory ring buffer. Repeated cached frames are throttled to one line per minute so the log stays readable. New **Log** screen (dashboard button + Settings → Diagnostics) with "Alarms only" filter, auto-scroll, clear, **Share** (full report through the system share sheet via a `FileProvider`) and **GitHub issue** (pre-filled issue with the latest lines).
* **Sticky alarm overlay (`ui/AlarmOverlayUI.kt`):** an alarm now shows a full-screen overlay that stays until the user taps it, naming the tyre/sensor, the alarm type, the exact message and the readings at the moment of the alarm (pressure bar/psi, temperature, status byte, age of the last fresh reading, sensor ID, thresholds). It is triggered for every newly raised alarm even if a higher-severity one is already active, and snoozed alarms do not pop it. This fixes alerts that sounded and vanished before they could be read.
* **Sensor search:** **ID Study → Search new sensors** walks all five positions, putting the receiver in pairing mode for 20 s each, and logs/registers any sensor that wakes up, even when its ID is not known in advance. Progress and a summary are shown on screen; everything is also written to the log.
* Version 1.17 (17). Unit tests cover the overlay model, the log position labels and the scan state.

---

# Changelog - v1.16 Fifth tyre, manual sensor IDs, quieter USB prompts (2026-12-15)

* **Fifth (spare) tyre:** the dashboard, pairing screen and alarm engine now understand the protocol's spare-wheel position (`0x05`). It is opt-in: enable **Settings → Spare Tyre** to show and monitor a fifth card. A spare sensor that stays silent is never treated as "offline" and is excluded from slow-leak detection (it only wakes up sporadically), but low/high pressure, temperature, fast-leak and low-battery alarms still apply.
* **Manual sensor ID entry:** in **ID Study**, each position's sensor ID is now shown and can be tapped to type the 8-hex-character ID of a replacement sensor. It is written to the receiver with the `55 AA 0A 05 <pos> <id0..3> <chk>` command, so a failed sensor can be swapped for a new one (with a different ID) without the unscrew/screw dance. The query-ID mapping (positions 1..5) and the state mapping (0x00/0x01/0x10/0x11/0x05) are handled separately, so the spare's ID is read correctly too. IDs are also persisted locally.
* **Fewer USB prompts:** the USB permission answer is remembered (`UsbPermissionStore`). A **denial is never asked again**, a grant is reused automatically, and the service asks at most once per session (plus on a fresh plug-in) instead of every 5 s retry. The notification permission is also requested at most once.
* **Last-reading time per tyre:** each card now shows the time of the sensor's last fresh measurement (`Last reading: HH:mm:ss`, or `dd/MM HH:mm` if it is not from today). Because the receiver keeps re-broadcasting its cache, this timestamp only advances when the sensor really reports (no-signal status bit clear and values changed), so a tyre that has stopped reporting is immediately visible. The diagnostic dot, "stale" grey-out and the offline alarm now use this same timestamp.
* **Readability:** icon and text sizes across the dashboard, pairing and settings screens are increased to match the original project (titles 24–26 sp, readings 32 sp, labels 15–19 sp, buttons 56 dp).
* **New app icon:** a proper TPMS icon (tyre with a pressure gauge) replaces the old "TPMS" text bitmap. Added a vector adaptive icon (API 26+) plus regenerated PNG fallbacks.
* Version 1.16 (16). Adds unit tests for the spare position, the query-ID mapping and the write-ID frame.

---

# Changelog - v1.15 Own application ID (2026-12-14)

* **Package rename:** `namespace` / `applicationId` are now **`com.die2ff.usbtpms`** (source tree moved from `com/example/tpms` to `com/die2ff/usbtpms`). The app is fully decoupled from the upstream project. Version 1.15 (15).

---

# Changelog - v1.14 Renamed to USB-TPMS (2026-12-14)

* **Rebrand:** the app label is now **USB-TPMS** (`strings.xml`); APK and updater filenames use `USB-TPMS-vX.YY.apk` and the HTTP user agent is `USB-TPMS/…`. The physical Deelife USB receiver is still named in the docs. Version 1.14 (14).

---

# Changelog - v1.13 Screen fit & Spanish (2026-12-14)

* **Screen fit for head units:** dashboard, settings and pairing screens now measure the real available height (`BoxWithConstraints`) and switch to a vertical scroll when the content does not fit, instead of clipping at the bottom. Added `windowInsetsPadding(WindowInsets.safeDrawing)` so the action row is not hidden behind the navigation bar.
* **i18n:** all UI strings moved to resources. Added Spanish (Spain) in `res/values-es-rES/strings.xml`; English stays the default. `TireNames` keeps canonical tyre names / alarm keys stable so locale changes never break settings, snoozes or history.
* **Standalone fork:** in-app updater now reads `https://api.github.com/repos/diegofer2gh/USB-TPMS/releases/latest`. `scripts/publish-release.sh` targets GitHub via `gh` and verifies the APK against this fork's own signing key (no dependency on the upstream Gitea key). Version 1.13 (13).

---

# Changelog - v1.12 In-App Updates (2026-09-26)

* **New `update/` package:** `UpdateManager` (check / download / install), `ReleaseParser` (Gitea JSON, version compare), `InstallResultReceiver` (PackageInstaller results). UI is in `ui/UpdateUI.kt` (dialog + Settings card).
* **Manifest:** `INTERNET`, `ACCESS_NETWORK_STATE`, `REQUEST_INSTALL_PACKAGES`, `CHANGE_NETWORK_STATE` (Android 14 FGS). `BootReceiver` also handles `MY_PACKAGE_REPLACED`.
* **Build:** new release signing key (outside the repo, via `keystore.properties`), `buildConfig` enabled, version 1.12 (12). Added the missing `gradle.properties` and `gradlew.bat`, and fixed the local unit tests.
* **Fixes:** permanent USB reconnect loop, Android 14 PendingIntent crash, snooze display during fast leak, pairing-step race, MediaPlayer leak, synchronised alarm evaluation.
* **Repo:** untracked the partial `tpms-app/jdk` and `.kotlin` session files, removed the unused `tung_sahur.png` (a JPEG that broke release builds). Added `scripts/publish-release.sh` and `release-notes/`.

---

# Changelog - UI Enhancements (2026-06-22)

This file documents the changes made to the laptop codebase so that you can align the PC folder when you transfer it back.

## Summary of Changes

### 1. Alarm Snooze UI Indicators
*   **File Modified:** `tpms-app/app/src/main/java/com/example/tpms/ui/TpmsUI.kt`
*   **Enhancements:**
    *   Added dynamic checking of snooze status on each `TireCard` by comparing current time with the alarm key snooze timestamps in `TpmsManager.snoozedAlarms`.
    *   Implemented an active count-down timer using a Compose `LaunchedEffect` loop that updates the `currentTime` every second, triggering card UI updates.
    *   **Yellow Color Theme:** Changed the card background and border animations to transition to a pulsing gold/yellow theme when an active alarm is snoozed, indicating to the user that the alarm has been acknowledged.
    *   **Remaining Snooze Time Label:** Added a label showing `"snoozed for X minutes"` (or `"snoozed (Restart)"` if permanent) below the status text inside the card.

### 2. Settings Layout Adjustment (Dashboard Return Button)
*   **File Modified:** `tpms-app/app/src/main/java/com/example/tpms/ui/SettingsUI.kt`
*   **Enhancements:**
    *   Removed the scroll-bound "Return to Dashboard" button from the bottom of the Left Column.
    *   Wrapped the Settings screen layout in a `Box`.
    *   Placed the "Return to Dashboard" button in a fixed position at the **bottom-right corner** (`Alignment.BottomEnd`) so it is always accessible without needing to scroll.
    *   Added `60.dp` bottom padding to the Right Column so that its scrollable contents (steppers and action buttons) do not overlap with the new fixed return button.

---
*Note: Make sure to copy these modifications to your PC workspace to keep them aligned.*
