package dev.cinesync.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.cinesync.sync.SyncUiState
import dev.cinesync.ui.theme.*
import dev.cinesync.web.PlayerWebView

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoomScreen(
    roomCode: String,
    uiState: SyncUiState,
    webView: PlayerWebView,
    onLoadUrl: (String) -> Unit,
    onPlay: (Long) -> Unit,
    onPause: (Long) -> Unit,
    onSeek: (Long, Boolean) -> Unit,
    onLeave: () -> Unit,
) {
    var urlInput by remember { mutableStateOf("") }
    var showUrlDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Room: $roomCode", style = CineType.H2, color = TextPrimary)
                        Surface(
                            color = if (uiState.partnerPresent) Mint.copy(alpha = 0.2f) else Coral.copy(alpha = 0.2f),
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            Text(
                                text = if (uiState.partnerPresent) "Partner Connected" else "Waiting for Partner...",
                                color = if (uiState.partnerPresent) Mint else Coral,
                                style = CineType.Caption,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onLeave) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Leave", tint = TextPrimary)
                    }
                },
                actions = {
                    Button(
                        onClick = { showUrlDialog = true },
                        colors = ButtonDefaults.buttonColors(containerColor = VioletDeep),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("Open Link", color = Lilac)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = InkRaised),
            )
        },
        containerColor = Ink,
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            // The WebView container showing the movie page
            AndroidView(
                factory = { webView },
                modifier = Modifier.fillMaxSize(),
            )

            // Bottom overlay bar with quick play/pause and time status
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(16.dp),
                color = InkRaised.copy(alpha = 0.92f),
                shape = RoundedCornerShape(16.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, InkBorder),
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(
                            text = if (uiState.localPlayer.hooked) "Player Active" else "Looking for Player...",
                            style = CineType.Caption,
                            color = if (uiState.localPlayer.hooked) Mint else Amber,
                        )
                        Text(
                            text = formatTime(uiState.localPlayer.positionMs),
                            style = CineType.H2,
                            color = TextPrimary,
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        IconButton(
                            onClick = {
                                if (uiState.localPlayer.paused) {
                                    onPlay(uiState.localPlayer.positionMs)
                                } else {
                                    onPause(uiState.localPlayer.positionMs)
                                }
                            },
                            modifier = Modifier
                                .background(Violet, RoundedCornerShape(12.dp))
                                .size(48.dp),
                        ) {
                            Text(
                                text = if (uiState.localPlayer.paused) "▶" else "⏸",
                                color = Ink,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }

            // Toast banner if any
            uiState.toast?.let { msg ->
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 16.dp),
                    color = InkCard,
                    shape = RoundedCornerShape(8.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Violet),
                ) {
                    Text(
                        text = msg,
                        color = TextPrimary,
                        style = CineType.Body,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }

    if (showUrlDialog) {
        AlertDialog(
            onDismissRequest = { showUrlDialog = false },
            title = { Text("Open Movie URL", color = TextPrimary) },
            text = {
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    placeholder = { Text("https://example.com/video") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Violet,
                        unfocusedBorderColor = InkBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                    ),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (urlInput.isNotBlank()) {
                            onLoadUrl(urlInput)
                            showUrlDialog = false
                            urlInput = ""
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Violet),
                ) {
                    Text("Load & Sync", color = Ink)
                }
            },
            dismissButton = {
                TextButton(onClick = { showUrlDialog = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            },
            containerColor = InkRaised,
        )
    }
}

private fun formatTime(ms: Long): String {
    val totalSec = ms / 1000
    val min = totalSec / 60
    val sec = totalSec % 60
    val hr = min / 60
    val remMin = min % 60
    return if (hr > 0) String.format("%d:%02d:%02d", hr, remMin, sec) else String.format("%d:%02d", remMin, sec)
}
