package com.liton.cinesync.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liton.cinesync.MainActivity
import com.liton.cinesync.RoomSession
import com.liton.cinesync.data.AdBlockMode
import com.liton.cinesync.data.ChatWidth
import com.liton.cinesync.data.SettingsRepository
import com.liton.cinesync.ui.screens.*
import kotlinx.coroutines.launch

private enum class Screen { HOME, SETTINGS, ROOM, BROWSER }

@Composable
fun CinesyncApp() {
    val context = LocalContext.current
    val activity = context as? Activity
    val main = activity as? MainActivity
    val scope = rememberCoroutineScope()
    val settings = remember { SettingsRepository(context.applicationContext) }
    val profile = remember { settings.profile }.collectAsStateWithLifecycle(initialValue = null).value ?: return
    val history by remember { settings.roomHistory }.collectAsStateWithLifecycle(initialValue = emptyList())
    val adBlockMode by remember { settings.adBlockMode }.collectAsStateWithLifecycle(initialValue = AdBlockMode.OFF)
    val chatWidth by remember { settings.chatWidth }.collectAsStateWithLifecycle(initialValue = ChatWidth.NORMAL)
    val notifications by remember { settings.chatNotifications }.collectAsStateWithLifecycle(initialValue = true)
    val session = remember(profile.participantId) { RoomSession.get(context.applicationContext, profile) }
    val engine = session.engine
    val player = session.player
    val uiState by engine.state.collectAsStateWithLifecycle()
    var screen by remember { mutableStateOf(if (engine.state.value.roomCode == null) Screen.HOME else Screen.ROOM) }
    var orientationLock by remember { mutableStateOf<Int?>(null) }
    val inPip = main?.roomPip == true

    LaunchedEffect(main?.openRoomRequest) {
        if (engine.state.value.roomCode != null) screen = Screen.ROOM
    }
    LaunchedEffect(screen, uiState.contentUrl) {
        if (screen == Screen.ROOM && uiState.contentUrl != null) {
            player.setSiteVolumeMax(true)
            player.setCinemaMode(true)
        }
        if (screen != Screen.ROOM) engine.setTyping(false)
    }
    LaunchedEffect(screen, uiState.contentUrl, uiState.localPlayer.paused, uiState.localPlayer.hooked) {
        main?.configureRoomPip(screen == Screen.ROOM && uiState.contentUrl != null && uiState.localPlayer.hooked,
            uiState.localPlayer.paused)
    }
    val leaveRoom = {
        orientationLock = null
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER
        session.leave()
        screen = Screen.HOME
    }
    BackHandler(enabled = screen == Screen.BROWSER || screen == Screen.SETTINGS) {
        screen = if (screen == Screen.BROWSER) Screen.ROOM else Screen.HOME
    }

    if (profile.name.isEmpty()) {
        NameSetupScreen { name -> scope.launch { settings.setDisplayName(name) } }
        return
    }
    when (screen) {
        Screen.HOME -> HomeScreen(profile.name, history, onOpenSettings = { screen = Screen.SETTINGS },
            onOpenRoom = { code, asHost ->
                val result = if (asHost) engine.createRoom(code) else engine.joinRoom(code)
                result.onSuccess {
                    settings.recordRoom(code, wasHost = asHost)
                    screen = Screen.ROOM
                    if (notifications) main?.requestRoomNotifications()
                    runCatching { session.startBackgroundConnection() }.onFailure {
                        engine.showMessage("Background connection is unavailable. Keep CineSync open to receive messages.")
                    }
                }
                result
            })
        Screen.SETTINGS -> SettingsScreen(displayName = profile.name, adBlockMode = adBlockMode,
            onBack = { screen = Screen.HOME }, onRename = { name -> scope.launch { settings.setDisplayName(name) } },
            onAdBlockModeChange = { mode -> scope.launch { settings.setAdBlockMode(mode) } },
            chatWidth = chatWidth, onChatWidthChange = { width -> scope.launch { settings.setChatWidth(width) } },
            chatNotifications = notifications, onChatNotificationsChange = { enabled ->
                scope.launch { settings.setChatNotifications(enabled) }
                if (enabled) main?.requestRoomNotifications(explicit = true)
            })
        Screen.ROOM -> uiState.roomCode?.let { code ->
            RoomScreen(roomCode = code, webView = player, playerState = uiState.localPlayer,
                hasContent = uiState.contentUrl != null,
                statusMessage = if (uiState.waitingForPartner) "Waiting for partner’s video" else uiState.toast,
                chatMessages = uiState.chatMessages, partnerPresent = uiState.partnerPresent,
                partnerName = uiState.partnerName, relayReady = session.relayConfigured,
                orientationLock = orientationLock, onOrientationLockChange = { orientationLock = it },
                onBack = leaveRoom, onOpenBrowser = { screen = Screen.BROWSER },
                onTogglePlay = engine::togglePlayback, onSeekBy = engine::seekBy, onSeekTo = engine::seekTo,
                chatDraft = session.chatDraft, onChatDraftChange = { session.chatDraft = it; engine.setTyping(it.isNotBlank()) },
                onSendChat = { engine.sendChat(it) }, unreadChatCount = uiState.unreadChatCount,
                onChatRead = engine::markChatRead, onRetryChat = engine::retryChat,
                onMessagesVisible = engine::markMessagesSeen, onSendReply = { text, reply -> engine.sendChat(text, reply) },
                onReact = engine::reactToChat, partnerTyping = uiState.partnerTyping,
                connectionStatus = uiState.connectionStatus, networkAvailable = uiState.networkAvailable,
                actionHint = uiState.actionHint, onSyncNow = engine::syncNow,
                canSyncNow = !uiState.waitingForPartner,
                queueItems = uiState.queue, queueBusy = uiState.queueBusy, queueError = uiState.queueError,
                onAddToQueue = engine::addToQueue, onRemoveFromQueue = engine::removeFromQueue,
                onPlayQueued = engine::playQueuedItem, chatWidth = chatWidth,
                onChatWidthChange = { width -> scope.launch { settings.setChatWidth(width) } },
                canEnterPip = main?.pipSupported == true, onEnterPip = { main?.enterRoomPip() }, inPictureInPicture = inPip,
                onStopTyping = { engine.setTyping(false) })
        }
        Screen.BROWSER -> BrowserScreen(session.browser, uiState.contentUrl.orEmpty(),
            onBackToRoom = { screen = Screen.ROOM }, onOpenInPlayer = { url ->
                player.setSiteVolumeMax(true)
                player.setCinemaMode(true)
                engine.loadUrl(url)
                screen = Screen.ROOM
            })
    }
}
