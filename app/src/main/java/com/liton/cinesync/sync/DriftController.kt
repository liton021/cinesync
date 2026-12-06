package com.liton.cinesync.sync

import kotlin.math.abs

/**
 * Decides how (or whether) to correct drift between the local player and the
 * position implied by the partner's last known state.
 *
 * Pure functions only — this is unit-tested without a WebView.
 * See docs/SYNC_PROTOCOL.md §5.
 */
sealed interface Correction {
    /** Drift is imperceptible: leave the player alone. */
    data object None : Correction

    /** Gently change playback rate until caught up. rate is 0.97f or 1.03f. */
    data class Nudge(val rate: Double) : Correction

    /** Jump. Used when drift is too large for a nudge, or when paused. */
    data class Seek(val targetMs: Long) : Correction
}

class DriftController {

    private var nudgeStartedAtMs: Long = -1L
    private var lastCorrection: Correction = Correction.None

    /**
     * @param actualMs   where the local player actually is
     * @param expectedMs where it should be
     * @param playing    is the local player currently playing?
     * @param nowMs      monotonic local time, for nudge duration tracking
     */
    fun evaluate(
        actualMs: Long,
        expectedMs: Long,
        playing: Boolean,
        nowMs: Long,
    ): Correction {
        val drift = actualMs - expectedMs
        val magnitude = abs(drift)

        // Not playing: a rate nudge does nothing. Align by seeking.
        if (!playing) {
            nudgeStartedAtMs = -1L
            return if (magnitude >= SyncConstants.DRIFT_TOLERANCE_MS) {
                Correction.Seek(expectedMs).also { lastCorrection = it }
            } else {
                Correction.None.also { lastCorrection = it }
            }
        }

        if (magnitude < SyncConstants.DRIFT_TOLERANCE_MS) {
            nudgeStartedAtMs = -1L
            return Correction.None.also { lastCorrection = it }
        }

        if (magnitude >= SyncConstants.DRIFT_SEEK_THRESHOLD_MS) {
            nudgeStartedAtMs = -1L
            return Correction.Seek(expectedMs).also { lastCorrection = it }
        }

        // Nudge zone. Guard against nudging forever.
        if (nudgeStartedAtMs < 0L) nudgeStartedAtMs = nowMs
        if (nowMs - nudgeStartedAtMs > SyncConstants.NUDGE_MAX_DURATION_MS) {
            nudgeStartedAtMs = -1L
            return Correction.Seek(expectedMs).also { lastCorrection = it }
        }

        val rate = if (drift > 0) {
            // We are ahead: slow down.
            SyncConstants.NUDGE_RATE_SLOW
        } else {
            // We are behind: speed up.
            SyncConstants.NUDGE_RATE_FAST
        }
        return Correction.Nudge(rate).also { lastCorrection = it }
    }

    fun reset() {
        nudgeStartedAtMs = -1L
        lastCorrection = Correction.None
    }

    fun last(): Correction = lastCorrection
}
