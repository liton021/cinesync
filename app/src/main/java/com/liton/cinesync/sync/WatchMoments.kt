package com.liton.cinesync.sync

import com.liton.cinesync.sync.signaling.RoomRole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Room timers run on the engine's dispatcher, independently of the Activity and PiP. */
internal class WatchMoments(
    private val state: MutableStateFlow<SyncUiState>,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val signal: suspend (MessageType, Payload) -> Unit,
    private val playNext: (QueueItem) -> Unit,
    private val disconnected: () -> Unit,
) {
    private var nextJob: Job? = null
    private var breakJob: Job? = null
    private var offlineJob: Job? = null
    private var lastLife: Long? = null
    private var watchingTogether = false
    private var handledEnd = false
    private var nextId: String? = null
    private var lastReactionAt: Long? = null

    fun resetRoom() {
        resetMedia()
        offlineJob?.cancel(); offlineJob = null
        lastLife = null
        watchingTogether = false
        lastReactionAt = null
        state.update { it.copy(liveReactions = emptyList()) }
    }

    fun resetMedia() {
        cancelNext(false)
        handledEnd = false
        setBreak(0)
        state.update { it.copy(manualResume = false) }
    }

    fun reaction(emoji: String, id: String, mine: Boolean, heart: Boolean) {
        if (emoji !in LIVE_REACTIONS) return
        if (mine) {
            if (!state.value.onlineTogether || lastReactionAt?.let { now() - it < 300 } == true) return
            lastReactionAt = now()
            scope.launch { signal(MessageType.LIVE_REACTION, Payload(emoji = emoji, active = heart)) }
        }
        val item = LiveReaction(id, emoji, mine, heart && emoji == "❤️")
        state.update { it.copy(liveReactions = (it.liveReactions + item).takeLast(5)) }
        scope.launch {
            delay(2_300)
            state.update { it.copy(liveReactions = it.liveReactions - item) }
        }
    }

    fun setBreak(seconds: Int) {
        breakJob?.cancel()
        if (seconds !in 1..600) {
            state.update { it.copy(breakUntilMs = null) }
            return
        }
        cancelNext(false)
        val until = now() + seconds * 1000L
        state.update { it.copy(breakUntilMs = until, manualResume = true) }
        breakJob = scope.launch {
            delay(seconds * 1000L)
            state.update { it.copy(breakUntilMs = null) }
        }
    }

    fun breakRemaining() = state.value.breakUntilMs?.let { ((it - now() + 999) / 1000).coerceIn(0, 600).toInt() }

    // A site can stop reporting playback (e.g. while rotating). Only peers
    // advertising a separate keepalive can time out on silence alone.
    fun life(supported: Boolean = false) {
        if (supported || lastLife != null) lastLife = now()
        connectionChanged()
    }

    fun connectionChanged() {
        val s = state.value
        if (s.onlineTogether) {
            // A short radio hand-off can span three ticks. Give the first new
            // heartbeat a chance to arrive before interpreting silence as loss.
            if (offlineJob != null && lastLife != null) lastLife = now()
            watchingTogether = true
            offlineJob?.cancel(); offlineJob = null
        } else if (watchingTogether && offlineJob == null) {
            cancelNext(true)
            offlineJob = scope.launch {
                delay(SyncConstants.PRESENCE_TIMEOUT_MS)
                if (!state.value.onlineTogether) lost()
            }
        }
    }

    fun tick() {
        val last = lastLife ?: return
        if (watchingTogether && offlineJob == null && now() - last >= SyncConstants.PRESENCE_TIMEOUT_MS) lost()
    }

    private fun lost() {
        watchingTogether = false
        lastLife = null
        offlineJob = null
        cancelNext(true)
        disconnected()
    }

    fun onPlayer(p: PlayerState) {
        if (!p.hooked || p.durationMs <= 0) return
        if (!p.ended) {
            if (!p.paused && p.positionMs < p.durationMs - 1000) {
                handledEnd = false
                if (state.value.autoNext != null && state.value.roomRole == RoomRole.Host) cancelNext(true)
            }
            return
        }
        val s = state.value
        if (handledEnd || s.manualResume || offlineJob != null || s.roomRole != RoomRole.Host || !s.isConnected || !s.networkAvailable) return
        handledEnd = true
        val item = nextQueueItemAfter(s.queue, s.contentUrl) ?: return
        val id = SyncMessage.newId("next")
        startNext(item, id, SyncConstants.AUTO_NEXT_SECONDS, owner = true)
        scope.launch { signal(MessageType.UP_NEXT, Payload(targetId = item.id, reason = id, url = s.contentUrl)) }
    }

    fun receiveNext(payload: Payload, elapsedMs: Long) {
        val s = state.value
        if (s.roomRole != RoomRole.Guest || s.manualResume || payload.url != s.contentUrl) return
        val item = s.queue.firstOrNull { it.id == payload.targetId } ?: return
        startNext(item, payload.reason ?: return, (SyncConstants.AUTO_NEXT_SECONDS - elapsedMs / 1000).toInt().coerceIn(1, 10), false)
    }

    private fun startNext(item: QueueItem, id: String, seconds: Int, owner: Boolean) {
        cancelNext(false)
        nextId = id
        nextJob = scope.launch {
            for (left in seconds downTo 1) {
                state.update { it.copy(autoNext = AutoNextCountdown(item, left)) }
                delay(1000)
            }
            val s = state.value
            cancelNext(false)
            if (owner && s.isConnected && s.networkAvailable && !s.manualResume && item in s.queue) playNext(item)
        }
    }

    fun cancelNext(notify: Boolean, match: String? = null) {
        val id = nextId ?: return
        if (match != null && id != match) return
        nextJob?.cancel(); nextJob = null; nextId = null
        state.update { it.copy(autoNext = null) }
        if (notify) scope.launch { signal(MessageType.CANCEL_NEXT, Payload(reason = id)) }
    }
}

internal val SyncUiState.onlineTogether get() = partnerPresent && isConnected && networkAvailable
