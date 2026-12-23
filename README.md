# USB-TPMS — Android Monitor & Alert System

A modern, reliable, and lightweight native Android application and background monitoring service for **USB Tire Pressure Monitoring Systems (TPMS)** such as the Deelife USB receiver.

Designed specifically to replace the unstable, crash-prone "StoreBao" application on Android automotive head units (Android 10+) and mobile devices.

[![Latest Release](https://img.shields.io/github/v/release/diegofer2gh/USB-TPMS?label=release)](https://github.com/diegofer2gh/USB-TPMS/releases/latest)
[![Download APK](https://img.shields.io/badge/Download-APK-success.svg)](https://github.com/diegofer2gh/USB-TPMS/releases/latest)

📥 **APK Download:** get `USB-TPMS-vX.YY.apk` from the [latest release](https://github.com/diegofer2gh/USB-TPMS/releases/latest). From v1.15 on, the app updates itself from these GitHub releases (see [App Updates](#7-app-updates)).

> **Upgrading from an older build (v1.11–v1.14):** v1.15 uses this fork's own application ID **`com.die2ff.usbtpms`** and its own permanent release key, so Android sees it as a new app. Uninstall any previous **TPMS** / **USB-TPMS** build once, then install `USB-TPMS-v1.15.apk`. Sensor pairing is stored in the USB receiver and is kept. Every later version keeps this ID and installs on top.

---

## 🚀 Key Features

* **Continuous Background Monitoring:** Runs as a dedicated Android Foreground Service that monitors tire pressure and temperature even when the screen is off or other navigation/music apps are active.
* **Smart Audio & Visual Alarms:**
  * Prioritized emergency alerts: **Fast Leak / Hardware Puncture** > **Low Pressure** > **High Pressure** > **High Temperature** > **Slow Leak** > **Low Battery**.
  * Automatic audio ducking that lowers car music during alerts and instantly restores playback when the chime finishes.
  * Full-Screen wake-up intent for critical blowouts when the device is locked or backgrounded.
* **Interactive Dashboard:**
  * Live PSI / BAR pressure readings with dynamic trend arrows (▲ rising / ▼ falling).
  * Real-time temperature (°C / °F) with dynamic thermal color coding.
  * **Last-reading time per tyre, or "cached":** the receiver has no timestamps and simply replays its memory, so each card shows the time of the last **proven** measurement (a value that actually changed while listening). A sensor that only repeats the receiver's cache — a removed sensor, or a spare position that was never fitted — is labelled **⟳ Cached** instead of showing an invented time.
  * Sensor battery health indicators (🔋 / 🪫).
  * Sensor diagnostic status (Running, Idle, Signal Drop).
* **Sensor Calibration:** Fine-tune individual tire pressure offsets (±0.50 BAR / ±7.0 PSI) directly from the settings to calibrate against workshop pressure gauges.
* **Optional Fifth Tyre (Spare):** enable the spare-wheel sensor in settings to show and monitor a fifth card (position `0x05`).
* **Sensor Pairing Wizard:** step-by-step on-screen pairing guide (**Settings → Pair sensor**, formerly "ID Study") to easily pair replacement sensors. Each position's sensor ID is shown and can be edited to **write a new sensor's ID manually**, so a failed sensor can be replaced without the unscrew/screw dance.
* **Move sensors:** **Settings → Move sensors** uses the receiver's *exchange tyres* command to tell it that two sensors have changed position (e.g. after rotating the wheels, front to rear) — no re-pairing, no unscrewing.
* **Erase the receiver:** **Settings → Diagnostics → Erase USB receiver data** sends the hardware reset, wiping every paired sensor and cached reading so the app starts from scratch and only shows sensors that really transmit.
* **Remove just one sensor:** each position card in **Settings → Pair sensor** has a **🗑 Remove sensor** action that deletes only that pairing (writes a zero ID to that position), so you can test re-pairing without risking the other tyres.
* **Sensor search:** **Settings → Pair sensor → Search new sensors** walks all five positions in pairing mode and detects/registers sensors that are present but not yet known, without needing their ID in advance.
* **Standard Android navigation:** a gear icon in the dashboard header opens Settings; the pairing wizard, move-sensors screen and diagnostic log are reached from there, so the dashboard needs no scrolling to find buttons.
* **Sticky alarm overlay:** every alarm opens a full-screen overlay that **stays until you tap it**, showing the tyre/sensor, the alarm type, the exact message and the readings at the moment of the alarm (pressure, temperature, status byte, age of the last reading, sensor ID, thresholds) — no more alerts that vanish before they can be read.
* **Silent-sensor alert (configurable):** a sensor that stops sending data is **not** treated like a tyre losing pressure. You choose how many minutes of silence trigger the notice (default **10 min**, 0 disables it) and whether it should **sound + show the full-screen alarm** or only update the tyre card and a quiet notification. Pressure, temperature, leak and low-battery alarms always behave as safety alarms.
* **Diagnostic log:** every received frame, alarm (raise and clear), pairing/ID operation, sensor search and USB event is recorded in a rotating log file. Open it from **Settings → Diagnostics**, filter to alarms, **share** it through the system share sheet or open a **pre-filled GitHub issue** with the latest lines.
* **In-App Updates:** Checks this repository's GitHub releases over the head unit's own internet connection and installs them after confirmation.
* **Multi-language:** Ships in English and **Spanish (Spain)** using standard Android resources (`values/`, `values-es-rES/`); the UI follows the system language.
* **Head-unit friendly layout:** On short landscape screens the dashboard, settings and pairing screens scroll instead of clipping at the bottom.
* **Alarm Snoozing & Management:** Quick snooze actions (10 min, 30 min, until next restart) with yellow dashboard indicators and early un-snooze capability. Safety-critical fast leak alarms are never suppressed.

---

## 🛠 Technology Stack

* **Language:** Kotlin 2.0
* **UI Framework:** Jetpack Compose with Material 3 design tokens
* **Asynchronous Architecture:** Kotlin Coroutines & `StateFlow` / `SharedFlow`
* **Hardware Interfacing:** [`usb-serial-for-android`](https://github.com/mik3y/usb-serial-for-android) (v3.7.3) with support for QinHeng `CH340` USB-to-UART bridge
* **Background Architecture:** Android Foreground Service with dedicated High & Low priority Notification Channels (`TPMS_ALERT_CHANNEL` and `TPMS_CHANNEL`)
* **Compatibility:** Android 5.0 (API 21) up to Android 14+ (API 34)
* **APK Signature:** V1 (JAR) + V2 + V3 signing with a dedicated release key (certificate SHA-256 `F5:75:78:43:…:47:FF`), required for in-app updates
* **Updates:** GitHub releases API + Android `PackageInstaller` sessions (no extra libraries)

---

## 📡 Protocol Specification

The Deelife TPMS receiver communicates over USB serial at **19200 baud, 8 data bits, no parity, 1 stop bit (8-N-1)**.

### 8-Byte Sensor Telemetry Frame
The receiver maintains an internal cache of all 4 paired sensors and broadcasts an 8-byte frame for each sensor every 2 seconds:

```
Example: 55 AA 08 01 47 47 00 F6
```

| Byte Index | Field | Description | Formula / Values |
|:---:|:---|:---|:---|
| **0** | Header 1 | Frame sync byte 1 | Always `0x55` |
| **1** | Header 2 | Frame sync byte 2 | Always `0xAA` |
| **2** | Length | Total frame length | Always `0x08` |
| **3** | Position | Wheel location | `0x00`: Front Left (FL)<br>`0x01`: Front Right (FR)<br>`0x10`: Rear Left (RL)<br>`0x11`: Rear Right (RR)<br>`0x05`: Spare Tire |
| **4** | Pressure | Raw sensor pressure | `Value * 0.0345 = BAR`<br>`Value * 0.5 = PSI` |
| **5** | Temperature | Raw sensor temperature | `Value - 50 = °C` |
| **6** | Status | Bitmask flags | `0x00`: Normal<br>`0x01`: Low Battery Flag<br>`0x08`: Rapid Leak / Blowout Alarm |
| **7** | Checksum | XOR Checksum | XOR of Bytes 0 through 6 |

### 6-Byte Hardware Commands

| Command | Frame Format | Description |
|:---|:---|:---|
| **Start Pairing** | `55 AA 06 01 <pos> <chk>` | Commands the dongle into pairing mode for position (`00`, `01`, `10`, `11`, `05`) |
| **Pairing ACK** | `55 AA 06 02 <pos> <chk>` | Dongle confirmation when a new sensor has paired |
| **Stop Pairing** | `55 AA 06 06 00 <chk>` | Exits hardware pairing mode |
| **Query Sensor IDs** | `55 AA 06 07 00 <chk>` | Requests stored sensor hardware IDs (answered with `55 AA 09 <n> <id0..3> <chk>`, `n` = 1..5) |
| **Write Sensor ID** | `55 AA 0A 05 <pos> <id0..3> <chk>` | Stores a sensor hardware ID for a position (`pos` uses `00/01/10/11/05`) |
| **Dongle Reset** | `55 AA 06 58 55 <chk>` | Reboots the USB receiver |

---

## 📖 User Manual

### 1. Installation & Initial Setup
1. Copy `USB-TPMS-vX.YY.apk` from the latest release to a USB flash drive or directly to your Android device/head unit.
2. Open your File Manager and install the APK.
3. Plug the Deelife USB receiver dongle into one of the vehicle's USB ports.
4. When prompted by Android:
   - Check the box **"Always open TPMS when this USB device is connected"**.
   - Tap **OK / Allow** to grant USB device access.
5. Grant Notification permissions when requested (required for background alerts).

### 2. Reading the Dashboard
* **Tire Cards:** Display live pressure and temperature for each of the 4 tires around the vehicle silhouette.
* **Card Colors:**
  * **Dark Blue / Grey:** Normal operating conditions.
  * **Red (Pulsing):** Active alarm (low pressure, high pressure, extreme temperature, or fast leak).
  * **Gold / Yellow (Pulsing):** Alarm active but currently acknowledged/snoozed.
* **Trend Arrows:**
  * `▲` : Pressure has risen by >0.3 PSI over the last few minutes.
  * `▼` : Pressure has fallen by >0.3 PSI over the last few minutes.
* **USB Pill (Top Right):**
  * `● USB Connected` (Green): Dongle detected and active communication verified.
  * `○ Waiting for USB` (Yellow): Cable disconnected, car ignition off, or awaiting USB permission.

### 3. Managing Alarms & Snooze
* When an alarm sounds, tap the alerting tire card on the screen (or tap the **"Snooze 10 Min"** action on the Android notification banner).
* A snooze dialog will appear offering:
  * **Snooze 10 Min:** Silences warnings for 10 minutes.
  * **Snooze 30 Min:** Silences warnings for 30 minutes.
  * **Snooze Until Restart:** Silences warnings until the car is turned off and restarted.
  * **Un-snooze / Resume Alerts:** Immediately re-enables alerts if you have corrected the tire condition.
* *Note:* Safety-critical **Fast Leak** blowout alarms will always sound immediately regardless of active snoozes.

### 4. Customizing Settings
Tap the **Settings ⚙️** button at the bottom of the dashboard:
* **Display Units:** Toggle between **BAR** and **PSI**, and between **Celsius (°C)** and **Fahrenheit (°F)**.
* **Alarm Sound:** Select custom alarm ringtones from the Android system or use the built-in clean chime.
* **Sensor Calibration:** Adjust digital offsets for individual tires (e.g., if a sensor reads 0.05 BAR lower than your digital tire pressure gauge).
* **Threshold Steppers:** Configure custom limits for High Pressure, Low Pressure, and High Temperature.
* **Test Alarm:** Verify speaker volume and chime playback directly inside the vehicle.

### 5. Pairing a New Sensor
1. Tap the **gear icon ⚙️** in the dashboard header, then **Settings → Pair sensor 🔔**.
2. Select the tire position you wish to pair (`FL`, `FR`, `RL`, `RR` or the `SP` spare).
3. Follow the wizard steps:
   * **Step 1:** Unscrew the sensor from the tire valve stem (the system will detect the rapid drop).
   * **Step 2:** Screw the sensor back onto the valve stem tightly.
4. When paired, a success chime sounds and the card highlights in green with `✅ Paired!`.

**Replacing a sensor by ID:** each position card shows its current sensor ID. Tap the ID
to type the 8-hex-character ID printed on a replacement sensor and press **Write**. The
receiver registers it immediately, so you can swap a broken sensor for a new one (with a
different ID) without removing it from the valve.

**Removing one sensor:** each position card also has a **🗑 Remove sensor** button. It
deletes only that pairing (the receiver is told that position has no sensor) and leaves
the other tyres untouched, so you can remove one, pair it again and verify the wizard
works without risking the rest.### 5a. Moving sensors after rotating the wheels
**Settings → Move sensors 🔀** lets you tell the receiver that two sensors have changed
position — for example when the front wheels are moved to the rear. Tap the two
positions and confirm: the receiver re-assigns the stored sensor IDs, so nothing has to
be removed, re-paired or unscrewed.

### 5b. Spare Tyre
* Enable **Settings → Spare Tyre** to show a fifth card for the spare-wheel sensor.
* The spare sensor only transmits when its pressure changes or the wheel turns, so it is
  never reported as "offline". Pressure, temperature, fast-leak and battery alarms still apply.

### 6. Diagnostic log & alarm overlay
* The log (`files/logs/tpms.log`) records frames, alarms, pairing, sensor searches and USB events. Repeated cached frames are written once a minute to keep it readable.
* **Settings → Diagnostics → Erase USB receiver data** sends the hardware reset, wiping every paired sensor and cached reading so the app starts from scratch. Use it when a removed sensor still shows values; sensors must then be paired again.
* **Share** exports a full report (app/Android/device info, thresholds, current tyre state and the log) as a text file.
* **GitHub issue** opens a pre-filled issue in this repository with the latest log lines; attach the exported file if needed.
* The alarm overlay is sticky by design: only a tap on "Understood" closes it.

### 7. App Updates
* When the head unit is online (Wi-Fi or phone hotspot), the app checks for a new release at most every 6 hours.
* If one is found, a dialog shows the release notes with **Update now**, **Later** and **Skip version**. The dialog never covers an active tyre alarm.
* The first time, Android asks you to allow **"Install unknown apps"** for TPMS. Enable it, press Back, and the update continues.
* Android then asks you to confirm the install. Tyre monitoring pauses for a few seconds and restarts automatically.
* **Settings → App Updates** shows the installed version, has a **Check for Updates** button and an **Auto-check** switch.
* If the installer is unavailable on your head unit, use **Release page** in the dialog to download the APK manually.

---

## 🏗 Building & Releasing (maintainers)

* Build: `cd tpms-app && ./gradlew assembleRelease` (JDK 17, Android SDK path in `local.properties`).
* Release signing reads `tpms-app/keystore.properties` (git-ignored): `storeFile`, `storePassword`, `keyAlias`, `keyPassword`. **Keep the keystore backed up.** If it is lost, users cannot update any more and must reinstall. This project uses its own permanent key (not the upstream one).
* Publish: bump `versionCode` and `versionName` in `app/build.gradle.kts`, commit, write notes, then run
  `scripts/publish-release.sh release-notes/vX.YY.md`. The script builds, checks the APK is signed with the configured key, tags, creates the **GitHub** release in `diegofer2gh/USB-TPMS` (via `gh`) and uploads the APK plus `update.json` (`versionCode`, `versionName`, `apk`, `sha256`, `minSdk`), which the in-app updater reads.
* Auth for push/PR/merge/publish: use the environment variable **`diegofer2gh`** (owner PAT of `diegofer2gh/USB-TPMS`). The generic `GH_TOKEN` / `GITHUB_TOKEN` / `ITX_GITHUB_PAT` in this workspace are a GitHub App token without contents-write, so they fail with HTTP 403 on push. Example:
  ```bash
  GH_TOKEN="$diegofer2gh" scripts/publish-release.sh release-notes/vX.YY.md
  git push "https://x-access-token:${diegofer2gh}@github.com/diegofer2gh/USB-TPMS.git" main
  ```

---

## 🐛 Bug Reports & Community Feedback

Find a bug or have an enhancement request?
Open an issue in this repository:
👉 **[https://github.com/diegofer2gh/USB-TPMS/issues](https://github.com/diegofer2gh/USB-TPMS/issues)**.

---

## 📜 License & Acknowledgments
* Reverse engineering and native Android application developed for vehicle integration.
* Uses the open-source [`usb-serial-for-android`](https://github.com/mik3y/usb-serial-for-android) library.
