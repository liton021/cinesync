# Cinesync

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

## Current status

`v0.2.6` splits the app into two independent WebView instances: one dedicated to the room player (`playerWebView`), and one for searching/browsing (`browserWebView`). This ensures that switching to the browser or returning to the room never unloads or resets the active video session. **Cross-device sync is not yet
wired up**: rooms are created and joined, the player is hooked and controlled
locally, but messages are not yet carried between two phones. That needs a relay
both phones can reach, which is the next milestone (see
[docs/ROADMAP.md](docs/ROADMAP.md)).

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
    web/           WebView host, JS bridge, injection
    sync/          SyncEngine, clock sync, drift controller, protocol
    data/          settings, profile, room history
  assets/
    sync-agent.js  injected into every frame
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
