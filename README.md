# droidwatch-sync

Android companion app designed to **replace the native/vendor Bluetooth app** and expose watch data to [Gadgetbridge](https://gadgetbridge.org/).

**Uses the open Bangle format (JSON).**

## Supported features

- [x] **Notifications** — shows Android notifications on the watch
- [x] **Dismiss notifications** — removes a local notification by ID
- [x] **Music info** — stores artist, track, duration, and playback state (play/pause/stop)
- [x] **Music controls** — play/pause/next/previous directly from the watch and from the notification
- [x] **Share text to watch clipboard (GB native)** — GB “Share” → Gadgetbridge copies shared text into the watch Android clipboard (not a notification)
- [x] **Find smartwatch** — starts/stops finding the device
- [x] **Vibration** — vibrates the watch
- [x] **Alarms** — local sync of position, hour, minute, enabled state, and repeat
- [x] **Calendar** — maps a single event to the local store
- [ ] **Weather** — payload is saved (v1 fields usable), but binary v2 decoding/display is not complete
- [x] **GPS status** — reports that GPS is not available
- [x] **Activity history** — exports saved samples (HR, steps, activity) with step deltas
- [x] **Contacts (Bangle-compatible)** — receives contacts from Gadgetbridge and saves them to watch system contacts (ContactsContract); can start calls from contact list
- [x] **Loyalty cards** — received and saved as read-only
- [x] **Sensors** — reads and sends sensors to Gadgetbridge:
  - [x] heart rate (with configurable measurement interval)
  - [x] steps
  - [x] battery
  - [x] brightness
  - [x] accelerometer
  - [x] proximity
  - [x] rotary encoder
  - [x] activity (for now, sync can only be requested by Gadgetbridge)
  - [ ] sleep (implemented in theory, but my watch does not support it, so I cannot test it)
  - [ ] SpO2 — blood oxygen (for now, sync can only be requested by Gadgetbridge)
  - [ ] blood pressure (for now, sync can only be requested by Gadgetbridge)

- [x] **System clock (Clock API/provider)** — uses the system clock on Android/watch (see Gadgetbridge PR # and Clock PR #; implemented on my side, but not yet in the main branch of either project)
- [x] **HTTP log server** — used to let the AI read logs locally

### To do

- [ ] **Calls** — partial:
  - [x] Start call from watch via Gadgetbridge (phone SIM, default) or local watch SIM (secondary/local dialer)
  - [x] If not connected to GB, call falls back to classic system dialer (no GB flow)
  - [x] Remote-call status UI on watch (big touch targets, small-screen): End / Answer (incoming)
  - [x] Audio route request from watch (speaker/earpiece/bluetooth/watch) sent to GB
  - [x] Audio route + mute state reported back from GB to watch UI (no arbitrary default selection)
  - [x] Mute toggle button on watch (GB/Fossify broadcast API integration for best-effort control)
  - [x] Best-effort route/mute control via modified Fossify Phone fork (`SET_AUDIO_ROUTE` / `SET_MUTE` broadcast API); Telegram FOSS not integrated (does not expose this API)
  - [ ] Real in-call DTMF keypad from watch to phone call (platform-limited; normal app cannot inject DTMF reliably)

> **Note (HFP/Telefonate):** if the watch is connected to the phone as a Bluetooth call device on both sides, it can create a loop and auto-answer calls. Keep only the needed call profile enabled (avoid enabling the phone as "Calls" device on the watch Bluetooth side unless required). HFP/Telefonate may also make Telecom prefer BT audio route and revert speaker/earpiece.
- [ ] **Calendar (delete/reminders)** — partial: event deletion and reminder parity are not complete
- [ ] **Time sync (`setTime`)** — partial: command is received/logged, but the app cannot set the privileged system clock
- [ ] **GPS data** — accepted but ignored (no GPS consumer)
- [ ] **Realtime activity config** — partial: flags are saved and realtime samples are emitted when available
- [ ] **Accelerometer streaming** — not implemented (Sleep As Android)
- [ ] **Quick replies** — partial: received/saved but not used
- [ ] **Screenshot** — not implemented, returns a Bangle-style error
- [ ] **Bangle.js app-loader compatibility** — Espruino JS runtime not implemented
- [ ] **Shared clipboard watch→phone** — not implemented (only phone→watch via GB native share-text is supported)

## Developer instructions

From this folder:

```bash
./gradlew :app:assembleDebug
```

Output APK:
- `app/build/outputs/apk/debug/app-debug.apk`

### Tips
- Use AI (in my case OpenCode) with the REA skill to make reverse engineering of the vendor app easier.
- On the watch, install the Termux APK and enable SSH so the AI can connect; this is useful because my device does not support ADB.
- Every time you compile, disconnect and reconnect the device in Gadgetbridge, because new features may not be enabled otherwise.

### Device-specific (non-native) sensor integrations
- Some metrics (especially **steps** on M99/H20, and some blood-related vendor values) are **not exposed as standard Android sensors**. On this watch they come from vendor services/apps (e.g. `hsystemassist` binder / vendor step providers), so the integration is device-specific.
- Keep native `SensorManager` collectors generic, but put vendor/app-based integrations in separate classes and split them by device model/support (e.g. `device/M99WatchSupport`, M99-specific collectors/probes).
- When adding a new watch model, do not mix its vendor hacks into generic collectors: create a dedicated support/probe/collector class and register it only when supported.

## Supported devices
- Tested on **M99/H20** (Android 8.1, `minSdk 27 / targetSdk 27`, `compileSdk 34`):
  - The blood oxygen and blood pressure sensors seem to produce fake data (they appear to use a random value), so they are not supported on this device (this still needs to be investigated).
- In theory, it should work with all Android smartwatches (not Wear OS).
