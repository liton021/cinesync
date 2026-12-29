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

## v0.2.9 — The wire

- [x] `FirebaseRoomTransport`: messages published with POST, received over the Realtime Database event stream (SSE), presence under `/rooms/<code>/presence`.
- [x] `FirebaseConfig` reads `assets/firebase-config.json`; without it the app falls back to `LocalRoomTransport` and says so once per launch.
- [x] Setup steps and database rules in [SETUP.md](SETUP.md#relay-firebase-realtime-database).
- [ ] Two-phone verification: drift, reconnect, chat, presence.

**Known gap:** the transport is real, but it has not been exercised on two
physical devices yet. The configured database currently allows unauthenticated
room reads and writes for testing only.

## v0.3.3 — Relay auth fix

- [x] Remove API-key `auth` query from RTDB app requests. Firebase SSE rejected it with 401 even though room rules permit access.
- [x] Poll the active WebView player state while a room is open.
- [x] Verify no-auth live SSE delivery against the configured database.

## v0.4.0 — Iframe player controls and public updates

- [x] Install the media agent at document start in supported HTTP(S) frames.
- [x] Send play/pause/seek commands to the frame with the best detected media element.
- [x] Update the in-room progress bar from the selected frame's current position and duration, without numeric timestamps.
- [x] Remove temporary diagnostics UI.
- [x] Check and download public GitHub releases without an API token.
- [x] Keep release signing credentials in Actions secrets instead of source control.
- [ ] Verify iframe player controls and timeline on two physical phones.
- [ ] Configure Firebase Authentication and restrictive RTDB rules before offering public room service.

## v0.4.1 — Landscape that works

- [x] Two-pane landscape room: full-height video, floating controller, chat rail.
- [x] Window-size layout decision with hysteresis, so split-screen and freeform
      windows get the right shape without flipping when system bars hide.
- [x] System bars hidden in landscape and restored on leave/resume.
- [x] Chrome fades out during playback and a deliberate tap brings it back.
- [x] Chat rail toggles from the top bar; a half-typed message survives the toggle.
- [x] Page-initiated fullscreen (`onShowCustomView`) supported, Back closes it first.
- [x] Screen stays awake inside a room; Zoom button locks/unlocks orientation.
- [x] Compact browser toolbars in landscape; Home and name setup scroll.
- [ ] Two-phone check of the landscape room (controller overlay, chat rail,
      page fullscreen, rotation while playing).

## v0.4.2 — Shared link sync

- [x] `SyncEngine` owns the room's current link, so a pick on one phone updates
      the same state the other phone's UI reads (placeholder, state polling,
      cinema and site volume all follow).
- [x] A remote `URL` no longer reloads the page when it is already showing.
- [x] `STATE` carries the link, so a phone that joins after the pick learns it.
- [x] `HELLO` now pushes the answering peer's own state (link + position)
      instead of only asking, so a late joiner is never left without the link.
- [ ] Two-phone verification of link sync.

## v0.4.3 — Mobile redesign and room history

- [x] Original cinema artwork, phone onboarding, code sharing and a link picker.
- [x] Chat ownership survives rejoining, restarting and changing the display name.
- [x] Restore the last 50 chat messages independently of playback traffic.
- [x] Keep play, pause and skips at the current video position across phones.
- [x] Fullscreen transport controls and a shared timeline with optional chat.
- [x] Publish architecture-specific APKs with checksums.

## v0.4.4 — Playback continuity and unread chat

- [x] Keep the video attached through landscape, portrait and fullscreen Back.
- [x] Move landscape chat to the left and show unread replies over the movie.
- [x] Let short stalls pass and resume after waiting for a partner's stream.
- [x] Adjust bitrate limits to local buffer conditions on supported players.

## v0.4.5 — Returning to portrait

- [x] Keep the site's playback area stable across rotations and chat changes.
- [x] Prevent stale paused heartbeats from undoing Play.
- [x] Recover locally from repeated interruptions immediately after Play.

## v0.4.6 — Site compatibility

- [x] Keep scanning for a late player after a blocked app-link navigation fires beforeunload.
- [x] Present a standard Chrome mobile identity instead of WebView's legacy markers.
- [x] Aggregate cinema availability across frames so a wrapper frame cannot report the player missing.
- [x] Clear the waiting or unsupported notice once any frame hooks the room's video.

## v0.4.7 — Nested iframe players

- [x] Forward the active player frame upward so wrapper pages collapse around a nested video.
- [x] Fill the room video area with the player iframe instead of showing site headers and episode sidebars.
- [x] Send cinema and site-volume commands to every frame, not only the selected video.

## v0.5.0 — Persistent rooms and reliable chat

- [x] Save the room URL and playback state in Firebase, and restore empty rooms paused at the saved position.
- [x] Keep the two person room limit when a room is reopened or joined again.
- [x] Replace the REST/event-stream relay with the Firebase Android SDK and short-lived playback signals.
- [x] Add a local chat outbox with sending, sent, delivered and retry states.
- [x] Retain bounded chat history, migrate existing room messages, and track partner presence with disconnect cleanup.
- [x] Require Firebase Anonymous Authentication and document membership rules for public builds.

## v0.5.1 — Room connection recovery

- [x] Read Firebase connection status and server clock through SDK listeners when opening rooms.
- [x] Migrate legacy chats without requiring a custom Firebase database index.
- [x] Explain access errors, missing/full rooms and timeouts without blaming every failure on internet connectivity.
- [x] Add an opt-in Android SDK test for live room creation, reopening and chat delivery.

## v0.5.5 — More space for chat

- [x] Move room information and playback controls into the 16:9 portrait video.
- [x] Give the chat panel all remaining portrait space below the picture.
- [x] Hide overlays after three idle seconds, and keep them visible during held touches and timeline scrubbing.
- [x] Add a draggable portrait timeline with one shared seek on release.
- [x] Remove the room back arrow and confirm before Android Back leaves the room.
- [x] Preserve fullscreen chat, video attachment and playback state through rotation.

## v0.6.0 — Room experience

- [x] Clear device/relay/partner connection states, manual Sync now and action hints.
- [x] Seen receipts, expiring typing, quoted replies and durable reactions.
- [x] New-message navigation, expandable composer and 2,000 character limit.
- [x] Shared queue and saved landscape chat width.
- [x] Background room service, chat notifications and PiP with shared playback actions.
- [x] Verified updates with release notes, cancel/retry and Stable/Preview channels.
- [x] Complete CI, Android lifecycle checks and Preview review.

## v0.7.0 — Movie night (Preview)

See [the Movie night guide](MOVIE_NIGHT.md) for the selected scope and two-phone checks.

- Player: disconnect pause, quality, double tap, scrub and finish times, ambient light, adaptive buffering, low data and renderer recovery.
- Together: live emoji, hearts, timed breaks, memories, local movie reminders, a paired room and invitations.
- Chat: stickers and direct GIF links, edits, swipe reply, notification replies and landscape opacity.
- Links: Android share, favourites, browser history, Continue watching, up next and random queue picks.

## v1.0.0 — Stable launch

- Promote the reviewed Movie night and push feature set; no new live-reaction behaviour.
- FCM recent-room chat and paired invitations, durable retry and shared notification deduplication.
- Paused cold-notification entry and preserved Stable identity/signing for in-place updates.
- Signed per-ABI APKs, versioned launch notes and emulator first-launch/upgrade checks.

## Future

- [ ] Voice chat (WebRTC audio)
- [ ] Manual countdown-sync UI for sites that block injection
- [ ] Playback rate control
- [ ] Automated room retention after long inactivity

## Further hardening (not included in v1.0.0)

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
