package com.liton.cinesync.sync

/**
 * The in-page agent's view of the player. Reported upward by sync-agent.js.
 */
data class PlayerState(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val paused: Boolean = true,
    val rate: Float = 1.0f,
    val stalled: Boolean = false,
    val hooked: Boolean = false,
    val hookCount: Int = 0,
    val ended: Boolean = false,
    val qualityOptions: List<Int> = emptyList(),
    val quality: Int? = null,
    val bufferedMs: Long? = null,
    val ambientRgb: Int? = null,
    val title: String? = null,
)

/**
 * Commands issued downward into the WebView.
 */
sealed interface PlayerCommand {
    /** Play without changing the current position. */
    data object Play : PlayerCommand

    /** Pause without seeking to a possibly stale reported position. */
    data object Pause : PlayerCommand

    /** Start playback at an authoritative synchronized position. */
    data class PlayAt(val positionMs: Long) : PlayerCommand
    data class PauseAt(val positionMs: Long) : PlayerCommand
    data class SeekTo(val positionMs: Long, val resumePlaying: Boolean) : PlayerCommand
    data class SetRate(val rate: Float) : PlayerCommand
    data class SetCinemaMode(val enabled: Boolean) : PlayerCommand
    data class SetQuality(val height: Int?) : PlayerCommand
    data object GetState : PlayerCommand
}

/**
 * Abstraction over the WebView so SyncEngine can be unit-tested with a fake.
 */
interface PlayerHost {
    /** Fire-and-forget command into the page. */
    fun send(command: PlayerCommand)

    /** Loads a URL in the app browser. */
    fun load(url: String)
}
