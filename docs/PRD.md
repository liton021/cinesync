# Product Requirements — Cinesync

## 1. Problem

Two people who live apart want to watch the same thing at the same time and talk
about it. Existing watch-party apps (Teleparty, Hearo, Prime Watch Party, Rave)
are built as plugins for one specific provider's player. They cannot sync an
arbitrary URL that the user supplies, because they never see the media element —
they see the provider's page and its private API.

## 2. Users

Exactly two. No accounts to grow, no feed, no discovery. A long-distance couple.
Both are Android users. Both are comfortable pasting a link.

Design consequence: **optimise for the two-person case ruthlessly.** No group
rooms, no friend lists, no profiles, no social features in v1.

## 3. Core use case

1. Husband opens Cinesync, creates a room, gets a 6-character code.
2. Wife opens Cinesync, enters the code.
3. Husband pastes a video page URL. Both devices load it.
4. Husband presses play. Wife's player starts within ~0.5 s.
5. Either pauses or seeks; the other follows.
6. They talk (text in v1, voice in v2).
7. Either disconnects; the room dies.

## 4. Requirements — v1

### R1 Room creation and joining
- Create room → short human-readable code (6 chars, unambiguous alphabet).
- Join by code. Two participants maximum.
- Room is ephemeral: no persistence after both leave.

### R2 URL loading
- Either participant can set the URL.
- Both devices load the same URL in an in-app WebView.
- URL is shared through the room, never through an external channel.

### R3 Player detection and hooking
- Injected script polls for `video`/`audio` elements every 500 ms.
- Each element is hooked exactly once.
- Hooks cover: `play`, `pause`, `seeking`/`seeked`, `ratechange`, `timeupdate`,
  `waiting`, `playing`, `ended`.
- Script is injected into every frame where it is permitted.

### R4 State synchronisation
- Authoritative host model: the room creator is host for the session.
- Messages: `PLAY`, `PAUSE`, `SEEK`, `RATE`, `HEARTBEAT`, `STATE_REQ`, `STATE`.
- Drift under 500 ms: ignore.
- Drift 500 ms – 1.5 s: temporarily nudge `playbackRate` (e.g. 1.03 / 0.97)
  until caught up, then restore.
- Drift over 1.5 s: hard seek to target time.
- Brief buffering stays local. On sustained buffering, the other player waits
  and resumes when the stalled player recovers.

### R5 Graceful degradation
- If injection fails on a site, detect it (no hook reported within N seconds).
- Offer "Manual sync": a big shared start button with a 3-2-1 countdown on both
  devices, plus explicit pause/seek buttons that the partner sees as suggestions.

### R6 Chat
- Simple text channel in the room. Ephemeral.

### R7 Resilience
- Reconnect after network loss, resync state from host.
- Show clear connection status (connected / reconnecting / partner away).

## 5. Non-goals — v1

- iOS
- More than two participants
- Video/voice calling (v2)
- Accounts, profiles, history, recommendations
- Any content hosting
- Any DRM circumvention
- Downloading or extracting media URLs

## 6. Success criteria

The app is a success if, on a normal evening, both people press play once and
watch 90 minutes without touching a sync control, with drift never visible.

That's the whole bar. Aesthetic polish and feature count are irrelevant compared
to that.

## 7. Key risks

| Risk | Severity | Mitigation |
|---|---|---|
| Sites block JS injection into cross-origin frames | High | Manual sync fallback; document which sites work |
| DRM-protected players cannot be controlled | High | Out of scope by design; fallback only |
| WebView cannot play some codecs (H.265, some HLS) | Medium | Detect failure, warn, fallback to manual or external |
| Clock skew between devices | Medium | Explicit clock-sync handshake, not wall-clock trust |
| WebRTC signalling complexity | Medium | Start on Firebase; WebRTC is an optimisation |
| Legal exposure from "free movie sites" | High | App is a generic browser + remote control; user chooses sources. See LEGAL.md |
