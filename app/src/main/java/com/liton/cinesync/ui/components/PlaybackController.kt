package com.liton.cinesync.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.liton.cinesync.ui.theme.*

@Composable
fun PlaybackController(
    playing: Boolean,
    positionMs: Long,
    durationMs: Long,
    landscape: Boolean,
    onSeekBy: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    onToggleLandscape: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = Ink,
) {
    val progress = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    Column(modifier.fillMaxWidth().background(containerColor).padding(horizontal = 12.dp)) {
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
        Box(
            Modifier.fillMaxWidth().padding(vertical = if (landscape) 6.dp else 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                Modifier.padding(horizontal = 48.dp).widthIn(max = 202.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { onSeekBy(-10_000L) }) {
                    Icon(Icons.Rounded.Replay10, "Back 10 seconds", Modifier.size(29.dp), tint = TextPrimary)
                }
                FilledIconButton(
                    onClick = onTogglePlay, modifier = Modifier.size(if (landscape) 48.dp else 54.dp),
                ) {
                    Crossfade(playing, animationSpec = tween(160), label = "Playback") { active ->
                        Icon(
                            if (active) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            if (active) "Pause" else "Play", Modifier.size(32.dp),
                        )
                    }
                }
                IconButton(onClick = { onSeekBy(10_000L) }) {
                    Icon(Icons.Rounded.Forward10, "Forward 10 seconds", Modifier.size(29.dp), tint = TextPrimary)
                }
            }
            IconButton(onClick = onToggleLandscape, modifier = Modifier.align(Alignment.CenterEnd)) {
                Icon(
                    if (landscape) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                    if (landscape) "Leave landscape" else "Watch in landscape",
                    Modifier.size(27.dp), tint = TextSecondary,
                )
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
