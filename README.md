# Cinesync

Synchronized watch-together for two people, on Android.

Two separate phones, one movie, same moment. Cinesync loads a video page in an
in-app browser, hooks whatever `<video>` element that page creates, and keeps the
two players within a few hundred milliseconds of each other. You can also talk
while you watch.

Built for exactly two people at a distance — not a social platform.

---

## Status

Scaffold + design. Code compiles as a skeleton; the sync engine, WebView host and
pairing flow are implemented in v1 scope described in [docs/ROADMAP.md](docs/ROADMAP.md).

## What it does

| Capability | v1 |
|---|---|
| Paste any video URL, both devices load it | yes |
| Auto-detect and hook `<video>`/`<audio>` on the page | yes |
| Sync play / pause / seek | yes |
| Drift correction without jarring hard seeks | yes |
| Manual "countdown sync" fallback when injection is blocked | yes |
| Text chat | yes |
| Voice call | v2 |
| Screen-free "just audio" mode | v2 |

## What it explicitly does not do

- It is **not** a streaming service and hosts **no** content.
- It does **not** circumvent DRM, paywalls, or site protections.
- It does **not** rip, download, or extract stream URLs.
- It does **not** guarantee sync on every site. Many sites block script injection
  into their frames, and for those Cinesync falls back to manual sync.

See [docs/LEGAL.md](docs/LEGAL.md) for the honest version of this.

## Requirements

- Android Studio Ladybug or newer
- JDK 17
- Android SDK 34, minSdk 26
- A Firebase project (free Spark tier is enough) — see [docs/SETUP.md](docs/SETUP.md)

## Build

```bash
git clone git@github.com:liton021/cinesync.git
cd cinesync
cp local.properties.example local.properties   # set sdk.dir
# add app/google-services.json from Firebase (see docs/SETUP.md)
./gradlew :app:assembleDebug
```

## Project layout

```
app/src/main/
  kotlin/dev/cinesync/
    ui/            Compose screens (home, room, browser)
    web/           WebView host, JS bridge, injection
    sync/          Room state, clock sync, drift correction
    data/          Settings, room history, persistence
  assets/
    sync-agent.js  injected into every frame
docs/              product + engineering documents
```

## Documentation

- [PRD](docs/PRD.md) — what and why, v1 scope, non-goals
- [Architecture](docs/ARCHITECTURE.md) — components, WebView strategy, data flow
- [Sync Protocol](docs/SYNC_PROTOCOL.md) — message schema, clock sync, drift math
- [Control Model](docs/CONTROL_MODEL.md) — both partners have equal control
- [Roadmap](docs/ROADMAP.md) — v1 / v2 / v3
- [Setup](docs/SETUP.md) — GitHub Actions build and releases
- [Legal](docs/LEGAL.md) — what this app can and cannot be used for
- [Site Matrix](docs/SITE_MATRIX.md) — tested behavior by player type

## License

Private. All rights reserved.
