# Roadmap

## v0.1.0 — First installable build

- [x] Product scope and non-goals
- [x] Sync protocol and shared-control decision
- [x] ABI split + universal APK plan
- [ ] Pairing flow and room transport
- [ ] WebView shell and sync agent
- [ ] Basic shared playback controls
- [ ] GitHub Actions build + downloadable release

**Ship bar:** both devices can join a room, open the same user-supplied page, and
sync play/pause/seek on a plain HTML5 player. The app builds in CI and attaches
installable APKs to a GitHub Release.

## v0.2.0 — Make it a good evening

- Voice chat (WebRTC audio)
- Better permission prompts and audio route selection
- Reconnect polish and room expiry
- Fullscreen playback and orientation handling
- Manual countdown sync UI
- A first-party site test matrix, filled in through real-device testing

## v0.3.0 — Reliable enough to forget about

- NTP-style clock offset estimation
- Gentle playback-rate drift correction
- Buffering coordination (slower participant wins)
- Persistent settings and last URL
- Accessibility: TalkBack labels, reduced motion, larger tap targets

## v1.0.0 — Couple-ready

- End-to-end encrypted room messages
- Hardened room codes and rate limits
- Test on Android 8 through current Android releases
- App signing key backup and stable update path
- Privacy and data-retention review
- Reproducible release notes and checksums

## Explicitly out of scope

- Content hosting, scraping, or download
- DRM or access-control circumvention
- User feeds or public discovery
- More than two participants, unless both users ask for it later
