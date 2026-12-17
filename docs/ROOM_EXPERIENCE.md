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

- [x] Connection status distinguishes device offline, relay reconnect and partner away.
- [x] Sync now and short playback action hints.
- [x] Durable Seen receipts for messages actually visible in an active chat.
- [x] Ephemeral typing with expiry and lifecycle cleanup.
- [x] Quoted replies and persistent per-participant emoji reactions.
- [x] New-message navigation without interrupting older-message reading.
- [x] Expandable composer and character count near the limit.
- [x] Durable shared queue with add, remove and Play next.
- [x] Saved Narrow / Normal / Wide landscape chat preference.
- [x] Background notifications for new incoming chat in an active room.
- [x] Picture-in-Picture with the same mounted player and playback actions.
- [x] Update notes, cancellation/retry, integrity/signature checks and channel handling.
- [x] GitHub Actions unit, relay rules, phone UI and optimized APK checks.

Notifications keep an active room connection through an Android foreground
service. Explicitly leaving ends it; force-stopping the app also ends delivery.
PiP depends on device support and the source player allowing playback there.
Chat and queue additions are optional fields/paths so older stored rooms remain
readable. New room features should be used on the same version on both phones.

## Validation

- Pure engine tests cover resync without conflicting seeks, typing throttling and
  expiry, viewport-only Seen, monotonic receipts, reply snapshots, reactions,
  notification deduplication and shared queue operations.
- Pure update tests cover numeric Preview versions, channel/package selection,
  architecture selection and rejection of changed downloads.
- Phone tests exercise long-press actions, quoted composition, new-message
  navigation, the long editor, room menu, queue, width selection and PiP layout.
- A separate Activity/service test opens a real Android PiP window with local
  generated video, receives a background message through a local relay, returns
  to the room and checks service/notification cleanup on leave.
- The optional Firebase SDK smoke probe also exercises Seen, reactions and queue
  between two disposable anonymous identities; it removes its test room.

### Preview 1 evidence — 2026-12-17

- [Build run 49983534810](https://github.com/liton021/cinesync/actions/runs/49983534810)
  passed on `f072b35`: all eight page-agent tests, five database-rules checks,
  Android unit tests, component UI suite (`OK (16 tests)`, including the live
  Firebase case skipped here), separate Activity/PiP/service test (`OK (1 test)`)
  and opted-in live Firebase SDK probe (`OK (1 test)`).
- The Activity test opens real Android PiP, checks that video time advances,
  expands Android's notification group, taps the actual message notification,
  checks that the same room displays the message and verifies cleanup on Leave.
  It runs in a fresh instrumentation process after the component UI tests.
- [Release validation 49975338264](https://github.com/liton021/cinesync/actions/runs/49975338264)
  produced `0.6.0-preview.1` / version code 27 APKs for ARM64, ARMv7 and x86_64.
  Package, version, architecture and signatures passed in Actions; all three
  downloaded files matched `SHA256SUMS.txt`. App sources and build configuration
  are unchanged since this signed validation; subsequent fixes affect tests/CI.
- The release certificate SHA-256 is
  `4661323246a693fcaca0d470e32dbf8a2c874322fcc67c06454eb48486c0f0be`,
  matching stable v0.5.5 and the verified updater's trusted certificate.

### Stable promotion — 2026-12-17

Preview 1 was reviewed and approved for the `v0.6.0` stable release. Promotion
keeps the tested app sources and build configuration unchanged. The stable
variant uses package `com.liton.cinesync`, version `0.6.0` / version code 27 and
the same release certificate as v0.5.5, allowing an in-place update. Preview
remains separately installed as `com.liton.cinesync.preview`.

Live SDK success confirms the configured project accepts these app operations.
It does not confirm that production uses the exact checked-in database rules.
The two-phone cap remains enforced by the app's membership transaction; the
server-enforced fixed-slot schema is still separate work, as documented in
[SETUP.md](SETUP.md#relay-firebase-realtime-database).
