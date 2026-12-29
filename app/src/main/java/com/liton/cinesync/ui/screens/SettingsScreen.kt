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
import androidx.compose.material.icons.outlined.Forum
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
import com.liton.cinesync.data.ChatWidth
import com.liton.cinesync.data.WatchPreferences
import com.liton.cinesync.RoomService
import com.liton.cinesync.ui.components.CineAction
import com.liton.cinesync.ui.components.FormSheet
import com.liton.cinesync.ui.components.NameField
import com.liton.cinesync.ui.components.UpdatesPanel
import com.liton.cinesync.ui.theme.*
import com.liton.cinesync.web.AdBlockController

@Composable
fun SettingsScreen(
    displayName: String,
    adBlockMode: AdBlockMode,
    onBack: () -> Unit,
    onRename: (String) -> Unit,
    onAdBlockModeChange: (AdBlockMode) -> Unit,
    chatWidth: ChatWidth = ChatWidth.NORMAL,
    onChatWidthChange: (ChatWidth) -> Unit = {},
    chatNotifications: Boolean = true,
    onChatNotificationsChange: (Boolean) -> Unit = {},
    watch: WatchPreferences = WatchPreferences(),
    onWatchChange: (WatchPreferences) -> Unit = {},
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
            SectionTitle(Icons.Outlined.Forum, "Room preferences")
            FilmPreferences(watch, onWatchChange)
            Spacer(Modifier.height(14.dp))
            Text("Landscape chat width", style = CineType.Label, color = TextPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChatWidth.entries.forEach { width ->
                    FilterChip(selected = chatWidth == width, onClick = { onChatWidthChange(width) }, label = { Text(width.label) })
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Messages & invitations", style = CineType.Label, color = TextPrimary)
                    Text("Messages from recent rooms and invitations from your paired room—even when CineSync is closed.", style = CineType.Caption, color = TextSecondary)
                }
                Switch(checked = chatNotifications, onCheckedChange = onChatNotificationsChange)
            }
            val context = LocalContext.current
            val pushStatus by com.liton.cinesync.push.PushState.status.collectAsState()
            Text(pushStatus, Modifier.padding(top = 8.dp), style = CineType.Caption, color = TextSecondary)
            if (chatNotifications && !RoomService.notificationsAllowed(context)) TextButton(onClick = {
                context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName))
            }) { Text("Allow notifications in Android settings") }
            SectionTitle(Icons.Rounded.SystemUpdate, "Updates")
            UpdatesPanel()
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
