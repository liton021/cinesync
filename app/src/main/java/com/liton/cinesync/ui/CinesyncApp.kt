package com.liton.cinesync.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.liton.cinesync.R
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liton.cinesync.MainActivity
import com.liton.cinesync.RoomSession
import com.liton.cinesync.data.AdBlockMode
import com.liton.cinesync.data.ChatWidth
import com.liton.cinesync.data.SettingsRepository
import com.liton.cinesync.data.WatchPreferences
import com.liton.cinesync.sync.signaling.RoomRole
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
    val films by remember { settings.continueFilms }.collectAsStateWithLifecycle(initialValue = emptyList())
    val pair by remember { settings.pairedRoom }.collectAsStateWithLifecycle(initialValue = null)
    val watch by remember { settings.watchPreferences }.collectAsStateWithLifecycle(initialValue = WatchPreferences())
    val together by session.together.collectAsStateWithLifecycle()
    val changeOptions: (WatchPreferences) -> Unit = { options -> scope.launch { settings.setWatchPreferences(options) } }
    var screen by remember { mutableStateOf(if (engine.state.value.roomCode == null) Screen.HOME else Screen.ROOM) }
    var orientationLock by remember { mutableStateOf<Int?>(null) }
    val inPip = main?.roomPip == true
    val incoming = main?.sharedLink
    LaunchedEffect(incoming, main?.reminderRoom, main?.pushRoom) {
        val target = main?.pushRoom ?: main?.reminderRoom
        if (incoming != null || target != null) screen = if (uiState.roomCode != null) Screen.ROOM else Screen.HOME
        if (uiState.roomCode != null && target != null) {
            engine.showMessage(if (target == uiState.roomCode) context.getString(R.string.night_now)
                else context.getString(R.string.night_other_room, target))
            main?.consumeReminder()
            main?.consumePush()
        }
    }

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
    if (screen == Screen.ROOM && main != null && incoming != null && !inPip) {
        AlertDialog(onDismissRequest = { main.consumeLink() }, title = { Text(stringResource(R.string.watch_link)) },
            text = { Text(incoming, maxLines = 4, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
            confirmButton = { TextButton(onClick = { engine.loadUrl(incoming); main.consumeLink() },
                enabled = uiState.isConnected && uiState.networkAvailable) { Text(stringResource(R.string.open_in_room)) } },
            dismissButton = { Column {
                TextButton(onClick = { engine.addToQueue(incoming, ""); main.consumeLink() },
                    enabled = uiState.isConnected && uiState.networkAvailable && !uiState.queueBusy) { Text(stringResource(R.string.add_queue)) }
                TextButton(onClick = { main.consumeLink() }) { Text(stringResource(R.string.cancel_action)) }
            } })
    }
    when (screen) {
        Screen.HOME -> HomeScreen(profile.name, history, onOpenSettings = { screen = Screen.SETTINGS },
            films = films, pair = pair, together = together, onInvite = session::sendInvite,
            onForget = { scope.launch { settings.pair(null) } }, pendingLink = incoming,
            onDiscardLink = { main?.consumeLink() }, reminder = main?.pushRoom ?: main?.reminderRoom,
            onDismissReminder = { main?.consumeReminder(); main?.consumePush() },
            onOpenRoom = { code, asHost ->
                val paused = main?.pushRoom == code
                val result = if (asHost) engine.createRoom(code, startPaused = paused) else engine.joinRoom(code, startPaused = paused)
                result.onSuccess {
                    settings.recordRoom(code, wasHost = engine.state.value.roomRole == RoomRole.Host)
                    main?.consumePush()
                    if (main?.reminderRoom == code) main.consumeReminder()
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
            watch = watch, onWatchChange = changeOptions,
            chatNotifications = notifications, onChatNotificationsChange = { enabled ->
                scope.launch { settings.setChatNotifications(enabled) }
                if (enabled) main?.requestRoomNotifications(explicit = true)
            })
        Screen.ROOM -> uiState.roomCode?.let { code ->
            RoomScreen(roomCode = code, webView = player, playerState = uiState.localPlayer,
                session = session, watch = watch, watchState = uiState, together = together, paired = pair?.code == code,
                onWatchChange = changeOptions, showingShare = incoming != null,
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
        Screen.BROWSER -> {
            val favourites by remember { settings.favourites }.collectAsStateWithLifecycle(initialValue = emptyList())
            val browsing by remember { settings.browsing }.collectAsStateWithLifecycle(initialValue = emptyList())
            BrowserScreen(session.browser, uiState.contentUrl.orEmpty(), favourites = favourites, history = browsing,
            onFavourite = { url, title -> scope.launch { settings.rememberPage(url, title, favourite = true) } },
            onClearHistory = { scope.launch { settings.clearBrowsing(); session.browser.webView().clearHistory() } },
            onBackToRoom = { screen = Screen.ROOM }, onOpenInPlayer = { url ->
                player.setSiteVolumeMax(true)
                player.setCinemaMode(true)
                engine.loadUrl(url)
                screen = Screen.ROOM
            })
        }
    }
}
