package dev.cinesync.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.cinesync.data.AdBlockMode
import dev.cinesync.data.RoomHistoryEntry
import dev.cinesync.data.SettingsRepository
import dev.cinesync.sync.PlayerCommand
import dev.cinesync.sync.PlayerState
import dev.cinesync.sync.SyncEngine
import dev.cinesync.sync.signaling.FirebaseConfig
import dev.cinesync.sync.signaling.FirebaseRoomTransport
import dev.cinesync.sync.signaling.RoomTransport
import dev.cinesync.ui.components.ChatMessage
import dev.cinesync.ui.screens.BrowserScreen
import dev.cinesync.ui.screens.HomeScreen
import dev.cinesync.ui.screens.NameSetupScreen
import dev.cinesync.ui.screens.RoomScreen
import dev.cinesync.ui.screens.SettingsScreen
import dev.cinesync.web.AgentEventListener
import dev.cinesync.web.AdBlockController
import dev.cinesync.web.PlayerWebView
import kotlinx.coroutines.launch

private enum class Screen { HOME, SETTINGS, ROOM, BROWSER }

private data class ActiveRoom(val code: String, val isHost: Boolean)

@Composable
fun CinesyncApp() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val settings = remember { SettingsRepository(context) }

    // loaded == false means DataStore has not answered yet.
    val profile by remember { settings.profile }
        .collectAsStateWithLifecycle(initialValue = dev.cinesync.data.Profile(loaded = false, name = ""))
    val history by remember { settings.roomHistory }
        .collectAsStateWithLifecycle(initialValue = emptyList())

    // Keep the player WebView mounted in the Room across Browser navigation.
    // Browser uses its own view so choosing a page never detaches the active player.
    val playerWebView = remember {
        PlayerWebView(context).apply { loadBlank() }
    }
    val browserWebView = remember {
        PlayerWebView(context).apply { loadBlank() }
    }

    val displayName = profile.name.ifBlank { "Movie fan" }

    // The Firebase relay is used only when assets/firebase-config.json exists.
    // Without it the app keeps the honest single-device behaviour.
    val relayConfigured = remember { FirebaseConfig.isConfigured(context) }

    val engine = remember(displayName, relayConfigured) {
        val transport: RoomTransport = if (relayConfigured) {
            FirebaseRoomTransport(context) { displayName }
        } else {
            LocalRoomTransport()
        }
        SyncEngine(
            player = playerWebView,
            transport = transport,
            scope = scope,
            displayName = displayName,
        )
    }

    val uiState by engine.state.collectAsStateWithLifecycle()

    val adBlockMode by remember { settings.adBlockMode }
        .collectAsStateWithLifecycle(initialValue = AdBlockMode.OFF)

    // Built-in filtering is per WebView; DNS-backed modes re-point every WebView
    // in the process at the loopback DoH proxy (see AdBlockController).
    LaunchedEffect(adBlockMode) {
        playerWebView.setBuiltInBlocking(adBlockMode.filtersBuiltIn)
        browserWebView.setBuiltInBlocking(adBlockMode.filtersBuiltIn)
        AdBlockController.apply(adBlockMode)
    }

    DisposableEffect(Unit) {
        onDispose { AdBlockController.shutdown() }
    }

    var screen by remember { mutableStateOf(Screen.HOME) }
    var activeRoom by remember { mutableStateOf<ActiveRoom?>(null) }
    var contentUrl by remember { mutableStateOf<String?>(null) }
    val chatMessages = remember { mutableStateListOf<ChatMessage>() }
    var messageCounter by remember { mutableLongStateOf(0L) }
    var relayWarningShown by remember { mutableStateOf(false) }

    // Says once per launch that rooms are device-local until a relay is configured.
    val warnIfNoRelay = {
        if (!relayConfigured && !relayWarningShown) {
            relayWarningShown = true
            engine.showMessage("No relay configured yet — this room only exists on this phone.")
        }
    }

    val leaveRoom = {
        engine.leave()
        playerWebView.setSiteVolumeMax(false)
        playerWebView.setCinemaMode(false)
        activeRoom = null
        contentUrl = null
        chatMessages.clear()
        screen = Screen.HOME
    }

    // The Browser and player use separate WebViews. Cancelling browser browsing
    // returns to the existing player session without replacing its URL/state.
    val returnToRoomFromBrowser = {
        screen = Screen.ROOM
    }

    BackHandler(enabled = screen != Screen.HOME) {
        when (screen) {
            Screen.BROWSER -> returnToRoomFromBrowser()
            Screen.SETTINGS -> screen = Screen.HOME
            Screen.ROOM -> leaveRoom()
            Screen.HOME -> Unit
        }
    }

    DisposableEffect(playerWebView, browserWebView) {
        playerWebView.setAgentListener(object : AgentEventListener {
            override fun onPlayerState(state: PlayerState) = engine.setPlayerState(state)
            override fun onAgentReady(hooks: Int) = Unit
            override fun onAgentMissing(reason: String) = engine.setManualMode(true)
            override fun onBuffering(stalled: Boolean) = Unit
            override fun onPlaybackBlocked(reason: String) = engine.showMessage(
                "This site's player blocked playback. Tap the player's play button once, then use Cinesync controls."
            )
            override fun onCinemaStatus(enabled: Boolean, available: Boolean) {
                if (enabled && !available) {
                    engine.showMessage("Waiting for a video player on this page…")
                }
            }
            override fun onCinemaUnavailable(reason: String) = engine.showMessage(
                "This page does not expose a video player to Cinesync. Use the site's own fullscreen button."
            )
            override fun onAgentLog(level: String, message: String) = Unit
        })
        browserWebView.setAgentListener(object : AgentEventListener {
            override fun onPlayerState(state: PlayerState) = Unit
            override fun onAgentReady(hooks: Int) = Unit
            override fun onAgentMissing(reason: String) = Unit
            override fun onBuffering(stalled: Boolean) = Unit
            override fun onPlaybackBlocked(reason: String) = Unit
            override fun onCinemaStatus(enabled: Boolean, available: Boolean) = Unit
            override fun onCinemaUnavailable(reason: String) = Unit
            override fun onAgentLog(level: String, message: String) = Unit
        })
        onDispose {
            playerWebView.setAgentListener(null)
            browserWebView.setAgentListener(null)
            playerWebView.destroy()
            browserWebView.destroy()
        }
    }

    // ── Name setup on first launch ────────────────────────────────────────
    if (!profile.loaded) return
    if (profile.name.isEmpty()) {
        NameSetupScreen(onSave = { name ->
            scope.launch { settings.setDisplayName(name) }
        })
        return
    }

    when (screen) {
        Screen.HOME -> HomeScreen(
            displayName = profile.name,
            history = history,
            onOpenSettings = { screen = Screen.SETTINGS },
            onCreateRoom = {
                val code = generateRoomCode()
                scope.launch {
                    engine.createRoom(code)
                    warnIfNoRelay()
                    settings.recordRoom(code, wasHost = true)
                    activeRoom = ActiveRoom(code, isHost = true)
                    contentUrl = null
                    screen = Screen.ROOM
                }
            },
            onJoinRoom = { code ->
                if (code.isNotBlank()) {
                    scope.launch {
                        engine.joinRoom(code)
                        warnIfNoRelay()
                        settings.recordRoom(code, wasHost = false)
                        activeRoom = ActiveRoom(code, isHost = false)
                        contentUrl = null
                        screen = Screen.ROOM
                    }
                }
            },
            onOpenHistoryRoom = { entry: RoomHistoryEntry ->
                scope.launch {
                    if (entry.wasHost) {
                        engine.createRoom(entry.code)
                    } else {
                        engine.joinRoom(entry.code)
                    }
                    activeRoom = ActiveRoom(entry.code, entry.wasHost)
                    contentUrl = null
                    screen = Screen.ROOM
                }
            },
        )

        Screen.SETTINGS -> SettingsScreen(
            displayName = profile.name,
            adBlockMode = adBlockMode,
            onBack = { screen = Screen.HOME },
            onRename = { newName ->
                scope.launch {
                    settings.setDisplayName(newName)
                }
            },
            onAdBlockModeChange = { mode ->
                scope.launch {
                    settings.setAdBlockMode(mode)
                }
            },
        )

        Screen.ROOM -> {
            val room = activeRoom
            if (room == null) {
                screen = Screen.HOME
            } else {
                RoomScreen(
                    roomCode = room.code,
                    webView = playerWebView,
                    playerState = uiState.localPlayer,
                    hasContent = contentUrl != null,
                    statusMessage = uiState.toast,
                    chatMessages = chatMessages,
                    onBack = leaveRoom,
                    onOpenBrowser = { screen = Screen.BROWSER },
                    onTogglePlay = {
                        val state = uiState.localPlayer
                        if (state.paused) engine.onLocalPlay(state.positionMs)
                        else engine.onLocalPause(state.positionMs)
                    },
                    onSeekBy = { deltaMs ->
                        val state = uiState.localPlayer
                        val target = (state.positionMs + deltaMs).coerceAtLeast(0L)
                        engine.onLocalSeek(target, !state.paused)
                    },
                    onSendChat = { text ->
                        chatMessages.add(
                            ChatMessage(
                                id = messageCounter++,
                                text = text,
                                mine = true,
                                timestamp = System.currentTimeMillis(),
                            )
                        )
                        engine.sendChat(text)
                    },
                )
            }
        }

        Screen.BROWSER -> BrowserScreen(
            webView = browserWebView,
            initialUrl = contentUrl.orEmpty(),
            onBackToRoom = returnToRoomFromBrowser,
            onOpenInPlayer = { url ->
                contentUrl = url
                playerWebView.setSiteVolumeMax(true)
                playerWebView.setCinemaMode(true)
                engine.loadUrl(url)
                screen = Screen.ROOM
            },
        )
    }
}

/** 6 characters from an unambiguous alphabet (no 0/O or 1/I confusion). */
private fun generateRoomCode(): String {
    val alphabet = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    return (1..6).map { alphabet.random() }.joinToString("")
}
