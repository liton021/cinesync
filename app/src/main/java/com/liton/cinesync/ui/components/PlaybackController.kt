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
 *
 * [containerColor] lets the landscape room float the controller over the video
 * with a translucent background instead of a solid strip.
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
    containerColor: Color = Ink,
) {
    val progress = if (durationMs > 0L) {
        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(containerColor),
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
                contentDescription = if (landscape) "Leave landscape" else "Zoom (landscape)",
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
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(InkBorder),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .fillMaxHeight()
                        .background(Violet),
                )
            }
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
