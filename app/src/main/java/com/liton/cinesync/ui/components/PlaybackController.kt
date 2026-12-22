package com.liton.cinesync.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.liton.cinesync.ui.theme.*
import kotlin.math.roundToLong
import com.liton.cinesync.R
import androidx.compose.ui.res.stringResource
import java.time.LocalTime
import java.time.format.DateTimeFormatter

@Composable
internal fun TransportButtons(
    playing: Boolean,
    onSeekBy: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    modifier: Modifier = Modifier,
    fullscreen: Boolean = false,
    overlay: Boolean = false,
) {
    val side = if (fullscreen) 52.dp else 48.dp
    val shade = if (overlay) Color.Black.copy(.54f) else Color.Transparent
    val button = Modifier.size(side).background(shade, CircleShape)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier.widthIn(max = if (fullscreen) 268.dp else 202.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { onSeekBy(-10_000L) }, modifier = button) {
                Icon(Icons.Rounded.Replay10, "Back 10 seconds", Modifier.size(29.dp), tint = TextPrimary)
            }
            FilledIconButton(
                onClick = onTogglePlay, modifier = Modifier.size(if (fullscreen) 68.dp else 54.dp),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = if (overlay) TextPrimary else Violet, contentColor = Ink),
            ) {
                Crossfade(playing, animationSpec = tween(160), label = "Playback") { active ->
                    Icon(
                        if (active) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        if (active) "Pause" else "Play", Modifier.size(if (fullscreen) 38.dp else 32.dp),
                    )
                }
            }
            IconButton(onClick = { onSeekBy(10_000L) }, modifier = button) {
                Icon(Icons.Rounded.Forward10, "Forward 10 seconds", Modifier.size(29.dp), tint = TextPrimary)
            }
        }
    }
}

/** One room seek on release. Incoming player ticks must not move a finger's preview. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaybackTimeline(
    positionMs: Long,
    durationMs: Long,
    onSeekTo: (Long) -> Unit,
    onScrubbing: (Boolean) -> Unit,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
    rate: Float = 1f,
) {
    var preview by remember(durationMs) { mutableStateOf<Float?>(null) }
    var remaining by remember { mutableStateOf(false) }
    val shown = preview?.let { (it.toDouble() * durationMs).roundToLong() } ?: positionMs
    val progress = if (durationMs > 0L) (shown.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val left = (durationMs - shown).coerceAtLeast(0L)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(modifier.fillMaxWidth()) {
        if (remaining && preview == null && durationMs > 0L) {
            val formatter = remember { DateTimeFormatter.ofPattern("h:mm a") }
            val finish = LocalTime.now().plusSeconds((left / 1000 / rate.coerceIn(.25f, 3f)).toLong()).format(formatter)
            Text(stringResource(R.string.finish_time, playTime(left), finish),
                Modifier.align(Alignment.TopCenter).offset(y = (-12).dp).background(Color.Black.copy(.78f), CircleShape).padding(horizontal = 10.dp),
                style = CineType.Caption, color = TextPrimary, maxLines = 1)
        }
        Row(
            Modifier.fillMaxWidth().padding(start = if (fullscreen) 20.dp else 8.dp, end = 0.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (fullscreen) 10.dp else 6.dp),
        ) {
            Text(playTime(shown), style = CineType.Caption, color = TextPrimary, maxLines = 1)
            if (durationMs > 0L) {
                BoxWithConstraints(Modifier.weight(1f).height(48.dp)) {
                if (preview != null) Text(playTime(shown),
                    Modifier.offset(x = (maxWidth - 68.dp).coerceAtLeast(0.dp) * progress, y = (-14).dp)
                        .background(Lilac, CircleShape).padding(horizontal = 8.dp, vertical = 2.dp),
                    style = CineType.Label, color = Ink, maxLines = 1)
                Slider(
                    value = progress,
                    onValueChange = {
                        preview = it
                        onScrubbing(true)
                    },
                    onValueChangeFinished = {
                        preview?.let { onSeekTo((it.toDouble() * durationMs).roundToLong()) }
                        preview = null
                        onScrubbing(false)
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp).semantics { contentDescription = "Video position" },
                    thumb = { Box(Modifier.size(if (preview == null) 13.dp else 18.dp).background(TextPrimary, CircleShape)) },
                    track = {
                        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Color.White.copy(.32f))) {
                            Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(Violet))
                        }
                    },
                )
                }
                Text(if (remaining) "−${playTime(left)}" else playTime(durationMs),
                    Modifier.clickable(onClickLabel = stringResource(R.string.toggle_remaining)) { remaining = !remaining }
                        .padding(vertical = 12.dp), style = CineType.Caption, color = TextPrimary, maxLines = 1)
            } else Spacer(Modifier.weight(1f))
            IconButton(onClick = onToggleFullscreen) {
                Icon(
                    if (fullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                    if (fullscreen) "Leave landscape" else "Watch in landscape", Modifier.size(28.dp), tint = TextPrimary,
                )
            }
        }
        }
    }
}

internal fun playTime(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0L) / 1000
    val minutes = seconds / 60
    val hours = minutes / 60
    return buildString {
        if (hours > 0) append("$hours:")
        append((minutes % 60).toString().padStart(if (hours > 0) 2 else 1, '0'))
        append(':')
        append((seconds % 60).toString().padStart(2, '0'))
    }
}
