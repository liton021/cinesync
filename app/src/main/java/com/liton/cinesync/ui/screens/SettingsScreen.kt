package com.liton.cinesync.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.liton.cinesync.BuildConfig
import com.liton.cinesync.R
import com.liton.cinesync.data.AdBlockMode
import com.liton.cinesync.ui.components.CineAction
import com.liton.cinesync.ui.components.FormSheet
import com.liton.cinesync.ui.components.NameField
import com.liton.cinesync.ui.theme.*
import com.liton.cinesync.update.UpdateChecker
import com.liton.cinesync.web.AdBlockController
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    displayName: String,
    adBlockMode: AdBlockMode,
    onBack: () -> Unit,
    onRename: (String) -> Unit,
    onAdBlockModeChange: (AdBlockMode) -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(Ink), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = TextPrimary) }
            Text("Settings", style = CineType.H2, color = TextPrimary)
        }
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp).padding(top = 6.dp, bottom = 28.dp),
        ) {
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).clickable { editing = true }) {
                Image(painterResource(R.drawable.movie_night), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                    listOf(InkRaised, InkRaised.copy(.88f), InkRaised.copy(.56f)),
                )))
                Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(48.dp).background(Lilac, CircleShape), contentAlignment = Alignment.Center) {
                        val initial = displayName.codePoints().findFirst().orElse('?'.code)
                        Text(String(Character.toChars(initial)).uppercase(), style = CineType.H2, color = Ink)
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text("Display name", style = CineType.Caption, color = Lilac)
                        Text(displayName, style = CineType.H2, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(Icons.Outlined.Edit, "Edit display name", Modifier.size(21.dp), tint = TextPrimary)
                }
            }
            SectionTitle(Icons.Outlined.Shield, "Ad blocking")
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(InkRaised).selectableGroup()) {
                AdBlockMode.entries.forEachIndexed { index, mode ->
                    val selected = mode == adBlockMode
                    if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = InkCard)
                    Row(
                        Modifier.fillMaxWidth().selectable(
                            selected, role = Role.RadioButton, onClick = { onAdBlockModeChange(mode) },
                        ).padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(mode.label, style = CineType.Label, color = if (selected) Violet else TextPrimary)
                            Text(mode.blurb, style = CineType.Caption, color = TextSecondary)
                        }
                        RadioButton(selected, onClick = null)
                    }
                }
            }
            val note = when {
                adBlockMode.usesDoh && !AdBlockController.isSupported -> "DNS filtering requires Android 10 or later. The built-in list is available on this device."
                adBlockMode.usesDoh -> "AdGuard receives domain lookups from CineSync. Other apps keep using your phone’s DNS settings."
                adBlockMode == AdBlockMode.BUILT_IN -> "Ads served from the site’s own domain can still appear."
                else -> null
            }
            if (note != null) Text(note, Modifier.padding(start = 4.dp, top = 10.dp), style = CineType.Caption, color = TextSecondary)
            SectionTitle(Icons.Rounded.SystemUpdate, "Updates")
            Updates()
        }
    }
    if (editing) {
        var name by rememberSaveable { mutableStateOf(displayName) }
        fun save() {
            onRename(name.trim())
            editing = false
        }
        FormSheet("Edit display name", onDismiss = { editing = false }) {
            NameField(name, { name = it }, ::save, autoFocus = true)
            Spacer(Modifier.height(16.dp))
            CineAction("Save changes", ::save, enabled = name.isNotBlank())
        }
    }
}

@Composable
private fun SectionTitle(icon: ImageVector, title: String) {
    Row(Modifier.padding(top = 24.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(21.dp), tint = Violet)
        Spacer(Modifier.width(8.dp))
        Text(title, style = CineType.H2, color = TextPrimary)
    }
}

@Composable
private fun Updates() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var updateState by remember { mutableStateOf<UpdateUi>(UpdateUi.Idle) }
    Column(Modifier.fillMaxWidth().background(InkRaised, RoundedCornerShape(20.dp)).padding(16.dp)) {
        Text("CineSync ${BuildConfig.VERSION_NAME}", style = CineType.Label, color = TextPrimary)
        val state = updateState
        val text = when (state) {
            UpdateUi.Idle, UpdateUi.Checking -> null
            UpdateUi.UpToDate -> "You’re up to date."
            is UpdateUi.Available -> "Version ${state.update.version} is available."
            is UpdateUi.Downloading -> "Downloading ${(state.progress * 100).toInt()}%"
            is UpdateUi.Ready -> "Your update is ready."
            is UpdateUi.Failed -> state.message
        }
        if (text != null) Text(text, Modifier.padding(top = 6.dp), style = CineType.Caption, color = if (state is UpdateUi.Failed) Coral else TextSecondary)
        Spacer(Modifier.height(12.dp))
        when (state) {
            is UpdateUi.Downloading -> LinearProgressIndicator(
                progress = { state.progress }, modifier = Modifier.fillMaxWidth(), color = Violet, trackColor = InkBorder,
            )
            is UpdateUi.Ready -> CineAction("Install ${state.update.version}", onClick = {
                runCatching { UpdateChecker.install(context, state.file) }
                    .onFailure { updateState = UpdateUi.Failed("Could not open the installer.") }
            })
            is UpdateUi.Available -> CineAction("Download ${state.update.version}", onClick = {
                updateState = UpdateUi.Downloading(0f)
                scope.launch {
                    updateState = UpdateChecker.download(context, state.update) { progress ->
                        updateState = UpdateUi.Downloading(progress)
                    }.fold(
                        onSuccess = { file -> UpdateUi.Ready(state.update, file) },
                        onFailure = { error -> UpdateUi.Failed(error.message ?: "Download failed") },
                    )
                }
            })
            else -> CineAction(
                if (state == UpdateUi.Checking) "Checking…" else "Check for updates",
                busy = state == UpdateUi.Checking, secondary = true,
                onClick = {
                    updateState = UpdateUi.Checking
                    scope.launch {
                        updateState = UpdateChecker.check(context).fold(
                            onSuccess = { update -> if (update == null) UpdateUi.UpToDate else UpdateUi.Available(update) },
                            onFailure = { error -> UpdateUi.Failed(error.message ?: "Update check failed") },
                        )
                    }
                },
            )
        }
    }
}

private sealed interface UpdateUi {
    data object Idle : UpdateUi
    data object Checking : UpdateUi
    data object UpToDate : UpdateUi
    data class Available(val update: UpdateChecker.Update) : UpdateUi
    data class Downloading(val progress: Float) : UpdateUi
    data class Ready(val update: UpdateChecker.Update, val file: java.io.File) : UpdateUi
    data class Failed(val message: String) : UpdateUi
}
