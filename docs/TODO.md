# TODO

## Progress notifications (download/upload progress bar)
**Status:** TODO (not in Bangle.js standard notify; not forwarded by GB NotificationSpec)

### Goal
Show phone progress notifications (e.g. file download/upload) on the watch as the same updating notification with a progress bar.

### Why missing now
- Gadgetbridge `NotificationSpec` does not carry progress fields.
- Bangle.js `notify` protocol (GB -> watch) has no progress fields (id/src/title/body/... only).
- Watch `NotificationHelper` renders text notifications only (no `setProgress`).
- GB NotificationListener detects some progress notifications but may ignore/spam-filter some (e.g. WhatsApp progress #5554).

### Implementation plan (if implemented in future)
> Note: the old custom JSON BLE protocol fallback was removed; this project now uses Bangle.js BLE protocol only. Any future progress support must be designed as a Bangle-compatible/non-breaking extension (or handled entirely on the GB side) without reintroducing the removed custom envelope fallback.

1. **GB (gadgetbridge-m99-custom, NotificationListener / notification extraction)**
   - Read progress data from Android notification (`extras`): `EXTRA_PROGRESS`, `EXTRA_PROGRESS_MAX`, `EXTRA_PROGRESS_INDETERMINATE` / `NotificationCompat` helpers.
   - Detect ongoing/progress category (`CATEGORY_PROGRESS`) but avoid spam loops.
   - Add fields to internal model (extend `NotificationSpec` or side-channel payload): `progress`, `progressMax`, `progressIndeterminate`, `ongoing`, `when`.
   - Preserve stable notification ID/key so updates map to same notification.

2. **GB -> watch payload (M99CustomApkDeviceSupport / protocol builder)**
   - Include new fields in `buildNotification` JSON: `progress`, `progress_max`, `indeterminate`, `ongoing`.
   - Send updates when progress changes (throttle/debounce, e.g. min interval or delta threshold) to avoid BLE spam.
   - Send remove/cancel when notification is removed.

3. **Watch app (banglejs-android-watch / NotificationHelper + payload mapping)**
   - Parse progress fields in payload.
   - Use `NotificationCompat.Builder.setProgress(max, progress, indeterminate)` for progress notifications.
   - Keep same notification ID so updates replace the same notification.
   - Set `setOngoing(true)` while active (optional, careful) and clear when complete/removed.
   - Use normal text/icon behavior for non-progress notifications.

4. **Testing**
   - Test with browser/file download notification.
   - Verify updates replace same notification (no duplicates).
   - Verify final state (completed/canceled) removes or updates cleanly.
   - Verify no BLE/log spam (throttle updates).

### Notes
- Bangle standard `notify` has no progress fields; any support would need a careful non-standard extension.

## Recent updates
- [x] App name refs updated to `droidwatch-sync` (watch-side).
- [x] Call route choice: default phone via GB (phone SIM), secondary watch SIM/local dialer (Fossify/system).
- [x] Remote-call status screen kept minimal (End/Audio/Open Phone/Fossify); no fake remote DTMF/mute.
- [x] GB native “Share text to device” supported for DroidWatch Sync: shared text copied to watch Android clipboard.
- [ ] Shared clipboard watch→phone (bidirectional).

## Call audio/mute external dialer API
- [ ] FossifyOrg/Phone non accetta PR feature (solo bugfix): PR #959 creata ma da non usare come upstream. Valutare app telefono alternativa (non fork Fossify) o mantenere patch nel fork `Vincenzoferrara/Phone`.
- [ ] Se serve integrazione stabile, valutare Koler/OpenDialer o altro dialer open-source che accetti feature PR per API broadcast route/mute.

## Test passi/sync (dopo fix delta v98)
- [ ] Segnare valori iniziali (watch e GB).
- [ ] Fare +20/30 passi, aspettare 1-2 min: GB deve aumentare solo del delta.
- [ ] Riavviare/reconnettere sync e verificare che GB non salti del totale watch.
- [ ] Verificare che `delta GB ≈ nuovi passi watch` (scarto solo timing).
