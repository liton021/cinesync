package com.liton.cinesync.ui.screens

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liton.cinesync.MainActivity
import com.liton.cinesync.RoomSession
import com.liton.cinesync.data.WatchPreferences
import com.liton.cinesync.sync.*
import com.liton.cinesync.sync.signaling.TogetherState
import com.liton.cinesync.ui.components.FormSheet
import com.liton.cinesync.ui.components.playTime
import com.liton.cinesync.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

internal fun movieDate(time: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(time))

@Composable
internal fun FilmPreferences(options: WatchPreferences, change: (WatchPreferences) -> Unit) {
    @Composable fun Toggle(title: String, detail: String, checked: Boolean, toggle: (Boolean) -> Unit) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(title, style = CineType.Label, color = TextPrimary)
                Text(detail, style = CineType.Caption, color = TextSecondary)
            }
            Switch(checked, onCheckedChange = toggle)
        }
    }
    Toggle("Low data", "Prefer up to 480p on supported streams. Tap to load GIFs.", options.lowData) {
        change(options.copy(lowData = it))
    }
    Toggle("Ambient glow", "Tint the edge below the picture when scene colours are available.", options.glow) {
        change(options.copy(glow = it))
    }
    var opacity by remember(options.chatOpacity) { mutableFloatStateOf(options.chatOpacity.toFloat()) }
    Text("Landscape chat · ${opacity.toInt()}% opacity", style = CineType.Label, color = TextPrimary, modifier = Modifier.padding(top = 12.dp))
    Text("Below 100%, chat floats over the picture.", style = CineType.Caption, color = TextSecondary)
    Slider(value = opacity, onValueChange = { opacity = it }, valueRange = 35f..100f, steps = 12,
        onValueChangeFinished = { change(options.copy(chatOpacity = opacity.toInt())) })
}

@Composable
internal fun PlayerOptions(player: PlayerState, options: WatchPreferences, change: (WatchPreferences) -> Unit,
    select: (Int?) -> Unit, close: () -> Unit) {
    FormSheet("Picture & data", close) {
        Text("Quality on this phone", style = CineType.Label, color = Lilac)
        if (player.qualityOptions.isEmpty()) Text("This player controls its own quality.", color = TextSecondary, style = CineType.Body)
        else (listOf<Int?>(null) + player.qualityOptions.reversed()).forEach { h ->
            Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).clickable { select(h); close() }, verticalAlignment = Alignment.CenterVertically) {
                Text(h?.let { "${it}p" } ?: "Auto", Modifier.weight(1f), style = CineType.Body)
                if (player.quality == h) Icon(Icons.Rounded.Check, "Selected", tint = Mint)
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 12.dp), color = InkBorder)
        FilmPreferences(options, change)
    }
}

@Composable
internal fun TogetherSheet(session: RoomSession, state: SyncUiState, together: TogetherState, paired: Boolean, close: () -> Unit) {
    val room = state.roomCode ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    fun save(time: Long?) {
        if (time != null && time <= System.currentTimeMillis()) { result = "Choose a future time."; return }
        if (time != null) (context as? MainActivity)?.requestRoomNotifications(explicit = true)
        busy = true
        scope.launch {
            result = when {
                !session.scheduleMovie(room, time) -> "Could not sync. Please retry."
                time == null -> "Movie night cancelled."
                else -> "Each phone gets a local reminder after syncing."
            }
            busy = false
        }
    }
    fun schedule() {
        val date = Calendar.getInstance().apply { add(Calendar.HOUR_OF_DAY, 1) }
        DatePickerDialog(context, { _, year, month, day ->
            TimePickerDialog(context, { _, h, m ->
                date.clear(); date.set(year, month, day, h, m, 0); save(date.timeInMillis)
            }, date.get(Calendar.HOUR_OF_DAY), date.get(Calendar.MINUTE), android.text.format.DateFormat.is24HourFormat(context)).show()
        }, date.get(Calendar.YEAR), date.get(Calendar.MONTH), date.get(Calendar.DAY_OF_MONTH)).apply {
            datePicker.minDate = System.currentTimeMillis(); show()
        }
    }
    FormSheet("Movie night", close) {
        val online = state.networkAvailable && state.isConnected
        val ready = online && state.partnerPresent && state.localPlayer.hooked
        Text("Take a break", style = CineType.Label, color = Lilac)
        Text("Pause both screens. Press Play to resume.", style = CineType.Caption, color = TextSecondary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(2, 5, 10).forEach { minutes ->
                OutlinedButton(onClick = { session.engine.takeBreak(minutes); close() }, enabled = ready) { Text("$minutes min") }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 14.dp), color = InkBorder)
        Text("Our room · $room", style = CineType.Label, color = Lilac)
        Text(if (paired) "Paired on this phone. Open it from Home." else "Both partners can save this room on their own phone. One room per phone.",
            style = CineType.Caption, color = TextSecondary)
        Row {
            if (!paired) TextButton(enabled = state.onlineTogether, onClick = { session.keepRoom(true) }) { Text("Pair this phone") }
            TextButton(enabled = online && !busy && paired, onClick = {
                busy = true
                scope.launch {
                    result = if (session.sendInvite(room)) "Invite sent to your partner’s paired Home." else "Could not send. Try again."
                    busy = false
                }
            }) { Text("Invite partner") }
        }
        val current = together.takeIf { it.code == room }
        val planned = current?.schedule?.takeIf { it > System.currentTimeMillis() }
        Text(planned?.let(::movieDate) ?: "Plan the next movie", style = CineType.Label)
        Row {
            TextButton(enabled = online && !busy, onClick = ::schedule) { Text(if (planned == null) "Set reminder" else "Change time") }
            if (planned != null) TextButton(enabled = online && !busy, onClick = { save(null) }) { Text("Cancel reminder") }
        }
        if (busy || result.isNotEmpty()) Text(if (busy) "Syncing…" else result, style = CineType.Caption, color = Mint)
        if (current?.error == true) Text("Reconnect to load movie nights.", color = Coral, style = CineType.Caption)
        HorizontalDivider(Modifier.padding(vertical = 14.dp), color = InkBorder)
        Text("Our memories", style = CineType.H2)
        if (current?.memories.isNullOrEmpty()) Text("Films you watch together will appear here.", color = TextSecondary, style = CineType.Body)
        current?.memories?.forEach { film ->
            Text(film.title, Modifier.padding(top = 12.dp), style = CineType.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${movieDate(film.started)} · ${playTime(film.seconds * 1000)} together", style = CineType.Caption, color = TextSecondary)
        }
    }
}

@Composable
internal fun BoxScope.MomentOverlay(s: SyncUiState, engine: SyncEngine) {
    val context = LocalContext.current
    val shade = Color.Black.copy(alpha = .86f)
    val next = s.autoNext
    val until = s.breakUntilMs
    when {
        s.needsReload -> Button(onClick = engine::retryPlayer, modifier = Modifier.align(Alignment.Center)) { Text("Reload video") }
        next != null -> Row(Modifier.align(Alignment.BottomCenter).padding(8.dp).background(shade, RoundedCornerShape(16.dp))
            .padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Up next in ${next.secondsLeft}s · ${next.item.title}", Modifier.weight(1f), style = CineType.Label,
                color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            TextButton(onClick = engine::cancelNext) { Text("Cancel") }
        }
        s.manualResume -> {
            var time by remember(until) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
            LaunchedEffect(until) { if (until != null) while (time < until) { delay(500); time = SystemClock.elapsedRealtime() } }
            val text = if (until != null && until > time) "Break · ${playTime(until - time + 999)}" else "Paused · Tap Play to resume"
            Text(text, Modifier.align(Alignment.BottomCenter).padding(bottom = 50.dp).background(shade, CircleShape).padding(horizontal = 10.dp, vertical = 3.dp),
                color = Lilac, style = CineType.Caption)
        }
    }
    s.liveReactions.forEach { reaction -> key(reaction.id) {
        val travel = remember { Animatable(0f) }
        LaunchedEffect(reaction.id) {
            if (!reaction.mine && reaction.heart) {
                context.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(65, VibrationEffect.DEFAULT_AMPLITUDE))
            }
            travel.animateTo(1f, tween(2100))
        }
        Text(reaction.emoji, fontSize = if (reaction.heart) 46.sp else 28.sp,
            modifier = Modifier.align(if (reaction.heart) Alignment.Center else Alignment.CenterEnd)
                .padding(end = if (reaction.heart) 0.dp else 32.dp).graphicsLayer {
                    val t = travel.value
                    alpha = ((1f - t) * 2f).coerceIn(0f, 1f)
                    translationY = (if (reaction.heart) 20f - 42f * t else 64f - 144f * t) * density
                    translationX = kotlin.math.sin(t * 6.28f) * 10f * density
                    scaleX = .75f + .45f * t; scaleY = scaleX
                })
    } }
}
