# CineSync

Synchronized watch-together for two people, on Android.

Two phones, one movie, same moment. CineSync loads a video page in an in-app
browser, hooks whatever `<video>` element that page creates, and keeps the two
players within a few hundred milliseconds of each other. You can also chat while
you watch.

Built for exactly two people at a distance — not a social platform.

**CineSync 1.0.0 · Stable launch** — [Download the Android APK](https://github.com/liton021/cinesync/releases/latest).
Choose ARM64 for most phones, and install the same version on both devices.
Android 8.0 or later is required; Google Play services are needed for closed-app push.

---

## Screens

**First launch** asks for your name once. After that you always land on Home.

**Home**
- Settings button in the top-right corner.
- **Create room** makes a new room and gives you a 6-character code.
- **Join with code** accepts a code or a pasted CineSync invitation.
- **Recent rooms** lists the last 3 rooms this device created or joined.

**Room**
- Tap the code to copy it, or use **Share** to send an invitation.
- **Choose a video** opens the browser. The globe lets you change pages later.
- A **16∶9 video area** at the top, with room information and playback controls
  over the picture. Tap the picture to show or hide controls; a tap never
  changes playback on its own.
- Controls fade after **three seconds** of inactivity. Back 10s, play/pause,
  forward 10s, a draggable timeline and the landscape toggle all stay inside
  the picture. Holding a control or scrubbing keeps them visible.
- Tap **Leave** in the video header to open **Do you want to leave?** Choose
  **Yes** to return home or **No** to keep watching with your chat and draft.
  Android **Back** opens the same confirmation before leaving the room.
- **Room chat** keeps your messages on the right and shows sender names on
  incoming messages from updated clients. Chat fills the space below the video;
  rejoining restores up to 200 messages.
- The room menu offers **Sync now**, a shared **Watch queue**, landscape chat
  width and **Picture-in-Picture**. Network loss and relay reconnect have their
  own status, and playback changes briefly name the person who made them.
- Long-press a message to **Reply** or react. **Seen** means the message was
  visible in your partner's active chat; Delivered still means their device
  received it. Typing indicators expire automatically.
- Reading older chat keeps your place. A new-message button returns to the
  latest replies. The composer expands for long messages, up to 2,000 characters.
- Live-room messages use Android notifications in the background. v1.0.0 also
  supports [private FCM push](docs/PUSH.md) for recent-room
  messages and paired Movie night invitations after leaving the room or swiping
  away the task. Android Force stop still blocks delivery until reopening.

Turn the phone sideways and the room rearranges itself instead of squeezing the
portrait layout into a short window:

- The system bars get out of the way and the video takes the full height.
- The playback buttons sit in the middle. Drag the timeline along the bottom
  to seek. Controls fade after three idle seconds. Tap to show them.
- Chat starts closed and opens on the left. New replies turn the chat icon
  green and show a count even after playback controls fade. Back closes chat,
  then returns to portrait. A half-written message survives the toggle.
- Each phone can switch between fullscreen and portrait independently.
  The player stays attached and keeps its playing or paused state.
- If the site has its own fullscreen button, that works too: CineSync hands the
  whole window to the page and system Back closes it.
- The screen stays awake while you are in a room, and the layout also works in
  split-screen or a floating window, not only on a rotated phone.

**Browser** lets you paste a URL and choose **Open in room**. To visit the
page first, tap **Go** or choose a quick link. Tap **Watch** to share the
current page. Browsing uses a separate WebView, so closing the browser keeps
your room's current video in place.

## Streaming quality

Each phone uses the video site's adaptive stream. For HLS.js players exposing
the active `window.hls` instance and Video.js players exposing quality levels,
CineSync can temporarily lower the bitrate ceiling when the buffer runs low.
After the buffer recovers, the player can choose higher qualities again.
Available resolutions depend on the source. Fixed-quality media keeps its
original resolution.

Brief buffering on one phone lets the other continue playing. If a stall
persists, the other player waits and resumes when the stream recovers.

## What it explicitly does not do

- It is **not** a streaming service and hosts **no** content.
- It does **not** circumvent DRM, paywalls, or site protections.
- It does **not** rip, download, or extract stream URLs.
- It does **not** guarantee sync on every site. Some sites sandbox their players,
  use DRM-only playback paths, or prevent page scripting, so those players may
  remain inaccessible to CineSync controls.

See [docs/LEGAL.md](docs/LEGAL.md) for the honest version of this.

## Ad blocking

Settings has four modes, and they stack:

| Mode | What happens |
| --- | --- |
| **Off** | Nothing is filtered. |
| **Built-in** | Subresource requests are matched against a bundled host list (`app/src/main/assets/adblock-hosts.txt`) on the device. Nothing leaves the phone. |
| **DNS** | Hostnames are resolved through AdGuard DNS-over-HTTPS (`https://dns.adguard-dns.com/dns-query`) by a loopback proxy, and the app's WebViews are pointed at it with `androidx.webkit` `ProxyController`. Needs Android 10+. |
| **Both** | Built-in list plus DNS, which is the default recommendation. |

Honest limits:

- The DNS resolver sees which domains are looked up; the video itself still loads
  from the site you opened.
- Only Cinesync's WebViews are affected. The phone's system DNS and other apps are
  never changed.
- Ads served from the site's own domain, and fake buttons that are ordinary page
  markup, cannot be blocked by either mode.
- On Android 8 and 9, select Built-in to filter requests locally.

## Relay (cross-device play)

Two phones exchange playback and chat through the Firebase Realtime Database
Android SDK. Playback controls use short-lived signals; room links and playback
positions persist; chat has a local outbox and sent/delivered acknowledgements.
The connection details live in
`app/src/main/assets/firebase-config.json`; a template is committed as
`firebase-config.example.json` and the full setup is in
[docs/SETUP.md](docs/SETUP.md#relay-firebase-realtime-database).

If that file is absent the app still builds and runs, but cross-device rooms are unavailable. The Firebase project must have Anonymous Authentication enabled and use the membership rules in [docs/SETUP.md](docs/SETUP.md#relay-firebase-realtime-database); the client build is configured to require it.

## Current status

**v1.0.0** promotes the verified Movie night and push Preview feature set to the
Stable launch: [two-phone pairing, shared breaks, invitations and reminders](docs/MOVIE_NIGHT.md),
playback recovery, richer chat and [FCM + Cloudflare Workers push](docs/PUSH.md)
without a paid Firebase plan. Live emoji and heart buttons require both partners
to be in the room; they are disabled while watching alone.

Existing signed Stable installs update in place. Preview is a separate package:
install Stable on both phones and create/pair a Stable room; Preview data is not
automatically imported. Emulator/CI checks do not guarantee every physical
phone's background delivery or compatibility with every video site.

`v0.6.0` adds richer chat, a shared watch queue, connection status,
manual resync, background notifications, PiP and verified update downloads.
The selected scope and validation are tracked in [docs/ROOM_EXPERIENCE.md](docs/ROOM_EXPERIENCE.md).
`v0.5.5` moves room actions and playback controls over the video to give chat
more space, adds portrait scrubbing and asks before leaving a room.
`v0.5.1` fixes room creation and joining after the Firebase SDK migration, and
distinguishes service access errors from connection problems. `v0.5.0` restores
each room's saved video and paused position and adds acknowledged, retryable
chat. `v0.4.7` makes video players
inside nested iframes fill the room video area and hide the wrapper site's
headers and sidebars. `v0.4.6` fixed player detection
on pages that attempt an app-link redirect and lets sites that reject WebView's
legacy browser identity load their mobile player. Messages sent before `v0.4.3`
may still appear on the left.
Each [release](https://github.com/liton021/cinesync/releases/latest)
has a standalone APK for ARM64, 32-bit ARM and x86_64.

The frame-aware bridge depends on the installed Android System WebView supporting
AndroidX `DOCUMENT_START_SCRIPT` and `WEB_MESSAGE_LISTENER`. Older providers keep
the main-frame fallback and may not control cross-origin iframe players.

## Updates

Settings has an **Updates** card that checks the latest public GitHub release,
selects the APK for the phone's ABI, shows release notes and supports cancellation
and retry. It verifies the checksum, version, package and signing certificate
before offering Android's installer. Stable and Preview are separate packages
and channels. Checking uses GitHub's public releases API without a token.
Android still asks the user to confirm installation. Older Previews used
temporary debug keys and need one uninstall of **CineSync Preview** to move to
the new stable Preview key. Stable CineSync is unaffected by that migration.

## Requirements

- Android Studio Ladybug or newer
- JDK 17
- Android SDK 34, minSdk 26

## Build

Everything is built by GitHub Actions — see [docs/SETUP.md](docs/SETUP.md).

```bash
git clone git@github.com:liton021/cinesync.git
cd cinesync
./gradlew :app:assembleDebug
```

## Project layout

```
app/src/main/
  kotlin/com/liton/cinesync/
    ui/            Compose screens and components
      screens/     NameSetup, Home, Settings, Room, Browser
      components/  PlaybackController, ChatPanel
      theme/       colours and type scale
    web/           WebView host, JS bridge, injection, ad blocking
    sync/          SyncEngine, clock sync, drift controller, protocol
    data/          settings, profile, room history
  assets/
    sync-agent.js  injected into every frame
    adblock-hosts.txt  built-in ad/tracker host list
docs/              product + engineering documents
```

## Documentation

- [PRD](docs/PRD.md) — what and why, scope, non-goals
- [Architecture](docs/ARCHITECTURE.md) — components, WebView strategy, data flow
- [Sync Protocol](docs/SYNC_PROTOCOL.md) — message schema, clock sync, drift math
- [Control Model](docs/CONTROL_MODEL.md) — both partners have equal control
- [UI Spec](docs/UI_SPEC.md) — the exact screen layout
- [UI Feedback](docs/UI_FEEDBACK.md) — screenshot issue and fix status
- [Roadmap](docs/ROADMAP.md) — what is next
- [Setup](docs/SETUP.md) — GitHub Actions build and releases
- [Legal](docs/LEGAL.md) — what this app can and cannot be used for
- [Site Matrix](docs/SITE_MATRIX.md) — tested behaviour by player type

## License

All rights reserved. Public source availability does not grant permission to reuse or redistribute the app.
