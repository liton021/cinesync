package com.liton.cinesync.ui.screens

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.liton.cinesync.sync.PlayerState
import com.liton.cinesync.ui.components.ChatMessage
import com.liton.cinesync.ui.components.ChatPanel
import com.liton.cinesync.ui.components.PlaybackController
import com.liton.cinesync.ui.theme.*
import com.liton.cinesync.web.PlayerWebView

/**
 * The room.
 *
 *  - thin top bar: back on the left, copy-code and browser icons on the right
 *  - 16:9 video area underneath (touch does nothing there)
 *  - playback controller
 *  - chat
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
    debugEnabled: Boolean,
    onBack: () -> Unit,
    onOpenBrowser: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onSendChat: (String) -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val clipboard = LocalClipboardManager.current
    var landscape by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }

    // Restore the device orientation when we leave the room.
    DisposableEffect(Unit) {
        onDispose {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = Ink) {
        Column(modifier = Modifier.fillMaxSize()) {

            // ── Thin top bar ───────────────────────────────────────────────
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .background(InkRaised),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = TextPrimary,
                    )
                }

                Text(
                    text = roomCode,
                    color = TextSecondary,
                    fontSize = 15.sp,
                    letterSpacing = 4.sp,
                    style = CineType.H2,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                )

                IconButton(onClick = {
                    clipboard.setText(AnnotatedString(roomCode))
                    copied = true
                }) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "Copy room code",
                        tint = if (copied) Mint else TextPrimary,
                    )
                }
                IconButton(onClick = onOpenBrowser) {
                    Icon(
                        imageVector = Icons.Default.Language,
                        contentDescription = "Open browser",
                        tint = TextPrimary,
                    )
                }
            }

            // ── Relay / presence strip ─────────────────────────────────────
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(InkRaised)
                    .padding(start = 14.dp, end = 14.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (partnerPresent) Mint else TextDisabled),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = when {
                        !relayReady -> "No relay configured — this room stays on this phone"
                        partnerPresent -> "${partnerName ?: "Partner"} is in the room"
                        else -> "Waiting for your partner to join $roomCode"
                    },
                    style = CineType.Caption,
                    color = if (partnerPresent) Mint else TextSecondary,
                )
            }

            // ── 16:9 video area ─────────────────────────────────────────────
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(Color.Black),
            ) {
                AndroidView(
                    factory = { _ ->
                        // The same WebView instance is also used by the browser
                        // screen, so detach it from any previous parent first.
                        webView.apply {
                            (parent as? android.view.ViewGroup)?.removeView(this)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )

                if (!hasContent) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Tap the browser icon to pick something to watch",
                            style = CineType.Body,
                            color = TextDisabled,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(24.dp),
                        )
                    }
                }

                // The video area deliberately ignores touch input.
                TouchBlocker()
            }

            // ── Controller ─────────────────────────────────────────────────
            PlaybackController(
                playing = !playerState.paused,
                positionMs = playerState.positionMs,
                durationMs = playerState.durationMs,
                landscape = landscape,
                onSeekBy = onSeekBy,
                onTogglePlay = onTogglePlay,
                onToggleLandscape = {
                    landscape = !landscape
                    activity?.requestedOrientation = if (landscape) {
                        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    } else {
                        ActivityInfo.SCREEN_ORIENTATION_USER
                    }
                },
            )

            if (debugEnabled) {
                Text(
                    text = "Player ${if (playerState.hooked) "hooked (${playerState.hookCount})" else "not hooked"} · " +
                        "${playerState.positionMs / 1_000}s / ${playerState.durationMs / 1_000}s · " +
                        "${if (playerState.paused) "paused" else "playing"} · " +
                        "partner ${if (partnerPresent) "online" else "waiting"}",
                    style = CineType.Caption,
                    color = TextDisabled,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
                )
            }

            statusMessage?.let { message ->
                Surface(
                    color = Amber.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = message,
                        style = CineType.Caption,
                        color = Amber,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            // ── Chat ───────────────────────────────────────────────────────
            ChatPanel(
                messages = chatMessages,
                onSend = onSendChat,
                modifier = Modifier.weight(1f),
                partnerPresent = partnerPresent,
            )
        }
    }
}

/**
 * Consumes every pointer event so the video surface never reacts to taps.
 */
@Composable
private fun TouchBlocker() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial)
                            .changes
                            .forEach { it.consume() }
                    }
                }
            },
    )
}
