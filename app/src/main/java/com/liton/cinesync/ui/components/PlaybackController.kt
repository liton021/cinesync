package com.liton.cinesync.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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

@Composable
fun PlaybackController(
    playing: Boolean,
    positionMs: Long,
    durationMs: Long,
    onSeekBy: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    onToggleLandscape: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val progress = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        if (durationMs > 0L) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp).padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(playTime(positionMs), style = CineType.Caption, color = TextPrimary, maxLines = 1)
                LinearProgressIndicator(
                    progress = { progress }, modifier = Modifier.weight(1f).height(4.dp).clip(CircleShape),
                    color = Violet, trackColor = InkBorder,
                )
                Text(playTime(durationMs), style = CineType.Caption, color = TextSecondary, maxLines = 1)
            }
        }
        Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
            TransportButtons(playing, onSeekBy, onTogglePlay, Modifier.padding(horizontal = 48.dp))
            IconButton(onClick = onToggleLandscape, modifier = Modifier.align(Alignment.CenterEnd)) {
                Icon(Icons.Rounded.Fullscreen, "Watch in landscape", Modifier.size(27.dp), tint = TextSecondary)
            }
        }
    }
}

@Composable
internal fun TransportButtons(
    playing: Boolean,
    onSeekBy: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    modifier: Modifier = Modifier,
    fullscreen: Boolean = false,
) {
    val side = if (fullscreen) 52.dp else 48.dp
    val shade = if (fullscreen) Color.Black.copy(.54f) else Color.Transparent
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
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = if (fullscreen) TextPrimary else Violet, contentColor = Ink),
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
internal fun FullscreenTimeline(
    positionMs: Long,
    durationMs: Long,
    onSeekTo: (Long) -> Unit,
    onScrubbing: (Boolean) -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var preview by remember(durationMs) { mutableStateOf<Float?>(null) }
    val shown = preview?.let { (it.toDouble() * durationMs).roundToLong() } ?: positionMs
    val progress = if (durationMs > 0L) (shown.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier.fillMaxWidth().padding(start = 20.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(playTime(shown), style = CineType.Caption, color = TextPrimary, maxLines = 1)
            if (durationMs > 0L) {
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
                    modifier = Modifier.weight(1f).height(48.dp).semantics { contentDescription = "Video position" },
                    thumb = { Box(Modifier.size(if (preview == null) 13.dp else 18.dp).background(TextPrimary, CircleShape)) },
                    track = {
                        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Color.White.copy(.32f))) {
                            Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(Violet))
                        }
                    },
                )
                Text(playTime(durationMs), style = CineType.Caption, color = TextPrimary, maxLines = 1)
            } else Spacer(Modifier.weight(1f))
            IconButton(onClick = onExit) {
                Icon(Icons.Rounded.FullscreenExit, "Leave landscape", Modifier.size(28.dp), tint = TextPrimary)
            }
        }
    }
}

private fun playTime(milliseconds: Long): String {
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
