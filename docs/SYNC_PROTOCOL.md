# Sync Protocol — Cinesync

Design goals, in order:
1. **Invisible when working.** No visible jitter, no audio pops, no scrubs.
2. **Correct after a hiccup.** Reconnect → back in sync within 2 s.
3. **Cheap.** A few dozen bytes per second, not a stream.

## 1. Clock model

Every message carries a *room timestamp* rather than a device timestamp.
Room time is the host's monotonic clock. Each guest maintains an `offset` to it.

```
roomTime = localElapsedRealtime + offset
```

`offset` is measured, not assumed. Wall-clock time is never used — device clocks
disagree and can jump.

### 1.1 Clock sync handshake

```
A → B : CLOCK_REQ  { id, t0 = A.roomNow() }
B      : t1 = B.localNow(); t2 = B.localNow()
B → A : CLOCK_REP  { id, t1, t2 }
A      : t3 = A.localNow()
         rtt    = (t3 - t0) - (t2 - t1)
         offset = ((t1 - t0) + (t2 - t3)) / 2
```

- Send 5 samples 100 ms apart, keep the median offset from the lowest-RTT half.
- Reject samples with `rtt > 3 × medianRTT` or `rtt < 0`.
- Re-sync every 30 s and immediately after reconnect.

Result is typically accurate to ±30 ms on Firebase, ±10 ms on WebRTC.

## 2. Message envelope

```jsonc
{
  "v": 1,                  // protocol version
  "id": "m_8f3a1c",        // client-generated, for dedupe
  "from": "A",             // participant id
  "type": "PLAY",          // see below
  "roomTs": 128455,        // sender's room time at emit, ms
  "payload": { }           // type-specific
}
```

Rules:
- Unknown `type` → ignore silently (forward compatibility).
- Unknown fields → preserve-and-ignore.
- Duplicate `id` → ignore.
- `v` mismatch → if `v > 1`, warn user "app versions differ".

## 3. Message types

### 3.1 Playback intent

| Type | Payload | Meaning |
|---|---|---|
| `PLAY` | `{ "pos": 12345, "rate": 1.0 }` | playing from `pos` at room time `roomTs` |
| `PAUSE` | `{ "pos": 23456 }` | paused at `pos` |
| `SEEK` | `{ "pos": 900000, "playing": true }` | jump to `pos`; resume if `playing` |
| `RATE` | `{ "rate": 1.5, "pos": 40000 }` | playback speed changed |
| `URL` | `{ "url": "https://…" }` | load this page on both devices; sets the room's current link |

`pos` is **milliseconds**. Always.

### 3.2 Reactive state

| Type | Payload | Meaning |
|---|---|---|
| `HEARTBEAT` | `{ "pos": 120000, "playing": true, "rate": 1.0 }` | every 2 s while playing |
| `BUFFERING` | `{ "stalled": true }` | partner is stalling |
| `STATE_REQ` | `{}` | "send me your state" |
| `STATE` | `{ "pos": …, "playing": …, "rate": …, "stalled": …, "url": … }` | full state reply; `url` is the link the replier is showing |
| `AGENT_READY` | `{ "hooks": 1, "duration": 5400 }` | player detected on this device |
| `AGENT_MISSING` | `{ "reason": "no_video" }` | could not find/hook a player |

### 3.3 Session

| Type | Payload | Meaning |
|---|---|---|
| `HELLO` | `{ "name": "…", "v": 1, "role": "host\|guest" }` | join greeting |
| `BYE` | `{}` | leaving |
| `CHAT` | `{ "text": "…" }` | text message, 500 char cap |
| `CLOCK_REQ` | `{ "t0": … }` | see above |
| `CLOCK_REP` | `{ "t1": …, "t2": … }` | see above |

## 4. Authority

- Exactly one **host** per room (the creator). Host is authoritative for playback.
- `PLAY` / `PAUSE` / `SEEK` / `RATE` are accepted **from either side** — either
  person can pause; that's the point. But when two arrive within 250 ms, the
  host's wins.
- `URL` from a guest: applied, and the host acknowledges with its own `URL`
  message so both converge on the same value. Re-sending the link already
  showing must not reload the page.
- `STATE` carries the room's current `url`. A phone that joins after the link
  was picked receives it here, not from a replayed message history.
- `STATE` from the host is ground truth for resync.

## 5. Drift correction

Applied by a guest (or by host-on-guest-heartbeat) when the local player differs
from the expected position.

Expected position at local time `now`:

```
expected = lastKnownPos
         + (playing ? (roomNow() - lastKnownRoomTs) * rate : 0)
```

Drift = `actual - expected`. Both phones project a playing media sample forward
to the comparison or heartbeat time by at most one heartbeat interval. This
keeps staggered WebView ticks from looking like a difference in playback.

| Drift | Action | Rationale |
|---|---|---|
| `< 500 ms` | nothing | imperceptible |
| `500 ms – 1.5 s` | set `playbackRate` to `1.03` (behind) or `0.97` (ahead) | smooth catch-up, no visible jump |
| `> 1.5 s` | set `currentTime = expected/1000`, restore rate | jump is less bad than 2 s of drift |

Nudge details:
- Never nudge while paused; seek instead.
- Nudge cap: 10 s of nudging, then hard seek regardless.
- Restore the user's chosen rate (not 1.0) when caught up.
- Do not nudge if the site is ad-playing (duration < 60 s and position < 60 s).

## 6. Buffering contract

- While playing, heartbeats report `stalled` when the media runs out of data.
  Paused media and active seeks do not signal a stall.
- The first stalled report suspends drift correction. A second consecutive
  stalled report within the presence timeout lets the other player wait locally.
- While waiting, suppress heartbeats to avoid echoing a pause. Resume locally
  at the recovered partner's reported position, adjusted for network delay.
  A new playback control takes priority. Leaving or losing the partner ends
  the wait.
- The window size, chat visibility and stream quality stay local to each phone.
- If a playing page pauses on its own, that phone withholds its playback
  samples until it resumes or a room control arrives. A paused heartbeat from
  the other phone cannot reverse a Play command while it is in transit.

## 7. Reconnect

1. Transport reports disconnect → UI "reconnecting".
2. Attempt rejoin with the same code, exponential backoff 0.5 s → 8 s.
3. On reconnect: `STATE_REQ`, then apply `STATE` as an absolute seek.
4. If `STATE_REQ` unanswered for 10 s → offer "start over" (both reload URL).

## 8. Manual mode (fallback)

When the agent cannot hook a player (`AGENT_MISSING` on either side, or no
`AGENT_READY` within 8 s):

- Both UIs switch to Manual Sync.
- Controls become: `Start together` (3-2-1 countdown driven by room time),
  `Sync me` (send my position to partner as a suggestion), `Follow partner`.
- `SYNC_SUGGEST { pos }` and `FOLLOW { pos }` are added to the protocol.
- All other playback messages stop; only `SYNC_SUGGEST`/`FOLLOW`/`BUFFERING`/
  `CHAT` are used.

Manual mode always works, because it assumes nothing about the page.

## 9. Size and rate budget

- Largest message: `URL` with a long link, < 2 KB.
- Steady state while playing: `HEARTBEAT` every 2 s ≈ 150 bytes → ~75 B/s.
- Clock sync: burst of 10 messages every 30 s.
- Firebase free tier (10 GB/month download) is absurdly sufficient.

## 10. Versioning

- Protocol `v` in every envelope.
- Additive changes only within a major version.
- Breaking changes bump `v`; clients on a different major version refuse to pair
  and tell the user to update. Better than subtle desync.
