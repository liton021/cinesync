package com.liton.cinesync.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.liton.cinesync.R
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.liton.cinesync.sync.QueueItem
import com.liton.cinesync.sync.QUEUE_LIMIT
import com.liton.cinesync.sync.validVideoUrl
import com.liton.cinesync.sync.randomQueueItem
import com.liton.cinesync.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoomQueueSheet(items: List<QueueItem>, busy: Boolean, connected: Boolean,
    onDismiss: () -> Unit, onAdd: (String, String) -> Unit, onRemove: (String) -> Unit, onPlay: (String) -> Unit,
    errorText: String? = null) {
    var url by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf<String?>(null) }
    var picked by remember { mutableStateOf<QueueItem?>(null) }
    picked?.takeIf { it in items }?.let { film ->
        AlertDialog(onDismissRequest = { picked = null }, title = { Text(stringResource(R.string.random_title)) },
            text = { Text(film.title.ifBlank { film.url }) },
            confirmButton = { TextButton(enabled = connected && !busy, onClick = { picked = null; onPlay(film.id) }) { Text(stringResource(R.string.watch_together)) } },
            dismissButton = { TextButton(onClick = { picked = null }) { Text(stringResource(R.string.cancel_action)) } })
    }
    LaunchedEffect(items) {
        if (adding != null && items.any { it.url == adding }) { url = ""; title = ""; adding = null }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = InkRaised) {
        Column(Modifier.fillMaxWidth().heightIn(max = 600.dp).imePadding().padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Watch queue", style = CineType.H2, color = TextPrimary)
                    Text("${items.size}/$QUEUE_LIMIT videos · Shared with your partner", style = CineType.Caption, color = TextSecondary)
                }
                TextButton(onClick = { items.firstOrNull()?.let { onPlay(it.id) } }, enabled = connected && !busy && items.isNotEmpty()) {
                    Text("Play next")
                }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(value = url, onValueChange = { url = it.take(4096) }, label = { Text("Video page link") },
                singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = title, onValueChange = { title = it.take(120) }, label = { Text("Title (optional)") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(enabled = items.isNotEmpty() && !busy, onClick = { picked = randomQueueItem(items) }) { Text(stringResource(R.string.pick_random)) }
                TextButton(onClick = { adding = url.trim(); onAdd(url, title) }, enabled = connected && !busy &&
                    items.size < QUEUE_LIMIT && validVideoUrl(url.trim())) {
                    Text(if (busy) "Updating…" else stringResource(R.string.add_queue))
                }
            }
            if (!connected) Text("Reconnect to change the queue.", style = CineType.Caption, color = Amber)
            if (errorText != null) Text(errorText, style = CineType.Caption, color = Coral)
            if (items.isEmpty()) Text("Add a link for what you want to watch next.",
                Modifier.padding(vertical = 24.dp), style = CineType.Body, color = TextSecondary)
            else LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(items, key = { it.id }) { item ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(item.title.ifBlank { item.url }, style = CineType.Label, color = TextPrimary,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(item.addedBy, style = CineType.Caption, color = TextSecondary, maxLines = 1)
                        }
                        IconButton(onClick = { onPlay(item.id) }, enabled = connected && !busy) {
                            Icon(Icons.Rounded.PlayArrow, "Play ${item.title}", tint = Violet)
                        }
                        IconButton(onClick = { onRemove(item.id) }, enabled = connected && !busy) {
                            Icon(Icons.Rounded.DeleteOutline, "Remove ${item.title} from queue", tint = TextSecondary)
                        }
                    }
                    HorizontalDivider(color = InkBorder)
                }
            }
        }
    }
}
