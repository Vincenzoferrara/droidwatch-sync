# Bangle.js Android Watch

A companion Android watch app for **M99/H20** watches (Android 8.1, `minSdk 27 / targetSdk 27`, `compileSdk 34`). It is designed to **replace the native/vendor Bluetooth app** and expose watch data to [Gadgetbridge](https://gadgetbridge.org/).

This project is a **backup-safe fork** of the previous `gadgetbridge-watch` prototype, renamed and extended with a **Bangle.js-compatible BLE protocol layer** so Gadgetbridge's existing **Bangle.js** device support can be reused as much as possible.

## Status

- **Buildable debug APK** (Gradle).
- **Bangle.js protocol over Nordic UART (NUS)** is the only BLE protocol path (custom JSON envelope fallback removed).
- No fake BP/SpO2/steps values. No medical claims.

## What It Does

- Runs as a BLE peripheral (Nordic UART Service) on the watch.
- Accepts Gadgetbridge Bangle.js commands (`GB({...})` / JSON lines with `t`) and emits Bangle.js-style JSON lines.
- Forwards phone notifications/music/call/weather/navigation/alarm/calendar data to local watch UI/handlers where supported.
- Reads local watch sensors in a **capability-based** way (only available sensors are reported).
- Keeps a local Room database as the source of truth for local sensor history/debug.
- Exposes a local debug HTTP endpoint for status/logs/capabilities/samples.

## Bangle.js Protocol Compatibility (Gadgetbridge)

Transport (same as Bangle.js / NUS):

- Service: `6e400001-b5a3-f393-e0a9-e50e24dcca9e`
- RX (phone -> watch writes): `6e400002-b5a3-f393-e0a9-e50e24dcca9e`
- TX (watch -> phone notify): `6e400003-b5a3-f393-e0a9-e50e24dcca9e`

### Implemented / Mapped

| Gadgetbridge -> Watch (Bangle.js) | Status | Mapping |
|---|---|---|
| `GB({"t":"notify", ...})` | Implemented | Shows Android notification on watch (NotificationHelper) |
| `GB({"t":"notify-", "id":...})` | Implemented | Cancels local notification by id |
| `GB({"t":"musicinfo", ...})` | Implemented | Stores music info for MusicActivity |
| `GB({"t":"musicstate", ...})` | Implemented | Stores music state for MusicActivity |
| `GB({"t":"call", ...})` | Partial | Logs call state; incoming/start creates local notification (no full in-call UI) |
| `GB({"t":"find", "n":bool})` | Implemented | Starts/stops FindDeviceActivity |
| `GB({"t":"vibrate", "n":...})` | Implemented | Vibrates watch |
| `GB({"t":"alarm", "d":[...]})` | Implemented (mapped) | Converts Bangle alarm format to local alarm sync (position/hour/minute/enabled/repetition) |
| `GB({"t":"calendar", ...})` | Implemented (mapped) | Maps single event into local calendar sync storage |
| `GB({"t":"calendar-", ...})` | Partial | Logged; full per-event delete not implemented |
| `GB({"t":"weather", ...})` | Implemented (store) | Stores payload for WeatherActivity/debug (v1 fields usable; v2 stored raw) |
| `setTime(...)` / `E.setTimeZone(...)` | Partial | Records time-sync status; app cannot set privileged system clock |
| `GB({"t":"is_gps_active"})` | Implemented | Replies `{"t":"gps_power","status":false}` (no GPS provider exposed) |
| `GB({"t":"gps", ...})` | Accepted (no-op) | Logged/ignored (no GPS consumer in this app) |
| `GB({"t":"actfetch", ...})` | Partial | Replies `{"t":"actfetch","state":"end"}` (no Bangle-format history export yet) |
| `GB({"t":"act", "hrm":..,"stp":..})` | Partial | Stores realtime config flags; realtime `act` samples emitted for HR/steps when available |
| `GB({"t":"accelsender", ...})` | Not implemented | Logged only (no SleepAsAndroid accel streaming) |
| `GB({"t":"http", ...})` | Not implemented | Logged only |
| `GB({"t":"canned_responses_sync", ...})` | Partial | Count logged/stored-not-used |
| `GB({"t":"cards", ...})` | Not implemented | Logged only |
| `g.dump()` screenshot | Not implemented | Returns Bangle-style error message |

### Watch -> Gadgetbridge (Bangle.js)

| Watch -> Gadgetbridge | Status | Notes |
|---|---|---|
| `{"t":"ver", ...}` | Implemented | Sent on connect/refresh/hello |
| `{"t":"status","bat":..,"chg":..}` | Implemented | Sent on connect and battery updates |
| `{"t":"gps_power","status":false}` | Implemented | Honest GPS status |
| `{"t":"act","hrm":..,"stp":..,"rt":1,...}` | Partial | Emitted when realtime enabled and local readings available |
| `{"t":"music","n":"..."}` | Partial | Protocol support exists; UI button wiring may be limited |
| `{"t":"call","n":"..."}` | Partial | Protocol support exists; UI wiring may be limited |
| `{"t":"notify","n":"dismiss/open/mute","id":...}` | Partial | Protocol support exists; local dismiss path can be extended |
| `{"t":"findPhone","n":...}` | Partial | Protocol support exists; no dedicated UI trigger yet |
| `{"t":"http"/"intent"/"file"/"accel"/"weather"}` | Not implemented | Not emitted by this build |

## Sensors (No Fake Data)

The app only reports values from real local sources when available:

- Heart rate (Android SensorManager / vendor sources where available)
- Steps (SensorManager / hsystemassist fallback)
- Battery
- Activity (heuristic, not medical-grade)
- Sleep (heuristic, not medical-grade)
- Blood/SpO2/BP: only if a real source is available; no fake values

## Local Debug HTTP Server

When enabled from the app UI, the watch exposes:

- `/status`
- `/logs?tail=200`
- `/caps`
- `/samples?limit=50&since_id=0`
- `/clear`
- `/sensors`

## Build

From this folder:

```bash
./gradlew :app:assembleDebug
```

Output APK:

- `app/build/outputs/apk/debug/app-debug.apk`

## Project Notes

- Based on the previous `gadgetbridge-watch` backup project.
- Package/namespace kept as `com.m99.customwatchapp` for build stability; app label/project renamed to Bangle.js Android Watch.
- This is an Android watch app acting as a Bangle.js-compatible peripheral, not a real Espruino/Bangle firmware.

## Limitations / TODO

- Full Bangle.js app-loader compatibility (Espruino JS runtime) is **not** implemented.
- Bangle message history/activity track export is not implemented in Bangle format.
- Weather v2 binary decode/display is not fully implemented.
- Calendar delete/reminder/calendar rich parity can be improved.
- More robust bidirectional command UI wiring (music/call/find phone) can be added.
- Validate end-to-end against Gadgetbridge Bangle.js device on real hardware.
