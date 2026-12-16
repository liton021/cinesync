# Architecture — Cinesync

## 1. Shape of the system

```
   ┌───────────────────────┐                    ┌───────────────────────┐
   │      Phone A          │                    │      Phone B          │
   │                       │                    │                       │
   │  ┌─────────────────┐  │                    │  ┌─────────────────┐  │
   │  │ Compose UI      │  │                    │  │ Compose UI      │  │
   │  └────────┬────────┘  │                    │  └────────┬────────┘  │
   │           │           │                    │           │           │
   │  ┌────────▼────────┐  │                    │  ┌────────▼────────┐  │
   │  │ SyncEngine      │  │                    │  │ SyncEngine      │  │
   │  │ (Kotlin)        │  │                    │  │ (Kotlin)        │  │
   │  └───┬─────────┬───┘  │                    │  └───┬─────────┬───┘  │
   │      │         │      │                    │      │         │      │
   │  ┌───▼──────┐ ┌▼────┐ │                    │  ┌───▼──────┐ ┌▼────┐ │
   │  │Transport │ │Web  │ │                    │  │Transport │ │Web  │ │
   │  │(Firebase)│ │Host │ │                    │  │(Firebase)│ │Host │ │
   │  └───┬──────┘ └──┬──┘ │                    │  └───┬──────┘ └──┬──┘ │
   └──────┼───────────┼────┘                    └──────┼───────────┼────┘
          │           │                                │           │
          │      ┌────▼─────────┐                ┌─────▼──────┐    │
          │      │ sync-agent.js│                │sync-agent  │    │
          │      │ (in WebView) │                │(in WebView)│    │
          │      └────┬─────────┘                └─────┬──────┘    │
          │           │ <video>                        │ <video>   │
          │           │                               │           │
          └───────────┼───────────────────────────────┼───────────┘
                      │                               │
                ┌─────▼───────────────────────────────▼─────┐
                │      Realtime sync channel (Firebase)     │
                │      or WebRTC data channel (v1.5)        │
                └───────────────────────────────────────────┘
```

The video itself never passes through any server. Only tiny control messages
(JSON, tens of bytes) travel between the phones. Pages load directly from their
source on each device.

## 2. Components

### 2.1 Web layer (`web/`)

**`PlayerWebView.kt`** — a `WebView` configured for media:
- `javaScriptEnabled = true`, `domStorageEnabled = true`
- `mediaPlaybackRequiresUserGesture = false`
- `mixedContentMode = MIXED_CONTENT_COMPATIBILITY_MODE`
- cookie manager with third-party cookies allowed
- a `WebViewClient` that counts failed loads and detects frames
- a `WebChromeClient` that reports console messages (used for agent diagnostics)

**`JsBridge.kt`** — the `@JavascriptInterface` surface exposed to the page. Kept
deliberately tiny and validated, because it is reachable by third-party JS:

```kotlin
@JavascriptInterface fun onAgentEvent(json: String)
@JavascriptInterface fun log(level: String, message: String)
```

Everything arriving here is treated as untrusted input: parsed defensively,
length-capped, and never used to build SQL, file paths, or shell commands.

**`AgentInjector.kt`** — injects `sync-agent.js`:
- on `onPageStarted` (early, so it wins races)
- on `onPageFinished` (covers SPA navigation)
- inside `onPageCommitVisible`
- into sub-frames that permit it

**`assets/sync-agent.js`** — the in-page agent. Responsibilities:
1. Find media elements, including those created later by the site's own JS.
2. Probe for a "real" playing element (duration > 0, not muted-ad-sized).
3. Attach listeners; wrap `play()`/`pause()` if possible.
4. Report state upward via `JsBridge.onAgentEvent`.
5. Accept commands downward via `window.__cinesync.applyCommand(...)`.
6. Remain invisible to the site: no globals on `window`, guard with a symbol,
   swallow its own exceptions.

This is the same category of technique as browser extensions that control media
elements. It is not DRM circumvention and will not work on encrypted media.

### 2.2 Sync layer (`sync/`)

**`SyncEngine.kt`** — the brain. Single source of truth for playback intent.
- Holds `RoomState` (host/guest, current URL, desired playing state, anchor time).
- Converts user actions on the WebView into outbound messages.
- Converts inbound messages into WebView commands.
- Runs the drift correction loop.

**Why "anchor time" rather than "current time"** — sending `currentTime` every
tick produces a feedback loop of seeks. Instead, a command carries
`(state, positionMs, sentAtLocalMs)`. The receiver converts to its own clock using
the measured offset and applies. Between commands, nothing is sent.

**`ClockSync.kt`** — NTP-style offset estimation over the room channel:

```
t0 = now()                // A: request sent
     → B receives at t1
     ← B replies at t2
t3 = now()                // A: reply received
rtt       = (t3 - t0) - (t2 - t1)
offsetAB  = ((t1 - t0) + (t2 - t3)) / 2
```

Median of the last 7 samples, outliers discarded. Both directions measured.
Re-run every 30 s and after any reconnect.

**`DriftController.kt`** — policy, pure functions where possible so it can be
unit-tested without a WebView:

```kotlin
sealed interface Correction {
    data object None : Correction
    data class Nudge(val rate: Float) : Correction      // 0.97 … 1.03
    data class Seek(val targetMs: Long) : Correction
}

fun chooseCorrection(driftMs: Long, tolerance: DriftTolerance): Correction
```

Thresholds live in `DriftTolerance` and are tunable:
- `|drift| < 500 ms` → `None`
- `500 ms ≤ |drift| < 1500 ms` → `Nudge`
- `|drift| ≥ 1500 ms` → `Seek`

**`RoomRepository.kt`** — one abstraction over the transport, so Firebase can be
swapped for WebRTC without touching the engine:

```kotlin
interface RoomTransport {
    fun createRoom(): Flow<RoomEvent>
    fun joinRoom(code: String): Flow<RoomEvent>
    suspend fun send(msg: SyncMessage)
    val events: Flow<RoomEvent>
}
```

### 2.3 Transport (`sync/transport/`)

**`FirebaseRoomTransport.kt`** (default for v1)
- Realtime Database, path `/rooms/{code}`.
- Presence via `onDisconnect()` — the platform's built-in liveness primitive.
- Messages appended to `/rooms/{code}/messages` with a push key; clients read
  the tail. Heartbeat every 2 s carries current position so a late joiner can
  resync instantly.
- Latency 100–300 ms typical. Good enough for playback sync.

**`WebRtcRoomTransport.kt`** (v1.5, optional)
- Data channel over the same Firebase room used only for signalling.
- Latency 20–60 ms; matters for tight sync and for v2 voice.
- More states to handle (ICE, renegotiation). Not worth it for v1.

### 2.4 Data layer (`data/`)

- `SettingsStore` (DataStore): display name, last used URL, drift tolerance,
  fallback preference.
- `RoomHistory` (Room DB): codes of recent rooms, last URL — nothing sensitive.
- No content, no URLs of watched media beyond the last one, no analytics.

## 3. Sequence: pressing play

```
User A taps play
  │
  ├─ WebView evaluates __cinesync.getState() ──► agent returns {t: 12345, paused:false}
  │
  ├─ SyncEngine builds Message.Play(positionMs=12345, sentAt=A.now)
  │
  ├─ ClockSync converts to "room time": 12345 + offsetA
  │
  ├─ Transport.send
  │
  ▼                                   Firebase
                                          │
                                        Transport
                                          │
  User B receives Message.Play           │
  │                                      │
  ├─ Converts room time back to B's clock
  ├─ DriftController: seek because B was paused (drift > 1.5 s)
  ├─ WebView evaluates __cinesync.playAt(12345 + latencyComp)
  │
  └─ Agent calls video.currentTime = t; video.play();
```

## 4. Sequence: buffering

Each phone keeps the room WebView mounted and gives it a fixed 16∶9 page
viewport for the movie. The surrounding Android view scales and centers the
picture on rotation. This keeps responsive pages from collapsing the player
as the room returns to portrait. The browser uses the actual window size.

Android WebView's default User-Agent advertises `wv` and `Version/4.0`, which
some mobile video sites reject. The WebView keeps the installed Chromium
version and device details but presents the standard Chrome mobile identity.

The page agent keeps scanning after `beforeunload`: a blocked app-scheme
navigation can fire that event while the page stays loaded, with the actual
`<video>` created afterwards. On real navigation the interval disappears with
the context. Cinema availability and the missing-player warning are combined
across frames so an empty wrapper frame cannot report the video missing while
the player frame is already hooked.

When the video lives in a nested iframe, the player frame posts its active
state to its parent. Each wrapper matches the message source to its own iframe
element, fixes that iframe over the viewport and propagates the active state
upward, hiding wrapper headers, sidebars and server pickers. Turning cinema
mode off or losing the child frame restores the wrapper page. Room-wide
cinema and audible settings are broadcast to every frame.

If the page interrupts a recent Play or rotation, the agent can retry playback
on the same media element up to three times within 3.5 seconds. A pause
command, page interaction, visibility change or change of source cancels
recovery. Retries are local and preserve the playback position.

The agent can lower the bitrate ceiling on compatible adaptive players when
the local buffer runs low. The site's automatic selection can use the full
range again after recovery. Quality choices stay local.

A short wait for media data can accompany a bitrate change.
The other player waits only after consecutive stalled reports and resumes on
recovery. See the [buffering contract](SYNC_PROTOCOL.md#6-buffering-contract).

## 5. Failure modes and what we do

| Failure | Detection | Behaviour |
|---|---|---|
| Agent injected but no `<video>` found | no hook event within 8 s | show "player not detected" + manual mode button |
| Injection into a cross-origin frame blocked | no hook events, frame count > 0 | prompt manual mode |
| WebView codec error | `onConsoleMessage` / `onRenderProcessGone` | banner: "this site's video can't play in-app", offer open externally |
| Partner offline | presence + heartbeat timeout 6 s | status pill "partner away", keep local playback, resync on return |
| Room code taken / expired | transport error | clear message, back to home |
| Clock offset unknown | no ClockSync samples yet | delay first authoritative command until ≥ 3 samples or 500 ms |
| Renderer crash | `onRenderProcessGone` | reload WebView, cursor preserved, resync from host |

## 6. Testing strategy

- **Unit**: `DriftController`, `ClockSync` (fake clocks), message serialisation,
  code generation. Pure Kotlin, no Android.
- **Integration (Robolectric)**: `JsBridge` input validation, agent command
  dispatch.
- **Instrumented**: real WebView loading a local HTML fixture with a `<video>`;
  assert hook events arrive and commands land.
- **Manual matrix**: a documented list of sites with a pass/partial/fail column
  (`docs/SITE_MATRIX.md`), updated as we test.

## 7. Deliberate simplifications

Called out so nobody "fixes" them by accident:

- **Host authoritative, not truly peer-to-peer conflict resolution.** Two people
  watching a movie do not need CRDTs. If both press play within 200 ms, one wins.
- **No server of our own.** Firebase handles relay, presence and liveness.
- **No media in the room channel.** Ever. It's a control channel only.
- **No URL extraction.** We never try to find the media file. That way lies
  constant breakage and DRM.
