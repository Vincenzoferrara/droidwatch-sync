# Gadgetbridge Plan: M99 Hisport Pro + M99 Custom APK — subagent output

Source: subagent `ses_dcd41b6b5ffdPOLNa3iXUuXEpn` (2026-12-01). Read-only analysis, no changes applied to `gadgetbridge/`.

## Scope
Read-only analysis of `gadgetbridge/` for current HSC/H20/M99 support and a plan for a new `M99/Custom APK` device without touching Hisport.

## 1) Key HSC/H20 files (inventory)

### Device/coordinator/protocol (Hisport core)
- `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/devices/hsc_h20/HscH20Coordinator.java`
  - `HscH20Coordinator extends AbstractBLEDeviceCoordinator` (~43-177).
  - Discovery: `createBLEScanFilters()` filters `UUID_SERVICE` `0000fff2...` (`:51-57`); `getSupportedDeviceName()` regex `.*(M99|H20|ROGBID|HISPORT).*` case-insensitive (`:44-47,60-62`).
  - Bonding: `BONDING_STYLE_NONE` (`:65-67`). Capabilities: activity/steps/HR/SpO2/app notifications/phone calls/contacts 10 slots; no data fetch/sleep/manual HR/stats/phone silent mode (`:70-128`).
  - Provider: `GloryFitActivitySampleProvider`, `GenericSpo2SampleProvider` (`:132-149`).
  - Support: `createDeviceSupport()` -> `new HscH20DeviceSupport()` (`:153-155`).
  - Naming/UI: `getDeviceNameResource()` -> `R.string.devicetype_hsc_h20` (`:158-160`), icon `ic_device_hplus`, manufacturer `HSC / Hesuncheng`, kind WATCH (`:163-176`).
- `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/devices/hsc_h20/HscH20Constants.java`
  - Static Hisport UUIDs: service `fff2`, write `ffe4`, notify `ffe3`, CCCD `2902` (`:23-26`).
- `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/devices/hsc_h20/HsportProtocol.java`
  - ASCII frame codec `[lenHi lenLo key cmd payload]` (`:28-45,127-176`), GATT chunk/reassemble (`:179-201`).
  - Verified TX/RX commands: heartbeat, request steps, set time/sync, call start/end, notice app list/switch, notification, contacts, unbind, factory reset; RX info/ack/sync/sync reply/hr/spo2/steps/battery63/hangup/disconnect (`:46-85`).
- `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/devices/hsc_h20/HscH20BatteryParser.java`, `HscH20Battery63Parser.java`
- `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/service/devices/hsc_h20/HscH20DeviceSupport.java`
  - `AbstractBTLESingleDeviceSupport`, `addSupportedService(HscH20Constants.UUID_SERVICE)`.
  - Init: notify, heartbeat, request steps, time, notice app list, notice switch "1", start steps timer, INITIALIZED.
  - RX dispatch: buffer/frame parse, handle cmd 112/100/96/97/98/115/105/99/101/113, HR/SpO2/steps persistence, primary/fallback battery, call-control END, disconnect request.
  - TX: notifications, call state, set time, contacts, factory reset; `onChangePhoneSilentMode` no-op.
  - BLE: `useAutoConnect true`, `getImplicitCallbackModify true`, `getSendWriteRequestResponse false`, MTU-aware chunking.
  - M99 ext music hook: `onSetMusicInfo/onSetMusicState` -> `M99ExtensionsWiring` (separate H20-specific channel).
- `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/service/devices/hsc_h20/HscPersistWindow.java`, `Spo2Batch.java`
- `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/service/devices/hsc_h20_ext/*`
  - Critical: `M99ExtensionsAndroidDeviceSnapshot.isH20()` returns `device.getType() == DeviceType.HSC_H20` (`:46-56`) — extensions are hooked only to `HSC_H20`.

### Registration/factory/discovery
- `app/src/main/java/nodomain/freeyourgadget/gadgetbridge/model/DeviceType.java`
  - `HSC_H20(HscH20Coordinator::new)` (`:844`), import (`:320`).
  - `DeviceType.fromName()` compares `type.name()`; `UNKNOWN` if absent (`:1408-1415`). DB uses `typeName=name()`.
  - No central registry found other than `DeviceType`.

### Resources/naming
- `app/src/main/res/values/strings.xml:2483`: `<string name="devicetype_hsc_h20" translatable="false">M99 H20 / Rogbid S</string>`.
- Icon: `R.drawable.ic_device_hplus`.

### HSC/H20 tests
- Device/protocol: `devices/hsc_h20/{HscH20BatteryParserTest,HscH20Battery63ParserTest,HsportProtocolTest,HsportProtocolStepsRequestTest}.java`
- Service: `service/devices/hsc_h20/{HscH20RxDispatchTest,HscH20SyncReplyBatteryTest,HscH20StepsPersistenceTest,HscH20StepsRequestTest,HscH20StepsTimerLifecycleTest,HscH20ContactsFactoryResetSilentModeTest,GloryFitStepsDeleteQueryTest,HscPersistWindowTest,Spo2BatchTest}.java`
- M99 ext: `service/devices/hsc_h20_ext/*Test.java`
- 2 tests use `DeviceType.HSC_H20` (`HscH20StepsPersistenceTest:48`, `GloryFitStepsDeleteQueryTest:59`).

## 2) Display names vs internal IDs (compatibility)

| Element | Type | Where | Rename risk |
|---|---|---|---|
| `DeviceType.HSC_H20` | **Stable internal ID** | `DeviceType.java:844`, `fromName()` uses `name()` | **High**: renaming breaks DB/prefs/migrations/device restore |
| `devicetype_hsc_h20` | String resource ID | `strings.xml`, coordinator | Medium; better keep the key and change only the text value |
| `"M99 H20 / Rogbid S"` | **Display name** | `values/strings.xml:2483` | Low if only the value changes |
| Discovery regex `M99|H20|ROGBID|HISPORT` | Runtime matching | `HscH20Coordinator.java:44-47` | Medium |
| UUID fff2/ffe4/ffe3 | BLE protocol identity | `HscH20Constants.java`, scan filter, supported service | **High**: identifies Hisport; do not share with the new custom protocol |
| `M99ExtensionsAndroidDeviceSnapshot.isH20()` | ext binding | `hsc_h20_ext/M99ExtensionsAndroidDeviceSnapshot.java:52` | Medium: extend allowlist only if necessary |

**Conclusion:** for "M99/Hisport Pro", rename **display only** (string value). No enum name, no resource key, no DB typeName, no UUIDs, no class/package.

## 3) File-by-file plan to add `M99/Custom APK`

### Strategy
- New separate device: new `DeviceType`, coordinator, support/protocol/constants package. Do not extend `HscH20DeviceSupport` if the protocol is different.
- Reuse GB patterns only; **do not** reuse Hisport codec/UUIDs.
- Keep Hisport intact: no changes to `devices/hsc_h20/*` and `service/devices/hsc_h20/*` except for a possible display string rename.

### Proposed new files
1. `model/DeviceType.java` — add `M99_CUSTOM_APK(M99CustomApkCoordinator::new)` (stable enum name).
2. `devices/m99_custom_apk/M99CustomApkConstants.java` — new service/char/CCCD UUIDs (to be verified via RE/capture).
3. `devices/m99_custom_apk/M99CustomApkCoordinator.java` — structure based on HscH20Coordinator, adapt discovery/capabilities/name.
4. `devices/m99_custom_apk/M99CustomApkProtocol.java` — new codec/frame.
5. `service/devices/m99_custom_apk/M99CustomApkDeviceSupport.java` — BLE support/custom protocol.
6. `res/values/strings.xml` — add `devicetype_m99_custom_apk` (provisional `"M99 (Custom APK)"`).
7. Tests: `devices/m99_custom_apk/*Test.java`, `service/devices/m99_custom_apk/*Test.java`.

### What NOT to touch
- `devices/hsc_h20/*`, `service/devices/hsc_h20/*`, `service/devices/hsc_h20_ext/*`
- Hisport UUIDs/constants, Hisport discovery regex, `HscH20DeviceSupport` behavior.
- `DeviceType.HSC_H20` enum name.
- DB schema/migrations.
- Existing HSC tests.

## 4) Proposed naming strategy

- **Existing Hisport**: keep internal IDs; change only the display string to `M99/Hisport Pro` or `M99 H20 / Rogbid S (Hisport Pro)`.
- **New custom**: provisional display `M99 (Custom APK)`; stable internal enum `M99_CUSTOM_APK`; resource `devicetype_m99_custom_apk`; package `m99_custom_apk`. Change only the display when the final name is decided.

## 5) Compatibility risks

- **DB/prefs identity**: `DeviceType.name()` is persisted; renaming `HSC_H20` breaks existing devices. **Do not do it.**
- **Discovery overlap**: if custom uses similar names/UUIDs, the wrong coordinator may capture it. Mitigation: specific scan filters.
- **M99 extensions coupling**: `isH20()` accepts only `DeviceType.HSC_H20`. The new custom will not receive extensions; extend only with an explicit allowlist.
- **DB provider**: reuse possible if sample semantics are compatible.
- **Non-regression tests**: run `*hsc_h20*` + `*HscH20*` + `*M99Extensions*` tests after changes.

## Quick proposed check (when implementing)
```bash
./gradlew :app:testMainlineDebugUnitTest --tests '*hsc_h20*' --tests '*HscH20*' --tests '*M99Extensions*'
``` (verify the variant name first).