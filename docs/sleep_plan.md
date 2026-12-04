# Sleep Detection Plan / Skeleton (gadgetbridge-watch, M99/H20)

**Date**: 2026-12-01  
**Status**: skeleton implemented in source (NOT built, NOT deployed, NOT device-tested)  
**Scope**: on-device heuristic sleep detection for `com.m99.customwatchapp` (Android 8.1 / API 27), capability-based, no cloud, no Google Play Services required.

## 1. Research summary

| Option | API 27 / Android 8.1 | Requires Google Play Services | Notes | Decision |
|---|---:|---:|---|---|
| Google Sleep API (`com.google.android.gms:play-services-location` Sleep) | **No** (docs: `minSdkVersion 29`, `compileSdkVersion 29`) | **Yes** | Provides sleep segment/confidence; low power; but incompatible with target device. | **Rejected** |
| Activity Recognition Transition/Sampling API | Varies | **Yes** (Play Services) | Not a sleep-stage API; also GMS dependency. | **Rejected** |
| Vendor/proprietary SDK (Sleep as Android, wearable SDKs) | Varies | Often yes / proprietary | Not suitable as open, embeddable, no-GMS library for this app. | **Rejected** |
| On-device accelerometer actigraphy heuristic (SensorManager) | **Yes** (API 3+) | **No** | Simple, local, no extra deps; coarse/estimated; not medical-grade. | **Selected for skeleton** |

Sources (web):
- Google Sleep API overview: https://developers.google.com/location-context/sleep (states minSdkVersion 29 / compileSdkVersion 29, ACTIVITY_RECOGNITION, Play Services location dependency)
- Android Developers Blog: https://android-developers.googleblog.com/2021/02/low-power-sleep-tracking-on-android.html
- ActivityRecognitionClient reference: https://developers.google.com/android/reference/com/google/android/gms/location/ActivityRecognitionClient (Sleep API description; not for watches/FEATURE_WATCH)

**[UNKNOWN]**: There may be small open-source Java actigraphy libraries compatible with API 27, but no clearly maintained, drop-in, audited library was selected during this quick pass. The skeleton uses a small internal heuristic to avoid unvetted dependencies.

## 2. Implemented skeleton (watch)

### Data model / persistence
- Reused existing Room `SampleEntity` (`samples` table) as append-only source of truth. No DB schema migration added.
- Sleep samples are stored as normal `SampleEntity` rows with outbox entries (`insertSampleWithOutbox`), so they participate in existing sync/ack flow.
- Sensors emitted:
  - `sleep_stage`: stage segment. `ts`=start ms, `valueNum`=ActivityKind stage code, `valueText`=stage name, `unit="stage"`, `quality="estimated"`, `source="derived"`, `confidence=0.4`. `rawJson` includes `stage_code`, `stage_name`, `duration_sec`, `end_ts`, `heuristic="accelerometer_actigraphy_v1"`, `medical_grade=false`.
  - `sleep`: session summary. `ts`=start ms, `valueNum`=duration sec, `unit="sec"`, `quality="estimated"`, `source="derived"`. `rawJson` includes `start_ts`, `end_ts`, `duration_sec`, `heuristic`, `medical_grade=false`.

### Collector / service
- New: `sensors/SleepCollector.java`
  - Implements `SensorCollector` + `SensorEventListener`.
  - Uses `Sensor.TYPE_ACCELEROMETER` only; **accelerometer raw data is NOT sent to GB**.
  - Runs on a dedicated `HandlerThread`, 60s epochs.
  - Heuristic state machine:
    - movement metric = mean |accel magnitude - gravity| per epoch
    - still epoch: `< 0.25 m/s^2` avg movement; deep-still: `< 0.08`
    - sleep start after 20 consecutive still epochs (retroactive start)
    - stage change emits previous stage segment
    - sleep end after 5 consecutive movement epochs
    - sessions shorter than 15 min discarded
  - Stage mapping (GB ActivityKind codes): `AWAKE_SLEEP=0x02000000`, `LIGHT_SLEEP=0x00000002`, `DEEP_SLEEP=0x00000004`.
  - REM is **not** detected (reported as [UNKNOWN]/not implemented; heuristic cannot reliably infer REM without richer signals).

- Wired in `sync/WatchForegroundService.java`:
  - registers `SleepCollector` in `SensorRegistry`.
  - existing `onReading` persists any `SensorReading` to DB/outbox and sends realtime `sample` message - no special-case needed.

### Protocol
- Updated `docs/protocol_v0.md`:
  - capabilities example includes `sleep` and `sleep_stage` (`supported`, `history`, `derived`, `source=derived`).
  - added `sleep` sensor type.
  - added section 4.1 documenting sleep payloads, quality/source/confidence, and limitations.
  - marked as heuristic / NOT medical-grade.

## 3. Implemented skeleton (Gadgetbridge / phone side)

- `M99CustomApkProtocol.Sample`: already had `startTs/endTs/durationMs/state`; extended `parseSample` to also read `duration_sec` and timing from `raw` (`duration_sec`, `start_ts`, `end_ts`) for robustness.
- `M99CustomApkDeviceSupport`:
  - dispatches `sleep_stage` -> `handleSleepStageSample()`.
  - maps stage code/name to `ActivityKind` sleep codes; converts duration to minutes; stores via `GenericSleepStageSampleProvider.addSample(new GenericSleepStageSample(...))`.
  - `sleep` summary currently logged only (minimal mapping).
- `M99CustomApkCoordinator`: added `supportsSleepMeasurement() = true` (heuristic/derived sleep stages).

## 4. Limitations / honesty

- **NOT medical-grade**. Not a diagnosis tool. No clinical validation.
- Heuristic actigraphy only: quiet wakefulness may be classified as sleep; restless sleep as awake/light.
- No REM detection. No sleep score algorithm beyond simple session duration summary.
- No user sleep schedule, no bedtime/wake confirmation UI, no settings yet.
- No HR-based sleep refinement yet, though HR is available locally and could be fused later [TODO].
- Epoch/state machine is in-memory; service restart may lose in-progress session state (best-effort flush on stop; session may be fragmented). [UNKNOWN] behavior across doze/app standby on this ROM.
- No unit/device tests added; **not compiled, not run**.
- GB mapping is minimal; it depends on GB generated sleep entities/providers present in that build.

## 5. Next steps

1. Add settings: enable/disable sleep detection, sensitivity, sleep window, min session.
2. Persist in-progress sleep state in `device_state` for restart resilience.
3. Optionally fuse HR (lower HR at night) as confidence signal - carefully, capability-based.
4. Add debug/export endpoints and local inspection UI.
5. Add unit tests for epoch/state machine (pure Java) and GB parser mapping.
6. Validate on real H20/M99 with real usage; compare against user-reported sleep only as rough sanity check, not ground truth.
7. Consider exporting/importing standard sleep stages compatible with GB charts; evaluate REM/light/deep confidence labeling.

## 6. Files changed/added

Watch (`gadgetbridge-watch/`):
- `app/src/main/java/com/m99/customwatchapp/sensors/SleepCollector.java` (new)
- `app/src/main/java/com/m99/customwatchapp/sync/WatchForegroundService.java` (register collector)
- `docs/protocol_v0.md` (sleep capability/sensor docs)
- `docs/sleep_plan.md` (this report)

Gadgetbridge (`gadgetbridge/`):
- `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/devices/m99_custom_apk/M99CustomApkProtocol.java` (parse duration_sec/raw timing)
- `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/service/devices/m99_custom_apk/M99CustomApkDeviceSupport.java` (sleep_stage mapping)
- `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/devices/m99_custom_apk/M99CustomApkCoordinator.java` (supportsSleepMeasurement)
