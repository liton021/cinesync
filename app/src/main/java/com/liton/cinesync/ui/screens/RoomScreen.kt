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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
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
import com.liton.cinesync.sync.ChatMessage
import com.liton.cinesync.sync.PlayerState
import com.liton.cinesync.ui.ScreenShape
import com.liton.cinesync.ui.components.ChatPanel
import com.liton.cinesync.ui.components.FullscreenTimeline
import com.liton.cinesync.ui.components.PlaybackController
import com.liton.cinesync.ui.components.TransportButtons
import com.liton.cinesync.ui.theme.*
import com.liton.cinesync.web.PlayerWebView
import kotlinx.coroutines.delay

/**
 * The room, in two shapes.
 *
 * **Single pane** (taller than wide) — the portrait layout: a thin top bar,
 * the 16:9 video, the controller strip, then the chat panel.
 *
 * **Two pane** (wider than tall, i.e. landscape or a wide window) — system bars
 * are hidden, the video fills the window, the controller floats over the
 * picture, and the chat becomes a side rail. While a video is playing the
 * overlay controls fade out after a moment and a deliberate tap on the picture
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
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val clipboard = LocalClipboardManager.current
    val focus = LocalFocusManager.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var copied by remember { mutableStateOf(false) }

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
    val chatVisible = !siteFullscreen && (!fullscreen || chatOpen)
    LaunchedEffect(chatVisible, unreadChatCount) {
        if (chatVisible && unreadChatCount > 0) onChatRead()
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
    LaunchedEffect(siteFullscreen, orientationLock, activity) {
        activity?.requestedOrientation = when {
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

    // Leave the innermost layer first. An expanded movie never ends the room.
    BackHandler(enabled = siteFullscreen || fullscreen) {
        when {
            siteFullscreen -> webView.exitSiteFullscreen()
            chatOpen -> chatOpen = false
            else -> toggleOrientation()
        }
    }

    // Give the picture the whole screen in the wide layout (and always during
    // the page's own fullscreen). Re-applied on resume, because some devices
    // restore the system bars after an app switch.
    DisposableEffect(fullscreen, siteFullscreen, activity, view, lifecycleOwner) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        fun applySystemBars() {
            if (controller == null) return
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
        view.keepScreenOn = true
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
            val portrait = !fullscreen && !siteFullscreen
            val short = maxHeight < 500.dp
            val videoHeight = minOf(maxWidth * (9f / 16f), maxHeight * if (short) .33f else .43f)
            val width = maxWidth.value.toInt()
            val railWidth = minOf(maxWidth, ScreenShape.chatRailWidthDp(width).dp)
            val railOpen = fullscreen && chatVisible
            val rail by animateDpAsState(if (railOpen) railWidth else 0.dp, tween(190), label = "Chat width")
            // Animate only the rail. Resizing the web page on every frame also
            // makes some adaptive players reconsider quality on every frame.
            val videoSize = when {
                portrait -> Modifier.height(videoHeight).aspectRatio(16f / 9f)
                railOpen && ScreenShape.canSplitChat(width) -> Modifier.fillMaxSize().absolutePadding(left = railWidth)
                else -> Modifier.fillMaxSize()
            }
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                if (portrait) {
                    RoomTopBar(
                        roomCode = roomCode, copied = copied, compact = false, chatOpen = chatOpen,
                        partnerPresent = partnerPresent, relayReady = relayReady, partnerName = partnerName,
                        onBack = onBack,
                        onCopy = copyCode,
                        onShare = shareCode, onOpenBrowser = onOpenBrowser,
                    )
                }
                // This AndroidView must stay at one composition site. Moving even
                // the same WebView between parents can hide the document and
                // pause its media. Only the bounds and the overlays change.
                Box(videoSize.background(Color.Black)) {
                    AndroidView(
                        factory = { webView }, modifier = Modifier.fillMaxSize(), onReset = null,
                        // The app reuses this view on returning from the browser.
                        onRelease = { player -> (player.parent as? ViewGroup)?.removeView(player) },
                    )
                    if (!siteFullscreen) {
                        if (!hasContent) ChooseVideo(fullscreen, onOpenBrowser, ::toggleOrientation)
                        if (fullscreen) {
                            FullscreenControls(
                                player = playerState, hasContent = hasContent, statusMessage = statusMessage,
                                onExit = ::toggleOrientation, onTogglePlay = onTogglePlay,
                                onSeekBy = onSeekBy, onSeekTo = onSeekTo,
                                unreadChatCount = if (chatOpen) 0 else unreadChatCount,
                                onShowChat = { chatOpen = true },
                            ) { keepVisible ->
                                RoomTopBar(
                                    roomCode = roomCode, copied = copied, compact = true, chatOpen = chatOpen,
                                    partnerPresent = partnerPresent, relayReady = relayReady, partnerName = partnerName,
                                    onShare = shareCode, onBack = ::toggleOrientation,
                                    onCopy = { keepVisible(); copyCode() }, onOpenBrowser = onOpenBrowser,
                                    unreadChatCount = unreadChatCount,
                                    onToggleChat = { keepVisible(); chatOpen = !chatOpen },
                                )
                            }
                        } else if (hasContent) TouchBlocker()
                    }
                }
                if (portrait) {
                    if (hasContent && !short) {
                        PlaybackController(
                            playing = !playerState.paused, positionMs = playerState.positionMs,
                            durationMs = playerState.durationMs,
                            onSeekBy = onSeekBy, onTogglePlay = onTogglePlay, onToggleLandscape = ::toggleOrientation,
                        )
                        statusMessage?.let { message ->
                            StatusBanner(message, Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                        }
                    } else Spacer(Modifier.height(12.dp))

                    ChatPanel(
                        messages = chatMessages, draft = chatDraft,
                        onDraftChange = onChatDraftChange, onSend = onSendChat,
                        onRetry = onRetryChat,
                        modifier = Modifier.weight(1f), partnerPresent = partnerPresent,
                    )
                }
            }
            if (fullscreen && !siteFullscreen && rail > 0.dp) {
                ChatPanel(
                    messages = chatMessages, draft = chatDraft, onDraftChange = onChatDraftChange,
                    onSend = onSendChat, partnerPresent = partnerPresent, onClose = { chatOpen = false },
                    onRetry = onRetryChat,
                    shape = AbsoluteRoundedCornerShape(topRight = 16.dp, bottomRight = 16.dp),
                    modifier = Modifier.align(AbsoluteAlignment.CenterLeft).width(railWidth).fillMaxHeight()
                        .absoluteOffset(x = rail - railWidth).displayCutoutPadding(),
                )
            }
        }
    }
}

@Composable
private fun RoomTopBar(
    roomCode: String,
    copied: Boolean,
    compact: Boolean,
    chatOpen: Boolean,
    partnerPresent: Boolean,
    relayReady: Boolean,
    partnerName: String?,
    onBack: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onOpenBrowser: () -> Unit,
    onToggleChat: () -> Unit = {},
    unreadChatCount: Int = 0,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (compact) Color.Transparent else Ink)
            .heightIn(min = if (compact) 48.dp else 68.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = if (compact) "Exit fullscreen" else "Back",
                tint = TextPrimary,
            )
        }

        Column(
            modifier = Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button, onClickLabel = "Copy room code", onClick = onCopy)
                .heightIn(min = 48.dp).padding(horizontal = 6.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (compact) PresenceDot(partnerPresent)
                Text(
                    roomCode, style = CineType.Code, color = TextPrimary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    if (copied) Icons.Rounded.Check else Icons.Default.ContentCopy,
                    if (copied) "Code copied" else "Copy room code", Modifier.size(16.dp),
                    tint = if (copied) Mint else Violet,
                )
            }
            if (!compact) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PresenceDot(partnerPresent)
                    Text(
                        when {
                            copied -> "Room code copied"
                            !relayReady -> "On this phone only"
                            partnerPresent -> "${partnerName ?: "Partner"} is here"
                            else -> "Waiting for friends"
                        },
                        style = CineType.Caption, color = if (partnerPresent || copied) Mint else TextSecondary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (compact) {
            ChatButton(chatOpen, if (chatOpen) 0 else unreadChatCount, onToggleChat)
        } else if (relayReady) {
            IconButton(onClick = onShare) { Icon(Icons.Rounded.Share, "Share room code", tint = TextPrimary) }
        }

        IconButton(onClick = onOpenBrowser) {
            Icon(
                imageVector = Icons.Default.Language,
                contentDescription = "Open browser",
                tint = TextPrimary,
            )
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
private fun StatusBanner(message: String, modifier: Modifier = Modifier) {
    Surface(
        color = Amber.copy(alpha = 0.12f),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Text(
            text = message,
            style = CineType.Caption,
            color = Amber,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun FullscreenControls(
    player: PlayerState,
    hasContent: Boolean,
    statusMessage: String?,
    onExit: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onSeekTo: (Long) -> Unit,
    unreadChatCount: Int,
    onShowChat: () -> Unit,
    header: @Composable (keepVisible: () -> Unit) -> Unit,
) {
    val playing = hasContent && !player.paused
    var visible by remember(playing) { mutableStateOf(true) }
    var interaction by remember { mutableIntStateOf(0) }
    var scrubbing by remember(player.durationMs) { mutableStateOf(false) }
    fun keepVisible() {
        visible = true
        interaction++
    }
    LaunchedEffect(statusMessage) {
        if (statusMessage != null) keepVisible()
    }
    LaunchedEffect(playing, visible, scrubbing, interaction) {
        if (playing && visible && !scrubbing) {
            delay(3_000)
            visible = false
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (hasContent) TouchBlocker { if (!scrubbing) visible = !visible }
        AnimatedVisibility(
            visible = visible, enter = fadeIn(tween(150)), exit = fadeOut(tween(220)),
            modifier = Modifier.matchParentSize(),
        ) {
            // Only the chrome needs safe insets. The picture extends behind the cutout.
            BoxWithConstraints(
                Modifier.fillMaxSize().background(Brush.verticalGradient(
                    0f to Color.Black.copy(.78f), .35f to Color.Black.copy(.12f),
                    .65f to Color.Black.copy(.12f), 1f to Color.Black.copy(.86f),
                )).displayCutoutPadding().navigationBarsPadding().padding(horizontal = 8.dp),
            ) {
                // When a landscape keyboard is open the remaining video can be
                // shorter than the controls. Keep playback reachable in one row.
                // Capture the size first: ColumnScope hides outer layout scopes.
                val available = maxHeight
                val short = available < 188.dp
                if (!short || !hasContent) {
                    Column(Modifier.align(Alignment.TopCenter).padding(top = 4.dp)) {
                        header(::keepVisible)
                        if (statusMessage != null && available >= 295.dp) {
                            Text(
                                statusMessage, Modifier.padding(horizontal = 16.dp).background(Ink.copy(.8f), RoundedCornerShape(10.dp))
                                    .padding(horizontal = 12.dp, vertical = 5.dp),
                                style = CineType.Caption, color = Amber, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (hasContent) {
                    TransportButtons(
                        playing = playing, fullscreen = true,
                        onSeekBy = { delta -> keepVisible(); onSeekBy(delta) },
                        onTogglePlay = { keepVisible(); onTogglePlay() },
                        modifier = Modifier.align(Alignment.Center).padding(horizontal = if (short) 48.dp else 12.dp),
                    )
                    if (short) {
                        IconButton(onClick = onExit, modifier = Modifier.align(Alignment.CenterEnd)) {
                            Icon(Icons.Rounded.FullscreenExit, "Leave landscape", tint = TextPrimary)
                        }
                    } else {
                        FullscreenTimeline(
                            positionMs = player.positionMs, durationMs = player.durationMs,
                            onSeekTo = onSeekTo, onExit = onExit,
                            onScrubbing = { active -> scrubbing = active; keepVisible() },
                            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                        )
                    }
                }
            }
        }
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

/**
 * Consumes every pointer event so the video surface never reacts to taps.
 * When [onTap] is supplied, a short press without movement reports a tap.
 */
@Composable
private fun TouchBlocker(onTap: (() -> Unit)? = null) {
    val currentTap by rememberUpdatedState(onTap)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .semantics {
                if (onTap != null) onClick(label = "Toggle playback controls") { onTap(); true }
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val down = awaitPointerEvent(PointerEventPass.Initial)
                        val downChange = down.changes.firstOrNull() ?: continue
                        // A gesture that began before this handler was attached
                        // can surface here already lifted; ignore it.
                        if (!downChange.pressed) {
                            down.changes.forEach { it.consume() }
                            continue
                        }
                        val start = downChange.position
                        val startTime = System.currentTimeMillis()
                        down.changes.forEach { it.consume() }

                        var moved = false
                        while (true) {
                            val next = awaitPointerEvent(PointerEventPass.Initial)
                            next.changes.forEach { it.consume() }
                            val change = next.changes.firstOrNull { it.id == downChange.id } ?: break
                            if (!change.pressed) break
                            if ((change.position - start).getDistance() > viewConfiguration.touchSlop) {
                                moved = true
                            }
                        }
                        if (!moved && System.currentTimeMillis() - startTime < TAP_MAX_MS) {
                            currentTap?.invoke()
                        }
                    }
                }
            },
    )
}


private const val TAP_MAX_MS = 400L
