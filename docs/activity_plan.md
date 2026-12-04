# Activity Recognition - Plan and v0 Skeleton

## Objective
Recognize basic activities (`still`, `walking`, `running`, `unknown`) with **session start and end** on the H20/M99 watch (Android 8.1, API 27), persist them locally, and integrate them into the Gadgetbridge custom v0 protocol, without sending raw accelerometer data to GB.

## Quick research (sources)

- Android Developers - Detect when users start or end an activity (Activity Recognition Transition API): https://developer.android.com/develop/sensors-and-location/location/transitions  
  - The Transition API requires the Google Location/Activity Recognition dependency (`com.google.android.gms:play-services-location`) and the `com.google.android.gms.permission.ACTIVITY_RECOGNITION` permission.
- Android Developers - ActivityRecognitionClient API reference: https://developers.google.com/android/reference/com/google/android/gms/location/ActivityRecognitionClient  
  - Confirms `requestActivityTransitionUpdates(...)` / `removeActivityTransitionUpdates(...)` on Play Services.
- Android Developers - Sensors Overview: https://developer.android.com/develop/sensors-and-location/sensors/sensors_overview  
  - The accelerometer is available via SensorManager; an on-device approach is possible without Play Services.
- Stack Overflow - ACTIVITY_RECOGNITION permission on API 28 and lower: https://stackoverflow.com/questions/62360296/android-activity-recognition-permission-missing  
  - Below API 29, the permission is handled as `com.google.android.gms.permission.ACTIVITY_RECOGNITION` (legacy Play Services). [Practical verification on target device: UNKNOWN]

## Decisions

### 1) Primary approach: on-device heuristic (default)
**Chosen**: `ActivityCollector` (`derived_accel`) based on `Sensor.TYPE_ACCELEROMETER` + window-based state machine.

Reasons:
- Works on API 27 without a hard dependency on Google Play Services.
- Compatible with the "accelerometer not sent to GB" constraint: only start/end sessions are emitted.
- Capability-based: if the accelerometer is not available, the `activity` capability is unsupported.

v1 algorithm (heuristic, best-effort, not medical-grade):
- 5s window, compute acceleration magnitude variance;
- classification: `still` (low variance), `walking` (medium), `running` (high), otherwise `unknown`;
- transition only after N consecutive windows (debounce);
- minimum session duration to reduce flapping;
- emit `SensorReading` with `sensor="activity"`, `state=start|end`, `start_ts/end_ts/duration_ms`, confidence.

### 2) Optional/future approach: Google Activity Recognition Transition API
**Not implemented now** as a dependency. It can be added as an optional capability-based collector if Play Services is present.

Limitations/UNKNOWN:
- [UNKNOWN] Actual availability of Play Services on the M99/H20 target.
- [UNKNOWN] Accuracy/latency on this specific hardware/wrist placement.
- Adds a dependency and different behavior for devices without GMS.

### 3) Data model
Added `ActivitySessionEntity` (Room, `activity_sessions` table):
- `id`, `type`, `startTs`, `endTs`, `confidence`, `source`, `state(open/closed)`, `notes`, `synced`.

`SampleEntity` extended with optional session fields:
- `startTs`, `endTs`, `durationMs`, `state`.

Room DB bumped `version 1 -> 2` with `fallbackToDestructiveMigration()` (acceptable during dev; destroys the local DB on upgrade).

### 4) Protocol v0
Updated `docs/protocol_v0.md`:
- added `activity` among `sensor` types;
- added section 4.1 for session fields (`start_ts`, `end_ts`, `duration_ms`, `state`);
- capability example includes derived `activity`;
- DB schema updated with `activity_sessions` and new sample fields.

Activity sessions travel as normal `sample` messages in the existing pipeline (`sample_batch`/sync), so they reuse DB+outbox+sync_ack without a new transport mechanism.

### 5) Gadgetbridge (minimal mapping)
On the GB `M99_CUSTOM_APK` side:
- `M99CustomApkProtocol.Sample` extended to read `start_ts/end_ts/duration_ms/state`;
- `M99CustomApkDeviceSupport.dispatchSample` handles `sensor=="activity"` with explicit logging.

No mapping to GB's native activity DB (GloryFit/BaseActivitySummary) was done because the semantic model is different and requires an explicit decision. This is intentionally minimal and graceful.

## Files touched/added

Watch app:
- `gadgetbridge-watch/app/src/main/java/com/m99/customwatchapp/db/ActivitySessionEntity.java` (new)
- `gadgetbridge-watch/app/src/main/java/com/m99/customwatchapp/sensors/ActivityCollector.java` (new)
- `gadgetbridge-watch/app/src/main/java/com/m99/customwatchapp/db/WatchDatabase.java` (entity + version bump)
- `gadgetbridge-watch/app/src/main/java/com/m99/customwatchapp/db/WatchDao.java` (session queries)
- `gadgetbridge-watch/app/src/main/java/com/m99/customwatchapp/db/SampleEntity.java` (optional session fields)
- `gadgetbridge-watch/app/src/main/java/com/m99/customwatchapp/sensors/SensorReading.java` (optional session fields)
- `gadgetbridge-watch/app/src/main/java/com/m99/customwatchapp/sync/SyncManager.java` (serializes session fields)
- `gadgetbridge-watch/app/src/main/java/com/m99/customwatchapp/sync/WatchForegroundService.java` (registers ActivityCollector, copies session fields)
- `gadgetbridge-watch/docs/protocol_v0.md` (updated)

Gadgetbridge (minimal, appropriate):
- `gadgetbridge/app/src/main/java/nodomain/freeyourgadget/gadgetbridge/devices/m99_custom_apk/M99CustomApkProtocol.java`
- `gadgetbridge/app/src/main/java/nodomain/freeyourgadget/gadgetbridge/service/devices/m99_custom_apk/M99CustomApkDeviceSupport.java`

## Limitations and [UNKNOWN]

- [UNKNOWN] **No build/execution performed** (required: no build/deploy). Possible undetected compile or runtime integration errors.
- [UNKNOWN] **Classification accuracy** on real H20/M99: heuristic thresholds not tuned on the device.
- [UNKNOWN] **Accelerometer availability/quality** and event frequency on the stock firmware.
- [UNKNOWN] **Battery consumption** of continuous accelerometer listening in the foreground service.
- [UNKNOWN] **Handling open sessions on reboot/crash**: there is no explicit recovery yet for `open` sessions at boot (may leave open sessions).
- [UNKNOWN] **Play Services Transition API** on the watch: if absent, the Google option is not usable.
- GB mapping for `activity` is only logging; it does not yet create `BaseActivitySummary`/workout/GloryFit activity samples.
- No semantic deduplication on the GB side for start/end of the same session (only logging).
- No specific runtime permission check added for activity recognition (the normal accelerometer does not require a dangerous runtime permission; `BODY_SENSORS` is already present in the manifest for HR sensors).

## Recommended next steps

1. Build `:app:assembleDebug` watch + minimal unit tests for serialization/protocol.
2. Add recovery for `open` sessions at boot/service start (close with reason `service_restart`).
3. Tune thresholds with real logs (variance/mean/step count if available).
4. Evaluate an optional Play Services Transition API collector if GMS is present (capability-based).
5. Define GB `activity` mapping -> GB model (likely `BaseActivitySummary` or custom event) after semantic decision.
6. Add GB tests for session field parsing and `activity` dispatch.
