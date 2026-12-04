# OpenWatch vs Gadgetbridge vs custom companion — subagent output

Source: subagent `ses_dcd2914a6ffeyFj0OjjLFiMehD` (2026-12-01). Web research; to be validated on device.

## Executive summary

- **Hale-MTU/OpenWatch is not suitable as a base** for H20/M99 full-Android Android 8.1: it targets Garmin/Wear OS/Xiaomi S400; the watch app requires Wear OS 3+; it writes to Health Connect, but not for this kind of custom watch.
- **OpenVitals** primarily reads from **Health Connect** on the phone (Android, local-first). If data arrives in Health Connect, OpenVitals can read it.
- **Health Connect on the Android 8.1 watch**: not a practical path (HC app requires Android 9+; Android 14+ integrated). The watch must be the source; the **Android 16 phone** is the right place for Health Connect.
- **Recommendation**:
  - **Option A (MVP for the OpenVitals goal)**: `Watch APK (Android 8.1) -> local DB -> sync -> Phone companion -> Health Connect -> OpenVitals`.
  - **Option B (if you want the GB ecosystem)**: `Watch APK -> custom protocol -> Gadgetbridge (new DeviceSupport) -> GB DB -> Health Connect export -> OpenVitals`. More GB integration work, but you reuse GB UI/sync/export.

## OpenWatch disambiguation

| Project | What it is | Fit for H20/M99 |
|---|---|---|
| **Hale-MTU/OpenWatch** | Device->Health Connect bridge for Garmin/Wear OS/S400 | **Low** |
| **SMotlaq/open-watch** | DIY STM32 smartwatch hardware/firmware | **Not relevant** |

## Comparison

| Criterion | Gadgetbridge | Hale-MTU/OpenWatch | Custom companion + HC | Fork/adaptation of GB |
|---|---|---|---|---|
| Fit for H20/M99 custom | Medium (requires internal device support) | Low | High | Medium-high |
| Extensibility | New DeviceType/Coordinator/Support | Not targeted | Maximum | GB architecture |
| Health Connect | Yes, integrated export (since 0.89.0) | Yes, main output | Yes, if implemented | Yes, inherited |
| Maturity | High | Medium | Depends | Depends |
| License | AGPLv3 | AGPLv3+ | your choice | AGPLv3 if GB fork |

## Implications for gadgetbridge-watch

- Android 8.1 watch: collect sensors + compute metrics + local DB + sync outbox.
- Phone: receives sync and writes to Health Connect (directly or via GB export). OpenVitals reads from HC.
- Cuffless BP/SpO2/sleep from raw: high accuracy risk; save raw+aggregates+provenance, mark estimates as non-medical.

## Main sources
- Gadgetbridge: https://gadgetbridge.org/ , https://gadgetbridge.org/basics/integrations/health-connect , https://gadgetbridge.org/internals/development/new-gadget
- OpenWatch: https://github.com/Hale-MTU/OpenWatch , https://f-droid.org/en/packages/tech.mmarca.openwatch
- OpenVitals: https://www.openvitals.health/en , https://docs.openvitals.health/ , https://docs.openvitals.health/app/install
- Android Health Connect: https://developer.android.com/health-and-fitness/health-connect/get-started