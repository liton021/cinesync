# Room experience — v0.6.0

Approved scope: feature proposals 1, 5, 9, 19, 20, 22, 23, 25, 28, 36,
43, 51, 52 and 60. Keep two-person rooms, the 16:9 portrait picture, three-second
controls and the Leave → Yes/No confirmation.

## Design

Keep Ink #0A0A13, raised Ink #14141F, Violet #B5A2FF, text #F8F7FF,
Mint #6AE7BB and Coral #FF989F. Plus Jakarta Sans remains the typeface;
body text stays left aligned. Room actions belong in the video header's menu,
reply previews belong above the composer, and reactions belong below messages.
Use one quiet shared queue sheet rather than another permanent toolbar.
Review: this extends the existing cinema layout; it preserves chat space and
avoids adding unrelated visual treatments.

## Delivery checklist

- [ ] Connection status distinguishes device offline, relay reconnect and partner away.
- [ ] Sync now and short playback action hints.
- [ ] Durable Seen receipts for messages actually visible in an active chat.
- [ ] Ephemeral typing with expiry and lifecycle cleanup.
- [ ] Quoted replies and persistent per-participant emoji reactions.
- [ ] New-message navigation without interrupting older-message reading.
- [ ] Expandable composer and character count near the limit.
- [ ] Durable shared queue with add, remove and Play next.
- [ ] Saved Narrow / Normal / Wide landscape chat preference.
- [ ] Background notifications for new incoming chat in an active room.
- [ ] Picture-in-Picture with the same mounted player and playback actions.
- [ ] Update notes, cancellation/retry, integrity/signature checks and channel handling.
- [ ] GitHub Actions unit, relay rules, phone UI and optimized APK checks.

Notifications keep an active room connection through an Android foreground
service. Explicitly leaving ends it; force-stopping the app also ends delivery.
PiP depends on device support and the source player allowing playback there.
Chat and queue additions are optional fields/paths so older stored rooms remain
readable. New room features should be used on the same version on both phones.
