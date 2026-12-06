package com.liton.cinesync.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.liton.cinesync.ui.theme.*

/**
 * The playback controller strip that sits directly under the video.
 *
 * Contains: 10s back, play/pause, 10s forward and a zoom toggle that forces
 * landscape orientation.
 */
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
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Ink),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ControllerButton(
                icon = Icons.Default.Replay10,
                contentDescription = "Back 10 seconds",
                onClick = { onSeekBy(-10_000L) },
            )
            Spacer(Modifier.weight(1f))
            ControllerButton(
                icon = if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = if (playing) "Pause" else "Play",
                onClick = onTogglePlay,
                prominent = true,
            )
            Spacer(Modifier.weight(1f))
            ControllerButton(
                icon = Icons.Default.Forward10,
                contentDescription = "Forward 10 seconds",
                onClick = { onSeekBy(10_000L) },
            )
            Spacer(Modifier.weight(1f))
            ControllerButton(
                icon = Icons.Default.ScreenRotation,
                contentDescription = "Zoom (landscape)",
                onClick = onToggleLandscape,
                active = landscape,
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = formatTime(positionMs),
                style = CineType.Caption,
                color = TextSecondary,
            )
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(InkBorder),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = formatTime(durationMs),
                style = CineType.Caption,
                color = TextSecondary,
            )
        }
    }
}

@Composable
private fun ControllerButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    prominent: Boolean = false,
    active: Boolean = false,
) {
    val background = when {
        prominent -> Violet
        active -> Violet.copy(alpha = 0.25f)
        else -> Color.Transparent
    }
    val tint = when {
        prominent -> Ink
        active -> Violet
        else -> TextSecondary
    }

    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(if (prominent) 54.dp else 44.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(background),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
        )
    }
}

internal fun formatTime(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        String.format("%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format("%d:%02d", minutes, seconds)
    }
}
