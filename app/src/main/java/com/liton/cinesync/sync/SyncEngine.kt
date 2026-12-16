package com.liton.cinesync.sync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import com.liton.cinesync.sync.signaling.RoomEvent
import com.liton.cinesync.sync.signaling.RoomRole
import com.liton.cinesync.sync.signaling.RoomTransport
import com.liton.cinesync.sync.signaling.ConnectionStatus
import java.util.UUID
import kotlin.math.abs

/** State for the local playback and connected partner. */
data class SyncUiState(
    val roomCode: String? = null,
    val roomRole: RoomRole? = null,
    val isConnected: Boolean = false,
    val partnerPresent: Boolean = false,
    val connectionStatus: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val localPlayer: PlayerState = PlayerState(),
    val waitingForPartner: Boolean = false,
    val partnerName: String? = null,
    val chatMessages: List<ChatMessage> = emptyList(),
    val unreadChatCount: Int = 0,
    val manualMode: Boolean = false,
    val toast: String? = null,
    /**
     * The page both phones are meant to be showing. Set when either this
     * device or the partner picks a link, so the UI's "no content yet"
     * placeholder, state polling, and cinema treatment follow remote picks
     * as well as local ones.
     */
    val contentUrl: String? = null,
)

data class ChatMessage(val id: String, val text: String, val mine: Boolean, val senderName: String? = null)

/**
 * The playback coordinator. Both room participants have full control.
 * If conflicting controls arrive within 250ms of each other, the room creator
 * wins. Network/transport implementation is injected.
 *
 * Note: room signalling is deliberately abstract. A production transport needs
 * an authorized relay or a direct connectivity mechanism; this class does not
 * pretend that device-local state can synchronize across the public internet.
 */
class SyncEngine(
    private val player: PlayerHost,
    private val transport: RoomTransport,
    private val scope: CoroutineScope,
    private val participantId: String = UUID.randomUUID().toString(),
    private val displayName: String = "Movie fan",
    private val now: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {
    private val _state = MutableStateFlow(SyncUiState())
    val state: StateFlow<SyncUiState> = _state.asStateFlow()

    private var receivedHistory = false
    private val clock = ClockSync()
    private val drift = DriftController()
    private val seenIds = LinkedHashSet<String>()
    private var lastLocalControlAt: Long? = null
    private var lastRoomPositionMs = 0L
    private var lastPositionAtMs: Long? = null
    private var playerSampleAtMs: Long? = null
    private var pausedByPage = false
    private var lastPlaying = false
    private var lastRate = 1f
    private var pendingNudge = false
    private var lastPeerReportAtMs: Long? = null
    private var partnerStallAtMs: Long? = null
    private var heartbeatJob: Job? = null
    private var clockJob: Job? = null
    private var eventJob: Job? = null
    private var driftJob: Job? = null
    private var messageJob: Job? = null

    fun setPlayerState(playerState: PlayerState) {
        // A temporary local hold keeps the room's playing intent. Pressing
        // Pause during the hold must cancel the eventual automatic resume.
        val state = _state.value
        val holding = state.waitingForPartner && playerState.hooked
        val time = now()
        playerSampleAtMs = time
        if (state.roomRole == RoomRole.Guest && state.localPlayer.stalled && !playerState.stalled && !playerState.paused) {
            // The host may have waited for us. Extrapolating the last position
            // from before the stall would skip the scene we just buffered.
            lastPositionAtMs = null
        }
        // A site interruption is local even if it lasts several heartbeats.
        // recordControl has already set paused for an actual room pause.
        if (!playerState.paused || !playerState.hooked || holding) {
            pausedByPage = false
        } else if (!state.localPlayer.paused) {
            pausedByPage = true
        }
        _state.value = state.copy(
            localPlayer = if (holding) playerState.copy(paused = false) else playerState,
            waitingForPartner = holding,
            manualMode = state.manualMode && !playerState.hooked,
        )
    }

    // Agent ticks on the two phones rarely land at the same instant. Compare
    // both positions at the same time to avoid correcting a sampling delay.
    private fun sampledPosition(player: PlayerState, time: Long): Long {
        val at = playerSampleAtMs ?: return player.positionMs
        if (player.paused || player.stalled) return player.positionMs
        val elapsed = (time - at).coerceIn(0L, SyncConstants.HEARTBEAT_INTERVAL_MS)
        val end = player.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
        return (player.positionMs + (elapsed * player.rate).toLong()).coerceIn(0L, end)
    }

    suspend fun createRoom(code: String): Result<Unit> {
        val result = transport.openAsHost(code)
        if (result.isSuccess) startRoom(code, RoomRole.Host)
        return result
    }

    suspend fun joinRoom(code: String, hostAddress: String = ""): Result<Unit> {
        val result = transport.joinAsGuest(code, hostAddress)
        if (result.isSuccess) startRoom(code, RoomRole.Guest)
        return result
    }

    private fun startRoom(code: String, role: RoomRole) {
        // A fresh room starts with no shared page: anything loaded in a
        // previous room was left behind when that room was left.
        resetPlayback()
        receivedHistory = false
        seenIds.clear()
        _state.value = SyncUiState(
            roomCode = code,
            roomRole = role,
            isConnected = true,
            connectionStatus = ConnectionStatus.CONNECTED,
        )
        eventJob?.cancel()
        eventJob = scope.launch {
            transport.events().collect { event -> handleEvent(event) }
        }
        scope.launch {
            send(MessageType.HELLO, Payload(name = displayName, role = if (role == RoomRole.Host) "host" else "guest"))
        }
        startHeartbeat()
        // Room time is the host's uptime. Only the guest converts clocks and
        // follows the host's periodic positions. Either phone can send controls.
        if (role == RoomRole.Guest) {
            startDriftLoop()
            beginClockSampling()
        }
    }

    fun loadUrl(url: String) {
        val cleaned = url.trim().take(4096)
        if (!cleaned.startsWith("http://", true) && !cleaned.startsWith("https://", true)) {
            _state.value = _state.value.copy(toast = "Please enter a valid web link")
            return
        }
        applyContentUrl(cleaned, fromPartner = false)
        scope.launch { send(MessageType.URL, Payload(url = cleaned)) }
    }

    /**
     * Records the room's shared page and puts the local player on it.
     * Used for a locally picked link as well as one received from the
     * partner or a late-join state reply, so [SyncUiState.contentUrl]
     * always reflects what both phones should be showing.
     */
    private fun applyContentUrl(url: String, fromPartner: Boolean) {
        // A repeated link must not restart a video already playing.
        if (_state.value.contentUrl == url) return
        resetPlayback()
        _state.value = _state.value.copy(
            contentUrl = url,
            localPlayer = PlayerState(),
            toast = if (fromPartner) "Partner opened a new link" else _state.value.toast,
        )
        player.load(url)
    }

    private fun resetPlayback() {
        lastPeerReportAtMs = null
        clearPartnerWait()
        lastLocalControlAt = null
        lastPositionAtMs = null
        playerSampleAtMs = null
        pausedByPage = false
        lastPlaying = false
        lastRate = 1f
        pendingNudge = false
        drift.reset()
    }

    // Wait for an actual media position before broadcasting a control.
    private fun playerForControl(): PlayerState? {
        val current = _state.value.localPlayer
        if (current.hooked) return current
        player.send(PlayerCommand.GetState)
        return null
    }

    fun togglePlayback() {
        val current = playerForControl() ?: return
        if (current.paused) onLocalPlay(current.positionMs) else onLocalPause(current.positionMs)
    }

    fun seekBy(deltaMs: Long) {
        val current = playerForControl() ?: return
        val end = current.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE
        onLocalSeek((current.positionMs + deltaMs).coerceIn(0L, end), !current.paused)
    }

    /** Commit a scrub against the current media state, even if playback changed during the drag. */
    fun seekTo(positionMs: Long) {
        val current = playerForControl() ?: return
        if (current.durationMs <= 0L) return
        onLocalSeek(positionMs.coerceIn(0L, current.durationMs), !current.paused)
    }

    // A second tap or a heartbeat can arrive before the WebView reports the
    // first command. Use the requested position and pause state immediately.
    private fun recordControl(positionMs: Long, playing: Boolean, local: Boolean) {
        clearPartnerWait()
        val time = now()
        pausedByPage = false
        playerSampleAtMs = time
        if (local) lastLocalControlAt = time
        lastRoomPositionMs = positionMs
        lastPositionAtMs = time
        lastPlaying = playing
        _state.value = _state.value.copy(
            localPlayer = _state.value.localPlayer.copy(positionMs = positionMs, paused = !playing)
        )
    }

    fun onLocalPlay(positionMs: Long) {
        recordControl(positionMs, playing = true, local = true)
        player.send(PlayerCommand.Play)
        scope.launch { send(MessageType.PLAY, Payload(pos = positionMs, rate = _state.value.localPlayer.rate)) }
    }

    fun onLocalPause(positionMs: Long) {
        recordControl(positionMs, playing = false, local = true)
        player.send(PlayerCommand.Pause)
        scope.launch { send(MessageType.PAUSE, Payload(pos = positionMs)) }
    }

    fun onLocalSeek(positionMs: Long, resume: Boolean) {
        recordControl(positionMs, resume, local = true)
        player.send(PlayerCommand.SeekTo(positionMs, resume))
        scope.launch { send(MessageType.SEEK, Payload(pos = positionMs, playing = resume)) }
    }

    fun onLocalRate(rate: Float, positionMs: Long) {
        val safeRate = rate.coerceIn(0.25f, 3f)
        lastRate = safeRate
        player.send(PlayerCommand.SetRate(safeRate))
        scope.launch { send(MessageType.RATE, Payload(pos = positionMs, rate = safeRate)) }
    }

    fun sendChat(text: String) {
        val safe = text.trim().take(500)
        if (safe.isEmpty()) return
        val message = newMessage(MessageType.CHAT, Payload(text = safe, name = displayName), SyncMessage.newId("chat"))
        appendChat(message)
        scope.launch { transport.send(message) }
    }

    private fun SyncMessage.toChat(): ChatMessage? {
        if (type != MessageType.CHAT) return null
        val text = payload.text?.trim()?.take(500).orEmpty()
        if (text.isEmpty()) return null
        return ChatMessage(
            id = "$from:$id", text = text, mine = from == participantId,
            senderName = payload.name?.trim()?.take(40)?.takeIf { it.isNotBlank() },
        )
    }

    private fun appendChat(message: SyncMessage) {
        val line = message.toChat() ?: return
        val current = _state.value
        if (current.chatMessages.none { it.id == line.id }) {
            _state.value = current.copy(
                chatMessages = current.chatMessages + line,
                unreadChatCount = current.unreadChatCount + if (line.mine) 0 else 1,
            )
        }
    }

    fun markChatRead() {
        _state.value = _state.value.copy(unreadChatCount = 0)
    }

    private fun restoreChat(messages: List<SyncMessage>) {
        val history = messages.mapNotNull { it.toChat() }
        val current = _state.value.chatMessages
        // A local send may precede the initial snapshot. On reconnect, only
        // append missed messages and keep the earlier conversation in place.
        val combined = (if (receivedHistory) current + history else history + current).distinctBy { it.id }
        // The initial snapshot is already read. A reconnect can include new
        // replies that never arrived as live events.
        val missed = if (receivedHistory) combined.drop(current.size).count { !it.mine } else 0
        _state.value = _state.value.copy(
            chatMessages = combined, unreadChatCount = _state.value.unreadChatCount + missed,
        )
        receivedHistory = true
    }

    fun setManualMode(enabled: Boolean) {
        _state.value = _state.value.copy(manualMode = enabled)
    }

    fun showMessage(message: String) {
        messageJob?.cancel()
        _state.value = _state.value.copy(toast = message.take(240))
        messageJob = scope.launch {
            delay(5_000)
            if (_state.value.toast == message.take(240)) {
                _state.value = _state.value.copy(toast = null)
            }
        }
    }

    /** Clears a toast only if it still matches the caller's message. */
    fun clearMessage(message: String? = null) {
        val current = _state.value.toast ?: return
        if (message != null && current != message.take(240)) return
        messageJob?.cancel()
        messageJob = null
        _state.value = _state.value.copy(toast = null)
    }

    fun leave() {
        scope.launch { send(MessageType.BYE) }
        heartbeatJob?.cancel()
        clockJob?.cancel()
        eventJob?.cancel()
        driftJob?.cancel()
        messageJob?.cancel()
        transport.close()
        clock.reset()
        resetPlayback()
        _state.value = SyncUiState()
    }

    private fun startHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive) {
                delay(SyncConstants.HEARTBEAT_INTERVAL_MS)
                val time = now()
                val stall = partnerStallAtMs
                if (stall != null && time - stall >= SyncConstants.PRESENCE_TIMEOUT_MS) {
                    clearPartnerWait(resume = true)
                }
                if (_state.value.waitingForPartner || pausedByPage) continue
                val p = _state.value.localPlayer
                if (p.hooked) {
                    send(
                        MessageType.HEARTBEAT,
                        Payload(
                            pos = sampledPosition(p, time), playing = !p.paused,
                            rate = p.rate, stalled = p.stalled && !p.paused,
                        ),
                    )
                }
            }
        }
    }

    private fun startDriftLoop() {
        driftJob?.cancel()
        driftJob = scope.launch {
            while (isActive) {
                delay(1_000)
                if (!_state.value.isConnected || _state.value.manualMode || partnerStallAtMs != null) continue
                val atMs = lastPositionAtMs ?: continue
                val time = now()
                val expectedLocal = lastRoomPositionMs + if (lastPlaying) ((time - atMs) * lastRate).toLong() else 0L
                val current = _state.value.localPlayer
                if (!current.hooked || current.stalled || time - atMs > SyncConstants.PRESENCE_TIMEOUT_MS) continue
                // A position sample must never turn a playing seek into a pause.
                if (!lastPlaying && !current.paused) continue
                val correction = drift.evaluate(sampledPosition(current, time), expectedLocal, !current.paused, time)
                when (correction) {
                    Correction.None -> if (pendingNudge) {
                        player.send(PlayerCommand.SetRate(lastRate))
                        pendingNudge = false
                    }
                    is Correction.Nudge -> {
                        player.send(PlayerCommand.SetRate(correction.rate.toFloat()))
                        pendingNudge = true
                    }
                    is Correction.Seek -> {
                        if (pendingNudge) player.send(PlayerCommand.SetRate(lastRate))
                        player.send(PlayerCommand.SeekTo(correction.targetMs, lastPlaying))
                        pendingNudge = false
                    }
                }
            }
        }
    }

    private fun beginClockSampling() {
        clockJob?.cancel()
        clockJob = scope.launch {
            while (isActive) {
                repeat(5) {
                    val id = SyncMessage.newId("clock")
                    val t0 = now()
                    clock.onRequestSent(id, t0)
                    send(MessageType.CLOCK_REQ, Payload(t0 = t0), id = id)
                    delay(100)
                }
                delay(SyncConstants.CLOCK_RESYNC_INTERVAL_MS)
            }
        }
    }

    private fun hasRoomClock() = _state.value.roomRole == RoomRole.Host || clock.isReady()

    // Anchor at receipt while the clock handshake is pending. An unrelated
    // device uptime must never be added to (or subtracted from) movie time.
    private fun localSendTime(msg: SyncMessage, receivedAt: Long): Long {
        if (!hasRoomClock() || msg.roomTs <= 0L) return receivedAt
        val sentAt = clock.roomToLocal(msg.roomTs)
        return sentAt.takeIf { receivedAt - it in 0L..SyncConstants.PRESENCE_TIMEOUT_MS } ?: receivedAt
    }

    private fun newMessage(type: MessageType, payload: Payload, id: String) = SyncMessage(
        id = id,
        from = participantId,
        type = type,
        roomTs = if (hasRoomClock()) clock.localToRoom(now()) else 0L,
        payload = payload,
    )

    private suspend fun send(type: MessageType, payload: Payload = Payload(), id: String = SyncMessage.newId("msg")) {
        transport.send(newMessage(type, payload, id))
    }

    private suspend fun sendState() {
        val state = _state.value
        val url = state.contentUrl ?: return
        val local = state.localPlayer
        send(
            MessageType.STATE,
            Payload(
                url = url,
                pos = sampledPosition(local, now()).takeIf {
                    local.hooked && !local.stalled && !state.waitingForPartner && !pausedByPage
                },
                playing = !local.paused,
                rate = local.rate,
                stalled = local.stalled,
            ),
        )
    }

    private fun CoroutineScope.handleEvent(event: RoomEvent) {
        when (event) {
            is RoomEvent.ChatHistory -> restoreChat(event.messages)
            is RoomEvent.Message -> handleMessage(event.message)
            is RoomEvent.PartnerPresence -> {
                if (!event.present) clearPartnerWait(resume = true)
                _state.value = _state.value.copy(partnerPresent = event.present)
            }
            is RoomEvent.Status -> _state.value = _state.value.copy(
                connectionStatus = event.status,
                isConnected = event.status == ConnectionStatus.CONNECTED,
            )
            is RoomEvent.Failed -> _state.value = _state.value.copy(toast = event.reason)
        }
    }

    // A relay POST can take longer than the next button press. Launch replies
    // as children of the room collector so it can keep applying controls.
    private fun CoroutineScope.handleMessage(msg: SyncMessage) {
        if (msg.from == participantId || !seenIds.add("${msg.from}:${msg.id}")) return
        while (seenIds.size > 256) seenIds.remove(seenIds.first())
        val p = msg.payload

        when (msg.type) {
            MessageType.HELLO -> {
                _state.value = _state.value.copy(partnerName = p.name ?: "Partner", partnerPresent = true)
                // A new arrival has no playback position to send back yet.
                launch {
                    if (_state.value.contentUrl == null) send(MessageType.STATE_REQ) else sendState()
                }
            }
            MessageType.BYE -> {
                clearPartnerWait(resume = true)
                _state.value = _state.value.copy(partnerPresent = false)
            }
            MessageType.URL -> {
                val url = p.url?.take(4096) ?: return
                if (url.startsWith("https://", true) || url.startsWith("http://", true)) {
                    applyContentUrl(url, fromPartner = true)
                }
            }
            MessageType.PLAY, MessageType.PAUSE, MessageType.SEEK, MessageType.RATE -> {
                val pos = p.pos ?: return
                val receivedAt = now()
                val sentAt = localSendTime(msg, receivedAt)
                if (!acceptControl(sentAt)) return
                val playing = when (msg.type) {
                    MessageType.PLAY -> true
                    MessageType.PAUSE -> false
                    else -> p.playing ?: lastPlaying
                }
                val transitMs = if (playing) receivedAt - sentAt else 0L
                val target = (pos + transitMs).coerceAtLeast(0L)
                recordControl(target, playing, local = false)
                if (p.rate != null) lastRate = p.rate
                when (msg.type) {
                    MessageType.PLAY -> player.send(PlayerCommand.PlayAt(target))
                    MessageType.PAUSE -> player.send(PlayerCommand.PauseAt(target))
                    MessageType.RATE -> {
                        player.send(PlayerCommand.SeekTo(target, playing))
                        player.send(PlayerCommand.SetRate(p.rate ?: 1f))
                    }
                    else -> player.send(PlayerCommand.SeekTo(target, playing))
                }
            }
            MessageType.HEARTBEAT, MessageType.BUFFERING -> handlePlayerReport(msg)
            MessageType.STATE_REQ -> launch { sendState() }
            MessageType.STATE -> {
                if (_state.value.roomRole == RoomRole.Host && _state.value.contentUrl != null) return
                // A phone joining later may have no page loaded yet; adopt the
                // room's link before seeking, so both phones end up on one video.
                val remoteUrl = p.url?.take(4096)
                if (!remoteUrl.isNullOrBlank() && (
                    remoteUrl.startsWith("https://", true) || remoteUrl.startsWith("http://", true)
                    )
                ) {
                    applyContentUrl(remoteUrl, fromPartner = true)
                }
                val pos = p.pos ?: return
                val receivedAt = now()
                val sentAt = localSendTime(msg, receivedAt)
                if (sentAt < (lastPositionAtMs ?: 0L)) return
                val playing = p.playing == true
                val target = pos + if (playing) receivedAt - sentAt else 0L
                recordControl(target, playing, local = false)
                player.send(PlayerCommand.SeekTo(target, playing))
            }
            MessageType.CLOCK_REQ -> {
                val t1 = now()
                launch {
                    send(MessageType.CLOCK_REP, Payload(t0 = p.t0, t1 = t1, t2 = now()), id = msg.id)
                }
            }
            MessageType.CLOCK_REP -> {
                val t3 = now()
                clock.onReplyArrived(msg.id, p.t1 ?: return, p.t2 ?: return, t3)
            }
            MessageType.AGENT_MISSING -> _state.value = _state.value.copy(manualMode = true)
            MessageType.CHAT -> appendChat(msg)
            MessageType.AGENT_READY, MessageType.SYNC_SUGGEST, MessageType.FOLLOW -> Unit
        }
    }

    private fun handlePlayerReport(msg: SyncMessage) {
        val receivedAt = now()
        val sentAt = localSendTime(msg, receivedAt)
        // Neither an in-flight heartbeat nor an older stall may undo a control.
        if (sentAt <= (lastPositionAtMs ?: -1L) || sentAt <= (lastPeerReportAtMs ?: -1L)) return
        lastPeerReportAtMs = sentAt
        val p = msg.payload
        // The partner may still be paused while our PLAY is in transit, or
        // its site may have stopped the video locally. Only a room control
        // may pause this player. Ignore the conflicting position as well.
        if (p.playing == false && !_state.value.localPlayer.paused) {
            clearPartnerWait(resume = true)
            return
        }
        if (p.stalled == true && p.playing != false) {
            // A resize, seek or quality switch can briefly drain the decoder.
            // Only wait when a second heartbeat confirms a sustained stall.
            val previous = partnerStallAtMs
            partnerStallAtMs = receivedAt
            val state = _state.value
            if (previous != null && receivedAt - previous < SyncConstants.PRESENCE_TIMEOUT_MS &&
                !state.waitingForPartner && state.localPlayer.hooked && !state.localPlayer.paused && !state.localPlayer.stalled
            ) {
                _state.value = state.copy(waitingForPartner = true)
                player.send(PlayerCommand.Pause)
            }
            return
        }
        val playing = p.playing != false
        val target = p.pos?.let { it + if (playing) receivedAt - sentAt else 0L }
        clearPartnerWait(resume = playing, target = target)
        if (_state.value.roomRole != RoomRole.Guest) return
        lastRoomPositionMs = p.pos ?: return
        lastPositionAtMs = sentAt
        lastPlaying = playing
        if (p.rate != null) lastRate = p.rate
    }

    private fun clearPartnerWait(resume: Boolean = false, target: Long? = null) {
        partnerStallAtMs = null
        if (!_state.value.waitingForPartner) return
        val current = _state.value.localPlayer
        playerSampleAtMs = now()
        _state.value = _state.value.copy(
            waitingForPartner = false,
            localPlayer = current.copy(paused = !resume, positionMs = target ?: current.positionMs),
        )
        if (resume) {
            // A lost connection has no fresh position to extrapolate from.
            if (target == null) lastPositionAtMs = null
            player.send(if (target == null) PlayerCommand.Play else PlayerCommand.PlayAt(target))
        }
    }

    private fun acceptControl(sentAt: Long): Boolean {
        val localAt = lastLocalControlAt ?: return true
        // Only a pair of closely timed button presses triggers the host tie-break.
        if (abs(sentAt - localAt) <= SyncConstants.CONFLICT_WINDOW_MS) {
            return _state.value.roomRole == RoomRole.Guest
        }
        return sentAt > localAt
    }
}
