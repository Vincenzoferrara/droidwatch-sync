# Bangle.js Android Watch

Android companion app designed to **replace the native/vendor Bluetooth app** and expose watch data to [Gadgetbridge](https://gadgetbridge.org/).

**Uses the open Bangle format (JSON).**

## Supported features

- [x] **Notifications** — shows Android notifications on the watch
- [x] **Dismiss notifications** — removes a local notification by ID
- [x] **Music info** — stores artist, track, duration, and playback state (play/pause/stop)
- [x] **Music controls** — play/pause/next/previous directly from the watch and from the notification
- [x] **Find smartwatch** — starts/stops finding the device
- [x] **Vibration** — vibrates the watch
- [x] **Alarms** — local sync of position, hour, minute, enabled state, and repeat
- [x] **Calendar** — maps a single event to the local store
- [ ] **Weather** — payload is saved (v1 fields usable), but binary v2 decoding/display is not complete
- [x] **GPS status** — reports that GPS is not available
- [x] **Activity history** — exports saved samples (HR, steps, activity) with step deltas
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

- [ ] **Calls** — partial: state is recorded and a local notification is created, but there is no full in-call UI
- [ ] **Calendar (delete/reminders)** — partial: event deletion and reminder parity are not complete
- [ ] **Time sync (`setTime`)** — partial: command is received/logged, but the app cannot set the privileged system clock
- [ ] **GPS data** — accepted but ignored (no GPS consumer)
- [ ] **Realtime activity config** — partial: flags are saved and realtime samples are emitted when available
- [ ] **Accelerometer streaming** — not implemented (Sleep As Android)
- [ ] **Quick replies** — partial: received/saved but not used
- [ ] **Screenshot** — not implemented, returns a Bangle-style error
- [ ] **Bangle.js app-loader compatibility** — Espruino JS runtime not implemented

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

## Supported devices
- Tested on **M99/H20** (Android 8.1, `minSdk 27 / targetSdk 27`, `compileSdk 34`):
  - The blood oxygen and blood pressure sensors seem to produce fake data (they appear to use a random value), so they are not supported on this device (this still needs to be investigated).
- In theory, it should work with all Android smartwatches (not Wear OS).
