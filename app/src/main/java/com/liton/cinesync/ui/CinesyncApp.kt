package com.liton.cinesync.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liton.cinesync.data.AdBlockMode
import com.liton.cinesync.data.Profile
import com.liton.cinesync.data.RoomHistoryEntry
import com.liton.cinesync.data.SettingsRepository
import com.liton.cinesync.sync.PlayerCommand
import com.liton.cinesync.sync.PlayerState
import com.liton.cinesync.sync.SyncEngine
import com.liton.cinesync.sync.signaling.FirebaseConfig
import com.liton.cinesync.sync.signaling.FirebaseRoomTransport
import com.liton.cinesync.sync.signaling.RoomTransport
import com.liton.cinesync.ui.components.ChatMessage
import com.liton.cinesync.ui.screens.BrowserScreen
import com.liton.cinesync.ui.screens.HomeScreen
import com.liton.cinesync.ui.screens.NameSetupScreen
import com.liton.cinesync.ui.screens.RoomScreen
import com.liton.cinesync.ui.screens.SettingsScreen
import com.liton.cinesync.web.AgentEventListener
import com.liton.cinesync.web.AdBlockController
import com.liton.cinesync.web.PlayerWebView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class Screen { HOME, SETTINGS, ROOM, BROWSER }

private data class ActiveRoom(val code: String, val isHost: Boolean)

@Composable
fun CinesyncApp() {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val settings = remember { SettingsRepository(appContext) }

    // loaded == false means DataStore has not answered yet.
    val profile by remember { settings.profile }
        .collectAsStateWithLifecycle(initialValue = Profile(loaded = false, name = ""))
    val history by remember { settings.roomHistory }
        .collectAsStateWithLifecycle(initialValue = emptyList())

    // Keep the player WebView mounted in the Room across Browser navigation.
    // Browser uses its own view so choosing a page never detaches the active player.
    val playerWebView = remember {
        PlayerWebView(appContext).apply { loadBlank() }
    }
    val browserWebView = remember {
        PlayerWebView(appContext).apply { loadBlank() }
    }

    val displayName = profile.name.ifBlank { "Movie fan" }

    // The Firebase relay is used only when assets/firebase-config.json exists.
    // Without it the app keeps the honest single-device behaviour.
    val relayConfigured = remember { FirebaseConfig.isConfigured(appContext) }

    val engine = remember(displayName, relayConfigured) {
        val transport: RoomTransport = if (relayConfigured) {
            FirebaseRoomTransport(appContext) { displayName }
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
    // The room's zoom choice lives here so it survives a trip to the browser
    // and is cleared when the room is left.
    var roomOrientationLock by remember { mutableStateOf<Int?>(null) }
    // The room's current link is owned by SyncEngine so both a local pick and
    // one received from the partner drive the same UI state. Local writes only.
    var localContentUrl by remember { mutableStateOf<String?>(null) }
    val contentUrl = uiState.contentUrl ?: localContentUrl
    val chatMessages = remember { mutableStateListOf<ChatMessage>() }
    // The chat draft outlives the panel, so hiding the landscape rail or
    // visiting the browser does not discard a half-typed message.
    var chatDraft by rememberSaveable { mutableStateOf("") }
    var messageCounter by remember { mutableLongStateOf(0L) }

    // The in-page agent reports on media events only; when a site's own player is
    // used nothing arrives. Polling keeps the play/pause button's state fresh.
    LaunchedEffect(engine, screen, contentUrl) {
        if (screen == Screen.ROOM && contentUrl != null) {
            while (true) {
                delay(1_500)
                playerWebView.send(PlayerCommand.GetState)
            }
        }
    }

    // A link adopted from the partner gets the same treatment as a locally
    // picked one: cinema sizing and site volume, so both phones look and
    // sound identical without the guest touching anything.
    LaunchedEffect(screen, contentUrl) {
        if (screen == Screen.ROOM && contentUrl != null) {
            playerWebView.setSiteVolumeMax(true)
            playerWebView.setCinemaMode(true)
        }
    }

    // Chat lines arriving from the partner are appended to the same list the
    // local messages use, so the panel needs no separate remote state.
    LaunchedEffect(engine) {
        engine.incomingChat.collect { incoming ->
            chatMessages.add(
                ChatMessage(
                    id = messageCounter++,
                    text = incoming.text,
                    mine = false,
                    timestamp = System.currentTimeMillis(),
                )
            )
        }
    }

    val leaveRoom = {
        roomOrientationLock = null
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER
        playerWebView.exitSiteFullscreen()
        engine.leave()
        playerWebView.setSiteVolumeMax(false)
        playerWebView.setCinemaMode(false)
        activeRoom = null
        localContentUrl = null
        chatMessages.clear()
        chatDraft = ""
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
                    settings.recordRoom(code, wasHost = true)
                    activeRoom = ActiveRoom(code, isHost = true)
                    localContentUrl = null
                    screen = Screen.ROOM
                }
            },
            onJoinRoom = { code ->
                if (code.isNotBlank()) {
                    scope.launch {
                        engine.joinRoom(code)
                        settings.recordRoom(code, wasHost = false)
                        activeRoom = ActiveRoom(code, isHost = false)
                        localContentUrl = null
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
                    localContentUrl = null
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
                    partnerPresent = uiState.partnerPresent,
                    partnerName = uiState.partnerName,
                    relayReady = relayConfigured,
                    orientationLock = roomOrientationLock,
                    onOrientationLockChange = { roomOrientationLock = it },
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
                    chatDraft = chatDraft,
                    onChatDraftChange = { chatDraft = it },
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
                localContentUrl = url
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
