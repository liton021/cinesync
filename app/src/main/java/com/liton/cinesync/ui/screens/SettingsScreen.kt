package com.liton.cinesync.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liton.cinesync.BuildConfig
import com.liton.cinesync.data.AdBlockMode
import com.liton.cinesync.ui.theme.*
import com.liton.cinesync.update.UpdateChecker
import com.liton.cinesync.web.AdBlockController
import kotlinx.coroutines.launch

/**
 * Settings page: profile, playback placeholder, and the ad-blocking picker.
 *
 * The picker is additive — Built-in filters on-device, DNS routes lookups
 * through AdGuard, Both does the two together — and the note under it says
 * plainly what each mode can and cannot see.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    displayName: String,
    adBlockMode: AdBlockMode,
    syncDebug: Boolean,
    onBack: () -> Unit,
    onRename: (String) -> Unit,
    onAdBlockModeChange: (AdBlockMode) -> Unit,
    onSyncDebugChange: (Boolean) -> Unit,
) {
    var name by remember(displayName) { mutableStateOf(displayName) }
    var editingName by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var updateState by remember { mutableStateOf<UpdateUi>(UpdateUi.Idle) }

    Scaffold(
        containerColor = Ink,
        topBar = {
            TopAppBar(
                title = { Text("Settings", style = CineType.H2, color = TextPrimary) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = TextPrimary,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Ink),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp),
        ) {
            Spacer(Modifier.height(10.dp))

            SectionLabel("PROFILE")

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = InkRaised,
                border = BorderStroke(1.dp, InkBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Display name", style = CineType.Caption, color = TextSecondary)
                        Spacer(Modifier.height(4.dp))
                        if (editingName) {
                            OutlinedTextField(
                                value = name,
                                onValueChange = { name = it.take(40) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = Violet,
                                    unfocusedBorderColor = InkBorder,
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary,
                                ),
                            )
                        } else {
                            Text(name.ifBlank { "Movie fan" }, style = CineType.H2, color = TextPrimary)
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    TextButton(
                        onClick = {
                            if (editingName) {
                                onRename(name)
                                editingName = false
                            } else {
                                editingName = true
                            }
                        },
                    ) {
                        Text(
                            text = if (editingName) "Save" else "Edit",
                            color = Violet,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            Spacer(Modifier.height(26.dp))
            SectionLabel("PLAYBACK")

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = InkRaised,
                border = BorderStroke(1.dp, InkBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Show sync diagnostics", style = CineType.Body, color = TextPrimary)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "Playback position, hook count and partner presence, shown under the video.",
                            style = CineType.Caption,
                            color = TextDisabled,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(
                        checked = syncDebug,
                        onCheckedChange = onSyncDebugChange,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Ink,
                            checkedTrackColor = Violet,
                        ),
                    )
                }
            }

            Spacer(Modifier.height(26.dp))
            SectionLabel("AD BLOCKING")

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = InkRaised,
                border = BorderStroke(1.dp, InkBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    val modes = AdBlockMode.entries
                    modes.forEachIndexed { index, mode ->
                        AdBlockRow(
                            mode = mode,
                            selected = mode == adBlockMode,
                            onClick = { onAdBlockModeChange(mode) },
                        )
                        if (index != modes.lastIndex) {
                            HorizontalDivider(color = InkBorder)
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                text = adBlockNote(adBlockMode),
                style = CineType.Caption,
                color = TextSecondary,
            )

            Spacer(Modifier.height(26.dp))
            SectionLabel("UPDATES")

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = InkRaised,
                border = BorderStroke(1.dp, InkBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "CineSync ${BuildConfig.VERSION_NAME}",
                        style = CineType.Caption,
                        color = TextDisabled,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = updateStatusText(updateState),
                        style = CineType.Body,
                        color = TextSecondary,
                    )
                    Spacer(Modifier.height(12.dp))
                    when (val state = updateState) {
                        is UpdateUi.Downloading -> LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = Violet,
                            trackColor = InkBorder,
                        )

                        is UpdateUi.Ready -> Button(onClick = {
                            runCatching { UpdateChecker.install(context, state.file) }
                                .onFailure { updateState = UpdateUi.Failed("Could not open the installer.") }
                        }) {
                            Text("Install ${state.update.version}")
                        }

                        is UpdateUi.Available -> Button(onClick = {
                            scope.launch {
                                updateState = UpdateUi.Downloading(state.update, 0f)
                                UpdateChecker.download(context, state.update) { progress ->
                                    updateState = UpdateUi.Downloading(state.update, progress)
                                }.fold(
                                    onSuccess = { file -> updateState = UpdateUi.Ready(state.update, file) },
                                    onFailure = { error ->
                                        updateState = UpdateUi.Failed(error.message ?: "Download failed")
                                    },
                                )
                            }
                        }) {
                            Text("Download ${state.update.version}")
                        }

                        else -> TextButton(onClick = {
                            updateState = UpdateUi.Checking
                            scope.launch {
                                UpdateChecker.check(context).fold(
                                    onSuccess = { update ->
                                        updateState = if (update == null) UpdateUi.UpToDate else UpdateUi.Available(update)
                                    },
                                    onFailure = { error ->
                                        updateState = UpdateUi.Failed(error.message ?: "Update check failed")
                                    },
                                )
                            }
                        }) {
                            Text(
                                text = "Check for updates",
                                color = Violet,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(26.dp))
            SectionLabel("ABOUT")
            PlaceholderCard("CineSync ${BuildConfig.VERSION_NAME} · Synchronized watch-together for two.")
        }
    }
}

@Composable
private fun AdBlockRow(mode: AdBlockMode, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = mode.label,
                style = CineType.Body,
                color = if (selected) TextPrimary else TextSecondary,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            )
            Spacer(Modifier.height(2.dp))
            Text(text = mode.blurb, style = CineType.Caption, color = TextDisabled)
        }
        if (selected) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = "Selected",
                tint = Violet,
            )
        }
    }
}

/** Plain-language description of what the current mode does and does not see. */
private fun adBlockNote(mode: AdBlockMode): String {
    val dnsWarning = if (mode.usesDoh && !AdBlockController.isSupported) {
        " This phone runs Android 8 or older, so DNS mode falls back to the built-in list."
    } else {
        ""
    }
    return when (mode) {
        AdBlockMode.OFF ->
            "Nothing is filtered. Sites see the same requests any other browser would make."

        AdBlockMode.BUILT_IN ->
            "Built-in mode compares subresource requests with a bundled list of ad and tracker " +
                "hosts, on the device. Nothing is sent anywhere. It cannot block ads served from " +
                "the site's own domain, or fake download buttons that are ordinary page markup."

        AdBlockMode.DNS ->
            "DNS mode sends the domains you visit to AdGuard DNS " +
                "(dns.adguard-dns.com/dns-query) so ads, trackers and phishing hosts can be " +
                "dropped before a connection is made. The video itself still loads from the site " +
                "you opened. Only Cinesync's WebViews use this resolver; the phone's system DNS " +
                "and other apps are untouched.$dnsWarning"

        AdBlockMode.BOTH ->
            "Both modes at once: the on-device list plus AdGuard DNS-over-HTTPS. Strongest " +
                "filtering, and the DNS provider sees which domains are looked up. The video " +
                "still loads from the site you opened, and the phone's system DNS is " +
                "unchanged.$dnsWarning"
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text = text, style = CineType.Caption, color = TextDisabled)
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun PlaceholderCard(text: String) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = InkRaised,
        border = BorderStroke(1.dp, InkBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = text,
            style = CineType.Body,
            color = TextSecondary,
            modifier = Modifier.padding(16.dp),
        )
    }
}
/** What the update card is currently showing. */
private sealed interface UpdateUi {
    data object Idle : UpdateUi
    data object Checking : UpdateUi
    data object UpToDate : UpdateUi
    data class Available(val update: UpdateChecker.Update) : UpdateUi
    data class Downloading(val update: UpdateChecker.Update, val progress: Float) : UpdateUi
    data class Ready(val update: UpdateChecker.Update, val file: java.io.File) : UpdateUi
    data class Failed(val message: String) : UpdateUi
}

private fun updateStatusText(state: UpdateUi): String = when (state) {
    UpdateUi.Idle -> "Check GitHub for a newer build. Updates install over the current app."
    UpdateUi.Checking -> "Checking GitHub…"
    UpdateUi.UpToDate -> "You are on the newest version."
    is UpdateUi.Available -> "Version ${state.update.version} is available."
    is UpdateUi.Downloading -> "Downloading ${state.update.version}… ${(state.progress * 100).toInt()}%"
    is UpdateUi.Ready -> "Version ${state.update.version} is downloaded. Tap Install to finish."
    is UpdateUi.Failed -> state.message
}
