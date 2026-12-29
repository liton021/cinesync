package com.liton.cinesync.sync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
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
import com.liton.cinesync.sync.signaling.SavedRoomState
import kotlinx.serialization.Serializable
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
    val networkAvailable: Boolean = true,
    val partnerTyping: Boolean = false,
    val actionHint: String? = null,
    val chatNotice: ChatNotice? = null,
    val queue: List<QueueItem> = emptyList(),
    val queueBusy: Boolean = false,
    val queueError: String? = null,
    val liveReactions: List<LiveReaction> = emptyList(),
    val breakUntilMs: Long? = null,
    val autoNext: AutoNextCountdown? = null,
    val manualResume: Boolean = false,
    val needsReload: Boolean = false,
    /**
     * The page both phones are meant to be showing. Set when either this
     * device or the partner picks a link, so the UI's "no content yet"
     * placeholder, state polling, and cinema treatment follow remote picks
     * as well as local ones.
     */
    val contentUrl: String? = null,
)

@Serializable
enum class ChatDelivery { SENDING, SENT, DELIVERED, SEEN, FAILED }

data class ChatMessage(
    val id: String,
    val text: String,
    val mine: Boolean,
    val senderName: String? = null,
    val delivery: ChatDelivery = ChatDelivery.SENT,
    val reply: ChatReply? = null,
    val reactions: Map<String, String> = emptyMap(),
    val myReaction: String? = null,
    val edited: Boolean = false,
    val sticker: String? = null,
    val gifUrl: String? = null,
)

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
    private var displayName: String = "Movie fan",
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
    private var partnerPlayingAt: Long? = null
    internal fun partnerPlaying() = partnerPlayingAt?.let { now() - it in 0..SyncConstants.PRESENCE_TIMEOUT_MS } == true
    private var partnerStallAtMs: Long? = null
    private var heartbeatJob: Job? = null
    private var clockJob: Job? = null
    private var eventJob: Job? = null
    private var driftJob: Job? = null
    private var messageJob: Job? = null
    private var saveJob: Job? = null
    private var typingJob: Job? = null
    private var partnerTypingJob: Job? = null
    private var actionJob: Job? = null
    private var lastTypingAt = Long.MIN_VALUE
    private var typing = false
    private var manualSyncRequested = false
    private val seenMessages = hashSetOf<String>()
    private val pendingSeen = hashSetOf<String>()
    private val chatJobs = mutableMapOf<String, Job>()
    private val chatWires = mutableMapOf<String, SyncMessage>()
    private var lastSaved: SavedRoomState? = null
    private var awaitingLiveState = false
    private var deferredRestore: SavedRoomState? = null
    private var pendingPlayback: PendingPlayback? = null
    private val moments = WatchMoments(_state, scope, now, { type, payload -> send(type, payload) },
        { item -> playQueuedItem(item.id, automatic = true) }, ::pauseForDisconnect)

    private data class PendingPlayback(
        val positionMs: Long, val playing: Boolean, val rate: Float,
        val atMs: Long, var lastAttemptMs: Long? = null, val freshStart: Boolean = false,
    ) {
        fun position(now: Long): Long = positionMs + if (playing && !freshStart) ((now - atMs).coerceAtLeast(0L) * rate).toLong() else 0L
    }

    fun setPlayerState(playerState: PlayerState) {
        if (_state.value.manualResume && playerState.hooked && !playerState.paused) {
            player.send(PlayerCommand.Pause)
            return
        }
        // A seek sent while the page is loading can be lost. Keep the desired
        // position until media metadata exists and the WebView confirms it.
        val pending = pendingPlayback
        if (pending != null) {
            val time = now()
            val target = pending.position(time).coerceIn(0L, playerState.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE)
            if (playerState.hooked && (playerState.durationMs > 0L || target == 0L) && !(pending.freshStart && playerState.ended)) {
                if (pending.freshStart && !playerState.paused && pending.lastAttemptMs != null ||
                    abs(playerState.positionMs - target) <= 1_000L && playerState.paused == !pending.playing) {
                    pendingPlayback = null
                } else if (pending.lastAttemptMs?.let { time - it >= 1_000L } != false) {
                    pending.lastAttemptMs = time
                    player.send(PlayerCommand.SeekTo(target, pending.playing))
                    if (pending.rate != 1f) player.send(PlayerCommand.SetRate(pending.rate))
                }
            }
            if (pendingPlayback != null) {
                playerSampleAtMs = time
                _state.value = _state.value.copy(localPlayer = playerState.copy(
                    positionMs = target, paused = !pending.playing, rate = pending.rate,
                ))
                return
            }
        }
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
        moments.onPlayer(playerState)
    }

    fun rendererLost(retrying: Boolean) {
        val s = state.value
        if (s.contentUrl == null) return
        val p = s.localPlayer
        moments.cancelNext(true)
        val time = now()
        val position = pendingPlayback?.position(time) ?: sampledPosition(p, time)
        if (!retrying) {
            // A second crash must stop the first attempt's running clock. Time
            // spent deciding whether to retry is not time spent watching.
            recordControl(position, playing = false, local = true)
            pendingPlayback = PendingPlayback(position, false, lastRate, time)
        } else if (pendingPlayback == null) {
            pendingPlayback = PendingPlayback(position, !p.paused && !s.manualResume && !s.waitingForPartner, lastRate, time)
        }
        _state.value = state.value.copy(needsReload = !retrying,
            localPlayer = state.value.localPlayer.copy(hooked = false, ended = false))
        if (retrying) showAction("Restoring your video…")
        if (retrying && s.roomRole == RoomRole.Guest && s.onlineTogether) scope.launch { send(MessageType.STATE_REQ) }
    }

    fun retryPlayer() {
        val url = state.value.contentUrl ?: return
        _state.value = state.value.copy(needsReload = false)
        player.load(url)
        if (state.value.roomRole == RoomRole.Guest && state.value.onlineTogether && !state.value.manualResume) {
            scope.launch { send(MessageType.STATE_REQ) }
        }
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

    suspend fun createRoom(code: String, startPaused: Boolean = false): Result<Unit> {
        val result = transport.openAsHost(code)
        if (result.isSuccess) startRoom(code, RoomRole.Host, startPaused)
        return result
    }

    suspend fun joinRoom(code: String, hostAddress: String = "", startPaused: Boolean = false): Result<Unit> {
        val result = transport.joinAsGuest(code, hostAddress)
        if (result.isSuccess) startRoom(code, RoomRole.Guest, startPaused)
        return result
    }

    private suspend fun startRoom(code: String, requestedRole: RoomRole, startPaused: Boolean = false) {
        val network = _state.value.networkAvailable
        moments.resetRoom()
        resetPlayback()
        clock.reset()
        receivedHistory = false
        seenIds.clear()
        chatWires.clear()
        seenMessages.clear()
        pendingSeen.clear()
        val role = transport.roomRole ?: requestedRole
        val peer = transport.partner.value
        _state.value = SyncUiState(
            roomCode = code,
            roomRole = role,
            isConnected = true,
            connectionStatus = ConnectionStatus.CONNECTED,
            partnerPresent = peer != null,
            partnerName = peer?.name,
            networkAvailable = network,
            manualResume = startPaused,
        )
        moments.connectionChanged()
        transport.loadRoomState()?.let { saved ->
            if (saved.url.startsWith("https://", true) || saved.url.startsWith("http://", true)) {
                applyContentUrl(saved.url, fromPartner = false)
                deferredRestore = saved
                if (peer == null || startPaused) restoreSavedPosition(saved)
                _state.value = _state.value.copy(localPlayer = PlayerState(
                    positionMs = saved.positionMs.coerceAtLeast(0L), durationMs = saved.durationMs.coerceAtLeast(0L),
                    rate = saved.rate.coerceIn(0.25f, 3f),
                ))
                awaitingLiveState = peer != null
            }
        }
        eventJob?.cancel()
        eventJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            transport.events().collect { event -> handleEvent(event) }
        }
        scope.launch {
            sendHello()
            if (peer != null) send(MessageType.STATE_REQ)
        }
        startHeartbeat()
        saveJob?.cancel()
        saveJob = scope.launch {
            while (isActive) {
                delay(SyncConstants.STATE_SAVE_INTERVAL_MS)
                checkpoint()
            }
        }
        // Room time is the host's uptime. Only the guest converts clocks and
        // follows the host's periodic positions. Either phone can send controls.
        if (role == RoomRole.Guest) {
            startDriftLoop()
            beginClockSampling()
        }
    }

    fun loadUrl(url: String) = openUrl(url, false)

    private fun openUrl(url: String, automatic: Boolean) {
        val cleaned = url.trim().take(4096)
        if (!cleaned.startsWith("http://", true) && !cleaned.startsWith("https://", true)) {
            _state.value = _state.value.copy(toast = "Please enter a valid web link")
            return
        }
        applyContentUrl(cleaned, fromPartner = false)
        persistPlayback(force = true)
        if (automatic) startQueuedPlayback()
        scope.launch { send(MessageType.URL, Payload(url = cleaned, playing = true.takeIf { automatic })) }
    }

    private fun startQueuedPlayback() {
        if (state.value.manualResume) return
        // Page load time is not movie time. Start the next item at 0 even on a slow phone.
        pendingPlayback = PendingPlayback(0L, true, 1f, now(), freshStart = true)
        _state.value = state.value.copy(localPlayer = PlayerState(paused = false))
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
        val held = _state.value.manualResume
        resetPlayback()
        _state.value = _state.value.copy(
            contentUrl = url,
            manualResume = held,
            needsReload = false,
            localPlayer = PlayerState(),
            toast = if (fromPartner) null else _state.value.toast,
        )
        player.load(url)
        if (fromPartner) showAction("${_state.value.partnerName ?: "Partner"} opened a video")
    }

    private fun resetPlayback() {
        moments.resetMedia()
        manualSyncRequested = false
        lastPeerReportAtMs = null
        partnerPlayingAt = null
        clearPartnerWait()
        lastLocalControlAt = null
        lastPositionAtMs = null
        lastRoomPositionMs = 0L
        playerSampleAtMs = null
        pausedByPage = false
        lastPlaying = false
        lastRate = 1f
        pendingNudge = false
        pendingPlayback = null
        awaitingLiveState = false
        deferredRestore = null
        lastSaved = null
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
        pendingPlayback = null
        awaitingLiveState = false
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
        resumeByChoice()
        recordControl(positionMs, playing = true, local = true)
        player.send(PlayerCommand.Play)
        showAction("You played the video")
        persistPlayback(force = true)
        scope.launch { send(MessageType.PLAY, Payload(pos = positionMs, rate = _state.value.localPlayer.rate)) }
    }

    fun onLocalPause(positionMs: Long) {
        moments.cancelNext(true)
        recordControl(positionMs, playing = false, local = true)
        player.send(PlayerCommand.Pause)
        showAction("You paused the video")
        persistPlayback(force = true)
        scope.launch { send(MessageType.PAUSE, Payload(pos = positionMs)) }
    }

    fun onLocalSeek(positionMs: Long, resume: Boolean) {
        moments.cancelNext(true)
        recordControl(positionMs, resume, local = true)
        player.send(PlayerCommand.SeekTo(positionMs, resume))
        showAction("You moved to ${positionLabel(positionMs)}")
        persistPlayback(force = true)
        scope.launch { send(MessageType.SEEK, Payload(pos = positionMs, playing = resume)) }
    }

    fun onLocalRate(rate: Float, positionMs: Long) {
        val safeRate = rate.coerceIn(0.25f, 3f)
        lastRate = safeRate
        _state.value = _state.value.copy(localPlayer = _state.value.localPlayer.copy(rate = safeRate))
        player.send(PlayerCommand.SetRate(safeRate))
        persistPlayback(force = true)
        scope.launch { send(MessageType.RATE, Payload(pos = positionMs, rate = safeRate)) }
    }

    fun sendSticker(key: String, reply: ChatReply? = null) {
        val label = CHAT_STICKERS[key] ?: return
        sendMessage(label, reply, key)
    }

    fun sendChat(text: String, reply: ChatReply? = null) = sendMessage(text, reply, null)

    private fun sendMessage(text: String, reply: ChatReply?, sticker: String?) {
        val safe = text.trim().take(CHAT_TEXT_LIMIT)
        if (safe.isEmpty() || _state.value.roomCode == null) return
        setTyping(false)
        val quoted = reply?.let { reference -> _state.value.chatMessages.firstOrNull { it.id == reference.id } }
        val message = newMessage(MessageType.CHAT, Payload(text = safe, name = displayName,
            sticker = sticker, gif = safe.takeIf(::supportedGifUrl),
            replyTo = quoted?.id, replyText = quoted?.text?.take(160),
            replyName = quoted?.let { if (it.mine) displayName else it.senderName ?: "Partner" }?.take(40)), SyncMessage.newId("chat"))
        appendChat(message, ChatDelivery.SENDING)
        deliverChat(message)
    }

    suspend fun editChat(id: String, text: String): Boolean {
        val safe = text.trim()
        val s = state.value
        val line = s.chatMessages.firstOrNull { it.id == id && it.mine && it.sticker == null } ?: return false
        if (safe.isEmpty() || safe.length > CHAT_TEXT_LIMIT || !s.networkAvailable || !s.isConnected ||
            line.delivery in setOf(ChatDelivery.SENDING, ChatDelivery.FAILED)) return false
        if (line.text == safe) return true
        return transport.editChat(id, safe) && state.value.roomCode == s.roomCode
    }

    fun retryChat(messageId: String) {
        val line = _state.value.chatMessages.firstOrNull { it.id == messageId } ?: return
        if (!line.mine || line.delivery != ChatDelivery.FAILED) return
        chatWires[messageId]?.let { deliverChat(it) }
    }

    private fun deliverChat(message: SyncMessage) {
        val id = "${message.from}:${message.id}"
        if (chatJobs[id]?.isActive == true) return
        val room = _state.value.roomCode
        updateChatStatus(id, ChatDelivery.SENDING)
        chatJobs[id] = scope.launch {
            val result = try { transport.sendChat(message) } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) { false }
            if (_state.value.roomCode == room) {
                updateChatStatus(id, if (result) ChatDelivery.SENT else ChatDelivery.FAILED)
            }
        }
    }

    private fun SyncMessage.toChat(delivery: ChatDelivery = ChatDelivery.SENT): ChatMessage? {
        if (type != MessageType.CHAT) return null
        val text = payload.text?.trim()?.take(CHAT_TEXT_LIMIT).orEmpty()
        if (text.isEmpty()) return null
        return ChatMessage(
            id = "$from:$id", text = text, mine = from == participantId,
            senderName = payload.name?.trim()?.take(40)?.takeIf { it.isNotBlank() },
            delivery = delivery,
            edited = (payload.editedAt ?: 0) > 0,
            sticker = payload.sticker?.takeIf { it in CHAT_STICKERS },
            gifUrl = payload.gif?.takeIf { it == text && supportedGifUrl(it) },
            reply = payload.replyTo?.takeIf { it.length <= 200 }?.let {
                ChatReply(it, payload.replyText.orEmpty().take(160), payload.replyName.orEmpty().take(40))
            },
        )
    }

    private fun appendChat(message: SyncMessage, delivery: ChatDelivery = ChatDelivery.SENT) {
        val line = message.toChat(delivery) ?: return
        chatWires[line.id] = message
        val current = _state.value
        if (current.chatMessages.none { it.id == line.id }) {
            _state.value = current.copy(
                chatMessages = current.chatMessages + line,
                unreadChatCount = current.unreadChatCount + if (line.mine) 0 else 1,
                chatNotice = if (line.mine) current.chatNotice else ChatNotice(line.id, line.senderName ?: "Partner", line.text),
            )
        }
    }

    private fun updateChatStatus(id: String, delivery: ChatDelivery) {
        _state.value = _state.value.copy(chatMessages = _state.value.chatMessages.map { line ->
            if (line.id != id) line else line.copy(delivery = line.delivery.advanceTo(delivery))
        })
    }

    fun markChatRead() {
        _state.value = _state.value.copy(unreadChatCount = 0)
    }

    private fun restoreChat(messages: List<SyncMessage>, delivery: Map<String, ChatDelivery>,
        reactions: Map<String, Map<String, String>> = emptyMap(), initialSnapshot: Boolean = false) {
        val history = messages.mapNotNull { message ->
            val id = "${message.from}:${message.id}"
            val wire = chatWires[id]?.takeIf { (it.payload.editedAt ?: 0) > (message.payload.editedAt ?: 0) } ?: message
            chatWires[id] = wire
            wire.toChat(delivery[id] ?: ChatDelivery.SENT)?.copy(
                reactions = reactions[id].orEmpty(), myReaction = reactions[id]?.get(participantId))
        }
        val current = _state.value.chatMessages
        // A local send may precede the initial snapshot. On reconnect, only
        // append missed messages and keep the earlier conversation in place.
        val merged = linkedMapOf<String, ChatMessage>()
        val order = if (receivedHistory) current + history else history + current
        order.forEach { line ->
            val previous = merged[line.id]
            merged[line.id] = if (previous == null) line else line.copy(delivery = previous.delivery.advanceTo(line.delivery))
        }
        val combined = merged.values.toList()
        // The initial snapshot is already read. A reconnect can include new
        // replies that never arrived as live events.
        val incoming = if (receivedHistory && !initialSnapshot) combined.filter { line ->
            !line.mine && current.none { it.id == line.id }
        } else emptyList()
        val missed = incoming.size
        _state.value = _state.value.copy(
            chatMessages = combined, unreadChatCount = _state.value.unreadChatCount + missed,
            chatNotice = incoming.lastOrNull()?.let { ChatNotice(it.id, it.senderName ?: "Partner", it.text) }
                ?: _state.value.chatNotice,
        )
        receivedHistory = true
        history.forEach { updateChatStatus(it.id, it.delivery) }
    }

    fun rename(name: String) { displayName = name.trim().take(40) }

    fun setNetworkAvailable(available: Boolean) {
        _state.value = _state.value.copy(networkAvailable = available)
        moments.connectionChanged()
        if (!available) setTyping(false)
    }

    private fun pauseForDisconnect() {
        val s = state.value
        if (s.roomCode == null || s.contentUrl == null || s.manualResume) return
        val position = sampledPosition(s.localPlayer, now())
        recordControl(position, false, local = true)
        _state.value = state.value.copy(manualResume = true)
        player.send(PlayerCommand.Pause)
        if (!s.localPlayer.hooked) pendingPlayback = PendingPlayback(position, false, lastRate, now())
        persistPlayback(force = true)
        showAction("Connection lost · Tap Play when you're ready")
        if (s.isConnected && s.networkAvailable) scope.launch {
            send(MessageType.PAUSE, Payload(pos = position, reason = "offline"))
        }
    }

    private fun resumeByChoice() {
        moments.cancelNext(true)
        moments.setBreak(0)
        _state.value = state.value.copy(manualResume = false)
    }

    fun takeBreak(minutes: Int) {
        if (minutes !in listOf(2, 5, 10) || !state.value.onlineTogether) return
        val url = state.value.contentUrl ?: return
        val p = playerForControl() ?: return
        onLocalPause(p.positionMs)
        moments.setBreak(minutes * 60)
        scope.launch { send(MessageType.BREAK, Payload(pos = p.positionMs, breakSeconds = minutes * 60, url = url)) }
    }

    fun sendReaction(emoji: String, heart: Boolean = false) =
        moments.reaction(emoji, SyncMessage.newId("emoji"), mine = true, heart = heart)

    fun cancelNext() = moments.cancelNext(true)

    fun selectQuality(height: Int?) {
        if (height == null || height in state.value.localPlayer.qualityOptions) player.send(PlayerCommand.SetQuality(height))
    }

    fun syncNow() {
        val state = _state.value
        if (!state.isConnected || !state.networkAvailable) { showMessage("Reconnect before syncing"); return }
        if (!state.partnerPresent) { showMessage("Your partner is not in the room yet"); return }
        if (!state.localPlayer.hooked) { showMessage("Wait for the video to load"); return }
        if (state.waitingForPartner || state.localPlayer.stalled) { showMessage("Wait until both videos are ready to sync"); return }
        manualSyncRequested = state.roomRole == RoomRole.Guest
        scope.launch {
            if (manualSyncRequested) send(MessageType.STATE_REQ) else sendState()
        }
        showAction(if (manualSyncRequested) "Syncing with partner…" else "Shared your playback position")
    }

    fun setTyping(active: Boolean) {
        typingJob?.cancel()
        if (_state.value.roomCode == null) return
        val time = now()
        if (active != typing || active && (lastTypingAt == Long.MIN_VALUE || time - lastTypingAt >= 2_000)) {
            typing = active
            lastTypingAt = time
            scope.launch { send(MessageType.TYPING, Payload(active = active)) }
        }
        if (active) typingJob = scope.launch { delay(3_500); setTyping(false) }
    }

    fun markMessagesSeen(ids: Set<String>) {
        if (!_state.value.isConnected || !_state.value.networkAvailable) return
        val visible = _state.value.chatMessages.filter { !it.mine && it.id in ids && it.id !in seenMessages && it.id !in pendingSeen }
            .mapTo(hashSetOf()) { it.id }
        if (visible.isEmpty()) return
        val room = _state.value.roomCode
        pendingSeen += visible
        scope.launch {
            try {
                transport.markChatsSeen(visible)
                if (_state.value.roomCode == room) seenMessages += visible
            } catch (error: CancellationException) { throw error } catch (_: Exception) {
                // Retry when this viewport is reported again, including reconnect.
            } finally { pendingSeen -= visible }
        }
    }

    fun reactToChat(id: String, emoji: String) {
        if (emoji !in CHAT_REACTIONS) return
        val line = _state.value.chatMessages.firstOrNull { it.id == id } ?: return
        val next = emoji.takeUnless { line.myReaction == emoji }
        scope.launch {
            if (!transport.reactToChat(id, next)) showMessage("Could not update reaction. Try again when connected.")
        }
    }

    fun addToQueue(url: String, title: String) {
        val cleaned = url.trim()
        if (!validVideoUrl(cleaned)) { showMessage("Enter a valid video page link"); return }
        queueChange {
            transport.addToQueue(QueueItem(SyncMessage.newId("queue"), cleaned,
                title.trim().take(120).ifBlank { java.net.URI(cleaned).host }, displayName))
        }
    }

    fun removeFromQueue(id: String) = queueChange { transport.removeFromQueue(id) }

    fun playQueuedItem(id: String) = playQueuedItem(id, automatic = false)

    private fun playQueuedItem(id: String, automatic: Boolean) {
        val state = _state.value
        if (state.queueBusy) return
        if (!state.isConnected || !state.networkAvailable) { showMessage("Reconnect before changing the video"); return }
        val item = state.queue.firstOrNull { it.id == id } ?: return
        moments.cancelNext(true)
        openUrl(item.url, automatic)
        removeFromQueue(id)
        showAction("Playing ${item.title}")
    }

    private fun queueChange(change: suspend () -> Boolean) {
        val state = _state.value
        if (state.queueBusy) return
        if (state.roomCode == null || !state.isConnected || !state.networkAvailable) {
            showMessage("Reconnect before changing the queue"); return
        }
        val room = state.roomCode
        _state.value = state.copy(queueBusy = true, queueError = null)
        scope.launch {
            try {
                if (!change() && _state.value.roomCode == room) _state.value = _state.value.copy(
                    queueError = "Could not update queue. Check your connection and try again.")
            } catch (error: CancellationException) { throw error } catch (_: Exception) {
                if (_state.value.roomCode == room) _state.value = _state.value.copy(queueError = "Could not update queue. Try again.")
            } finally { if (_state.value.roomCode == room) _state.value = _state.value.copy(queueBusy = false) }
        }
    }

    private fun showAction(text: String) {
        actionJob?.cancel()
        _state.value = _state.value.copy(actionHint = text.take(160))
        actionJob = scope.launch { delay(2_500); _state.value = _state.value.copy(actionHint = null) }
    }

    private fun positionLabel(position: Long): String {
        val seconds = position.coerceAtLeast(0) / 1000
        return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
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
        setTyping(false)
        checkpoint()
        heartbeatJob?.cancel()
        clockJob?.cancel()
        eventJob?.cancel()
        driftJob?.cancel()
        messageJob?.cancel()
        saveJob?.cancel()
        typingJob?.cancel()
        partnerTypingJob?.cancel()
        actionJob?.cancel()
        moments.resetRoom()
        seenMessages.clear()
        pendingSeen.clear()
        manualSyncRequested = false
        chatJobs.values.forEach { it.cancel() }
        chatJobs.clear()
        transport.close()
        clock.reset()
        resetPlayback()
        _state.value = SyncUiState(networkAvailable = state.value.networkAvailable)
    }

    /** Also called when the app goes into the background. */
    fun checkpoint() = persistPlayback(force = false)

    private fun persistPlayback(force: Boolean) {
        val state = _state.value
        val url = state.contentUrl ?: return
        if (state.roomCode == null || awaitingLiveState || pendingPlayback != null) return
        if (!force && (state.roomRole == RoomRole.Guest && state.partnerPresent ||
                !state.localPlayer.hooked || state.waitingForPartner)) return
        val p = state.localPlayer
        val snapshot = SavedRoomState(url, sampledPosition(p, now()), p.durationMs, p.paused, lastRate)
        if (snapshot == lastSaved) return
        lastSaved = snapshot
        transport.saveRoomState(snapshot)
    }

    private fun startHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive) {
                delay(SyncConstants.HEARTBEAT_INTERVAL_MS)
                moments.tick()
                val time = now()
                val stall = partnerStallAtMs
                if (stall != null && time - stall >= SyncConstants.PRESENCE_TIMEOUT_MS && state.value.onlineTogether) {
                    clearPartnerWait(resume = true)
                }
                val p = _state.value.localPlayer
                if (_state.value.waitingForPartner || pausedByPage || !p.hooked) {
                    if (_state.value.onlineTogether) send(MessageType.PRESENCE, Payload(watchVersion = 1))
                } else {
                    send(
                        MessageType.HEARTBEAT,
                        Payload(
                            pos = sampledPosition(p, time), playing = !p.paused,
                            rate = p.rate, stalled = p.stalled && !p.paused,
                            bufferMs = p.bufferedMs, watchVersion = 1,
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
                if (!_state.value.isConnected || _state.value.manualMode || _state.value.manualResume || partnerStallAtMs != null) continue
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
        if (awaitingLiveState) return
        val url = state.contentUrl ?: return
        val local = state.localPlayer
        send(
            MessageType.STATE,
            Payload(
                url = url,
                pos = pendingPlayback?.position(now()) ?: sampledPosition(local, now()).takeIf {
                    local.hooked && !local.stalled && !state.waitingForPartner && !pausedByPage
                },
                playing = !local.paused,
                rate = local.rate,
                stalled = local.stalled,
                breakSeconds = moments.breakRemaining(),
                reason = "manual".takeIf { state.manualResume },
            ),
        )
    }

    private fun CoroutineScope.handleEvent(event: RoomEvent) {
        when (event) {
            is RoomEvent.ChatHistory -> restoreChat(event.messages, event.delivery, event.reactions, event.initialSnapshot)
            is RoomEvent.Queue -> {
                _state.value = _state.value.copy(queue = event.items.take(QUEUE_LIMIT))
                state.value.autoNext?.let { if (it.item !in event.items) moments.cancelNext(false) }
            }
            is RoomEvent.ChatStatus -> updateChatStatus(event.messageId, event.delivery)
            is RoomEvent.Message -> handleMessage(event.message)
            is RoomEvent.PartnerPresence -> {
                if (!event.present && awaitingLiveState) {
                    awaitingLiveState = false
                    deferredRestore?.let(::restoreSavedPosition)
                }
                _state.value = _state.value.copy(
                    partnerPresent = event.present, partnerName = transport.partner.value?.name ?: _state.value.partnerName,
                    partnerTyping = event.present && _state.value.partnerTyping,
                )
                moments.connectionChanged()
                if (event.present) launch {
                    sendHello()
                    if (awaitingLiveState || _state.value.contentUrl == null) send(MessageType.STATE_REQ) else sendState()
                }
            }
            is RoomEvent.Status -> {
                val wasConnected = _state.value.isConnected
                _state.value = _state.value.copy(
                    connectionStatus = event.status, isConnected = event.status == ConnectionStatus.CONNECTED,
                )
                moments.connectionChanged()
                if (event.status == ConnectionStatus.CONNECTED && !wasConnected) launch {
                    sendHello()
                    if (state.value.manualResume) sendState() else send(MessageType.STATE_REQ)
                }
            }
            is RoomEvent.Failed -> {
                _state.value = _state.value.copy(toast = event.reason, connectionStatus = ConnectionStatus.ERROR, isConnected = false)
                moments.connectionChanged()
            }
        }
    }

    private fun restoreSavedPosition(saved: SavedRoomState) {
        pendingPlayback = PendingPlayback(saved.positionMs.coerceAtLeast(0L), false,
            saved.rate.coerceIn(0.25f, 3f), now())
        _state.value = _state.value.copy(localPlayer = _state.value.localPlayer.copy(
            positionMs = saved.positionMs.coerceAtLeast(0L), durationMs = saved.durationMs.coerceAtLeast(0L),
            paused = true, rate = saved.rate.coerceIn(0.25f, 3f),
        ))
    }

    private suspend fun sendHello() = send(MessageType.HELLO, Payload(
        name = displayName, role = if (_state.value.roomRole == RoomRole.Host) "host" else "guest", watchVersion = 1,
    ))

    // A relay POST can take longer than the next button press. Launch replies
    // as children of the room collector so it can keep applying controls.
    private fun CoroutineScope.handleMessage(msg: SyncMessage) {
        if (msg.from == participantId || !seenIds.add("${msg.from}:${msg.id}")) return
        while (seenIds.size > 256) seenIds.remove(seenIds.first())
        val p = msg.payload
        if (msg.type != MessageType.BYE) moments.life(p.watchVersion == 1)

        when (msg.type) {
            MessageType.HELLO -> {
                _state.value = _state.value.copy(partnerName = p.name ?: "Partner", partnerPresent = true)
                moments.connectionChanged()
                // A new arrival has no playback position to send back yet.
                launch {
                    if (_state.value.contentUrl == null || awaitingLiveState) send(MessageType.STATE_REQ) else sendState()
                }
            }
            MessageType.BYE -> {
                _state.value = _state.value.copy(partnerPresent = false)
                moments.connectionChanged()
            }
            MessageType.URL -> {
                val url = p.url?.take(4096) ?: return
                if (url.startsWith("https://", true) || url.startsWith("http://", true)) {
                    val changed = url != state.value.contentUrl
                    applyContentUrl(url, fromPartner = true)
                    persistPlayback(force = true)
                    if (changed && p.playing == true) startQueuedPlayback()
                }
            }
            MessageType.PLAY, MessageType.PAUSE, MessageType.SEEK, MessageType.RATE -> {
                val pos = p.pos ?: return
                val receivedAt = now()
                val sentAt = localSendTime(msg, receivedAt)
                if (!acceptControl(sentAt)) return
                if (msg.type == MessageType.PLAY) resumeByChoice() else moments.cancelNext(false)
                if (msg.type == MessageType.PAUSE && p.reason == "offline") _state.value = state.value.copy(manualResume = true)
                val playing = when (msg.type) {
                    MessageType.PLAY -> true
                    MessageType.PAUSE -> false
                    else -> !state.value.manualResume && (p.playing ?: lastPlaying)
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
                if (!_state.value.localPlayer.hooked) pendingPlayback = PendingPlayback(target, playing, lastRate, now())
                val name = _state.value.partnerName ?: "Partner"
                showAction(when (msg.type) {
                    MessageType.PLAY -> "$name played the video"
                    MessageType.PAUSE -> "$name paused the video"
                    MessageType.SEEK -> "$name moved to ${positionLabel(target)}"
                    else -> "$name changed playback speed"
                })
                persistPlayback(force = true)
            }
            MessageType.PRESENCE -> Unit
            MessageType.HEARTBEAT, MessageType.BUFFERING -> if (!state.value.manualResume) handlePlayerReport(msg)
            MessageType.STATE_REQ -> launch { sendState() }
            MessageType.STATE -> {
                // Rejoining with a stale link or a playing snapshot cannot undo a
                // disconnect pause, replace newer content, or skip the missed scene.
                if (state.value.manualResume && p.playing == true && !manualSyncRequested) return
                if (p.reason == "manual" && state.value.contentUrl != null && p.url != state.value.contentUrl) return
                if (_state.value.roomRole == RoomRole.Host && _state.value.contentUrl != null && !awaitingLiveState && p.reason != "manual") return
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
                if (p.reason == "manual") _state.value = state.value.copy(manualResume = true)
                p.breakSeconds?.takeIf { it in 1..600 }?.let { moments.setBreak(it) }
                val playing = p.playing == true && !state.value.manualResume
                val target = pos + if (playing) receivedAt - sentAt else 0L
                recordControl(target, playing, local = false)
                lastRate = p.rate?.coerceIn(0.25f, 3f) ?: 1f
                player.send(PlayerCommand.SeekTo(target, playing))
                if (!_state.value.localPlayer.hooked) pendingPlayback = PendingPlayback(target, playing, lastRate, now())
                if (manualSyncRequested) {
                    manualSyncRequested = false
                    player.send(PlayerCommand.SetRate(lastRate))
                    showAction("Synced with partner")
                }
                persistPlayback(force = true)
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
            MessageType.TYPING -> {
                partnerTypingJob?.cancel()
                _state.value = _state.value.copy(partnerTyping = p.active == true)
                if (p.active == true) partnerTypingJob = launch {
                    delay(5_000)
                    _state.value = _state.value.copy(partnerTyping = false)
                }
            }
            MessageType.LIVE_REACTION -> {
                moments.reaction(p.emoji ?: return, "${msg.from}:${msg.id}", mine = false, heart = p.active == true)
            }
            MessageType.UP_NEXT -> moments.receiveNext(p, now() - localSendTime(msg, now()))
            MessageType.CANCEL_NEXT -> p.reason?.let { moments.cancelNext(false, it) }
            MessageType.BREAK -> {
                if (p.url != state.value.contentUrl || p.breakSeconds !in listOf(120, 300, 600)) return
                val time = now()
                val sentAt = localSendTime(msg, time)
                if (!acceptControl(sentAt)) return
                val pos = p.pos?.coerceAtLeast(0) ?: return
                recordControl(pos, false, local = false)
                player.send(PlayerCommand.PauseAt(pos))
                if (!state.value.localPlayer.hooked) pendingPlayback = PendingPlayback(pos, false, lastRate, time)
                moments.setBreak(checkNotNull(p.breakSeconds) - ((time - sentAt) / 1000).toInt())
            }
            MessageType.AGENT_READY, MessageType.SYNC_SUGGEST, MessageType.FOLLOW -> Unit
        }
    }

    private fun handlePlayerReport(msg: SyncMessage) {
        val receivedAt = now()
        val sentAt = localSendTime(msg, receivedAt)
        val p = msg.payload
        partnerPlayingAt = receivedAt.takeIf { p.playing == true && p.stalled != true }
        if (awaitingLiveState && _state.value.roomRole == RoomRole.Guest && p.pos != null && p.playing != null) {
            val playing = p.playing
            val target = (p.pos + if (playing) receivedAt - sentAt else 0L).coerceAtLeast(0L)
            recordControl(target, playing, local = false)
            if (p.rate != null) lastRate = p.rate.coerceIn(0.25f, 3f)
            player.send(PlayerCommand.SeekTo(target, playing))
            if (!_state.value.localPlayer.hooked) pendingPlayback = PendingPlayback(target, playing, lastRate, now())
            persistPlayback(force = true)
            return
        }
        // Neither an in-flight heartbeat nor an older stall may undo a control.
        if (sentAt <= (lastPositionAtMs ?: -1L) || sentAt <= (lastPeerReportAtMs ?: -1L)) return
        lastPeerReportAtMs = sentAt
        // The partner may still be paused while our PLAY is in transit, or
        // its site may have stopped the video locally. Only a room control
        // may pause this player. Ignore the conflicting position as well.
        if (p.playing == false && !_state.value.localPlayer.paused) {
            clearPartnerWait(resume = true)
            return
        }
        if (p.stalled == true && p.playing != false) {
            // An exhausted buffer on both phones warrants an earlier hold.
            // Missing measurements (including legacy clients) require confirmation.
            val previous = partnerStallAtMs
            partnerStallAtMs = receivedAt
            val state = _state.value
            val starved = (p.bufferMs ?: -1L) in 0L..250L && (state.localPlayer.bufferedMs ?: -1L) in 0L..1_500L
            if ((starved || previous != null && receivedAt - previous < SyncConstants.PRESENCE_TIMEOUT_MS) &&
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
