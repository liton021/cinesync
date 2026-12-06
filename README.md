# CineSync

Synchronized watch-together for two people, on Android.

Two phones, one movie, same moment. Cinesync loads a video page in an in-app
browser, hooks whatever `<video>` element that page creates, and keeps the two
players within a few hundred milliseconds of each other. You can also chat while
you watch.

Built for exactly two people at a distance — not a social platform.

---

## Screens

**First launch** asks for your name once. After that you always land on Home.

**Home**
- Settings button in the top-right corner.
- **Create Room** — makes a new room and gives you a 6-character code.
- **Join Room** — enter a code someone gave you.
- **Recent Rooms** — the last 3 rooms this device created or joined.

**Room**
- Thin top bar: back on the left, the room code in the middle, **copy** and
  **browser** icons on the right.
- A **16:9 video area** below the bar. The video surface deliberately ignores
  touch, so a stray tap never disturbs playback.
- A **controller** under the video: back 10s, play/pause, forward 10s, and a
  zoom toggle that forces landscape.
- A **chat** panel under the controller.

**Browser** (from the browser icon) is a real browser with a URL bar, quick
links, and an *Open in Player* button. It shares the room's WebView, so what
you open here is what plays in the room.

## What it explicitly does not do

- It is **not** a streaming service and hosts **no** content.
- It does **not** circumvent DRM, paywalls, or site protections.
- It does **not** rip, download, or extract stream URLs.
- It does **not** guarantee sync on every site. Many sites block script injection
  into their frames, and for those Cinesync falls back to manual sync.

See [docs/LEGAL.md](docs/LEGAL.md) for the honest version of this.

## Ad blocking

Settings has four modes, and they stack:

| Mode | What happens |
| --- | --- |
| **Off** | Nothing is filtered. |
| **Built-in** | Subresource requests are matched against a bundled host list (`app/src/main/assets/adblock-hosts.txt`) on the device. Nothing leaves the phone. |
| **DNS** | Hostnames are resolved through AdGuard DNS-over-HTTPS (`https://dns.adguard-dns.com/dns-query`) by a loopback proxy, and the app's WebViews are pointed at it with `androidx.webkit` `ProxyController`. Needs Android 9+. |
| **Both** | Built-in list plus DNS, which is the default recommendation. |

Honest limits:

- The DNS resolver sees which domains are looked up; the video itself still loads
  from the site you opened.
- Only Cinesync's WebViews are affected. The phone's system DNS and other apps are
  never changed.
- Ads served from the site's own domain, and fake buttons that are ordinary page
  markup, cannot be blocked by either mode.
- On Android 8 and older, DNS modes fall back to the built-in list.

## Relay (cross-device play)

Two phones exchange sync messages through a Firebase Realtime Database (REST +
event stream, no SDK). The connection details live in
`app/src/main/assets/firebase-config.json`; a template is committed as
`firebase-config.example.json` and the full setup is in
[docs/SETUP.md](docs/SETUP.md#relay-firebase-realtime-database).

If that file is absent the app still builds and runs, but rooms stay
device-local and the UI says so once per launch. The room code is the only thing
keeping a room private — tighten the database rules before sharing anything
sensitive.

## Current status

`v0.3.3` removes the invalid API-key `auth` parameter from Realtime Database
requests. Firebase accepts the public room rules without it, and its SSE endpoint
rejects an API key as an auth token, which caused the 401 and prevented incoming
play/pause commands from reaching the other phone. This build also polls the
active player state while in a room and offers optional diagnostics under
Settings → Playback.

The 401 fix should restore cross-device command delivery. Play/pause still needs
your two-phone retest because playback policies differ by video site.

## Updates

Settings has an **Updates** card: it asks GitHub for the latest release, compares
versions, downloads the matching APK for the phone's ABI and hands it to the
system installer. Because the repository is private, this needs a read-only
GitHub token in `assets/firebase-config.json` (`githubToken`); without it the card
says so and you can still download releases manually.

Every release is signed with the same committed key
(`keystore/cinesync-release.jks`), so a new APK installs straight over the old one.
Earlier builds were signed with a throwaway CI debug key, which is why updates
kept failing with a package/signature conflict — that one-time uninstall is the
last one you need.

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
  kotlin/dev/cinesync/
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

Private. All rights reserved.
