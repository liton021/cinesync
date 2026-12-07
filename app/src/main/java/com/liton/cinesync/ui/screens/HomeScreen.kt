package com.liton.cinesync.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liton.cinesync.data.RoomHistoryEntry
import com.liton.cinesync.ui.theme.*

/**
 * Home screen.
 *
 *  - Settings button in the top-right corner.
 *  - Create a new room / join someone else's room.
 *  - A history section with the last 3 rooms this device was in.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    displayName: String,
    history: List<RoomHistoryEntry>,
    onOpenSettings: () -> Unit,
    onCreateRoom: () -> Unit,
    onJoinRoom: (String) -> Unit,
    onOpenHistoryRoom: (RoomHistoryEntry) -> Unit,
) {
    var showJoinDialog by remember { mutableStateOf(false) }

    Surface(modifier = Modifier.fillMaxSize(), color = Ink) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp),
        ) {
            // ── Top bar: title on the left, settings on the right ───────────
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 18.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "CINESYNC",
                        style = CineType.Display,
                        color = TextPrimary,
                    )
                    Text(
                        text = "Hi ${displayName.ifBlank { "there" }}",
                        style = CineType.Caption,
                        color = TextSecondary,
                    )
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = "Settings",
                        tint = TextSecondary,
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            // ── Create / Join ───────────────────────────────────────────────
            Button(
                onClick = onCreateRoom,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Violet),
            ) {
                Text(
                    text = "Create Room",
                    color = Ink,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                )
            }

            Spacer(Modifier.height(12.dp))

            OutlinedButton(
                onClick = { showJoinDialog = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, Violet),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Violet),
            ) {
                Text(
                    text = "Join Room",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                )
            }

            Spacer(Modifier.height(28.dp))

            // ── Recent rooms ────────────────────────────────────────────────
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.History,
                    contentDescription = null,
                    tint = TextDisabled,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "RECENT ROOMS",
                    style = CineType.Caption,
                    color = TextDisabled,
                )
            }

            Spacer(Modifier.height(12.dp))

            if (history.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(InkRaised)
                        .padding(20.dp),
                ) {
                    Text(
                        text = "Rooms you create or join will show up here.",
                        style = CineType.Body,
                        color = TextDisabled,
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    history.forEach { entry ->
                        RecentRoomRow(entry = entry, onClick = { onOpenHistoryRoom(entry) })
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showJoinDialog) {
        JoinRoomDialog(
            onDismiss = { showJoinDialog = false },
            onJoin = { code ->
                showJoinDialog = false
                onJoinRoom(code)
            },
        )
    }
}

@Composable
private fun RecentRoomRow(entry: RoomHistoryEntry, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(InkRaised)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.code,
                style = CineType.H2,
                color = TextPrimary,
                letterSpacing = 3.sp,
            )
            Text(
                text = "${if (entry.wasHost) "Created by you" else "Joined"} · ${relativeTime(entry.timestamp)}",
                style = CineType.Caption,
                color = TextSecondary,
            )
        }
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = if (entry.wasHost) Violet.copy(alpha = 0.18f) else InkCard,
        ) {
            Text(
                text = if (entry.wasHost) "HOST" else "GUEST",
                style = CineType.Caption,
                color = if (entry.wasHost) Violet else TextSecondary,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
    }
}

@Composable
fun JoinRoomDialog(onDismiss: () -> Unit, onJoin: (String) -> Unit) {
    var code by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Join a Room", color = TextPrimary) },
        text = {
            OutlinedTextField(
                value = code,
                onValueChange = { code = it.uppercase().filter { c -> c.isLetterOrDigit() }.take(8) },
                label = { Text("Room code") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Violet,
                    unfocusedBorderColor = InkBorder,
                    focusedLabelColor = Violet,
                    unfocusedLabelColor = TextSecondary,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                ),
            )
        },
        confirmButton = {
            Button(
                onClick = { onJoin(code.trim()) },
                enabled = code.trim().length >= 4,
                colors = ButtonDefaults.buttonColors(containerColor = Violet),
            ) {
                Text("Join", color = Ink)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        },
        containerColor = InkRaised,
    )
}

private fun relativeTime(timestamp: Long): String {
    if (timestamp <= 0L) return "recently"
    val diff = System.currentTimeMillis() - timestamp
    val minutes = diff / 60_000L
    val hours = minutes / 60L
    val days = hours / 24L
    return when {
        minutes < 1L -> "just now"
        minutes < 60L -> "$minutes min ago"
        hours < 24L -> "$hours h ago"
        days < 7L -> "$days d ago"
        else -> "$days days ago"
    }
}
