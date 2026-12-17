package com.liton.cinesync.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.liton.cinesync.BuildConfig
import com.liton.cinesync.update.*
import com.liton.cinesync.ui.theme.*
import kotlinx.coroutines.*
import java.io.File

@Composable
fun UpdatesPanel() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var channel by remember { mutableStateOf(UpdateChecker.currentChannel) }
    var update by remember { mutableStateOf<AppUpdate?>(null) }
    var ready by remember { mutableStateOf<File?>(null) }
    var checking by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var message by remember { mutableStateOf<String?>(null) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }
    var checkJob by remember { mutableStateOf<Job?>(null) }
    DisposableEffect(Unit) { onDispose { downloadJob?.cancel(); checkJob?.cancel() } }
    Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp), color = InkRaised) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("CineSync ${BuildConfig.VERSION_NAME}", style = CineType.Label, color = TextPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                UpdateChannel.entries.forEach { option ->
                    FilterChip(selected = channel == option, enabled = !downloading && !checking, label = { Text(option.label) }, onClick = {
                        channel = option; update = null; ready = null; message = null
                    })
                }
            }
            if (channel.packageName != BuildConfig.APPLICATION_ID) Text(
                "${channel.label} installs as a separate app. Your current app stays available.", style = CineType.Caption, color = TextSecondary)
            message?.let { Text(it, Modifier.padding(top = 8.dp), style = CineType.Caption, color = TextSecondary) }
            update?.let { available ->
                Text("${available.channel.label} ${available.version}", Modifier.padding(top = 8.dp), style = CineType.Label, color = Violet)
                if (available.notes.isNotBlank()) {
                    Text("What's new", Modifier.padding(top = 12.dp), style = CineType.Label, color = TextPrimary)
                    Text(available.notes, Modifier.padding(top = 4.dp), style = CineType.Caption, color = TextSecondary)
                }
            }
            Spacer(Modifier.height(12.dp))
            when {
                downloading -> {
                    if (progress < 0) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    Text(if (progress < 0) "Downloading…" else "Downloading ${(progress * 100).toInt()}%",
                        Modifier.padding(top = 6.dp), style = CineType.Caption, color = TextSecondary)
                    TextButton(onClick = { downloadJob?.cancel(); downloading = false; message = "Download cancelled. You can retry." }) { Text("Cancel download") }
                }
                ready != null -> {
                    Text("Checksum, app version and signature verified.", style = CineType.Caption, color = Mint)
                    CineAction("Install ${update?.version}", onClick = {
                        runCatching { UpdateChecker.install(context, ready!!) }.onFailure { message = "Could not open Android's installer. Try again." }
                    }, modifier = Modifier.padding(top = 8.dp))
                }
                update != null -> CineAction("Download ${update!!.version}", onClick = {
                    val selected = update!!
                    downloading = true; progress = 0f; message = null
                    val previous = downloadJob
                    downloadJob = scope.launch {
                        previous?.cancelAndJoin()
                        downloading = true
                        try {
                            UpdateChecker.download(context, selected) { progress = it }.fold(
                                onSuccess = { ready = it }, onFailure = { message = it.message ?: "Download failed. Retry." })
                        } finally { downloading = false }
                    }
                })
                else -> CineAction(if (checking) "Checking…" else "Check for updates", busy = checking, secondary = true, onClick = {
                    checking = true; message = null
                    checkJob = scope.launch {
                        try {
                            UpdateChecker.check(channel).fold(onSuccess = {
                                update = it
                                if (it == null) message = "No newer published ${channel.label.lowercase()} build is available."
                            }, onFailure = { message = it.message ?: "Update check failed. Try again." })
                        } finally { checking = false }
                    }
                })
            }
        }
    }
}
