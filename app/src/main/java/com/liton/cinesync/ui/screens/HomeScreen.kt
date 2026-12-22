package com.liton.cinesync.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.liton.cinesync.R
import androidx.compose.ui.res.stringResource
import com.liton.cinesync.data.RoomHistoryEntry
import com.liton.cinesync.data.ContinueFilm
import com.liton.cinesync.data.PairedRoom
import com.liton.cinesync.sync.signaling.TogetherState
import com.liton.cinesync.sync.SyncConstants
import com.liton.cinesync.ui.components.*
import com.liton.cinesync.ui.theme.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    displayName: String,
    history: List<RoomHistoryEntry>,
    onOpenSettings: () -> Unit,
    onOpenRoom: suspend (code: String, asHost: Boolean) -> Result<Unit>,
    films: List<ContinueFilm> = emptyList(),
    pair: PairedRoom? = null,
    together: TogetherState = TogetherState(),
    onInvite: suspend (String) -> Boolean = { false },
    onForget: () -> Unit = {},
    pendingLink: String? = null,
    onDiscardLink: () -> Unit = {},
    reminder: String? = null,
    onDismissReminder: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var joining by rememberSaveable { mutableStateOf(false) }
    var opening by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val busy = opening != null
    var confirmForget by remember { mutableStateOf(false) }
    var inviteResult by remember(pair?.code) { mutableStateOf<Int?>(null) }

    fun open(code: String, host: Boolean) {
        if (opening != null) return
        opening = code
        error = null
        scope.launch {
            onOpenRoom(code, host).onFailure {
                error = roomOpenErrorMessage(it, code, host)
            }
            opening = null
        }
    }

    CinemaLayout(onOpenSettings, enabled = !busy, compactArtwork = history.size == 3 || pair != null || films.isNotEmpty()) {
        Text(
            "Hi, $displayName", style = CineType.H1, color = TextPrimary,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(5.dp))
        Text("Ready for a movie night?", style = CineType.Body, color = TextSecondary)
        Spacer(Modifier.height(23.dp))
        if (pendingLink != null) {
            Text(stringResource(R.string.choose_link_room), style = CineType.Label, color = Lilac)
            Text(pendingLink, maxLines = 2, overflow = TextOverflow.Ellipsis, style = CineType.Caption, color = TextSecondary)
            TextButton(onClick = onDiscardLink) { Text(stringResource(R.string.dismiss_link)) }
        }
        if (pair != null) {
            val invitation = together.invite?.takeIf { together.code == pair.code }
            var invited by remember(invitation) { mutableStateOf(invitation != null) }
            LaunchedEffect(invitation) {
                if (invitation != null) {
                    delay((invitation.sentAt + 3_600_000L - System.currentTimeMillis()).coerceAtLeast(0L))
                    invited = false
                }
            }
            if (invited && invitation != null) Text(stringResource(R.string.invite_received, invitation.sender), color = Mint, style = CineType.Label)
            CineAction(if (invited) stringResource(R.string.accept_invite) else stringResource(R.string.our_room, pair.partner),
                onClick = { open(pair.code, pair.wasHost) }, enabled = !busy, busy = opening == pair.code)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = !busy && inviteResult != R.string.sending, onClick = {
                    inviteResult = R.string.sending
                    scope.launch { inviteResult = if (onInvite(pair.code)) R.string.invite_sent else R.string.invite_error }
                }) { Text(stringResource(R.string.invite_partner)) }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { confirmForget = true }) { Text(stringResource(R.string.unpair)) }
            }
            inviteResult?.let { Text(stringResource(it), style = CineType.Caption, color = if (it == R.string.invite_error) Coral else TextSecondary) }
            if (together.code == pair.code) together.schedule?.takeIf { it > System.currentTimeMillis() }?.let {
                Text(stringResource(R.string.next_date, movieDate(it)), style = CineType.Caption, color = Lilac)
            }
            Spacer(Modifier.height(12.dp))
        }
        if (films.isNotEmpty()) {
            Text(stringResource(R.string.continue_watching), Modifier.fillMaxWidth(), style = CineType.H2, color = TextPrimary)
            films.forEach { film ->
                Row(Modifier.fillMaxWidth().clickable(enabled = !busy) { open(film.code, film.wasHost) }
                    .padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(film.title, style = CineType.Label, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${film.code} · ${playTime(film.position)} / ${playTime(film.duration)}", style = CineType.Caption, color = TextSecondary)
                        Box(Modifier.fillMaxWidth().padding(top = 6.dp).height(3.dp).background(InkCard)) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth((film.position.toFloat() / film.duration.coerceAtLeast(1)).coerceIn(0f, 1f)).background(Violet))
                        }
                    }
                    Text(stringResource(R.string.resume_film), Modifier.padding(start = 20.dp), color = Violet, style = CineType.Label)
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        val creating = busy && !joining && history.none { it.code == opening } && pair?.code != opening && films.none { it.code == opening }
        CineAction(
            if (creating) "Creating room…" else "Create room",
            onClick = { open(generateRoomCode(), true) },
            icon = Icons.Rounded.Add, enabled = !busy, busy = creating, secondary = pair != null,
        )
        Spacer(Modifier.height(12.dp))
        CineAction(
            "Join with code", onClick = { error = null; joining = true },
            icon = Icons.Rounded.Key, secondary = true, enabled = !busy,
        )
        if (!joining) error?.let { Text(it, Modifier.padding(top = 12.dp), color = Coral, style = CineType.Caption) }
        Spacer(Modifier.height(24.dp))
        Text("Recent rooms", Modifier.fillMaxWidth(), style = CineType.H2, color = TextPrimary)
        Spacer(Modifier.height(8.dp))
        if (history.isEmpty()) {
            EmptyHistory()
        } else {
            history.forEachIndexed { index, entry ->
                if (index > 0) HorizontalDivider(Modifier.padding(start = 82.dp), color = InkCard)
                RecentRoom(entry, index, enabled = !busy, busy = !joining && entry.code == opening) {
                    open(entry.code, entry.wasHost)
                }
            }
        }
    }

    if (joining) {
        JoinSheet(
            busy = busy, error = error, onEdit = { error = null },
            onDismiss = { joining = false; error = null }, onJoin = { open(it, false) },
        )
    }
    if (confirmForget) AlertDialog(onDismissRequest = { confirmForget = false }, title = { Text(stringResource(R.string.unpair_phone)) },
        text = { Text(stringResource(R.string.unpair_hint)) },
        confirmButton = { TextButton(onClick = { onForget(); confirmForget = false }) { Text(stringResource(R.string.unpair)) } },
        dismissButton = { TextButton(onClick = { confirmForget = false }) { Text(stringResource(R.string.cancel_action)) } })
    if (reminder != null) AlertDialog(onDismissRequest = onDismissReminder,
        title = { Text("${stringResource(R.string.movie_night)} · $reminder") }, text = { Text(stringResource(R.string.open_question)) },
        confirmButton = { TextButton(enabled = !busy, onClick = {
            onDismissReminder(); open(reminder, pair?.takeIf { it.code == reminder }?.wasHost
                ?: history.firstOrNull { it.code == reminder }?.wasHost ?: false)
        }) { Text(stringResource(R.string.open_room)) } }, dismissButton = { TextButton(onClick = onDismissReminder) { Text(stringResource(R.string.later)) } })
}

private val posters = listOf(R.drawable.orbit, R.drawable.forest, R.drawable.skyline)

@Composable
private fun EmptyHistory() {
    Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(84.dp).height(56.dp), contentAlignment = Alignment.Center) {
            for (i in listOf(-1, 1, 0)) {
                Image(
                    painterResource(posters[i + 1]), null,
                    Modifier.offset(x = (i * 19).dp, y = (kotlin.math.abs(i) * 3).dp)
                        .rotate(i * 14f).size(34.dp, 48.dp).clip(RoundedCornerShape(7.dp)),
                    contentScale = ContentScale.Crop,
                )
            }
        }
        Spacer(Modifier.width(14.dp))
        Text("Your last three rooms will appear here.", style = CineType.Caption, color = TextSecondary)
    }
}

@Composable
private fun RecentRoom(entry: RoomHistoryEntry, index: Int, enabled: Boolean, busy: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painterResource(posters[index % posters.size]), null,
            Modifier.size(68.dp, 50.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop,
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.code, style = CineType.Code, color = TextPrimary)
            Spacer(Modifier.height(2.dp))
            Text(
                "${if (entry.wasHost) "Hosted" else "Joined"} · ${relativeTime(entry.timestamp)}",
                style = CineType.Caption, color = TextSecondary,
            )
        }
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        else Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = TextSecondary)
    }
}

@Composable
private fun JoinSheet(
    busy: Boolean, error: String?, onEdit: () -> Unit, onDismiss: () -> Unit, onJoin: (String) -> Unit,
) {
    var code by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val clipboard = LocalClipboardManager.current
    val valid = code.length >= 4 && !busy
    fun edit(input: String) {
        val trimmed = input.trim()
        val value = trimmed.substringAfterLast("with code ", trimmed)
        code = value.uppercase().filter { it.isLetterOrDigit() }.take(8)
        onEdit()
    }
    FormSheet("Join a room", onDismiss) {
        OutlinedTextField(
            value = code, onValueChange = ::edit,
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
            placeholder = { Text("Room code") }, singleLine = true, enabled = !busy,
            trailingIcon = {
                IconButton(onClick = { clipboard.getText()?.text?.let(::edit) }, enabled = !busy) {
                    Icon(Icons.Rounded.ContentPaste, "Paste code", tint = Violet)
                }
            },
            textStyle = CineType.Code, shape = RoundedCornerShape(18.dp), colors = cineFieldColors(),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { if (valid) onJoin(code) }),
        )
        if (error != null) Text(error, Modifier.padding(top = 8.dp), style = CineType.Caption, color = Coral)
        Spacer(Modifier.height(16.dp))
        CineAction(if (busy) "Joining…" else "Join room", { onJoin(code) }, enabled = valid, busy = busy)
        LaunchedEffect(focus) { focus.requestFocus() }
    }
}

private fun generateRoomCode(): String = buildString {
    repeat(SyncConstants.CODE_LENGTH) { append(SyncConstants.CODE_ALPHABET.random()) }
}

private fun relativeTime(timestamp: Long): String {
    val minutes = (System.currentTimeMillis() - timestamp) / 60_000L
    return when {
        timestamp <= 0L -> "recently"
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 1_440 -> "${minutes / 60} hr ago"
        minutes < 2_880 -> "yesterday"
        else -> "${minutes / 1_440} days ago"
    }
}
