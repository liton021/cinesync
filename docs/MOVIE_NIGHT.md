# CineSync · Movie night

The selected scope is 27 items. Voice and push-to-talk (#17, #18) are deferred.
The Movie night feature set is included in **v1.0.0 Stable** after Preview review.
Use the matching Stable APK on **both** phones. Preview has its own local data and
anonymous identity, separate from Stable. When moving from Preview, install
Stable on both phones and create/pair a Stable room; no Preview data is imported.

## Where to find things

- **Player (#8, #12, #13):** single tap shows the controls, double-tap the
  left/right side to move both players by ten seconds. Drag the timeline to see
  the target time; only releasing commits a seek. Tap duration to show the time
  left and estimated local finish, assuming uninterrupted playback.
- **Picture & data (#5, #41, #61, #69):** quality is a per-phone choice on
  HLS.js and Video.js players that expose renditions. Auto uses the site's ABR;
  Low data prefers up to 480p (or the lowest exposed level) and makes GIFs
  tap-to-load. A manual quality choice overrides that preference. Ambient glow
  samples a tiny local colour swatch only on accessible video and never stores
  the frames. In portrait it lights the edge of chat. Lowering landscape opacity
  makes the left chat panel float over the picture. At 100% it can sit beside it.
- **Playback resilience (#2, #68, #71):** after watching together, a sustained
  disconnect pauses playback after about six seconds. Reconnecting never counts
  as pressing Play. Brief stalls stay local; low buffer on both sides can trigger
  an earlier hold. Ordinary buffering may resume automatically. Renderer failure
  replaces the inner WebView and restores the last position. A second failure
  within 30 seconds offers manual retry.
- **Room menu → Movie night (#19, #23, #25, #26, #28):** open one room together
  with the six-character code and tap **Pair this phone** on each device. Home
  now offers one-tap access. Unpair removes this device's shortcut and invite
  listener; it does not release a membership slot. After clearing app data or
  changing phones, create and pair a new room. No account/password is required.
  Invitations appear on the paired Home screen, including when it next connects
  within an hour. v1.0.0 also sends paired invitations
  through FCM when the room is closed; see [PUSH.md](PUSH.md) for setup and delivery
  limits. Unpairing stops those invitations, but recent-room chat can still notify.
  Both phones need to sync a schedule or
  cancellation before going offline. Reminders use Android local inexact alarms;
  allow notifications on both phones. Android may delay delivery. A 2/5/10 minute
  break pauses both screens and counts down; either person can press Play. The
  host records shared watch sessions after ten seconds of joint playback. Our
  memories shows the latest 50 entries, with title, date and approximate time
  spent watching together, excluding pauses and buffering.
- **Chat (#16, #21, #31, #32, #35, #39):** swipe a message to quote it. Long
  press your sent text to edit it. Existing quote snapshots remain as sent.
  Tap the smiley beside the composer for built-in movie stickers, or paste a
  direct HTTPS GIF/WebP media link from Tenor or GIPHY. Other URLs stay text.
  Supported links load directly from the media host, with no provider search or
  API key. Live reactions disappear; a special heart also vibrates the receiving
  phone. Both partners must be connected in the room for the live-reaction and
  heart buttons to become active. These are not offline messages or push alerts.
  Reply directly from a message notification while the room is active.
  A notification reply does not mark the chat Seen.
- **Links & queue (#44, #45, #46, #48, #49, #54):** share a text link to CineSync
  from Android. Choose a room, then open it or queue it. The browser star saves
  a favourite; Quick links lists favourites and local history, which can be
  cleared separately. Continue watching reopens the room and uses live state
  when a partner is watching. Random picks use the existing queue. Only the host
  advances after the ten-second end-of-video countdown; either phone can cancel.

## Compatibility and checks

Existing playback, chat and queue paths remain usable. Optional chat payloads
carry `editedAt`, `sticker` and `gif` with plain text fallback. Ephemeral
`PRESENCE`, `LIVE_REACTION`, `UP_NEXT`, `CANCEL_NEXT` and `BREAK` signals use
the existing expiring slots. `/rooms/<code>/together/plans` and `memories`
inherit room membership rules. Pairing uses existing room membership and a
local preference. As in v0.6.0, the two-device cap is an app transaction, not a
new server-enforced membership scheme.

Run `build.yml` with `preview=true`, `phone=true`, `firebase=true` and, once the
backend is deployed, `push_delivery=true`. The live probes use disposable rooms
and sender identities, without modifying users' rooms.
Check a pair of physical phones on different networks for disconnect timing,
manual resume, GIF playback, alarms during idle, haptics and site-specific
quality support. Do not infer these from the emulator's network or screen.
