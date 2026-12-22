package com.liton.cinesync.sync

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The wire protocol. See docs/SYNC_PROTOCOL.md.
 *
 * Every message carries a room timestamp rather than a device timestamp, so that
 * receivers can convert into their own clock using the measured offset.
 */
const val PROTOCOL_VERSION = 1

object SyncConstants {
    /** Two conflicting controls closer than this: room creator wins. */
    const val CONFLICT_WINDOW_MS = 250L

    /** Drift below this is imperceptible; do nothing. */
    const val DRIFT_TOLERANCE_MS = 500L

    /** Drift above this is too large for a rate nudge; hard seek. */
    const val DRIFT_SEEK_THRESHOLD_MS = 1500L

    /** Playback rate used while catching up. */
    const val NUDGE_RATE_FAST = 1.03
    const val NUDGE_RATE_SLOW = 0.97

    /** Give up nudging and hard-seek after this long. */
    const val NUDGE_MAX_DURATION_MS = 10_000L

    /** Heartbeat interval while playing. */
    const val HEARTBEAT_INTERVAL_MS = 2_000L

    /** Partner considered away after this long without a heartbeat. */
    const val PRESENCE_TIMEOUT_MS = 6_000L

    /** Auto-play the next queued video after this countdown once a movie ends. */
    const val AUTO_NEXT_SECONDS = 10

    /** How often to re-measure the clock offset. */
    const val CLOCK_RESYNC_INTERVAL_MS = 30_000L

    /** How often the room's shared link and playback position are saved. */
    const val STATE_SAVE_INTERVAL_MS = 5_000L

    /** If no agent hook arrives in this window, offer manual mode. */
    const val AGENT_DETECT_TIMEOUT_MS = 8_000L

    /** Room code alphabet — no 0/O, 1/I/L ambiguity. */
    const val CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    const val CODE_LENGTH = 6
}

@Serializable
enum class MessageType {
    // Playback intent
    @SerialName("PLAY") PLAY,
    @SerialName("PAUSE") PAUSE,
    @SerialName("SEEK") SEEK,
    @SerialName("RATE") RATE,
    @SerialName("URL") URL,

    // Reactive state
    @SerialName("HEARTBEAT") HEARTBEAT,
    @SerialName("BUFFERING") BUFFERING,
    @SerialName("STATE_REQ") STATE_REQ,
    @SerialName("STATE") STATE,
    @SerialName("AGENT_READY") AGENT_READY,
    @SerialName("AGENT_MISSING") AGENT_MISSING,

    // Session
    @SerialName("HELLO") HELLO,
    @SerialName("BYE") BYE,
    @SerialName("CHAT") CHAT,
    @SerialName("TYPING") TYPING,
    @SerialName("CLOCK_REQ") CLOCK_REQ,
    @SerialName("CLOCK_REP") CLOCK_REP,

    // Manual-sync fallback
    @SerialName("SYNC_SUGGEST") SYNC_SUGGEST,
    @SerialName("FOLLOW") FOLLOW,

    @SerialName("LIVE_REACTION") LIVE_REACTION,
    @SerialName("UP_NEXT") UP_NEXT,
    @SerialName("CANCEL_NEXT") CANCEL_NEXT,
    @SerialName("PRESENCE") PRESENCE,
    @SerialName("BREAK") BREAK,
}

@Serializable
data class SyncMessage(
    val v: Int = PROTOCOL_VERSION,
    val id: String,
    val from: String,
    val type: MessageType,
    val roomTs: Long,
    val payload: Payload = Payload(),
) {
    companion object {
        private var counter = 0L
        fun newId(prefix: String): String {
            counter += 1
            return "${prefix}_${System.nanoTime().toString(36)}_$counter"
        }
    }
}

/** A single flat payload type keeps the protocol trivially extensible. */
@Serializable
data class Payload(
    val pos: Long? = null,          // milliseconds
    val rate: Float? = null,
    val playing: Boolean? = null,
    val stalled: Boolean? = null,
    val url: String? = null,
    val text: String? = null,
    val t0: Long? = null,
    val t1: Long? = null,
    val t2: Long? = null,
    val name: String? = null,
    val role: String? = null,       // "host" | "guest"
    val hooks: Int? = null,
    val duration: Long? = null,
    val reason: String? = null,
    val active: Boolean? = null,
    val replyTo: String? = null,
    val replyText: String? = null,
    val replyName: String? = null,
    val emoji: String? = null,
    val targetId: String? = null,
    val editedAt: Long? = null,
    val sticker: String? = null,
    val gif: String? = null,
    val breakSeconds: Int? = null,
    val bufferMs: Long? = null,
    val watchVersion: Int? = null,
)
