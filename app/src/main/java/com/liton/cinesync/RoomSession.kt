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
import com.liton.cinesync.data.SettingsRepository
import com.liton.cinesync.sync.*
import com.liton.cinesync.sync.signaling.FirebaseConfig
import com.liton.cinesync.sync.signaling.FirebaseRoomTransport
import com.liton.cinesync.sync.signaling.RoomTransport
import com.liton.cinesync.ui.LocalRoomTransport
import com.liton.cinesync.web.*
import kotlinx.coroutines.*

/** A room outlives an Activity: the service and UI observe the same engine and player. */
class RoomSession private constructor(context: Context, profile: Profile, transport: RoomTransport? = null) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val settings = SettingsRepository(app)
    val relayConfigured = FirebaseConfig.isConfigured(app)
    val player = PlayerWebView(app).apply { loadBlank() }
    val browser = PlayerWebView(app).apply { loadBlank() }
    private var displayName = profile.name.ifBlank { "Movie fan" }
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
            settings.adBlockMode.collect { mode ->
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

    fun startBackgroundConnection() {
        ContextCompat.startForegroundService(app, Intent(app, RoomService::class.java))
    }

    fun setVisible(visible: Boolean) {
        appVisible = visible
        if (!visible) { engine.checkpoint(); engine.setTyping(false) }
        else RoomService.clearChatNotification(app)
    }

    fun leave() {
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
