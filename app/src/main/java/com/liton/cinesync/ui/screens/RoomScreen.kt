package com.liton.cinesync.ui.screens

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.QueuePlayNext
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.automirrored.rounded.ViewSidebar
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.liton.cinesync.R
import com.liton.cinesync.MainActivity
import com.liton.cinesync.RoomSession
import com.liton.cinesync.data.ChatWidth
import com.liton.cinesync.data.WatchPreferences
import com.liton.cinesync.sync.SyncUiState
import com.liton.cinesync.sync.LIVE_REACTIONS
import com.liton.cinesync.sync.signaling.TogetherState
import com.liton.cinesync.sync.ChatReply
import com.liton.cinesync.sync.QueueItem
import com.liton.cinesync.sync.roomConnectionLabel
import com.liton.cinesync.sync.signaling.ConnectionStatus
import com.liton.cinesync.sync.ChatMessage
import com.liton.cinesync.sync.PlayerState
import com.liton.cinesync.ui.ScreenShape
import com.liton.cinesync.ui.components.ChatPanel
import com.liton.cinesync.ui.components.PlaybackTimeline
import com.liton.cinesync.ui.components.TransportButtons
import com.liton.cinesync.ui.components.RoomQueueSheet
import com.liton.cinesync.ui.theme.*
import com.liton.cinesync.web.PlayerWebView
import kotlinx.coroutines.delay

/**
 * The room, in two shapes.
 *
 * **Single pane** (taller than wide) — a 16:9 video with room actions and
 * playback controls over the picture. Chat fills all the remaining space.
 *
 * **Two pane** (wider than tall, i.e. landscape or a wide window) — system bars
 * are hidden, the video fills the window, the controller floats over the
 * picture, and the chat becomes a side rail. The overlay controls fade out
 * after three idle seconds and a tap on the picture
 * brings them back. Nothing is cropped or stretched: the page keeps its own
 * aspect ratio inside the pane.
 *
 * The shape comes from the window size, not the rotation flag, so split-screen
 * and freeform windows behave sensibly as well.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoomScreen(
    roomCode: String,
    webView: PlayerWebView,
    playerState: PlayerState,
    hasContent: Boolean,
    statusMessage: String?,
    chatMessages: List<ChatMessage>,
    partnerPresent: Boolean,
    partnerName: String?,
    relayReady: Boolean,
    orientationLock: Int?,
    onOrientationLockChange: (Int?) -> Unit,
    onBack: () -> Unit,
    onOpenBrowser: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onSeekTo: (Long) -> Unit,
    chatDraft: String,
    onChatDraftChange: (String) -> Unit,
    onSendChat: (String) -> Unit,
    unreadChatCount: Int = 0,
    onChatRead: () -> Unit = {},
    onRetryChat: (String) -> Unit = {},
    onMessagesVisible: (Set<String>) -> Unit = {},
    onSendReply: ((String, ChatReply?) -> Unit)? = null,
    onReact: (String, String) -> Unit = { _, _ -> },
    partnerTyping: Boolean = false,
    connectionStatus: ConnectionStatus = ConnectionStatus.CONNECTED,
    networkAvailable: Boolean = true,
    actionHint: String? = null,
    onSyncNow: () -> Unit = {},
    canSyncNow: Boolean = true,
    queueItems: List<QueueItem> = emptyList(),
    queueBusy: Boolean = false,
    queueError: String? = null,
    onAddToQueue: (String, String) -> Unit = { _, _ -> },
    onRemoveFromQueue: (String) -> Unit = {},
    onPlayQueued: (String) -> Unit = {},
    chatWidth: ChatWidth = ChatWidth.NORMAL,
    onChatWidthChange: (ChatWidth) -> Unit = {},
    canEnterPip: Boolean = false,
    onEnterPip: () -> Unit = {},
    inPictureInPicture: Boolean = false,
    onStopTyping: () -> Unit = {},
    session: RoomSession? = null,
    watchState: SyncUiState = SyncUiState(),
    watch: WatchPreferences = WatchPreferences(),
    onWatchChange: (WatchPreferences) -> Unit = {},
    together: TogetherState = TogetherState(),
    paired: Boolean = false,
    showingShare: Boolean = false,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val clipboard = LocalClipboardManager.current
    val focus = LocalFocusManager.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var copied by remember { mutableStateOf(false) }
    var confirmLeave by rememberSaveable(roomCode) { mutableStateOf(false) }
    var showQueue by rememberSaveable(roomCode) { mutableStateOf(false) }
    var roomMenuOpen by remember { mutableStateOf(false) }
    var chooseChatWidth by remember { mutableStateOf(false) }
    var showOptions by remember { mutableStateOf(false) }
    var showNight by remember { mutableStateOf(false) }
    val toolsOpen = showOptions || showNight || showingShare
    val engine = session?.engine
    val onEdit: (suspend (String, String) -> Boolean)? = if (engine != null) engine::editChat else null
    val onSticker: ((String, ChatReply?) -> Unit)? = if (engine != null) engine::sendSticker else null
    val onLive: ((String, Boolean) -> Unit)? = if (engine != null && networkAvailable && connectionStatus == ConnectionStatus.CONNECTED) engine::sendReaction else null
    val tint = playerState.ambientRgb?.takeIf { watch.glow && !inPictureInPicture }
    val ambient by animateColorAsState(tint?.let { Color(it or 0xff000000.toInt()) } ?: Color.Transparent,
        animationSpec = tween(700), label = "Ambient movie light")
    var chatResumed by remember { mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            chatResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val configuration = LocalConfiguration.current
    // Hysteresis: the wide layout hides the system bars, which makes the window
    // taller. A plain "wider than tall" test would then flip back and forth.
    var isWide by remember {
        mutableStateOf(ScreenShape.isWide(configuration.screenWidthDp, configuration.screenHeightDp))
    }
    LaunchedEffect(configuration.screenWidthDp, configuration.screenHeightDp) {
        isWide = ScreenShape.useWideLayout(
            configuration.screenWidthDp,
            configuration.screenHeightDp,
            wasWide = isWide,
        )
    }
    val fullscreen = when (orientationLock) {
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE -> true
        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT -> false
        else -> isWide
    }
    val shareCode = {
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "Join my CineSync room with code $roomCode")
        }
        context.startActivity(Intent.createChooser(share, "Share room code"))
    }

    var chatOpen by remember(fullscreen) { mutableStateOf(false) }
    val copyCode = {
        clipboard.setText(AnnotatedString(roomCode))
        copied = true
    }

    // The page's own fullscreen player (its fullscreen button, not ours).
    var siteFullscreen by remember { mutableStateOf(webView.isShowingSiteFullscreen()) }
    val chatVisible = !inPictureInPicture && !siteFullscreen && (!fullscreen || chatOpen)
    val readEnabled = chatResumed && !inPictureInPicture && !confirmLeave && !showQueue && !chooseChatWidth && !roomMenuOpen && !toolsOpen
    val connected = networkAvailable && connectionStatus == ConnectionStatus.CONNECTED
    val connectionLabel = if (!relayReady) "On this phone only" else roomConnectionLabel(connectionStatus, networkAvailable, partnerPresent, partnerName)
    LaunchedEffect(chatVisible, readEnabled) {
        if (!chatVisible || !readEnabled) onStopTyping()
    }

    DisposableEffect(webView) {
        webView.onWebFullscreenChanged = { active -> siteFullscreen = active }
        onDispose {
            webView.onWebFullscreenChanged = null
            // The WebView outlives this screen, so never leave it stuck showing
            // the page's fullscreen view for the next screen to inherit.
            webView.exitSiteFullscreen()
        }
    }

    // One place decides the requested orientation: the page's own fullscreen
    // always wants landscape, an explicit zoom choice wins next, and otherwise
    // the device's own setting applies.
    LaunchedEffect(siteFullscreen, orientationLock, activity, inPictureInPicture) {
        activity?.requestedOrientation = when {
            inPictureInPicture -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            siteFullscreen -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> orientationLock ?: ActivityInfo.SCREEN_ORIENTATION_USER
        }
    }

    fun toggleOrientation() {
        focus.clearFocus()
        onOrientationLockChange(
            if (fullscreen) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
        )
    }

    fun requestLeave() {
        focus.clearFocus()
        confirmLeave = true
    }

    // Leave the innermost layer first, and confirm before ending the room.
    BackHandler(enabled = !inPictureInPicture) {
        when {
            siteFullscreen -> webView.exitSiteFullscreen()
            fullscreen && chatOpen -> chatOpen = false
            fullscreen -> toggleOrientation()
            else -> requestLeave()
        }
    }

    // Give the picture the whole screen in the wide layout (and always during
    // the page's own fullscreen). Re-applied on resume, because some devices
    // restore the system bars after an app switch.
    DisposableEffect(fullscreen, siteFullscreen, activity, view, lifecycleOwner, inPictureInPicture) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        fun applySystemBars() {
            if (controller == null) return
            if (inPictureInPicture) return
            if (fullscreen || siteFullscreen) {
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        applySystemBars()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) applySystemBars()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        // A movie is exactly the case where the display must not fall asleep.
        view.keepScreenOn = !inPictureInPicture
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            view.keepScreenOn = false
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1_500)
            copied = false
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = Ink) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val portrait = !inPictureInPicture && !fullscreen && !siteFullscreen
            val videoHeight = minOf(maxWidth * (9f / 16f), maxHeight * .45f)
            val width = maxWidth.value.toInt()
            val railWidth = minOf(maxWidth, ScreenShape.chatRailWidthDp(width, chatWidth).dp)
            val railOpen = fullscreen && chatVisible
            val rail by animateDpAsState(if (railOpen) railWidth else 0.dp, tween(190), label = "Chat width")
            // Animate only the rail. Resizing the web page on every frame also
            // makes some adaptive players reconsider quality on every frame.
            val videoSize = when {
                inPictureInPicture -> Modifier.fillMaxSize()
                portrait -> Modifier.height(videoHeight).aspectRatio(16f / 9f)
                railOpen && watch.chatOpacity == 100 && ScreenShape.canSplitChat(width, chatWidth) -> Modifier.fillMaxSize().absolutePadding(left = railWidth)
                else -> Modifier.fillMaxSize()
            }
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                // This AndroidView must stay at one composition site. Moving even
                // the same WebView between parents can hide the document and
                // pause its media. Only the bounds and the overlays change.
                Box(videoSize.background(Color.Black).testTag("room-video").onGloballyPositioned { coordinates ->
                    val bounds = coordinates.boundsInWindow()
                    (activity as? MainActivity)?.pipSourceBounds = android.graphics.Rect(bounds.left.toInt(), bounds.top.toInt(), bounds.right.toInt(), bounds.bottom.toInt())
                }) {
                    AndroidView(
                        factory = { webView }, modifier = Modifier.fillMaxSize(), onReset = null,
                        // The app reuses this view on returning from the browser.
                        onRelease = { player -> (player.parent as? ViewGroup)?.removeView(player) },
                    )
                    if (!siteFullscreen && !inPictureInPicture) {
                        if (!hasContent) ChooseVideo(fullscreen, onOpenBrowser, ::toggleOrientation)
                        // With translucent chat only controls move to the right;
                        // the movie remains full size underneath the rail.
                        val covered = if (railOpen && watch.chatOpacity < 100 && ScreenShape.canSplitChat(width, chatWidth)) railWidth else 0.dp
                        PlayerControls(
                            leftInset = covered,
                            player = playerState, hasContent = hasContent, fullscreen = fullscreen,
                            statusMessage = statusMessage,
                            onToggleFullscreen = ::toggleOrientation, onTogglePlay = onTogglePlay,
                            onSeekBy = onSeekBy, onSeekTo = onSeekTo,
                            onOpenBrowser = onOpenBrowser,
                            unreadChatCount = if (fullscreen && !chatOpen) unreadChatCount else 0,
                            onShowChat = { chatOpen = true },
                            actionHint = actionHint,
                            holdControls = roomMenuOpen || showQueue || chooseChatWidth || confirmLeave || toolsOpen,
                        ) { keepVisible ->
                            RoomHeader(
                                roomCode = roomCode, copied = copied, fullscreen = fullscreen, chatOpen = chatOpen,
                                partnerPresent = partnerPresent, relayReady = relayReady, partnerName = partnerName,
                                statusMessage = statusMessage,
                                onShare = { keepVisible(); shareCode() },
                                onCopy = { keepVisible(); copyCode() },
                                onOpenBrowser = { keepVisible(); onOpenBrowser() },
                                onLeaveRoom = { keepVisible(); requestLeave() },
                                connectionLabel = connectionLabel,
                                connected = connected,
                                actionHint = actionHint,
                                onSyncNow = { keepVisible(); onSyncNow() },
                                syncEnabled = canSyncNow && connected && partnerPresent && playerState.hooked && !playerState.stalled,
                                queueCount = queueItems.size,
                                onQueue = { keepVisible(); showQueue = true },
                                onChatWidth = { chooseChatWidth = true },
                                onPictureOptions = { showOptions = true },
                                onMovieNight = if (session != null) ({ showNight = true }) else null,
                                onLive = if (partnerPresent && fullscreen) onLive else null,
                                canEnterPip = canEnterPip && hasContent,
                                onEnterPip = onEnterPip,
                                menuOpen = roomMenuOpen, onMenuOpenChange = { roomMenuOpen = it },
                                unreadChatCount = unreadChatCount,
                                onToggleChat = { keepVisible(); chatOpen = !chatOpen },
                            )
                        }
                        if (engine != null) MomentOverlay(watchState, engine)
                    }
                }
                if (portrait) {
                    ChatPanel(
                        messages = chatMessages, draft = chatDraft,
                        onDraftChange = onChatDraftChange, onSend = onSendChat,
                        onRetry = onRetryChat,
                        partnerTyping = partnerTyping, partnerName = partnerName,
                        readEnabled = readEnabled && connected,
                        onMessagesVisible = onMessagesVisible, onAtLatest = onChatRead,
                        onSendReply = onSendReply, onReact = onReact,
                        onEdit = onEdit, onSticker = onSticker, onLive = onLive, lowData = watch.lowData,
                        ambient = if (tint == null) null else ambient,
                        modifier = Modifier.weight(1f), partnerPresent = partnerPresent,
                    )
                }
            }
            if (!inPictureInPicture && fullscreen && !siteFullscreen && rail > 0.dp) {
                ChatPanel(
                    messages = chatMessages, draft = chatDraft, onDraftChange = onChatDraftChange,
                    onSend = onSendChat, partnerPresent = partnerPresent, onClose = { chatOpen = false },
                    onRetry = onRetryChat,
                    partnerTyping = partnerTyping, partnerName = partnerName,
                    readEnabled = readEnabled && connected,
                    onMessagesVisible = onMessagesVisible, onAtLatest = onChatRead,
                    onSendReply = onSendReply, onReact = onReact,
                    onEdit = onEdit, onSticker = onSticker, onLive = onLive, lowData = watch.lowData,
                    opacity = watch.chatOpacity / 100f,
                    shape = AbsoluteRoundedCornerShape(topRight = 16.dp, bottomRight = 16.dp),
                    modifier = Modifier.align(AbsoluteAlignment.CenterLeft).width(railWidth).fillMaxHeight()
                        .absoluteOffset(x = rail - railWidth).displayCutoutPadding(),
                )
            }
        }
    }

    if (showQueue && !inPictureInPicture) RoomQueueSheet(queueItems, queueBusy, connected,
        onDismiss = { showQueue = false }, onAdd = onAddToQueue, onRemove = onRemoveFromQueue,
        onPlay = { onPlayQueued(it); showQueue = false }, errorText = queueError)

    if (showOptions && !inPictureInPicture) PlayerOptions(playerState, watch, onWatchChange,
        select = { engine?.selectQuality(it) }, close = { showOptions = false })
    if (showNight && session != null && !inPictureInPicture) TogetherSheet(session, watchState, together, paired) { showNight = false }

    if (chooseChatWidth && !inPictureInPicture) AlertDialog(
        onDismissRequest = { chooseChatWidth = false }, title = { Text("Landscape chat width") },
        text = { Column { ChatWidth.entries.forEach { width ->
            Row(Modifier.fillMaxWidth().clickable { onChatWidthChange(width); chooseChatWidth = false }
                .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = chatWidth == width, onClick = null)
                Text(width.label, style = CineType.Body)
            }
        } } }, confirmButton = { TextButton(onClick = { chooseChatWidth = false }) { Text("Close") } })

    if (confirmLeave && !inPictureInPicture) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("Do you want to leave?") },
            confirmButton = {
                TextButton(onClick = { confirmLeave = false; onBack() }) { Text("Yes") }
            },
            dismissButton = {
                TextButton(onClick = { confirmLeave = false }) { Text("No") }
            },
        )
    }
}

@Composable
private fun RoomHeader(
    roomCode: String,
    copied: Boolean,
    fullscreen: Boolean,
    chatOpen: Boolean,
    partnerPresent: Boolean,
    relayReady: Boolean,
    partnerName: String?,
    statusMessage: String?,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onOpenBrowser: () -> Unit,
    onLeaveRoom: () -> Unit,
    connectionLabel: String,
    connected: Boolean,
    actionHint: String?,
    onSyncNow: () -> Unit,
    syncEnabled: Boolean,
    queueCount: Int,
    onQueue: () -> Unit,
    onChatWidth: () -> Unit,
    onPictureOptions: () -> Unit,
    onMovieNight: (() -> Unit)?,
    onLive: ((String, Boolean) -> Unit)?,
    canEnterPip: Boolean,
    onEnterPip: () -> Unit,
    menuOpen: Boolean,
    onMenuOpenChange: (Boolean) -> Unit,
    onToggleChat: () -> Unit = {},
    unreadChatCount: Int = 0,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button, onClickLabel = "Copy room code", onClick = onCopy)
                .heightIn(min = 48.dp).padding(horizontal = 6.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PresenceDot(connected && partnerPresent)
                Text(
                    roomCode, style = CineType.Code, color = TextPrimary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    if (copied) Icons.Rounded.Check else Icons.Default.ContentCopy,
                    if (copied) "Code copied" else "Copy room code", Modifier.size(16.dp),
                    tint = if (copied) Mint else TextPrimary,
                )
            }
            Text(
                when {
                    copied -> "Room code copied"
                    !connected && relayReady -> connectionLabel
                    statusMessage != null -> statusMessage
                    actionHint != null -> actionHint
                    else -> connectionLabel
                },
                style = CineType.Caption,
                color = when {
                    copied -> Mint
                    statusMessage != null -> Amber
                    !connected && relayReady -> Amber
                    partnerPresent -> Mint
                    else -> TextPrimary
                },
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }

        if (fullscreen) {
            ChatButton(chatOpen, if (chatOpen) 0 else unreadChatCount, onToggleChat)
        }
        IconButton(onClick = onOpenBrowser) {
            Icon(
                imageVector = Icons.Default.Language,
                contentDescription = "Open browser",
                tint = TextPrimary,
            )
        }
        Box {
            IconButton(onClick = { onMenuOpenChange(true) }) { Icon(Icons.Rounded.MoreVert, "Room actions", tint = TextPrimary) }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { onMenuOpenChange(false) }) {
                DropdownMenuItem(text = { Text("Sync now") }, enabled = syncEnabled,
                    leadingIcon = { Icon(Icons.Rounded.Sync, null) }, onClick = { onMenuOpenChange(false); onSyncNow() })
                DropdownMenuItem(text = { Text("Queue ($queueCount)") },
                    leadingIcon = { Icon(Icons.Rounded.QueuePlayNext, null) }, onClick = { onMenuOpenChange(false); onQueue() })
                DropdownMenuItem(text = { Text("Landscape chat width") },
                    leadingIcon = { Icon(Icons.AutoMirrored.Rounded.ViewSidebar, null) }, onClick = { onMenuOpenChange(false); onChatWidth() })
                DropdownMenuItem(text = { Text(stringResource(R.string.picture_data)) }, leadingIcon = { Icon(Icons.Rounded.Tune, null) },
                    onClick = { onMenuOpenChange(false); onPictureOptions() })
                if (onMovieNight != null) DropdownMenuItem(text = { Text(stringResource(R.string.movie_night)) },
                    leadingIcon = { Icon(Icons.Rounded.Movie, null) },
                    onClick = { onMenuOpenChange(false); onMovieNight() })
                if (onLive != null) Row {
                    LIVE_REACTIONS.forEach { emoji -> IconButton(onClick = { onMenuOpenChange(false); onLive(emoji, emoji == "❤️") },
                        modifier = Modifier.semantics { contentDescription = "Float $emoji" }) { Text(emoji, style = CineType.H2) } }
                }
                if (canEnterPip) DropdownMenuItem(text = { Text("Picture-in-Picture") },
                    leadingIcon = { Icon(Icons.Rounded.PictureInPictureAlt, null) }, onClick = { onMenuOpenChange(false); onEnterPip() })
                if (relayReady) DropdownMenuItem(text = { Text("Share room code") },
                    leadingIcon = { Icon(Icons.Rounded.Share, null) }, onClick = { onMenuOpenChange(false); onShare() })
            }
        }
        TextButton(
            onClick = onLeaveRoom,
            modifier = Modifier.heightIn(min = 48.dp),
            colors = ButtonDefaults.textButtonColors(contentColor = TextPrimary),
        ) {
            Text("Leave", style = CineType.Label)
        }
    }
}

@Composable
private fun ChatButton(open: Boolean, unread: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onClick, modifier = modifier.semantics {
        if (unread > 0) stateDescription = if (unread == 1) "1 unread message" else "$unread unread messages"
    }) {
        BadgedBox(badge = {
            if (unread > 0) Badge(containerColor = Mint, contentColor = Ink) {
                Text(if (unread > 9) "9+" else unread.toString())
            }
        }) {
            Icon(
                Icons.AutoMirrored.Filled.Chat, if (open) "Hide chat" else "Show chat",
                tint = when {
                    unread > 0 -> Mint
                    open -> Violet
                    else -> TextSecondary
                },
            )
        }
    }
}

@Composable
private fun PresenceDot(connected: Boolean) {
    Box(Modifier.size(7.dp).background(if (connected) Mint else TextDisabled, CircleShape))
    Spacer(Modifier.width(7.dp))
}

@Composable
private fun PlayerControls(
    leftInset: androidx.compose.ui.unit.Dp,
    player: PlayerState,
    hasContent: Boolean,
    fullscreen: Boolean,
    statusMessage: String?,
    onToggleFullscreen: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onSeekTo: (Long) -> Unit,
    onOpenBrowser: () -> Unit,
    unreadChatCount: Int,
    onShowChat: () -> Unit,
    actionHint: String?,
    holdControls: Boolean,
    header: @Composable (keepVisible: () -> Unit) -> Unit,
) {
    val playing = hasContent && !player.paused
    var visible by remember(hasContent) { mutableStateOf(true) }
    var interaction by remember { mutableIntStateOf(0) }
    var scrubbing by remember(player.durationMs) { mutableStateOf(false) }
    var touching by remember { mutableStateOf(false) }
    fun keepVisible() {
        visible = true
        interaction++
    }
    LaunchedEffect(statusMessage) {
        if (statusMessage != null) keepVisible()
    }
    LaunchedEffect(hasContent, visible, scrubbing, touching, interaction, holdControls) {
        if (hasContent && visible && !scrubbing && !touching && !holdControls) {
            delay(3_000)
            visible = false
        }
    }

    Box(Modifier.fillMaxSize().absolutePadding(left = leftInset).then(if (hasContent) Modifier.pointerInput(Unit) {
        // Observe without consuming: every control keeps its own touch handling.
        // A held press must not disappear before its release reaches the button.
        try {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    touching = event.changes.any { it.pressed }
                }
            }
        } finally {
            touching = false
        }
    } else Modifier)) {
        if (hasContent) TouchBlocker(onSeek = { delta -> if (!scrubbing && player.hooked && player.durationMs > 0L) {
            keepVisible(); onSeekBy(delta)
        } }) { if (!scrubbing) visible = !visible }
        AnimatedVisibility(
            visible = visible, enter = fadeIn(tween(150)), exit = fadeOut(tween(220)),
            modifier = Modifier.matchParentSize(),
        ) {
            // Only the chrome needs safe insets. The picture extends behind the cutout.
            BoxWithConstraints(
                Modifier.fillMaxSize().background(Brush.verticalGradient(
                    0f to Color.Black.copy(.78f), .35f to Color.Black.copy(.12f),
                    .65f to Color.Black.copy(.12f), 1f to Color.Black.copy(.86f),
                )).then(if (fullscreen) Modifier.displayCutoutPadding().navigationBarsPadding() else Modifier)
                    .padding(horizontal = 8.dp),
            ) {
                // When a landscape keyboard is open the remaining video can be
                // shorter than the controls. Keep playback reachable in one row.
                // Capture the size first: ColumnScope hides outer layout scopes.
                val available = maxHeight
                val short = available < 172.dp
                if (!short) {
                    Column(Modifier.align(Alignment.TopCenter).padding(top = 4.dp)) {
                        header(::keepVisible)
                    }
                }
                if (hasContent) {
                    TransportButtons(
                        playing = playing, fullscreen = fullscreen,
                        overlay = true,
                        onSeekBy = { delta -> keepVisible(); onSeekBy(delta) },
                        onTogglePlay = { keepVisible(); onTogglePlay() },
                        modifier = Modifier.align(Alignment.Center).padding(horizontal = if (short) 48.dp else 12.dp),
                    )
                    if (short) {
                        IconButton(onClick = { keepVisible(); onOpenBrowser() }, modifier = Modifier.align(Alignment.CenterStart)) {
                            Icon(Icons.Default.Language, "Open browser", tint = TextPrimary)
                        }
                        IconButton(onClick = { keepVisible(); onToggleFullscreen() }, modifier = Modifier.align(Alignment.CenterEnd)) {
                            Icon(
                                if (fullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                                if (fullscreen) "Leave landscape" else "Watch in landscape", tint = TextPrimary,
                            )
                        }
                    } else {
                        PlaybackTimeline(
                            positionMs = player.positionMs, durationMs = player.durationMs,
                            rate = player.rate,
                            onSeekTo = onSeekTo, fullscreen = fullscreen,
                            onToggleFullscreen = { keepVisible(); onToggleFullscreen() },
                            onScrubbing = { active -> scrubbing = active; keepVisible() },
                            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = if (fullscreen) 8.dp else 2.dp),
                        )
                    }
                }
            }
        }
        if (!visible && actionHint != null) Text(actionHint,
            Modifier.align(Alignment.TopCenter).padding(top = 12.dp).clip(RoundedCornerShape(12.dp))
                .background(Color.Black.copy(.8f)).padding(horizontal = 12.dp, vertical = 6.dp),
            color = TextPrimary, style = CineType.Caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
        // Keep a new reply reachable without dimming the movie or bringing
        // back the full transport overlay.
        if (!visible && unreadChatCount > 0) {
            ChatButton(
                open = false, unread = unreadChatCount, onClick = { keepVisible(); onShowChat() },
                modifier = Modifier.align(Alignment.TopEnd).displayCutoutPadding().navigationBarsPadding()
                    .padding(top = 4.dp, end = 12.dp).background(Color.Black.copy(.72f), CircleShape),
            )
        }
    }
}

@Composable
private fun BoxScope.ChooseVideo(wide: Boolean, onChoose: () -> Unit, onRotate: () -> Unit) {
    Image(
        painterResource(R.drawable.movie_night), null,
        Modifier.matchParentSize(), contentScale = ContentScale.Crop,
    )
    Box(Modifier.matchParentSize().background(Brush.verticalGradient(
        listOf(Ink.copy(.24f), Ink.copy(.5f), Ink),
    )))
    Button(
        onClick = onChoose, modifier = Modifier.align(Alignment.Center).heightIn(min = 48.dp),
        colors = ButtonDefaults.buttonColors(containerColor = TextPrimary, contentColor = Ink),
    ) {
        Icon(Icons.Default.PlayCircle, null, Modifier.size(21.dp))
        Spacer(Modifier.width(8.dp))
        Text("Choose a video", style = CineType.Label)
    }
    IconButton(modifier = Modifier.align(Alignment.BottomEnd), onClick = onRotate) {
        Icon(
            if (wide) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
            if (wide) "Leave landscape" else "Watch in landscape", tint = TextPrimary,
        )
    }
}

/** A single tap toggles chrome; a double tap at either edge commits one shared seek. */
@Composable
private fun TouchBlocker(onSeek: (Long) -> Unit, onTap: () -> Unit) {
    val currentTap by rememberUpdatedState(onTap)
    val currentSeek by rememberUpdatedState(onSeek)
    Row(Modifier.fillMaxSize().semantics {
        contentDescription = "Video surface"
        onClick(label = "Toggle playback controls") { currentTap(); true }
    }) {
        // Only edge taps need to wait for a second tap. The centre reveals
        // controls immediately, even during responsive site layout changes.
        for (delta in listOf(-10_000L, 0L, 10_000L)) {
            Spacer(Modifier.fillMaxHeight().weight(if (delta == 0L) .24f else .38f).pointerInput(delta) {
                if (delta == 0L) detectTapGestures(onTap = { currentTap() })
                else detectTapGestures(onTap = { currentTap() }, onDoubleTap = { currentSeek(delta) })
            })
        }
    }
}
