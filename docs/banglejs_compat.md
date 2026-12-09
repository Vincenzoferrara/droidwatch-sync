# Bangle.js Compatibility Mapping

This document describes how `banglejs-android-watch` maps Gadgetbridge's Bangle.js protocol to the existing Android watch app.

## Transport

- BLE Nordic UART Service (NUS)
- Phone (Gadgetbridge BangleJSDeviceSupport) writes commands to NUS RX characteristic
- Watch notifies responses/events on NUS TX characteristic
- Line-based protocol (`\n` terminated), JSON messages with field `t`

## Design

- `BangleJsCompat` parses/detects Bangle.js commands.
- `NusGattServer` routes Bangle lines to `BangleJsCompat` and legacy envelope lines to `ProtocolHandler`.
- `WatchForegroundService.BangleCompatBridge` maps Bangle messages to existing local features.

## Command Mapping

### Incoming (Gadgetbridge -> Watch)

- `notify` -> `NotificationHelper.showFromPayload()` (mapped fields)
- `notify-` -> Android notification cancel by id
- `musicinfo` -> stores music payload for `MusicActivity`
- `musicstate` -> stores music payload for `MusicActivity`
- `call` -> logs + creates local incoming-call notification for `incoming/start`
- `find` -> `handleFindDevice({start:n})`
- `vibrate` -> Android vibrator
- `alarm` -> converted to internal `alarm_sync` payload and handled by existing alarm sync
- `calendar` -> converted to internal `calendar_sync` single-event payload
- `calendar-` -> logged (partial)
- `weather` -> stored raw payload (v1 usable)
- `is_gps_active` -> replies `gps_power false`
- `gps` -> accepted/logged/no-op
- `actfetch` -> replies `actfetch state=end` (not supported)
- `act` -> updates realtime HR/step flags
- `accelsender` -> logged/not implemented
- `http` -> logged/not implemented
- `canned_responses_sync` -> logged
- `cards` -> stored in Room (`loyalty_cards`, snapshot replace) and shown in `LoyaltyCardsActivity` (list + detail; raw barcode value, no barcode image rendering)
- `setTime(...)` -> mapped to `handleTimeSync()` (ack only; no privileged system clock set)
- `g.dump()` -> unsupported error response

### Outgoing (Watch -> Gadgetbridge)

- `ver` on connect/refresh
- `status` on connect and battery readings
- `gps_power` false on connect / on request
- `act` realtime when local HR/steps readings arrive and realtime enabled

## Not Implemented (Honest)

- Full Espruino JS runtime / app loader
- Bangle history export (`actfetch` data), track logs, navigation instructions protocol, canned reply UI sendback
- SleepAsAndroid accel streaming
- HTTP proxy / intents / file transfer
- Screenshot (`g.dump()`)
- Loyalty card barcode/QR image rendering (values are displayed; only formats forwarded by Gadgetbridge are received)

## Safety / Constraints

- No exploit, no watch privilege escalation, no ADB/destructive device actions.
- No fake BP/SpO2/steps values.
- No medical claims.
