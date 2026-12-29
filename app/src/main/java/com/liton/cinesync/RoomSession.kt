package com.liton.cinesync

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.liton.cinesync.data.Profile
import com.liton.cinesync.data.PairedRoom
import com.liton.cinesync.data.ContinueFilm
import com.liton.cinesync.data.SettingsRepository
import com.liton.cinesync.sync.*
import com.liton.cinesync.sync.signaling.FirebaseConfig
import com.liton.cinesync.sync.signaling.FirebaseRoomTransport
import com.liton.cinesync.sync.signaling.RoomTransport
import com.liton.cinesync.sync.signaling.RoomRole
import com.liton.cinesync.sync.signaling.FirebaseBackend
import com.liton.cinesync.sync.signaling.TogetherStore
import com.liton.cinesync.sync.signaling.TogetherState
import com.liton.cinesync.sync.signaling.WatchMemory
import com.liton.cinesync.ui.LocalRoomTransport
import com.liton.cinesync.web.*
import com.liton.cinesync.push.PushWork
import com.liton.cinesync.push.PushNotifications
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** A room outlives an Activity: the service and UI observe the same engine and player. */
class RoomSession private constructor(context: Context, profile: Profile, transport: RoomTransport? = null) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val settings = SettingsRepository(app)
    val relayConfigured = FirebaseConfig.isConfigured(app)
    val player = PlayerWebView(app).apply { loadBlank() }
    val browser = PlayerWebView(app).apply { loadBlank() }
    private var displayName = profile.name.ifBlank { "Movie fan" }
    private val shared = if (transport == null && relayConfigured) TogetherStore(profile.participantId,
        { code, key -> PushWork.event(app, code, "invite", key) }) {
        FirebaseBackend.database(app)
    } else null
    private val visible = MutableStateFlow(true)
    private val _together = MutableStateFlow(TogetherState())
    val together = _together.asStateFlow()
    private val inviteHistory = app.getSharedPreferences("accepted-invites", Context.MODE_PRIVATE)
    internal var replyToken: String? = null
    val engine = SyncEngine(player,
        transport ?: if (relayConfigured) FirebaseRoomTransport(app, profile.participantId, { displayName }) else LocalRoomTransport(),
        scope, profile.participantId, displayName)
    var chatDraft by mutableStateOf("")
    var appVisible = true
        private set
    var chatNotifications = true
        private set
    private var networkCleanup: () -> Unit = {}

    init {
        player.onRendererLost = engine::rendererLost
        browser.onVisited = { url, name -> scope.launch { settings.rememberPage(url, name) } }
        scope.launch {
            settings.watchPreferences.distinctUntilChanged().collect { player.setWatchOptions(it.lowData, it.glow) }
        }
        observeMovies()
        player.setAgentListener(object : AgentEventListener {
            override fun onPlayerState(state: PlayerState) = engine.setPlayerState(state)
            override fun onAgentReady(hooks: Int) = Unit
            override fun onAgentMissing(reason: String) = engine.setManualMode(true)
            override fun onBuffering(stalled: Boolean) = Unit
            override fun onPlaybackBlocked(reason: String) = engine.showMessage("Tap the site's play button once, then use CineSync controls.")
            override fun onCinemaStatus(enabled: Boolean, available: Boolean) {
                if (enabled && available) engine.clearMessage("Waiting for a video player on this page…")
                else if (enabled) engine.showMessage("Waiting for a video player on this page…")
            }
            override fun onCinemaUnavailable(reason: String) = engine.showMessage("This page does not expose a video player to CineSync.")
            override fun onAgentLog(level: String, message: String) = Unit
        })
        scope.launch { settings.profile.collect { displayName = it.name.ifBlank { "Movie fan" }; engine.rename(displayName) } }
        scope.launch { settings.chatNotifications.collect { chatNotifications = it } }
        scope.launch {
            settings.adBlockMode.distinctUntilChanged().collect { mode ->
                player.setBuiltInBlocking(mode.filtersBuiltIn)
                browser.setBuiltInBlocking(mode.filtersBuiltIn)
                AdBlockController.apply(mode)
            }
        }
        scope.launch {
            while (isActive) {
                delay(1_500)
                if (engine.state.value.roomCode != null && engine.state.value.contentUrl != null) player.send(PlayerCommand.GetState)
            }
        }
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        fun refreshNetwork() {
            val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
            val available = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            scope.launch { engine.setNetworkAvailable(available) }
        }
        refreshNetwork()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = refreshNetwork()
            override fun onLost(network: Network) = refreshNetwork()
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = refreshNetwork()
        }
        connectivity.registerDefaultNetworkCallback(callback)
        networkCleanup = { connectivity.unregisterNetworkCallback(callback) }
    }

    private fun observeMovies() {
        scope.launch {
            engine.state.map { it.roomCode to it.contentUrl }.distinctUntilChanged().collectLatest { (code, url) ->
                if (code == null || url == null) return@collectLatest
                val started = System.currentTimeMillis()
                val key = "${started}_${java.util.UUID.randomUUID()}"
                var film: ContinueFilm? = null
                var seconds = 0L
                fun flush() {
                    val current = film ?: return
                    val record = WatchMemory(current.title, started, seconds)
                    scope.launch { settings.saveProgress(current) }
                    if (seconds >= 10 && shared != null) scope.launch {
                        runCatching { shared.remember(code, key, record) }
                            .onFailure { if (engine.state.value.roomCode == code) engine.showMessage("Could not save this moment.") }
                    }
                }
                try {
                    while (isActive) {
                        delay(1000)
                        val s = engine.state.value
                        val p = s.localPlayer
                        if (s.roomCode != code || s.contentUrl != url || !p.hooked || p.durationMs <= 0) continue
                        val host = s.roomRole == RoomRole.Host
                        val title = p.title?.takeIf { it.isNotBlank() } ?: android.net.Uri.parse(url).host.orEmpty()
                        val next = ContinueFilm(code, host, title, p.positionMs, p.durationMs)
                        if (film != next && (p.paused || film == null || p.ended)) scope.launch { settings.saveProgress(next) }
                        film = next
                        if (host && s.onlineTogether && !p.paused && !p.stalled && !s.waitingForPartner && engine.partnerPlaying()) {
                            seconds++
                            if (seconds == 10L || seconds % 30 == 0L) flush()
                        }
                        if (!p.paused && p.positionMs % 10_000 < 1_000L) settings.saveProgress(next)
                    }
                } finally { flush() }
            }
        }
        val remote = shared ?: return
        scope.launch {
            combine(engine.state.map { it.roomCode }.distinctUntilChanged(), settings.pairedRoom, visible) { active, pair, shown ->
                active ?: pair?.code?.takeIf { shown }
            }.distinctUntilChanged().collectLatest { code ->
                _together.value = TogetherState()
                if (code == null) return@collectLatest
                try {
                    remote.observe(code).collect { snapshot ->
                        val invite = snapshot.invite?.takeIf { it.sentAt > inviteHistory.getLong(code, 0L) }
                        _together.value = snapshot.copy(invite = invite)
                        MovieReminder.sync(app, code, snapshot.schedule)
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { _together.value = TogetherState(code, error = true) }
            }
        }
    }

    fun keepRoom(keep: Boolean) {
        val state = engine.state.value
        val code = state.roomCode ?: return
        if (keep && !state.onlineTogether) return
        scope.launch { settings.pair(if (keep) PairedRoom(code, state.roomRole == RoomRole.Host, state.partnerName ?: "Partner") else null) }
    }

    suspend fun sendInvite(code: String): Boolean = runCatching {
        checkNotNull(shared).invite(code, displayName)
    }.isSuccess

    suspend fun scheduleMovie(code: String, time: Long?): Boolean = runCatching {
        checkNotNull(shared).schedule(code, time)
        MovieReminder.sync(app, code, time)
    }.isSuccess

    fun startBackgroundConnection() {
        val snapshot = together.value
        if (snapshot.code == engine.state.value.roomCode && snapshot.code != null && snapshot.invite != null) {
            inviteHistory.edit().putLong(snapshot.code, snapshot.invite.sentAt).apply()
            _together.value = snapshot.copy(invite = null)
        }
        ContextCompat.startForegroundService(app, Intent(app, RoomService::class.java))
    }

    fun setVisible(visible: Boolean) {
        appVisible = visible
        this.visible.value = visible
        if (!visible) { engine.checkpoint(); engine.setTyping(false) }
        else RoomService.clearChatNotification(app)
        if (visible) PushNotifications.clear(app)
    }

    fun leave() {
        replyToken = null
        engine.leave()
        player.exitSiteFullscreen()
        player.loadBlank()
        player.setSiteVolumeMax(false)
        player.setCinemaMode(false)
        chatDraft = ""
        app.stopService(Intent(app, RoomService::class.java))
        RoomService.clearChatNotification(app)
    }

    companion object {
        var current: RoomSession? = null
            private set
        fun get(context: Context, profile: Profile): RoomSession = current ?: RoomSession(context, profile).also { current = it }
        /** Instrumentation supplies a local relay; it must never contact a real room. */
        internal fun useLocalRelay(context: Context, profile: Profile, transport: RoomTransport): RoomSession {
            current?.let { previous ->
                previous.leave(); previous.scope.cancel(); previous.networkCleanup()
                previous.player.destroy(); previous.browser.destroy()
            }
            return RoomSession(context, profile, transport).also { current = it }
        }
    }
}
