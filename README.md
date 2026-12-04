# Gadgetbridge Watch

A companion Android watch app for **M99/H20** watches (Android 8.1, `minSdk 27 / targetSdk 27`, `compileSdk 34`). It is designed to **replace the native/vendor Bluetooth app** and expose watch data to [Gadgetbridge](https://gadgetbridge.org/) through a custom BLE protocol.

## What It Does

- Reads local watch sensors in a **capability-based** way (no sensor is mandatory; only available sensors are reported).
- Exposes sensor data to Gadgetbridge over a custom **BLE GATT (Nordic UART Service)** JSON v0 protocol.
- Keeps a local Room database as the source of truth for day history and incremental sync with acknowledgments.
- Renders phone notifications forwarded by Gadgetbridge on the watch (WhatsApp-style compact layout).
- Provides a local debug HTTP endpoint for status/logs/capabilities/samples.

## Supported Devices

- **M99 / H20** (Android 8.1 watch)

Other devices may work if they expose compatible Android sensors, but they are not officially supported yet. **Pull requests are welcome** for additional device support, sensor mappings, and protocol improvements.

## Sensors

The app implements support for all sensors that are available/exposed by the device through Android or supported local collectors:

| Sensor | Source | Notes |
|---|---|---|
| Heart rate | `SensorManager` | Real-time, configurable interval |
| Heart rate (HSystem type 5) | `hsystemassist_binder` (`getHsystemDataByType(5)`) | Read-only, additional source when available; separate from SensorManager `heart_rate`, no fake data |
| Steps | `SensorManager` (`TYPE_STEP_COUNTER`) / `hsystemassist_binder` fallback | Daily normalized count; hsystemassist used when SensorManager step sensor unavailable |
| Blood / Blood oxygen (HSystem type 6) | `hsystemassist_binder` / raw sysfs probe (toggle) | Read-only; unit/semantics unconfirmed. Optional vendor-trigger on interval (default ON) starts vendor BloodService and polls type 6/sysfs for cached result; no fake data |
| Blood pressure | `persist.sys.bloodPressure.totaldata` (vendor cached) | Read-only cached vendor value (`sys/dia/pulse`). Optional vendor-trigger on interval (default ON) starts vendor BP service and waits/polls for cached result; no direct BP hardware sensor |
| Battery | System | Periodic/local collector |
| Activity | Derived (accelerometer heuristic) | `still/walking/running/unknown`, not medical-grade |
| Sleep | Derived (accelerometer actigraphy heuristic) | `sleep/sleep_stage`, not medical-grade |

> **Note:** SpO2, sleep, and steps are only reported when the hardware/ROM actually exposes them. Heuristic activity/sleep estimates are **not medical-grade**.

## Gadgetbridge Integration

This app is intended to work with the **M99 Custom APK** Gadgetbridge device support (BLE NUS + JSON protocol v0). The phone-side support parses `hello`, `caps`, `sample`, `sample_batch`, `sync_*`, and forwards notifications to the watch.

- Protocol spec: [`docs/protocol_v0.md`](docs/protocol_v0.md)
- Transport: BLE GATT Nordic UART Service (NUS)
- Encoding: UTF-8 JSON, line-delimited envelopes (`v/type/msg_id/ts/src/payload`)

## Project Structure

```text
app/src/main/java/com/m99/customwatchapp/
  MainActivity.java
  ble/                 # NUS GATT server, TX/RX, line reassembly
  db/                  # Room entities/DAO/database (samples, outbox, state, activity sessions)
  debug/               # In-memory log store and debug HTTP server
  notifications/       # Notification rendering and detail view
  protocol/            # Envelope, message types, codec, handler
  sensors/             # Capability-based collectors and normalized readings
  sync/                # Foreground service and sync manager
docs/
  protocol_v0.md
  ...
```

## Build

From the `gadgetbridge-watch/` workspace:

```bash
./gradlew :app:assembleDebug
```

Output APK: `app/build/outputs/apk/debug/app-debug.apk`

## Local Debug HTTP Server

When enabled from the app UI, the watch exposes:

- `/status`
- `/logs?tail=200`
- `/caps`
- `/samples?limit=50&since_id=0`
- `/clear`
- `/sensors`

## Limitations / TODO

- Robust MTU chunking and complete `chunk` protocol support.
- Better permission/runtime handling for future Android target changes.
- More vendor-specific sensor collectors for H20/M99 where Android SensorManager does not expose data.
- Stronger realtime queue/retry/backpressure behavior.
- Pairing/bonding/privacy hardening and local debug export.
- Device validation on real hardware for every sensor path.

## Contributing

PRs are welcome. Especially useful contributions:

- Support for additional watch models/devices
- Sensor mappings for vendor HALs / proprietary sensor sources
- Protocol improvements and Gadgetbridge interoperability fixes
- Battery, stability, and sync reliability improvements

## License

See the repository license file if present; otherwise, license terms will be clarified by the repository owner.
