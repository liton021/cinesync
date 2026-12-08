package com.liton.cinesync.sync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import com.liton.cinesync.sync.signaling.RoomEvent
import com.liton.cinesync.sync.signaling.RoomRole
import com.liton.cinesync.sync.signaling.RoomTransport
import com.liton.cinesync.sync.signaling.ConnectionStatus
import com.liton.cinesync.sync.signaling.PartnerInfo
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
    val partnerName: String? = null,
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

/** A chat line that arrived from the partner. */
data class IncomingChat(val from: String, val text: String)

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
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _state = MutableStateFlow(SyncUiState())
    val state: StateFlow<SyncUiState> = _state.asStateFlow()

    /** Chat lines arriving from the partner, for the room UI to append. */
    private val _incomingChat = MutableSharedFlow<IncomingChat>(extraBufferCapacity = 32)
    val incomingChat: SharedFlow<IncomingChat> = _incomingChat.asSharedFlow()

    private val clock = ClockSync()
    private val drift = DriftController()
    private val seenIds = LinkedHashSet<String>()
    private var lastControlAt = Long.MIN_VALUE
    private var lastControlType: MessageType? = null
    private var lastRoomPositionMs = 0L
    private var lastRoomTimestamp = 0L
    private var lastPlaying = false
    private var lastRate = 1f
    private var pendingNudge = false
    private var heartbeatJob: Job? = null
    private var eventJob: Job? = null
    private var driftJob: Job? = null
    private var messageJob: Job? = null

    fun setPlayerState(playerState: PlayerState) {
        _state.value = _state.value.copy(localPlayer = playerState)
        if (playerState.hooked && _state.value.manualMode) {
            _state.value = _state.value.copy(manualMode = false)
        }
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
        _state.value = _state.value.copy(
            roomCode = code,
            roomRole = role,
            isConnected = true,
            connectionStatus = ConnectionStatus.CONNECTED,
            toast = null,
            contentUrl = null,
        )
        eventJob?.cancel()
        eventJob = scope.launch {
            transport.events().collect { event -> handleEvent(event) }
        }
        scope.launch {
            send(MessageType.HELLO, Payload(name = displayName, role = if (role == RoomRole.Host) "host" else "guest"))
        }
        startHeartbeat()
        startDriftLoop()
        beginClockSampling()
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
        val alreadyShowing = _state.value.contentUrl == url
        _state.value = _state.value.copy(
            contentUrl = url,
            toast = if (fromPartner && !alreadyShowing) "Partner opened a new link" else _state.value.toast,
        )
        // A repeat of the page already showing must not reload it (that
        // would restart a video both phones are already watching).
        if (!alreadyShowing) player.load(url)
    }

    fun onLocalPlay(positionMs: Long) {
        lastControlAt = now()
        lastControlType = MessageType.PLAY
        lastPlaying = true
        lastRoomPositionMs = positionMs
        lastRoomTimestamp = clock.localToRoom(now())
        _state.value = _state.value.copy(
            localPlayer = _state.value.localPlayer.copy(positionMs = positionMs, paused = false)
        )
        player.send(PlayerCommand.Play)
        scope.launch { send(MessageType.PLAY, Payload(pos = positionMs, rate = _state.value.localPlayer.rate)) }
    }

    fun onLocalPause(positionMs: Long) {
        lastControlAt = now()
        lastControlType = MessageType.PAUSE
        lastPlaying = false
        lastRoomPositionMs = positionMs
        lastRoomTimestamp = clock.localToRoom(now())
        _state.value = _state.value.copy(
            localPlayer = _state.value.localPlayer.copy(positionMs = positionMs, paused = true)
        )
        player.send(PlayerCommand.Pause)
        scope.launch { send(MessageType.PAUSE, Payload(pos = positionMs)) }
    }

    fun onLocalSeek(positionMs: Long, resume: Boolean) {
        lastControlAt = now()
        lastControlType = MessageType.SEEK
        lastPlaying = resume
        lastRoomPositionMs = positionMs
        lastRoomTimestamp = clock.localToRoom(now())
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
        if (safe.isNotEmpty()) scope.launch { send(MessageType.CHAT, Payload(text = safe)) }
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

    fun leave() {
        scope.launch { send(MessageType.BYE) }
        heartbeatJob?.cancel()
        eventJob?.cancel()
        driftJob?.cancel()
        messageJob?.cancel()
        transport.close()
        clock.reset()
        drift.reset()
        _state.value = SyncUiState()
    }

    private fun startHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive) {
                delay(SyncConstants.HEARTBEAT_INTERVAL_MS)
                val p = _state.value.localPlayer
                if (p.hooked) {
                    send(
                        MessageType.HEARTBEAT,
                        Payload(pos = p.positionMs, playing = !p.paused, rate = p.rate, stalled = p.stalled),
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
                if (!_state.value.isConnected || _state.value.manualMode) continue
                if (lastRoomTimestamp == 0L || !clock.isReady()) continue
                val expectedRoom = lastRoomPositionMs + if (lastPlaying) (clock.localToRoom(now()) - lastRoomTimestamp) else 0L
                val expectedLocal = expectedRoom.coerceAtLeast(0L)
                val current = _state.value.localPlayer
                if (!current.hooked || current.stalled) continue
                val correction = drift.evaluate(current.positionMs, expectedLocal, !current.paused, now())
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
                        player.send(PlayerCommand.SeekTo(correction.targetMs, lastPlaying))
                        pendingNudge = false
                    }
                }
            }
        }
    }

    private fun beginClockSampling() {
        scope.launch {
            repeat(5) {
                val id = SyncMessage.newId("clock")
                val t0 = now()
                clock.onRequestSent(id, t0)
                send(MessageType.CLOCK_REQ, Payload(t0 = t0), id = id)
                delay(100)
            }
        }
    }

    private suspend fun send(type: MessageType, payload: Payload = Payload(), id: String = SyncMessage.newId("msg")) {
        val msg = SyncMessage(
            id = id,
            from = participantId,
            type = type,
            roomTs = clock.localToRoom(now()),
            payload = payload,
        )
        transport.send(msg)
    }

    private suspend fun handleEvent(event: RoomEvent) {
        when (event) {
            is RoomEvent.Message -> handleMessage(event.message)
            is RoomEvent.PartnerPresence -> _state.value = _state.value.copy(partnerPresent = event.present)
            is RoomEvent.Status -> _state.value = _state.value.copy(
                connectionStatus = event.status,
                isConnected = event.status == ConnectionStatus.CONNECTED,
            )
            is RoomEvent.Failed -> _state.value = _state.value.copy(toast = event.reason)
        }
    }

    private suspend fun handleMessage(msg: SyncMessage) {
        if (msg.from == participantId || msg.id in seenIds) return
        seenIds.add(msg.id)
        while (seenIds.size > 256) seenIds.remove(seenIds.first())
        val p = msg.payload

        when (msg.type) {
            MessageType.HELLO -> {
                _state.value = _state.value.copy(partnerName = p.name ?: "Partner", partnerPresent = true)
                // Push our own state instead of asking for theirs: a phone that
                // just joined needs the link and position we already have, and
                // never gets a second chance to request them.
                val local = _state.value.localPlayer
                send(
                    MessageType.STATE,
                    Payload(
                        pos = local.positionMs,
                        playing = !local.paused,
                        rate = local.rate,
                        stalled = local.stalled,
                        url = _state.value.contentUrl,
                    ),
                )
                send(MessageType.STATE_REQ)
            }
            MessageType.BYE -> _state.value = _state.value.copy(partnerPresent = false)
            MessageType.URL -> {
                val url = p.url?.take(4096) ?: return
                if (url.startsWith("https://", true) || url.startsWith("http://", true)) {
                    applyContentUrl(url, fromPartner = true)
                }
            }
            MessageType.PLAY, MessageType.PAUSE, MessageType.SEEK, MessageType.RATE -> {
                if (!acceptControl(msg)) return
                val pos = p.pos ?: return
                val playing = when (msg.type) {
                    MessageType.PLAY -> true
                    MessageType.PAUSE -> false
                    MessageType.SEEK -> p.playing ?: lastPlaying
                    else -> p.playing ?: lastPlaying
                }
                val remoteRoomTs = msg.roomTs
                val transitMs = (clock.localToRoom(now()) - remoteRoomTs).coerceAtLeast(0L)
                val predictedPos = if (playing && msg.type != MessageType.PAUSE) pos + transitMs else pos
                val target = predictedPos.coerceAtLeast(0L)
                lastRoomPositionMs = pos
                lastRoomTimestamp = remoteRoomTs
                lastPlaying = playing
                if (p.rate != null) lastRate = p.rate
                when {
                    msg.type == MessageType.PAUSE -> player.send(PlayerCommand.PauseAt(target))
                    msg.type == MessageType.RATE -> {
                        player.send(PlayerCommand.SeekTo(target, playing))
                        player.send(PlayerCommand.SetRate(p.rate ?: 1f))
                    }
                    else -> player.send(PlayerCommand.SeekTo(target, playing))
                }
            }
            MessageType.HEARTBEAT -> {
                val pos = p.pos ?: return
                lastRoomPositionMs = pos
                lastRoomTimestamp = msg.roomTs
                lastPlaying = p.playing ?: false
                if (p.rate != null) lastRate = p.rate
                if (p.stalled == true && !_state.value.localPlayer.paused) {
                    player.send(PlayerCommand.PauseAt(_state.value.localPlayer.positionMs))
                    _state.value = _state.value.copy(toast = "Waiting for partner's video")
                }
            }
            MessageType.BUFFERING -> {
                if (p.stalled == true) {
                    player.send(PlayerCommand.PauseAt(_state.value.localPlayer.positionMs))
                    _state.value = _state.value.copy(toast = "Waiting for partner's video")
                }
            }
            MessageType.STATE_REQ -> {
                val local = _state.value.localPlayer
                send(
                    MessageType.STATE,
                    Payload(
                        pos = local.positionMs,
                        playing = !local.paused,
                        rate = local.rate,
                        stalled = local.stalled,
                        // Carried so a phone that joins after the link was
                        // picked learns what to show, not just where we are.
                        url = _state.value.contentUrl,
                    ),
                )
            }
            MessageType.STATE -> {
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
                lastRoomPositionMs = pos
                lastRoomTimestamp = msg.roomTs
                lastPlaying = p.playing ?: false
                player.send(PlayerCommand.SeekTo(pos, lastPlaying))
            }
            MessageType.CLOCK_REQ -> {
                val t1 = now()
                val t2 = now()
                send(MessageType.CLOCK_REP, Payload(t0 = p.t0, t1 = t1, t2 = t2), id = msg.id)
            }
            MessageType.CLOCK_REP -> {
                val t3 = now()
                clock.onReplyArrived(msg.id, p.t1 ?: return, p.t2 ?: return, t3)
            }
            MessageType.AGENT_MISSING -> _state.value = _state.value.copy(manualMode = true)
            MessageType.CHAT -> {
                val text = p.text?.trim()?.take(500).orEmpty()
                if (text.isNotEmpty()) {
                    _incomingChat.tryEmit(IncomingChat(_state.value.partnerName ?: "Partner", text))
                }
            }
            MessageType.AGENT_READY, MessageType.SYNC_SUGGEST, MessageType.FOLLOW -> Unit
        }
    }

    private fun acceptControl(msg: SyncMessage): Boolean {
        val nowRoom = clock.localToRoom(now())
        val delta = abs(msg.roomTs - nowRoom)
        // If a remote conflicting command races our local command, host wins.
        if (delta <= SyncConstants.CONFLICT_WINDOW_MS && lastControlType != null && msg.type != lastControlType) {
            val localIsHost = _state.value.roomRole == RoomRole.Host
            if (localIsHost) return false
        }
        lastControlAt = now()
        lastControlType = msg.type
        return true
    }
}
