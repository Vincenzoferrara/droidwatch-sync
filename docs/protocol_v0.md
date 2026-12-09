# Gadgetbridge Watch Protocol v0 (draft, legacy/historical)

> **Deprecated in this project:** the watch app now uses **Bangle.js BLE protocol only**. The custom JSON envelope fallback was removed from runtime code. This document is kept as historical reference.

**Status**: draft for initial implementation  
**Transport**: Bluetooth LE GATT  
**Profile**: Nordic UART Service (NUS)  
**Encoding**: UTF-8 JSON (one line/message or chunked frames), versioned  
**Design goals**: standard, documented, easy to debug (nRF Connect/LightBlue), capability-based, extensible, reuse Gadgetbridge logic.

## 1. BLE Transport

### NUS (Nordic UART Service)
- **Service UUID**: `6E400001-B5A3-F393-E0A9-E50E24DCCA9E`
- **RX (phone/GB -> watch, write / write-no-response)**: `6E400002-B5A3-F393-E0A9-E50E24DCCA9E`
- **TX (watch -> phone/GB, notify)**: `6E400003-B5A3-F393-E0A9-E50E24DCCA9E`
- **CCCD**: `00002902-0000-1000-8000-00805f9b34fb`

### MTU / framing
- MTU negotiated; JSON payload may exceed MTU-3. Use chunking with an envelope:
```json
{"v":0,"type":"chunk","msg_id":"...", "seq":0, "total":3, "data":"...base64-or-raw-fragment..."}
```
- For v0, small unchunked messages are also acceptable. The receiver reassembles by `msg_id`.

## 2. Common envelope

All messages include:

```json
{
  "v": 0,
  "type": "hello|caps|sample|sample_batch|sync_req|sync_ack|cmd|cmd_ack|error|ping|pong",
  "msg_id": "uuid-or-monotonic",
  "ts": 1717200000000,
  "src": "watch",
  "payload": {}
}
```

- `v`: protocol version, integer. v0 during development.
- `ts`: epoch ms, watch clock (best effort). The receiver can annotate `received_ts`.
- `src`: `watch` or `phone`.

## 3. Capability-based device model

The watch declares capabilities; no sensor is mandatory.

```json
{
  "v":0,"type":"caps","msg_id":"c1","ts":..., "src":"watch",
  "payload":{
    "device":"Gadgetbridge Watch",
    "model":"H20/M99",
    "fw":"0.1.0-proto",
    "capabilities":{
      "battery": {"supported":true},
      "heart_rate": {"supported":true, "realtime":true, "history":true, "derived":false},
      "hsystem_heart_rate": {"supported":true, "realtime":true, "history":true, "derived":false, "source":"hsystemassist_binder"},
      "steps": {"supported":true, "realtime":true, "history":true},
      "blood": {"supported":true, "realtime":true, "history":true, "derived":false, "source":"hsystemassist_binder"},
      "spo2": {"supported":false},
      "blood_pressure": {"supported":false},
      "sleep": {"supported":true, "realtime":false, "history":true, "derived":true, "source":"derived"},
      "sleep_stage": {"supported":true, "realtime":false, "history":true, "derived":true, "source":"derived"},
      "activity": {"supported":true, "realtime":true, "history":true, "derived":true, "source":"derived_accel"},
      "accelerometer": {"supported":true, "realtime":false, "history":false},
      "temperature": {"supported":false}
    }
  }
}
```

Each capability: `supported`, optional `realtime/history/derived/quality/source`.

## 4. Normalized sample

```json
{
  "v":0,"type":"sample","msg_id":"s123","ts":1717200000000,"src":"watch",
  "payload":{
    "sensor":"heart_rate",
    "ts":1717200000000,
    "value":72,
    "unit":"bpm",
    "accuracy":"unknown|low|medium|high",
    "confidence":0.0,
    "source":"sensor_manager|vendor_intent|derived|sysfs|manual",
    "quality":"ok|estimated|invalid",
    "raw":{"type":21,"values":[72.0]}
  }
}
```

Initial `sensor` types: `battery`, `heart_rate`, `hsystem_heart_rate`, `steps`, `spo2`, `blood`, `blood_pressure_sys`, `blood_pressure_dia`, `sleep_stage`, `sleep`, `accelerometer`, `stress`, `calories`, `temperature`, `activity`. Extensible.

### 4.1 Sleep (heuristic, NOT medical-grade)

Sleep detection is **optional, capability-based, derived locally** (e.g., accelerometer actigraphy). No raw accelerometer data is sent to GB.

- `sensor: "sleep_stage"`: sleep stage segment. `ts` = stage start. `value` can be a stage code (GB ActivityKind: `LIGHT_SLEEP=0x00000002`, `DEEP_SLEEP=0x00000004`, `REM_SLEEP=0x01000000`, `AWAKE_SLEEP=0x02000000`) or a textual name; `unit: "stage"`. `raw` should include `stage_code`, `stage_name`, `duration_sec`, `end_ts`, `heuristic`, `medical_grade:false`.
- `sensor: "sleep"`: session summary. `ts` = start, `value` = duration in seconds, `unit:"sec"`. `raw` includes `start_ts`, `end_ts`, `duration_sec`, `heuristic`, `medical_grade:false`.
- `quality`: typically `estimated`. `source`: `derived`. `confidence`: low/explicit if available.
- Limitations: heuristic, not clinical; possible misclassification of quiet wakefulness/restless sleep.

### 4.2 Optional fields for sessions (activity)

For samples representing sessions with start/end (e.g., `sensor:"activity"`), the payload may include:

```json
{
  "sensor":"activity",
  "ts":1717200300000,
  "value":"walking",
  "unit":"activity",
  "confidence":0.6,
  "source":"derived_accel",
  "quality":"estimated",
  "state":"start|end|ongoing",
  "start_ts":1717200000000,
  "end_ts":1717200300000,
  "duration_ms":300000,
  "raw":{"session_id":42,"algorithm":"accel_variance_v1"}
}
```

- `state`: `start` when the session is detected, `end` when it is closed. The emitter may send only `end` if realtime start is not needed.
- `start_ts`/`end_ts`/`duration_ms`: optional; for `end` they should be present.
- `value` for `activity`: activity type (`still`, `walking`, `running`, `unknown`; extensible).
- On-device recognition is **heuristic/best-effort**, not medical-grade. Raw accelerometer data is NOT sent to GB.

## 5. Batch / historical sync (local DB -> phone)

The watch is the source of truth for daily history. Incremental sync with ack.

### Phone -> watch: sync request
```json
{
  "v":0,"type":"sync_req","msg_id":"r1","ts":..., "src":"phone",
  "payload":{
    "since_id": 1024,
    "since_ts": 1717190000000,
    "limit": 200,
    "sensors": ["heart_rate","steps","spo2","sleep_stage"]
  }
}
```

### Watch -> phone: batch
```json
{
  "v":0,"type":"sample_batch","msg_id":"b1","ts":..., "src":"watch",
  "payload":{
    "from_id":1025, "to_id":1225, "count":200, "has_more":true,
    "samples":[ { "id":1025, "sensor":"steps", "ts":..., "value":1234, "unit":"count", "source":"sensor_manager", "quality":"ok" } ]
  }
}
```

### Phone -> watch: ack
```json
{
  "v":0,"type":"sync_ack","msg_id":"a1","ts":..., "src":"phone",
  "payload":{"acked_to_id":1225, "ok":true}
}
```

The watch may delete/compact the outbox only after ack.

## 6. Commands

Phone -> watch:
```json
{"v":0,"type":"cmd","msg_id":"cmd1","ts":..., "src":"phone","payload":{"cmd":"get_caps"}}
{"v":0,"type":"cmd","msg_id":"cmd2","ts":..., "src":"phone","payload":{"cmd":"set_realtime","sensor":"heart_rate","enabled":true,"interval_sec":5}}
{"v":0,"type":"cmd","msg_id":"cmd3","ts":..., "src":"phone","payload":{"cmd":"ping"}}
```

Watch -> phone:
```json
{"v":0,"type":"cmd_ack","msg_id":"ca1","ts":..., "src":"watch","payload":{"for":"cmd1","ok":true}}
{"v":0,"type":"error","msg_id":"e1","ts":..., "src":"watch","payload":{"for":"cmd2","code":"unsupported_sensor","message":"spo2 not supported"}}
```

## 7. Local DB (watch)

Minimum Room/SQLite:
- `samples(id PK autoinc, sensor, ts, value_num, value_text, unit, accuracy, confidence, source, quality, raw_json, start_ts, end_ts, duration_ms, state, synced)`
- `outbox(id PK, sample_id, created_ts, acked)`
- `device_state(key, value)` (last_sync_id, caps, clock_offset)
- `activity_sessions(id PK autoinc, type, startTs, endTs, confidence, source, state, notes, synced)` (sessions detected on-device; emitted as `sample` sensor=`activity` for sync)

Rules: never lose data; append-only samples; outbox deleted only after `sync_ack`. Activity sessions: `open` while in progress, `closed` with `endTs`.

## 8. Gadgetbridge mapping (to be implemented)

- New GB device: `M99_CUSTOM_APK` (provisional).
- GB JSON v0 parser -> existing GB sample/provider where possible (HR, steps, SpO2, battery, sleep). Unsupported fields: log and ignore with graceful degradation.
- `activity` (start/end sessions): minimal mapping on the GB side = recognized and logged; persistence/mapping in GB activity DB to be defined (requires a stable semantic model).
- Capability-based: GB must not crash if sensors are missing.

## 9. Security/privacy (minimum)

- No cloud in protocol v0.
- Local Bluetooth only. No Internet permission required by the protocol.
- Health data: minimize, document, allow clear DB/debug local export.
- Future: optional pairing/bonding/payload encryption (v1+), but keep debugging easy in dev.

## 10. TODO v0 implementation
- [ ] NUS GATT server watch + GB client
- [ ] Chunking/MTU/reassembly
- [ ] Caps + hello
- [ ] Realtime sample HR/steps/battery
- [ ] Room DB + outbox + sync_req/batch/ack
- [ ] GB device skeleton M99_CUSTOM_APK
- [ ] Activity recognition (still/walking/running) with start/end, capability-based, on-device heuristic
- [ ] Test: nRF Connect mock, unit parser, integration sync