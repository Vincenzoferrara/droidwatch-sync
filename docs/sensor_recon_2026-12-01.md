# H20/M99 watch sensor recon — subagent output

Source: subagent `ses_dcd41b6b5ffe469BawIwhidHcI` (2026-12-01). Read-only SSH + local artifacts. No changes made to device/workspace.

## Scope and limits (read-only)

- No changes made to device or workspace. No install/setprop/write/reboot.
- SSH: `u0_a103@192.168.5.163:8022` reachable. Many commands limited by the Termux/SELinux sandbox.
- Labels: **[OBSERVATION]** = direct evidence; **[INFERENCE]** = deduction; **[UNKNOWN]** = not verifiable.

## Evidence collected (read-only SSH commands)

| Command | Result | Key evidence |
|---|---|---|
| `uname -a` | OK | `Linux localhost 4.4.83 #1 SMP PREEMPT Thu Nov 13 16:01:17 CST 2025 aarch64 Android` |
| `getprop \| grep -iE sensor|health|step|heart|pedometer|accel|gyro|spo2|pressure` | OK | `init.svc.sensors-hal-1-0=running`, `init.svc.health-hal-1-0=running`, `sys.gsensor.info=sc7a22`, `jx.heartrate=false`, `heartraue.model.name=NORMAL`, `persist.sys.heartrate_test_mode=1`, `persist.sys.heartbeat.enable=0`, `persist.sys.sensor.id=0`, `persist.sys.bloodPressure.totaldata=120/76/78` |
| `ls -l /sys/class`, `/sys/devices`, `/dev ...` | Permission denied | Termux sandbox |
| `dumpsys sensorservice` | not found / Permission Denial | Not readable from UID 10103 |
| `ps -A \| grep ...` | no match | Termux visibility limit |
| `pm list packages \| grep ...` | OK | `com.hsc.heartrate`, `com.hsc.walk`, `com.hsc.sleepdetection`, `com.hsc.bloodpressure` (apk `HscBloodGlucose.apk`), `com.hsc.blesettings`, `com.hsc.bluetooth`, `com.hsc.sedentary`, `com.hsc.drainage`, `com.hsc.drinking`, `com.hsc.mindfulness`, `com.hsc.superpower`, `com.hsc.appstore` |
| `ls /system/lib*/hw/*sensor* /vendor/lib*/hw/*sensor*` | OK | `/vendor/lib/hw/android.hardware.sensors@1.0-impl.so`, `/vendor/lib/hw/sensors.sp9832e.so`, lib64 present |
| `pm path ...` | OK | system/data paths confirmed |

## 1) Observed HW/driver sources

| Source | Evidence | Type |
|---|---|---|
| ST 3-axis accelerometer | `artifacts/watch/m99-sensorservice-parcel.txt`: `ST Xr 3-axis Accelerometerm`, `android.sensor.accelerometer`, type 1, handle 0 | **[OBSERVATION]** |
| G-sensor chip prop | `getprop sys.gsensor.info=sc7a22` | **[OBSERVATION]** |
| Light sensor | parcel: `Light Sensor`, type 5, handle 3 | **[OBSERVATION]** |
| Proximity sensor | parcel: `Proximity Sensor`, type 8, handle 4 | **[OBSERVATION]** |
| HR sensor (SensorService) | parcel: `bd1820 HeartrateSensor`, vendor `ZH Sensortec`, type 21, handle 10, perm `android.permission.BODY_SENSORS` | **[OBSERVATION]** |
| Rotary encoder | parcel: `android.sensor.rotary_encoder`, type 36, handle 11 | **[OBSERVATION]** |
| HR/SpO2 sysfs driver (HRS3300) | `strings` HscHeartRateApk.vdex: `/sys/class/hrdrv/hrs3300/down,enable,heartrate,spo2h,up` | **[OBSERVATION]** strong |
| Alternative HR driver BD166x | vdex: `/sys/bd166x_heartrate/bd166x_heartrate` | **[OBSERVATION]** |
| HR chip identifiers | vdex: `1662,1820,3018,3300,3602` | **[INFERENCE]** multi-chip support; runtime active [UNKNOWN] |
| Vendor sensor HAL | `/vendor/lib*/hw/sensors.sp9832e.so`, `android.hardware.sensors@1.0-impl.so` | **[OBSERVATION]** |
| sensors-hal runtime | `init.svc.sensors-hal-1-0=running` | **[OBSERVATION]** |

## 2) Android framework/services

| Component | Evidence | Notes |
|---|---|---|
| Android Sensor HAL 1.0 | prop + vendor .so | **[OBSERVATION]** |
| SensorService framework | local historical parcel; live dumpsys denied | **[OBSERVATION]** partial |
| HSC sensor/health packages | `pm list packages -f` | **[OBSERVATION]** |
| `com.hsc.hisport` on watch | not present in `pm list packages`; HiSport only phone APK in `artifacts/vendor/hisport/*` | **[OBSERVATION]** |

### Relevant HSC packages (watch)

| Package | APK path | Probable role | Evidence |
|---|---|---|---|
| `com.hsc.heartrate` | `/system/app/HscHeartRateApk/HscHeartRateApk.apk` | HR/SpO2/BP/finger gesture | manifest: receiver `HeartRateTestReceiver` (`com.hsciot.healthy.action.start/stop`), `HeartReceiver` (`com.action.hsc.heart_auto`), services `HeartRateService`, `BloodService`, `BloodPressureService`, `FingerGestureSensorListenerService`; sharedUserId system |
| `com.hsc.walk` | `/system/app/Walk/Walk.apk` | steps/pedometer | manifest: `WalkBroadcastReceiver` action `com.hsc.walk.STEP_COUNT_ALL`; sharedUserId system |
| `com.hsc.sleepdetection` | `/system/app/SleepDetection/SleepDetection.apk` | sleep detection | vdex: references to `com.hsc.heartrate`, `com.hsciot.healthy.action.start`, heart/sleep state, receiver/broadcast |
| `com.hsc.bloodpressure` | `/system/app/HscBloodGlucose/HscBloodGlucose.apk` | blood glucose/pressure (ambiguous naming) | package presence; internals not decompiled |
| `com.hsc.bluetooth` (HscBleServer) | `/system/priv-app/HscBleServer/HscBleServer.apk` | BLE server/bridge | manifest: service `com.hsc.bluetooth.ble.BleServer` exported, action `android.hsc.action.BleServer`; coreApp, sharedUserId system. App packed/native — internal logic **[UNKNOWN]** |
| `com.hsc.blesettings` | `/data/app/com.hsc.blesettings-.../base.apk` | BLE settings | presence; direct sensor links not found |

## 3) Observed Hisport data flow

**Correct chain (updated):** HW/driver sensor -> vendor sensor app on watch -> (watch BLE bridge) -> phone/HiSport or Gadgetbridge.

1. **HW/driver -> vendor sensor app (watch)**
   - HR/SpO2: `HscHeartRateApk` reads sysfs `hrs3300` (`heartrate`,`spo2h`,`enable`,`up`,`down`) and `bd166x_heartrate` (**[OBSERVATION]**). HR type 21 `bd1820` also coexists in SensorService (**[OBSERVATION]**). Which one is used at runtime: **[UNKNOWN]**.
   - Steps: `Walk.apk` exposes `com.hsc.walk.STEP_COUNT_ALL`; vdex contains `stepcount`, `TargetStepCount`, `persist.sys.maxstep`. HAL/sysfs/software implementation: **[UNKNOWN]**.
   - Sleep: `SleepDetection` references heart and step, `com.hsciot.healthy.action.start`, receiver/broadcast (**[OBSERVATION]**). Aggregator, not a primary HW sensor (**[INFERENCE]**).

2. **Vendor sensor app -> on-watch bridge/communication**
   - Exported HR intents/services: `com.hsciot.healthy.action.start/stop`, `com.action.hsc.heart_auto`, services `com.hsciot.*.action.start` (**[OBSERVATION]**).
   - `HscBleServer` likely BLE <-> system/app bridge (**[INFERENCE]**), but packed internals: **[UNKNOWN]**.

3. **Watch BLE <-> phone**
   - HSC protocol: service `0000fff2`, notify `0000ffe3`, write `0000ffe4`, framing `[lenHi lenLo key cmd payload]` (**[OBSERVATION]** from Hisport/GB).
   - Sensor RX: `0x60` HR, `0x61` SpO2, `0x62` steps; `0x73` sync/backfill.

### On-watch communication channels

| Channel | Evidence | Status |
|---|---|---|
| Explicit Intent/Broadcast | `com.hsciot.healthy.action.start/stop`, `com.action.hsc.heart_auto`, `com.hsc.walk.STEP_COUNT_ALL`, `android.hsc.action.BleServer` | **[OBSERVATION]** |
| Exported services | HeartRateService/BloodService/BloodPressureService/FingerGestureSensorListenerService/BleServer | **[OBSERVATION]** |
| Sysfs/driver | hrdrv/hrs3300, bd166x in HscHeartRateApk vdex | **[OBSERVATION]** |
| SharedPreferences | `HeartSharedPreferences` strings in HR vdex | **[OBSERVATION]** name; content **[UNKNOWN]** |
| DB/ContentProvider/file/socket/AIDL | not confirmed | **[UNKNOWN]** |
| BLE GATT | fff2/ffe3/ffe4 confirmed | **[OBSERVATION]** |

## 4) What is accessible from a normal Android APK (API 27)

| Data/sensor | Channel | Normal APK feasibility | Notes / permissions |
|---|---|---|---|
| Accelerometer | SensorManager type 1 | **Likely** | registered in parcel |
| Light | SensorManager type 5 | **Likely** | registered |
| Proximity | SensorManager type 8 | **Likely** | registered |
| Heart rate (bd1820, type 21) | SensorManager TYPE_HEART_RATE | **Possible but conditional** | requires `BODY_SENSORS`; runtime behavior to be tested |
| Rotary encoder | SensorManager type 36 | **Uncertain** | third-party app accessibility [UNKNOWN] |
| Step counter/detector | TYPE_STEP_COUNTER/DETECTOR | **[UNKNOWN]** | not visible in parcel; Walk app exists |
| SpO2 | Standard SensorManager | **Unlikely** | no standard sensor in parcel; HR app uses sysfs |
| BP/pressure | standard | **Unlikely/non-standard** | prop/vendor service; origin [UNKNOWN] |
| HR/step data via vendor intent | HSC broadcast/service | **Possible on-watch, fragile** | private unstable contract |
| Data via HSC BLE (fff2) | GATT client from phone | **Possible** | protocol confirmed |
| Sysfs `/sys/class/hrdrv/...` | direct file read | **No for normal APK** | requires system/root/SELinux privileges |

## 5) Gaps / UNKNOWN

- Live `dumpsys sensorservice`, `/sys`, `/dev` blocked by sandbox.
- `HscBleServer` packed/native: internal bridge mechanism unknown.
- Vendor intent payload contracts unknown.
- Real HAL step counter unknown.
- Origin of `persist.sys.bloodPressure.totaldata` unknown.
- Sleep exposed outside app? unknown; BLE sleep protocol absent.
- HR chip active at runtime unknown.

## 6) Recommendation for custom APK (M99, Android 8.1 / API 27)

1. **SensorManager for confirmed standard sensors**: accelerometer, light, proximity.
2. **HR type 21 via SensorManager as an attempt** with `BODY_SENSORS` and feature detection; do not assume it is the only HR source.
3. **Do not base a normal APK on sysfs hrdrv/bd166x**: requires privileges.
4. **Steps**: try `TYPE_STEP_COUNTER/DETECTOR` at runtime; fallback to `com.hsc.walk.STEP_COUNT_ALL` only if on-watch and treated as a private unstable contract.
5. **SpO2/BP/sleep**: do not expect standard APIs; options: (a) HSC BLE protocol on the phone/GB side, (b) deeper reverse of HscBleServer/sensor app (unpack/deobfuscation).
6. **Architecture**: separate collector per source (SensorManager, vendor intent, BLE protocol) with capability flags and provenance; log source+timestamp+raw.

## Main files/evidence cited

- Read-only SSH 2026-12-01.
- `artifacts/watch/m99-sensorservice-parcel.txt`
- `backup_2026-11-27/metadata/getprop.txt`, `backup_2026-11-27/metadata/packages_all.txt`
- `M99_H20_MASTER_ANALYSIS.md`, `M99_H20_PROTOCOL_AND_INVENTORY.md`
- `/tmp/opencode/watch_apks/HscHeartRateApk.vdex`, `Walk.vdex`, `SleepDetection.vdex` (read-only copies extracted via SSH)
- Decompiled manifests `/tmp/opencode/watch_apks/dec_HscHeartRateApk/AndroidManifest.xml`, `dec_Walk/AndroidManifest.xml`, `dec_HscBleServer/AndroidManifest.xml`
- `m99_reverse_engineering/m99_music_capture_aligned_2026-11-29.log`