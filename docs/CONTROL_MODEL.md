# Control Model — Cinesync

This document exists because it was genuinely ambiguous, and getting it wrong
would ruin the product.

## The decision

**Both partners have identical, full control.** There is no viewer mode, no
locked controls, no "waiting for the host" state.

| Action | Host (room creator) | Guest |
|---|---|---|
| Change URL | ✅ | ✅ |
| Play | ✅ | ✅ |
| Pause | ✅ | ✅ |
| Seek | ✅ | ✅ |
| Change playback rate | ✅ | ✅ |
| Send chat | ✅ | ✅ |
| Start voice (v2) | ✅ | ✅ |

## Why not host-only control

Host-only is what screen-sharing tools do. It makes one person the operator and
the other a passive recipient. For two people watching a film together late at
night, "can you pause it?" turning into "please pause it" is exactly the wrong
feeling. The whole point is that it should feel like you're in the same room, and
in the same room either of you can grab the remote.

## The only rule: collision tie-break

Two people can press pause within a few milliseconds of each other. If both
devices then broadcast their own intent, they can ping-pong: you pause → she
receives it and pauses → she broadcasts her pause → you receive it → redundant
but harmless. That's fine. The problem case is *conflicting* actions, e.g. you
press play while she presses pause.

**Rule:** if two conflicting control messages arrive within a 250 ms window, the
**room creator's** message wins. Both devices converge on that state. No visible
indication is shown — the user just sees a consistent result.

```kotlin
// SyncEngine.kt
private fun resolveConflict(incoming: SyncMessage): Boolean {
    val delta = abs(incoming.roomTs - lastLocalControlTs)
    if (delta > CONFLICT_WINDOW_MS) return true          // not a conflict
    return if (isHost) false else true                   // host wins
}
```

250 ms was chosen because it is below human perception of "who moved first" while
being long enough to catch genuine double-taps. It is a constant in
`SyncConstants`, not a magic number sprinkled around.

## Sequences that must not feel wrong

**Both press play at once.** One `PLAY` is applied twice. Idempotent — setting a
position already at that position is a no-op. No visible glitch.

**You pause, she seeks 3 s later.** Both are honoured in order. Her seek wins
because it came last. Correct.

**You seek while she is buffering.** Your seek is applied locally and sent. She
receives it, applies it when her buffer recovers, and reports her new position.
Nobody watches ahead.

**She changes the URL while you are watching.** Both devices navigate. There's a
3-second confirm-to-replace countdown on the receiving side to avoid an
accidental link destroying a session:
`URL` → receiver shows "partner wants to open a new link — opening in 3… 2… 1".

## What the UI must never do

- Never disable the play/pause button based on role.
- Never label one partner "host" in the interface.
- Never show a "request control" affordance. There is nothing to request.
- Never block a seek because the other device is busy.

The host/guest distinction exists **only** in the conflict-resolution code path
and in the presence logic. It is an implementation detail, not a product concept.

## Manual-sync mode

When a site blocks injection, both participants still get identical controls.
`Sync me` and `Follow partner` are available to both. Neither is privileged.
