# Roadmap

## v0.1.0 — Foundation

- [x] Product scope and non-goals
- [x] Sync protocol and shared-control decision
- [x] ABI split + universal APK plan
- [x] Gradle wrapper + GitHub Actions build
- [x] WebView shell and sync agent
- [x] Room create/join screens
- [x] Release pipeline with downloadable APKs

## v0.2.0 — The screen flow

- [x] Name on first launch
- [x] Home: settings button (top-right), Create, Join
- [x] Home: recent rooms list, last 3 entries
- [x] Room: thin top bar with back, room code, copy and browser icons
- [x] Room: 16:9 video area that ignores all touch input
- [x] Room: controller with -10s, play/pause, +10s and landscape zoom
- [x] Room: chat panel
- [x] Browser screen sharing the room's WebView

## v0.2.7 — Site volume unmute

- [x] Force the active site player unmuted at 100% volume when a video opens in the room (Android media volume untouched).

## v0.2.8 — Ad blocking

- [x] Settings picker with four modes: Off / Built-in / DNS / Both.
- [x] Built-in mode: `shouldInterceptRequest` matches subresource hosts against `assets/adblock-hosts.txt`.
- [x] DNS mode: loopback proxy resolves through AdGuard DNS-over-HTTPS and `ProxyController` points the WebViews at it (Android 9+).
- [x] Both mode: the two layers stacked.
- [x] Privacy note in Settings states what the DNS provider can see.

## v0.2.9 — The wire (current)

- [x] `FirebaseRoomTransport`: messages published with POST, received over the Realtime Database event stream (SSE), presence under `/rooms/<code>/presence`.
- [x] `FirebaseConfig` reads `assets/firebase-config.json`; without it the app falls back to `LocalRoomTransport` and says so once per launch.
- [x] Setup steps and database rules in [SETUP.md](SETUP.md#relay-firebase-realtime-database).
- [ ] Two-phone verification: drift, reconnect, chat, presence.

**Known gap:** the transport is real, but it has not been exercised on two
physical devices yet, and the database rules are intentionally permissive.

## v0.3.0 — Identity, updates and polish (current)

- [x] Application id `com.liton.cinesync`, app name **CineSync**.
- [x] One committed signing key, so releases install over the previous version.
- [x] In-app update card: check GitHub releases, download the ABI-matching APK, hand it to the installer.
- [x] Firebase config derived from the project's `google-services.json` (REST, no SDK), with Realtime Database URL discovery.
- [ ] Presence: show when the partner joins or leaves (the transport already writes presence; the UI does not read it yet)
- [ ] Chat messages carried over the transport in the room UI
- [ ] Drift correction verified on two physical devices
- [ ] Reconnect and resync after a dropped relay
- [ ] Tighten database rules (Firebase Auth or per-room tokens)

## v0.4.0 — Comfortable

- [ ] Voice chat (WebRTC audio)
- [ ] Manual countdown-sync UI for sites that block injection
- [ ] Fullscreen and orientation polish
- [ ] Playback rate control
- [ ] Presence timeout on the relay (presence nodes are written but never expired)

## v1.0.0 — Couple-ready

- [ ] End-to-end encrypted room messages
- [ ] Hardened room codes and rate limits
- [ ] Tested across Android 8 to current
- [ ] Stable release signing key with a documented backup
- [ ] Privacy and data-retention review

## Explicitly out of scope

- Content hosting, scraping, or download
- DRM or access-control circumvention
- User feeds or public discovery
- More than two participants, unless both users ask for it later
