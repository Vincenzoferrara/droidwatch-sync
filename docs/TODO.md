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
